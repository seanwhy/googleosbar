package com.meridian11.books.bentobar.items

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class TailnetItemTest {

    @Test fun registeredInCatalogUnderTools() {
        val item = Items.of("tailnet")
        assertNotNull(item)
        assertEquals(ItemGroup.TOOLS, item?.group)
        assertEquals(null, item?.online)
    }

    @Test fun parsesVpsTailnetSummaryWithMagicDnsShortNames() {
        val payload = """
            {
              "generatedAt": "2026-11-25T01:00:00Z",
              "tailnetName": "tail.ts.net",
              "dashboardUrl": "https://vps.why.band",
              "totalNodes": 13,
              "onlineNodes": 11,
              "directRatio": 0.9,
              "primaryDerp": "ali-hz",
              "primaryDerpMs": 3.2,
              "alertCount": 1,
              "topAlert": "aws-us-vps DERP latency high",
              "nodes": [
                {
                  "id": "n1",
                  "name": "ali-derp",
                  "displayName": "ali-derp",
                  "ip": "100.79.26.61",
                  "magicDns": "ali-derp.tail.ts.net",
                  "os": "linux",
                  "online": true,
                  "rttMs": 14.5,
                  "mode": "direct",
                  "serviceAlert": false,
                  "sshUrl": "/tailnet?node=n1&ssh=1"
                }
              ]
            }
        """.trimIndent()
        val parsed = CloudClipboardClient.parseTailnetSummary(payload)
        assertEquals(13, parsed.totalNodes)
        assertEquals(11, parsed.onlineNodes)
        assertEquals("ali-derp", parsed.nodes.single().displayName)
        assertEquals("/tailnet?node=n1&ssh=1", parsed.nodes.single().sshUrl)
    }

    @Test fun parsesVmStatusAndActionRepliesWithHeaders() {
        val httpRaw = "HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n" +
            """{"updated_at":1795500000.0,"tailnet":{"available":true,"tailnet_name":"why","total_nodes":13,"online_nodes":11,"direct_ratio":0.85,"primary_derp":"ali-hz","nodes":[{"id":"1","name":"googlebook","display_name":"googlebook","ip":"100.92.145.3","os":"linux","online":true,"mode":"direct","relay":"ali-hz"}]},"agent":{"installed":true,"binary_exists":true,"active":true,"enabled":true,"state":"active","pid":3455,"version":"0.3.3","arch":"arm64","vps_url":"https://vps.why.band","registered":true,"device_id":"b28f7bb3","revoked":false,"has_backup":false,"recent_logs":["started"]}}"""
        val status = requireNotNull(TailnetVmBridge.parseStatus(httpRaw))
        assertEquals(11, status.tailnet.onlineNodes)
        assertEquals("0.3.3", status.agent.version)
        assertTrue(status.agent.active)

        val actionRaw = "HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n" +
            """{"ok":true,"message":"已是最新版本 v0.3.3","current_version":"0.3.3","latest_version":"0.3.3","has_update":false}"""
        val reply = requireNotNull(TailnetVmBridge.parseActionReply(actionRaw))
        assertTrue(reply.ok)
        assertFalse(reply.hasUpdate)
        assertEquals("0.3.3", reply.latestVersion)
    }

    @Test fun buildStateReflectsNormalAlertAndStoppedAgent() {
        val baseVm = VmTailnetStatusResponse(
            tailnet = VmTailnetFallback(available = true, totalNodes = 13, onlineNodes = 11),
            agent = VmNetTransferAgentStatus(installed = true, active = true, version = "0.3.3"),
        )
        val okSnap = TailnetUiSnapshot(vmReachable = true, vmStatus = baseVm)
        val okState = TailnetItem.buildState(okSnap)
        assertEquals("11/13", okState.text)
        assertEquals(Tone.NORMAL, okState.tone)
        assertFalse(okState.active)

        val stoppedSnap = okSnap.copy(
            vmStatus = baseVm.copy(
                agent = baseVm.agent.copy(installed = true, active = false, state = "inactive"),
            ),
        )
        val stoppedState = TailnetItem.buildState(stoppedSnap)
        assertEquals(Tone.ALERT, stoppedState.tone)
        assertTrue(stoppedState.active)
        assertTrue(stoppedState.desc.contains("NetTransfer stopped (inactive)"))

        val unreachableState = TailnetItem.buildState(TailnetUiSnapshot(vmReachable = false, vpsSummary = null))
        assertEquals(Tone.WARN, unreachableState.tone)
        assertEquals("Offline", unreachableState.text)
        assertEquals("Tailscale Tailnet not ready, VM not connected", unreachableState.desc)

        val alertSnap = okSnap.copy(
            vpsSummary = TailnetSummaryResponse(
                totalNodes = 13,
                onlineNodes = 11,
                alertCount = 1,
                topAlert = "aws-us-vps DERP latency high",
            ),
        )
        val alertState = TailnetItem.buildState(alertSnap)
        assertEquals(Tone.ALERT, alertState.tone)
        assertTrue(alertState.tooltip?.contains("Alert: aws-us-vps DERP latency high") == true)
    }

    @Test fun parsesV040BuiltInUpdaterAndGeneratesSummary() {
        val httpRaw = "HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n" +
            """{"updated_at":1795500500.0,"tailnet":{"available":true,"total_nodes":13,"online_nodes":11},"agent":{"installed":true,"binary_exists":true,"active":true,"enabled":true,"state":"active","pid":5120,"version":"0.4.0","arch":"arm64","vps_url":"https://vps.why.band","registered":true,"device_id":"b28f7bb3","revoked":false,"has_backup":true,"latest_backup":"nettransfer-agentd.bak","supports_auto_update":true,"auto_update_note":"v0.4.0+ Agent 已内置随服务端自动静默更新；此处保留启停/重启/注册/手动触发与日志排查","built_in_updater":{"pending_target_version":"","previous_version":"0.3.3","last_check_at":"2026-11-25T03:30:00Z","last_error":"","failure_count":0,"next_retry_at":"","summary":"已启用内置自更新（上次检查 11-25 11:30）"},"recent_logs":["healthy"]}}"""
        val status = requireNotNull(TailnetVmBridge.parseStatus(httpRaw))
        assertTrue(status.agent.isV040OrNewer)
        assertTrue(status.agent.hasBackup)
        assertEquals("nettransfer-agentd.bak", status.agent.latestBackup)
        val updater = requireNotNull(status.agent.builtInUpdater)
        assertEquals("0.3.3", updater.previousVersion)

        val (summary, warn) = TailnetItem.builtInAutoUpdateSummary(status.agent)
        assertFalse(warn)
        assertEquals("已启用内置自更新（上次检查 11-25 11:30）", summary)

        val tip = TailnetItem.buildState(TailnetUiSnapshot(vmReachable = true, vmStatus = status)).tooltip
        assertTrue(tip?.contains("已启用内置自更新") == true)

        val builtInFallback = status.agent.copy(builtInUpdater = null)
        val (fallbackSummary, fallbackWarn) = TailnetItem.builtInAutoUpdateSummary(builtInFallback)
        assertFalse(fallbackWarn)
        assertTrue(fallbackSummary.contains("v0.4.0+"))

        val legacy = status.agent.copy(version = "0.3.3", supportsAutoUpdate = false, builtInUpdater = null)
        assertFalse(legacy.isV040OrNewer)
        val (legacySummary, legacyWarn) = TailnetItem.builtInAutoUpdateSummary(legacy)
        assertTrue(legacyWarn)
        assertTrue(legacySummary.contains("0.4.0"))
        assertTrue(legacySummary.contains("0.3.3"))

        val blankAgent = VmNetTransferAgentStatus(version = "", supportsAutoUpdate = false, builtInUpdater = null)
        val (blankSummary, blankWarn) = TailnetItem.builtInAutoUpdateSummary(blankAgent)
        assertFalse(blankWarn)
        assertTrue(blankSummary.contains("v0.4.0+"))
    }

    @Test fun tailnetStringsHaveEnZhParityAndNoHardcodedHanInSource() {
        val enFile = File("src/main/res/values/strings_tailnet.xml")
        val zhFile = File("src/main/res/values-zh-rCN/strings_tailnet.xml")
        val sourceFile = File("src/main/java/com/meridian11/books/bentobar/items/TailnetItem.kt")
        assertTrue(enFile.isFile)
        assertTrue(zhFile.isFile)
        assertTrue(sourceFile.isFile)

        val hanRegex = Regex("\\p{IsHan}")
        assertFalse("values/strings_tailnet.xml must have zero Han characters", hanRegex.containsMatchIn(enFile.readText()))
        assertFalse("TailnetItem.kt must have zero Han characters", hanRegex.containsMatchIn(sourceFile.readText()))

        val enDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(enFile).documentElement
        val zhDoc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(zhFile).documentElement
        assertEquals("en", enDoc.getAttribute("tools:locale"))
        assertFalse("values-zh-rCN must use plain <resources>", zhDoc.hasAttribute("tools:locale"))

        val enNames = StringFiles.names(enFile.path)
        val zhNames = StringFiles.names(zhFile.path)
        assertEquals("EN and ZH-CN key lists must match", enNames.toSet(), zhNames.toSet())
        assertEquals("No duplicate keys in EN", enNames.size, enNames.toSet().size)
        assertEquals("No duplicate keys in ZH-CN", zhNames.size, zhNames.toSet().size)

        val code = sourceFile.readText()
        val enTexts = StringFiles.read(listOf("strings_tailnet.xml"), "values")
        val zhTexts = StringFiles.read(listOf("strings_tailnet.xml"), "values-zh-rCN")
        val placeholderRegex = Regex("%\\d+\\$[sd]")

        for (name in enNames) {
            assertTrue(
                "$name must start with tailnet_, item_tailnet_, or trigger_tailnet",
                name.startsWith("tailnet_") || name.startsWith("item_tailnet_") || name.startsWith("trigger_tailnet"),
            )
            if (name in enTexts.plurals) {
                val enForms = enTexts.plurals.getValue(name)
                val zhForms = zhTexts.plurals[name]
                assertNotNull("Missing plural $name in ZH-CN", zhForms)
                assertEquals("ZH-CN plural $name must only have quantity=other", setOf("other"), zhForms!!.keys)
                val expectedPh = placeholderRegex.findAll(enForms.getValue("other")).map { it.value }.toSet()
                val actualPh = placeholderRegex.findAll(zhForms.getValue("other")).map { it.value }.toSet()
                assertEquals("Placeholder mismatch in plural $name", expectedPh, actualPh)
                assertTrue("Unused plural R.plurals.$name", Regex("R\\.plurals\\.$name\\b").containsMatchIn(code))
            } else {
                val enText = enTexts.strings.getValue(name)
                val zhText = zhTexts.strings[name]
                assertNotNull("Missing string $name in ZH-CN", zhText)
                val expectedPh = placeholderRegex.findAll(enText).map { it.value }.toSet()
                val actualPh = placeholderRegex.findAll(zhText!!).map { it.value }.toSet()
                assertEquals("Placeholder mismatch in string $name", expectedPh, actualPh)
                assertTrue("Unused string R.string.$name", Regex("R\\.string\\.$name\\b").containsMatchIn(code))
            }
        }
    }
}
