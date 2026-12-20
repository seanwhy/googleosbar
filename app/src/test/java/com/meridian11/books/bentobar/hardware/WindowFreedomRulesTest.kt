package com.meridian11.books.bentobar.hardware

import com.meridian11.books.bentobar.hardware.WindowFreedomRules.AppWindowOverride
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.AppWindowPreset
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.GlobalWindowConfig
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WindowFreedomRulesTest {
    @After
    fun tearDown() {
        WindowFreedomController.resetForTest()
    }

    @Test
    fun validatesPackagesStrictlyAndProtectsSystemApps() {
        assertTrue(WindowFreedomRules.isValidPackage("com.example.reader"))
        assertTrue(WindowFreedomRules.isValidPackage("org.demo.app_1"))
        assertFalse(WindowFreedomRules.isValidPackage("android"))
        assertFalse(WindowFreedomRules.isValidPackage("com.meridian11.books.bentobar"))
        assertFalse(WindowFreedomRules.isValidPackage("com.google.android.apps.nexuslauncher"))
        assertFalse(WindowFreedomRules.isValidPackage("com.android.launcher3"))
        assertFalse(WindowFreedomRules.isValidPackage("com.example.app; rm -rf /"))
        assertFalse(WindowFreedomRules.isValidPackage("com.example.app:remote"))
        assertFalse(WindowFreedomRules.isValidPackage("noperiod"))
        assertFalse(WindowFreedomRules.isValidPackage(""))
    }

    @Test
    fun parsesProbeOutputAndPicksEligibleForegroundTask() {
        val sample = """
            ===META===
            su_ok=1
            boot_script=1
            ===GLOBAL===
            force_resizable_activities=1
            enable_non_resizable_multi_window=1
            enable_freeform_support=null
            force_desktop_mode_on_external_displays=0
            ===ORIENT===
            ignoreOrientationRequest true for displayId=0
            ===TOP===
                  topResumedActivity=ActivityRecord{111 u10 com.meridian11.books.bentobar/.ui.MainActivity t1000010}
                  topResumedActivity=ActivityRecord{222 u10 com.google.android.apps.nexuslauncher/.NexusLauncherActivity t1000001}
                  topResumedActivity=ActivityRecord{333 u10 com.example.reader/.MainActivity t1000125}
                  topResumedActivity=ActivityRecord{444 u10 com.example.other/.Home t1000099}
            ===APPS===
            com.example.reader=unlock_all
            com.example.video=force_landscape
            bad;pkg=unlock_all
        """.trimIndent()

        val snap = WindowFreedomRules.parseProbeOutput(sample, nowMs = 1234L)
        assertTrue(snap.checked)
        assertTrue(snap.suGranted)
        assertTrue(snap.bootScriptInstalled)
        assertTrue(snap.global.forceResizable)
        assertTrue(snap.global.nonResizableMultiWindow)
        assertFalse(snap.global.freeformSupport)
        assertFalse(snap.global.forceDesktopExternal)
        assertTrue(snap.global.ignoreOrientation)
        assertEquals(3, snap.global.enabledCount)
        assertEquals("com.example.reader", snap.foreground?.pkg)
        assertEquals(1000125, snap.foreground?.taskId)
        assertEquals(2, snap.overrides.size)
        assertEquals(AppWindowPreset.FORCE_LANDSCAPE, snap.overrides[1].preset)
    }

    @Test
    fun fallsBackToStackListBottomToTopWhenTopResumedMissing() {
        val stackOnly = """
              taskId=1000088: com.example.first/.Main visible=true topActivity=ComponentInfo{com.example.second/.Main}
              taskId=1000121: com.example.second/.Main visible=true topActivity=ComponentInfo{com.example.second/.Main}
              taskId=1000001: com.google.android.apps.nexuslauncher/.NexusLauncherActivity visible=true topActivity=ComponentInfo{com.google.android.apps.nexuslauncher/.NexusLauncherActivity}
        """.trimIndent()

        val fg = WindowFreedomRules.parseForegroundTask(stackOnly)
        assertNotNull(fg)
        assertEquals("com.example.second", fg?.pkg)
        assertEquals(1000121, fg?.taskId)
    }

    @Test
    fun buildsValidatedCommandsWithNoKillAndBootScriptPersistence() {
        val global = GlobalWindowConfig(forceResizable = true, ignoreOrientation = true)
        val overrides = listOf(AppWindowOverride("com.example.reader", AppWindowPreset.FULLSCREEN_RATIO))

        val setCmd = WindowFreedomRules.buildSetGlobalCmd(WindowFreedomRules.KEY_FREEFORM_SUPPORT, true, global, overrides)
        assertNotNull(setCmd)
        assertTrue(setCmd!!.contains("settings put global enable_freeform_support 1"))
        assertTrue(setCmd.contains("enable_freeform_support=1"))
        assertTrue(setCmd.contains(WindowFreedomRules.BOOT_SCRIPT))
        assertTrue(setCmd.contains("chmod 755 ${WindowFreedomRules.BOOT_SCRIPT}"))
        assertNull(WindowFreedomRules.buildSetGlobalCmd("unknown_key", true, global, overrides))

        val unlockCmd = WindowFreedomRules.buildUnlockAppCmd(
            pkg = "com.example.reader",
            preset = AppWindowPreset.FULLSCREEN_RATIO,
            taskId = 1000125,
            global = global,
            nextOverrides = overrides,
        )
        assertNotNull(unlockCmd)
        assertTrue(unlockCmd!!.contains("am compat reset-all --no-kill com.example.reader"))
        assertTrue(unlockCmd.contains("am compat enable --no-kill FORCE_RESIZE_APP com.example.reader"))
        assertTrue(unlockCmd.contains("am compat enable --no-kill OVERRIDE_MIN_ASPECT_RATIO_LARGE com.example.reader"))
        assertTrue(unlockCmd.contains("cmd activity task resizeable 1000125 3"))

        assertNull(WindowFreedomRules.buildUnlockAppCmd("bad;cmd", AppWindowPreset.UNLOCK_ALL, 1, global, emptyList()))

        val resetCmd = WindowFreedomRules.buildResetAppCmd("com.example.reader", global, emptyList())
        assertNotNull(resetCmd)
        assertTrue(resetCmd!!.contains("am compat reset-all --no-kill com.example.reader"))
        assertFalse(resetCmd.contains("com.example.reader=fullscreen_ratio"))
    }

    @Test
    fun controllerUnlocksForegroundTaskViaFakeRunner() {
        val ran = mutableListOf<String>()
        WindowFreedomController.setRunnerForTest(object : ShellRunner {
            override fun run(script: String, timeoutMs: Long): ShellResult {
                ran.add(script)
                return if (script.contains("===META===")) {
                    ShellResult(
                        0,
                        """
                        ===META===
                        su_ok=1
                        boot_script=0
                        ===GLOBAL===
                        force_resizable_activities=0
                        enable_non_resizable_multi_window=0
                        enable_freeform_support=0
                        force_desktop_mode_on_external_displays=0
                        ===ORIENT===
                        ignoreOrientationRequest true for displayId=0
                        ===TOP===
                        topResumedActivity=ActivityRecord{777 u10 com.example.notes/.Editor t1000200}
                        ===APPS===
                        """.trimIndent(),
                        "",
                    )
                } else {
                    ShellResult(0, "OK", "")
                }
            }
        })

        var callbackOk = false
        var callbackPkg = ""
        WindowFreedomController.unlockForegroundNow(AppWindowPreset.UNLOCK_ALL) { ok, pkg ->
            callbackOk = ok
            callbackPkg = pkg
        }

        assertTrue(callbackOk)
        assertEquals("com.example.notes", callbackPkg)
        assertTrue(ran.any { it.contains("cmd activity task resizeable 1000200 3") })
        assertTrue(WindowFreedomController.snapshot.value.overrides.any { it.pkg == "com.example.notes" })
    }

    @Test
    fun windowStringsArePrefixedAndReferenced() {
        val code = File("src/main/java").walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }
        val names = Regex("""<string name="([^"]+)"""").findAll(File("src/main/res/values/strings_window.xml").readText())
            .map { it.groupValues[1] }
            .toList()
        assertTrue(names.isNotEmpty())
        for (name in names) {
            assertTrue("$name must start with window_", name.startsWith("window_"))
            assertTrue("R.string.$name is unused", Regex("R\\.string\\.$name\\b").containsMatchIn(code))
        }
    }
}
