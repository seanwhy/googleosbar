package com.meridian11.books.bentobar.hardware

import android.widget.Toast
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.hardware.WindowFreedomRules.AppWindowPreset
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.ui.Bento
import com.meridian11.books.bentobar.ui.BentoButton
import com.meridian11.books.bentobar.ui.ButtonKind
import com.meridian11.books.bentobar.ui.MenuButton
import com.meridian11.books.bentobar.ui.PageCard
import com.meridian11.books.bentobar.ui.PageSection
import com.meridian11.books.bentobar.ui.RowLine
import com.meridian11.books.bentobar.ui.SettingRow
import com.meridian11.books.bentobar.ui.Space
import com.meridian11.books.bentobar.ui.SwitchSetting
import com.meridian11.books.bentobar.ui.TextRow

/**
 * Look-page section for pure-native Root desktop window freedom:
 * global windowing flags, per-app `am compat` overrides, and boot persistence.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WindowFreedomSettingsSection() {
    val snap by WindowFreedomController.snapshot.collectAsState()
    var pkgDraft by remember { mutableStateOf("") }
    var presetDraft by remember { mutableStateOf(AppWindowPreset.UNLOCK_ALL) }

    LaunchedEffect(Unit) {
        WindowFreedomController.refreshIfStale()
    }

    val badge = when {
        snap.busy -> stringResource(R.string.window_badge_checking)
        !snap.checked -> stringResource(R.string.window_badge_idle)
        !snap.suGranted -> stringResource(R.string.window_badge_no_su)
        else -> stringResource(R.string.window_badge_count, snap.global.enabledCount)
    }

    PageSection(
        title = stringResource(R.string.window_section_title),
        sub = stringResource(R.string.window_section_sub),
        end = {
            Text(
                text = badge,
                style = Bento.type.small,
                color = if (snap.suGranted && snap.global.enabledCount > 0) Bento.colors.accent else Bento.colors.ink2,
            )
        },
    )

    PageCard(Modifier.testTag("window_freedom_card")) {
        val statusHelp = when {
            !snap.checked -> stringResource(R.string.window_status_hint)
            !snap.suGranted -> stringResource(R.string.window_status_no_su)
            snap.bootScriptInstalled -> stringResource(
                R.string.window_status_ready_boot,
                snap.global.enabledCount,
                snap.overrides.size,
            )
            else -> stringResource(
                R.string.window_status_ready,
                snap.global.enabledCount,
                snap.overrides.size,
            )
        }
        val controlsEnabled = snap.suGranted && !snap.busy

        SettingRow(
            name = stringResource(R.string.window_status_title),
            help = statusHelp,
            helpWarn = snap.checked && !snap.suGranted,
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                BentoButton(
                    text = stringResource(R.string.window_action_refresh),
                    onClick = { WindowFreedomController.refresh() },
                    kind = ButtonKind.TONAL,
                    enabled = !snap.busy,
                )
                BentoButton(
                    text = stringResource(R.string.window_action_enable_all),
                    onClick = { WindowFreedomController.enableAllGlobal(true) },
                    kind = ButtonKind.FILLED,
                    enabled = controlsEnabled,
                )
                BentoButton(
                    text = stringResource(R.string.window_action_disable_all),
                    onClick = { WindowFreedomController.enableAllGlobal(false) },
                    kind = ButtonKind.TEXT,
                    enabled = controlsEnabled,
                )
            }
        }

        if (snap.statusMessage.isNotEmpty()) {
            val statusText = when (snap.statusMessage) {
                "saved" -> stringResource(R.string.window_msg_saved)
                "unlocked" -> stringResource(R.string.window_msg_unlocked)
                "reset" -> stringResource(R.string.window_msg_reset)
                "invalid_pkg" -> stringResource(R.string.window_msg_invalid_pkg)
                "no_app" -> stringResource(R.string.window_msg_no_app)
                "no_su" -> stringResource(R.string.window_status_no_su)
                else -> stringResource(R.string.window_msg_error, snap.statusMessage)
            }
            Text(
                text = statusText,
                style = Bento.type.small,
                color = if (snap.statusOk) Bento.colors.accent else Bento.colors.warnInk,
                modifier = Modifier.padding(bottom = Space.s),
            )
        }

        RowLine()

        val g = snap.global
        SwitchSetting(
            name = stringResource(R.string.window_flag_resizable),
            checked = g.forceResizable,
            help = stringResource(R.string.window_flag_resizable_help),
            enabled = controlsEnabled,
            onChange = { WindowFreedomController.setGlobalFlag(WindowFreedomRules.KEY_FORCE_RESIZABLE, it) },
        )
        RowLine()
        SwitchSetting(
            name = stringResource(R.string.window_flag_multi),
            checked = g.nonResizableMultiWindow,
            help = stringResource(R.string.window_flag_multi_help),
            enabled = controlsEnabled,
            onChange = { WindowFreedomController.setGlobalFlag(WindowFreedomRules.KEY_NON_RESIZABLE_MULTI_WINDOW, it) },
        )
        RowLine()
        SwitchSetting(
            name = stringResource(R.string.window_flag_freeform),
            checked = g.freeformSupport,
            help = stringResource(R.string.window_flag_freeform_help),
            enabled = controlsEnabled,
            onChange = { WindowFreedomController.setGlobalFlag(WindowFreedomRules.KEY_FREEFORM_SUPPORT, it) },
        )
        RowLine()
        SwitchSetting(
            name = stringResource(R.string.window_flag_external),
            checked = g.forceDesktopExternal,
            help = stringResource(R.string.window_flag_external_help),
            enabled = controlsEnabled,
            onChange = { WindowFreedomController.setGlobalFlag(WindowFreedomRules.KEY_FORCE_DESKTOP_EXTERNAL, it) },
        )
        RowLine()
        SwitchSetting(
            name = stringResource(R.string.window_flag_orientation),
            checked = g.ignoreOrientation,
            help = stringResource(R.string.window_flag_orientation_help),
            enabled = controlsEnabled,
            onChange = { WindowFreedomController.setGlobalFlag(WindowFreedomRules.KEY_IGNORE_ORIENTATION, it) },
        )

        RowLine()

        val presetChoices = listOf(
            AppWindowPreset.UNLOCK_ALL to stringResource(R.string.window_preset_unlock_all),
            AppWindowPreset.RESIZE_ONLY to stringResource(R.string.window_preset_resize_only),
            AppWindowPreset.FULLSCREEN_RATIO to stringResource(R.string.window_preset_fullscreen_ratio),
            AppWindowPreset.FORCE_LANDSCAPE to stringResource(R.string.window_preset_force_landscape),
        )

        SettingRow(
            name = stringResource(R.string.window_apps_title),
        ) {
            val fg = snap.foreground
            if (fg != null) {
                BentoButton(
                    text = stringResource(R.string.window_action_use_fg, fg.pkg.substringAfterLast('.')),
                    onClick = { pkgDraft = fg.pkg },
                    kind = ButtonKind.TONAL,
                    enabled = controlsEnabled,
                )
            }
        }

        TextRow(
            label = stringResource(R.string.window_apps_pkg_label),
            value = pkgDraft,
            placeholder = "com.example.app",
            onChange = { pkgDraft = it },
        )

        SettingRow(
            name = stringResource(R.string.window_apps_preset_label),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.s),
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                MenuButton(
                    choices = presetChoices,
                    chosen = presetDraft,
                    onChoose = { presetDraft = it },
                )
                BentoButton(
                    text = stringResource(R.string.window_action_apply),
                    onClick = {
                        WindowFreedomController.applyAppOverride(pkgDraft, presetDraft)
                    },
                    kind = ButtonKind.FILLED,
                    enabled = controlsEnabled && pkgDraft.isNotBlank(),
                )
            }
        }

        if (snap.overrides.isEmpty()) {
            Text(
                text = stringResource(R.string.window_apps_empty),
                style = Bento.type.small,
                color = Bento.colors.ink2,
                modifier = Modifier.padding(vertical = Space.xs),
            )
        } else {
            snap.overrides.forEach { entry ->
                RowLine()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.pkg,
                        style = Bento.type.small,
                        color = Bento.colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(Space.s))
                    Text(
                        text = presetLabel(entry.preset),
                        style = Bento.type.small,
                        color = Bento.colors.accent,
                    )
                    Spacer(Modifier.width(Space.s))
                    BentoButton(
                        text = stringResource(R.string.window_action_reset),
                        onClick = { WindowFreedomController.resetAppOverride(entry.pkg) },
                        kind = ButtonKind.TEXT,
                        enabled = controlsEnabled,
                    )
                }
            }
        }
    }
}

@Composable
private fun presetLabel(preset: AppWindowPreset): String = stringResource(
    when (preset) {
        AppWindowPreset.UNLOCK_ALL -> R.string.window_preset_unlock_all
        AppWindowPreset.RESIZE_ONLY -> R.string.window_preset_resize_only
        AppWindowPreset.FULLSCREEN_RATIO -> R.string.window_preset_fullscreen_ratio
        AppWindowPreset.FORCE_LANDSCAPE -> R.string.window_preset_force_landscape
    },
)

/** Shared toast helper for quick foreground-window unlock actions in popup menus. */
fun triggerQuickWindowUnlock() {
    WindowFreedomController.unlockForegroundNow { ok, detail ->
        val msg = if (ok) {
            Env.str(R.string.window_toast_unlocked, detail.substringAfterLast('.'))
        } else {
            val reason = when (detail) {
                "no_su" -> Env.str(R.string.window_status_no_su)
                "no_app" -> Env.str(R.string.window_msg_no_app)
                "invalid_pkg" -> Env.str(R.string.window_msg_invalid_pkg)
                else -> detail
            }
            Env.str(R.string.window_toast_failed, reason)
        }
        Toast.makeText(Env.app, msg, Toast.LENGTH_SHORT).show()
    }
}
