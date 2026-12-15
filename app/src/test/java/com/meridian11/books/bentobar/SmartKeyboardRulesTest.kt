package com.meridian11.books.bentobar

import com.meridian11.books.bentobar.items.AttentionDirection
import com.meridian11.books.bentobar.items.AttentionRunState
import com.meridian11.books.bentobar.items.DecisionReason
import com.meridian11.books.bentobar.items.LocalActivitySnapshot
import com.meridian11.books.bentobar.items.LocalPointerKind
import com.meridian11.books.bentobar.items.RemoteActivitySample
import com.meridian11.books.bentobar.items.ScreenDirection
import com.meridian11.books.bentobar.items.SmartCandidateDevice
import com.meridian11.books.bentobar.items.SmartDeviceTopology
import com.meridian11.books.bentobar.items.SmartKeyboardArbiter
import com.meridian11.books.bentobar.items.SmartRouteTarget
import com.meridian11.books.bentobar.items.SmartRoutingInput
import com.meridian11.books.bentobar.items.SmartTargetKind
import com.meridian11.books.bentobar.items.SmartTopologyCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartKeyboardRulesTest {
    private val hostId = "host-desktop"
    private val nestedId = "nested-remote"
    private val sideId = "side-workstation"

    private fun hostCandidate(
        nowMs: Long,
        cursorMoveAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
        trackpadAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
        clickAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
        scrollAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
        trackpadGesture: Boolean = false,
        sampledAtMs: Long = nowMs,
    ) = SmartCandidateDevice(
        deviceId = hostId,
        displayTitle = "HostMac",
        online = true,
        topology = SmartDeviceTopology(deviceId = hostId, directionKey = ScreenDirection.UP.key),
        activity = RemoteActivitySample(
            deviceId = hostId,
            reachable = true,
            sampledAtMs = sampledAtMs,
            cursorMoveAgeMs = cursorMoveAgeMs,
            trackpadAgeMs = trackpadAgeMs,
            clickAgeMs = clickAgeMs,
            scrollAgeMs = scrollAgeMs,
            trackpadGesture = trackpadGesture,
        ),
    )

    private fun nestedCandidate(
        nowMs: Long,
        cursorMoveAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
        clickAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
        sampledAtMs: Long = nowMs,
        parentId: String = hostId,
    ) = SmartCandidateDevice(
        deviceId = nestedId,
        displayTitle = "NestedPC",
        online = true,
        topology = SmartDeviceTopology(
            deviceId = nestedId,
            directionKey = ScreenDirection.UP.key,
            hostedOnDeviceId = parentId,
        ),
        activity = RemoteActivitySample(
            deviceId = nestedId,
            reachable = true,
            sampledAtMs = sampledAtMs,
            cursorMoveAgeMs = cursorMoveAgeMs,
            clickAgeMs = clickAgeMs,
        ),
    )

    private fun sideCandidate(
        nowMs: Long,
        cursorMoveAgeMs: Long = RemoteActivitySample.NO_ACTIVITY_MS,
    ) = SmartCandidateDevice(
        deviceId = sideId,
        displayTitle = "SideBox",
        online = true,
        topology = SmartDeviceTopology(deviceId = sideId, directionKey = ScreenDirection.LEFT.key),
        activity = RemoteActivitySample(
            deviceId = sideId,
            reachable = true,
            sampledAtMs = nowMs,
            cursorMoveAgeMs = cursorMoveAgeMs,
        ),
    )

    @Test fun hostAndNestedCoMovementRoutesToNestedRemote() {
        val arbiter = SmartKeyboardArbiter()
        val t = 10_000L
        // Even if host cursor sample is slightly fresher (40ms vs nested 120ms), co-movement wins for nested!
        val res = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 40L),
                    nestedCandidate(t, cursorMoveAgeMs = 120L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), res.target)
        assertEquals(DecisionReason.REMOTE_NESTED_CO_MOVE, res.reason)
        assertTrue(res.shouldSwitch)
    }

    @Test fun hostTrackpadWhenNestedStationaryRoutesToHostImmediately() {
        val arbiter = SmartKeyboardArbiter()
        val t = 20_000L
        val res = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 80L, trackpadAgeMs = 80L, scrollAgeMs = 80L, trackpadGesture = true),
                    nestedCandidate(t, cursorMoveAgeMs = 3_500L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), res.target)
        assertEquals(DecisionReason.REMOTE_TRACKPAD, res.reason)
        assertTrue(res.shouldSwitch)
    }

    @Test fun hostPlainCursorHoldsAntiFlickerGraceWhenCurrentlyOnNestedChild() {
        val arbiter = SmartKeyboardArbiter()
        val t = 30_000L
        // First tick with child momentarily idle (<260ms): hold nested child
        val r1 = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 50L),
                    nestedCandidate(t, cursorMoveAgeMs = 1_400L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), r1.target)
        assertFalse(r1.shouldSwitch)

        // Past 260ms grace window: switches to host
        val t2 = t + 300L
        val r2 = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t2,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t2, cursorMoveAgeMs = 50L),
                    nestedCandidate(t2, cursorMoveAgeMs = 1_700L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), r2.target)
        assertEquals(DecisionReason.REMOTE_POINTER, r2.reason)
        assertTrue(r2.shouldSwitch)
    }

    @Test fun localClickWinsEvenWhileLookingUp() {
        val arbiter = SmartKeyboardArbiter()
        val t = 40_000L
        val res = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(
                    lastPointerMs = t - 100L,
                    lastStrongPointerMs = t - 100L,
                    lastClickOrScrollMs = t - 100L,
                    lastKind = LocalPointerKind.CLICK,
                ),
                devices = listOf(hostCandidate(t), nestedCandidate(t)),
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, res.target)
        assertEquals(DecisionReason.LOCAL_POINTER, res.reason)
        assertTrue(res.shouldSwitch)
    }

    @Test fun palmBrushHoverDoesNotInterruptRemoteTypingWhileClickDoes() {
        val arbiter = SmartKeyboardArbiter()
        val t = 50_000L
        // Hover while typing into remote: typing hold protects remote session
        val rHover = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t - 80L,
                    lastStrongPointerMs = t - 80L,
                    lastClickOrScrollMs = t - 5_000L,
                    lastKind = LocalPointerKind.HOVER,
                    lastKeystrokeMs = t - 120L,
                ),
                devices = listOf(hostCandidate(t)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), rHover.target)
        assertEquals(DecisionReason.TYPING_HOLD, rHover.reason)
        assertFalse(rHover.shouldSwitch)

        // Explicit local click breaks typing hold immediately
        val rClick = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 50L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t + 10L,
                    lastStrongPointerMs = t + 10L,
                    lastClickOrScrollMs = t + 10L,
                    lastKind = LocalPointerKind.CLICK,
                    lastKeystrokeMs = t - 70L,
                ),
                devices = listOf(hostCandidate(t + 50L)),
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, rClick.target)
        assertEquals(DecisionReason.LOCAL_POINTER, rClick.reason)
        assertTrue(rClick.shouldSwitch)
    }

    @Test fun pureGazeUpRemembersLastActiveNestedMachine() {
        val arbiter = SmartKeyboardArbiter()
        val t = 60_000L
        // First operate nested child via co-movement so UP remembers nestedId
        val r1 = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 80L),
                    nestedCandidate(t, cursorMoveAgeMs = 90L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), r1.target)

        // User looks at Googlebook and clicks locally (goes back to LOCAL)
        val t2 = t + 3_000L
        val r2 = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t2,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t2 - 50L,
                    lastStrongPointerMs = t2 - 50L,
                    lastClickOrScrollMs = t2 - 50L,
                    lastKind = LocalPointerKind.CLICK,
                ),
                devices = listOf(hostCandidate(t2), nestedCandidate(t2)),
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, r2.target)

        // After sticky window, user looks UP with NO pointer activity: dwells 550ms then restores nestedId
        val t3 = t2 + 3_000L
        val dwellWait = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t3,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t3), nestedCandidate(t3)),
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, dwellWait.target)
        assertFalse(dwellWait.shouldSwitch)

        val t4 = t3 + 600L
        val switched = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t4,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t4), nestedCandidate(t4)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), switched.target)
        assertEquals(DecisionReason.GAZE_REMOTE, switched.reason)
        assertTrue(switched.shouldSwitch)
    }

    @Test fun downHoldsCurrentTargetAndAwayReleasesAfterFiveSeconds() {
        val arbiter = SmartKeyboardArbiter()
        val t = 70_000L
        val rDown = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.DOWN,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), rDown.target)
        assertEquals(DecisionReason.GAZE_DOWN_HOLD, rDown.reason)
        assertFalse(rDown.shouldSwitch)

        val rAwayShort = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 1_000L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.AWAY,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t + 1_000L)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), rAwayShort.target)
        assertFalse(rAwayShort.shouldSwitch)

        val rAwayLong = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 6_200L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.AWAY,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t + 6_200L)),
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, rAwayLong.target)
        assertEquals(DecisionReason.AWAY_RELEASE, rAwayLong.reason)
        assertTrue(rAwayLong.shouldSwitch)
    }

    @Test fun manualOverrideLocksEightSecondsAndBreaksEarlyOnOtherMachinePointer() {
        val arbiter = SmartKeyboardArbiter()
        val t = 80_000L
        arbiter.recordManualOverride(SmartRouteTarget.remote(hostId), t)

        // Even if looking FOCUSED (idle pointers) within 8s, hold manual choice
        val held = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 2_000L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t + 2_000L), sideCandidate(t + 2_000L)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), held.target)
        assertEquals(DecisionReason.MANUAL_OVERRIDE, held.reason)
        assertTrue(held.manualCooldownRemainingMs > 5_000L)

        // User moves mouse on another machine (sideId) strictly after override: unlocks immediately!
        val t3 = t + 2_500L
        val broken = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t3,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t3),
                    sideCandidate(t3, cursorMoveAgeMs = 100L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(sideId), broken.target)
        assertEquals(DecisionReason.REMOTE_POINTER, broken.reason)
        assertTrue(broken.shouldSwitch)
    }

    @Test fun topologyCodecGuardsAgainstCyclesAndPreservesRoundTrip() {
        val cyclic = listOf(
            SmartDeviceTopology(deviceId = "a", hostedOnDeviceId = "b"),
            SmartDeviceTopology(deviceId = "b", hostedOnDeviceId = "a"),
        )
        val encoded = SmartTopologyCodec.encode(cyclic)
        val decoded = SmartTopologyCodec.decode(encoded)
        val map = decoded.associateBy { it.deviceId }
        assertTrue(SmartTopologyCodec.wouldCycle("a", "b", map))
        val chain = SmartTopologyCodec.resolveHostChain("a", map)
        assertEquals(listOf("b"), chain)

        val acyclic = listOf(
            SmartDeviceTopology(deviceId = "a", hostedOnDeviceId = ""),
            SmartDeviceTopology(deviceId = "b", hostedOnDeviceId = "a"),
        ).associateBy { it.deviceId }
        assertFalse(SmartTopologyCodec.wouldCycle("c", "b", acyclic))
        assertTrue(SmartTopologyCodec.wouldCycle("a", "b", acyclic))
    }
}
