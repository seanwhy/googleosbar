package com.meridian11.books.bentobar.hardware

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceSwitcherRulesTest {
    @Test fun parsesShowStepCommitAndHideEvents() {
        val showJson = """{"ev":"show","seq":3,"mode":"win","wrap":1,"selected":1,"prev":0,"bump":0,"items":[{"kind":"win","id":10,"count":0,"label":"","pkg":"com.android.chrome"},{"kind":"win","id":20,"count":0,"label":"","pkg":"ai.x.grok"}]}"""
        val show = SpaceSwitcherParser.parseLine(showJson) as? SwitcherEvent.Show
        assertNotNull(show)
        assertEquals(3, show!!.seq)
        assertEquals(SwitcherMode.WINDOW, show.mode)
        assertTrue(show.wrap)
        assertEquals(1, show.selectedIndex)
        assertEquals(0, show.previousIndex)
        assertEquals(2, show.items.size)
        assertEquals("com.android.chrome", show.items[0].pkg)

        val step = SpaceSwitcherParser.parseLine("""{"ev":"step","seq":3,"selected":0,"prev":1,"bump":0}""") as? SwitcherEvent.Step
        assertNotNull(step)
        assertEquals(0, step!!.selectedIndex)
        assertEquals(1, step.previousIndex)

        val commit = SpaceSwitcherParser.parseLine("""{"ev":"commit","seq":3,"selected":0,"linger_ms":650}""") as? SwitcherEvent.Commit
        assertNotNull(commit)
        assertEquals(650L, commit!!.lingerMs)

        val hide = SpaceSwitcherParser.parseLine("""{"ev":"hide","seq":3}""") as? SwitcherEvent.Hide
        assertNotNull(hide)
        assertEquals(3, hide!!.seq)

        assertNull(SpaceSwitcherParser.parseLine("OK EVENTS"))
        assertNull(SpaceSwitcherParser.parseLine("garbage"))
    }

    @Test fun reducerTracksBumpIgnoresStaleSeqAndReleasesHoldOnCommit() {
        val items = listOf(
            SwitcherItem(SwitcherItemKind.DESK, 100, label = "1", count = 3),
            SwitcherItem(SwitcherItemKind.FS, 200, pkg = "ai.x.grok"),
        )
        val s0 = SwitcherHudState()
        val s1 = SpaceSwitcherReducer.reduce(s0, SwitcherEvent.Show(5, SwitcherMode.SPACE, false, 0, 0, -1, items))
        assertTrue(s1.visible)
        assertTrue(s1.holding)
        assertEquals(1, s1.bumpNonce)
        assertEquals(-1, s1.bumpDir)

        // Stale event ignored
        val stale = SpaceSwitcherReducer.reduce(s1, SwitcherEvent.Step(4, 1, 0, 0))
        assertEquals(s1, stale)

        val s2 = SpaceSwitcherReducer.reduce(s1, SwitcherEvent.Step(5, 1, 0, 1))
        assertEquals(1, s2.selectedIndex)
        assertEquals(2, s2.bumpNonce)

        val s3 = SpaceSwitcherReducer.reduce(s2, SwitcherEvent.Commit(5, 1, 240L))
        assertTrue(s3.visible)
        assertFalse(s3.holding)
        assertEquals(240L, s3.lingerMs)

        val s4 = SpaceSwitcherReducer.reduce(s3, SwitcherEvent.Hide(5))
        assertFalse(s4.visible)
    }

    @Test fun labelsDisambiguateDuplicatePackagesAndComputeNeighbors() {
        val items = listOf(
            SwitcherItem(SwitcherItemKind.WIN, 1, pkg = "com.android.chrome"),
            SwitcherItem(SwitcherItemKind.WIN, 2, pkg = "ai.x.grok"),
            SwitcherItem(SwitcherItemKind.WIN, 3, pkg = "com.android.chrome"),
        )
        assertEquals(
            listOf("Chrome #1", "Grok", "Chrome #2"),
            SpaceSwitcherLabels.disambiguateLabels(items, listOf("Chrome", "Grok", "Chrome")),
        )

        assertEquals(2 to 1, SpaceSwitcherLabels.neighborIndices(0, 3, wrap = true))
        assertEquals(null to 1, SpaceSwitcherLabels.neighborIndices(0, 3, wrap = false))
        assertEquals(1 to null, SpaceSwitcherLabels.neighborIndices(2, 3, wrap = false))
    }
}
