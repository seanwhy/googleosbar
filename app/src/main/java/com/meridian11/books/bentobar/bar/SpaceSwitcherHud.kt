package com.meridian11.books.bentobar.bar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.view.Gravity
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.hardware.HardwareSwitcherWatcher
import com.meridian11.books.bentobar.hardware.SpaceSwitcherLabels
import com.meridian11.books.bentobar.hardware.SpaceSwitcherReducer
import com.meridian11.books.bentobar.hardware.SwitcherEvent
import com.meridian11.books.bentobar.hardware.SwitcherHudState
import com.meridian11.books.bentobar.hardware.SwitcherItem
import com.meridian11.books.bentobar.hardware.SwitcherItemKind
import com.meridian11.books.bentobar.hardware.SwitcherMode
import com.meridian11.books.bentobar.ui.Palette
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Alt+Tab-style centered floating glass switcher driven by `gb_touchpad_ctl watch`.
 * Non-focusable, non-touchable overlay so it never steals focus or interrupts gestures.
 */
class SpaceSwitcherHud(
    private val context: Context,
    private val main: Handler,
) {
    private val overlay = Overlay(context, "BentoBar switcher", focusable = false, touchable = false).apply {
        val density = context.resources.displayMetrics.density
        params.gravity = Gravity.CENTER
        params.x = 0
        params.y = (-16f * density).roundToInt()
    }

    private val hudState = mutableStateOf(SwitcherHudState())
    private val cardVisible = mutableStateOf(false)
    private var started = false

    private val iconCache = object : LinkedHashMap<String, ImageBitmap>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>?) = size > MAX_ICONS
    }
    private val labelCache = HashMap<String, String>()

    private val commitDismiss = Runnable { beginFadeOut() }
    private val holdSafetyTimeout = Runnable { beginFadeOut() }
    private val removeWindow = Runnable {
        if (!cardVisible.value) {
            overlay.hide()
        }
    }

    fun start() {
        if (started) return
        started = true
        HardwareSwitcherWatcher.start { ev ->
            main.post { if (started) onEvent(ev) }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        HardwareSwitcherWatcher.stop()
        dismiss(now = true)
        overlay.destroy()
    }

    fun nudgeReconnect() {
        if (started) HardwareSwitcherWatcher.nudgeReconnect()
    }

    fun dismiss(now: Boolean = false) {
        main.removeCallbacks(commitDismiss)
        main.removeCallbacks(holdSafetyTimeout)
        if (now) {
            main.removeCallbacks(removeWindow)
            cardVisible.value = false
            hudState.value = hudState.value.copy(visible = false, holding = false)
            overlay.hide()
        } else {
            beginFadeOut()
        }
    }

    private fun onEvent(event: SwitcherEvent) {
        val next = SpaceSwitcherReducer.reduce(hudState.value, event)
        if (next === hudState.value) return
        hudState.value = next

        main.removeCallbacks(commitDismiss)
        main.removeCallbacks(holdSafetyTimeout)
        main.removeCallbacks(removeWindow)

        if (!next.visible || next.items.isEmpty()) {
            beginFadeOut()
            return
        }

        if (!overlay.shown) {
            overlay.show {
                SpaceSwitcherCard(
                    state = hudState.value,
                    shown = cardVisible.value,
                    iconFor = ::loadIcon,
                    labelFor = ::loadLabel,
                )
            }
        }
        cardVisible.value = true

        if (next.holding) {
            main.postDelayed(holdSafetyTimeout, HOLD_SAFETY_MS)
        } else if (next.lingerMs > 0L) {
            main.postDelayed(commitDismiss, next.lingerMs)
        } else {
            beginFadeOut()
        }
    }

    private fun beginFadeOut() {
        main.removeCallbacks(commitDismiss)
        main.removeCallbacks(holdSafetyTimeout)
        cardVisible.value = false
        hudState.value = hudState.value.copy(visible = false, holding = false)
        main.removeCallbacks(removeWindow)
        main.postDelayed(removeWindow, FADE_OUT_REMOVE_MS)
    }

    private fun loadIcon(pkg: String): ImageBitmap? {
        if (pkg.isEmpty()) return null
        synchronized(iconCache) {
            iconCache[pkg]?.let { return it }
        }
        val bmp = runCatching {
            val d = context.packageManager.getApplicationIcon(pkg)
            val b = Bitmap.createBitmap(ICON_PX, ICON_PX, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, ICON_PX, ICON_PX)
            d.draw(Canvas(b))
            b.asImageBitmap()
        }.getOrNull() ?: return null
        synchronized(iconCache) {
            iconCache[pkg] = bmp
        }
        return bmp
    }

    private fun loadLabel(pkg: String): String {
        if (pkg.isEmpty()) return ""
        synchronized(labelCache) {
            labelCache[pkg]?.let { return it }
        }
        val name = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrElse {
            pkg.substringAfterLast('.')
        }
        synchronized(labelCache) {
            labelCache[pkg] = name
        }
        return name
    }

    companion object {
        private const val MAX_ICONS = 64
        private const val ICON_PX = 128
        private const val HOLD_SAFETY_MS = 15_000L
        private const val FADE_OUT_REMOVE_MS = 200L
    }
}

private val TILE_WIDTH = 92.dp
private val TILE_GAP = 8.dp
private val TILE_STRIDE = 100.dp

@Composable
private fun SpaceSwitcherCard(
    state: SwitcherHudState,
    shown: Boolean,
    iconFor: (String) -> ImageBitmap?,
    labelFor: (String) -> String,
) {
    if (state.items.isEmpty()) return
    val dark = isSystemInDarkTheme()
    val palette = if (dark) Palette.Dark else Palette.Light
    val glassBg = if (dark) Color(0xEB15181C) else Color(0xF2F7FAF9)
    val rimColor = if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.10f)
    val highlightBg = palette.accent.copy(alpha = if (dark) 0.24f else 0.18f)
    val highlightRim = palette.accent.copy(alpha = if (dark) 0.85f else 0.72f)
    val mutedInk = palette.ink3

    val cardAlpha by animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(durationMillis = if (shown) 125 else 155),
        label = "sw_alpha",
    )
    val cardScale by animateFloatAsState(
        targetValue = if (shown) 1f else 0.94f,
        animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        label = "sw_scale",
    )

    var bumpTargetDp by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.bumpNonce) {
        if (state.bumpNonce > 0 && state.bumpDir != 0) {
            bumpTargetDp = state.bumpDir * 10f
            delay(85L)
            bumpTargetDp = 0f
        }
    }
    val bumpOffset by animateDpAsState(
        targetValue = bumpTargetDp.dp,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium),
        label = "sw_bump",
    )

    val deskFmt = stringResource(R.string.hardware_switcher_desk_fmt)
    val baseTitles = remember(state.items, deskFmt) {
        state.items.map { item ->
            when (item.kind) {
                SwitcherItemKind.DESK -> String.format(deskFmt, item.label.ifEmpty { item.id.toString() })
                SwitcherItemKind.FS, SwitcherItemKind.WIN -> labelFor(item.pkg).ifEmpty { item.label.ifEmpty { item.pkg } }
            }
        }
    }
    val displayTitles = remember(state.items, baseTitles) {
        SpaceSwitcherLabels.disambiguateLabels(state.items, baseTitles)
    }
    val safeSelected = state.selectedIndex.coerceIn(0, state.items.lastIndex)
    val (prevIdx, nextIdx) = SpaceSwitcherLabels.neighborIndices(safeSelected, state.items.size, state.wrap)

    val highlightX by animateDpAsState(
        targetValue = TILE_STRIDE * safeSelected,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 540f),
        label = "sw_highlight",
    )

    val scrollState = rememberScrollState()
    val density = LocalDensity.current
    LaunchedEffect(safeSelected, state.items.size) {
        val stridePx = with(density) { TILE_STRIDE.toPx() }
        val viewportPx = scrollState.viewportSize.takeIf { it > 0 }?.toFloat() ?: return@LaunchedEffect
        val targetCenter = safeSelected * stridePx + with(density) { (TILE_WIDTH / 2).toPx() }
        val desired = (targetCenter - viewportPx / 2f).roundToInt().coerceIn(0, scrollState.maxValue)
        scrollState.animateScrollTo(desired, animationSpec = spring(dampingRatio = 0.85f, stiffness = 420f))
    }

    val badgeFs = stringResource(R.string.hardware_switcher_badge_fs)
    val deskCountFmt = stringResource(R.string.hardware_switcher_desk_count_fmt)

    Box(
        modifier = Modifier
            .padding(20.dp)
            .graphicsLayer {
                alpha = cardAlpha
                scaleX = cardScale
                scaleY = cardScale
                translationX = with(density) { bumpOffset.toPx() }
            }
            .shadow(elevation = 18.dp, shape = RoundedCornerShape(24.dp), clip = false)
            .clip(RoundedCornerShape(24.dp))
            .background(glassBg)
            .border(1.dp, rimColor, RoundedCornerShape(24.dp))
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .widthIn(min = 320.dp, max = 920.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Header row: mode pill + counter + rhythm hint
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.accent.copy(alpha = if (dark) 0.22f else 0.14f))
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = stringResource(
                                if (state.mode == SwitcherMode.SPACE) R.string.hardware_switcher_mode_space
                                else R.string.hardware_switcher_mode_win,
                            ),
                            color = palette.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                    Text(
                        text = "${safeSelected + 1} / ${state.items.size}",
                        color = mutedInk,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.width(20.dp))
                Text(
                    text = stringResource(
                        if (state.holding) R.string.hardware_switcher_hint_hold
                        else R.string.hardware_switcher_hint_switched,
                    ),
                    color = mutedInk,
                    fontSize = 11.sp,
                    maxLines = 1,
                )
            }

            Spacer(Modifier.height(14.dp))

            // Icon strip with sliding selection capsule
            Box(
                modifier = Modifier.horizontalScroll(scrollState),
            ) {
                Box {
                    // Sliding highlight behind tiles
                    Box(
                        modifier = Modifier
                            .offset(x = highlightX)
                            .size(width = TILE_WIDTH, height = 92.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(highlightBg)
                            .border(1.5.dp, highlightRim, RoundedCornerShape(16.dp)),
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        state.items.forEachIndexed { idx, item ->
                            val selected = idx == safeSelected
                            val title = displayTitles.getOrElse(idx) { "" }
                            SwitcherTile(
                                item = item,
                                title = title,
                                selected = selected,
                                dark = dark,
                                palette = palette,
                                badgeFs = badgeFs,
                                deskCountFmt = deskCountFmt,
                                iconFor = iconFor,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Bottom preview bar: ← prev | Current | next →
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(min = 280.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = prevIdx?.let { "← ${displayTitles[it]}" } ?: "",
                    color = mutedInk,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Start,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = displayTitles.getOrElse(safeSelected) { "" },
                    color = palette.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 260.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = nextIdx?.let { "${displayTitles[it]} →" } ?: "",
                    color = mutedInk,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

@Composable
private fun SwitcherTile(
    item: SwitcherItem,
    title: String,
    selected: Boolean,
    dark: Boolean,
    palette: Palette,
    badgeFs: String,
    deskCountFmt: String,
    iconFor: (String) -> ImageBitmap?,
) {
    val iconScale by animateFloatAsState(
        targetValue = if (selected) 1.12f else 1.0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 500f),
        label = "sw_icon_scale",
    )
    val iconBmp = remember(item.pkg) { iconFor(item.pkg) }

    Column(
        modifier = Modifier
            .size(width = TILE_WIDTH, height = 92.dp)
            .padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(50.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
            contentAlignment = Alignment.Center,
        ) {
            when (item.kind) {
                SwitcherItemKind.DESK -> {
                    val frameBg = if (dark) Color(0xFF282D34) else Color(0xFFE3ECEA)
                    val frameBorder = if (selected) palette.accent else palette.edge.copy(alpha = 0.55f)
                    Box(
                        modifier = Modifier
                            .size(width = 48.dp, height = 38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(frameBg)
                            .border(1.5.dp, frameBorder, RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = item.label.ifEmpty { "D" },
                                color = if (selected) palette.accent else palette.ink,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                            if (item.count > 0) {
                                Text(
                                    text = String.format(deskCountFmt, item.count),
                                    color = palette.ink3,
                                    fontSize = 8.sp,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (iconBmp != null) {
                        Image(
                            bitmap = iconBmp,
                            contentDescription = null,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(18.dp)
                                .clip(RoundedCornerShape(5.dp)),
                        )
                    }
                }
                SwitcherItemKind.FS, SwitcherItemKind.WIN -> {
                    if (iconBmp != null) {
                        Image(
                            bitmap = iconBmp,
                            contentDescription = title,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.sunk),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = title.take(1).uppercase(),
                                color = palette.ink,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (item.kind == SwitcherItemKind.FS) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(palette.primary)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                        ) {
                            Text(
                                text = badgeFs,
                                color = palette.onPrimary,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = title,
            color = if (selected) palette.ink else palette.ink2,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
