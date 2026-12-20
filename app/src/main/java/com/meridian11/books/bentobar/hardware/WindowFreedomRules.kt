package com.meridian11.books.bentobar.hardware

import androidx.compose.runtime.Immutable
import com.meridian11.books.bentobar.bar.BarRules
import java.util.Locale

/**
 * Pure models, validators, parsers, and shell command builders for native Root
 * desktop window freedom (global resizable/multi-window/freeform flags, per-app
 * `am compat` overrides, live task resize unlocking, and Magisk `service.d` persistence).
 */
object WindowFreedomRules {
    const val CONFIG_DIR = "/data/adb/gb_window"
    const val CONFIG_FILE = "$CONFIG_DIR/config.env"
    const val APPS_FILE = "$CONFIG_DIR/apps.list"
    const val BOOT_SCRIPT = "/data/adb/service.d/gb_window_freedom.sh"

    const val KEY_FORCE_RESIZABLE = "force_resizable_activities"
    const val KEY_NON_RESIZABLE_MULTI_WINDOW = "enable_non_resizable_multi_window"
    const val KEY_FREEFORM_SUPPORT = "enable_freeform_support"
    const val KEY_FORCE_DESKTOP_EXTERNAL = "force_desktop_mode_on_external_displays"
    const val KEY_IGNORE_ORIENTATION = "ignore_orientation"

    val ALLOWED_GLOBAL_KEYS = setOf(
        KEY_FORCE_RESIZABLE,
        KEY_NON_RESIZABLE_MULTI_WINDOW,
        KEY_FREEFORM_SUPPORT,
        KEY_FORCE_DESKTOP_EXTERNAL,
        KEY_IGNORE_ORIENTATION,
    )

    private val SAFE_PKG_RE = Regex("^[a-zA-Z0-9._]{3,128}$")

    private val PROTECTED_PACKAGES = setOf(
        "android",
        "com.meridian11.books.bentobar",
        "com.google.android.apps.nexuslauncher",
        "com.android.launcher3",
    )

    private val TOP_RESUMED_RE = Regex("""topResumedActivity=ActivityRecord\{[^}]*\bu\d+\s+([a-zA-Z0-9._]+)/[^\s}]+\s+t(\d+)""")
    private val STACK_TASK_RE = Regex("""taskId=(\d+):\s+([a-zA-Z0-9._]+)/[^\s]+\s+.*visible=true""")

    @Immutable
    data class GlobalWindowConfig(
        val forceResizable: Boolean = false,
        val nonResizableMultiWindow: Boolean = false,
        val freeformSupport: Boolean = false,
        val forceDesktopExternal: Boolean = false,
        val ignoreOrientation: Boolean = true,
    ) {
        val enabledCount: Int
            get() = listOf(
                forceResizable,
                nonResizableMultiWindow,
                freeformSupport,
                forceDesktopExternal,
                ignoreOrientation,
            ).count { it }

        fun withFlag(key: String, on: Boolean): GlobalWindowConfig = when (key) {
            KEY_FORCE_RESIZABLE -> copy(forceResizable = on)
            KEY_NON_RESIZABLE_MULTI_WINDOW -> copy(nonResizableMultiWindow = on)
            KEY_FREEFORM_SUPPORT -> copy(freeformSupport = on)
            KEY_FORCE_DESKTOP_EXTERNAL -> copy(forceDesktopExternal = on)
            KEY_IGNORE_ORIENTATION -> copy(ignoreOrientation = on)
            else -> this
        }
    }

    enum class AppWindowPreset(val cli: String, val changes: List<String>) {
        UNLOCK_ALL(
            "unlock_all",
            listOf(
                "FORCE_RESIZE_APP",
                "OVERRIDE_MIN_ASPECT_RATIO",
                "OVERRIDE_MIN_ASPECT_RATIO_LARGE",
                "OVERRIDE_ENABLE_COMPAT_IGNORE_REQUESTED_ORIENTATION",
                "OVERRIDE_ANY_ORIENTATION_TO_USER",
                "OVERRIDE_USE_DISPLAY_LANDSCAPE_NATURAL_ORIENTATION",
            ),
        ),
        RESIZE_ONLY(
            "resize_only",
            listOf("FORCE_RESIZE_APP"),
        ),
        FULLSCREEN_RATIO(
            "fullscreen_ratio",
            listOf(
                "FORCE_RESIZE_APP",
                "OVERRIDE_MIN_ASPECT_RATIO",
                "OVERRIDE_MIN_ASPECT_RATIO_LARGE",
            ),
        ),
        FORCE_LANDSCAPE(
            "force_landscape",
            listOf(
                "FORCE_RESIZE_APP",
                "OVERRIDE_ENABLE_COMPAT_IGNORE_REQUESTED_ORIENTATION",
                "OVERRIDE_ANY_ORIENTATION_TO_USER",
                "OVERRIDE_USE_DISPLAY_LANDSCAPE_NATURAL_ORIENTATION",
            ),
        );

        companion object {
            fun fromCli(raw: String?): AppWindowPreset =
                entries.firstOrNull { it.cli.equals(raw?.trim(), ignoreCase = true) } ?: UNLOCK_ALL
        }
    }

    @Immutable
    data class AppWindowOverride(
        val pkg: String,
        val preset: AppWindowPreset,
    )

    @Immutable
    data class ForegroundTask(
        val taskId: Int,
        val pkg: String,
    )

    @Immutable
    data class WindowFreedomSnapshot(
        val checked: Boolean = false,
        val busy: Boolean = false,
        val suGranted: Boolean = false,
        val bootScriptInstalled: Boolean = false,
        val global: GlobalWindowConfig = GlobalWindowConfig(),
        val foreground: ForegroundTask? = null,
        val overrides: List<AppWindowOverride> = emptyList(),
        val statusMessage: String = "",
        val statusOk: Boolean = true,
        val lastUpdatedMs: Long = 0L,
    )

    fun isValidPackage(pkg: String): Boolean {
        val clean = pkg.trim()
        if (!SAFE_PKG_RE.matches(clean)) return false
        if ('.' !in clean || ':' in clean) return false
        if (clean in PROTECTED_PACKAGES) return false
        if (BarRules.isSystemUiPackage(clean)) return false
        return true
    }

    fun isValidTaskId(taskId: Int): Boolean = taskId > 0

    fun parseGlobalBool(raw: String?): Boolean {
        val v = raw?.trim()?.lowercase(Locale.US) ?: return false
        return v == "1" || v == "true"
    }

    fun parseIgnoreOrientation(raw: String?): Boolean =
        raw?.contains("true", ignoreCase = true) == true

    fun parseForegroundTask(topText: String): ForegroundTask? {
        for (line in topText.lineSequence()) {
            val m = TOP_RESUMED_RE.find(line) ?: continue
            val pkg = m.groupValues[1].trim()
            val taskId = m.groupValues[2].toIntOrNull() ?: continue
            if (isValidPackage(pkg) && isValidTaskId(taskId)) {
                return ForegroundTask(taskId = taskId, pkg = pkg)
            }
        }
        val candidates = ArrayList<ForegroundTask>()
        for (line in topText.lineSequence()) {
            val m = STACK_TASK_RE.find(line) ?: continue
            val taskId = m.groupValues[1].toIntOrNull() ?: continue
            val pkg = m.groupValues[2].trim()
            if (isValidPackage(pkg) && isValidTaskId(taskId)) {
                candidates.add(ForegroundTask(taskId = taskId, pkg = pkg))
            }
        }
        return candidates.lastOrNull()
    }

    fun parseOverridesFile(text: String): List<AppWindowOverride> {
        val map = LinkedHashMap<String, AppWindowOverride>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val pkg = line.substring(0, eq).trim()
            val presetRaw = line.substring(eq + 1).trim()
            if (!isValidPackage(pkg)) continue
            map[pkg] = AppWindowOverride(pkg = pkg, preset = AppWindowPreset.fromCli(presetRaw))
        }
        return map.values.toList()
    }

    fun parseProbeOutput(stdout: String, nowMs: Long = 0L): WindowFreedomSnapshot {
        val sections = HardwareParser.splitSections(stdout)
        val meta = HardwareParser.parseKv(sections["META"].orEmpty())
        val suOk = HardwareParser.parseBool(meta["su_ok"], false)
        if (!suOk) {
            return WindowFreedomSnapshot(checked = true, suGranted = false, lastUpdatedMs = nowMs)
        }
        val g = HardwareParser.parseKv(sections["GLOBAL"].orEmpty())
        val global = GlobalWindowConfig(
            forceResizable = parseGlobalBool(g[KEY_FORCE_RESIZABLE]),
            nonResizableMultiWindow = parseGlobalBool(g[KEY_NON_RESIZABLE_MULTI_WINDOW]),
            freeformSupport = parseGlobalBool(g[KEY_FREEFORM_SUPPORT]),
            forceDesktopExternal = parseGlobalBool(g[KEY_FORCE_DESKTOP_EXTERNAL]),
            ignoreOrientation = parseIgnoreOrientation(sections["ORIENT"]),
        )
        val fg = parseForegroundTask(sections["TOP"].orEmpty())
        val overrides = parseOverridesFile(sections["APPS"].orEmpty())
        return WindowFreedomSnapshot(
            checked = true,
            suGranted = true,
            bootScriptInstalled = HardwareParser.parseBool(meta["boot_script"], false),
            global = global,
            foreground = fg,
            overrides = overrides,
            lastUpdatedMs = nowMs,
        )
    }

    val PROBE_SCRIPT: String = """
        echo "===META==="
        echo "su_ok=1"
        if [ -f "$BOOT_SCRIPT" ]; then echo "boot_script=1"; else echo "boot_script=0"; fi
        echo "===GLOBAL==="
        echo "$KEY_FORCE_RESIZABLE=${'$'}(settings get global $KEY_FORCE_RESIZABLE 2>/dev/null)"
        echo "$KEY_NON_RESIZABLE_MULTI_WINDOW=${'$'}(settings get global $KEY_NON_RESIZABLE_MULTI_WINDOW 2>/dev/null)"
        echo "$KEY_FREEFORM_SUPPORT=${'$'}(settings get global $KEY_FREEFORM_SUPPORT 2>/dev/null)"
        echo "$KEY_FORCE_DESKTOP_EXTERNAL=${'$'}(settings get global $KEY_FORCE_DESKTOP_EXTERNAL 2>/dev/null)"
        echo "===ORIENT==="
        cmd window get-ignore-orientation-request 2>/dev/null
        echo "===TOP==="
        dumpsys activity activities 2>/dev/null | grep -E "topResumedActivity=" | head -n 8
        am stack list 2>/dev/null | grep "visible=true" | tail -n 12
        echo "===APPS==="
        [ -r "$APPS_FILE" ] && cat "$APPS_FILE" 2>/dev/null
        exit 0
    """.trimIndent()

    val BOOT_SCRIPT_BODY: String = """
        #!/system/bin/sh
        CFG="$CONFIG_FILE"
        APPS="$APPS_FILE"
        i=0
        while [ "${'$'}i" -lt 60 ]; do
            [ "${'$'}(getprop sys.boot_completed 2>/dev/null)" = "1" ] && break
            i=${'$'}((i + 1))
            sleep 1
        done
        sleep 2
        if [ -r "${'$'}CFG" ]; then
            while IFS='=' read -r k v; do
                case "${'$'}k" in
                    $KEY_FORCE_RESIZABLE|$KEY_NON_RESIZABLE_MULTI_WINDOW|$KEY_FREEFORM_SUPPORT|$KEY_FORCE_DESKTOP_EXTERNAL)
                        [ "${'$'}v" = "1" ] || [ "${'$'}v" = "0" ] && settings put global "${'$'}k" "${'$'}v"
                        ;;
                    $KEY_IGNORE_ORIENTATION)
                        if [ "${'$'}v" = "1" ]; then cmd window set-ignore-orientation-request true
                        elif [ "${'$'}v" = "0" ]; then cmd window set-ignore-orientation-request false
                        fi
                        ;;
                esac
            done < "${'$'}CFG"
        fi
        if [ -r "${'$'}APPS" ]; then
            while IFS='=' read -r pkg preset; do
                [ -z "${'$'}pkg" ] && continue
                case "${'$'}preset" in
                    unlock_all)
                        am compat enable --no-kill FORCE_RESIZE_APP "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_MIN_ASPECT_RATIO "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_MIN_ASPECT_RATIO_LARGE "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_ENABLE_COMPAT_IGNORE_REQUESTED_ORIENTATION "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_ANY_ORIENTATION_TO_USER "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_USE_DISPLAY_LANDSCAPE_NATURAL_ORIENTATION "${'$'}pkg" >/dev/null 2>&1
                        ;;
                    resize_only)
                        am compat enable --no-kill FORCE_RESIZE_APP "${'$'}pkg" >/dev/null 2>&1
                        ;;
                    fullscreen_ratio)
                        am compat enable --no-kill FORCE_RESIZE_APP "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_MIN_ASPECT_RATIO "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_MIN_ASPECT_RATIO_LARGE "${'$'}pkg" >/dev/null 2>&1
                        ;;
                    force_landscape)
                        am compat enable --no-kill FORCE_RESIZE_APP "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_ENABLE_COMPAT_IGNORE_REQUESTED_ORIENTATION "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_ANY_ORIENTATION_TO_USER "${'$'}pkg" >/dev/null 2>&1
                        am compat enable --no-kill OVERRIDE_USE_DISPLAY_LANDSCAPE_NATURAL_ORIENTATION "${'$'}pkg" >/dev/null 2>&1
                        ;;
                esac
            done < "${'$'}APPS"
        fi
    """.trimIndent()

    private fun b(v: Boolean): String = if (v) "1" else "0"

    private fun formatConfigEnv(cfg: GlobalWindowConfig): String = buildString {
        append(KEY_FORCE_RESIZABLE).append('=').append(b(cfg.forceResizable)).append('\n')
        append(KEY_NON_RESIZABLE_MULTI_WINDOW).append('=').append(b(cfg.nonResizableMultiWindow)).append('\n')
        append(KEY_FREEFORM_SUPPORT).append('=').append(b(cfg.freeformSupport)).append('\n')
        append(KEY_FORCE_DESKTOP_EXTERNAL).append('=').append(b(cfg.forceDesktopExternal)).append('\n')
        append(KEY_IGNORE_ORIENTATION).append('=').append(b(cfg.ignoreOrientation)).append('\n')
    }

    private fun formatAppsList(overrides: List<AppWindowOverride>): String = buildString {
        overrides.filter { isValidPackage(it.pkg) }.distinctBy { it.pkg }.forEach {
            append(it.pkg).append('=').append(it.preset.cli).append('\n')
        }
    }

    private fun appendPersistBlock(sb: StringBuilder, cfg: GlobalWindowConfig, overrides: List<AppWindowOverride>) {
        sb.append("mkdir -p ").append(CONFIG_DIR).append(" /data/adb/service.d\n")
        sb.append("cat <<'GB_WIN_CFG' > ").append(CONFIG_FILE).append('\n')
        sb.append(formatConfigEnv(cfg))
        sb.append("GB_WIN_CFG\n")
        sb.append("cat <<'GB_WIN_APPS' > ").append(APPS_FILE).append('\n')
        sb.append(formatAppsList(overrides))
        sb.append("GB_WIN_APPS\n")
        sb.append("cat <<'GB_WIN_BOOT' > ").append(BOOT_SCRIPT).append('\n')
        sb.append(BOOT_SCRIPT_BODY).append('\n')
        sb.append("GB_WIN_BOOT\n")
        sb.append("chmod 755 ").append(BOOT_SCRIPT).append('\n')
    }

    fun buildSetGlobalCmd(
        key: String,
        on: Boolean,
        fullGlobal: GlobalWindowConfig,
        overrides: List<AppWindowOverride>,
    ): String? {
        if (key !in ALLOWED_GLOBAL_KEYS) return null
        val sb = StringBuilder()
        if (key == KEY_IGNORE_ORIENTATION) {
            sb.append("cmd window set-ignore-orientation-request ").append(if (on) "true" else "false").append('\n')
        } else {
            sb.append("settings put global ").append(key).append(' ').append(b(on)).append('\n')
        }
        val nextGlobal = fullGlobal.withFlag(key, on)
        appendPersistBlock(sb, nextGlobal, overrides)
        sb.append("echo OK")
        return sb.toString()
    }

    fun buildApplyAllGlobalCmd(enable: Boolean, overrides: List<AppWindowOverride>): String {
        val next = GlobalWindowConfig(
            forceResizable = enable,
            nonResizableMultiWindow = enable,
            freeformSupport = enable,
            forceDesktopExternal = enable,
            ignoreOrientation = enable,
        )
        val sb = StringBuilder()
        val v = b(enable)
        sb.append("settings put global ").append(KEY_FORCE_RESIZABLE).append(' ').append(v).append('\n')
        sb.append("settings put global ").append(KEY_NON_RESIZABLE_MULTI_WINDOW).append(' ').append(v).append('\n')
        sb.append("settings put global ").append(KEY_FREEFORM_SUPPORT).append(' ').append(v).append('\n')
        sb.append("settings put global ").append(KEY_FORCE_DESKTOP_EXTERNAL).append(' ').append(v).append('\n')
        sb.append("cmd window set-ignore-orientation-request ").append(if (enable) "true" else "false").append('\n')
        appendPersistBlock(sb, next, overrides)
        sb.append("echo OK")
        return sb.toString()
    }

    fun buildUnlockAppCmd(
        pkg: String,
        preset: AppWindowPreset,
        taskId: Int?,
        global: GlobalWindowConfig,
        nextOverrides: List<AppWindowOverride>,
    ): String? {
        val clean = pkg.trim()
        if (!isValidPackage(clean)) return null
        val sb = StringBuilder()
        sb.append("am compat reset-all --no-kill ").append(clean).append(" >/dev/null 2>&1 || true\n")
        for (change in preset.changes) {
            sb.append("am compat enable --no-kill ").append(change).append(' ').append(clean).append(" >/dev/null 2>&1 || true\n")
        }
        if (taskId != null && isValidTaskId(taskId)) {
            sb.append("cmd activity task resizeable ").append(taskId).append(" 3 >/dev/null 2>&1 || true\n")
        }
        appendPersistBlock(sb, global, nextOverrides)
        sb.append("echo OK")
        return sb.toString()
    }

    fun buildResetAppCmd(
        pkg: String,
        global: GlobalWindowConfig,
        nextOverrides: List<AppWindowOverride>,
    ): String? {
        val clean = pkg.trim()
        if (!isValidPackage(clean)) return null
        val sb = StringBuilder()
        sb.append("am compat reset-all --no-kill ").append(clean).append(" >/dev/null 2>&1 || true\n")
        appendPersistBlock(sb, global, nextOverrides)
        sb.append("echo OK")
        return sb.toString()
    }
}
