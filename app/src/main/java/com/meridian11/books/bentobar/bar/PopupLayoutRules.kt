package com.meridian11.books.bentobar.bar

/** Spatial tier for a status-bar popup window. */
enum class PopupTier {
    /** S-tier: lightweight single-column card (300–340 dp). */
    COMPACT,

    /** M-tier: 2-column Bento grid control center (460–540 dp). */
    GRID,

    /** L-tier: 2-pane split workspace with optional inner scroll panes (660–700 dp). */
    WORKSPACE,
}

/**
 * Declares how an item's popup window prefers to be sized and laid out.
 * Pure data with no Android dependencies so sizing rules are unit-tested on JVM.
 */
data class PopupSpec(
    val tier: PopupTier,
    val widthDp: Int,
    val collapseBreakpointDp: Int = 0,
    val managesOwnScroll: Boolean = false,
) {
    companion object {
        fun compact(widthDp: Int = 300): PopupSpec = PopupSpec(
            tier = PopupTier.COMPACT,
            widthDp = widthDp,
            collapseBreakpointDp = 0,
            managesOwnScroll = false,
        )

        fun grid(widthDp: Int = 500, collapseBreakpointDp: Int = 440): PopupSpec = PopupSpec(
            tier = PopupTier.GRID,
            widthDp = widthDp,
            collapseBreakpointDp = collapseBreakpointDp,
            managesOwnScroll = true,
        )

        fun workspace(widthDp: Int = 680, collapseBreakpointDp: Int = 560): PopupSpec = PopupSpec(
            tier = PopupTier.WORKSPACE,
            widthDp = widthDp,
            collapseBreakpointDp = collapseBreakpointDp,
            managesOwnScroll = true,
        )
    }
}

/**
 * Concrete layout dimensions resolved for a single popup opening against current display metrics
 * and font scale. Passed via `LocalPopupLayout` to `MenuScaffold`, `BentoSplitPane`, `BentoGrid`,
 * and `ScrollListPane`.
 */
data class PopupLayout(
    val tier: PopupTier,
    val widthDp: Int,
    val maxHeightDp: Int,
    val columns: Int,
    val collapsed: Boolean,
    val outerScroll: Boolean,
    val listMaxHeightDp: Int,
) {
    companion object {
        val Default = PopupLayout(
            tier = PopupTier.COMPACT,
            widthDp = 300,
            maxHeightDp = 720,
            columns = 1,
            collapsed = false,
            outerScroll = true,
            listMaxHeightDp = 300,
        )
    }
}

/** Pure responsive geometry rules for status-bar popups. */
object PopupLayoutRules {
    private const val SCREEN_SIDE_MARGIN_DP = 24
    private const val MIN_USABLE_WIDTH_DP = 240
    private const val VERTICAL_RESERVE_DP = 96
    private const val MIN_MAX_HEIGHT_DP = 240
    private const val COLLAPSE_MAX_WIDTH_DP = 360
    private const val COLLAPSE_FONT_SCALE = 1.5f
    private const val COLLAPSE_MIN_HEIGHT_DP = 340
    private const val LIST_CHROME_RESERVE_DP = 180
    private const val MIN_LIST_HEIGHT_DP = 180
    private const val MAX_LIST_HEIGHT_EXPANDED_DP = 380
    private const val MAX_LIST_HEIGHT_COLLAPSED_DP = 240

    /**
     * Resolves concrete popup dimensions from [spec] and display constraints.
     * Automatically collapses M/L tiers to 1 column with outer safety scrolling when screen width
     * is too narrow, height is tight, or font scale is enlarged (`>= 1.5f`).
     */
    fun resolve(
        spec: PopupSpec,
        screenWidthDp: Int,
        screenHeightDp: Int,
        barBottomDp: Int,
        fontScale: Float,
    ): PopupLayout {
        val usableW = (screenWidthDp - SCREEN_SIDE_MARGIN_DP).coerceAtLeast(MIN_USABLE_WIDTH_DP)
        val maxH = (screenHeightDp - barBottomDp - VERTICAL_RESERVE_DP).coerceAtLeast(MIN_MAX_HEIGHT_DP)
        val collapsed = spec.tier != PopupTier.COMPACT && (
            usableW < spec.collapseBreakpointDp ||
                fontScale >= COLLAPSE_FONT_SCALE ||
                maxH < COLLAPSE_MIN_HEIGHT_DP
            )
        val effectiveW = if (collapsed) minOf(COLLAPSE_MAX_WIDTH_DP, usableW) else minOf(spec.widthDp, usableW)
        val columns = if (spec.tier == PopupTier.COMPACT || collapsed) 1 else 2
        val outerScroll = !spec.managesOwnScroll || collapsed
        val listMax = (maxH - LIST_CHROME_RESERVE_DP).coerceIn(
            MIN_LIST_HEIGHT_DP,
            if (collapsed) MAX_LIST_HEIGHT_COLLAPSED_DP else MAX_LIST_HEIGHT_EXPANDED_DP,
        )
        return PopupLayout(
            tier = spec.tier,
            widthDp = effectiveW,
            maxHeightDp = maxH,
            columns = columns,
            collapsed = collapsed,
            outerScroll = outerScroll,
            listMaxHeightDp = listMax,
        )
    }

    /**
     * Computes clamped popup window X coordinate so a centered popup never clips off the left or
     * right display edge.
     */
    fun anchorX(anchorCenterXPx: Int, widthPx: Int, screenWidthPx: Int, padPx: Int): Int {
        val maxX = (screenWidthPx - widthPx - padPx).coerceAtLeast(padPx)
        return (anchorCenterXPx - widthPx / 2).coerceIn(padPx, maxX)
    }
}
