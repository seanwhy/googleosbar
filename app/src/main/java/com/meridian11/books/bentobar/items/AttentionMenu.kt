package com.meridian11.books.bentobar.items

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.ui.InfoRow
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.SectionLabel
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.util.Fmt
import com.meridian11.books.bentobar.util.Now
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlin.math.sin

/**
 * Popup control & diagnostics card for [AttentionItem]:
 * - Start/Pause monitoring & one-click seated posture calibration
 * - Live head pose & eye gaze angles
 * - Collapsible mirrored debug preview with face box & gaze vector overlay
 * - In-memory session focus statistics with manual reset
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AttentionMenu(item: ItemConfig, host: MenuHost) {
    val setup by Setup.state.collectAsState()
    val liveSnap by AttentionController.state.collectAsState()
    val previewBmp by AttentionController.previewBitmap.collectAsState()
    val staged = AttentionItem.staged
    val stagedNoAccess = AttentionItem.stagedNoAccess
    val allowed = (Access.CAMERA in setup.access || staged != null) && !stagedNoAccess
    val snap = staged ?: liveSnap
    val isLive = allowed && staged == null

    var previewOpen by remember { mutableStateOf(false) }

    DisposableEffect(previewOpen, isLive) {
        val active = previewOpen && isLive
        if (active) AttentionController.setPreviewActive(true)
        host.onClosing {
            if (active) AttentionController.setPreviewActive(false)
        }
        onDispose {
            if (active) AttentionController.setPreviewActive(false)
        }
    }

    val subtitle = when (snap.runState) {
        AttentionRunState.OFF -> stringResource(R.string.attention_menu_privacy)
        AttentionRunState.STARTING -> stringResource(R.string.attention_menu_opening)
        AttentionRunState.RUNNING -> {
            val badge = when {
                snap.direction == AttentionDirection.FOCUSED -> stringResource(R.string.attention_menu_focused_badge)
                snap.alerting -> stringResource(R.string.attention_menu_alert_badge)
                else -> stringResource(R.string.attention_menu_warn_badge)
            }
            "${stringResource(snap.direction.labelRes)} · $badge"
        }
        AttentionRunState.PAUSED_HIDDEN -> stringResource(R.string.attention_menu_hidden_hint)
        AttentionRunState.PAUSED_BUSY -> stringResource(R.string.attention_menu_busy_hint)
        AttentionRunState.NO_PERMISSION -> stringResource(Accesses.explain(Access.CAMERA))
        AttentionRunState.NO_CAMERA -> stringResource(R.string.attention_bar_no_camera_desc)
        AttentionRunState.REFUSED -> stringResource(R.string.attention_menu_refused)
        AttentionRunState.FAILED -> snap.errorDetail?.takeIf { it.isNotBlank() } ?: stringResource(R.string.attention_menu_init_failed)
    }

    MenuCard(
        icon = AttentionRules.directionIcon(if (snap.runState == AttentionRunState.RUNNING) snap.direction else AttentionDirection.FOCUSED),
        title = stringResource(R.string.attention_menu_title),
        subtitle = subtitle,
        trailing = { SmallIconButton(Sym.CLOSE, stringResource(R.string.attention_menu_close)) { host.close() } },
    ) {
        if (!allowed) {
            MenuNote(stringResource(Accesses.explain(Access.CAMERA)))
            MenuEntry(Sym.PHOTO_CAMERA_FRONT, stringResource(Accesses.allow(Access.CAMERA))) {
                host.close()
                Accesses.open(Env.app, Access.CAMERA)
            }
            return@MenuCard
        }

        // Primary control buttons: Start/Pause + Calibrate posture
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { if (staged == null) AttentionController.setUserEnabled(!snap.userEnabled) },
                modifier = Modifier.weight(1f),
            ) {
                SymIcon(if (snap.userEnabled) Sym.PAUSE else Sym.PLAY_ARROW, size = 18.sp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (snap.userEnabled) R.string.attention_menu_pause else R.string.attention_menu_start))
            }
            OutlinedButton(
                onClick = { if (staged == null) AttentionController.calibrateNow() },
                enabled = snap.runState == AttentionRunState.RUNNING && snap.lastPose != null,
                modifier = Modifier.weight(1f),
            ) {
                SymIcon(Sym.CENTER_FOCUS_STRONG, size = 18.sp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.attention_menu_calibrate), maxLines = 1)
            }
        }

        if (snap.calibration.custom) {
            MenuEntry(
                icon = Sym.RESTART_ALT,
                label = stringResource(R.string.attention_menu_reset_cal),
                detail = stringResource(R.string.attention_menu_calibrated),
            ) {
                if (staged == null) AttentionController.resetCalibration()
            }
        }

        MenuDivider()

        when (snap.runState) {
            AttentionRunState.OFF -> MenuNote(stringResource(R.string.attention_menu_off_hint))
            AttentionRunState.PAUSED_BUSY -> MenuNote(stringResource(R.string.attention_menu_busy_hint))
            AttentionRunState.PAUSED_HIDDEN -> MenuNote(stringResource(R.string.attention_menu_hidden_hint))
            AttentionRunState.REFUSED -> {
                val detail = snap.errorDetail?.takeIf { it.isNotBlank() }
                MenuNote(
                    if (detail != null) stringResource(R.string.attention_menu_refused_hint_detail, detail)
                    else stringResource(R.string.attention_menu_refused_hint),
                )
                MenuEntry(Sym.SETTINGS, stringResource(R.string.attention_menu_camera_settings)) {
                    host.close()
                    Accesses.open(Env.app, Access.CAMERA)
                }
            }
            AttentionRunState.NO_CAMERA -> MenuNote(subtitle)
            AttentionRunState.FAILED -> MenuNote(
                snap.errorDetail?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.attention_menu_failed_detail, it) } ?: subtitle,
            )
            else -> {
                val now = Now.elapsed()
                val streak = if (snap.directionSinceMs > 0L) Fmt.duration((now - snap.directionSinceMs).coerceAtLeast(0L)) else Fmt.duration(0L)
                val statusColor = when {
                    snap.direction == AttentionDirection.FOCUSED -> MaterialTheme.colorScheme.onSurface
                    snap.alerting -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.tertiary
                }
                val dirLabel = stringResource(snap.direction.labelRes)
                val statusValue = if (snap.rawDirection != snap.direction) {
                    stringResource(R.string.attention_menu_status_value_raw, dirLabel, streak, stringResource(snap.rawDirection.labelRes))
                } else {
                    stringResource(R.string.attention_menu_status_value, dirLabel, streak)
                }
                InfoRow(stringResource(R.string.attention_menu_status), statusValue, valueColor = statusColor)

                val pose = snap.lastPose
                if (pose == null) {
                    InfoRow(stringResource(R.string.attention_menu_face_detect), stringResource(R.string.attention_menu_no_face))
                } else {
                    InfoRow(
                        stringResource(R.string.attention_menu_head_pose),
                        stringResource(R.string.attention_menu_head_pose_value, pose.headYawDeg, pose.headPitchDeg),
                    )
                    InfoRow(
                        stringResource(R.string.attention_menu_eye_gaze),
                        stringResource(R.string.attention_menu_eye_gaze_value, pose.eyeYaw, pose.eyePitch),
                    )
                    val inDeadZone = AttentionRules.isInVerticalDeadZone(snap.gazeScoreY, snap.calibration) &&
                        snap.direction in setOf(
                            AttentionDirection.FOCUSED,
                            AttentionDirection.UP,
                            AttentionDirection.LEFT,
                            AttentionDirection.RIGHT,
                        )
                    InfoRow(
                        stringResource(R.string.attention_menu_combined_offset),
                        stringResource(
                            if (inDeadZone) R.string.attention_menu_combined_value_buffer else R.string.attention_menu_combined_value,
                            snap.gazeScoreX * 100f,
                            snap.gazeScoreY * 100f,
                        ),
                    )
                }
                val sensLabel = stringResource(AttentionSensitivity.of(AttentionItem.sensitivity.of(item)).labelRes)
                InfoRow(
                    stringResource(R.string.attention_menu_rate),
                    stringResource(R.string.attention_menu_rate_value, snap.fps, sensLabel),
                )
            }
        }

        MenuDivider()

        // Wave-bye gesture lock quick toggle & status
        val waveChecked = AttentionItem.waveLock.of(item)
        val waveState = snap.wave
        val waveStatusText = when {
            !waveChecked -> stringResource(R.string.attention_menu_gesture_off)
            snap.runState != AttentionRunState.RUNNING -> stringResource(R.string.attention_menu_gesture_waiting_monitor)
            waveState.handError != null -> stringResource(R.string.attention_menu_hand_model_error, waveState.handError)
            waveState.cooldownRemainingMs > 0L && !waveState.xTriggered ->
                stringResource(R.string.attention_menu_wave_cooldown, ((waveState.cooldownRemainingMs + 999L) / 1000L).toInt())
            waveState.xDetected -> stringResource(R.string.attention_menu_wave_paused_by_x)
            waveState.openHand -> stringResource(R.string.attention_menu_wave_progress, waveState.reversals, waveState.requiredReversals)
            waveState.handVisible -> stringResource(R.string.attention_menu_wave_raise_palm)
            else -> stringResource(R.string.attention_menu_wave_idle)
        }
        GestureToggleRow(
            title = stringResource(R.string.attention_menu_wave_lock),
            statusText = waveStatusText,
            isError = waveState.handError != null,
            isHighlighted = waveChecked && waveState.openHand && !waveState.xDetected,
            checked = waveChecked,
            onCheckedChange = { next ->
                if (staged == null) {
                    Store.updateItem(item.id) {
                        it.with(AttentionItem.waveLock.key, if (next) null else "false")
                    }
                }
            },
        )

        // X-gesture emergency stop quick toggle & status
        val xChecked = AttentionItem.xStopAll.of(item)
        val xStatusText = when {
            !xChecked -> stringResource(R.string.attention_menu_gesture_off)
            snap.runState != AttentionRunState.RUNNING -> stringResource(R.string.attention_menu_gesture_waiting_monitor)
            waveState.handError != null -> stringResource(R.string.attention_menu_hand_model_error, waveState.handError)
            waveState.xDetected -> stringResource(R.string.attention_menu_x_holding, (waveState.xHoldProgress * 100f).toInt())
            else -> stringResource(R.string.attention_menu_x_idle)
        }
        GestureToggleRow(
            title = stringResource(R.string.attention_menu_x_stop),
            statusText = xStatusText,
            isError = waveState.handError != null,
            isHighlighted = xChecked && waveState.xDetected,
            checked = xChecked,
            onCheckedChange = { next ->
                if (staged == null) {
                    Store.updateItem(item.id) {
                        it.with(AttentionItem.xStopAll.key, if (next) null else "false")
                    }
                }
            },
        )

        // V-gesture fullscreen screenshot quick toggle & status
        val vChecked = AttentionItem.vScreenshot.of(item)
        val vStatusText = when {
            !vChecked -> stringResource(R.string.attention_menu_gesture_off)
            snap.runState != AttentionRunState.RUNNING -> stringResource(R.string.attention_menu_gesture_waiting_monitor)
            waveState.handError != null -> stringResource(R.string.attention_menu_hand_model_error, waveState.handError)
            waveState.vDetected -> stringResource(R.string.attention_menu_v_holding, (waveState.vHoldProgress * 100f).toInt())
            else -> stringResource(R.string.attention_menu_v_idle)
        }
        GestureToggleRow(
            title = stringResource(R.string.attention_menu_v_screenshot),
            statusText = vStatusText,
            isError = waveState.handError != null,
            isHighlighted = vChecked && waveState.vDetected,
            checked = vChecked,
            onCheckedChange = { next ->
                if (staged == null) {
                    Store.updateItem(item.id) {
                        it.with(AttentionItem.vScreenshot.key, if (next) null else "false")
                    }
                }
            },
        )

        // Collapsible debug camera preview (collapsed by default)
        MenuEntry(
            icon = if (previewOpen) Sym.EXPAND_LESS else Sym.EXPAND_MORE,
            label = stringResource(R.string.attention_menu_preview_toggle),
            detail = stringResource(if (previewOpen) R.string.attention_menu_preview_hide else R.string.attention_menu_preview_show),
        ) { previewOpen = !previewOpen }

        if (previewOpen) {
            DebugPreviewBox(
                bitmap = if (staged == null) previewBmp else null,
                snap = snap,
            )
            Text(
                text = stringResource(R.string.attention_menu_preview_legend),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }

        MenuDivider()

        // In-memory session stats
        SectionLabel(stringResource(R.string.attention_menu_stats))
        InfoRow(stringResource(R.string.attention_menu_focus_rate), Fmt.percent(snap.stats.focusPercent))
        InfoRow(stringResource(R.string.attention_menu_total_time), Fmt.duration(snap.stats.totalMs))

        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (dir in AttentionDirection.entries) {
                val ms = snap.stats.byDirection[dir] ?: 0L
                Text(
                    text = "${stringResource(dir.labelRes)} ${Fmt.duration(ms)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (dir == snap.direction && snap.runState == AttentionRunState.RUNNING) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontWeight = if (dir == snap.direction && snap.runState == AttentionRunState.RUNNING) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                )
            }
        }

        if (snap.stats.totalMs > 0L) {
            MenuEntry(Sym.DELETE, stringResource(R.string.attention_menu_reset_stats)) {
                if (staged == null) AttentionController.resetStats()
            }
        }
    }
}

@Composable
private fun DebugPreviewBox(bitmap: Bitmap?, snap: AttentionSnapshot) {
    val desc = stringResource(R.string.attention_menu_preview_desc)
    val ratio = if (bitmap != null && bitmap.width > 0 && bitmap.height > 0) {
        bitmap.width.toFloat() / bitmap.height.toFloat()
    } else 16f / 9f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp)
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.Black)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = -1f },
                contentScale = ContentScale.FillBounds,
            )
            PreviewOverlay(snap)
        } else {
            Box(
                modifier = Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(Color(0xFF2B3744), Color(0xFF161C22))),
                ),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    SymIcon(Sym.PHOTO_CAMERA_FRONT, size = 32.sp, color = Color.White.copy(alpha = 0.55f))
                    Text(
                        stringResource(R.string.attention_menu_preview_waiting),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureToggleRow(
    title: String,
    statusText: String,
    isError: Boolean,
    isHighlighted: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = when {
                    isError -> MaterialTheme.colorScheme.error
                    isHighlighted -> MaterialTheme.colorScheme.primary
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun PreviewOverlay(snap: AttentionSnapshot) {
    val box = snap.faceBox
    val allHands = snap.wave.allHandLandmarks.ifEmpty {
        listOf(snap.wave.landmarks).filter { it.size >= 21 }
    }
    if (box == null && allHands.isEmpty()) return
    val color = when {
        snap.direction == AttentionDirection.FOCUSED -> Color(0xFF4ADE80)
        snap.alerting -> Color(0xFFF87171)
        else -> Color(0xFFFBBF24)
    }
    val headColor = Color(0xFF38BDF8)
    val eyeColor = Color(0xFFFACC15)
    val handColor = when {
        snap.wave.xDetected -> Color(0xFFF87171)
        snap.wave.vDetected -> Color(0xFF38BDF8)
        snap.wave.openHand -> Color(0xFF34D399)
        else -> Color(0xFFFBBF24)
    }

    Canvas(Modifier.fillMaxSize()) {
        // Preview image is horizontally mirrored (scaleX = -1), so mirror normalized X bounds to match.
        fun mapPt(pt: Pair<Float, Float>) = Offset(
            (1f - pt.first).coerceIn(0f, 1f) * size.width,
            pt.second.coerceIn(0f, 1f) * size.height,
        )

        for (handPts in allHands) {
            if (handPts.size < 21) continue
            for ((a, b) in WaveGestureRules.HAND_CONNECTIONS) {
                drawLine(
                    color = handColor.copy(alpha = 0.85f),
                    start = mapPt(handPts[a]),
                    end = mapPt(handPts[b]),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            for (i in 0 until 21) {
                val radiusDp = if (i in WaveGestureRules.FINGERTIP_INDICES || i == 0) 3.4f else 2.2f
                drawCircle(
                    color = handColor,
                    radius = radiusDp.dp.toPx(),
                    center = mapPt(handPts[i]),
                )
            }
        }

        if (box == null) return@Canvas

        val left = (1f - box.right).coerceIn(0f, 1f) * size.width
        val right = (1f - box.left).coerceIn(0f, 1f) * size.width
        val top = box.top.coerceIn(0f, 1f) * size.height
        val bottom = box.bottom.coerceIn(0f, 1f) * size.height
        drawRect(
            color = color,
            topLeft = Offset(left, top),
            size = Size((right - left).coerceAtLeast(1f), (bottom - top).coerceAtLeast(1f)),
            style = Stroke(width = 2.dp.toPx()),
        )

        fun drawRay(start: Offset, yawDeg: Float, pitchDeg: Float, length: Float, rayColor: Color, strokeDp: Float) {
            val yawRad = Math.toRadians(yawDeg.coerceIn(-45f, 45f).toDouble())
            val pitchRad = Math.toRadians(pitchDeg.coerceIn(-45f, 45f).toDouble())
            val end = Offset(
                start.x + (sin(yawRad) * length).toFloat(),
                start.y + (-sin(pitchRad) * length).toFloat(),
            )
            drawLine(
                color = rayColor,
                start = start,
                end = end,
                strokeWidth = strokeDp.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(
                color = rayColor,
                radius = (strokeDp + 1f).dp.toPx(),
                center = end,
            )
        }

        val noseStart = snap.noseTip?.let(::mapPt) ?: Offset((left + right) * 0.5f, (top + bottom) * 0.5f)
        val thresholdRadius = size.minDimension * 0.16f
        drawCircle(
            color = Color.White.copy(alpha = 0.28f),
            radius = thresholdRadius,
            center = noseStart,
            style = Stroke(width = 1.dp.toPx()),
        )
        val deadZoneLineNorm = AttentionRules.upExitThreshold(snap.calibration).coerceIn(-0.9f, 0.9f)
        val chordHalf = kotlin.math.sqrt((1f - deadZoneLineNorm * deadZoneLineNorm).coerceAtLeast(0f)) * thresholdRadius
        val deadZoneY = noseStart.y - deadZoneLineNorm * thresholdRadius
        drawLine(
            color = Color.White.copy(alpha = 0.25f),
            start = Offset(noseStart.x - chordHalf, deadZoneY),
            end = Offset(noseStart.x + chordHalf, deadZoneY),
            strokeWidth = 1.dp.toPx(),
        )

        val pose = snap.lastPose
        val cal = snap.calibration
        if (pose != null) {
            val dHeadYaw = pose.headYawDeg - cal.headYawDeg
            val dHeadPitch = pose.headPitchDeg - cal.headPitchDeg
            drawRay(noseStart, dHeadYaw, dHeadPitch, thresholdRadius * 1.1f, headColor, 2.0f)

            val dEyeYawDeg = ((pose.eyeYaw - cal.eyeYaw) / AttentionRules.EYE_YAW_UNIT) * 28f
            val dEyePitchDeg = ((pose.eyePitch - cal.eyePitch) / AttentionRules.EYE_UP_UNIT) * 28f
            val eyeLen = size.minDimension * 0.17f
            snap.leftIris?.let(::mapPt)?.let { iris ->
                drawCircle(color = eyeColor, radius = 3.2f.dp.toPx(), center = iris)
                drawRay(iris, dEyeYawDeg, dEyePitchDeg, eyeLen, eyeColor, 2.5f)
            }
            snap.rightIris?.let(::mapPt)?.let { iris ->
                drawCircle(color = eyeColor, radius = 3.2f.dp.toPx(), center = iris)
                drawRay(iris, dEyeYawDeg, dEyePitchDeg, eyeLen, eyeColor, 2.5f)
            }
        }

        // Combined score vector from noseStart: crosses the white circle precisely when |score| >= 100%
        val sx = snap.gazeScoreX.coerceIn(-1.8f, 1.8f)
        val sy = snap.gazeScoreY.coerceIn(-1.8f, 1.8f)
        val scoreEnd = Offset(
            noseStart.x + sx * thresholdRadius,
            noseStart.y - sy * thresholdRadius,
        )
        drawLine(
            color = color.copy(alpha = 0.9f),
            start = noseStart,
            end = scoreEnd,
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = color,
            radius = 3.5f.dp.toPx(),
            center = scoreEnd,
        )
    }
}
