package com.meridian11.books.bentobar.items

import androidx.compose.runtime.Immutable
import java.util.Locale

/**
 * Pure models, validators, formatters, and bar-summary rules for managing
 * allowlisted `systemd` services inside the local Linux VM via port 19876.
 */
object LinuxVmRules {
    const val TYPE = "linuxvm"
    const val SELF_UNIT = "ai-usage-daemon"
    const val MAX_ALLOWLIST_UNITS = 32

    val DEFAULT_ALLOWLIST: List<String> = listOf(
        "sshd",
        "tailscaled",
        "docker",
        "ai-usage-daemon",
        "nettransfer-agentd",
    )

    val QUICK_ADD_SUGGESTIONS: List<String> = listOf(
        "sshd",
        "tailscaled",
        "docker",
        "ai-usage-daemon",
        "nettransfer-agentd",
        "postgresql",
        "redis-server",
        "nginx",
        "caddy",
        "ollama",
        "cron",
    )

    val ALLOWED_ACTIONS: Set<String> = setOf("start", "stop", "restart", "enable", "disable")

    private val UNIT_RE = Regex("^[A-Za-z0-9][A-Za-z0-9_.@-]{0,63}$")
    private val DISALLOWED_SUFFIXES = listOf(
        ".mount",
        ".automount",
        ".socket",
        ".target",
        ".device",
        ".swap",
        ".slice",
        ".scope",
        ".path",
        ".timer",
    )

    const val PRIVILEGED_WAKE_TERMINAL_CMD =
        "am start --user current -a android.intent.action.MAIN -n com.android.virtualization.terminal/.new2.ui.MainActivity"

    const val PRIVILEGED_CHECK_VM_CMD =
        "ps -ef 2>/dev/null | grep crosvm_debian | grep -v grep | head -n 1"

    @Immutable
    data class ServiceCounts(
        val running: Int = 0,
        val installed: Int = 0,
        val stopped: Int = 0,
        val failed: Int = 0,
    )

    @Immutable
    data class BarSummary(
        val text: String,
        val tone: Tone,
        val active: Boolean,
        val counts: ServiceCounts,
    )

    fun normalizeUnitName(raw: String?): String? {
        if (raw == null) return null
        var name = raw.trim()
        if (name.isEmpty()) return null
        if (name.endsWith(".service")) {
            name = name.removeSuffix(".service")
        }
        if (name.isEmpty() || ".." in name || name.startsWith('.') || name.endsWith('.')) {
            return null
        }
        val lower = name.lowercase(Locale.US)
        if (DISALLOWED_SUFFIXES.any { lower.endsWith(it) }) {
            return null
        }
        return if (UNIT_RE.matches(name)) name else null
    }

    fun isStopProtected(unit: String?): Boolean = normalizeUnitName(unit) == SELF_UNIT

    fun isAllowedAction(action: String?): Boolean = action?.trim()?.lowercase(Locale.US) in ALLOWED_ACTIONS

    fun countServices(services: List<VmServiceInfo>): ServiceCounts {
        var running = 0
        var installed = 0
        var stopped = 0
        var failed = 0
        for (svc in services) {
            if (!svc.installed) continue
            installed++
            when {
                svc.active -> running++
                svc.state.equals("failed", ignoreCase = true) -> failed++
                else -> stopped++
            }
        }
        return ServiceCounts(
            running = running,
            installed = installed,
            stopped = stopped,
            failed = failed,
        )
    }

    fun formatUptime(uptimeSec: Long): String {
        val safe = uptimeSec.coerceAtLeast(0L)
        if (safe < 60L) return "<1m"
        val days = safe / 86_400L
        val hours = (safe % 86_400L) / 3_600L
        val minutes = (safe % 3_600L) / 60L
        return when {
            days > 0L -> "${days}d ${hours}h"
            hours > 0L -> "${hours}h ${minutes}m"
            else -> "${minutes}m"
        }
    }

    fun formatMemoryRatio(usedMb: Long, totalMb: Long): String {
        val safeUsed = usedMb.coerceAtLeast(0L)
        val safeTotal = totalMb.coerceAtLeast(0L)
        if (safeTotal <= 0L) return "--"
        return if (safeTotal >= 1024L) {
            val u = safeUsed / 1024.0
            val t = safeTotal / 1024.0
            String.format(Locale.US, "%.1f/%.1fG", u, t)
        } else {
            "${safeUsed}/${safeTotal}M"
        }
    }

    fun formatServiceMemory(memMb: Double?): String? {
        if (memMb == null || memMb <= 0.0) return null
        return if (memMb >= 1024.0) {
            String.format(Locale.US, "%.1f GB", memMb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f MB", memMb)
        }
    }

    fun unaddedSuggestions(allowlist: List<String>): List<String> {
        val existing = allowlist.mapNotNull(::normalizeUnitName).toSet()
        return QUICK_ADD_SUGGESTIONS.filter { it !in existing }
    }

    fun buildBarSummary(snap: LinuxVmSnapshot): BarSummary {
        val counts = countServices(snap.services)
        return when {
            !snap.checked -> BarSummary(
                text = "VM",
                tone = Tone.NORMAL,
                active = false,
                counts = counts,
            )
            snap.bootWatching && !snap.vmReachable -> BarSummary(
                text = "VM …",
                tone = Tone.NORMAL,
                active = false,
                counts = counts,
            )
            !snap.vmReachable -> BarSummary(
                text = "VM off",
                tone = Tone.WARN,
                active = true,
                counts = counts,
            )
            snap.bridgeOutdated -> BarSummary(
                text = "VM old",
                tone = Tone.WARN,
                active = true,
                counts = counts,
            )
            counts.installed == 0 -> BarSummary(
                text = "VM 0",
                tone = Tone.NORMAL,
                active = false,
                counts = counts,
            )
            counts.failed > 0 -> BarSummary(
                text = "VM ${counts.running}/${counts.installed}",
                tone = Tone.ALERT,
                active = true,
                counts = counts,
            )
            counts.running < counts.installed -> BarSummary(
                text = "VM ${counts.running}/${counts.installed}",
                tone = Tone.WARN,
                active = true,
                counts = counts,
            )
            else -> BarSummary(
                text = "VM ${counts.running}/${counts.installed}",
                tone = Tone.NORMAL,
                active = false,
                counts = counts,
            )
        }
    }
}
