package com.meridian11.books.bentobar.hardware

import androidx.compose.runtime.Immutable
import com.meridian11.books.bentobar.items.Tone

/**
 * Pure models, validators, state parsers, and POSIX shell script builders for
 * host-side end-to-end encrypted incremental backups (`restic` + `rclone`)
 * running under Magisk without depending on the Linux VM.
 */
object RootBackupRules {
    const val TYPE = "rootbackup"

    const val BASE_DIR = "/data/adb/gb_backup"
    const val BIN_DIR = "$BASE_DIR/bin"
    const val RESTIC_BIN = "$BIN_DIR/restic"
    const val RCLONE_BIN = "$BIN_DIR/rclone"
    const val CONFIG_FILE = "$BASE_DIR/config.env"
    const val RCLONE_CONF = "$BASE_DIR/rclone.conf"
    const val RCLONE_EXAMPLE = "$BASE_DIR/rclone.conf.example"
    const val PASSWORD_FILE = "$BASE_DIR/password.txt"
    const val EXTRA_PATHS_FILE = "$BASE_DIR/extra_paths.list"
    const val RUNNER_SCRIPT = "$BASE_DIR/run_backup.sh"
    const val STATE_FILE = "$BASE_DIR/state.env"
    const val LAST_LOG_FILE = "$BASE_DIR/logs/last.log"
    const val SCHEDULER_SCRIPT = "/data/adb/service.d/gb_backup_scheduler.sh"
    const val SCHEDULER_PID_FILE = "$BASE_DIR/runtime/scheduler.pid"
    const val LOCK_DIR = "$BASE_DIR/runtime/lock"
    const val RCLONE_CONFIG_CMD = "su -c \"$RCLONE_BIN --config $RCLONE_CONF config\""

    private val REMOTE_NAME_RE = Regex("^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$")
    private val SUBPATH_RE = Regex("^[A-Za-z0-9._/-]+$")
    private val EXTRA_PATH_RE = Regex("^/[A-Za-z0-9._/@+-]+$")
    private val SECTION_RE = Regex("""^\[([A-Za-z0-9_-]{1,64})]$""")
    private val SECRET_LOG_RE = Regex(
        """(?i)(Bearer\s+|ya29\.|ghp_|gho_|sk-[A-Za-z0-9_-]{8,}|(?:pass|password|token|client_secret|RESTIC_PASSWORD)\s*[:=]\s*)([^\s"',;]+)"""
    )

    @Immutable
    data class BackupConfig(
        val scheduleEnabled: Boolean = true,
        val requireAc: Boolean = true,
        val requireWifi: Boolean = true,
        val minIntervalHours: Int = 20,
        val keepDaily: Int = 7,
        val keepWeekly: Int = 4,
        val keepMonthly: Int = 3,
        val nasEnabled: Boolean = false,
        val nasRemote: String = "nas",
        val nasSubpath: String = "googlebook-backup",
        val cloudEnabled: Boolean = false,
        val cloudRemote: String = "cloud",
        val cloudSubpath: String = "googlebook-backup",
        val cloudProxyMode: String = "auto",
    )

    @Immutable
    data class BackupRunState(
        val lastRunEpoch: Long = 0L,
        val lastOkEpoch: Long = 0L,
        val lastStatus: String = "never",
        val lastDurationSec: Int = 0,
        val nasStatus: String = "disabled",
        val nasSnapshots: Int = -1,
        val cloudStatus: String = "disabled",
        val cloudSnapshots: Int = -1,
        val lastMessage: String = "",
    )

    @Immutable
    data class RootBackupSnapshot(
        val checked: Boolean = false,
        val busy: Boolean = false,
        val runningNow: Boolean = false,
        val suGranted: Boolean = false,
        val resticVersion: String = "",
        val rcloneVersion: String = "",
        val runnerInstalled: Boolean = false,
        val schedulerInstalled: Boolean = false,
        val schedulerRunning: Boolean = false,
        val passwordExists: Boolean = false,
        val rcloneConfExists: Boolean = false,
        val configuredRemotes: List<String> = emptyList(),
        val acPowered: Boolean = false,
        val wifiConnected: Boolean = false,
        val config: BackupConfig = BackupConfig(),
        val runState: BackupRunState = BackupRunState(),
        val extraPaths: List<String> = emptyList(),
        val recentLogs: List<String> = emptyList(),
        val statusMessage: String = "",
        val statusOk: Boolean = true,
        val lastUpdatedMs: Long = 0L,
    ) {
        val binsReady: Boolean
            get() = resticVersion.isNotBlank() && rcloneVersion.isNotBlank()

        val nasRemoteConfigured: Boolean
            get() = config.nasRemote in configuredRemotes

        val cloudRemoteConfigured: Boolean
            get() = config.cloudRemote in configuredRemotes

        val anyTargetEnabled: Boolean
            get() = config.nasEnabled || config.cloudEnabled
    }

    @Immutable
    data class BarSummary(
        val text: String,
        val tone: Tone,
        val active: Boolean,
    )

    fun isValidRemoteName(raw: String?): Boolean =
        raw != null && REMOTE_NAME_RE.matches(raw.trim())

    fun isValidSubpath(raw: String?): Boolean {
        if (raw == null) return false
        val clean = raw.trim()
        if (clean.isEmpty() || clean.length > 128) return false
        if (clean.startsWith('/') || ".." in clean) return false
        return SUBPATH_RE.matches(clean)
    }

    fun isValidExtraPath(raw: String?): Boolean {
        if (raw == null) return false
        val clean = raw.trim()
        if (clean.length < 2 || clean.length > 200) return false
        if (".." in clean) return false
        if (clean == BASE_DIR || clean.startsWith("$BASE_DIR/")) return false
        return EXTRA_PATH_RE.matches(clean)
    }

    fun sanitizeLogLine(line: String): String =
        SECRET_LOG_RE.replace(line) { m -> "${m.groupValues[1]}[REDACTED]" }

    fun parseRcloneRemotes(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            val match = SECTION_RE.matchEntire(line) ?: continue
            val name = match.groupValues[1]
            if (isValidRemoteName(name)) {
                out.add(name)
            }
        }
        return out.toList()
    }

    fun parseExtraPaths(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith('#')) continue
            if (isValidExtraPath(line)) {
                out.add(line)
            }
        }
        return out.toList()
    }

    fun formatAge(epochSec: Long, nowSec: Long): String {
        if (epochSec <= 0L || nowSec <= 0L) return "--"
        val delta = (nowSec - epochSec).coerceAtLeast(0L)
        return when {
            delta < 60L -> "<1m"
            delta < 3_600L -> "${delta / 60L}m"
            delta < 86_400L -> "${delta / 3_600L}h"
            else -> "${delta / 86_400L}d"
        }
    }

    private fun parseProxyMode(raw: String?): String =
        if (raw?.trim().equals("off", ignoreCase = true)) "off" else "auto"

    private fun parseSafeInt(raw: String?, fallback: Int, range: IntRange): Int =
        raw?.trim()?.toIntOrNull()?.coerceIn(range) ?: fallback

    fun parseProbeOutput(stdout: String, nowMs: Long = 0L): RootBackupSnapshot {
        val sections = HardwareParser.splitSections(stdout)
        val meta = HardwareParser.parseKv(sections["META"].orEmpty())
        val suOk = HardwareParser.parseBool(meta["su_ok"], false)
        if (!suOk) {
            return RootBackupSnapshot(
                checked = true,
                suGranted = false,
                lastUpdatedMs = nowMs,
            )
        }

        val bins = HardwareParser.parseKv(sections["BINS"].orEmpty())
        val gates = HardwareParser.parseKv(sections["GATES"].orEmpty())
        val cfgKv = HardwareParser.parseKv(sections["CONFIG"].orEmpty())
        val stKv = HardwareParser.parseKv(sections["STATE"].orEmpty())

        val nasRemote = cfgKv["NAS_REMOTE"]?.trim()?.takeIf(::isValidRemoteName) ?: "nas"
        val nasSubpath = cfgKv["NAS_SUBPATH"]?.trim()?.takeIf(::isValidSubpath) ?: "googlebook-backup"
        val cloudRemote = cfgKv["CLOUD_REMOTE"]?.trim()?.takeIf(::isValidRemoteName) ?: "cloud"
        val cloudSubpath = cfgKv["CLOUD_SUBPATH"]?.trim()?.takeIf(::isValidSubpath) ?: "googlebook-backup"

        val config = BackupConfig(
            scheduleEnabled = HardwareParser.parseBool(cfgKv["SCHEDULE_ENABLED"], true),
            requireAc = HardwareParser.parseBool(cfgKv["REQUIRE_AC"], true),
            requireWifi = HardwareParser.parseBool(cfgKv["REQUIRE_WIFI"], true),
            minIntervalHours = parseSafeInt(cfgKv["MIN_INTERVAL_HOURS"], 20, 1..168),
            keepDaily = parseSafeInt(cfgKv["KEEP_DAILY"], 7, 1..90),
            keepWeekly = parseSafeInt(cfgKv["KEEP_WEEKLY"], 4, 0..52),
            keepMonthly = parseSafeInt(cfgKv["KEEP_MONTHLY"], 3, 0..36),
            nasEnabled = HardwareParser.parseBool(cfgKv["NAS_ENABLED"], false),
            nasRemote = nasRemote,
            nasSubpath = nasSubpath,
            cloudEnabled = HardwareParser.parseBool(cfgKv["CLOUD_ENABLED"], false),
            cloudRemote = cloudRemote,
            cloudSubpath = cloudSubpath,
            cloudProxyMode = parseProxyMode(cfgKv["CLOUD_PROXY_MODE"]),
        )

        val runState = BackupRunState(
            lastRunEpoch = stKv["LAST_RUN_EPOCH"]?.trim()?.toLongOrNull() ?: 0L,
            lastOkEpoch = stKv["LAST_OK_EPOCH"]?.trim()?.toLongOrNull() ?: 0L,
            lastStatus = stKv["LAST_STATUS"]?.trim()?.takeIf { it.isNotEmpty() } ?: "never",
            lastDurationSec = stKv["LAST_DURATION_SEC"]?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            nasStatus = stKv["NAS_STATUS"]?.trim()?.takeIf { it.isNotEmpty() } ?: "disabled",
            nasSnapshots = stKv["NAS_SNAPSHOTS"]?.trim()?.toIntOrNull() ?: -1,
            cloudStatus = stKv["CLOUD_STATUS"]?.trim()?.takeIf { it.isNotEmpty() } ?: "disabled",
            cloudSnapshots = stKv["CLOUD_SNAPSHOTS"]?.trim()?.toIntOrNull() ?: -1,
            lastMessage = sanitizeLogLine(stKv["LAST_MESSAGE"]?.trim().orEmpty()),
        )

        val logs = sections["LOG"].orEmpty()
            .lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .map(::sanitizeLogLine)
            .toList()
            .takeLast(40)

        return RootBackupSnapshot(
            checked = true,
            suGranted = true,
            runningNow = HardwareParser.parseBool(meta["running_now"], false),
            resticVersion = bins["restic_version"]?.trim().orEmpty(),
            rcloneVersion = bins["rclone_version"]?.trim().orEmpty(),
            runnerInstalled = HardwareParser.parseBool(meta["runner_installed"], false),
            schedulerInstalled = HardwareParser.parseBool(meta["scheduler_installed"], false),
            schedulerRunning = HardwareParser.parseBool(meta["scheduler_running"], false),
            passwordExists = HardwareParser.parseBool(meta["password_exists"], false),
            rcloneConfExists = HardwareParser.parseBool(meta["rclone_conf_exists"], false),
            configuredRemotes = parseRcloneRemotes(sections["REMOTES"].orEmpty()),
            acPowered = HardwareParser.parseBool(gates["ac_powered"], false),
            wifiConnected = HardwareParser.parseBool(gates["wifi_connected"], false),
            config = config,
            runState = runState,
            extraPaths = parseExtraPaths(sections["EXTRA"].orEmpty()),
            recentLogs = logs,
            lastUpdatedMs = nowMs,
        )
    }

    fun buildBarSummary(snap: RootBackupSnapshot): BarSummary = when {
        !snap.checked -> BarSummary("BK", Tone.NORMAL, false)
        !snap.suGranted -> BarSummary("BK no su", Tone.WARN, false)
        snap.runningNow -> BarSummary("BK run", Tone.ACCENT, true)
        !snap.binsReady || !snap.runnerInstalled -> BarSummary("BK cfg", Tone.WARN, true)
        snap.runState.lastStatus == "error" -> BarSummary("BK err", Tone.ALERT, true)
        snap.runState.lastStatus == "partial" -> BarSummary("BK part", Tone.WARN, true)
        snap.runState.lastStatus == "ok" -> BarSummary("BK ok", Tone.NORMAL, false)
        !snap.anyTargetEnabled || !snap.rcloneConfExists -> BarSummary("BK cfg", Tone.WARN, false)
        else -> BarSummary("BK", Tone.NORMAL, false)
    }

    private fun b(v: Boolean): String = if (v) "1" else "0"

    val PROBE_SCRIPT: String = """
        echo "===META==="
        echo "su_ok=1"
        [ -x "$RUNNER_SCRIPT" ] && echo "runner_installed=1" || echo "runner_installed=0"
        [ -f "$SCHEDULER_SCRIPT" ] && echo "scheduler_installed=1" || echo "scheduler_installed=0"
        SCH_RUN=0
        if [ -r "$SCHEDULER_PID_FILE" ]; then
            SPID=${'$'}(cat "$SCHEDULER_PID_FILE" 2>/dev/null)
            case "${'$'}SPID" in
                ''|*[!0-9]*) ;;
                *) kill -0 "${'$'}SPID" 2>/dev/null && SCH_RUN=1 ;;
            esac
        fi
        echo "scheduler_running=${'$'}SCH_RUN"
        LOCK_RUN=0
        if [ -d "$LOCK_DIR" ]; then
            LPID=${'$'}(cat "$LOCK_DIR/pid" 2>/dev/null)
            case "${'$'}LPID" in
                ''|*[!0-9]*) LOCK_RUN=0 ;;
                *) kill -0 "${'$'}LPID" 2>/dev/null && LOCK_RUN=1 ;;
            esac
        fi
        echo "running_now=${'$'}LOCK_RUN"
        [ -s "$PASSWORD_FILE" ] && echo "password_exists=1" || echo "password_exists=0"
        [ -s "$RCLONE_CONF" ] && echo "rclone_conf_exists=1" || echo "rclone_conf_exists=0"
        echo "===BINS==="
        if [ -x "$RESTIC_BIN" ]; then
            RV=${'$'}("$RESTIC_BIN" version 2>/dev/null | head -n 1 | awk '{print ${'$'}2}')
            echo "restic_version=${'$'}RV"
        else
            echo "restic_version="
        fi
        if [ -x "$RCLONE_BIN" ]; then
            CV=${'$'}("$RCLONE_BIN" version 2>/dev/null | head -n 1 | awk '{print ${'$'}2}')
            echo "rclone_version=${'$'}CV"
        else
            echo "rclone_version="
        fi
        echo "===GATES==="
        AC=0
        BATT=${'$'}(dumpsys battery 2>/dev/null | head -n 12)
        if echo "${'$'}BATT" | grep -qE "(AC|USB|Wireless|Dock) powered: true"; then
            AC=1
        else
            for d in /sys/class/power_supply/*; do
                [ -d "${'$'}d" ] || continue
                [ "${'$'}(cat "${'$'}d/type" 2>/dev/null)" = "Battery" ] && continue
                [ "${'$'}(cat "${'$'}d/online" 2>/dev/null)" = "1" ] && AC=1 && break
            done
        fi
        echo "ac_powered=${'$'}AC"
        WIFI=0
        if [ "${'$'}(cat /sys/class/net/wlan0/operstate 2>/dev/null)" = "up" ]; then
            ip -4 addr show wlan0 2>/dev/null | grep -q "inet " && WIFI=1
        fi
        echo "wifi_connected=${'$'}WIFI"
        echo "===REMOTES==="
        [ -r "$RCLONE_CONF" ] && grep -E '^\[[A-Za-z0-9_-]+\]$' "$RCLONE_CONF" 2>/dev/null
        echo "===CONFIG==="
        [ -r "$CONFIG_FILE" ] && cat "$CONFIG_FILE" 2>/dev/null
        echo "===STATE==="
        [ -r "$STATE_FILE" ] && cat "$STATE_FILE" 2>/dev/null
        echo "===EXTRA==="
        [ -r "$EXTRA_PATHS_FILE" ] && cat "$EXTRA_PATHS_FILE" 2>/dev/null
        echo "===LOG==="
        [ -r "$LAST_LOG_FILE" ] && tail -n 40 "$LAST_LOG_FILE" 2>/dev/null
        exit 0
    """.trimIndent()

    val RCLONE_EXAMPLE_BODY: String = """
        # Copy or edit into $RCLONE_CONF (chmod 600).
        # Or configure interactively on-device:
        #   $RCLONE_CONFIG_CMD
        #
        # [nas]
        # type = sftp
        # host = nas.example.local
        # user = backup
        # port = 22
        # pass = <obscured via rclone obscure>
        #
        # [nas_smb]
        # type = smb
        # host = nas.example.local
        # user = backup
        # pass = <obscured via rclone obscure>
        #
        # [cloud]
        # type = drive
        # scope = drive.file
        # token = <obtained via rclone authorize on desktop>
    """.trimIndent()

    val RUNNER_SCRIPT_BODY: String = """
        #!/system/bin/sh
        # Host-side encrypted incremental backup runner (restic + rclone).
        BASE="$BASE_DIR"
        RESTIC="$RESTIC_BIN"
        RCLONE="$RCLONE_BIN"
        CFG="$CONFIG_FILE"
        RCONF="$RCLONE_CONF"
        PASS="$PASSWORD_FILE"
        EXTRA="$EXTRA_PATHS_FILE"
        STATE="$STATE_FILE"
        LOCK="$LOCK_DIR"
        LOG_DIR="${'$'}BASE/logs"
        LAST_LOG="$LAST_LOG_FILE"
        PREV_LOG="${'$'}LOG_DIR/prev.log"
        CACHE_DIR="${'$'}BASE/cache"
        TMP_DIR="${'$'}BASE/tmp"
        BUSYBOX="/data/adb/magisk/busybox"

        MODE="${'$'}{1:---manual}"
        mkdir -p "${'$'}LOG_DIR" "${'$'}CACHE_DIR" "${'$'}TMP_DIR" "${'$'}BASE/runtime"
        chmod 700 "${'$'}BASE" "${'$'}LOG_DIR" "${'$'}CACHE_DIR" "${'$'}TMP_DIR" "${'$'}BASE/runtime" 2>/dev/null || true

        # Defaults (overridden by config.env)
        SCHEDULE_ENABLED=1
        REQUIRE_AC=1
        REQUIRE_WIFI=1
        MIN_INTERVAL_HOURS=20
        KEEP_DAILY=7
        KEEP_WEEKLY=4
        KEEP_MONTHLY=3
        NAS_ENABLED=0
        NAS_REMOTE=nas
        NAS_SUBPATH=googlebook-backup
        CLOUD_ENABLED=0
        CLOUD_REMOTE=cloud
        CLOUD_SUBPATH=googlebook-backup
        CLOUD_PROXY_MODE=auto

        [ -r "${'$'}CFG" ] && . "${'$'}CFG"

        LAST_RUN_EPOCH=0
        LAST_OK_EPOCH=0
        LAST_STATUS=never
        LAST_DURATION_SEC=0
        NAS_STATUS=disabled
        NAS_SNAPSHOTS=-1
        CLOUD_STATUS=disabled
        CLOUD_SNAPSHOTS=-1
        LAST_MESSAGE=""
        [ -r "${'$'}STATE" ] && . "${'$'}STATE"

        write_state() {
            tmp="${'$'}STATE.tmp.${'$'}${'$'}"
            {
                echo "LAST_RUN_EPOCH=${'$'}LAST_RUN_EPOCH"
                echo "LAST_OK_EPOCH=${'$'}LAST_OK_EPOCH"
                echo "LAST_STATUS=${'$'}LAST_STATUS"
                echo "LAST_DURATION_SEC=${'$'}LAST_DURATION_SEC"
                echo "NAS_STATUS=${'$'}NAS_STATUS"
                echo "NAS_SNAPSHOTS=${'$'}NAS_SNAPSHOTS"
                echo "CLOUD_STATUS=${'$'}CLOUD_STATUS"
                echo "CLOUD_SNAPSHOTS=${'$'}CLOUD_SNAPSHOTS"
                echo "LAST_MESSAGE=${'$'}LAST_MESSAGE"
            } > "${'$'}tmp"
            chmod 600 "${'$'}tmp" 2>/dev/null || true
            mv -f "${'$'}tmp" "${'$'}STATE"
        }

        log_msg() {
            echo "[${'$'}(date '+%Y-%m-%d %H:%M:%S')] ${'$'}*" >> "${'$'}LAST_LOG"
        }

        check_ac() {
            batt=${'$'}(dumpsys battery 2>/dev/null | head -n 12)
            echo "${'$'}batt" | grep -qE "(AC|USB|Wireless|Dock) powered: true" && return 0
            for d in /sys/class/power_supply/*; do
                [ -d "${'$'}d" ] || continue
                [ "${'$'}(cat "${'$'}d/type" 2>/dev/null)" = "Battery" ] && continue
                [ "${'$'}(cat "${'$'}d/online" 2>/dev/null)" = "1" ] && return 0
            done
            return 1
        }

        check_wifi() {
            [ "${'$'}(cat /sys/class/net/wlan0/operstate 2>/dev/null)" = "up" ] || return 1
            ip -4 addr show wlan0 2>/dev/null | grep -q "inet " || return 1
            return 0
        }

        if [ "${'$'}MODE" = "--scheduled" ]; then
            [ "${'$'}SCHEDULE_ENABLED" = "1" ] || exit 0
            [ "${'$'}NAS_ENABLED" = "1" ] || [ "${'$'}CLOUD_ENABLED" = "1" ] || exit 0
            now=${'$'}(date +%s)
            min_sec=${'$'}((MIN_INTERVAL_HOURS * 3600))
            if [ "${'$'}LAST_OK_EPOCH" -gt 0 ] && [ "${'$'}((now - LAST_OK_EPOCH))" -lt "${'$'}min_sec" ]; then
                exit 0
            fi
            if [ "${'$'}REQUIRE_AC" = "1" ] && ! check_ac; then
                exit 0
            fi
            if [ "${'$'}REQUIRE_WIFI" = "1" ] && ! check_wifi; then
                exit 0
            fi
        fi

        # Acquire lock with stale-PID recovery
        if ! mkdir "${'$'}LOCK" 2>/dev/null; then
            old_pid=${'$'}(cat "${'$'}LOCK/pid" 2>/dev/null)
            case "${'$'}old_pid" in
                ''|*[!0-9]*) rm -rf "${'$'}LOCK" ;;
                *) kill -0 "${'$'}old_pid" 2>/dev/null && exit 0 || rm -rf "${'$'}LOCK" ;;
            esac
            mkdir "${'$'}LOCK" 2>/dev/null || exit 0
        fi
        echo "${'$'}${'$'}" > "${'$'}LOCK/pid"
        trap 'rm -rf "${'$'}LOCK"' EXIT INT TERM

        [ -f "${'$'}LAST_LOG" ] && mv -f "${'$'}LAST_LOG" "${'$'}PREV_LOG"
        : > "${'$'}LAST_LOG"
        chmod 600 "${'$'}LAST_LOG" 2>/dev/null || true

        START_EPOCH=${'$'}(date +%s)
        LAST_RUN_EPOCH="${'$'}START_EPOCH"
        LAST_STATUS="running"
        LAST_MESSAGE="Backup running (${'$'}MODE)"
        write_state
        log_msg "Starting backup mode=${'$'}MODE"

        if [ ! -x "${'$'}RESTIC" ] || [ ! -x "${'$'}RCLONE" ]; then
            LAST_STATUS="error"
            LAST_MESSAGE="Missing restic or rclone binary in ${'$'}BASE/bin"
            log_msg "ERROR: ${'$'}LAST_MESSAGE"
            write_state
            exit 1
        fi
        if [ ! -s "${'$'}PASS" ]; then
            LAST_STATUS="error"
            LAST_MESSAGE="Missing password file ${'$'}PASS"
            log_msg "ERROR: ${'$'}LAST_MESSAGE"
            write_state
            exit 1
        fi

        build_resolv_conf() {
            out="${'$'}1"
            : > "${'$'}out"
            for dns in ${'$'}(dumpsys connectivity 2>/dev/null | grep -oE 'DnsAddresses: \[[^]]+\]' | head -n 4 | grep -oE '[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+' | sort -u); do
                echo "nameserver ${'$'}dns" >> "${'$'}out"
            done
            echo "nameserver 223.5.5.5" >> "${'$'}out"
            echo "nameserver 1.1.1.1" >> "${'$'}out"
            echo "nameserver 8.8.8.8" >> "${'$'}out"
        }

        run_with_net_env() {
            cert_dir="/apex/com.android.conscrypt/cacerts"
            [ -d "${'$'}cert_dir" ] || cert_dir="/system/etc/security/cacerts"
            resolv_src="${'$'}RESOLV_FILE"
            if [ -x "${'$'}BUSYBOX" ] && "${'$'}BUSYBOX" unshare -m true 2>/dev/null; then
                ns_tmp="${'$'}TMP_DIR/ns_${'$'}${'$'}"
                mkdir -p "${'$'}ns_tmp"
                "${'$'}BUSYBOX" unshare -m sh -c '
                    NS_TMP="${'$'}1"; shift
                    SSL_DIR="${'$'}1"; shift
                    RESOLV_SRC="${'$'}1"; shift
                    export SSL_CERT_DIR="${'$'}SSL_DIR"
                    mount --make-rprivate / 2>/dev/null || true
                    if mount -t tmpfs tmpfs "${'$'}NS_TMP" 2>/dev/null; then
                        mkdir -p "${'$'}NS_TMP/u" "${'$'}NS_TMP/w"
                        if [ -r "${'$'}RESOLV_SRC" ]; then
                            cp "${'$'}RESOLV_SRC" "${'$'}NS_TMP/u/resolv.conf" 2>/dev/null || true
                        else
                            printf "nameserver 223.5.5.5\nnameserver 1.1.1.1\nnameserver 8.8.8.8\n" > "${'$'}NS_TMP/u/resolv.conf"
                        fi
                        if mount -t overlay overlay -o "lowerdir=/system/etc,upperdir=${'$'}NS_TMP/u,workdir=${'$'}NS_TMP/w" /system/etc 2>/dev/null; then
                            "${'$'}@"
                            rc=${'$'}?
                            umount /system/etc 2>/dev/null || true
                            umount "${'$'}NS_TMP" 2>/dev/null || true
                            rmdir "${'$'}NS_TMP" 2>/dev/null || true
                            exit ${'$'}rc
                        fi
                        umount "${'$'}NS_TMP" 2>/dev/null || true
                    fi
                    rmdir "${'$'}NS_TMP" 2>/dev/null || true
                    "${'$'}@"
                ' _ "${'$'}ns_tmp" "${'$'}cert_dir" "${'$'}resolv_src" "${'$'}@"
                rc=${'$'}?
                rm -rf "${'$'}ns_tmp" 2>/dev/null || true
                return ${'$'}rc
            else
                SSL_CERT_DIR="${'$'}cert_dir" "${'$'}@"
            fi
        }

        collect_sources() {
            echo "/data/adb"
            for udir in /data/user/*; do
                [ -d "${'$'}udir/com.meridian11.books.bentobar" ] || continue
                for sub in shared_prefs no_backup/kept no_backup/online.json no_backup/consent no_backup/cloud_clipboard_agent.json; do
                    p="${'$'}udir/com.meridian11.books.bentobar/${'$'}sub"
                    [ -e "${'$'}p" ] && echo "${'$'}p"
                done
            done
            if [ -r "${'$'}EXTRA" ]; then
                while IFS= read -r line; do
                    case "${'$'}line" in
                        ''|'#'*) continue ;;
                        /*) [ -e "${'$'}line" ] && echo "${'$'}line" ;;
                    esac
                done < "${'$'}EXTRA"
            fi
        }

        SRC_LIST="${'$'}TMP_DIR/sources_${'$'}${'$'}.list"
        collect_sources > "${'$'}SRC_LIST"
        EXCL_LIST="${'$'}TMP_DIR/exclude_${'$'}${'$'}.list"
        cat > "${'$'}EXCL_LIST" <<'EOF'
        /data/adb/gb_backup/bin
        /data/adb/gb_backup/cache
        /data/adb/gb_backup/tmp
        /data/adb/gb_backup/logs
        /data/adb/gb_backup/runtime
        /data/adb/modules_update
        EOF

        RESOLV_FILE="${'$'}TMP_DIR/resolv_${'$'}${'$'}.conf"
        build_resolv_conf "${'$'}RESOLV_FILE"

        # Rewrite path inside unshare to use prebuilt RESOLV_FILE safely
        run_restic_target() {
            label="${'$'}1"
            repo="${'$'}2"
            use_proxy="${'$'}3"
            export PATH="$BIN_DIR:${'$'}PATH"
            export HOME="${'$'}BASE"
            export TMPDIR="${'$'}TMP_DIR"
            export RESTIC_CACHE_DIR="${'$'}CACHE_DIR"
            export RCLONE_CONFIG="${'$'}RCONF"
            export RESTIC_PASSWORD_FILE="${'$'}PASS"
            export RESTIC_REPOSITORY="${'$'}repo"
            unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy ALL_PROXY all_proxy
            if [ "${'$'}use_proxy" = "auto" ]; then
                if ss -tlpn 2>/dev/null | grep -q ":7890 "; then
                    export HTTP_PROXY="http://127.0.0.1:7890"
                    export HTTPS_PROXY="http://127.0.0.1:7890"
                    export http_proxy="http://127.0.0.1:7890"
                    export https_proxy="http://127.0.0.1:7890"
                    export NO_PROXY="localhost,127.0.0.1"
                    log_msg "[${'$'}label] Using local proxy 127.0.0.1:7890"
                fi
            else
                export NO_PROXY="*"
                export no_proxy="*"
            fi

            if [ "${'$'}MODE" = "--check" ]; then
                log_msg "[${'$'}label] Verifying repository ${'$'}repo"
                run_with_net_env "${'$'}RESTIC" check >> "${'$'}LAST_LOG" 2>&1
                return ${'$'}?
            fi

            if ! run_with_net_env "${'$'}RESTIC" cat config >/dev/null 2>&1; then
                log_msg "[${'$'}label] Initializing repository ${'$'}repo"
                if ! run_with_net_env "${'$'}RESTIC" init >> "${'$'}LAST_LOG" 2>&1; then
                    log_msg "[${'$'}label] ERROR: init failed"
                    return 1
                fi
            fi

            log_msg "[${'$'}label] Backing up sources to ${'$'}repo"
            if ! run_with_net_env "${'$'}RESTIC" backup --tag bentobar --files-from "${'$'}SRC_LIST" --exclude-file "${'$'}EXCL_LIST" >> "${'$'}LAST_LOG" 2>&1; then
                log_msg "[${'$'}label] ERROR: backup failed"
                return 1
            fi

            log_msg "[${'$'}label] Pruning snapshots (${'$'}KEEP_DAILY d / ${'$'}KEEP_WEEKLY w / ${'$'}KEEP_MONTHLY m)"
            run_with_net_env "${'$'}RESTIC" forget --tag bentobar --keep-daily "${'$'}KEEP_DAILY" --keep-weekly "${'$'}KEEP_WEEKLY" --keep-monthly "${'$'}KEEP_MONTHLY" --prune >> "${'$'}LAST_LOG" 2>&1 || log_msg "[${'$'}label] WARN: prune exited non-zero"
            return 0
        }

        count_snapshots() {
            repo="${'$'}1"
            export RESTIC_REPOSITORY="${'$'}repo"
            cnt=${'$'}(run_with_net_env "${'$'}RESTIC" snapshots --tag bentobar --compact 2>/dev/null | grep -cE '^[0-9a-f]{8} ')
            case "${'$'}cnt" in
                ''|*[!0-9]*) echo "-1" ;;
                *) echo "${'$'}cnt" ;;
            esac
        }

        OK_TARGETS=0
        FAIL_TARGETS=0

        if [ "${'$'}NAS_ENABLED" = "1" ]; then
            if [ -s "${'$'}RCONF" ] && grep -qE "^\[${'$'}NAS_REMOTE\]$" "${'$'}RCONF" 2>/dev/null; then
                NAS_REPO="rclone:${'$'}NAS_REMOTE:${'$'}NAS_SUBPATH"
                if run_restic_target "NAS" "${'$'}NAS_REPO" "off"; then
                    NAS_STATUS="ok"
                    NAS_SNAPSHOTS=${'$'}(count_snapshots "${'$'}NAS_REPO")
                    OK_TARGETS=${'$'}((OK_TARGETS + 1))
                else
                    NAS_STATUS="error"
                    FAIL_TARGETS=${'$'}((FAIL_TARGETS + 1))
                fi
            else
                NAS_STATUS="unconfigured"
                FAIL_TARGETS=${'$'}((FAIL_TARGETS + 1))
                log_msg "[NAS] Remote [${'$'}NAS_REMOTE] missing in ${'$'}RCONF"
            fi
        else
            NAS_STATUS="disabled"
        fi

        if [ "${'$'}CLOUD_ENABLED" = "1" ]; then
            if [ -s "${'$'}RCONF" ] && grep -qE "^\[${'$'}CLOUD_REMOTE\]$" "${'$'}RCONF" 2>/dev/null; then
                CLOUD_REPO="rclone:${'$'}CLOUD_REMOTE:${'$'}CLOUD_SUBPATH"
                if run_restic_target "CLOUD" "${'$'}CLOUD_REPO" "${'$'}CLOUD_PROXY_MODE"; then
                    CLOUD_STATUS="ok"
                    CLOUD_SNAPSHOTS=${'$'}(count_snapshots "${'$'}CLOUD_REPO")
                    OK_TARGETS=${'$'}((OK_TARGETS + 1))
                else
                    CLOUD_STATUS="error"
                    FAIL_TARGETS=${'$'}((FAIL_TARGETS + 1))
                fi
            else
                CLOUD_STATUS="unconfigured"
                FAIL_TARGETS=${'$'}((FAIL_TARGETS + 1))
                log_msg "[CLOUD] Remote [${'$'}CLOUD_REMOTE] missing in ${'$'}RCONF"
            fi
        else
            CLOUD_STATUS="disabled"
        fi

        rm -f "${'$'}SRC_LIST" "${'$'}EXCL_LIST" "${'$'}RESOLV_FILE" 2>/dev/null || true

        END_EPOCH=${'$'}(date +%s)
        LAST_DURATION_SEC=${'$'}((END_EPOCH - START_EPOCH))
        if [ "${'$'}OK_TARGETS" -eq 0 ] && [ "${'$'}FAIL_TARGETS" -eq 0 ]; then
            LAST_STATUS="unconfigured"
            LAST_MESSAGE="No backup targets enabled"
        elif [ "${'$'}FAIL_TARGETS" -eq 0 ]; then
            LAST_STATUS="ok"
            LAST_OK_EPOCH="${'$'}END_EPOCH"
            LAST_MESSAGE="Completed ${'$'}OK_TARGETS target(s) in ${'$'}LAST_DURATION_SEC s"
        elif [ "${'$'}OK_TARGETS" -gt 0 ]; then
            LAST_STATUS="partial"
            LAST_OK_EPOCH="${'$'}END_EPOCH"
            LAST_MESSAGE="OK=${'$'}OK_TARGETS Failed=${'$'}FAIL_TARGETS"
        else
            LAST_STATUS="error"
            LAST_MESSAGE="Backup failed (${'$'}FAIL_TARGETS target(s))"
        fi
        log_msg "Finished: status=${'$'}LAST_STATUS duration=${'$'}LAST_DURATION_SEC s msg=${'$'}LAST_MESSAGE"
        write_state
        [ "${'$'}FAIL_TARGETS" -eq 0 ]
    """.trimIndent()

    val SCHEDULER_SCRIPT_BODY: String = """
        #!/system/bin/sh
        # Magisk service.d scheduler for host-side restic + rclone incremental backups.
        BASE="$BASE_DIR"
        RUNNER="$RUNNER_SCRIPT"
        PID_FILE="$SCHEDULER_PID_FILE"
        mkdir -p "${'$'}BASE/runtime"
        chmod 700 "${'$'}BASE/runtime" 2>/dev/null || true

        if [ -r "${'$'}PID_FILE" ]; then
            OLD=${'$'}(cat "${'$'}PID_FILE" 2>/dev/null)
            case "${'$'}OLD" in
                ''|*[!0-9]*) ;;
                *) [ "${'$'}OLD" != "${'$'}${'$'}" ] && kill -0 "${'$'}OLD" 2>/dev/null && exit 0 ;;
            esac
        fi

        (
            i=0
            while [ "${'$'}i" -lt 60 ]; do
                [ "${'$'}(getprop sys.boot_completed 2>/dev/null)" = "1" ] && break
                i=${'$'}((i + 1))
                sleep 2
            done
            echo "${'$'}${'$'}" > "${'$'}PID_FILE"
            trap 'rm -f "${'$'}PID_FILE"' EXIT INT TERM
            sleep 60
            while true; do
                if [ -x "${'$'}RUNNER" ]; then
                    "${'$'}RUNNER" --scheduled >/dev/null 2>&1 || true
                fi
                sleep 1800
            done
        ) >/dev/null 2>&1 &
        exit 0
    """.trimIndent()

    fun formatConfigEnv(config: BackupConfig): String = buildString {
        append("SCHEDULE_ENABLED=").append(b(config.scheduleEnabled)).append('\n')
        append("REQUIRE_AC=").append(b(config.requireAc)).append('\n')
        append("REQUIRE_WIFI=").append(b(config.requireWifi)).append('\n')
        append("MIN_INTERVAL_HOURS=").append(config.minIntervalHours.coerceIn(1, 168)).append('\n')
        append("KEEP_DAILY=").append(config.keepDaily.coerceIn(1, 90)).append('\n')
        append("KEEP_WEEKLY=").append(config.keepWeekly.coerceIn(0, 52)).append('\n')
        append("KEEP_MONTHLY=").append(config.keepMonthly.coerceIn(0, 36)).append('\n')
        append("NAS_ENABLED=").append(b(config.nasEnabled)).append('\n')
        append("NAS_REMOTE=").append(config.nasRemote.trim()).append('\n')
        append("NAS_SUBPATH=").append(config.nasSubpath.trim()).append('\n')
        append("CLOUD_ENABLED=").append(b(config.cloudEnabled)).append('\n')
        append("CLOUD_REMOTE=").append(config.cloudRemote.trim()).append('\n')
        append("CLOUD_SUBPATH=").append(config.cloudSubpath.trim()).append('\n')
        append("CLOUD_PROXY_MODE=").append(parseProxyMode(config.cloudProxyMode)).append('\n')
    }

    fun buildSaveConfigCommand(config: BackupConfig): String? {
        if (!isValidRemoteName(config.nasRemote) || !isValidRemoteName(config.cloudRemote)) return null
        if (!isValidSubpath(config.nasSubpath) || !isValidSubpath(config.cloudSubpath)) return null
        val body = formatConfigEnv(config)
        return buildString {
            append("mkdir -p \"").append(BASE_DIR).append("\"\n")
            append("chmod 700 \"").append(BASE_DIR).append("\" 2>/dev/null || true\n")
            append("cat > \"").append(CONFIG_FILE).append(".tmp\" <<'EOF_BKP_CFG'\n")
            append(body)
            if (!body.endsWith('\n')) append('\n')
            append("EOF_BKP_CFG\n")
            append("chmod 600 \"").append(CONFIG_FILE).append(".tmp\"\n")
            append("mv -f \"").append(CONFIG_FILE).append(".tmp\" \"").append(CONFIG_FILE).append("\"\n")
        }
    }

    fun buildSaveExtraPathsCommand(paths: List<String>): String? {
        val cleaned = LinkedHashSet<String>()
        for (raw in paths) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (!isValidExtraPath(trimmed)) return null
            cleaned.add(trimmed)
        }
        val body = cleaned.joinToString("\n")
        return buildString {
            append("mkdir -p \"").append(BASE_DIR).append("\"\n")
            append("chmod 700 \"").append(BASE_DIR).append("\" 2>/dev/null || true\n")
            append("cat > \"").append(EXTRA_PATHS_FILE).append(".tmp\" <<'EOF_BKP_EXTRA'\n")
            if (body.isNotEmpty()) append(body).append('\n')
            append("EOF_BKP_EXTRA\n")
            append("chmod 600 \"").append(EXTRA_PATHS_FILE).append(".tmp\"\n")
            append("mv -f \"").append(EXTRA_PATHS_FILE).append(".tmp\" \"").append(EXTRA_PATHS_FILE).append("\"\n")
        }
    }

    fun buildInstallScriptsCommand(): String {
        val defaultCfg = formatConfigEnv(BackupConfig())
        return buildString {
            append("mkdir -p \"").append(BIN_DIR).append("\" \"").append(BASE_DIR).append("/cache\" \"").append(BASE_DIR).append("/tmp\" \"").append(BASE_DIR).append("/logs\" \"").append(BASE_DIR).append("/runtime\" \"/data/adb/service.d\"\n")
            append("chmod 700 \"").append(BASE_DIR).append("\" \"").append(BASE_DIR).append("/cache\" \"").append(BASE_DIR).append("/tmp\" \"").append(BASE_DIR).append("/logs\" \"").append(BASE_DIR).append("/runtime\" 2>/dev/null || true\n")
            append("cat > \"").append(RUNNER_SCRIPT).append("\" <<'EOF_BKP_RUN'\n")
            append(RUNNER_SCRIPT_BODY).append('\n')
            append("EOF_BKP_RUN\n")
            append("chmod 700 \"").append(RUNNER_SCRIPT).append("\"\n")
            append("cat > \"").append(RCLONE_EXAMPLE).append("\" <<'EOF_BKP_EX'\n")
            append(RCLONE_EXAMPLE_BODY).append('\n')
            append("EOF_BKP_EX\n")
            append("chmod 600 \"").append(RCLONE_EXAMPLE).append("\"\n")
            append("cat > \"").append(SCHEDULER_SCRIPT).append("\" <<'EOF_BKP_SCH'\n")
            append(SCHEDULER_SCRIPT_BODY).append('\n')
            append("EOF_BKP_SCH\n")
            append("chmod 755 \"").append(SCHEDULER_SCRIPT).append("\"\n")
            append("if [ ! -s \"").append(PASSWORD_FILE).append("\" ]; then\n")
            append("    od -An -tx1 -N32 /dev/urandom | tr -d ' \\n' > \"").append(PASSWORD_FILE).append("\"\n")
            append("    echo \"\" >> \"").append(PASSWORD_FILE).append("\"\n")
            append("    chmod 600 \"").append(PASSWORD_FILE).append("\"\n")
            append("fi\n")
            append("if [ ! -s \"").append(CONFIG_FILE).append("\" ]; then\n")
            append("    cat > \"").append(CONFIG_FILE).append("\" <<'EOF_BKP_DCFG'\n")
            append(defaultCfg)
            if (!defaultCfg.endsWith('\n')) append('\n')
            append("EOF_BKP_DCFG\n")
            append("    chmod 600 \"").append(CONFIG_FILE).append("\"\n")
            append("fi\n")
            append("sh \"").append(SCHEDULER_SCRIPT).append("\" >/dev/null 2>&1 || true\n")
        }
    }

    fun buildRunNowCommand(checkOnly: Boolean = false): String {
        val flag = if (checkOnly) "--check" else "--manual"
        return """
            if [ ! -x "$RUNNER_SCRIPT" ]; then
                echo "RUNNER_MISSING"
                exit 1
            fi
            nohup sh "$RUNNER_SCRIPT" $flag >/dev/null 2>&1 &
            echo "STARTED"
        """.trimIndent()
    }

    fun buildStartSchedulerCommand(): String = """
        if [ ! -f "$SCHEDULER_SCRIPT" ]; then
            exit 1
        fi
        sh "$SCHEDULER_SCRIPT" >/dev/null 2>&1 &
        sleep 1
        echo "OK"
    """.trimIndent()

    fun buildStopSchedulerCommand(): String = """
        if [ -r "$SCHEDULER_PID_FILE" ]; then
            SPID=${'$'}(cat "$SCHEDULER_PID_FILE" 2>/dev/null)
            case "${'$'}SPID" in
                ''|*[!0-9]*) ;;
                *) kill "${'$'}SPID" 2>/dev/null || true ;;
            esac
            rm -f "$SCHEDULER_PID_FILE"
        fi
        echo "OK"
    """.trimIndent()
}
