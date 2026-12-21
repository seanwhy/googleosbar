package com.meridian11.books.bentobar.items

import android.content.Intent
import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.PopupSpec
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.ui.BentoGridRow
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.CompactFooterBar
import com.meridian11.books.bentobar.ui.FooterAction
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.InlineBanner
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.Meter
import com.meridian11.books.bentobar.ui.PopupTone
import com.meridian11.books.bentobar.ui.StatTile
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.ui.TextRow
import com.meridian11.books.bentobar.ui.rememberTick
import com.meridian11.books.bentobar.util.Dates
import com.meridian11.books.bentobar.util.Fmt
import com.meridian11.books.bentobar.util.Now
import com.meridian11.books.bentobar.util.Sym

private fun launchAppOrUrl(packages: List<String>, fallbackUrl: String) {
    val pm = Env.app.packageManager
    for (pkg in packages) {
        val launchIntent = pm.getLaunchIntentForPackage(pkg)
        if (launchIntent != null && Env.launch(launchIntent, quiet = true)) {
            return
        }
    }
    Env.launch(Intent(Intent.ACTION_VIEW, Uri.parse(fallbackUrl)))
}

private data class QuotaBarValues(
    val outerPercent: Int,
    val innerPercent: Int?,
    val usedMax: Float,
    val summary: String,
)

private fun isOfflineProblem(problem: QuotaProblem?): Boolean =
    problem == QuotaProblem.UNREACHABLE || problem == QuotaProblem.STALE

private fun problemLabel(problem: QuotaProblem): String = when (problem) {
    QuotaProblem.TIMEOUT -> Env.strOr(R.string.aiusage_problem_timeout, "Request timed out")
    QuotaProblem.ERROR -> Env.strOr(R.string.aiusage_problem_error, "Network error / fetch failed")
    QuotaProblem.STALE -> Env.strOr(R.string.aiusage_problem_stale, "Snapshot expired (not updated)")
    QuotaProblem.UNREACHABLE -> Env.strOr(R.string.aiusage_problem_unreachable, "Cannot connect to usage daemon")
    QuotaProblem.UNCONFIGURED -> Env.strOr(R.string.aiusage_problem_unconfigured, "Credentials not configured")
}

private fun formatRecordAge(epochSec: Long, nowMs: Long, h24: Boolean): String {
    val atMs = epochSec * 1000L
    val clock = Dates.format(Dates.timeSkeleton(h24, seconds = true), atMs)
    val ageMs = (nowMs - atMs).coerceAtLeast(0L)
    val age = Fmt.duration(ageMs)
    return Env.strOr(R.string.aiusage_record_age, "$clock ($age ago)", clock, age)
}

private fun <T> buildQuotaState(
    icon: String,
    widthKey: String,
    providerTitle: String,
    resolved: ResolvedQuota<T>,
    threshold: Float,
    startingTerminal: Boolean = false,
    extract: (T) -> QuotaBarValues,
    lastSummary: (T) -> String,
): ItemState {
    val live = resolved.live
    if (live != null) {
        val v = extract(live)
        return ItemState(
            icon = icon,
            text = "${v.outerPercent}%",
            quotaRing = QuotaRing(outerPercent = v.outerPercent, innerPercent = v.innerPercent, status = QuotaRingStatus.NORMAL),
            active = v.usedMax >= threshold,
            tone = Tone.NORMAL,
            widthKey = widthKey,
            desc = Env.strOr(R.string.aiusage_state_desc, "$providerTitle: ${v.summary}", providerTitle, v.summary),
            tooltip = "$providerTitle · ${v.summary}",
        )
    }

    val problem = resolved.problem ?: QuotaProblem.ERROR
    val starting = startingTerminal && isOfflineProblem(problem)
    val ringStatus = if (problem == QuotaProblem.UNCONFIGURED) QuotaRingStatus.UNAVAILABLE else QuotaRingStatus.TIMEOUT
    val shortText = if (problem == QuotaProblem.UNCONFIGURED) "--" else "TO"
    val problemText = if (starting) {
        Env.strOr(R.string.aiusage_starting_terminal, "Starting terminal daemon…")
    } else {
        problemLabel(problem)
    }
    val cachedNote = resolved.lastOk?.let {
        val summary = lastSummary(it)
        " · " + Env.strOr(R.string.aiusage_last_inline, "last $summary", summary)
    }.orEmpty()
    val problemDetail = "$problemText$cachedNote"
    val fullDesc = Env.strOr(R.string.aiusage_state_desc, "$providerTitle: $problemDetail", providerTitle, problemDetail)
    val shortLabel = when {
        problem == QuotaProblem.UNCONFIGURED -> Env.strOr(R.string.aiusage_label_unconfigured, "$providerTitle unconfigured", providerTitle)
        starting -> Env.strOr(R.string.aiusage_label_starting, "$providerTitle starting terminal", providerTitle)
        else -> Env.strOr(R.string.aiusage_label_timeout, "$providerTitle timed out", providerTitle)
    }

    return ItemState(
        icon = icon,
        text = shortText,
        label = shortLabel,
        quotaRing = QuotaRing(status = ringStatus),
        active = false,
        tone = Tone.NORMAL,
        widthKey = widthKey,
        desc = fullDesc,
        tooltip = fullDesc,
    )
}

private class AiUsageStaging(
    type: String,
    private val buildSample: (mode: String, nowSec: Long) -> AiUsageSnapshot?,
) {
    private val staged = Staged<AiUsageSnapshot>(type)
    val stages = listOf("stage timeout", "stage timeout-cached", "stage ok")

    fun of(item: ItemConfig): AiUsageSnapshot? = staged.of(item)

    fun debug(args: List<String>): String? = when (args.firstOrNull()) {
        "stage" -> {
            val mode = args.getOrNull(1).orEmpty()
            val sample = buildSample(mode, Now.wall() / 1000L)
            if (sample == null) null else {
                staged.value = sample
                Ticker.refresh()
                "staged $mode"
            }
        }
        "off" -> {
            staged.value = null
            Ticker.refresh()
            "staging off"
        }
        else -> null
    }
}

@Composable
private fun QuotaBucketTile(
    label: String,
    remainingPct: Int,
    fraction: Float,
    countdown: String,
    usedPct: Float,
    threshold: Float,
    historical: Boolean,
    normalBarColor: Color = MaterialTheme.colorScheme.primary,
) {
    val isCrit = !historical && usedPct >= threshold
    val valueColor = when {
        historical -> MaterialTheme.colorScheme.onSurfaceVariant
        isCrit -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val barColor = when {
        historical -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        isCrit -> MaterialTheme.colorScheme.error
        else -> normalBarColor
    }
    StatTile(
        label = label,
        value = "$remainingPct%",
        sub = countdown,
        valueColor = valueColor,
        meterFraction = fraction,
        meterColor = barColor,
    )
}

@Composable
private fun <T> QuotaProblemSection(
    resolved: ResolvedQuota<T>,
    nowMs: Long,
    startingTerminal: Boolean = false,
    renderCached: @Composable (T) -> Unit,
) {
    val problem = resolved.problem ?: QuotaProblem.ERROR
    val starting = startingTerminal && isOfflineProblem(problem)
    val tone = when {
        starting -> PopupTone.ACTIVE
        problem == QuotaProblem.UNCONFIGURED -> PopupTone.NEUTRAL
        else -> PopupTone.ERROR
    }
    val autoMin by AiUsageTerminal.autoMinimizeEnabled.collectAsState()
    val bannerSub = when {
        starting -> stringResource(
            if (autoMin) R.string.aiusage_starting_terminal_minimized
            else R.string.aiusage_starting_terminal_note,
        )
        else -> buildString {
            resolved.errorMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                append(stringResource(R.string.aiusage_reason, msg))
            }
            if (problem == QuotaProblem.STALE && resolved.snapshotUpdatedAtSec != null) {
                val lagMs = (nowMs - resolved.snapshotUpdatedAtSec * 1000L).coerceAtLeast(0L)
                if (isNotEmpty()) append(" · ")
                append(stringResource(R.string.aiusage_stale_lag, Fmt.duration(lagMs)))
            }
        }.ifBlank { null }
    }
    InlineBanner(
        title = if (starting) stringResource(R.string.aiusage_starting_terminal) else problemLabel(problem),
        subtitle = bannerSub,
        tone = tone,
    )

    val lastOk = resolved.lastOk
    if (lastOk != null) {
        val h24 = DateFormat.is24HourFormat(LocalContext.current)
        val timeDesc = resolved.lastOkAtSec?.let { formatRecordAge(it, nowMs, h24) }
        Spacer(Modifier.height(6.dp))
        BentoGroup(
            title = if (timeDesc != null) stringResource(R.string.aiusage_last_ok_with_time, timeDesc)
            else stringResource(R.string.aiusage_last_ok),
        ) {
            renderCached(lastOk)
        }
    } else if (!starting && problem != QuotaProblem.UNCONFIGURED) {
        Spacer(Modifier.height(4.dp))
        MenuNote(stringResource(R.string.aiusage_no_history))
    }
}

@Composable
private fun AiQuotaFooterBar(
    resolved: ResolvedQuota<*>,
    openLabelRes: Int,
    onOpen: () -> Unit,
    onSettings: () -> Unit,
) {
    CompactFooterBar {
        FooterAction(Sym.REFRESH, stringResource(R.string.aiusage_retry_now)) {
            AiUsageReader.forceRefresh()
        }
        if (resolved.live == null && isOfflineProblem(resolved.problem)) {
            FooterAction(Sym.PLAY_ARROW, stringResource(R.string.aiusage_launch_terminal)) {
                AiUsageReader.launchTerminalNow()
            }
        }
        FooterAction(Sym.OPEN_IN_NEW, stringResource(openLabelRes), onClick = onOpen)
        FooterAction(Sym.SETTINGS, stringResource(R.string.context_item_settings), onClick = onSettings)
    }
}

@Composable
private fun AiUsageTerminalOption() {
    val autoStart by AiUsageTerminal.autoStartEnabled.collectAsState()
    val autoMinimize by AiUsageTerminal.autoMinimizeEnabled.collectAsState()
    SwitchRow(
        label = stringResource(R.string.ai_usage_options_auto_terminal),
        checked = autoStart,
        help = stringResource(R.string.ai_usage_options_auto_terminal_help),
    ) {
        AiUsageTerminal.setAutoStartEnabled(it)
    }
    SwitchRow(
        label = stringResource(R.string.ai_usage_options_auto_minimize_terminal),
        checked = autoMinimize,
        help = stringResource(R.string.ai_usage_options_auto_minimize_terminal_help),
    ) {
        AiUsageTerminal.setAutoMinimizeEnabled(it)
    }
}

@Composable
private fun LiveUpdatedNote(epochSec: Long?, nowMs: Long) {
    if (epochSec == null || epochSec <= 0L) return
    val h24 = DateFormat.is24HourFormat(LocalContext.current)
    Spacer(Modifier.height(6.dp))
    MenuNote(stringResource(R.string.aiusage_last_updated, formatRecordAge(epochSec, nowMs, h24)))
}

@Composable
private fun AntigravityDetails(ag: AntigravityQuota, threshold: Float, historical: Boolean) {
    BentoGroup(
        title = stringResource(
            if (historical) R.string.aiusage_gemini_models_cached
            else R.string.aiusage_gemini_models_primary,
        ),
    ) {
        BentoGridRow(
            first = {
                ag.gemini5h?.let { b ->
                    QuotaBucketTile(
                        label = stringResource(R.string.aiusage_5h_remaining_inner),
                        remainingPct = b.remaining.toInt(),
                        fraction = b.fraction,
                        countdown = b.formattedCountdown(),
                        usedPct = b.usedPercent ?: 0f,
                        threshold = threshold,
                        historical = historical,
                        normalBarColor = MaterialTheme.colorScheme.primary,
                    )
                }
            },
            second = {
                ag.geminiWeekly?.let { b ->
                    QuotaBucketTile(
                        label = stringResource(R.string.aiusage_weekly_remaining_outer),
                        remainingPct = b.remaining.toInt(),
                        fraction = b.fraction,
                        countdown = b.formattedCountdown(),
                        usedPct = b.usedPercent ?: 0f,
                        threshold = threshold,
                        historical = historical,
                        normalBarColor = MaterialTheme.colorScheme.secondary,
                    )
                }
            },
        )
    }
    if (ag.claude5h != null || ag.claudeWeekly != null) {
        Spacer(Modifier.height(6.dp))
        BentoGroup(title = stringResource(R.string.aiusage_claude_gpt_models)) {
            BentoGridRow(
                first = {
                    ag.claude5h?.let { c5 ->
                        QuotaBucketTile(
                            label = stringResource(R.string.aiusage_5h_remaining),
                            remainingPct = c5.remaining.toInt(),
                            fraction = c5.fraction,
                            countdown = c5.formattedCountdown(),
                            usedPct = c5.usedPercent ?: 0f,
                            threshold = threshold,
                            historical = historical,
                            normalBarColor = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                second = {
                    ag.claudeWeekly?.let { cw ->
                        QuotaBucketTile(
                            label = stringResource(R.string.aiusage_weekly_remaining),
                            remainingPct = cw.remaining.toInt(),
                            fraction = cw.fraction,
                            countdown = cw.formattedCountdown(),
                            usedPct = cw.usedPercent ?: 0f,
                            threshold = threshold,
                            historical = historical,
                            normalBarColor = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun CodexDetails(cx: CodexQuota, threshold: Float, historical: Boolean) {
    BentoGridRow(
        first = {
            cx.window5h?.let { w ->
                QuotaBucketTile(
                    label = stringResource(R.string.aiusage_5h_remaining_inner),
                    remainingPct = w.remaining.toInt(),
                    fraction = w.fraction,
                    countdown = w.formattedCountdown(),
                    usedPct = w.usedPercent ?: 0f,
                    threshold = threshold,
                    historical = historical,
                    normalBarColor = MaterialTheme.colorScheme.primary,
                )
            }
        },
        second = {
            cx.windowWeekly?.let { w ->
                QuotaBucketTile(
                    label = stringResource(R.string.aiusage_weekly_remaining_outer),
                    remainingPct = w.remaining.toInt(),
                    fraction = w.fraction,
                    countdown = w.formattedCountdown(),
                    usedPct = w.usedPercent ?: 0f,
                    threshold = threshold,
                    historical = historical,
                    normalBarColor = MaterialTheme.colorScheme.tertiary,
                )
            }
        },
    )
}

@Composable
private fun GrokCycleDetails(
    cycle: GrokCycle,
    threshold: Float,
    historical: Boolean,
) {
    val rem = cycle.remaining.toInt()
    val used = cycle.usedPercent?.toInt() ?: (100 - rem)
    val isCrit = !historical && (cycle.usedPercent ?: 0f) >= threshold
    val valueColor = when {
        historical -> MaterialTheme.colorScheme.onSurfaceVariant
        isCrit -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val barColor = when {
        historical -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        isCrit -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    StatTile(
        label = stringResource(R.string.aiusage_weekly_remaining),
        value = "$rem%",
        sub = stringResource(R.string.aiusage_grok_cycle_value, rem, used, cycle.formattedCountdown()),
        valueColor = valueColor,
        meterFraction = cycle.fraction,
        meterColor = barColor,
    )
}

/**
 * 1. Independent Antigravity Item (Official A-Arch icon + Concentric 5h/Weekly Dual-Ring with centered remaining %)
 */
object AntigravityItem : ItemType("ai_antigravity", R.string.item_ai_antigravity_title, "brand:antigravity", R.string.item_ai_antigravity_desc) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 460
    override val popupSpec = PopupSpec.grid(460)
    override val canBeActive = true
    private val critThreshold = Threshold("critPct", 80, 50..95, step = 5) { "$it%" }
    override val trigger = Trigger(R.string.trigger_ai_usage, R.string.trigger_ai_usage_short, critThreshold)

    private val sampleOk = AntigravityQuota(
        status = "ok",
        gemini5h = QuotaBucket(usedPercent = 12f, remainingPercent = 88f, resetInSec = 14400L),
        geminiWeekly = QuotaBucket(usedPercent = 26f, remainingPercent = 74f, resetInSec = 259200L),
    )

    private val staging = AiUsageStaging(type) { mode, nowSec ->
        val timeoutErr = Env.strOr(R.string.aiusage_staged_timeout, "Request timed out (staged)")
        when (mode) {
            "ok" -> AiUsageSnapshot(updatedAt = nowSec, antigravity = sampleOk.copy(fetchedAt = nowSec, lastOkAt = nowSec))
            "timeout" -> AiUsageSnapshot(updatedAt = nowSec, antigravity = AntigravityQuota(status = "timeout", error = timeoutErr))
            "timeout-cached" -> AiUsageSnapshot(
                updatedAt = nowSec,
                antigravity = AntigravityQuota(status = "timeout", error = timeoutErr, lastOkAt = nowSec - 420L, lastOk = sampleOk),
            )
            else -> null
        }
    }

    override val stages get() = staging.stages
    override fun debug(args: List<String>) = staging.debug(args)

    private fun resolve(item: ItemConfig, nowMs: Long): ResolvedQuota<AntigravityQuota> {
        val customPath = item.opt("snapshotPath", "").takeIf { it.isNotEmpty() }
        return AiUsageReader.resolveAntigravity(nowMs, customPath, staging.of(item))
    }

    private fun isStartingTerminal(item: ItemConfig): Boolean =
        staging.of(item) == null && item.opt("snapshotPath", "").isEmpty() && AiUsageReader.isStartingTerminal()

    override fun state(item: ItemConfig): ItemState {
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        return buildQuotaState(
            icon = "brand:antigravity",
            widthKey = "ai_antigravity",
            providerTitle = "Antigravity",
            resolved = resolve(item, nowMs),
            threshold = threshold,
            startingTerminal = isStartingTerminal(item),
            extract = { ag ->
                val g5hRem = ag.gemini5h?.remaining?.toInt() ?: 100
                val gWRem = ag.geminiWeekly?.remaining?.toInt() ?: 100
                val usedMax = maxOf(ag.gemini5h?.usedPercent ?: 0f, ag.geminiWeekly?.usedPercent ?: 0f)
                QuotaBarValues(
                    gWRem,
                    g5hRem,
                    usedMax,
                    Env.strOr(R.string.aiusage_summary_5h_weekly, "5h ${g5hRem}% · Weekly ${gWRem}%", g5hRem, gWRem),
                )
            },
            lastSummary = { ag -> "${ag.geminiWeekly?.remaining?.toInt() ?: ag.gemini5h?.remaining?.toInt() ?: 0}%" },
        )
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        rememberTick()
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        val resolved = resolve(item, nowMs)
        val startingTerminal = isStartingTerminal(item)

        MenuScaffold(
            icon = "brand:antigravity",
            title = stringResource(R.string.item_ai_antigravity_title),
            subtitle = stringResource(R.string.aiusage_antigravity_subtitle),
            footer = {
                AiQuotaFooterBar(
                    resolved = resolved,
                    openLabelRes = R.string.aiusage_open_antigravity,
                    onOpen = {
                        host.close()
                        launchAppOrUrl(
                            listOf("com.google.android.apps.antigravity", "com.google.antigravity", "com.android.virtualization.terminal"),
                            "https://idx.google.com",
                        )
                    },
                    onSettings = { host.openItemSettings(item.id) },
                )
            },
        ) {
            val live = resolved.live
            if (live != null) {
                AntigravityDetails(live, threshold, historical = false)
                LiveUpdatedNote(resolved.lastOkAtSec ?: resolved.snapshotUpdatedAtSec, nowMs)
            } else {
                QuotaProblemSection(resolved, nowMs, startingTerminal) { cached ->
                    AntigravityDetails(cached, threshold, historical = true)
                }
            }
        }
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { _, _ ->
        AiUsageTerminalOption()
    }
}

/**
 * 2. Independent Codex Item (Official OpenAI 6-petal Blossom icon + Concentric 5h/Weekly Dual-Ring with centered remaining %)
 */
object CodexItem : ItemType("ai_codex", R.string.item_ai_codex_title, "brand:codex", R.string.item_ai_codex_desc) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 460
    override val popupSpec = PopupSpec.grid(460)
    override val canBeActive = true
    private val critThreshold = Threshold("critPct", 80, 50..95, step = 5) { "$it%" }
    override val trigger = Trigger(R.string.trigger_ai_usage, R.string.trigger_ai_usage_short, critThreshold)

    private val sampleOk = CodexQuota(
        status = "ok",
        planType = "plus",
        window5h = CodexWindow(usedPercent = 20f, remainingPercent = 80f, resetInSec = 7200L),
        windowWeekly = CodexWindow(usedPercent = 35f, remainingPercent = 65f, resetInSec = 259200L),
    )

    private val staging = AiUsageStaging(type) { mode, nowSec ->
        val timeoutErr = Env.strOr(R.string.aiusage_staged_timeout, "Request timed out (staged)")
        when (mode) {
            "ok" -> AiUsageSnapshot(updatedAt = nowSec, codex = sampleOk.copy(fetchedAt = nowSec, lastOkAt = nowSec))
            "timeout" -> AiUsageSnapshot(updatedAt = nowSec, codex = CodexQuota(status = "timeout", error = timeoutErr))
            "timeout-cached" -> AiUsageSnapshot(
                updatedAt = nowSec,
                codex = CodexQuota(status = "timeout", error = timeoutErr, lastOkAt = nowSec - 420L, lastOk = sampleOk),
            )
            else -> null
        }
    }

    override val stages get() = staging.stages
    override fun debug(args: List<String>) = staging.debug(args)

    private fun resolve(item: ItemConfig, nowMs: Long): ResolvedQuota<CodexQuota> {
        val customPath = item.opt("snapshotPath", "").takeIf { it.isNotEmpty() }
        return AiUsageReader.resolveCodex(nowMs, customPath, staging.of(item))
    }

    private fun isStartingTerminal(item: ItemConfig): Boolean =
        staging.of(item) == null && item.opt("snapshotPath", "").isEmpty() && AiUsageReader.isStartingTerminal()

    override fun state(item: ItemConfig): ItemState {
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        return buildQuotaState(
            icon = "brand:codex",
            widthKey = "ai_codex",
            providerTitle = "Codex",
            resolved = resolve(item, nowMs),
            threshold = threshold,
            startingTerminal = isStartingTerminal(item),
            extract = { cx ->
                val cx5hRem = cx.window5h?.remaining?.toInt() ?: 100
                val cxWRem = cx.windowWeekly?.remaining?.toInt() ?: cx5hRem
                val usedMax = maxOf(cx.window5h?.usedPercent ?: 0f, cx.windowWeekly?.usedPercent ?: 0f)
                QuotaBarValues(
                    cxWRem,
                    cx5hRem,
                    usedMax,
                    Env.strOr(R.string.aiusage_summary_5h_weekly, "5h ${cx5hRem}% · Weekly ${cxWRem}%", cx5hRem, cxWRem),
                )
            },
            lastSummary = { cx -> "${cx.windowWeekly?.remaining?.toInt() ?: cx.window5h?.remaining?.toInt() ?: 0}%" },
        )
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        rememberTick()
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        val resolved = resolve(item, nowMs)
        val startingTerminal = isStartingTerminal(item)
        val plan = (resolved.live?.planType ?: resolved.lastOk?.planType ?: "PLUS").uppercase()

        MenuScaffold(
            icon = "brand:codex",
            title = stringResource(R.string.item_ai_codex_title),
            subtitle = stringResource(R.string.aiusage_codex_subtitle, plan),
            footer = {
                AiQuotaFooterBar(
                    resolved = resolved,
                    openLabelRes = R.string.aiusage_open_codex,
                    onOpen = {
                        host.close()
                        launchAppOrUrl(listOf("com.openai.chatgpt"), "https://chatgpt.com/codex")
                    },
                    onSettings = { host.openItemSettings(item.id) },
                )
            },
        ) {
            val live = resolved.live
            if (live != null) {
                BentoGroup { CodexDetails(live, threshold, historical = false) }
                LiveUpdatedNote(resolved.lastOkAtSec ?: resolved.snapshotUpdatedAtSec, nowMs)
            } else {
                QuotaProblemSection(resolved, nowMs, startingTerminal) { cached ->
                    CodexDetails(cached, threshold, historical = true)
                }
            }
        }
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { _, _ ->
        AiUsageTerminalOption()
    }
}

/**
 * 3. Independent Grok Item (Grok Orbital Slash icon + Single Weekly Remaining Ring with centered %)
 */
object GrokItem : ItemType("ai_grok", R.string.item_ai_grok_title, "brand:grok", R.string.item_ai_grok_desc) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 460
    override val popupSpec = PopupSpec.grid(460)
    override val canBeActive = true
    private val critThreshold = Threshold("critPct", 80, 50..95, step = 5) { "$it%" }
    override val trigger = Trigger(R.string.trigger_ai_usage, R.string.trigger_ai_usage_short, critThreshold)

    private val sampleOk = GrokQuota(
        status = "ok",
        tier = "GrokPro",
        cycle = GrokCycle(usedPercent = 24f, remainingPercent = 76f, resetInSec = 259200L),
    )

    private val staging = AiUsageStaging(type) { mode, nowSec ->
        val timeoutErr = Env.strOr(R.string.aiusage_staged_timeout, "Request timed out (staged)")
        when (mode) {
            "ok" -> AiUsageSnapshot(updatedAt = nowSec, grok = sampleOk.copy(fetchedAt = nowSec, lastOkAt = nowSec))
            "timeout" -> AiUsageSnapshot(updatedAt = nowSec, grok = GrokQuota(status = "timeout", error = timeoutErr))
            "timeout-cached" -> AiUsageSnapshot(
                updatedAt = nowSec,
                grok = GrokQuota(status = "timeout", error = timeoutErr, lastOkAt = nowSec - 420L, lastOk = sampleOk),
            )
            else -> null
        }
    }

    override val stages get() = staging.stages
    override fun debug(args: List<String>) = staging.debug(args)

    private fun resolve(item: ItemConfig, nowMs: Long): ResolvedQuota<GrokQuota> {
        val customPath = item.opt("snapshotPath", "").takeIf { it.isNotEmpty() }
        return AiUsageReader.resolveGrok(nowMs, customPath, staging.of(item))
    }

    private fun isStartingTerminal(item: ItemConfig): Boolean =
        staging.of(item) == null && item.opt("snapshotPath", "").isEmpty() && AiUsageReader.isStartingTerminal()

    override fun state(item: ItemConfig): ItemState {
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        return buildQuotaState(
            icon = "brand:grok",
            widthKey = "ai_grok",
            providerTitle = "Grok",
            resolved = resolve(item, nowMs),
            threshold = threshold,
            startingTerminal = isStartingTerminal(item),
            extract = { gk ->
                val gkWRem = gk.cycle?.remaining?.toInt() ?: 100
                val usedPct = gk.cycle?.usedPercent ?: 0f
                QuotaBarValues(
                    gkWRem,
                    null,
                    usedPct,
                    Env.strOr(R.string.aiusage_summary_weekly_remaining, "Weekly ${gkWRem}% remaining", gkWRem),
                )
            },
            lastSummary = { gk -> "${gk.cycle?.remaining?.toInt() ?: 0}%" },
        )
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        rememberTick()
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        val resolved = resolve(item, nowMs)
        val startingTerminal = isStartingTerminal(item)
        val tier = resolved.live?.tier ?: resolved.lastOk?.tier ?: "SuperGrok"

        MenuScaffold(
            icon = "brand:grok",
            title = stringResource(R.string.item_ai_grok_title),
            subtitle = stringResource(R.string.aiusage_grok_subtitle, tier),
            footer = {
                AiQuotaFooterBar(
                    resolved = resolved,
                    openLabelRes = R.string.aiusage_open_grok,
                    onOpen = {
                        host.close()
                        launchAppOrUrl(listOf("ai.x.grok"), "https://grok.com")
                    },
                    onSettings = { host.openItemSettings(item.id) },
                )
            },
        ) {
            val live = resolved.live
            if (live != null && live.cycle != null) {
                BentoGroup { GrokCycleDetails(live.cycle, threshold, historical = false) }
                LiveUpdatedNote(resolved.lastOkAtSec ?: resolved.snapshotUpdatedAtSec, nowMs)
            } else {
                QuotaProblemSection(resolved, nowMs, startingTerminal) { cached ->
                    cached.cycle?.let { GrokCycleDetails(it, threshold, historical = true) }
                }
            }
        }
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { _, _ ->
        AiUsageTerminalOption()
    }
}

/**
 * 4. Independent Grok Bot Item (Grok Bot Visor Robot icon + Single Weekly Remaining Ring with centered %)
 */
object GrokBotItem : ItemType("ai_grok_bot", R.string.item_ai_grok_bot_title, "brand:grok_bot", R.string.item_ai_grok_bot_desc) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 460
    override val popupSpec = PopupSpec.grid(460)
    override val canBeActive = true
    private val critThreshold = Threshold("critPct", 80, 50..95, step = 5) { "$it%" }
    override val trigger = Trigger(R.string.trigger_ai_usage, R.string.trigger_ai_usage_short, critThreshold)

    private val sampleBuild = GrokCycle(usedPercent = 49f, remainingPercent = 51f, resetInSec = 194073L)

    private val staging = AiUsageStaging(type) { mode, nowSec ->
        val wsTimeoutErr = Env.strOr(R.string.aiusage_staged_ws_timeout, "WS timed out (staged)")
        when (mode) {
            "ok" -> AiUsageSnapshot(
                updatedAt = nowSec,
                grok = GrokQuota(
                    status = "ok",
                    cycle = GrokCycle(usedPercent = 19f, remainingPercent = 81f),
                    grokBuildStatus = "ok",
                    grokBuild = sampleBuild,
                    grokBuildOkAt = nowSec,
                ),
            )
            "timeout" -> AiUsageSnapshot(
                updatedAt = nowSec,
                grok = GrokQuota(
                    status = "ok",
                    cycle = GrokCycle(usedPercent = 19f, remainingPercent = 81f),
                    grokBuildStatus = "timeout",
                    grokBuildError = wsTimeoutErr,
                ),
            )
            "timeout-cached" -> AiUsageSnapshot(
                updatedAt = nowSec,
                grok = GrokQuota(
                    status = "ok",
                    cycle = GrokCycle(usedPercent = 19f, remainingPercent = 81f),
                    grokBuildStatus = "timeout",
                    grokBuildError = wsTimeoutErr,
                    grokBuildOkAt = nowSec - 420L,
                    lastOkGrokBuild = sampleBuild,
                ),
            )
            else -> null
        }
    }

    override val stages get() = staging.stages
    override fun debug(args: List<String>) = staging.debug(args)

    private fun resolve(item: ItemConfig, nowMs: Long): ResolvedQuota<GrokCycle> {
        val customPath = item.opt("snapshotPath", "").takeIf { it.isNotEmpty() }
        return AiUsageReader.resolveGrokBot(nowMs, customPath, staging.of(item))
    }

    private fun isStartingTerminal(item: ItemConfig): Boolean =
        staging.of(item) == null && item.opt("snapshotPath", "").isEmpty() && AiUsageReader.isStartingTerminal()

    override fun state(item: ItemConfig): ItemState {
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        return buildQuotaState(
            icon = "brand:grok_bot",
            widthKey = "ai_grok_bot",
            providerTitle = "Grok Bot",
            resolved = resolve(item, nowMs),
            threshold = threshold,
            startingTerminal = isStartingTerminal(item),
            extract = { b ->
                val rem = b.remaining.toInt()
                val usedPct = b.usedPercent ?: (100f - rem)
                QuotaBarValues(
                    rem,
                    null,
                    usedPct,
                    Env.strOr(R.string.aiusage_summary_remaining, "${rem}% remaining", rem),
                )
            },
            lastSummary = { b -> "${b.remaining.toInt()}%" },
        )
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host ->
        rememberTick()
        val nowMs = Now.wall()
        val threshold = critThreshold.of(item).toFloat()
        val resolved = resolve(item, nowMs)
        val startingTerminal = isStartingTerminal(item)

        MenuScaffold(
            icon = "brand:grok_bot",
            title = stringResource(R.string.item_ai_grok_bot_title),
            subtitle = stringResource(R.string.aiusage_grok_bot_subtitle),
            footer = {
                AiQuotaFooterBar(
                    resolved = resolved,
                    openLabelRes = R.string.aiusage_open_grok_bot,
                    onOpen = {
                        host.close()
                        launchAppOrUrl(listOf("ai.x.grok"), "https://grok.com/c")
                    },
                    onSettings = { host.openItemSettings(item.id) },
                )
            },
        ) {
            val live = resolved.live
            if (live != null) {
                BentoGroup { GrokCycleDetails(live, threshold, historical = false) }
                LiveUpdatedNote(resolved.lastOkAtSec ?: resolved.snapshotUpdatedAtSec, nowMs)
            } else {
                QuotaProblemSection(resolved, nowMs, startingTerminal) { cached ->
                    GrokCycleDetails(cached, threshold, historical = true)
                }
            }
        }
    }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { _, _ ->
        AiUsageTerminalOption()
    }
}

/**
 * Legacy combined AI usage item kept for backwards-compatibility.
 */
object AiUsageItem : ItemType("ai_usage", R.string.item_ai_usage_title, Sym.BOLT, R.string.item_ai_usage_desc) {
    override val group = ItemGroup.TOOLS
    override val menuWidthDp = 460
    override val popupSpec = PopupSpec.grid(460)
    override val canBeActive = true
    private val critThreshold = Threshold("critPct", 80, 50..95, step = 5) { "$it%" }
    override val trigger = Trigger(R.string.trigger_ai_usage, R.string.trigger_ai_usage_short, critThreshold)

    override fun state(item: ItemConfig): ItemState = AntigravityItem.state(item)
    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host -> AntigravityItem.menu(item, host) }
    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { item, set ->
        AiUsageTerminalOption()
        TextRow(
            stringResource(R.string.ai_usage_options_path),
            item.opt("snapshotPath", ""),
            placeholder = "/storage/emulated/10/Codes/googleosbar/ai_usage_snapshot.json",
            help = stringResource(R.string.ai_usage_options_path_help),
            maxLength = 200
        ) {
            set(item.with("snapshotPath", it.trim().ifBlank { null }))
        }
    }
}
