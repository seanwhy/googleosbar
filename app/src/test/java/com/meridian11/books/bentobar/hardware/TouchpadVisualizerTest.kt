package com.meridian11.books.bentobar.hardware

import com.meridian11.books.bentobar.data.TouchpadVisualizerChoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchpadVisualizerTest {
    @Test
    fun parsesHelloFrameActionAndSuppressLines() {
        val defGeo = TouchpadGeometry()
        val hello = TouchpadTraceParser.parseLine(
            """{"t":"hello","min_x":0,"max_x":1615,"min_y":0,"max_y":1012,"res_x":12.00,"res_y":12.00,"max_slots":5,"palm_edge_mm":4.0,"remote_palm_edge_mm":14.0,"remote_active":1,"passthrough":0,"enabled":1,"nav_suppressed":1,"name":"TestPad"}""",
            defGeo,
        ) as? TouchTraceEvent.Hello
        assertNotNull(hello)
        assertEquals(1615, hello!!.geometry.maxX)
        assertTrue(hello.geometry.remoteActive)
        assertTrue(hello.geometry.navSuppressed)
        assertEquals(1.596f, hello.geometry.aspectRatio(), 0.01f)

        val frame = TouchpadTraceParser.parseLine(
            """{"t":"f","ms":500,"st":"3F_DRAGGING","b":1,"mv":12.5,"dr":0.0,"f":[[0,11,807,506,12,8,100,0],[1,12,1615,1012,20,18,200,1]]}""",
            hello.geometry,
        ) as? TouchTraceEvent.Frame
        assertNotNull(frame)
        assertEquals("3F_DRAGGING", frame!!.engineState)
        assertTrue(frame.buttonPressed)
        assertEquals(12.5f, frame.moveMm, 0.01f)
        assertEquals(2, frame.contacts.size)
        assertEquals(0.5f, frame.contacts[0].nx, 0.01f)
        assertEquals(0.5f, frame.contacts[0].ny, 0.01f)
        assertTrue(frame.contacts[1].isPalm)

        val act = TouchpadTraceParser.parseLine(
            """{"t":"act","ms":520,"k":"tiptap","a":"next_tab"}""",
            hello.geometry,
        ) as? TouchTraceEvent.Action
        assertNotNull(act)
        assertEquals("tiptap", act!!.kind)
        assertEquals("next_tab", act.action)

        val sup = TouchpadTraceParser.parseLine(
            """{"t":"sup","ms":540,"r":"dwt"}""",
            hello.geometry,
        ) as? TouchTraceEvent.Suppress
        assertNotNull(sup)
        assertEquals("dwt", sup!!.reason)

        assertNull(TouchpadTraceParser.parseLine("OK TOUCH", hello.geometry))
        assertNull(TouchpadTraceParser.parseLine("ERR boom", hello.geometry))
        assertNull(TouchpadTraceParser.parseLine("{broken", hello.geometry))
    }

    @Test
    fun cometTrailPrunesByTimeAndRetainsAfterLiftUntilFadeEnds() {
        val engine = TouchpadVisualizerEngine()
        val prefs = TouchpadVisualizerChoices.State(enabled = true)

        engine.onEvent(
            TouchTraceEvent.Frame(
                tsMs = 100,
                engineState = "PASSTHROUGH",
                buttonPressed = false,
                moveMm = 0f,
                pinchMm = 0f,
                contacts = listOf(TouchContact(0, 7, 100, 100, 0.1f, 0.1f, 10, 8, 80, false)),
            ),
            nowMs = 100L,
        )
        engine.onEvent(
            TouchTraceEvent.Frame(
                tsMs = 700,
                engineState = "PASSTHROUGH",
                buttonPressed = false,
                moveMm = 0f,
                pinchMm = 0f,
                contacts = listOf(TouchContact(0, 7, 900, 500, 0.6f, 0.5f, 10, 8, 80, false)),
            ),
            nowMs = 700L,
        )
        val mid = engine.snapshot(prefs, nowMs = 700L)
        assertTrue(mid.windowVisible)
        assertEquals(1, mid.trails.size)
        // Point from t=100 is older than 450ms window at t=700, so pruned
        assertEquals(1, mid.trails[0].points.size)
        assertEquals(0.6f, mid.trails[0].points[0].nx, 0.001f)

        // Lift finger at t=800
        engine.onEvent(
            TouchTraceEvent.Frame(
                tsMs = 800,
                engineState = "IDLE",
                buttonPressed = false,
                moveMm = 0f,
                pinchMm = 0f,
                contacts = emptyList(),
            ),
            nowMs = 800L,
        )
        val duringLinger = engine.snapshot(prefs, nowMs = 800L + 500L)
        assertTrue(duringLinger.windowVisible)
        assertEquals(1f, duringLinger.cardAlpha, 0.001f)
        assertEquals(1, duringLinger.trails.size)

        val duringFade = engine.snapshot(prefs, nowMs = 800L + 800L + 110L)
        assertTrue(duringFade.windowVisible)
        assertEquals(0.5f, duringFade.cardAlpha, 0.05f)

        val gone = engine.snapshot(prefs, nowMs = 800L + 800L + 230L)
        assertFalse(gone.windowVisible)
        assertFalse(gone.needsTick)
        assertTrue(gone.trails.isEmpty())
    }

    @Test
    fun autoMultiIgnoresSingleFingerAndAlwaysOnStandsBy() {
        val engine = TouchpadVisualizerEngine()
        val multiPrefs = TouchpadVisualizerChoices.State(
            enabled = true,
            showMode = TouchpadVisualizerChoices.ShowMode.AUTO_MULTI,
        )

        engine.onEvent(
            TouchTraceEvent.Frame(
                tsMs = 100,
                engineState = "PASSTHROUGH",
                buttonPressed = false,
                moveMm = 0f,
                pinchMm = 0f,
                contacts = listOf(TouchContact(0, 1, 500, 500, 0.3f, 0.5f, 10, 8, 80, false)),
            ),
            nowMs = 100L,
        )
        assertFalse(engine.snapshot(multiPrefs, nowMs = 120L).windowVisible)

        engine.onEvent(
            TouchTraceEvent.Frame(
                tsMs = 200,
                engineState = "PASSTHROUGH",
                buttonPressed = false,
                moveMm = 0f,
                pinchMm = 0f,
                contacts = listOf(
                    TouchContact(0, 1, 500, 500, 0.3f, 0.5f, 10, 8, 80, false),
                    TouchContact(1, 2, 700, 500, 0.45f, 0.5f, 10, 8, 80, false),
                ),
            ),
            nowMs = 200L,
        )
        assertTrue(engine.snapshot(multiPrefs, nowMs = 220L).windowVisible)

        val alwaysPrefs = multiPrefs.copy(showMode = TouchpadVisualizerChoices.ShowMode.ALWAYS_ON)
        engine.clear()
        val standby = engine.snapshot(alwaysPrefs, nowMs = 1_000L)
        assertTrue(standby.windowVisible)
        assertTrue(standby.idleStandby)
        assertFalse(standby.needsTick)
    }
}
