package com.meridian11.books.bentobar.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon

/** Resolved spatial layout for the currently open popup. Defaults to a compact single-column card. */
val LocalPopupLayout = staticCompositionLocalOf { PopupLayout.Default }

/** Semantic visual tone for badges and inline banners inside glass popups. */
enum class PopupTone { NEUTRAL, ACTIVE, WARN, ERROR }

/**
 * Standardized 4-slot layout scaffold for M/L-tier popups sitting on Booklight frosted glass:
 * Header (icon, title, subtitle, badge, trailing actions, optional 2-view tab switcher),
 * optional Banner (active session / permission / alert), Body (grid or split workspace),
 * and optional compact Footer action bar.
 *
 * Uses [DropColumn] with only 3–4 coarse direct children so `MenuWindow`'s reveal animation
 * stays synchronized with far fewer graphics layers than per-row entrance choreography.
 */
@Composable
fun MenuScaffold(
    icon: String,
    title: String,
    subtitle: String? = null,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    badge: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    tabs: List<String>? = null,
    selectedTab: Int = 0,
    onSelectTab: ((Int) -> Unit)? = null,
    banner: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
    body: @Composable ColumnScope.(PopupLayout) -> Unit,
) {
    val layout = LocalPopupLayout.current
    DropColumn(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
        // Block 0: Pinned Header (+ optional compact tab switcher)
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = if (tabs != null) 8.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    SymIcon(
                        icon,
                        size = 19.sp,
                        filled = true,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (badge != null) badge()
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = subtitleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (trailing != null) {
                    Spacer(Modifier.width(6.dp))
                    trailing()
                }
            }
            if (!tabs.isNullOrEmpty() && onSelectTab != null) {
                ModePillRow(
                    labels = tabs,
                    selected = selectedTab,
                    onSelect = onSelectTab,
                    modifier = Modifier.padding(bottom = 10.dp),
                )
            }
        }

        // Block 1 (optional): Status / session / permission banner
        if (banner != null) {
            Box(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                banner()
            }
        }

        // Block 2: Adaptive Bento body
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            body(layout)
        }

        // Block 3 (optional): Compact horizontal footer bar
        if (footer != null) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                val dark = isSystemInDarkTheme()
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.14f else 0.10f)),
                )
                Spacer(Modifier.height(6.dp))
                footer()
            }
        }
    }
}

/**
 * Responsive 2-column split workspace. Collapses to a single vertical column when
 * `LocalPopupLayout.current.collapsed` or `columns < 2` (narrow display or `>= 1.5x` font scale).
 */
@Composable
fun BentoSplitPane(
    leftWeight: Float = 1f,
    rightWeight: Float = 1f,
    gap: Dp = 10.dp,
    left: @Composable ColumnScope.() -> Unit,
    right: @Composable ColumnScope.() -> Unit,
) {
    val layout = LocalPopupLayout.current
    if (layout.columns >= 2 && !layout.collapsed) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.Top,
        ) {
            Column(
                modifier = Modifier.weight(leftWeight),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = left,
            )
            Column(
                modifier = Modifier.weight(rightWeight),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = right,
            )
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            left()
            right()
        }
    }
}

/** Responsive 2-item row that stacks vertically when the popup collapses to 1 column. */
@Composable
fun BentoGridRow(
    gap: Dp = 8.dp,
    first: @Composable () -> Unit,
    second: @Composable () -> Unit,
) {
    val layout = LocalPopupLayout.current
    if (layout.columns >= 2 && !layout.collapsed) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.Top,
        ) {
            Box(Modifier.weight(1f)) { first() }
            Box(Modifier.weight(1f)) { second() }
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            first()
            second()
        }
    }
}

/**
 * Standardized tonal glass micro-container replacing ad-hoc divider walls and opaque stickers.
 */
@Composable
fun BentoGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 11.dp, vertical = 9.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    val fill = scheme.onSurface.copy(alpha = if (dark) 0.07f else 0.055f)
    val stroke = scheme.onSurface.copy(alpha = if (dark) 0.12f else 0.08f)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(fill)
            .border(0.5.dp, stroke, shape)
            .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (title != null || trailing != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    if (title != null) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (trailing != null) trailing()
            }
        }
        content()
    }
}

/** Compact pill badge for status labels inside headers or group headings. */
@Composable
fun StatusBadge(
    text: String,
    tone: PopupTone = PopupTone.NEUTRAL,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (tone) {
        PopupTone.ACTIVE -> scheme.primaryContainer to scheme.onPrimaryContainer
        PopupTone.WARN -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        PopupTone.ERROR -> scheme.errorContainer to scheme.onErrorContainer
        PopupTone.NEUTRAL -> scheme.surfaceContainerHighest to scheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** High-contrast banner for active sessions, missing permissions, or alerts inside `MenuScaffold`. */
@Composable
fun InlineBanner(
    title: String,
    subtitle: String? = null,
    tone: PopupTone = PopupTone.ACTIVE,
    icon: String? = null,
    action: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (tone) {
        PopupTone.ACTIVE -> scheme.primaryContainer to scheme.onPrimaryContainer
        PopupTone.WARN -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        PopupTone.ERROR -> scheme.errorContainer to scheme.onErrorContainer
        PopupTone.NEUTRAL -> scheme.surfaceContainerHigh to scheme.onSurface
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (icon != null) {
            SymIcon(icon, size = 18.sp, color = fg)
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = fg.copy(alpha = 0.86f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (action != null) action()
    }
}

/** Compact KPI metric tile with tabular numerals and optional meter bar. */
@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    meterFraction: Float? = null,
    meterColor: Color = MaterialTheme.colorScheme.primary,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!sub.isNullOrBlank()) {
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (meterFraction != null) {
            Spacer(Modifier.height(2.dp))
            Meter(meterFraction, meterColor)
        }
    }
}

/**
 * Control Center style toggle/action tile with icon, title, optional subtitle, and active fill.
 */
@Composable
fun ToggleTile(
    icon: String,
    title: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        !enabled -> scheme.surfaceContainerHigh.copy(alpha = 0.5f)
        checked && hovered -> scheme.primaryContainer.copy(alpha = 0.9f)
        checked -> scheme.primaryContainer
        hovered || focused -> scheme.surfaceContainerHighest
        else -> scheme.surfaceContainerHigh
    }
    val fg = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.38f)
        checked -> scheme.onPrimaryContainer
        else -> scheme.onSurface
    }
    val subFg = when {
        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.38f)
        checked -> scheme.onPrimaryContainer.copy(alpha = 0.82f)
        else -> scheme.onSurfaceVariant
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .popupFocusRing(focused, shape)
            .clip(shape)
            .background(bg)
            .hoverable(source, enabled = enabled)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Switch,
                onValueChange = { onClick() },
            )
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(icon, size = 16.sp, filled = checked, color = fg)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(lineHeight = 15.sp),
                fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = subFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Compact action tile (non-toggle) matching [ToggleTile] visual weight for quick ops in Control Center.
 */
@Composable
fun QuickActionTile(
    icon: String,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        !enabled -> scheme.surfaceContainerHigh.copy(alpha = 0.5f)
        hovered || focused -> scheme.surfaceContainerHighest
        else -> scheme.surfaceContainerHigh
    }
    val fg = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.38f)
    val subFg = if (enabled) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.38f)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .popupFocusRing(focused, shape)
            .clip(shape)
            .background(bg)
            .hoverable(source, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SymIcon(icon, size = 16.sp, color = fg)
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(lineHeight = 15.sp),
                fontWeight = FontWeight.Medium,
                color = fg,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = subFg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Compact single-line segmented pill selector replacing multi-row radio `MenuEntry` stacks.
 */
@Composable
fun ModePillRow(
    labels: List<String>,
    selected: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSelect: (Int) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val trackShape = RoundedCornerShape(10.dp)
    val pillShape = RoundedCornerShape(8.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(trackShape)
            .background(scheme.surfaceContainerHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        labels.forEachIndexed { i, label ->
            val chosen = i == selected
            val source = remember { MutableInteractionSource() }
            val hovered by source.collectIsHoveredAsState()
            val focused by source.collectIsFocusedAsState()
            val bg = when {
                !enabled && chosen -> scheme.primaryContainer.copy(alpha = 0.45f)
                chosen -> scheme.primaryContainer
                hovered || focused -> scheme.surfaceContainerHighest
                else -> Color.Transparent
            }
            val fg = when {
                !enabled -> scheme.onSurface.copy(alpha = 0.38f)
                chosen -> scheme.onPrimaryContainer
                else -> scheme.onSurfaceVariant
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 28.dp)
                    .popupFocusRing(focused, pillShape)
                    .clip(pillShape)
                    .background(bg)
                    .hoverable(source, enabled = enabled)
                    .selectable(
                        selected = chosen,
                        enabled = enabled,
                        interactionSource = source,
                        indication = null,
                        role = Role.RadioButton,
                        onClick = { onSelect(i) },
                    )
                    .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Dense key/value line with optional monospace value and optional tap-to-copy click handler. */
@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    monospace: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val shape = RoundedCornerShape(8.dp)
    val rowMod = if (onClick != null) {
        modifier
            .fillMaxWidth()
            .popupFocusRing(focused, shape)
            .clip(shape)
            .background(if (hovered || focused) scheme.onSurface.copy(alpha = 0.10f) else Color.Transparent)
            .hoverable(source)
            .clickable(interactionSource = source, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 4.dp, vertical = 3.dp)
    } else {
        modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
    }
    Row(rowMod, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = if (monospace) FontFamily.Monospace else null,
                fontFeatureSettings = if (!monospace && value.any(Char::isDigit)) "tnum" else null,
            ),
            fontWeight = FontWeight.Medium,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Bounded virtualized list backed by `LazyColumn`. Always enforces a finite `maxHeight` so it
 * remains safe even if the popup falls back to outer vertical scrolling at `>= 1.5x` font scale.
 */
@Composable
fun ScrollListPane(
    modifier: Modifier = Modifier,
    maxHeight: Dp = LocalPopupLayout.current.listMaxHeightDp.dp,
    isEmpty: Boolean = false,
    emptyText: String? = null,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(2.dp),
    content: LazyListScope.() -> Unit,
) {
    if (isEmpty) {
        if (!emptyText.isNullOrBlank()) {
            Text(
                text = emptyText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier.fillMaxWidth().padding(vertical = 8.dp, horizontal = 2.dp),
            )
        }
        return
    }
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().heightIn(max = maxHeight),
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

/** Compact fixed-size icon button without 48dp minimum interactive bloat, for dense rows. */
@Composable
fun CompactIconButton(
    sym: String,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 26.dp,
    iconSize: TextUnit = 15.sp,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(7.dp)
    val bg = when {
        !enabled -> Color.Transparent
        hovered || focused -> scheme.onSurface.copy(alpha = 0.12f)
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.34f)
        tint != null -> tint
        else -> scheme.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .size(size)
            .popupFocusRing(focused, shape)
            .clip(shape)
            .background(bg)
            .hoverable(source, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        SymIcon(sym, size = iconSize, color = fg)
    }
}

/** Compact vertical icon+caption button intended for equal-width single-row action bars. */
@Composable
fun CompactIconActionButton(
    sym: String,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    emphasized: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val baseBg = when {
        !enabled -> scheme.surfaceContainerHigh.copy(alpha = 0.45f)
        danger -> scheme.errorContainer.copy(alpha = 0.85f)
        emphasized -> scheme.primaryContainer
        else -> scheme.surfaceContainerHigh
    }
    val bg = when {
        !enabled -> baseBg
        hovered || focused -> when {
            danger -> scheme.errorContainer
            emphasized -> scheme.primaryContainer.copy(alpha = 0.88f)
            else -> scheme.surfaceContainerHighest
        }
        else -> baseBg
    }
    val fg = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.38f)
        danger -> scheme.onErrorContainer
        emphasized -> scheme.onPrimaryContainer
        else -> scheme.onSurface
    }
    Column(
        modifier = modifier
            .heightIn(min = 42.dp)
            .popupFocusRing(focused, shape)
            .clip(shape)
            .background(bg)
            .hoverable(source, enabled = enabled)
            .clickable(
                enabled = enabled,
                interactionSource = source,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .semantics { contentDescription = label }
            .padding(horizontal = 4.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        SymIcon(sym, size = 18.sp, color = fg)
        Text(
            text = label,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Single-row process/app usage entry with aligned trailing stop slot. */
@Composable
fun CompactProcessRow(
    name: String,
    metric: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    metricColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    stopLabel: String? = null,
    onStop: (() -> Unit)? = null,
    reserveStopSlot: Boolean = true,
    protectedLabel: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 26.dp)
            .padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!sub.isNullOrBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = metric,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Medium,
            color = metricColor,
            maxLines = 1,
        )
        if (reserveStopSlot || (onStop != null && stopLabel != null)) {
            Spacer(Modifier.width(4.dp))
            if (onStop != null && stopLabel != null) {
                CompactIconButton(
                    sym = Sym.STOP,
                    label = stopLabel,
                    size = 24.dp,
                    iconSize = 14.sp,
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                    onClick = onStop,
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .semantics {
                            if (!protectedLabel.isNullOrBlank()) {
                                contentDescription = protectedLabel
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    SymIcon(
                        Sym.LOCK,
                        size = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.34f),
                    )
                }
            }
        }
    }
}

/** Horizontal row of compact footer chips replacing stacked `MenuEntry` rows at the popup bottom. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CompactFooterBar(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        content()
    }
}

/** Single compact action chip intended for [CompactFooterBar] or a group header. */
@Composable
fun FooterAction(
    icon: String,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val focused by source.collectIsFocusedAsState()
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(10.dp)
    val bg = when {
        !enabled -> Color.Transparent
        hovered || focused -> scheme.onSurface.copy(alpha = 0.12f)
        else -> scheme.surfaceContainerHigh
    }
    val fg = if (enabled) scheme.onSurface else scheme.onSurface.copy(alpha = 0.38f)
    Row(
        modifier = modifier
            .heightIn(min = 30.dp)
            .popupFocusRing(focused, shape)
            .clip(shape)
            .background(bg)
            .hoverable(source, enabled = enabled)
            .clickable(enabled = enabled, interactionSource = source, indication = null, role = Role.Button, onClick = onClick)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        SymIcon(icon, size = 15.sp, color = fg)
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Modifier.popupFocusRing(focused: Boolean, shape: androidx.compose.ui.graphics.Shape): Modifier =
    if (focused) this.border(2.dp, MaterialTheme.colorScheme.primary, shape) else this
