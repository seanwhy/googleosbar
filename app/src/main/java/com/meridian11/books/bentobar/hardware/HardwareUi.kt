package com.meridian11.books.bentobar.hardware

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.TouchpadVisualizerChoices
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.ui.Bento
import com.meridian11.books.bentobar.ui.BentoButton
import com.meridian11.books.bentobar.ui.BentoGridRow
import com.meridian11.books.bentobar.ui.BentoGroup
import com.meridian11.books.bentobar.ui.BentoSlider
import com.meridian11.books.bentobar.ui.BentoSplitPane
import com.meridian11.books.bentobar.ui.ButtonKind
import com.meridian11.books.bentobar.ui.ChoiceRow
import com.meridian11.books.bentobar.ui.ChoiceSetting
import com.meridian11.books.bentobar.ui.CompactFooterBar
import com.meridian11.books.bentobar.ui.FooterAction
import com.meridian11.books.bentobar.ui.KeyValueRow
import com.meridian11.books.bentobar.ui.MenuButton
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuScaffold
import com.meridian11.books.bentobar.ui.ModePillRow
import com.meridian11.books.bentobar.ui.PageCard
import com.meridian11.books.bentobar.ui.PageSection
import com.meridian11.books.bentobar.ui.QuickActionTile
import com.meridian11.books.bentobar.ui.RowLine
import com.meridian11.books.bentobar.ui.Segment
import com.meridian11.books.bentobar.ui.SegmentPart
import com.meridian11.books.bentobar.ui.SettingRow
import com.meridian11.books.bentobar.ui.SliderValue
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.ui.Space
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.ui.SwitchSetting
import com.meridian11.books.bentobar.ui.TextSetting
import com.meridian11.books.bentobar.ui.ToggleTile
import com.meridian11.books.bentobar.ui.WideSettingRow
import com.meridian11.books.bentobar.ui.tabular
import com.meridian11.books.bentobar.util.Sym
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Look-page control center for the four companion hardware modules:
 * touchpad proxy, lid-closed keep-awake, Gemini lightbar, and power/fan/system control.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HardwareSettingsSection() {
    val snap by HardwareController.snapshot.collectAsState()
    var tabIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        HardwareController.refreshIfStale()
    }

    val stateBadge = when {
        snap.busy -> stringResource(R.string.hardware_state_refreshing)
        !snap.checked -> stringResource(R.string.hardware_state_idle)
        !snap.suGranted -> stringResource(R.string.hardware_state_no_su)
        !snap.anyInstalled -> stringResource(R.string.hardware_state_none)
        else -> stringResource(R.string.hardware_state_active_fmt, snap.runningCount, snap.installedCount)
    }

    PageSection(
        title = stringResource(R.string.hardware_section_title),
        sub = stringResource(R.string.hardware_section_sub),
        end = {
            Text(
                text = stateBadge,
                style = Bento.type.small,
                color = if (snap.suGranted && snap.runningCount > 0) Bento.colors.accent else Bento.colors.ink2,
            )
        },
    )

    PageCard(Modifier.testTag("hardware_card")) {
        val statusHelp = when {
            !snap.checked -> stringResource(R.string.hardware_status_hint)
            !snap.suGranted -> stringResource(R.string.hardware_su_missing)
            snap.error.isNotEmpty() -> stringResource(R.string.hardware_status_error, snap.error)
            !snap.anyInstalled -> stringResource(R.string.hardware_modules_missing)
            else -> stringResource(R.string.hardware_status_ready, snap.runningCount, snap.installedCount)
        }
        val statusWarn = snap.checked && (!snap.suGranted || snap.error.isNotEmpty())

        SettingRow(
            name = stringResource(R.string.hardware_status_title),
            help = statusHelp,
            helpWarn = statusWarn,
        ) {
            BentoButton(
                text = stringResource(R.string.hardware_action_refresh),
                onClick = { HardwareController.refresh() },
                kind = ButtonKind.TONAL,
                enabled = !snap.busy,
            )
        }

        RowLine()

        val tabs = listOf(
            SegmentPart(stringResource(R.string.hardware_tab_touchpad)),
            SegmentPart(stringResource(R.string.hardware_tab_awake)),
            SegmentPart(stringResource(R.string.hardware_tab_lightbar)),
            SegmentPart(stringResource(R.string.hardware_tab_power)),
            SegmentPart(stringResource(R.string.hardware_tab_ethernet)),
        )
        Box(Modifier.fillMaxWidth().padding(vertical = Space.s)) {
            Segment(
                parts = tabs,
                chosen = tabIndex,
                onChoose = {
                    tabIndex = it
                    if (it == 3 && snap.suGranted && snap.power.installed) {
                        HardwareController.refreshTopProcesses()
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("hardware_tabs"),
                role = Role.Tab,
            )
        }

        RowLine()

        when (tabIndex) {
            0 -> TouchpadTabContent(snap.touchpad, enabled = snap.suGranted && snap.touchpad.installed)
            1 -> AwakeTabContent(snap.awake, enabled = snap.suGranted && snap.awake.installed)
            2 -> LightbarTabContent(
                lb = snap.lightbar,
                demoRunning = snap.demoRunning,
                enabled = snap.suGranted && snap.lightbar.installed,
            )
            3 -> PowerTabContent(
                power = snap.power,
                topCpu = snap.topCpu,
                topMem = snap.topMem,
                enabled = snap.suGranted && snap.power.installed,
            )
            else -> EthernetTabContent(
                eth = snap.ethernet,
                enabled = snap.suGranted && snap.ethernet.installed,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TouchpadTabContent(tp: TouchpadState, enabled: Boolean) {
    val cfg = tp.config
    val daemonHelp = when {
        !tp.installed -> stringResource(R.string.hardware_module_not_installed)
        tp.running -> stringResource(R.string.hardware_module_running)
        else -> stringResource(R.string.hardware_module_stopped)
    }

    SettingRow(
        name = stringResource(R.string.hardware_tp_status_title),
        help = daemonHelp,
        helpWarn = tp.installed && !tp.running,
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            BentoButton(
                text = stringResource(R.string.hardware_tp_test_prev),
                onClick = { HardwareController.testTouchpadAction(TouchpadAction.PREV_DESK) },
                enabled = enabled && tp.running,
            )
            BentoButton(
                text = stringResource(R.string.hardware_tp_test_next),
                onClick = { HardwareController.testTouchpadAction(TouchpadAction.NEXT_DESK) },
                enabled = enabled && tp.running,
            )
            BentoButton(
                text = stringResource(R.string.hardware_tp_test_overview),
                onClick = { HardwareController.testTouchpadAction(TouchpadAction.OVERVIEW) },
                enabled = enabled && tp.running,
            )
        }
    }

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_enabled),
        checked = cfg.enabled,
        help = stringResource(R.string.hardware_tp_enabled_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadEnabled(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_passthrough),
        checked = cfg.passthrough,
        help = stringResource(R.string.hardware_tp_passthrough_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadPassthrough(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_3f_drag),
        checked = cfg.threeFingerDrag,
        help = stringResource(R.string.hardware_tp_3f_drag_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadThreeFingerDrag(it) },
    )

    RowLine()

    var releaseDraft by remember(cfg.threeFingerDragReleaseMs) {
        mutableFloatStateOf((cfg.threeFingerDragReleaseMs / 20f).coerceIn(0f, 30f))
    }
    val releaseMs = releaseDraft.roundToInt().coerceIn(0, 30) * 20
    val releaseLabel = stringResource(R.string.hardware_ms_fmt, releaseMs)
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_drag_release),
        help = stringResource(R.string.hardware_tp_drag_release_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = releaseDraft.coerceIn(0f, 30f),
                onValue = { releaseDraft = it },
                onDone = {
                    val snapped = releaseDraft.roundToInt().coerceIn(0, 30) * 20
                    if (enabled) HardwareController.setTouchpadDragReleaseMs(snapped)
                },
                range = 0..30,
                label = stringResource(R.string.hardware_tp_drag_release),
                said = releaseLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(releaseLabel, stringResource(R.string.hardware_ms_fmt, 600))
        }
    }

    RowLine()

    var speedDraft by remember(cfg.threeFingerDragSpeed) {
        mutableFloatStateOf((cfg.threeFingerDragSpeed * 10f).roundToInt().coerceIn(5, 20).toFloat())
    }
    val speedVal = speedDraft.roundToInt().coerceIn(5, 20) / 10f
    val speedLabel = String.format(Locale.US, "%.1fx", speedVal)
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_drag_speed),
        help = stringResource(R.string.hardware_tp_drag_speed_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = speedDraft.coerceIn(5f, 20f),
                onValue = { speedDraft = it },
                onDone = {
                    val snapped = speedDraft.roundToInt().coerceIn(5, 20) / 10f
                    if (enabled) HardwareController.setTouchpadDragSpeed(snapped)
                },
                range = 5..20,
                label = stringResource(R.string.hardware_tp_drag_speed),
                said = speedLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(speedLabel, "2.0x")
        }
    }

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_tiptap),
        checked = cfg.tiptapEnabled,
        help = stringResource(R.string.hardware_tp_tiptap_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadTipTapEnabled(it) },
    )

    val actionChoices = touchpadActionChoices()

    RowLine()
    ActionRow(R.string.hardware_tp_tiptap_left, actionChoices, cfg.tiptapLeft) {
        if (enabled) HardwareController.setTouchpadAction("tiptap_left", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_tiptap_right, actionChoices, cfg.tiptapRight) {
        if (enabled) HardwareController.setTouchpadAction("tiptap_right", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_3f_tap, actionChoices, cfg.threeFingerTap) {
        if (enabled) HardwareController.setTouchpadAction("three_finger_tap", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_4f_tap, actionChoices, cfg.fourFingerTap) {
        if (enabled) HardwareController.setTouchpadAction("four_finger_tap", it)
    }

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_dwt),
        checked = cfg.dwtEnabled,
        help = stringResource(R.string.hardware_tp_dwt_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadDwtEnabled(it) },
    )

    RowLine()

    var dwtDraft by remember(cfg.dwtTimeoutMs) {
        mutableFloatStateOf((cfg.dwtTimeoutMs / 20f).coerceIn(0f, 30f))
    }
    val dwtMs = dwtDraft.roundToInt().coerceIn(0, 30) * 20
    val dwtLabel = stringResource(R.string.hardware_ms_fmt, dwtMs)
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_dwt_timeout),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = dwtDraft.coerceIn(0f, 30f),
                onValue = { dwtDraft = it },
                onDone = {
                    val snapped = dwtDraft.roundToInt().coerceIn(0, 30) * 20
                    if (enabled) HardwareController.setTouchpadDwtTimeoutMs(snapped)
                },
                range = 0..30,
                label = stringResource(R.string.hardware_tp_dwt_timeout),
                said = dwtLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(dwtLabel, stringResource(R.string.hardware_ms_fmt, 600))
        }
    }

    RowLine()

    var kbdOffDraft by remember(cfg.kbdAutoOffSec) {
        mutableFloatStateOf((cfg.kbdAutoOffSec / 15f).coerceIn(0f, 20f))
    }
    val kbdOffSec = kbdOffDraft.roundToInt().coerceIn(0, 20) * 15
    val kbdOffLabel = if (kbdOffSec == 0) {
        stringResource(R.string.hardware_off_short)
    } else {
        stringResource(R.string.hardware_sec_fmt, kbdOffSec)
    }
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_kbd_auto_off),
        help = stringResource(R.string.hardware_tp_kbd_auto_off_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = kbdOffDraft.coerceIn(0f, 20f),
                onValue = { kbdOffDraft = it },
                onDone = {
                    val snapped = kbdOffDraft.roundToInt().coerceIn(0, 20) * 15
                    if (enabled) HardwareController.setTouchpadKbdAutoOffSec(snapped)
                },
                range = 0..20,
                label = stringResource(R.string.hardware_tp_kbd_auto_off),
                said = kbdOffLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(kbdOffLabel, stringResource(R.string.hardware_sec_fmt, 300))
        }
    }

    RowLine()

    var palmDraft by remember(cfg.palmEdgeMm) { mutableFloatStateOf(cfg.palmEdgeMm.coerceIn(0f, 15f)) }
    val palmMm = palmDraft.roundToInt().coerceIn(0, 15)
    val palmLabel = stringResource(R.string.hardware_mm_fmt, palmMm)
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_palm_edge),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = palmDraft.coerceIn(0f, 15f),
                onValue = { palmDraft = it },
                onDone = {
                    if (enabled) HardwareController.setTouchpadPalmEdgeMm(palmDraft.roundToInt().toFloat())
                },
                range = 0..15,
                label = stringResource(R.string.hardware_tp_palm_edge),
                said = palmLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(palmLabel, stringResource(R.string.hardware_mm_fmt, 15))
        }
    }

    RowLine()

    var remotePalmDraft by remember(cfg.remotePalmEdgeMm) { mutableFloatStateOf(cfg.remotePalmEdgeMm.coerceIn(0f, 30f)) }
    val remotePalmMm = remotePalmDraft.roundToInt().coerceIn(0, 30)
    val remotePalmLabel = if (remotePalmMm == 0) {
        stringResource(R.string.hardware_off_short)
    } else {
        stringResource(R.string.hardware_mm_fmt, remotePalmMm)
    }
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_remote_palm_edge),
        help = stringResource(R.string.hardware_tp_remote_palm_edge_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = remotePalmDraft.coerceIn(0f, 30f),
                onValue = { remotePalmDraft = it },
                onDone = {
                    if (enabled) HardwareController.setTouchpadRemotePalmEdgeMm(remotePalmDraft.roundToInt().toFloat())
                },
                range = 0..30,
                label = stringResource(R.string.hardware_tp_remote_palm_edge),
                said = remotePalmLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(remotePalmLabel, stringResource(R.string.hardware_mm_fmt, 30))
        }
    }

    RowLine()

    var swipeDraft by remember(cfg.minSwipeMm) { mutableFloatStateOf(cfg.minSwipeMm.coerceIn(6f, 30f)) }
    val swipeMm = swipeDraft.roundToInt().coerceIn(6, 30)
    val swipeLabel = stringResource(R.string.hardware_mm_fmt, swipeMm)
    WideSettingRow(
        name = stringResource(R.string.hardware_tp_min_swipe),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = swipeDraft.coerceIn(6f, 30f),
                onValue = { swipeDraft = it },
                onDone = {
                    if (enabled) HardwareController.setTouchpadMinSwipeMm(swipeDraft.roundToInt().toFloat())
                },
                range = 6..30,
                label = stringResource(R.string.hardware_tp_min_swipe),
                said = swipeLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(swipeLabel, stringResource(R.string.hardware_mm_fmt, 30))
        }
    }

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_natural),
        checked = cfg.naturalDeskSwipe,
        help = stringResource(R.string.hardware_tp_natural_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadNaturalSwipe(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_tp_unified_spaces),
        checked = cfg.unifiedSpaces,
        help = stringResource(R.string.hardware_tp_unified_spaces_help),
        enabled = enabled,
        onChange = { HardwareController.setTouchpadUnifiedSpaces(it) },
    )

    RowLine()
    ActionRow(R.string.hardware_tp_g4_left, actionChoices, cfg.g4Left) {
        if (enabled) HardwareController.setTouchpadAction("g4_left", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_g4_right, actionChoices, cfg.g4Right) {
        if (enabled) HardwareController.setTouchpadAction("g4_right", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_g4_up, actionChoices, cfg.g4Up) {
        if (enabled) HardwareController.setTouchpadAction("g4_up", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_g4_down, actionChoices, cfg.g4Down) {
        if (enabled) HardwareController.setTouchpadAction("g4_down", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_pinch_in, actionChoices, cfg.pinchIn) {
        if (enabled) HardwareController.setTouchpadAction("pinch_in", it)
    }
    RowLine()
    ActionRow(R.string.hardware_tp_pinch_out, actionChoices, cfg.pinchOut) {
        if (enabled) HardwareController.setTouchpadAction("pinch_out", it)
    }

    RowLine()

    val viz by TouchpadVisualizerChoices.state.collectAsState()
    SwitchSetting(
        name = stringResource(R.string.hardware_viz_enabled),
        checked = viz.enabled,
        help = stringResource(R.string.hardware_viz_enabled_help),
        enabled = enabled,
        onChange = { on -> TouchpadVisualizerChoices.update { it.copy(enabled = on) } },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_viz_debug),
        checked = viz.debugOverlay,
        help = stringResource(R.string.hardware_viz_debug_help),
        enabled = enabled && viz.enabled,
        onChange = { on -> TouchpadVisualizerChoices.update { it.copy(debugOverlay = on) } },
    )

    RowLine()

    val showModeChoices = listOf(
        TouchpadVisualizerChoices.ShowMode.AUTO_ALL to stringResource(R.string.hardware_viz_mode_auto_all),
        TouchpadVisualizerChoices.ShowMode.AUTO_MULTI to stringResource(R.string.hardware_viz_mode_auto_multi),
        TouchpadVisualizerChoices.ShowMode.ALWAYS_ON to stringResource(R.string.hardware_viz_mode_always_on),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_viz_mode_title),
        choices = showModeChoices,
        selected = viz.showMode,
        help = stringResource(R.string.hardware_viz_mode_help),
        onSelect = { m -> TouchpadVisualizerChoices.update { it.copy(showMode = m) } },
    )

    RowLine()

    val anchorChoices = listOf(
        TouchpadVisualizerChoices.Anchor.BOTTOM_RIGHT to stringResource(R.string.hardware_viz_anchor_br),
        TouchpadVisualizerChoices.Anchor.BOTTOM_CENTER to stringResource(R.string.hardware_viz_anchor_bc),
        TouchpadVisualizerChoices.Anchor.BOTTOM_LEFT to stringResource(R.string.hardware_viz_anchor_bl),
        TouchpadVisualizerChoices.Anchor.TOP_RIGHT to stringResource(R.string.hardware_viz_anchor_tr),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_viz_anchor_title),
        choices = anchorChoices,
        selected = viz.anchor,
        onSelect = { a -> TouchpadVisualizerChoices.update { it.copy(anchor = a) } },
    )

    RowLine()

    val sizeChoices = listOf(
        TouchpadVisualizerChoices.SizePreset.SMALL to stringResource(R.string.hardware_viz_size_small),
        TouchpadVisualizerChoices.SizePreset.MEDIUM to stringResource(R.string.hardware_viz_size_medium),
        TouchpadVisualizerChoices.SizePreset.LARGE to stringResource(R.string.hardware_viz_size_large),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_viz_size_title),
        choices = sizeChoices,
        selected = viz.sizePreset,
        onSelect = { s -> TouchpadVisualizerChoices.update { it.copy(sizePreset = s) } },
    )

    RowLine()

    var opacityDraft by remember(viz.opacityPct) {
        mutableFloatStateOf((viz.opacityPct / 5f).roundToInt().coerceIn(6, 20).toFloat())
    }
    val opacityVal = opacityDraft.roundToInt().coerceIn(6, 20) * 5
    val opacityLabel = stringResource(R.string.hardware_pct_fmt, opacityVal)
    WideSettingRow(
        name = stringResource(R.string.hardware_viz_opacity_title),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = opacityDraft.coerceIn(6f, 20f),
                onValue = { opacityDraft = it },
                onDone = {
                    val snapped = opacityDraft.roundToInt().coerceIn(6, 20) * 5
                    TouchpadVisualizerChoices.update { it.copy(opacityPct = snapped) }
                },
                range = 6..20,
                label = stringResource(R.string.hardware_viz_opacity_title),
                said = opacityLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(opacityLabel, stringResource(R.string.hardware_pct_fmt, 100))
        }
    }
}

@Composable
private fun ActionRow(
    labelRes: Int,
    choices: List<Pair<TouchpadAction, String>>,
    selected: TouchpadAction,
    onSelect: (TouchpadAction) -> Unit,
) {
    SettingRow(name = stringResource(labelRes)) {
        MenuButton(choices = choices, chosen = selected, onChoose = onSelect)
    }
}

@Composable
private fun AwakeTabContent(awake: AwakeState, enabled: Boolean) {
    val powerText = if (awake.powered) {
        stringResource(R.string.hardware_awake_power_ac, String.format(Locale.US, "%.0f", awake.maxPowerW))
    } else {
        stringResource(R.string.hardware_awake_power_bat)
    }
    val tempText = String.format(Locale.US, "%.1f°C", awake.tempC)
    val capText = if (awake.capacityPct >= 0) "${awake.capacityPct}%" else "--"
    val wifiText = awake.wlanOperState.ifEmpty { "--" }
    val wakeText = if (awake.wakelockActive) {
        stringResource(R.string.hardware_awake_wl_on)
    } else {
        stringResource(R.string.hardware_awake_wl_off)
    }

    val telemetry = when {
        !awake.installed -> stringResource(R.string.hardware_module_not_installed)
        awake.thermalTripped -> stringResource(R.string.hardware_awake_thermal_tripped, tempText)
        else -> stringResource(R.string.hardware_awake_telemetry, powerText, capText, tempText, wakeText, wifiText)
    }

    SettingRow(
        name = stringResource(R.string.hardware_awake_status_title),
        help = telemetry,
        helpWarn = awake.thermalTripped || (awake.installed && !awake.running),
    ) {
        Text(
            text = if (awake.running) stringResource(R.string.hardware_module_running) else stringResource(R.string.hardware_module_stopped),
            style = Bento.type.small,
            color = if (awake.running) Bento.colors.accent else Bento.colors.ink2,
        )
    }

    RowLine()

    val modeChoices = listOf(
        AwakeMode.AC to stringResource(R.string.hardware_awake_mode_ac),
        AwakeMode.ON to stringResource(R.string.hardware_awake_mode_on),
        AwakeMode.OFF to stringResource(R.string.hardware_awake_mode_off),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_awake_mode_title),
        choices = modeChoices,
        selected = awake.mode,
        help = stringResource(R.string.hardware_awake_mode_help),
        onSelect = { if (enabled) HardwareController.setAwakeMode(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_awake_doze),
        checked = awake.disableDoze,
        help = stringResource(R.string.hardware_awake_doze_help),
        enabled = enabled,
        onChange = { HardwareController.setAwakeDisableDoze(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_awake_wifi),
        checked = awake.wifiReconnect,
        help = stringResource(R.string.hardware_awake_wifi_help),
        enabled = enabled,
        onChange = { HardwareController.setAwakeWifiReconnect(it) },
    )

    RowLine()

    val thermalOn = awake.maxTempC > 0
    SwitchSetting(
        name = stringResource(R.string.hardware_awake_thermal),
        checked = thermalOn,
        help = stringResource(R.string.hardware_awake_thermal_help),
        enabled = enabled,
        onChange = { on -> HardwareController.setAwakeMaxTempC(if (on) 45 else 0) },
    )

    if (thermalOn) {
        RowLine()
        var tempDraft by remember(awake.maxTempC) { mutableFloatStateOf(awake.maxTempC.coerceIn(35, 60).toFloat()) }
        val tempC = tempDraft.roundToInt().coerceIn(35, 60)
        val tempLabel = stringResource(R.string.hardware_temp_c_fmt, tempC)
        WideSettingRow(
            name = stringResource(R.string.hardware_awake_thermal_limit),
            top = false,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BentoSlider(
                    value = tempDraft.coerceIn(35f, 60f),
                    onValue = { tempDraft = it },
                    onDone = {
                        if (enabled) HardwareController.setAwakeMaxTempC(tempDraft.roundToInt().coerceIn(35, 60))
                    },
                    range = 35..60,
                    label = stringResource(R.string.hardware_awake_thermal_limit),
                    said = tempLabel,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.s))
                SliderValue(tempLabel, stringResource(R.string.hardware_temp_c_fmt, 60))
            }
        }
    }

    RowLine()

    var graceDraft by remember(awake.unplugGraceMs) {
        mutableFloatStateOf((awake.unplugGraceMs / 250f).coerceIn(0f, 20f))
    }
    val graceMs = graceDraft.roundToInt().coerceIn(0, 20) * 250
    val graceLabel = stringResource(R.string.hardware_ms_fmt, graceMs)
    WideSettingRow(
        name = stringResource(R.string.hardware_awake_grace),
        help = stringResource(R.string.hardware_awake_grace_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = graceDraft.coerceIn(0f, 20f),
                onValue = { graceDraft = it },
                onDone = {
                    val snapped = graceDraft.roundToInt().coerceIn(0, 20) * 250
                    if (enabled) HardwareController.setAwakeUnplugGraceMs(snapped)
                },
                range = 0..20,
                label = stringResource(R.string.hardware_awake_grace),
                said = graceLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(graceLabel, stringResource(R.string.hardware_ms_fmt, 5000))
        }
    }

    RowLine()

    var wattDraft by remember(awake.minPowerW) {
        mutableFloatStateOf((awake.minPowerW / 5f).coerceIn(0f, 20f))
    }
    val watts = wattDraft.roundToInt().coerceIn(0, 20) * 5
    val wattLabel = stringResource(R.string.hardware_watt_fmt, watts)
    WideSettingRow(
        name = stringResource(R.string.hardware_awake_min_power),
        help = stringResource(R.string.hardware_awake_min_power_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = wattDraft.coerceIn(0f, 20f),
                onValue = { wattDraft = it },
                onDone = {
                    val snapped = wattDraft.roundToInt().coerceIn(0, 20) * 5
                    if (enabled) HardwareController.setAwakeMinPowerW(snapped)
                },
                range = 0..20,
                label = stringResource(R.string.hardware_awake_min_power),
                said = wattLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(wattLabel, stringResource(R.string.hardware_watt_fmt, 100))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LightbarTabContent(lb: LightbarState, demoRunning: Boolean, enabled: Boolean) {
    val lidText = if (lb.lidClosed) {
        stringResource(R.string.hardware_lb_lid_closed)
    } else {
        stringResource(R.string.hardware_lb_lid_open)
    }
    val activeText = if (lb.active) {
        stringResource(R.string.hardware_lb_driving)
    } else {
        stringResource(R.string.hardware_lb_ec_auto)
    }
    val loadText = String.format(Locale.US, "%.0f%%", lb.loadPct)
    val telemetry = if (!lb.installed) {
        stringResource(R.string.hardware_module_not_installed)
    } else {
        stringResource(R.string.hardware_lb_telemetry, loadText, lidText, activeText)
    }

    val swatchColor = if (lb.active) {
        Color(lb.rgbR.coerceIn(0, 255), lb.rgbG.coerceIn(0, 255), lb.rgbB.coerceIn(0, 255))
    } else {
        Color(0xFFE0E0E0)
    }

    SettingRow(
        name = stringResource(R.string.hardware_lb_status_title),
        help = telemetry,
        helpWarn = lb.installed && !lb.running,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(20.dp)
                    .background(swatchColor, CircleShape)
                    .border(1.dp, Bento.colors.line, CircleShape),
            )
            Spacer(Modifier.width(Space.s))
            Text(
                text = if (lb.active) "${lb.rgbR},${lb.rgbG},${lb.rgbB}" else stringResource(R.string.hardware_lb_ec_auto),
                style = Bento.type.small.tabular,
                color = Bento.colors.ink2,
            )
        }
    }

    RowLine()

    val modeChoices = listOf(
        LightbarMode.LID to stringResource(R.string.hardware_lb_mode_lid),
        LightbarMode.ALWAYS to stringResource(R.string.hardware_lb_mode_always),
        LightbarMode.OFF to stringResource(R.string.hardware_lb_mode_off),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_lb_mode_title),
        choices = modeChoices,
        selected = lb.mode,
        help = stringResource(R.string.hardware_lb_mode_help),
        onSelect = { if (enabled) HardwareController.setLightbarMode(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_lb_ac_only),
        checked = lb.acOnly,
        help = stringResource(R.string.hardware_lb_ac_only_help),
        enabled = enabled,
        onChange = { HardwareController.setLightbarAcOnly(it) },
    )

    RowLine()

    val styleChoices = listOf(
        LightbarStyle.GRADIENT to stringResource(R.string.hardware_lb_style_gradient),
        LightbarStyle.METER to stringResource(R.string.hardware_lb_style_meter),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_lb_style_title),
        choices = styleChoices,
        selected = lb.style,
        onSelect = { if (enabled) HardwareController.setLightbarStyle(it) },
    )

    RowLine()

    var minBriDraft by remember(lb.minBrightness) { mutableFloatStateOf(lb.minBrightness.coerceIn(5, 100).toFloat()) }
    val minBri = minBriDraft.roundToInt().coerceIn(5, 100)
    val minBriLabel = stringResource(R.string.hardware_pct_fmt, minBri)
    WideSettingRow(
        name = stringResource(R.string.hardware_lb_min_bri),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = minBriDraft.coerceIn(5f, 100f),
                onValue = { minBriDraft = it },
                onDone = {
                    if (enabled) HardwareController.setLightbarMinBrightness(minBriDraft.roundToInt())
                },
                range = 5..100,
                label = stringResource(R.string.hardware_lb_min_bri),
                said = minBriLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(minBriLabel, stringResource(R.string.hardware_pct_fmt, 100))
        }
    }

    RowLine()

    var maxBriDraft by remember(lb.maxBrightness) { mutableFloatStateOf(lb.maxBrightness.coerceIn(10, 100).toFloat()) }
    val maxBri = maxBriDraft.roundToInt().coerceIn(10, 100)
    val maxBriLabel = stringResource(R.string.hardware_pct_fmt, maxBri)
    WideSettingRow(
        name = stringResource(R.string.hardware_lb_max_bri),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = maxBriDraft.coerceIn(10f, 100f),
                onValue = { maxBriDraft = it },
                onDone = {
                    if (enabled) HardwareController.setLightbarMaxBrightness(maxBriDraft.roundToInt())
                },
                range = 10..100,
                label = stringResource(R.string.hardware_lb_max_bri),
                said = maxBriLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(maxBriLabel, stringResource(R.string.hardware_pct_fmt, 100))
        }
    }

    RowLine()

    val pollChoices = listOf(
        250 to stringResource(R.string.hardware_ms_fmt, 250),
        500 to stringResource(R.string.hardware_ms_fmt, 500),
        1000 to stringResource(R.string.hardware_ms_fmt, 1000),
        2000 to stringResource(R.string.hardware_ms_fmt, 2000),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_lb_poll_title),
        choices = pollChoices,
        selected = if (lb.pollMs in listOf(250, 500, 1000, 2000)) lb.pollMs else 500,
        onSelect = { if (enabled) HardwareController.setLightbarPollMs(it) },
    )

    RowLine()

    val alertOn = lb.thermalAlertC > 0
    SwitchSetting(
        name = stringResource(R.string.hardware_lb_alert),
        checked = alertOn,
        help = stringResource(R.string.hardware_lb_alert_help),
        enabled = enabled,
        onChange = { on -> HardwareController.setLightbarThermalAlertC(if (on) 44 else 0) },
    )

    if (alertOn) {
        RowLine()
        var alertDraft by remember(lb.thermalAlertC) { mutableFloatStateOf(lb.thermalAlertC.coerceIn(35, 60).toFloat()) }
        val alertC = alertDraft.roundToInt().coerceIn(35, 60)
        val alertLabel = stringResource(R.string.hardware_temp_c_fmt, alertC)
        WideSettingRow(
            name = stringResource(R.string.hardware_lb_alert_temp),
            top = false,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BentoSlider(
                    value = alertDraft.coerceIn(35f, 60f),
                    onValue = { alertDraft = it },
                    onDone = {
                        if (enabled) HardwareController.setLightbarThermalAlertC(alertDraft.roundToInt().coerceIn(35, 60))
                    },
                    range = 35..60,
                    label = stringResource(R.string.hardware_lb_alert_temp),
                    said = alertLabel,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.s))
                SliderValue(alertLabel, stringResource(R.string.hardware_temp_c_fmt, 60))
            }
        }
    }

    RowLine()

    SettingRow(
        name = stringResource(R.string.hardware_lb_preview_title),
        help = stringResource(R.string.hardware_lb_preview_help),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Space.s),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            BentoButton(
                text = stringResource(if (demoRunning) R.string.hardware_lb_demo_running else R.string.hardware_lb_demo),
                onClick = { HardwareController.runLightbarDemo() },
                kind = ButtonKind.FILLED,
                enabled = enabled && !demoRunning,
            )
            BentoButton(
                text = stringResource(R.string.hardware_lb_auto),
                onClick = { HardwareController.restoreLightbarAuto() },
                kind = ButtonKind.TONAL,
                enabled = enabled,
            )
        }
    }
}

@Composable
private fun PowerTabContent(
    power: PowerState,
    topCpu: List<TopProcess>,
    topMem: List<TopProcess>,
    enabled: Boolean,
) {
    // --- Battery & Charge ---
    val healthText = String.format(Locale.US, "%.1f%%", power.batteryHealthPct)
    val usb0Text = String.format(Locale.US, "%.1fW", power.usb0Watts)
    val usb1Text = String.format(Locale.US, "%.1fW", power.usb1Watts)
    val batSummary = if (!power.installed) {
        stringResource(R.string.hardware_module_not_installed)
    } else {
        stringResource(
            R.string.hardware_pw_battery_summary,
            healthText,
            power.cycleCount,
            usb0Text,
            usb1Text,
        )
    }

    SettingRow(
        name = stringResource(R.string.hardware_pw_battery_title),
        help = batSummary,
        helpWarn = power.installed && !power.running,
    ) {
        Text(
            text = "${power.chargeLimit}%",
            style = Bento.type.small.tabular,
            color = Bento.colors.accent,
        )
    }

    RowLine()

    val chargeChoices = listOf(
        ChargeMode.NORMAL to stringResource(R.string.hardware_pw_charge_normal),
        ChargeMode.IDLE to stringResource(R.string.hardware_pw_charge_idle),
        ChargeMode.TOPUP to stringResource(R.string.hardware_pw_charge_topup),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_pw_charge_mode),
        choices = chargeChoices,
        selected = power.chargeMode,
        help = stringResource(R.string.hardware_pw_charge_help),
        onSelect = { if (enabled) HardwareController.setChargeMode(it) },
    )

    RowLine()

    var limitDraft by remember(power.chargeLimit) {
        mutableFloatStateOf((power.chargeLimit / 5f).coerceIn(12f, 20f))
    }
    val limitPct = limitDraft.roundToInt().coerceIn(12, 20) * 5
    val limitLabel = stringResource(R.string.hardware_pct_fmt, limitPct)
    WideSettingRow(
        name = stringResource(R.string.hardware_pw_charge_limit),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = limitDraft.coerceIn(12f, 20f),
                onValue = { limitDraft = it },
                onDone = {
                    val snapped = limitDraft.roundToInt().coerceIn(12, 20) * 5
                    if (enabled) HardwareController.setChargeLimit(snapped)
                },
                range = 12..20,
                label = stringResource(R.string.hardware_pw_charge_limit),
                said = limitLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(limitLabel, stringResource(R.string.hardware_pct_fmt, 100))
        }
    }

    RowLine()

    // --- Dual Fans & EC Thermals ---
    val fanTelemetry = if (power.fanFailsafeTripped) {
        stringResource(R.string.hardware_pw_fan_failsafe_tripped)
    } else {
        stringResource(
            R.string.hardware_pw_fan_telemetry,
            power.fan0Rpm,
            power.fan1Rpm,
            power.tempPmicC,
            power.tempSsdC,
            power.tempChargerC,
            power.tempAmbientC,
        )
    }
    SettingRow(
        name = stringResource(R.string.hardware_pw_fan_title),
        help = fanTelemetry,
        helpWarn = power.fanFailsafeTripped,
    ) {
        Text(
            text = "${power.fan0Rpm} / ${power.fan1Rpm} RPM",
            style = Bento.type.small.tabular,
            color = Bento.colors.ink2,
        )
    }

    RowLine()

    val fanChoices = listOf(
        FanMode.AUTO to stringResource(R.string.hardware_pw_fan_auto),
        FanMode.QUIET to stringResource(R.string.hardware_pw_fan_quiet),
        FanMode.BALANCED to stringResource(R.string.hardware_pw_fan_balanced),
        FanMode.COOL to stringResource(R.string.hardware_pw_fan_cool),
        FanMode.MAX to stringResource(R.string.hardware_pw_fan_max),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_pw_fan_mode),
        choices = fanChoices,
        selected = power.fanMode,
        onSelect = { if (enabled) HardwareController.setFanMode(it) },
    )

    RowLine()

    // --- Performance & GPU ---
    val perfChoices = listOf(
        PerfProfile.POWERSAVE to stringResource(R.string.hardware_pw_perf_save),
        PerfProfile.BALANCED to stringResource(R.string.hardware_pw_perf_bal),
        PerfProfile.PERFORMANCE to stringResource(R.string.hardware_pw_perf_max),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_pw_perf_title),
        choices = perfChoices,
        selected = power.perfProfile,
        help = stringResource(R.string.hardware_pw_perf_help, power.cpuGov, power.gpuBusyPct),
        onSelect = { if (enabled) HardwareController.setPerfProfile(it) },
    )

    RowLine()

    // --- Keyboard Backlight ---
    var kbdDraft by remember(power.kbdBrightness) {
        mutableFloatStateOf(power.kbdBrightness.coerceIn(0, 100).toFloat())
    }
    val kbdVal = kbdDraft.roundToInt().coerceIn(0, 100)
    val kbdLabel = stringResource(R.string.hardware_pct_fmt, kbdVal)
    WideSettingRow(
        name = stringResource(R.string.hardware_pw_kbd_title),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = kbdDraft.coerceIn(0f, 100f),
                onValue = { kbdDraft = it },
                onDone = {
                    if (enabled) HardwareController.setKbdBrightness(kbdDraft.roundToInt())
                },
                range = 0..100,
                label = stringResource(R.string.hardware_pw_kbd_title),
                said = kbdLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(kbdLabel, stringResource(R.string.hardware_pct_fmt, 100))
        }
    }

    RowLine()

    // --- Top Processes ---
    SettingRow(
        name = stringResource(R.string.hardware_pw_top_title),
        help = stringResource(R.string.hardware_pw_top_help),
    ) {
        BentoButton(
            text = stringResource(R.string.hardware_action_refresh),
            onClick = { HardwareController.refreshTopProcesses() },
            enabled = enabled,
        )
    }

    if (topCpu.isNotEmpty() || topMem.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(bottom = Space.s)) {
            val combined = topCpu.take(5)
            combined.forEach { proc ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${proc.name.substringAfterLast('.')}",
                        style = Bento.type.small,
                        color = Bento.colors.ink,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                    )
                    Spacer(Modifier.width(Space.s))
                    Text(
                        text = String.format(Locale.US, "%.1f%% · %dM", proc.cpuPct, proc.rssKb / 1024L),
                        style = Bento.type.small.tabular,
                        color = Bento.colors.ink2,
                    )
                    if (proc.isStoppablePackage) {
                        Spacer(Modifier.width(Space.s))
                        BentoButton(
                            text = stringResource(R.string.hardware_pw_kill_btn),
                            onClick = { HardwareController.forceStopPackage(proc.name) },
                            kind = ButtonKind.DANGER,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun touchpadActionChoices(): List<Pair<TouchpadAction, String>> = listOf(
    TouchpadAction.NONE to stringResource(R.string.hardware_act_none),
    TouchpadAction.BACK to stringResource(R.string.hardware_act_back),
    TouchpadAction.FORWARD to stringResource(R.string.hardware_act_forward),
    TouchpadAction.PREV_DESK to stringResource(R.string.hardware_act_prev_desk),
    TouchpadAction.NEXT_DESK to stringResource(R.string.hardware_act_next_desk),
    TouchpadAction.OVERVIEW to stringResource(R.string.hardware_act_overview),
    TouchpadAction.SHOW_DESKTOP to stringResource(R.string.hardware_act_show_desktop),
    TouchpadAction.HOME to stringResource(R.string.hardware_act_home),
    TouchpadAction.ALL_APPS to stringResource(R.string.hardware_act_all_apps),
    TouchpadAction.NOTIFICATIONS to stringResource(R.string.hardware_act_notifications),
    TouchpadAction.QUICK_SETTINGS to stringResource(R.string.hardware_act_quick_settings),
    TouchpadAction.SNAP_LEFT to stringResource(R.string.hardware_act_snap_left),
    TouchpadAction.SNAP_RIGHT to stringResource(R.string.hardware_act_snap_right),
    TouchpadAction.MAXIMIZE to stringResource(R.string.hardware_act_maximize),
    TouchpadAction.MINIMIZE to stringResource(R.string.hardware_act_minimize),
    TouchpadAction.MOVE_WIN_PREV_DESK to stringResource(R.string.hardware_act_move_prev_desk),
    TouchpadAction.MOVE_WIN_NEXT_DESK to stringResource(R.string.hardware_act_move_next_desk),
    TouchpadAction.SCREENSHOT to stringResource(R.string.hardware_act_screenshot),
    TouchpadAction.LOCK_SCREEN to stringResource(R.string.hardware_act_lock_screen),
    TouchpadAction.MIDDLE_CLICK to stringResource(R.string.hardware_act_middle_click),
    TouchpadAction.TOGGLE_FULLSCREEN to stringResource(R.string.hardware_act_toggle_fullscreen),
)

@Composable
internal fun HardwarePopupMenu(host: MenuHost, itemId: String = "") {
    val snap by HardwareController.snapshot.collectAsState()

    val detail = when {
        !snap.checked -> stringResource(R.string.hardware_state_idle)
        !snap.suGranted -> stringResource(R.string.hardware_state_no_su)
        !snap.anyInstalled -> stringResource(R.string.hardware_state_none)
        else -> stringResource(R.string.hardware_state_active_fmt, snap.runningCount, snap.installedCount)
    }

    MenuScaffold(
        icon = Sym.TUNE,
        title = stringResource(R.string.item_hardware_title),
        subtitle = detail,
        trailing = {
            SmallIconButton(
                sym = Sym.REFRESH,
                label = stringResource(R.string.hardware_action_refresh),
                onClick = { HardwareController.refresh() },
            )
        },
        footer = {
            CompactFooterBar {
                if (itemId.isNotEmpty()) {
                    FooterAction(Sym.SETTINGS, stringResource(R.string.context_item_settings)) {
                        host.openItemSettings(itemId)
                    }
                }
                FooterAction(Sym.REFRESH, stringResource(R.string.hardware_action_refresh)) {
                    HardwareController.refresh()
                }
            }
        },
    ) {
        if (snap.checked && !snap.suGranted) {
            BentoGroup {
                MenuNote(stringResource(R.string.hardware_su_missing))
                QuickActionTile(
                    icon = Sym.REFRESH,
                    title = stringResource(R.string.hardware_action_refresh),
                    onClick = { HardwareController.refresh() },
                )
            }
            return@MenuScaffold
        }

        val pwReady = snap.suGranted && snap.power.installed
        val awakeReady = snap.suGranted && snap.awake.installed
        val lbReady = snap.suGranted && snap.lightbar.installed
        val tpReady = snap.suGranted && snap.touchpad.installed
        val ethReady = snap.suGranted && snap.ethernet.installed

        BentoSplitPane(
            leftWeight = 1.0f,
            rightWeight = 1.0f,
            left = {
                // Card 1: Power, Fan & Performance
                BentoGroup(title = stringResource(R.string.hardware_group_power)) {
                    val chargeModes = listOf(ChargeMode.NORMAL, ChargeMode.IDLE, ChargeMode.TOPUP)
                    ModePillRow(
                        labels = listOf(
                            "${snap.power.chargeLimit}%",
                            stringResource(R.string.hardware_pw_charge_idle),
                            stringResource(R.string.hardware_pw_charge_topup),
                        ),
                        selected = chargeModes.indexOf(snap.power.chargeMode).coerceAtLeast(0),
                        enabled = pwReady,
                        onSelect = { HardwareController.setChargeMode(chargeModes[it]) },
                    )
                    val fanModes = listOf(FanMode.AUTO, FanMode.QUIET, FanMode.COOL, FanMode.MAX)
                    val fanIdx = when (snap.power.fanMode) {
                        FanMode.AUTO -> 0
                        FanMode.QUIET, FanMode.BALANCED -> 1
                        FanMode.COOL -> 2
                        FanMode.MAX -> 3
                    }
                    ModePillRow(
                        labels = listOf(
                            stringResource(R.string.hardware_pw_fan_auto),
                            stringResource(R.string.hardware_pw_fan_quiet),
                            stringResource(R.string.hardware_pw_fan_cool),
                            stringResource(R.string.hardware_pw_fan_max),
                        ),
                        selected = fanIdx,
                        enabled = pwReady,
                        onSelect = { HardwareController.setFanMode(fanModes[it]) },
                    )
                    val perfProfiles = listOf(PerfProfile.POWERSAVE, PerfProfile.BALANCED, PerfProfile.PERFORMANCE)
                    ModePillRow(
                        labels = listOf(
                            stringResource(R.string.hardware_pw_perf_save),
                            stringResource(R.string.hardware_pw_perf_bal),
                            stringResource(R.string.hardware_pw_perf_max),
                        ),
                        selected = perfProfiles.indexOf(snap.power.perfProfile).coerceAtLeast(0),
                        enabled = pwReady,
                        onSelect = { HardwareController.setPerfProfile(perfProfiles[it]) },
                    )
                    if (pwReady && (snap.power.batteryHealthPct > 0f || snap.power.usb0Watts > 0f || snap.power.usb1Watts > 0f)) {
                        KeyValueRow(
                            stringResource(R.string.hardware_pw_usb_label),
                            String.format(Locale.ROOT, "%.1fW / %.1fW", snap.power.usb0Watts, snap.power.usb1Watts),
                        )
                    }
                }

                // Card 3: Touchpad gestures
                val viz by TouchpadVisualizerChoices.state.collectAsState()
                BentoGroup(title = stringResource(R.string.hardware_group_touchpad)) {
                    BentoGridRow(
                        gap = 6.dp,
                        first = {
                            ToggleTile(
                                icon = Sym.TRACKPAD_INPUT,
                                title = stringResource(R.string.hardware_tp_3f_drag),
                                checked = snap.touchpad.config.threeFingerDrag,
                                enabled = tpReady,
                                onClick = { HardwareController.setTouchpadThreeFingerDrag(!snap.touchpad.config.threeFingerDrag) },
                            )
                        },
                        second = {
                            ToggleTile(
                                icon = Sym.TOUCH_APP,
                                title = stringResource(R.string.hardware_tp_tiptap),
                                checked = snap.touchpad.config.tiptapEnabled,
                                enabled = tpReady,
                                onClick = { HardwareController.setTouchpadTipTapEnabled(!snap.touchpad.config.tiptapEnabled) },
                            )
                        },
                    )
                    BentoGridRow(
                        gap = 6.dp,
                        first = {
                            ToggleTile(
                                icon = Sym.VISIBILITY,
                                title = stringResource(R.string.hardware_viz_popup_toggle),
                                checked = viz.enabled,
                                enabled = tpReady,
                                onClick = { TouchpadVisualizerChoices.update { it.copy(enabled = !it.enabled) } },
                            )
                        },
                        second = {
                            ToggleTile(
                                icon = Sym.BUG_REPORT,
                                title = stringResource(R.string.hardware_viz_popup_debug),
                                checked = viz.debugOverlay,
                                enabled = tpReady && viz.enabled,
                                onClick = { TouchpadVisualizerChoices.update { it.copy(debugOverlay = !it.debugOverlay) } },
                            )
                        },
                    )
                }
            },
            right = {
                // Card 2: Lid Awake & Lightbar
                BentoGroup(title = stringResource(R.string.hardware_group_lid_light)) {
                    val awakeModes = listOf(AwakeMode.AC, AwakeMode.ON, AwakeMode.OFF)
                    ModePillRow(
                        labels = listOf(
                            stringResource(R.string.hardware_awake_mode_ac),
                            stringResource(R.string.hardware_awake_mode_on),
                            stringResource(R.string.hardware_awake_mode_off),
                        ),
                        selected = awakeModes.indexOf(snap.awake.mode).coerceAtLeast(0),
                        enabled = awakeReady,
                        onSelect = { HardwareController.setAwakeMode(awakeModes[it]) },
                    )
                    val lbModes = listOf(LightbarMode.LID, LightbarMode.ALWAYS, LightbarMode.OFF)
                    ModePillRow(
                        labels = listOf(
                            stringResource(R.string.hardware_lb_mode_lid),
                            stringResource(R.string.hardware_lb_mode_always),
                            stringResource(R.string.hardware_lb_mode_off),
                        ),
                        selected = lbModes.indexOf(snap.lightbar.mode).coerceAtLeast(0),
                        enabled = lbReady,
                        onSelect = { HardwareController.setLightbarMode(lbModes[it]) },
                    )
                    BentoGridRow(
                        gap = 6.dp,
                        first = {
                            ToggleTile(
                                icon = Sym.BOLT,
                                title = stringResource(R.string.hardware_menu_ac_only),
                                checked = snap.lightbar.acOnly,
                                enabled = lbReady,
                                onClick = { HardwareController.setLightbarAcOnly(!snap.lightbar.acOnly) },
                            )
                        },
                        second = {
                            QuickActionTile(
                                icon = Sym.AUTO_AWESOME,
                                title = stringResource(
                                    if (snap.demoRunning) R.string.hardware_lb_demo_running else R.string.hardware_menu_demo_short,
                                ),
                                enabled = lbReady && !snap.demoRunning,
                                onClick = { HardwareController.runLightbarDemo() },
                            )
                        },
                    )
                }

                // Card 4: Quick Ops (isolated leaf subscriptions)
                HardwareQuickOpsCard(suGranted = snap.suGranted, host = host)

                // Card 5: USB Ethernet (shown when gb_ethernet module is installed)
                if (snap.ethernet.installed) {
                    val eth = snap.ethernet
                    BentoGroup(title = stringResource(R.string.hardware_group_ethernet)) {
                        val ethModes = listOf(EthernetMode.AUTO, EthernetMode.STATIC, EthernetMode.DHCP, EthernetMode.OFF)
                        ModePillRow(
                            labels = listOf(
                                stringResource(R.string.hardware_eth_mode_auto_short),
                                stringResource(R.string.hardware_eth_mode_static_short),
                                stringResource(R.string.hardware_eth_mode_dhcp_short),
                                stringResource(R.string.hardware_off_short),
                            ),
                            selected = ethModes.indexOf(eth.mode).coerceAtLeast(0),
                            enabled = ethReady,
                            onSelect = { HardwareController.setEthernetMode(ethModes[it]) },
                        )
                        val ethSummary = when {
                            !eth.present -> stringResource(R.string.hardware_eth_unplugged)
                            !eth.carrier -> stringResource(R.string.hardware_eth_no_carrier)
                            eth.activeIp.isNotEmpty() -> {
                                val srcLabel = if (eth.activeSource == "dhcp") {
                                    stringResource(R.string.hardware_eth_src_dhcp)
                                } else {
                                    stringResource(R.string.hardware_eth_src_static)
                                }
                                stringResource(R.string.hardware_eth_kv_fmt, eth.activeIp, eth.speedMbps, srcLabel)
                            }
                            else -> stringResource(R.string.hardware_eth_waiting_dhcp)
                        }
                        KeyValueRow(eth.iface, ethSummary)
                        BentoGridRow(
                            gap = 6.dp,
                            first = {
                                ToggleTile(
                                    icon = Sym.LAN,
                                    title = stringResource(R.string.hardware_eth_vm_nat_short),
                                    checked = eth.vmNat,
                                    enabled = ethReady,
                                    onClick = { HardwareController.setEthernetVmNat(!eth.vmNat) },
                                )
                            },
                            second = {
                                QuickActionTile(
                                    icon = Sym.REFRESH,
                                    title = stringResource(R.string.hardware_eth_reapply),
                                    enabled = ethReady,
                                    onClick = { HardwareController.reapplyEthernet() },
                                )
                            },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun HardwareQuickOpsCard(suGranted: Boolean, host: MenuHost) {
    val winSnap by WindowFreedomController.snapshot.collectAsState()
    val bkSnap by RootBackupController.snapshot.collectAsState()
    BentoGroup(title = stringResource(R.string.hardware_group_tools)) {
        BentoGridRow(
            gap = 6.dp,
            first = {
                QuickActionTile(
                    icon = Sym.WYSIWYG,
                    title = stringResource(R.string.window_quick_unlock),
                    subtitle = winSnap.foreground?.pkg?.substringAfterLast('.'),
                    enabled = suGranted && !winSnap.busy,
                    onClick = { host.afterClose { triggerQuickWindowUnlock() } },
                )
            },
            second = {
                QuickActionTile(
                    icon = Sym.CLOUD_SYNC,
                    title = stringResource(R.string.rootbackup_quick_run),
                    enabled = suGranted && !bkSnap.busy && !bkSnap.runningNow,
                    onClick = { host.afterClose { triggerQuickRootBackup() } },
                )
            },
        )
    }
}

@Composable
private fun EthernetTabContent(eth: EthernetState, enabled: Boolean) {
    val adapterTitle = eth.usbName.ifEmpty { stringResource(R.string.hardware_eth_status_title) }
    val statusHelp = when {
        !eth.installed -> stringResource(R.string.hardware_module_not_installed)
        !eth.present -> stringResource(R.string.hardware_eth_unplugged)
        !eth.carrier -> stringResource(R.string.hardware_eth_no_carrier)
        eth.activeIp.isNotEmpty() -> {
            val srcLabel = if (eth.activeSource == "dhcp") {
                stringResource(R.string.hardware_eth_src_dhcp)
            } else {
                stringResource(R.string.hardware_eth_src_static)
            }
            val duplexLabel = eth.duplex.ifEmpty { "full" }
            stringResource(
                R.string.hardware_eth_telemetry,
                eth.iface,
                eth.speedMbps,
                duplexLabel,
                "${eth.activeIp}/${eth.activePrefix}",
                srcLabel,
            )
        }
        else -> stringResource(R.string.hardware_eth_waiting_dhcp)
    }

    SettingRow(
        name = adapterTitle,
        help = statusHelp,
        helpWarn = eth.installed && (!eth.running || (eth.present && !eth.carrier)),
    ) {
        BentoButton(
            text = stringResource(R.string.hardware_eth_reapply),
            onClick = { HardwareController.reapplyEthernet() },
            kind = ButtonKind.TONAL,
            enabled = enabled,
        )
    }

    RowLine()

    val modeChoices = listOf(
        EthernetMode.AUTO to stringResource(R.string.hardware_eth_mode_auto),
        EthernetMode.STATIC to stringResource(R.string.hardware_eth_mode_static),
        EthernetMode.DHCP to stringResource(R.string.hardware_eth_mode_dhcp),
        EthernetMode.OFF to stringResource(R.string.hardware_eth_mode_off),
    )
    ChoiceSetting(
        name = stringResource(R.string.hardware_eth_mode_title),
        choices = modeChoices,
        selected = eth.mode,
        help = stringResource(R.string.hardware_eth_mode_help),
        onSelect = { if (enabled) HardwareController.setEthernetMode(it) },
    )

    RowLine()

    TextSetting(
        name = stringResource(R.string.hardware_eth_cidr_title),
        value = "${eth.staticIp}/${eth.prefixLen}",
        help = stringResource(R.string.hardware_eth_cidr_help),
        placeholder = "192.168.1.235/24",
        maxLength = 32,
        onChange = { if (enabled) HardwareController.setEthernetCidr(it) },
    )

    RowLine()

    TextSetting(
        name = stringResource(R.string.hardware_eth_gateway_title),
        value = eth.gateway,
        help = stringResource(R.string.hardware_eth_gateway_help),
        placeholder = "192.168.1.1",
        maxLength = 32,
        onChange = { if (enabled) HardwareController.setEthernetGateway(it) },
    )

    RowLine()

    var timeoutDraft by remember(eth.dhcpTimeoutSec) {
        mutableFloatStateOf(eth.dhcpTimeoutSec.coerceIn(3, 20).toFloat())
    }
    val timeoutSec = timeoutDraft.roundToInt().coerceIn(3, 20)
    val timeoutLabel = stringResource(R.string.hardware_sec_fmt, timeoutSec)
    WideSettingRow(
        name = stringResource(R.string.hardware_eth_timeout_title),
        help = stringResource(R.string.hardware_eth_timeout_help),
        top = false,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            BentoSlider(
                value = timeoutDraft.coerceIn(3f, 20f),
                onValue = { timeoutDraft = it },
                onDone = {
                    if (enabled) HardwareController.setEthernetDhcpTimeoutSec(timeoutDraft.roundToInt().coerceIn(3, 20))
                },
                range = 3..20,
                label = stringResource(R.string.hardware_eth_timeout_title),
                said = timeoutLabel,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Space.s))
            SliderValue(timeoutLabel, stringResource(R.string.hardware_sec_fmt, 20))
        }
    }

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_eth_bypass_vpn),
        checked = eth.bypassVpn,
        help = stringResource(R.string.hardware_eth_bypass_vpn_help),
        enabled = enabled,
        onChange = { HardwareController.setEthernetBypassVpn(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_eth_vm_nat),
        checked = eth.vmNat,
        help = stringResource(R.string.hardware_eth_vm_nat_help),
        enabled = enabled,
        onChange = { HardwareController.setEthernetVmNat(it) },
    )

    RowLine()

    SwitchSetting(
        name = stringResource(R.string.hardware_eth_default_route),
        checked = eth.useDefaultRoute,
        help = stringResource(R.string.hardware_eth_default_route_help),
        enabled = enabled,
        onChange = { HardwareController.setEthernetUseDefaultRoute(it) },
    )
}

@Composable
internal fun HardwareItemOptions() {
    val snap by HardwareController.snapshot.collectAsState()
    LaunchedEffect(Unit) {
        HardwareController.refreshIfStale()
    }

    val awakeChoices = listOf(
        AwakeMode.AC to stringResource(R.string.hardware_awake_mode_ac),
        AwakeMode.ON to stringResource(R.string.hardware_awake_mode_on),
        AwakeMode.OFF to stringResource(R.string.hardware_awake_mode_off),
    )
    ChoiceRow(
        label = stringResource(R.string.hardware_awake_mode_title),
        choices = awakeChoices,
        selected = snap.awake.mode,
        onSelect = { if (snap.suGranted && snap.awake.installed) HardwareController.setAwakeMode(it) },
    )

    val lbChoices = listOf(
        LightbarMode.LID to stringResource(R.string.hardware_lb_mode_lid),
        LightbarMode.ALWAYS to stringResource(R.string.hardware_lb_mode_always),
        LightbarMode.OFF to stringResource(R.string.hardware_lb_mode_off),
    )
    ChoiceRow(
        label = stringResource(R.string.hardware_lb_mode_title),
        choices = lbChoices,
        selected = snap.lightbar.mode,
        onSelect = { if (snap.suGranted && snap.lightbar.installed) HardwareController.setLightbarMode(it) },
    )

    SwitchRow(
        label = stringResource(R.string.hardware_tp_3f_drag),
        checked = snap.touchpad.config.threeFingerDrag,
        help = stringResource(R.string.hardware_item_options_help),
        enabled = snap.suGranted && snap.touchpad.installed,
        onChange = { HardwareController.setTouchpadThreeFingerDrag(it) },
    )
}
