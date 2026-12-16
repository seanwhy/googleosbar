package com.meridian11.books.bentobar.items

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.ui.ChoiceRow
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.util.Now
import com.meridian11.books.bentobar.util.Sym

/**
 * Attention monitor: real-time on-device head pose & eye gaze classification using the computer's
 * camera, displaying whether the user is focused on the screen or looking elsewhere.
 */
object AttentionItem : ItemType("attention", R.string.item_attention_title, Sym.VISIBILITY, R.string.item_attention_desc) {
    override val group = ItemGroup.TOOLS
    override val needs = listOf(Access.CAMERA)
    override val canBeActive = true
    override val addsWhenActive = false
    override val staysOpen = true
    override val menuWidthDp = 336
    override val trigger = Trigger(R.string.trigger_attention, R.string.trigger_attention_short)

    internal val sensitivity = Opt.oneOf("sensitivity", "balanced", "fast", "balanced", "relaxed")
    internal val showDuration = Opt.bool("duration", false)
    internal val waveLock = Opt.bool("waveLock", true)
    internal val xStopAll = Opt.bool("xStopAll", true)
    internal val vScreenshot = Opt.bool("vScreenshot", true)

    internal var staged by mutableStateOf<AttentionSnapshot?>(null)
    internal var stagedNoAccess by mutableStateOf(false)

    internal fun shown(): AttentionSnapshot = when {
        stagedNoAccess -> AttentionSnapshot(runState = AttentionRunState.NO_PERMISSION)
        staged != null -> staged!!
        else -> AttentionController.state.value
    }

    override fun state(item: ItemConfig): ItemState =
        AttentionRules.barState(shown(), Now.elapsed(), showDuration.of(item))

    override fun onLive() = AttentionController.onBarLive()

    override fun onIdle() = AttentionController.onBarIdle()

    override fun sample(now: Long) = AttentionController.onTick(now)

    override fun settle(why: Settle) = AttentionController.settle(why)

    override fun menuOpening(item: ItemConfig) = Setup.refresh(Env.app)

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host -> AttentionMenu(item, host) }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { item, set ->
        ChoiceRow(
            stringResource(R.string.attention_opt_sensitivity),
            listOf(
                "fast" to stringResource(R.string.attention_opt_fast),
                "balanced" to stringResource(R.string.attention_opt_balanced),
                "relaxed" to stringResource(R.string.attention_opt_relaxed),
            ),
            sensitivity.of(item),
            help = stringResource(R.string.attention_opt_sensitivity_help),
        ) { set(item.with(sensitivity.key, it.takeIf { v -> v != sensitivity.default })) }
        SwitchRow(
            stringResource(R.string.attention_opt_duration),
            showDuration.of(item),
            help = stringResource(R.string.attention_opt_duration_help),
        ) { set(item.with(showDuration.key, if (it) "true" else null)) }
        SwitchRow(
            stringResource(R.string.attention_opt_wave_lock),
            waveLock.of(item),
            help = stringResource(R.string.attention_opt_wave_lock_help),
        ) { set(item.with(waveLock.key, if (it) null else "false")) }
        SwitchRow(
            stringResource(R.string.attention_opt_x_stop),
            xStopAll.of(item),
            help = stringResource(R.string.attention_opt_x_stop_help),
        ) { set(item.with(xStopAll.key, if (it) null else "false")) }
        SwitchRow(
            stringResource(R.string.attention_opt_v_screenshot),
            vScreenshot.of(item),
            help = stringResource(R.string.attention_opt_v_screenshot_help),
        ) { set(item.with(vScreenshot.key, if (it) null else "false")) }
    }

    override val stages = listOf(
        "stage focused",
        "stage left",
        "stage down",
        "stage away",
        "stage alert",
        "stage busy",
        "stage noaccess",
    )

    override fun debug(args: List<String>): String? = when (args.firstOrNull()) {
        null -> {
            val s = AttentionController.state.value
            "staged=${staged != null} noaccess=$stagedNoAccess state=${s.runState} dir=${s.direction} enabled=${s.userEnabled}"
        }
        "stage" -> {
            val arg = args.getOrNull(1)
            if (arg == "noaccess") {
                staged = null
                stagedNoAccess = true
                Ticker.refresh(type)
                "staged noaccess"
            } else {
                val now = Now.elapsed()
                val baseStats = AttentionStats(
                    totalMs = 120_000L,
                    focusedMs = 96_000L,
                    byDirection = mapOf(
                        AttentionDirection.FOCUSED to 96_000L,
                        AttentionDirection.LEFT to 12_000L,
                        AttentionDirection.DOWN to 8_000L,
                        AttentionDirection.AWAY to 4_000L,
                    ),
                )
                val snap = when (arg) {
                    "focused" -> AttentionSnapshot(
                        runState = AttentionRunState.RUNNING,
                        userEnabled = true,
                        direction = AttentionDirection.FOCUSED,
                        directionSinceMs = now - 45_000L,
                        lastPose = AttentionPose(1.2f, -5.0f, 0.02f, -0.10f),
                        effectiveYawDeg = 1.2f,
                        effectivePitchDeg = 1.0f,
                        stats = baseStats,
                        fps = 3.5f,
                    )
                    "left" -> AttentionSnapshot(
                        runState = AttentionRunState.RUNNING,
                        userEnabled = true,
                        direction = AttentionDirection.LEFT,
                        directionSinceMs = now - 4_000L,
                        awaySinceMs = now - 4_000L,
                        lastPose = AttentionPose(-24.0f, -4.0f, -0.35f, -0.10f),
                        effectiveYawDeg = -28.0f,
                        effectivePitchDeg = 2.0f,
                        stats = baseStats,
                        fps = 3.5f,
                    )
                    "down" -> AttentionSnapshot(
                        runState = AttentionRunState.RUNNING,
                        userEnabled = true,
                        direction = AttentionDirection.DOWN,
                        directionSinceMs = now - 6_000L,
                        awaySinceMs = now - 6_000L,
                        lastPose = AttentionPose(0.5f, -25.0f, 0.0f, -0.45f),
                        effectiveYawDeg = 0.5f,
                        effectivePitchDeg = -22.0f,
                        stats = baseStats,
                        fps = 3.5f,
                    )
                    "away" -> AttentionSnapshot(
                        runState = AttentionRunState.RUNNING,
                        userEnabled = true,
                        direction = AttentionDirection.AWAY,
                        directionSinceMs = now - 8_000L,
                        awaySinceMs = now - 8_000L,
                        stats = baseStats,
                        fps = 3.5f,
                    )
                    "alert" -> AttentionSnapshot(
                        runState = AttentionRunState.RUNNING,
                        userEnabled = true,
                        direction = AttentionDirection.LEFT,
                        alerting = true,
                        directionSinceMs = now - 20_000L,
                        awaySinceMs = now - 20_000L,
                        lastPose = AttentionPose(-28.0f, -5.0f, -0.40f, -0.12f),
                        effectiveYawDeg = -32.0f,
                        effectivePitchDeg = 0.5f,
                        stats = baseStats,
                        fps = 3.5f,
                    )
                    "busy" -> AttentionSnapshot(
                        runState = AttentionRunState.PAUSED_BUSY,
                        userEnabled = true,
                        stats = baseStats,
                    )
                    else -> null
                }
                if (snap == null) null else {
                    stagedNoAccess = false
                    staged = snap
                    Ticker.refresh(type)
                    "staged $arg"
                }
            }
        }
        "off" -> {
            staged = null
            stagedNoAccess = false
            Ticker.refresh(type)
            "staging off"
        }
        else -> null
    }
}
