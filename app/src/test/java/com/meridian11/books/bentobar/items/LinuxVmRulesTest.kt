package com.meridian11.books.bentobar.items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LinuxVmRulesTest {
    @Test fun normalizeUnitNameAcceptsValidAndRejectsUnsafe() {
        assertEquals("sshd", LinuxVmRules.normalizeUnitName("sshd"))
        assertEquals("sshd", LinuxVmRules.normalizeUnitName("sshd.service"))
        assertEquals("tailscaled", LinuxVmRules.normalizeUnitName("  tailscaled  "))
        assertEquals("nettransfer-agentd", LinuxVmRules.normalizeUnitName("nettransfer-agentd.service"))
        assertEquals("code-server@droid", LinuxVmRules.normalizeUnitName("code-server@droid"))

        listOf(
            null,
            "",
            "   ",
            ".service",
            "../etc/passwd",
            "foo;rm -rf /",
            "-bad",
            "foo.mount",
            "foo.socket",
            "foo.target",
            "foo.timer",
            "foo*bar",
            ".hidden",
            "trailing.",
            "a".repeat(65),
        ).forEach { bad ->
            assertNull("Expected null for '$bad'", LinuxVmRules.normalizeUnitName(bad))
        }
    }

    @Test fun isStopProtectedMatchesOnlySelfDaemon() {
        assertTrue(LinuxVmRules.isStopProtected("ai-usage-daemon"))
        assertTrue(LinuxVmRules.isStopProtected("ai-usage-daemon.service"))
        assertFalse(LinuxVmRules.isStopProtected("sshd"))
        assertFalse(LinuxVmRules.isStopProtected(null))
    }

    @Test fun countServicesAndBuildBarSummary() {
        val services = listOf(
            VmServiceInfo(unit = "sshd", installed = true, active = true, state = "active"),
            VmServiceInfo(unit = "tailscaled", installed = true, active = true, state = "active"),
            VmServiceInfo(unit = "docker", installed = false, active = false, state = "inactive"),
            VmServiceInfo(unit = "nginx", installed = true, active = false, state = "inactive"),
        )
        val counts = LinuxVmRules.countServices(services)
        assertEquals(2, counts.running)
        assertEquals(3, counts.installed)
        assertEquals(1, counts.stopped)
        assertEquals(0, counts.failed)

        assertEquals("VM", LinuxVmRules.buildBarSummary(LinuxVmSnapshot(checked = false)).text)
        assertEquals(
            "VM …",
            LinuxVmRules.buildBarSummary(LinuxVmSnapshot(checked = true, vmReachable = false, bootWatching = true)).text,
        )
        assertEquals(
            Tone.WARN,
            LinuxVmRules.buildBarSummary(LinuxVmSnapshot(checked = true, vmReachable = false)).tone,
        )
        assertEquals(
            "VM old",
            LinuxVmRules.buildBarSummary(LinuxVmSnapshot(checked = true, vmReachable = true, bridgeOutdated = true)).text,
        )
        assertEquals(
            "VM 2/3",
            LinuxVmRules.buildBarSummary(LinuxVmSnapshot(checked = true, vmReachable = true, services = services)).text,
        )
        assertEquals(
            Tone.ALERT,
            LinuxVmRules.buildBarSummary(
                LinuxVmSnapshot(
                    checked = true,
                    vmReachable = true,
                    services = listOf(VmServiceInfo(unit = "sshd", installed = true, active = false, state = "failed")),
                )
            ).tone,
        )
    }

    @Test fun formattersHandleEdges() {
        assertEquals("<1m", LinuxVmRules.formatUptime(0L))
        assertEquals("<1m", LinuxVmRules.formatUptime(59L))
        assertEquals("12m", LinuxVmRules.formatUptime(720L))
        assertEquals("2h 5m", LinuxVmRules.formatUptime(7_500L))
        assertEquals("3d 2h", LinuxVmRules.formatUptime(3L * 86_400L + 2L * 3_600L))

        assertEquals("--", LinuxVmRules.formatMemoryRatio(100L, 0L))
        assertEquals("512/1000M", LinuxVmRules.formatMemoryRatio(512L, 1000L))
        assertEquals("1.5/6.0G", LinuxVmRules.formatMemoryRatio(1536L, 6144L))

        assertNull(LinuxVmRules.formatServiceMemory(null))
        assertNull(LinuxVmRules.formatServiceMemory(0.0))
        assertEquals("24 MB", LinuxVmRules.formatServiceMemory(24.2))
        assertEquals("1.5 GB", LinuxVmRules.formatServiceMemory(1536.0))
    }

    @Test fun unaddedSuggestionsFiltersExistingUnits() {
        val out = LinuxVmRules.unaddedSuggestions(listOf("sshd.service", "tailscaled", "docker"))
        assertFalse("sshd" in out)
        assertFalse("tailscaled" in out)
        assertFalse("docker" in out)
        assertTrue("nginx" in out)
    }

    @Test fun bridgeParsersHandleV1Outdated404AndErrors() {
        val v1Raw = "HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n" +
            """{"ok":true,"api_version":1,"updated_at":100,"vm":{"hostname":"debian","uptime_sec":3600,"load_1m":0.25,"mem_used_mb":1024,"mem_total_mb":6016,"disk_used_pct":31},"allowlist":["sshd"],"services":[{"unit":"sshd","installed":true,"active":true,"enabled":true,"state":"active","pid":123,"memory_mb":12.5}]}"""
        val v1 = VmServicesBridge.parseServicesHttp(v1Raw)
        assertTrue(v1.reachable)
        assertFalse(v1.bridgeOutdated)
        assertNotNull(v1.response)
        assertEquals("debian", v1.response!!.vm.hostname)
        assertEquals(123, v1.response!!.services.single().pid)

        // Legacy daemon catch-all returns AI usage JSON without api_version.
        val legacyRaw = "HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n" +
            """{"updated_at":100,"antigravity":{"status":"ok"}}"""
        val legacy = VmServicesBridge.parseServicesHttp(legacyRaw)
        assertTrue(legacy.reachable)
        assertTrue(legacy.bridgeOutdated)
        assertNull(legacy.response)

        val notFound = VmServicesBridge.parseServicesHttp("HTTP/1.0 404 Not Found\r\n\r\n{}")
        assertTrue(notFound.reachable)
        assertTrue(notFound.bridgeOutdated)

        val action = VmServicesBridge.parseActionHttp(
            "HTTP/1.0 200 OK\r\n\r\n{\"ok\":true,\"message\":\"Restarting\",\"unit\":\"ai-usage-daemon\",\"action\":\"restart\",\"restarting_self\":true}"
        )
        assertNotNull(action)
        assertTrue(action!!.ok)
        assertTrue(action.restartingSelf)

        val logs = VmServicesBridge.parseLogsHttp(
            "HTTP/1.0 200 OK\r\n\r\n{\"ok\":true,\"unit\":\"sshd\",\"lines\":[\"line1\",\"line2\"],\"count\":2}"
        )
        assertNotNull(logs)
        assertEquals(listOf("line1", "line2"), logs!!.lines)

        val allow = VmServicesBridge.parseAllowlistHttp(
            "HTTP/1.0 200 OK\r\n\r\n{\"ok\":true,\"message\":\"Added\",\"allowlist\":[\"sshd\",\"nginx\"]}"
        )
        assertNotNull(allow)
        assertEquals(listOf("sshd", "nginx"), allow!!.allowlist)
    }

    @Test fun sourceFilesContainNoHanAndStringsAreReferenced() {
        val han = Regex("""[\u4e00-\u9fff\u3400-\u4dbf]""")
        for (name in listOf("LinuxVmRules.kt", "LinuxVmController.kt", "LinuxVmItem.kt")) {
            val file = File("src/main/java/com/meridian11/books/bentobar/items/$name")
            assertTrue("Missing $file", file.isFile)
            assertFalse("$name must not contain Han characters", han.containsMatchIn(file.readText()))
        }

        val xmlFile = File("src/main/res/values/strings_linuxvm.xml")
        assertTrue("Missing $xmlFile", xmlFile.isFile)
        val keys = Regex("""<string\s+name="([^"]+)"""").findAll(xmlFile.readText()).map { it.groupValues[1] }.toList()
        val allKotlin = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        val unreferenced = keys.filter { "R.string.$it" !in allKotlin }
        assertEquals("Unreferenced strings in strings_linuxvm.xml", emptyList<String>(), unreferenced)
    }
}
