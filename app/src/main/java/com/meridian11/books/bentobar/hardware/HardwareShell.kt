package com.meridian11.books.bentobar.hardware

import java.util.concurrent.TimeUnit

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
)

interface ShellRunner {
    fun run(script: String, timeoutMs: Long = 5_000L): ShellResult
}

/**
 * Executes privileged commands via Magisk/KernelSU `su -c` with concurrent stream draining
 * and a hard timeout so UI refreshers or CLI tools can never hang a worker thread.
 */
object SuShellRunner : ShellRunner {
    override fun run(script: String, timeoutMs: Long): ShellResult {
        var proc: Process? = null
        return try {
            proc = ProcessBuilder("su", "-c", script)
                .redirectErrorStream(false)
                .start()

            val stdoutBuf = StringBuilder()
            val stderrBuf = StringBuilder()

            val outThread = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().use { r ->
                        val chunk = CharArray(2048)
                        while (true) {
                            val n = r.read(chunk)
                            if (n < 0) break
                            if (stdoutBuf.length < 32_768) {
                                stdoutBuf.append(chunk, 0, minOf(n, 32_768 - stdoutBuf.length))
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            val errThread = Thread {
                runCatching {
                    proc.errorStream.bufferedReader().use { r ->
                        val chunk = CharArray(1024)
                        while (true) {
                            val n = r.read(chunk)
                            if (n < 0) break
                            if (stderrBuf.length < 8_192) {
                                stderrBuf.append(chunk, 0, minOf(n, 8_192 - stderrBuf.length))
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
            if (!finished) {
                proc.destroyForcibly()
                outThread.join(250)
                errThread.join(250)
                return ShellResult(-124, stdoutBuf.toString(), "timeout")
            }

            outThread.join(500)
            errThread.join(500)
            ShellResult(proc.exitValue(), stdoutBuf.toString(), stderrBuf.toString())
        } catch (t: Throwable) {
            runCatching { proc?.destroyForcibly() }
            ShellResult(-1, "", t.javaClass.simpleName)
        }
    }
}

object HardwareCommands {
    const val TP_PRIMARY = "/system/bin/gb_touchpad_ctl"
    const val TP_FALLBACK = "/data/adb/modules/gb_touchpad/system/bin/gb_touchpad_ctl"

    const val AWAKE_PRIMARY = "/system/bin/gb_awake"
    const val AWAKE_FALLBACK = "/data/adb/modules/gb_awake/system/bin/gb_awake"

    const val LIGHTBAR_PRIMARY = "/system/bin/gb_lightbar"
    const val LIGHTBAR_FALLBACK = "/data/adb/modules/gb_lightbar/system/bin/gb_lightbar"

    const val POWER_PRIMARY = "/system/bin/gb_power"
    const val POWER_FALLBACK = "/data/adb/modules/gb_power/system/bin/gb_power"

    const val ETH_PRIMARY = "/system/bin/gb_eth"
    const val ETH_FALLBACK = "/data/adb/modules/gb_ethernet/system/bin/gb_eth"

    const val KBD_GRAB_PRIMARY = "/system/bin/gb_kbd_grab"
    const val KBD_GRAB_FALLBACK = "/data/adb/modules/gb_touchpad/system/bin/gb_kbd_grab"

    /**
     * Batched POSIX shell probe that gathers metadata, configs, and live state for all four
     * companion modules in a single `su` invocation.
     */
    val PROBE_SCRIPT: String = """
        echo "===META==="
        echo "su_ok=1"
        TP_CLI=""
        if [ -x "$TP_PRIMARY" ]; then TP_CLI="$TP_PRIMARY"
        elif [ -x "$TP_FALLBACK" ]; then TP_CLI="$TP_FALLBACK"
        fi
        AWAKE_CLI=""
        if [ -x "$AWAKE_PRIMARY" ]; then AWAKE_CLI="$AWAKE_PRIMARY"
        elif [ -x "$AWAKE_FALLBACK" ]; then AWAKE_CLI="$AWAKE_FALLBACK"
        fi
        LB_CLI=""
        if [ -x "$LIGHTBAR_PRIMARY" ]; then LB_CLI="$LIGHTBAR_PRIMARY"
        elif [ -x "$LIGHTBAR_FALLBACK" ]; then LB_CLI="$LIGHTBAR_FALLBACK"
        fi
        PW_CLI=""
        if [ -x "$POWER_PRIMARY" ]; then PW_CLI="$POWER_PRIMARY"
        elif [ -x "$POWER_FALLBACK" ]; then PW_CLI="$POWER_FALLBACK"
        fi
        ETH_CLI=""
        if [ -x "$ETH_PRIMARY" ]; then ETH_CLI="$ETH_PRIMARY"
        elif [ -x "$ETH_FALLBACK" ]; then ETH_CLI="$ETH_FALLBACK"
        fi
        KG_CLI=""
        if [ -x "$KBD_GRAB_PRIMARY" ]; then KG_CLI="$KBD_GRAB_PRIMARY"
        elif [ -x "$KBD_GRAB_FALLBACK" ]; then KG_CLI="$KBD_GRAB_FALLBACK"
        fi
        echo "tp_cli=${'$'}TP_CLI"
        echo "awake_cli=${'$'}AWAKE_CLI"
        echo "lightbar_cli=${'$'}LB_CLI"
        echo "power_cli=${'$'}PW_CLI"
        echo "eth_cli=${'$'}ETH_CLI"
        echo "kbd_grab_cli=${'$'}KG_CLI"
        TP_RUN=0
        if [ -n "${'$'}TP_CLI" ] && "${'$'}TP_CLI" ping 2>/dev/null | grep -q "PONG"; then TP_RUN=1; fi
        echo "tp_running=${'$'}TP_RUN"
        AWAKE_RUN=0
        if [ -f /data/adb/gb_awake/daemon.pid ]; then
            APID=${'$'}(cat /data/adb/gb_awake/daemon.pid 2>/dev/null)
            if [ -n "${'$'}APID" ] && kill -0 "${'$'}APID" 2>/dev/null; then AWAKE_RUN=1; fi
        fi
        echo "awake_running=${'$'}AWAKE_RUN"
        LB_RUN=0
        if [ -f /data/adb/gb_lightbar/daemon.pid ]; then
            LPID=${'$'}(cat /data/adb/gb_lightbar/daemon.pid 2>/dev/null)
            if [ -n "${'$'}LPID" ] && kill -0 "${'$'}LPID" 2>/dev/null; then LB_RUN=1; fi
        fi
        echo "lightbar_running=${'$'}LB_RUN"
        PW_RUN=0
        if [ -f /data/adb/gb_power/daemon.pid ]; then
            PPID_D=${'$'}(cat /data/adb/gb_power/daemon.pid 2>/dev/null)
            if [ -n "${'$'}PPID_D" ] && kill -0 "${'$'}PPID_D" 2>/dev/null; then PW_RUN=1; fi
        fi
        echo "power_running=${'$'}PW_RUN"
        ETH_RUN=0
        if [ -f /data/adb/gb_ethernet/daemon.pid ]; then
            EPID=${'$'}(cat /data/adb/gb_ethernet/daemon.pid 2>/dev/null)
            if [ -n "${'$'}EPID" ] && kill -0 "${'$'}EPID" 2>/dev/null; then ETH_RUN=1; fi
        fi
        echo "eth_running=${'$'}ETH_RUN"
        echo "===TP_CFG==="
        if [ "${'$'}TP_RUN" = "1" ]; then
            "${'$'}TP_CLI" get 2>/dev/null || cat /data/adb/gb_touchpad/config.conf 2>/dev/null
        elif [ -f /data/adb/gb_touchpad/config.conf ]; then
            cat /data/adb/gb_touchpad/config.conf 2>/dev/null
        fi
        echo "===AWAKE_CFG==="
        [ -f /data/adb/gb_awake/config.conf ] && cat /data/adb/gb_awake/config.conf 2>/dev/null
        echo "===AWAKE_STATE==="
        [ -f /data/adb/gb_awake/state.env ] && cat /data/adb/gb_awake/state.env 2>/dev/null
        if grep -qw "gb_stay_awake" /sys/power/wake_lock 2>/dev/null; then
            echo "wakelock_active=1"
        else
            echo "wakelock_active=0"
        fi
        if [ -r /sys/class/net/wlan0/operstate ]; then
            echo "wlan0=${'$'}(cat /sys/class/net/wlan0/operstate 2>/dev/null)"
        fi
        if [ -r /sys/class/power_supply/battery/capacity ]; then
            echo "battery_cap=${'$'}(cat /sys/class/power_supply/battery/capacity 2>/dev/null)"
        fi
        if [ -r /sys/class/power_supply/battery/status ]; then
            echo "battery_status=${'$'}(cat /sys/class/power_supply/battery/status 2>/dev/null)"
        fi
        echo "===LIGHTBAR_CFG==="
        [ -f /data/adb/gb_lightbar/config.conf ] && cat /data/adb/gb_lightbar/config.conf 2>/dev/null
        echo "===LIGHTBAR_STATE==="
        [ -f /data/adb/gb_lightbar/state.env ] && cat /data/adb/gb_lightbar/state.env 2>/dev/null
        echo "===POWER_CFG==="
        [ -f /data/adb/gb_power/config.conf ] && cat /data/adb/gb_power/config.conf 2>/dev/null
        echo "===POWER_STATE==="
        [ -f /data/adb/gb_power/state.env ] && cat /data/adb/gb_power/state.env 2>/dev/null
        if [ -r /sys/class/leds/chromeos::kbd_backlight/brightness ]; then
            echo "kbd_brightness=${'$'}(cat /sys/class/leds/chromeos::kbd_backlight/brightness 2>/dev/null)"
        fi
        echo "===ETH_CFG==="
        [ -f /data/adb/gb_ethernet/config.conf ] && cat /data/adb/gb_ethernet/config.conf 2>/dev/null
        echo "===ETH_STATE==="
        [ -f /data/adb/gb_ethernet/state.env ] && cat /data/adb/gb_ethernet/state.env 2>/dev/null
        exit 0
    """.trimIndent()
}
