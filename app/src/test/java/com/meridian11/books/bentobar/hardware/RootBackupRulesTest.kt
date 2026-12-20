package com.meridian11.books.bentobar.hardware

import com.meridian11.books.bentobar.items.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RootBackupRulesTest {
    @Test fun validatorsAcceptSafeInputsAndRejectInjection() {
        assertTrue(RootBackupRules.isValidRemoteName("nas"))
        assertTrue(RootBackupRules.isValidRemoteName("gdrive-main_1"))
        listOf("", "   ", "-bad", "nas;rm", "nas/sub", "a".repeat(33)).forEach {
            assertFalse("Expected invalid remote '$it'", RootBackupRules.isValidRemoteName(it))
        }

        assertTrue(RootBackupRules.isValidSubpath("googlebook-backup"))
        assertTrue(RootBackupRules.isValidSubpath("backups/googlebook/v1"))
        listOf("", "/abs", "../escape", "bad;cmd", "a b", "x".repeat(129)).forEach {
            assertFalse("Expected invalid subpath '$it'", RootBackupRules.isValidSubpath(it))
        }

        assertTrue(RootBackupRules.isValidExtraPath("/data/adb/custom"))
        assertTrue(RootBackupRules.isValidExtraPath("/storage/emulated/10/Documents/notes"))
        listOf(
            "",
            "relative/path",
            "/data/../etc",
            "/data/adb/gb_backup",
            "/data/adb/gb_backup/bin",
            "/tmp/bad;id",
        ).forEach {
            assertFalse("Expected invalid extra path '$it'", RootBackupRules.isValidExtraPath(it))
        }
    }

    @Test fun parseRcloneRemotesExtractsSectionNamesOnly() {
        val raw = """
            [nas]
            type = sftp
            pass = SUPER_SECRET
            [cloud_1]
            type = drive
            token = {"access_token":"secret"}
            [invalid remote]
        """.trimIndent()
        assertEquals(listOf("nas", "cloud_1"), RootBackupRules.parseRcloneRemotes(raw))
    }

    @Test fun sanitizeLogLineRedactsCredentials() {
        assertEquals("auth=Bearer [REDACTED]", RootBackupRules.sanitizeLogLine("auth=Bearer abc.def.ghi"))
        assertEquals("tok=ya29.[REDACTED]", RootBackupRules.sanitizeLogLine("tok=ya29.secretToken99"))
        assertEquals("pass = [REDACTED]", RootBackupRules.sanitizeLogLine("pass = myObscuredPass"))
        assertEquals("RESTIC_PASSWORD=[REDACTED]", RootBackupRules.sanitizeLogLine("RESTIC_PASSWORD=topsecret"))
        assertEquals("client_secret: [REDACTED]", RootBackupRules.sanitizeLogLine("client_secret: xyz123"))
    }

    @Test fun parseProbeOutputHandlesNoSuAndPopulatedSnapshot() {
        val noSu = RootBackupRules.parseProbeOutput("===META===\nsu_ok=0\n", nowMs = 100L)
        assertTrue(noSu.checked)
        assertFalse(noSu.suGranted)
        assertEquals("BK no su", RootBackupRules.buildBarSummary(noSu).text)

        val raw = """
            ===META===
            su_ok=1
            runner_installed=1
            scheduler_installed=1
            scheduler_running=1
            running_now=0
            password_exists=1
            rclone_conf_exists=1
            ===BINS===
            restic_version=0.20.0
            rclone_version=v1.76.1
            ===GATES===
            ac_powered=1
            wifi_connected=1
            ===REMOTES===
            [nas]
            [cloud]
            ===CONFIG===
            SCHEDULE_ENABLED=1
            REQUIRE_AC=1
            REQUIRE_WIFI=1
            MIN_INTERVAL_HOURS=20
            KEEP_DAILY=7
            KEEP_WEEKLY=4
            KEEP_MONTHLY=3
            NAS_ENABLED=1
            NAS_REMOTE=nas
            NAS_SUBPATH=gb-nas
            CLOUD_ENABLED=1
            CLOUD_REMOTE=cloud
            CLOUD_SUBPATH=gb-cloud
            CLOUD_PROXY_MODE=auto
            ===STATE===
            LAST_RUN_EPOCH=1000
            LAST_OK_EPOCH=1000
            LAST_STATUS=ok
            LAST_DURATION_SEC=14
            NAS_STATUS=ok
            NAS_SNAPSHOTS=5
            CLOUD_STATUS=ok
            CLOUD_SNAPSHOTS=5
            LAST_MESSAGE=Completed 2 target(s) in 14 s
            ===EXTRA===
            /data/adb/custom
            # ignored
            ../bad
            ===LOG===
            [2026-12-20 22:00:00] Starting backup
            [2026-12-20 22:00:01] Authorization: Bearer leakedTok
        """.trimIndent()
        val snap = RootBackupRules.parseProbeOutput(raw, nowMs = 2000L)
        assertTrue(snap.suGranted)
        assertTrue(snap.binsReady)
        assertTrue(snap.schedulerRunning)
        assertTrue(snap.acPowered)
        assertTrue(snap.wifiConnected)
        assertEquals(listOf("nas", "cloud"), snap.configuredRemotes)
        assertEquals("gb-nas", snap.config.nasSubpath)
        assertEquals(5, snap.runState.nasSnapshots)
        assertEquals(listOf("/data/adb/custom"), snap.extraPaths)
        assertFalse(snap.recentLogs.last().contains("leakedTok"))
        assertEquals("BK ok", RootBackupRules.buildBarSummary(snap).text)

        assertEquals("BK run", RootBackupRules.buildBarSummary(snap.copy(runningNow = true)).text)
        assertEquals(
            Tone.ALERT,
            RootBackupRules.buildBarSummary(snap.copy(runState = snap.runState.copy(lastStatus = "error"))).tone,
        )
        assertEquals(
            "BK cfg",
            RootBackupRules.buildBarSummary(snap.copy(resticVersion = "")).text,
        )
    }

    @Test fun runnerAndInstallScriptsContainRequiredAndroid17Guards() {
        val runner = RootBackupRules.RUNNER_SCRIPT_BODY
        assertTrue("unshare -m" in runner)
        assertTrue("mount -t overlay" in runner)
        assertTrue("SSL_CERT_DIR" in runner)
        assertTrue("NO_PROXY=\"*\"" in runner)
        assertTrue("AC|USB|Wireless|Dock" in runner)
        assertTrue("--keep-daily" in runner)
        assertTrue("--keep-weekly" in runner)
        assertTrue("--keep-monthly" in runner)
        assertTrue("RESOLV_SRC" in runner)

        val install = RootBackupRules.buildInstallScriptsCommand()
        assertTrue("\nEOF_BKP_RUN\n" in install)
        assertTrue("\nEOF_BKP_EX\n" in install)
        assertTrue("\nEOF_BKP_SCH\n" in install)
        assertTrue("\nEOF_BKP_DCFG\n" in install)

        assertNull(RootBackupRules.buildSaveConfigCommand(RootBackupRules.BackupConfig(nasRemote = "bad;cmd")))
        assertNull(RootBackupRules.buildSaveConfigCommand(RootBackupRules.BackupConfig(cloudSubpath = "../x")))
        assertNotNull(RootBackupRules.buildSaveConfigCommand(RootBackupRules.BackupConfig()))
        assertNull(RootBackupRules.buildSaveExtraPathsCommand(listOf("/data/../etc")))
        assertNotNull(RootBackupRules.buildSaveExtraPathsCommand(listOf("/data/adb/custom")))
    }

    @Test fun formatAgeHandlesEdges() {
        assertEquals("--", RootBackupRules.formatAge(0L, 1000L))
        assertEquals("<1m", RootBackupRules.formatAge(970L, 1000L))
        assertEquals("5m", RootBackupRules.formatAge(700L, 1000L))
        assertEquals("2h", RootBackupRules.formatAge(1000L, 8_200L))
        assertEquals("3d", RootBackupRules.formatAge(1000L, 1000L + 3L * 86_400L))
    }

    @Test fun sourceFilesContainNoHanAndStringsAreReferenced() {
        val han = Regex("""[\u4e00-\u9fff\u3400-\u4dbf]""")
        for (name in listOf("RootBackupRules.kt", "RootBackupController.kt", "RootBackupItem.kt", "RootBackupUi.kt")) {
            val file = File("src/main/java/com/meridian11/books/bentobar/hardware/$name")
            assertTrue("Missing $file", file.isFile)
            assertFalse("$name must not contain Han characters", han.containsMatchIn(file.readText()))
        }

        val xmlFile = File("src/main/res/values/strings_rootbackup.xml")
        assertTrue("Missing $xmlFile", xmlFile.isFile)
        val keys = Regex("""<string\s+name="([^"]+)"""").findAll(xmlFile.readText()).map { it.groupValues[1] }.toList()
        val allKotlin = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        val unreferenced = keys.filter { "R.string.$it" !in allKotlin }
        assertEquals("Unreferenced strings in strings_rootbackup.xml", emptyList<String>(), unreferenced)
    }
}
