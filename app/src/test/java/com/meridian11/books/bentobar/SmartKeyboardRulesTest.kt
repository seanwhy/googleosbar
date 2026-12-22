package com.meridian11.books.bentobar

import com.meridian11.books.bentobar.items.AttentionDirection
import com.meridian11.books.bentobar.items.AttentionRunState
import com.meridian11.books.bentobar.items.DecisionReason
import com.meridian11.books.bentobar.items.LocalActivitySnapshot
import com.meridian11.books.bentobar.items.LocalHoverBurstTracker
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

    @Test fun windowedModeHostPlainCursorHoldsAntiFlickerGraceWhenCurrentlyOnNestedChild() {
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
                nestedReturnOnTrackpadOnly = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), r1.target)
        assertFalse(r1.shouldSwitch)

        // Past 260ms grace window with genuine host-only cursor move: switches to host in windowed mode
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
                nestedReturnOnTrackpadOnly = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), r2.target)
        assertEquals(DecisionReason.REMOTE_POINTER, r2.reason)
        assertTrue(r2.shouldSwitch)
    }

    @Test fun fullscreenNestedHoldStaysOnNestedWhenMouseStopsUntilHostTrackpadSwipes() {
        val arbiter = SmartKeyboardArbiter()
        val t = 32_000L

        // 1. User stops moving mouse in fullscreen nested remote: child crossed 900ms while host residual is 850ms
        val afterStop = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 850L),
                    nestedCandidate(t, cursorMoveAgeMs = 950L),
                ),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), afterStop.target)
        assertFalse(afterStop.shouldSwitch)

        // 2. Even after sustained plain host mouse movement without trackpad gesture, keep fullscreen nested remote
        val hostPlainMouseLater = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 3_000L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t + 3_000L, cursorMoveAgeMs = 60L),
                    nestedCandidate(t + 3_000L, cursorMoveAgeMs = 3_950L),
                ),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), hostPlainMouseLater.target)
        assertFalse(hostPlainMouseLater.shouldSwitch)

        // 3. User performs 4-finger trackpad swipe on Mac right after mouse movement -> immediately switches to host
        val tSwipe = t + 3_200L
        val onSwipe = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tSwipe,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(tSwipe, cursorMoveAgeMs = 150L, trackpadAgeMs = 50L, trackpadGesture = true),
                    nestedCandidate(tSwipe, cursorMoveAgeMs = 200L),
                ),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), onSwipe.target)
        assertEquals(DecisionReason.REMOTE_TRACKPAD, onSwipe.reason)
        assertTrue(onSwipe.shouldSwitch)

        // 4. User swipes back into fullscreen nested remote and moves mouse 300ms later -> returns to nested remote
        val tBack = tSwipe + 300L
        val backInNested = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tBack,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(tBack, cursorMoveAgeMs = 30L, trackpadAgeMs = 350L, trackpadGesture = true),
                    nestedCandidate(tBack, cursorMoveAgeMs = 30L),
                ),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), backInNested.target)
        assertEquals(DecisionReason.REMOTE_NESTED_CO_MOVE, backInNested.reason)
        assertTrue(backInNested.shouldSwitch)
    }

    @Test fun windowedModeIgnoresResidualPostStopDecayWhenBothStopMoving() {
        val arbiter = SmartKeyboardArbiter()
        val t = 38_000L
        val res = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 400L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t + 400L, cursorMoveAgeMs = 850L),
                    nestedCandidate(t + 400L, cursorMoveAgeMs = 950L),
                ),
                nestedReturnOnTrackpadOnly = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), res.target)
        assertFalse(res.shouldSwitch)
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

        // After sticky window (2.4s), user looks UP with NO pointer activity: dwells 550ms then restores nestedId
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

    @Test fun fullscreenNestedIgnoresHostTwoFingerScrollWithoutTrackpadGesture() {
        val arbiter = SmartKeyboardArbiter()
        val t = 90_000L
        val res = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(
                        nowMs = t,
                        cursorMoveAgeMs = 40L,
                        trackpadAgeMs = 30L,
                        scrollAgeMs = 30L,
                        trackpadGesture = false,
                    ),
                    nestedCandidate(nowMs = t, cursorMoveAgeMs = 1_500L),
                ),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), res.target)
        assertFalse(res.shouldSwitch)
    }

    @Test fun switchingToNestedAndBackToLocalRemainsImmediate() {
        val arbiter = SmartKeyboardArbiter()
        val t = 100_000L

        // Co-move quickly switches LOCAL -> nested child
        val toNested = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 50L),
                    nestedCandidate(t, cursorMoveAgeMs = 80L),
                ),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), toNested.target)
        assertTrue(toNested.shouldSwitch)

        // Isolated unconfirmed local hover must NOT falsely pull nested remote back to LOCAL
        val strayHover = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 200L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(
                    lastPointerMs = t + 160L,
                    lastStrongPointerMs = t + 160L,
                    lastConfirmedHoverMs = 0L,
                    lastKind = LocalPointerKind.HOVER,
                ),
                devices = listOf(hostCandidate(t + 200L), nestedCandidate(t + 200L)),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), strayHover.target)
        assertFalse(strayHover.shouldSwitch)

        // Confirmed sustained local hover immediately returns nested -> LOCAL
        val toLocalHover = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 200L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(
                    lastPointerMs = t + 160L,
                    lastStrongPointerMs = t + 160L,
                    lastConfirmedHoverMs = t + 160L,
                    lastKind = LocalPointerKind.HOVER,
                ),
                devices = listOf(hostCandidate(t + 200L), nestedCandidate(t + 200L)),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, toLocalHover.target)
        assertEquals(DecisionReason.LOCAL_POINTER, toLocalHover.reason)
        assertTrue(toLocalHover.shouldSwitch)

        // Past sticky window, 550ms FOCUSED gaze returns nested -> LOCAL without extra lockout
        val tGaze = t + 3_000L
        val gazeStart = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tGaze,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tGaze), nestedCandidate(tGaze)),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertFalse(gazeStart.shouldSwitch)

        val gazeDone = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tGaze + 600L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tGaze + 600L), nestedCandidate(tGaze + 600L)),
                nestedReturnOnTrackpadOnly = true,
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, gazeDone.target)
        assertEquals(DecisionReason.GAZE_LOCAL, gazeDone.reason)
        assertTrue(gazeDone.shouldSwitch)
    }

    @Test fun gazeUpNeverPullsNestedChildWithDirectionNoneBackToHost() {
        val arbiter = SmartKeyboardArbiter()
        val hostUp = SmartCandidateDevice(
            deviceId = hostId,
            displayTitle = "HostMac",
            online = true,
            topology = SmartDeviceTopology(deviceId = hostId, directionKey = ScreenDirection.UP.key),
            activity = RemoteActivitySample(deviceId = hostId, reachable = true, sampledAtMs = 10_000L),
        )
        val nestedNone = SmartCandidateDevice(
            deviceId = nestedId,
            displayTitle = "NestedPC",
            online = true,
            topology = SmartDeviceTopology(
                deviceId = nestedId,
                directionKey = ScreenDirection.NONE.key,
                hostedOnDeviceId = hostId,
            ),
            activity = RemoteActivitySample(deviceId = nestedId, reachable = true, sampledAtMs = 10_000L),
        )

        // Start on nestedNone, past sticky window, looking UP must stay on nestedNone!
        val t1 = 15_000L
        val r1 = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t1,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(hostUp, nestedNone),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), r1.target)
        assertFalse(r1.shouldSwitch)

        // Also stays on nestedNone past gaze dwell time
        val r2 = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t1 + 1_200L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(hostUp, nestedNone),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), r2.target)
        assertFalse(r2.shouldSwitch)
    }

    @Test fun gazeLeftAndRightFallbackToBehindUpDisplayWhenNoSideMonitorConfigured() {
        val arbiter = SmartKeyboardArbiter()
        val t = 120_000L

        // Remember nestedId under UP direction
        val enterNested = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(t, cursorMoveAgeMs = 40L),
                    nestedCandidate(t, cursorMoveAgeMs = 80L),
                ),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), enterNested.target)

        // Move back to LOCAL, wait past sticky window, then look LEFT/RIGHT (wide behind-screen monitor):
        // without any LEFT/RIGHT/OTHER devices configured, falls back to remembered UP nested target!
        val tLeft = t + 4_000L
        val leftStart = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tLeft,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.LEFT,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tLeft), nestedCandidate(tLeft)),
            ),
        )
        assertFalse(leftStart.shouldSwitch)

        val leftDone = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tLeft + 600L,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.LEFT,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tLeft + 600L), nestedCandidate(tLeft + 600L)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), leftDone.target)
        assertEquals(DecisionReason.GAZE_REMOTE, leftDone.reason)
        assertTrue(leftDone.shouldSwitch)

        // While already on nestedId, looking RIGHT stays on nestedId (neither drops to LOCAL nor flips to hostId)
        val rightHold = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tLeft + 1_200L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.RIGHT,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tLeft + 1_200L), nestedCandidate(tLeft + 1_200L)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), rightHold.target)
        assertFalse(rightHold.shouldSwitch)

        // When a dedicated LEFT monitor IS configured, looking LEFT prefers that dedicated device
        val sideDwellStart = tLeft + 2_000L
        arbiter.evaluate(
            SmartRoutingInput(
                nowMs = sideDwellStart,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.LEFT,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(sideDwellStart), nestedCandidate(sideDwellStart), sideCandidate(sideDwellStart)),
            ),
        )
        val sideDwellDone = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = sideDwellStart + 600L,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.LEFT,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(sideDwellStart + 600L), nestedCandidate(sideDwellStart + 600L), sideCandidate(sideDwellStart + 600L)),
            ),
        )
        assertEquals(SmartRouteTarget.remote(sideId), sideDwellDone.target)
        assertTrue(sideDwellDone.shouldSwitch)
    }

    @Test fun cursorOnlyModeIgnoresCameraGazeAndAwayAndFollowsPointerActivity() {
        val arbiter = SmartKeyboardArbiter()
        val t = 150_000L

        // 1. Even with RUNNING + UP gaze past dwell window, useCamera=false must NOT switch by gaze
        arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t), nestedCandidate(t)),
                useCamera = false,
            ),
        )
        val gazePastDwell = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 700L,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.UP,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(t + 700L), nestedCandidate(t + 700L)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, gazePastDwell.target)
        assertFalse(gazePastDwell.shouldSwitch)

        // 2. Host cursor moves -> immediately switches LOCAL -> hostId
        val tHost = t + 1_000L
        val toHost = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tHost,
                enabled = true,
                currentTarget = SmartRouteTarget.LOCAL,
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tHost, cursorMoveAgeMs = 40L), nestedCandidate(tHost)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), toHost.target)
        assertTrue(toHost.shouldSwitch)

        // 3. Host + Nested co-move -> switches hostId -> nestedId
        val tNested = tHost + 300L
        val toNested = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tNested,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(tNested, cursorMoveAgeMs = 30L),
                    nestedCandidate(tNested, cursorMoveAgeMs = 50L),
                ),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), toNested.target)
        assertEquals(DecisionReason.REMOTE_NESTED_CO_MOVE, toNested.reason)
        assertTrue(toNested.shouldSwitch)

        // 4. FOCUSED gaze past sticky window AND AWAY past 5s must NOT pull nestedId back to LOCAL
        val tFocused = tNested + 3_000L
        val holdOnFocused = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tFocused,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tFocused), nestedCandidate(tFocused)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), holdOnFocused.target)
        assertFalse(holdOnFocused.shouldSwitch)

        arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tFocused + 500L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.AWAY,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tFocused + 500L), nestedCandidate(tFocused + 500L)),
                useCamera = false,
            ),
        )
        val holdOnAway = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tFocused + 6_200L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.RUNNING,
                attentionDirection = AttentionDirection.AWAY,
                local = LocalActivitySnapshot(),
                devices = listOf(hostCandidate(tFocused + 6_200L), nestedCandidate(tFocused + 6_200L)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(nestedId), holdOnAway.target)
        assertFalse(holdOnAway.shouldSwitch)

        // 5. Host trackpad gesture switches nestedId -> hostId, and local click switches hostId -> LOCAL
        val tSwipe = tFocused + 6_500L
        val backHost = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tSwipe,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(nestedId),
                attentionRunState = AttentionRunState.OFF,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(),
                devices = listOf(
                    hostCandidate(tSwipe, cursorMoveAgeMs = 80L, trackpadAgeMs = 30L, trackpadGesture = true),
                    nestedCandidate(tSwipe, cursorMoveAgeMs = 200L),
                ),
                nestedReturnOnTrackpadOnly = true,
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), backHost.target)
        assertTrue(backHost.shouldSwitch)

        val tLocal = tSwipe + 300L
        val backLocal = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = tLocal,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.OFF,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = tLocal - 40L,
                    lastStrongPointerMs = tLocal - 40L,
                    lastClickOrScrollMs = tLocal - 40L,
                    lastKind = LocalPointerKind.CLICK,
                ),
                devices = listOf(hostCandidate(tLocal), nestedCandidate(tLocal)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, backLocal.target)
        assertEquals(DecisionReason.LOCAL_POINTER, backLocal.reason)
        assertTrue(backLocal.shouldSwitch)
    }

    @Test
    fun `RemoteActivitySample formatErrorLabel maps common bridge and direct errors`() {
        assertEquals("Telemetry offline :19878", RemoteActivitySample.formatErrorLabel(null, 19878))
        assertEquals("Telemetry offline :19878", RemoteActivitySample.formatErrorLabel("", 19878))
        assertEquals("Telemetry offline :19878", RemoteActivitySample.formatErrorLabel("   ", 19878))
        assertEquals("Connecting telemetry :19878", RemoteActivitySample.formatErrorLabel("connecting", 19878))
        assertEquals("Offline :19878 (Timed out)", RemoteActivitySample.formatErrorLabel("timed out", 19878))
        assertEquals("Offline :19878 (Timed out)", RemoteActivitySample.formatErrorLabel("activity timeout", 19878))
        assertEquals("Offline :19878 (Connection refused)", RemoteActivitySample.formatErrorLabel("[Errno 111] Connection refused", 19878))
        assertEquals("Offline :19878 (No telemetry API)", RemoteActivitySample.formatErrorLabel("HTTP 404", 19878))
        assertEquals("Offline :19878 (No telemetry API)", RemoteActivitySample.formatErrorLabel("HTTP 405", 19878))
        assertEquals("Offline :19878 (HTTP 502)", RemoteActivitySample.formatErrorLabel("HTTP 502", 19878))
        assertEquals("Offline :19878 (Unsupported)", RemoteActivitySample.formatErrorLabel("unsupported", 19878))
        assertEquals("Offline :19878 (Not ready)", RemoteActivitySample.formatErrorLabel("activity ok=false", 19878))
        assertEquals("Offline :19878 (Unreachable)", RemoteActivitySample.formatErrorLabel("No route to host", 19878))
        assertEquals("Offline :19878 (Connection reset)", RemoteActivitySample.formatErrorLabel("Connection reset by peer", 19878))
        assertEquals("Offline :19878 (No direct response)", RemoteActivitySample.formatErrorLabel("direct_no_response", 19878))
        assertEquals("Offline :19878 (No direct response)", RemoteActivitySample.formatErrorLabel("No direct response", 19878))

        val sample = RemoteActivitySample(deviceId = "x", reachable = false, error = "timed out")
        assertEquals("timed out", sample.error)
        assertEquals(RemoteActivitySample.NO_ACTIVITY_MS, sample.bestPointerAgeMs(10_000L))
    }

    @Test
    fun localHoverBurstTrackerFiltersStrayHoversAndConfirmsSustainedMovement() {
        val tracker = LocalHoverBurstTracker(confirmMs = 250L, gapMs = 450L, minEvents = 2)
        // Single hover never confirms
        assertFalse(tracker.onHover(1_000L))
        // Second hover too soon (< 250ms span) does not confirm yet
        assertFalse(tracker.onHover(1_150L))
        // Third hover inside gap (200ms later) and spanning >= 250ms confirms
        assertTrue(tracker.onHover(1_350L))
        // Gap > 450ms starts a new burst and requires re-confirmation
        assertFalse(tracker.onHover(1_900L))
        assertTrue(tracker.onHover(2_200L))
        // Reset clears accumulated state
        tracker.reset()
        assertFalse(tracker.onHover(2_300L))
    }

    @Test
    fun strayHoverDoesNotBreakManualOverrideOrSwitchRemoteToLocal() {
        val arbiter = SmartKeyboardArbiter()
        val t = 200_000L

        // Outside typing hold: unconfirmed stray hover stays on REMOTE
        val heldUnconfirmed = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.OFF,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t - 50L,
                    lastStrongPointerMs = t - 50L,
                    lastConfirmedHoverMs = 0L,
                    lastKind = LocalPointerKind.HOVER,
                ),
                devices = listOf(hostCandidate(t)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), heldUnconfirmed.target)
        assertFalse(heldUnconfirmed.shouldSwitch)

        // Inside 8s manual lock: stray hover does NOT break lock
        arbiter.recordManualOverride(SmartRouteTarget.remote(hostId), t)
        val lockHeld = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 1_000L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.OFF,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t + 900L,
                    lastStrongPointerMs = t + 900L,
                    lastConfirmedHoverMs = 0L,
                    lastKind = LocalPointerKind.HOVER,
                ),
                devices = listOf(hostCandidate(t + 1_000L)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.remote(hostId), lockHeld.target)
        assertEquals(DecisionReason.MANUAL_OVERRIDE, lockHeld.reason)
        assertFalse(lockHeld.shouldSwitch)

        // Confirmed sustained hover breaks manual lock and switches to LOCAL
        val lockBrokenByHover = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 1_500L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.OFF,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t + 1_450L,
                    lastStrongPointerMs = t + 1_450L,
                    lastConfirmedHoverMs = t + 1_450L,
                    lastKind = LocalPointerKind.HOVER,
                ),
                devices = listOf(hostCandidate(t + 1_500L)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, lockBrokenByHover.target)
        assertEquals(DecisionReason.LOCAL_POINTER, lockBrokenByHover.reason)
        assertTrue(lockBrokenByHover.shouldSwitch)

        // Explicit click also breaks manual lock and switches to LOCAL
        arbiter.recordManualOverride(SmartRouteTarget.remote(hostId), t + 2_000L)
        val lockBrokenByClick = arbiter.evaluate(
            SmartRoutingInput(
                nowMs = t + 3_000L,
                enabled = true,
                currentTarget = SmartRouteTarget.remote(hostId),
                attentionRunState = AttentionRunState.OFF,
                attentionDirection = AttentionDirection.FOCUSED,
                local = LocalActivitySnapshot(
                    lastPointerMs = t + 2_900L,
                    lastStrongPointerMs = t + 2_900L,
                    lastClickOrScrollMs = t + 2_900L,
                    lastKind = LocalPointerKind.CLICK,
                ),
                devices = listOf(hostCandidate(t + 3_000L)),
                useCamera = false,
            ),
        )
        assertEquals(SmartRouteTarget.LOCAL, lockBrokenByClick.target)
        assertEquals(DecisionReason.LOCAL_POINTER, lockBrokenByClick.reason)
        assertTrue(lockBrokenByClick.shouldSwitch)
    }
}
