package com.meridian11.books.bentobar.gesture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.hardware.HardwareController
import com.meridian11.books.bentobar.items.MenuHost
import com.meridian11.books.bentobar.ui.Bento
import com.meridian11.books.bentobar.ui.BentoButton
import com.meridian11.books.bentobar.ui.BentoSlider
import com.meridian11.books.bentobar.ui.ButtonKind
import com.meridian11.books.bentobar.ui.ChoiceSetting
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.PageCard
import com.meridian11.books.bentobar.ui.PageSection
import com.meridian11.books.bentobar.ui.RowLine
import com.meridian11.books.bentobar.ui.SettingRow
import com.meridian11.books.bentobar.ui.SliderValue
import com.meridian11.books.bentobar.ui.Space
import com.meridian11.books.bentobar.ui.SwitchSetting
import com.meridian11.books.bentobar.ui.WideSettingRow
import com.meridian11.books.bentobar.util.Sym
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Look-page section and card for configuring the non-root 4-finger touchpad gesture takeover.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GestureSettingsSection() {
    val cfg by GestureController.config.collectAsState()
    val st by GestureController.status.collectAsState()
    val hw by HardwareController.snapshot.collectAsState()
    val rootTpActive = hw.suGranted && hw.touchpad.running
    var showLegacy by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val stateBadge = when {
        rootTpActive -> stringResource(R.string.hardware_module_running)
        !cfg.enabled -> stringResource(R.string.gesture_state_off)
        st.daemonRunning && st.paused -> stringResource(R.string.gesture_state_paused)
        st.daemonRunning -> stringResource(R.string.gesture_state_running)
        else -> stringResource(R.string.gesture_state_waiting)
    }

    PageSection(
        title = stringResource(R.string.gesture_section_title),
        sub = stringResource(R.string.gesture_section_sub),
        end = {
            Text(
                text = stateBadge,
                style = Bento.type.small,
                color = if (st.daemonRunning && !st.paused) Bento.colors.accent else Bento.colors.ink2,
            )
        },
    )

    PageCard(Modifier.testTag("gesture_card")) {
        if (rootTpActive && !showLegacy) {
            SettingRow(
                name = stringResource(R.string.gesture_section_title),
                help = stringResource(R.string.hardware_gesture_root_active),
            ) {
                BentoButton(
                    text = stringResource(R.string.hardware_gesture_show_legacy),
                    onClick = { showLegacy = true },
                    kind = ButtonKind.TONAL,
                )
            }
            return@PageCard
        }
        SwitchSetting(
            name = stringResource(R.string.gesture_enable),
            checked = cfg.enabled,
            help = stringResource(R.string.gesture_enable_help),
            onChange = { GestureController.setEnabled(it) },
        )

        RowLine()

        val shizukuHelp = when {
            !st.shizukuInstalled -> stringResource(R.string.gesture_shizuku_missing)
            !st.shizukuRunning -> stringResource(R.string.gesture_shizuku_stopped)
            !st.shizukuGranted -> stringResource(R.string.gesture_shizuku_denied)
            st.error.isNotEmpty() -> stringResource(R.string.gesture_shizuku_error, st.error)
            st.daemonRunning && st.devicePath.isNotEmpty() ->
                stringResource(R.string.gesture_shizuku_active_device, st.devicePath, st.deviceName)
            else -> stringResource(R.string.gesture_shizuku_ready)
        }
        val shizukuWarn = cfg.enabled && (!st.shizukuInstalled || !st.shizukuRunning || !st.shizukuGranted || st.error.isNotEmpty())

        SettingRow(
            name = stringResource(R.string.gesture_shizuku_title),
            help = shizukuHelp,
            helpWarn = shizukuWarn,
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                when {
                    !st.shizukuRunning && st.shizukuInstalled -> BentoButton(
                        text = stringResource(R.string.gesture_action_open_shizuku),
                        onClick = { GestureController.openShizukuApp(context) },
                        kind = ButtonKind.WARN,
                    )
                    st.shizukuRunning && !st.shizukuGranted -> BentoButton(
                        text = stringResource(R.string.gesture_action_authorize),
                        onClick = { GestureController.requestShizukuPermission() },
                        kind = ButtonKind.FILLED,
                    )
                    else -> BentoButton(
                        text = stringResource(R.string.gesture_action_refresh),
                        onClick = {
                            GestureController.refreshShizuku()
                            GestureController.probeDevicesNow()
                        },
                        kind = ButtonKind.TONAL,
                    )
                }
            }
        }

        RowLine()

        val backendChoices = listOf(
            GestureBackend.UINPUT to stringResource(R.string.gesture_backend_uinput),
            GestureBackend.WMSHELL to stringResource(R.string.gesture_backend_wmshell),
            GestureBackend.KEYCOMBO to stringResource(R.string.gesture_backend_keycombo),
            GestureBackend.INJECT to stringResource(R.string.gesture_backend_inject),
        )
        ChoiceSetting(
            name = stringResource(R.string.gesture_backend_title),
            choices = backendChoices,
            selected = cfg.backend,
            help = stringResource(R.string.gesture_backend_help),
            onSelect = { GestureController.setBackend(it) },
        )

        RowLine()

        SwitchSetting(
            name = stringResource(R.string.gesture_natural_title),
            checked = cfg.naturalDirection,
            help = stringResource(R.string.gesture_natural_help),
            onChange = { on -> GestureController.updateConfig { it.copy(naturalDirection = on) } },
        )

        RowLine()

        SwitchSetting(
            name = stringResource(R.string.gesture_vertical_title),
            checked = cfg.verticalEnabled,
            help = stringResource(R.string.gesture_vertical_help),
            onChange = { on -> GestureController.updateConfig { it.copy(verticalEnabled = on) } },
        )

        RowLine()

        var minSwipeDraft by remember(cfg.minSwipeMm) { mutableFloatStateOf(cfg.minSwipeMm) }
        val minSwipeMm = minSwipeDraft.roundToInt().coerceIn(8, 40)
        val minSwipeLabel = stringResource(R.string.gesture_distance_mm_fmt, minSwipeMm)
        WideSettingRow(
            name = stringResource(R.string.gesture_min_swipe_title),
            help = stringResource(R.string.gesture_min_swipe_help),
            top = false,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BentoSlider(
                    value = minSwipeDraft.coerceIn(8f, 40f),
                    onValue = { minSwipeDraft = it },
                    onDone = {
                        val snapped = minSwipeDraft.roundToInt().toFloat()
                        GestureController.updateConfig { it.copy(minSwipeMm = snapped) }
                    },
                    range = 8..40,
                    label = stringResource(R.string.gesture_min_swipe_title),
                    said = minSwipeLabel,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.s))
                SliderValue(minSwipeLabel, stringResource(R.string.gesture_distance_mm_fmt, 40))
            }
        }

        RowLine()

        var edgeDraft by remember(cfg.edgeMarginMm) { mutableFloatStateOf(cfg.edgeMarginMm) }
        val edgeMm = edgeDraft.roundToInt().coerceIn(0, 15)
        val edgeLabel = stringResource(R.string.gesture_distance_mm_fmt, edgeMm)
        WideSettingRow(
            name = stringResource(R.string.gesture_edge_margin_title),
            help = stringResource(R.string.gesture_edge_margin_help),
            top = false,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BentoSlider(
                    value = edgeDraft.coerceIn(0f, 15f),
                    onValue = { edgeDraft = it },
                    onDone = {
                        val snapped = edgeDraft.roundToInt().toFloat()
                        GestureController.updateConfig { it.copy(edgeMarginMm = snapped) }
                    },
                    range = 0..15,
                    label = stringResource(R.string.gesture_edge_margin_title),
                    said = edgeLabel,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.s))
                SliderValue(edgeLabel, stringResource(R.string.gesture_distance_mm_fmt, 15))
            }
        }

        RowLine()

        var ratioDraft by remember(cfg.axisLockRatio) {
            mutableFloatStateOf((cfg.axisLockRatio * 10f).roundToInt().coerceIn(12, 25).toFloat())
        }
        val ratioTenths = ratioDraft.roundToInt().coerceIn(12, 25)
        val ratioLabel = String.format(Locale.US, "%.1fx", ratioTenths / 10f)
        WideSettingRow(
            name = stringResource(R.string.gesture_axis_lock_title),
            help = stringResource(R.string.gesture_axis_lock_help),
            top = false,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                BentoSlider(
                    value = ratioDraft.coerceIn(12f, 25f),
                    onValue = { ratioDraft = it },
                    onDone = {
                        val ratio = ratioDraft.roundToInt().coerceIn(12, 25) / 10f
                        GestureController.updateConfig { it.copy(axisLockRatio = ratio) }
                    },
                    range = 12..25,
                    label = stringResource(R.string.gesture_axis_lock_title),
                    said = ratioLabel,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(Space.s))
                SliderValue(ratioLabel, "2.5x")
            }
        }

        RowLine()

        SettingRow(
            name = stringResource(R.string.gesture_test_title),
            help = stringResource(R.string.gesture_test_help),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                BentoButton(
                    text = stringResource(R.string.gesture_test_prev),
                    onClick = {
                        val dir = if (cfg.naturalDirection) GestureConfig.GESTURE_SWIPE_RIGHT else GestureConfig.GESTURE_SWIPE_LEFT
                        GestureController.triggerTest(dir)
                    },
                    enabled = st.serviceBound && st.daemonRunning,
                )
                BentoButton(
                    text = stringResource(R.string.gesture_test_next),
                    onClick = {
                        val dir = if (cfg.naturalDirection) GestureConfig.GESTURE_SWIPE_LEFT else GestureConfig.GESTURE_SWIPE_RIGHT
                        GestureController.triggerTest(dir)
                    },
                    enabled = st.serviceBound && st.daemonRunning,
                )
            }
        }
    }
}

@Composable
internal fun GesturePopupMenu(host: MenuHost) {
    val cfg by GestureController.config.collectAsState()
    val st by GestureController.status.collectAsState()
    val context = LocalContext.current

    val detail = when {
        !cfg.enabled -> stringResource(R.string.gesture_state_off)
        st.daemonRunning && st.paused -> stringResource(R.string.gesture_state_paused)
        st.daemonRunning -> stringResource(R.string.gesture_state_running)
        else -> stringResource(R.string.gesture_state_waiting)
    }

    MenuCard(Sym.TRACKPAD_INPUT, stringResource(R.string.item_gesture_title), detail) {
        if (!st.shizukuRunning || !st.shizukuGranted) {
            MenuNote(
                if (!st.shizukuRunning) stringResource(R.string.gesture_shizuku_stopped)
                else stringResource(R.string.gesture_shizuku_denied),
            )
            MenuEntry(
                icon = Sym.TOGGLE_ON,
                label = stringResource(
                    if (!st.shizukuRunning) R.string.gesture_action_open_shizuku else R.string.gesture_action_authorize,
                ),
            ) {
                host.close()
                if (!st.shizukuRunning) {
                    GestureController.openShizukuApp(context)
                } else {
                    GestureController.requestShizukuPermission()
                }
            }
            MenuDivider()
        }

        MenuEntry(
            icon = Sym.TRACKPAD_INPUT,
            label = stringResource(R.string.gesture_enable),
            checked = cfg.enabled,
        ) {
            GestureController.setEnabled(!cfg.enabled)
        }

        MenuEntry(
            icon = Sym.SWAP_VERT,
            label = stringResource(R.string.gesture_natural_title),
            checked = cfg.naturalDirection,
        ) {
            GestureController.updateConfig { it.copy(naturalDirection = !cfg.naturalDirection) }
        }

        MenuDivider()

        MenuEntry(
            icon = Sym.ARROW_BACK,
            label = stringResource(R.string.gesture_test_prev),
            enabled = st.serviceBound && st.daemonRunning,
        ) {
            val dir = if (cfg.naturalDirection) GestureConfig.GESTURE_SWIPE_RIGHT else GestureConfig.GESTURE_SWIPE_LEFT
            GestureController.triggerTest(dir)
        }

        MenuEntry(
            icon = Sym.ARROW_FORWARD,
            label = stringResource(R.string.gesture_test_next),
            enabled = st.serviceBound && st.daemonRunning,
        ) {
            val dir = if (cfg.naturalDirection) GestureConfig.GESTURE_SWIPE_LEFT else GestureConfig.GESTURE_SWIPE_RIGHT
            GestureController.triggerTest(dir)
        }
    }
}

@Composable
internal fun GestureItemOptions() {
    val cfg by GestureController.config.collectAsState()
    val st by GestureController.status.collectAsState()

    val statusText = when {
        !cfg.enabled -> stringResource(R.string.gesture_state_off)
        st.daemonRunning && st.paused -> stringResource(R.string.gesture_state_paused)
        st.daemonRunning -> stringResource(R.string.gesture_state_running)
        else -> stringResource(R.string.gesture_state_waiting)
    }

    com.meridian11.books.bentobar.ui.SwitchRow(
        label = stringResource(R.string.gesture_enable),
        checked = cfg.enabled,
        help = stringResource(R.string.gesture_item_options_help, statusText),
        onChange = { GestureController.setEnabled(it) },
    )
    if (st.shizukuRunning && !st.shizukuGranted) {
        SettingRow(name = stringResource(R.string.gesture_shizuku_title), help = stringResource(R.string.gesture_shizuku_denied)) {
            BentoButton(
                text = stringResource(R.string.gesture_action_authorize),
                onClick = { GestureController.requestShizukuPermission() },
                kind = ButtonKind.FILLED,
            )
        }
    }
}
