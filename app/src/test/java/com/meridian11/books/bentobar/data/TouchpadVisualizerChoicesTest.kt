package com.meridian11.books.bentobar.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TouchpadVisualizerChoicesTest {
    @After
    fun tearDown() {
        TouchpadVisualizerChoices.resetForTest()
    }

    @Test
    fun defaultsAndPersistenceRoundTrip() {
        val dir = Files.createTempDirectory("tp_viz_choices").toFile()
        try {
            TouchpadVisualizerChoices.init(dir)
            val def = TouchpadVisualizerChoices.state.value
            assertFalse(def.enabled)
            assertFalse(def.debugOverlay)
            assertEquals(TouchpadVisualizerChoices.ShowMode.AUTO_ALL, def.showMode)
            assertEquals(TouchpadVisualizerChoices.Anchor.BOTTOM_RIGHT, def.anchor)
            assertEquals(TouchpadVisualizerChoices.SizePreset.MEDIUM, def.sizePreset)
            assertEquals(TouchpadVisualizerChoices.DEFAULT_OPACITY_PCT, def.opacityPct)

            TouchpadVisualizerChoices.update {
                it.copy(
                    enabled = true,
                    debugOverlay = true,
                    showMode = TouchpadVisualizerChoices.ShowMode.AUTO_MULTI,
                    anchor = TouchpadVisualizerChoices.Anchor.TOP_RIGHT,
                    sizePreset = TouchpadVisualizerChoices.SizePreset.LARGE,
                    opacityPct = 10, // clamped to 30
                )
            }
            assertEquals(30, TouchpadVisualizerChoices.state.value.opacityPct)

            // Re-init from disk verifies atomic persistence
            TouchpadVisualizerChoices.init(dir)
            val loaded = TouchpadVisualizerChoices.state.value
            assertTrue(loaded.enabled)
            assertTrue(loaded.debugOverlay)
            assertEquals(TouchpadVisualizerChoices.ShowMode.AUTO_MULTI, loaded.showMode)
            assertEquals(TouchpadVisualizerChoices.Anchor.TOP_RIGHT, loaded.anchor)
            assertEquals(TouchpadVisualizerChoices.SizePreset.LARGE, loaded.sizePreset)
            assertEquals(30, loaded.opacityPct)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptFileAndUnknownEnumsFallBackToDefaults() {
        val dir = Files.createTempDirectory("tp_viz_corrupt").toFile()
        try {
            val f = File(dir, "touchpad_visualizer.json")
            f.writeText("{not valid json")
            TouchpadVisualizerChoices.init(dir)
            assertEquals(TouchpadVisualizerChoices.State(), TouchpadVisualizerChoices.state.value)

            f.writeText("""{"enabled":true,"showMode":"bogus","anchor":"bogus","sizePreset":"bogus","opacityPct":250}""")
            TouchpadVisualizerChoices.init(dir)
            val s = TouchpadVisualizerChoices.state.value
            assertTrue(s.enabled)
            assertEquals(TouchpadVisualizerChoices.ShowMode.AUTO_ALL, s.showMode)
            assertEquals(TouchpadVisualizerChoices.Anchor.BOTTOM_RIGHT, s.anchor)
            assertEquals(TouchpadVisualizerChoices.SizePreset.MEDIUM, s.sizePreset)
            assertEquals(100, s.opacityPct)
        } finally {
            dir.deleteRecursively()
        }
    }
}
