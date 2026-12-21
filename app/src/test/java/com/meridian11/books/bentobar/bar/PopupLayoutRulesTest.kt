package com.meridian11.books.bentobar.bar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupLayoutRulesTest {
    @Test fun googlebookDefaultGeometryKeepsFullTiersWithoutOuterScroll() {
        val compact = PopupLayoutRules.resolve(
            PopupSpec.compact(320),
            screenWidthDp = 1772,
            screenHeightDp = 1108,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        assertEquals(PopupTier.COMPACT, compact.tier)
        assertEquals(320, compact.widthDp)
        assertEquals(1, compact.columns)
        assertFalse(compact.collapsed)
        assertTrue(compact.outerScroll)

        val grid = PopupLayoutRules.resolve(
            PopupSpec.grid(520),
            screenWidthDp = 1772,
            screenHeightDp = 1108,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        assertEquals(PopupTier.GRID, grid.tier)
        assertEquals(520, grid.widthDp)
        assertEquals(2, grid.columns)
        assertFalse(grid.collapsed)
        assertFalse(grid.outerScroll)
        assertEquals(976, grid.maxHeightDp)
        assertEquals(380, grid.listMaxHeightDp)

        val workspace = PopupLayoutRules.resolve(
            PopupSpec.workspace(700),
            screenWidthDp = 1772,
            screenHeightDp = 1108,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        assertEquals(PopupTier.WORKSPACE, workspace.tier)
        assertEquals(700, workspace.widthDp)
        assertEquals(2, workspace.columns)
        assertFalse(workspace.collapsed)
        assertFalse(workspace.outerScroll)
        assertEquals(380, workspace.listMaxHeightDp)
    }

    @Test fun largeFontScaleCollapsesGridAndWorkspaceToSingleColumnWithOuterScroll() {
        val grid15 = PopupLayoutRules.resolve(
            PopupSpec.grid(520),
            screenWidthDp = 1772,
            screenHeightDp = 1108,
            barBottomDp = 36,
            fontScale = 1.5f,
        )
        assertTrue(grid15.collapsed)
        assertEquals(1, grid15.columns)
        assertTrue(grid15.outerScroll)
        assertEquals(360, grid15.widthDp)
        assertEquals(240, grid15.listMaxHeightDp)

        val ws20 = PopupLayoutRules.resolve(
            PopupSpec.workspace(700),
            screenWidthDp = 1772,
            screenHeightDp = 1108,
            barBottomDp = 36,
            fontScale = 2.0f,
        )
        assertTrue(ws20.collapsed)
        assertEquals(1, ws20.columns)
        assertTrue(ws20.outerScroll)
        assertEquals(360, ws20.widthDp)
        assertEquals(240, ws20.listMaxHeightDp)
    }

    @Test fun narrowScreenClampsWidthAndCollapsesMultiColumnTiers() {
        val ws = PopupLayoutRules.resolve(
            PopupSpec.workspace(700),
            screenWidthDp = 400,
            screenHeightDp = 900,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        assertTrue(ws.collapsed)
        assertEquals(1, ws.columns)
        assertTrue(ws.outerScroll)
        assertEquals(360, ws.widthDp)

        val tiny = PopupLayoutRules.resolve(
            PopupSpec.grid(500),
            screenWidthDp = 300,
            screenHeightDp = 800,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        assertTrue(tiny.collapsed)
        assertEquals(276, tiny.widthDp)
    }

    @Test fun shortScreenCollapsesAndKeepsSafeMinimumListHeight() {
        val ws = PopupLayoutRules.resolve(
            PopupSpec.workspace(680),
            screenWidthDp = 1400,
            screenHeightDp = 420,
            barBottomDp = 36,
            fontScale = 1.0f,
        )
        assertTrue(ws.collapsed)
        assertEquals(1, ws.columns)
        assertTrue(ws.outerScroll)
        assertEquals(288, ws.maxHeightDp)
        assertEquals(180, ws.listMaxHeightDp)
    }

    @Test fun anchorXClampsWidePopupToScreenEdges() {
        // Left edge clamp
        assertEquals(16, PopupLayoutRules.anchorX(anchorCenterXPx = 60, widthPx = 1138, screenWidthPx = 2880, padPx = 16))
        // Center remains centered
        assertEquals(871, PopupLayoutRules.anchorX(anchorCenterXPx = 1440, widthPx = 1138, screenWidthPx = 2880, padPx = 16))
        // Right edge clamp
        assertEquals(1726, PopupLayoutRules.anchorX(anchorCenterXPx = 2820, widthPx = 1138, screenWidthPx = 2880, padPx = 16))
        // Popup wider than screen stays at padPx
        assertEquals(16, PopupLayoutRules.anchorX(anchorCenterXPx = 100, widthPx = 600, screenWidthPx = 500, padPx = 16))
    }
}
