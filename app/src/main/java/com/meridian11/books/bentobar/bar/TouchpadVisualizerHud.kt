package com.meridian11.books.bentobar.bar

import android.content.Context
import android.os.Handler
import android.os.SystemClock
import android.view.Gravity
import android.view.WindowInsets
import android.view.WindowManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.TouchpadVisualizerChoices
import com.meridian11.books.bentobar.hardware.HardwareTouchpadTraceWatcher
import com.meridian11.books.bentobar.hardware.TouchpadTraceParser
import com.meridian11.books.bentobar.hardware.TouchpadVisualizerEngine
import com.meridian11.books.bentobar.hardware.VisualizerSnapshot
import com.meridian11.books.bentobar.ui.Palette
import com.meridian11.books.bentobar.ui.tabular
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Click-through, non-focusable floating touchpad visualizer overlay driven by
 * `gb_touchpad_ctl trace`. Strictly display-only: never intercepts mouse, touch, or key events.
 * Remains visible in fullscreen, Presenting, and Passthrough modes; hides when screen is off or locked.
 */
class TouchpadVisualizerHud(
    private val context: Context,
    private val main: Handler,
    private val scope: CoroutineScope,
) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val overlay = Overlay(context, "BentoBar touchpad", focusable = false, touchable = false)
    private val engine = TouchpadVisualizerEngine()

    private var prefsState by mutableStateOf(TouchpadVisualizerChoices.state.value)
    private var snapshotState by mutableStateOf(VisualizerSnapshot())
    private var frameTrigger by mutableIntStateOf(0)

    private var started = false
    private var tracing = false
    private var interactive = true
    private var locked = false
    private var prefsJob: Job? = null

    fun start() {
        if (started) return
        started = true
        prefsJob = scope.launch {
            TouchpadVisualizerChoices.state.collect { next ->
                main.post {
                    if (!started) return@post
                    prefsState = next
                    syncRuntimeState()
                }
            }
        }
        syncRuntimeState()
    }

    fun stop() {
        if (!started) return
        started = false
        prefsJob?.cancel()
        prefsJob = null
        stopTracingAndHide()
        overlay.destroy()
    }

    fun onScreenOrLockChanged(isInteractive: Boolean, isLocked: Boolean) {
        if (!started) return
        val changed = (interactive != isInteractive) || (locked != isLocked)
        interactive = isInteractive
        locked = isLocked
        if (changed) {
            syncRuntimeState(nudge = isInteractive && !isLocked)
        }
    }

    fun onConfigChanged() {
        if (!started) return
        applyAnchorParams(prefsState.anchor)
        overlay.relayout()
    }

    private fun syncRuntimeState(nudge: Boolean = false) {
        val shouldTrace = started && prefsState.enabled && interactive && !locked
        if (!shouldTrace) {
            stopTracingAndHide()
            return
        }
        if (!tracing) {
            tracing = true
            HardwareTouchpadTraceWatcher.start { line ->
                main.post { if (started && tracing) onTraceLine(line) }
            }
        } else if (nudge) {
            HardwareTouchpadTraceWatcher.nudgeReconnect()
        }
        applyAnchorParams(prefsState.anchor)
        refreshSnapshotAndWindow()
    }

    private fun stopTracingAndHide() {
        if (tracing) {
            tracing = false
            HardwareTouchpadTraceWatcher.stop()
        }
        engine.clear()
        snapshotState = VisualizerSnapshot(geometry = engine.currentGeometry())
        overlay.hide()
    }

    private fun onTraceLine(line: String) {
        val event = TouchpadTraceParser.parseLine(line, engine.currentGeometry()) ?: return
        engine.onEvent(event, SystemClock.uptimeMillis())
        refreshSnapshotAndWindow()
    }

    private fun refreshSnapshotAndWindow() {
        val snap = engine.snapshot(prefsState, SystemClock.uptimeMillis())
        snapshotState = snap
        frameTrigger++
        if (!snap.windowVisible) {
            overlay.hide()
            return
        }
        applyAnchorParams(prefsState.anchor)
        if (!overlay.shown) {
            overlay.show {
                TouchpadVisualizerCard(
                    prefs = prefsState,
                    snapshot = snapshotState,
                    trigger = frameTrigger,
                    onTick = {
                        val next = engine.snapshot(prefsState, SystemClock.uptimeMillis())
                        snapshotState = next
                        if (!next.windowVisible) {
                            overlay.hide()
                        }
                        next.needsTick
                    },
                )
            }
        } else {
            overlay.relayout()
        }
    }

    private fun applyAnchorParams(anchor: TouchpadVisualizerChoices.Anchor) {
        val density = context.resources.displayMetrics.density
        val marginH = (16f * density).roundToInt()
        val marginV = (16f * density).roundToInt()

        val insets = runCatching {
            wm?.currentWindowMetrics?.windowInsets?.getInsetsIgnoringVisibility(
                WindowInsets.Type.navigationBars() or WindowInsets.Type.statusBars(),
            )
        }.getOrNull()
        val bottomInset = insets?.bottom ?: 0
        val topInset = insets?.top ?: 0

        val params = overlay.params
        when (anchor) {
            TouchpadVisualizerChoices.Anchor.BOTTOM_RIGHT -> {
                params.gravity = Gravity.BOTTOM or Gravity.END
                params.x = marginH
                params.y = bottomInset + marginV
            }
            TouchpadVisualizerChoices.Anchor.BOTTOM_CENTER -> {
                params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                params.x = 0
                params.y = bottomInset + marginV
            }
            TouchpadVisualizerChoices.Anchor.BOTTOM_LEFT -> {
                params.gravity = Gravity.BOTTOM or Gravity.START
                params.x = marginH
                params.y = bottomInset + marginV
            }
            TouchpadVisualizerChoices.Anchor.TOP_RIGHT -> {
                params.gravity = Gravity.TOP or Gravity.END
                params.x = marginH
                params.y = topInset + marginV
            }
        }
    }
}

private val SLOT_COLORS = listOf(
    Color(0xFF14B8A6), // Teal
    Color(0xFF38BDF8), // Sky
    Color(0xFFF59E0B), // Amber
    Color(0xFFA855F7), // Violet
    Color(0xFFFB7185), // Rose
)
private val PALM_COLOR = Color(0xFFEF4444)

@Composable
private fun TouchpadVisualizerCard(
    prefs: TouchpadVisualizerChoices.State,
    snapshot: VisualizerSnapshot,
    trigger: Int,
    onTick: () -> Boolean,
) {
    LaunchedEffect(trigger, snapshot.needsTick) {
        if (!snapshot.needsTick) return@LaunchedEffect
        while (true) {
            var keepGoing = false
            withFrameNanos {
                keepGoing = onTick()
            }
            if (!keepGoing) break
        }
    }

    if (!snapshot.windowVisible) return

    val dark = isSystemInDarkTheme()
    val palette = if (dark) Palette.Dark else Palette.Light
    val userOpacity = (prefs.opacityPct.coerceIn(30, 100) / 100f)
    val standbyFactor = if (snapshot.idleStandby) 0.45f else 1f
    val effectiveAlpha = (snapshot.cardAlpha * standbyFactor).coerceIn(0f, 1f)

    val cardBg = (if (dark) Color(0xFF12161A) else Color(0xFFF7FAF9)).copy(alpha = 0.88f * userOpacity)
    val innerBg = (if (dark) Color(0xFF1B2128) else Color(0xFFE9F0EE)).copy(alpha = 0.65f * userOpacity)
    val borderColor = if (snapshot.buttonPressed) {
        palette.accent.copy(alpha = 0.92f)
    } else if (dark) {
        Color.White.copy(alpha = 0.16f * userOpacity)
    } else {
        Color.Black.copy(alpha = 0.12f * userOpacity)
    }
    val borderWidth = if (snapshot.buttonPressed) 2.dp else 1.dp

    val canvasWidthDp = prefs.sizePreset.widthDp.dp
    val canvasHeightDp = (prefs.sizePreset.widthDp.toFloat() / snapshot.geometry.aspectRatio()).dp
    val actionLabel = localizedActionLabel(snapshot.actionKind, snapshot.actionName)
    val suppressLabel = localizedSuppressLabel(snapshot.suppressReason)
    val fingerCount = snapshot.contacts.size

    Column(
        modifier = Modifier
            .graphicsLayer { alpha = effectiveAlpha }
            .clip(RoundedCornerShape(18.dp))
            .background(cardBg)
            .border(borderWidth, borderColor, RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .width(canvasWidthDp),
    ) {
        // Header strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (fingerCount > 0) palette.accent.copy(alpha = if (dark) 0.28f else 0.18f)
                        else palette.sunk.copy(alpha = 0.65f),
                    )
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text(
                    text = "${fingerCount}F",
                    color = if (fingerCount > 0) palette.accent else palette.ink3,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = androidx.compose.ui.text.TextStyle.Default.tabular,
                    maxLines = 1,
                )
            }

            if (prefs.debugOverlay) {
                Text(
                    text = snapshot.engineState,
                    color = palette.ink2,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (snapshot.suppressAlpha > 0f && suppressLabel.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .graphicsLayer { alpha = snapshot.suppressAlpha }
                            .clip(RoundedCornerShape(6.dp))
                            .background(PALM_COLOR.copy(alpha = 0.22f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = suppressLabel,
                            color = PALM_COLOR,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    }
                } else if (snapshot.pinchMm >= 0.5f) {
                    Text(
                        text = String.format(Locale.US, "⊕%.1fmm", snapshot.pinchMm),
                        color = palette.ink3,
                        fontSize = 9.sp,
                        style = androidx.compose.ui.text.TextStyle.Default.tabular,
                        maxLines = 1,
                    )
                } else if (snapshot.moveMm >= 0.5f) {
                    Text(
                        text = String.format(Locale.US, "Δ%.1fmm", snapshot.moveMm),
                        color = palette.ink3,
                        fontSize = 9.sp,
                        style = androidx.compose.ui.text.TextStyle.Default.tabular,
                        maxLines = 1,
                    )
                }
            } else {
                when {
                    snapshot.actionAlpha > 0f && actionLabel.isNotEmpty() -> {
                        Text(
                            text = actionLabel,
                            color = palette.ink,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer { alpha = snapshot.actionAlpha },
                        )
                    }
                    snapshot.geometry.passthrough -> {
                        Text(
                            text = stringResource(R.string.hardware_viz_badge_passthrough),
                            color = palette.ink3,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    else -> {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // Proportional touchpad surface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(canvasHeightDp)
                .clip(RoundedCornerShape(12.dp))
                .background(innerBg),
        ) {
            TouchpadSurfaceCanvas(
                snapshot = snapshot,
                debugOverlay = prefs.debugOverlay,
                dark = dark,
                accentColor = palette.accent,
                inkColor = palette.ink3,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(canvasHeightDp),
            )

            if (prefs.debugOverlay && snapshot.actionAlpha > 0f && actionLabel.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .graphicsLayer { alpha = snapshot.actionAlpha }
                        .clip(RoundedCornerShape(999.dp))
                        .background((if (dark) Color(0xFF0E1115) else Color.White).copy(alpha = 0.85f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = actionLabel,
                        color = palette.ink,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }

            if (prefs.debugOverlay && (snapshot.geometry.navSuppressed || snapshot.geometry.remoteActive || snapshot.geometry.passthrough)) {
                val flags = buildList {
                    if (snapshot.geometry.passthrough) add("PASS")
                    if (snapshot.geometry.remoteActive) add("REMOTE")
                    if (snapshot.geometry.navSuppressed) add("NAV_GUARD")
                }.joinToString(" · ")
                Text(
                    text = flags,
                    color = palette.ink3.copy(alpha = 0.8f),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun TouchpadSurfaceCanvas(
    snapshot: VisualizerSnapshot,
    debugOverlay: Boolean,
    dark: Boolean,
    accentColor: Color,
    inkColor: Color,
    modifier: Modifier = Modifier,
) {
    val labelPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            isAntiAlias = true
            isFakeBoldText = true
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val geo = snapshot.geometry

        // Physical click tint across the surface
        if (snapshot.buttonPressed) {
            drawRoundRect(
                color = accentColor.copy(alpha = if (dark) 0.14f else 0.10f),
                cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx()),
            )
        }

        // Optional debug overlays: center crosshair + palm / remote edge guard zones
        if (debugOverlay) {
            val gridColor = inkColor.copy(alpha = 0.16f)
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            drawLine(gridColor, Offset(w / 2f, 0f), Offset(w / 2f, h), strokeWidth = 1f, pathEffect = dash)
            drawLine(gridColor, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = 1f, pathEffect = dash)

            val palmX = w * geo.palmEdgeFracX()
            if (palmX > 1f) {
                val edgeFill = Color(0xFFF59E0B).copy(alpha = 0.12f)
                val edgeStroke = Color(0xFFF59E0B).copy(alpha = 0.45f)
                drawRect(edgeFill, Offset(0f, 0f), Size(palmX, h))
                drawRect(edgeFill, Offset(w - palmX, 0f), Size(palmX, h))
                drawLine(edgeStroke, Offset(palmX, 0f), Offset(palmX, h), strokeWidth = 1.2f, pathEffect = dash)
                drawLine(edgeStroke, Offset(w - palmX, 0f), Offset(w - palmX, h), strokeWidth = 1.2f, pathEffect = dash)
            }

            val remX = w * geo.remoteEdgeFracX()
            val remY = h * geo.remoteEdgeFracY()
            if (remX > 1f || remY > 1f) {
                val remColor = Color(0xFFFB7185).copy(alpha = 0.55f)
                drawRect(
                    color = remColor,
                    topLeft = Offset(remX, remY),
                    size = Size((w - remX * 2f).coerceAtLeast(1f), (h - remY * 2f).coerceAtLeast(1f)),
                    style = Stroke(width = 1.5f, pathEffect = dash),
                )
            }
        }

        // Smart comet tails (450ms moving window, retained cleanly during post-lift linger/fade)
        val nowMs = snapshot.frameNowMs
        val tailWindow = TouchpadVisualizerEngine.TRAIL_WINDOW_MS.toFloat()
        for (trail in snapshot.trails) {
            val pts = trail.points
            if (pts.size < 2) continue
            val baseColor = if (trail.isPalm) PALM_COLOR else SLOT_COLORS[trail.slot % SLOT_COLORS.size]
            val liftFade = if (trail.active) {
                1f
            } else {
                val after = nowMs - trail.liftedAtMs
                when {
                    after < TouchpadVisualizerEngine.LINGER_MS -> 1f
                    after < TouchpadVisualizerEngine.LINGER_MS + TouchpadVisualizerEngine.FADE_OUT_MS -> {
                        1f - ((after - TouchpadVisualizerEngine.LINGER_MS).toFloat() / TouchpadVisualizerEngine.FADE_OUT_MS.toFloat())
                    }
                    else -> 0f
                }
            }.coerceIn(0f, 1f)
            if (liftFade <= 0.01f) continue

            val refMs = if (trail.active) nowMs else pts.last().tMs
            for (i in 1 until pts.size) {
                val p0 = pts[i - 1]
                val p1 = pts[i]
                val age = (refMs - p1.tMs).coerceAtLeast(0L).toFloat()
                val life = (1f - age / tailWindow).coerceIn(0f, 1f)
                val segAlpha = (0.08f + 0.78f * life) * liftFade
                val strokePx = (2.dp.toPx() + 4.dp.toPx() * life)
                drawLine(
                    color = baseColor.copy(alpha = segAlpha),
                    start = Offset(p0.nx * w, p0.ny * h),
                    end = Offset(p1.nx * w, p1.ny * h),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
            }
        }

        // Active contact dots with radial glow and pressure/major breathing
        val palmDash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f), 0f)
        for (c in snapshot.contacts) {
            val center = Offset(c.nx * w, c.ny * h)
            val color = if (c.isPalm) PALM_COLOR else SLOT_COLORS[c.slot % SLOT_COLORS.size]
            val pressureBoost = ((c.pressure.coerceIn(0, 250) / 250f) * 3.dp.toPx())
            val majorBoost = ((c.major.coerceIn(0, 120) / 120f) * 2.dp.toPx())
            val coreR = (6.5.dp.toPx() + pressureBoost + majorBoost).coerceIn(6.5.dp.toPx(), 12.dp.toPx())

            // Soft outer glow
            drawCircle(
                color = color.copy(alpha = 0.25f),
                radius = coreR * 1.65f,
                center = center,
            )
            // Core dot
            drawCircle(
                color = color.copy(alpha = 0.92f),
                radius = coreR,
                center = center,
            )
            // Rim
            drawCircle(
                color = if (c.isPalm) Color.White else Color.White.copy(alpha = 0.85f),
                radius = coreR,
                center = center,
                style = Stroke(
                    width = 1.5.dp.toPx(),
                    pathEffect = if (c.isPalm) palmDash else null,
                ),
            )
            if (debugOverlay) {
                labelPaint.textSize = coreR * 1.15f
                val fm = labelPaint.fontMetrics
                val textY = center.y - (fm.ascent + fm.descent) / 2f
                drawContext.canvas.nativeCanvas.drawText((c.slot + 1).toString(), center.x, textY, labelPaint)
            }
        }
    }
}

@Composable
private fun localizedActionLabel(kind: String, action: String): String {
    if (kind == "drag3" || action == "drag") {
        return stringResource(R.string.hardware_viz_act_drag3)
    }
    val actionText = when (action) {
        "prev_desk" -> stringResource(R.string.hardware_act_prev_desk)
        "next_desk" -> stringResource(R.string.hardware_act_next_desk)
        "overview" -> stringResource(R.string.hardware_act_overview)
        "show_desktop" -> stringResource(R.string.hardware_act_show_desktop)
        "home" -> stringResource(R.string.hardware_act_home)
        "all_apps" -> stringResource(R.string.hardware_act_all_apps)
        "notifications" -> stringResource(R.string.hardware_act_notifications)
        "quick_settings" -> stringResource(R.string.hardware_act_quick_settings)
        "back" -> stringResource(R.string.hardware_act_back)
        "forward" -> stringResource(R.string.hardware_act_forward)
        "prev_tab" -> stringResource(R.string.hardware_act_prev_tab)
        "next_tab" -> stringResource(R.string.hardware_act_next_tab)
        "snap_left" -> stringResource(R.string.hardware_act_snap_left)
        "snap_right" -> stringResource(R.string.hardware_act_snap_right)
        "maximize" -> stringResource(R.string.hardware_act_maximize)
        "minimize" -> stringResource(R.string.hardware_act_minimize)
        "move_win_prev_desk" -> stringResource(R.string.hardware_act_move_prev_desk)
        "move_win_next_desk" -> stringResource(R.string.hardware_act_move_next_desk)
        "screenshot" -> stringResource(R.string.hardware_act_screenshot)
        "lock_screen" -> stringResource(R.string.hardware_act_lock_screen)
        "middle_click" -> stringResource(R.string.hardware_act_middle_click)
        "toggle_fullscreen" -> stringResource(R.string.hardware_act_toggle_fullscreen)
        else -> action
    }
    val prefix = when (kind) {
        "tiptap" -> stringResource(R.string.hardware_viz_kind_tiptap)
        "tap3" -> stringResource(R.string.hardware_viz_kind_tap3)
        "tap4" -> stringResource(R.string.hardware_viz_kind_tap4)
        "swipe3" -> stringResource(R.string.hardware_viz_kind_swipe3)
        "swipe4" -> stringResource(R.string.hardware_viz_kind_swipe4)
        "swipe5" -> stringResource(R.string.hardware_viz_kind_swipe5)
        "pinch_in" -> stringResource(R.string.hardware_viz_kind_pinch_in)
        "pinch_out" -> stringResource(R.string.hardware_viz_kind_pinch_out)
        "switcher" -> stringResource(R.string.hardware_viz_kind_switcher)
        else -> ""
    }
    return when {
        prefix.isEmpty() -> actionText
        actionText.isEmpty() -> prefix
        else -> "$prefix · $actionText"
    }
}

@Composable
private fun localizedSuppressLabel(reason: String): String = when (reason) {
    "dwt" -> stringResource(R.string.hardware_viz_sup_dwt)
    "edge" -> stringResource(R.string.hardware_viz_sup_edge)
    "palm" -> stringResource(R.string.hardware_viz_sup_palm)
    "nav" -> stringResource(R.string.hardware_viz_sup_nav)
    else -> ""
}
