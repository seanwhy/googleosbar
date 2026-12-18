package com.meridian11.books.bentobar.bar

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * Thomas's snowman (docs/design/2.5/acts.md, "4 · Builds a snowman"), from the board's `snowmanShape`, `partAt` and
 * `snowmanStep`: what stands of it, and how it melts. No Android types. A [Visit] builds it (its act moves the ball in the
 * making and puts on each ball and part) and steps it while the visit lasts; the layer keeps it after the visit and steps
 * it until it is [gone].
 *
 * It stands at [x], a tenth or so of the width from the side nearer to Thomas ([spotFor]), its foot sunk into the drift by
 * 0.6 of the drift's depth there ([footY]); [toward] points to the middle of the screen, the way its carrot points and its
 * top leans as it melts. It goes down or up whole with the one eased ground.
 *
 * It melts over 1200 s, but only while it is stepped `melting`: drawn, and Thomas gone home or no snow falling. At melt m
 * the radii shrink by 1 - 0.5m, the heights by 1 - 0.32m and the widths grow by 1 + 0.14m, and the upper balls lean
 * toward the middle by 0.3m of their height; at m = 1 it is gone.
 *
 * Where things are on the screen ([x], [footY], [ballX], [ballY], [looseX], [looseY]) is in px; its shape ([base], [mid],
 * [head], [ballR], [looseR], [partX] and [partY]) is in the board's px from the middle of its foot, for the painter to
 * draw times density / 1.5, as it draws Thomas.
 */
class Snowman(x: Float, val toward: Int, val density: Float, val hat: Boolean) {
    /** What it wears, put on in this order; a scarf or a hat last. */
    enum class Part { EYES, NOSE, MOUTH, BUTTONS, ARMS, SCARF, HAT }

    /** One ball as it stands: its middle ([cx], [cy]) from the foot's middle, radius [r], squashed to [rx] by [ry]; r 0: none. */
    class Ball internal constructor() {
        var cx = 0f
            internal set
        var cy = 0f
            internal set
        var rx = 0f
            internal set
        var ry = 0f
            internal set
        var r = 0f
            internal set
    }

    private val k = density / 1.5f

    /** Where it stands: the middle of its foot. */
    var x = x
        private set
    /** How far it has melted, 0 to 1. */
    var melt = 0f
        private set
    /** Thomas finished it, or Santa came while he built it: it stands as it is, and melts. */
    var built = false
        private set
    /** Melted away, or nothing of it was made: nothing is drawn. */
    var gone = false
        private set
    /** Built and not yet gone. */
    val standing: Boolean get() = built && !gone

    val base = Ball()
    val mid = Ball()
    val head = Ball()

    /** The drift it stands in, if Snow down the sides is on. */
    var drift: Drift? = null

    /** Where its foot is: the ground, less 0.6 of the drift's depth under it. */
    val footY: Float get() = footAt(x)

    /** The ball Thomas is making, rolling or lifting, or the head in his hands: drawn while [ballOut]. */
    var ballOut = false
        private set
    var ballX = 0f
        private set
    var ballR = 0f
        private set
    /** How far it has turned as it rolled, in rad. */
    var ballTurn = 0f
        private set
    /** Its middle: lifted [ballUp] board px above the drift's top, or above the ground while he holds it. */
    val ballY: Float get() = (if (ballHeld) eased else footAt(ballX)) - ballUp * k
    private var ballUp = 0f
    private var ballHeld = false

    /** A second ball Santa's coming left lying beside it ([looseR] 0 with none); it melts with it. */
    var looseX = 0f
        private set
    val looseR: Float get() = loose * (1f - 0.5f * melt)
    val looseY: Float get() = footAt(looseX) - looseR * k
    private var loose = 0f

    private var baseR = 0f
    private var midR = 0f
    private var headR = 0f
    private var parts = 0
    /** Seconds it has melted, counted finely: twenty minutes of small steps. */
    private var melted = 0.0

    private var target = 0f
    private var eased = 0f
    private var placed = false

    fun has(part: Part): Boolean = parts and (1 shl part.ordinal) != 0

    /** The ground is at [y]; the first is taken as it is, a later one it drops or rises to whole, as Thomas does. */
    fun ground(y: Float) {
        target = y
        if (!placed) {
            eased = y
            placed = true
        }
    }

    /** Moves it on by [dt] seconds, in slices (see [inSlices]); it melts only while [melting]. */
    fun step(dt: Float, melting: Boolean) {
        if (gone) return
        inSlices(dt) { advance(it, melting) }
    }

    internal fun advance(dt: Float, melting: Boolean) {
        if (gone) return
        val gap = target - eased
        if (abs(gap) > Elf.SETTLED) {
            val reach = (if (gap > 0f) Elf.DROP else Elf.HOP) * k * dt
            eased = if (abs(gap) <= reach) target else eased + sign(gap) * reach
        } else {
            eased = target
        }
        if (built && melting) {
            melted += dt
            melt = min(1.0, melted / MELT_S).toFloat()
            shape()
            if (melted >= MELT_S) {
                gone = true
                ballOut = false
            }
        }
    }

    /** The visit's one eased ground, [y], under it now. */
    internal fun groundAt(y: Float) {
        target = y
        eased = y
        placed = true
    }

    /** Where the ground is at [at] along the screen: 0.6 of the drift's depth into it. */
    internal fun footAt(at: Float): Float = eased - FOOT_SINK * (drift?.depth(at) ?: 0f)

    // ---- What a visit does with it -------------------------------------------------------------------------------------

    /** The ball in the making is at [at], its middle [up] above the drift (the ground if [held]), radius [r], turned [turn]. */
    internal fun ballAt(at: Float, up: Float, r: Float, turn: Float, held: Boolean) {
        ballOut = true
        ballX = at
        ballUp = up
        ballR = r
        ballTurn = turn
        ballHeld = held
    }

    /** The ball in the making is now its base, its middle ball or its head. */
    internal fun placeBall(r: Float) {
        when {
            baseR == 0f -> baseR = r
            midR == 0f -> midR = r
            else -> headR = r
        }
        ballOut = false
        shape()
    }

    internal fun put(part: Part) {
        parts = parts or (1 shl part.ordinal)
    }

    /** Thomas has finished it. */
    internal fun finish() {
        if (baseR == 0f) baseR = BASE_R
        if (midR == 0f) midR = MID_R
        if (headR == 0f) headR = HEAD_R
        for (p in Part.entries) if (p != (if (hat) Part.SCARF else Part.HAT)) put(p)
        ballOut = false
        built = true
        shape()
    }

    /**
     * Santa came while Thomas built it: it stays as built. A first ball of 4 px or more becomes its base where it lies;
     * a later ball of 3 px or more is left lying beside it. False if nothing of it stands, and it is [gone].
     */
    internal fun leave(): Boolean {
        if (baseR == 0f) {
            if (!ballOut || ballR < LEAST_BASE) {
                drop()
                return false
            }
            baseR = ballR
            x = ballX
        } else if (ballOut && ballR >= LEAST_LOOSE) {
            looseX = ballX
            loose = ballR
        }
        ballOut = false
        built = true
        shape()
        return true
    }

    /** It goes at once: nothing of it was made, or another takes its place. */
    internal fun drop() {
        gone = true
        ballOut = false
    }

    /** Where Thomas reaches to put [part] on: from the middle of its foot, on his side of it. */
    fun partX(part: Part): Float {
        val h = top()
        val c = if (mid.r > 0f) mid else base
        return when (part) {
            Part.EYES, Part.MOUTH -> h.cx + toward * 2f
            Part.NOSE -> h.cx + toward * 4f
            Part.BUTTONS -> c.cx + toward * 2f
            Part.ARMS -> c.cx + toward * c.rx
            Part.SCARF -> h.cx + toward * 3f
            Part.HAT -> h.cx
        }
    }

    fun partY(part: Part): Float {
        val h = top()
        val c = if (mid.r > 0f) mid else base
        return when (part) {
            Part.EYES -> h.cy - 1.2f
            Part.NOSE -> h.cy + 0.6f
            Part.MOUTH -> h.cy + 3f
            Part.BUTTONS -> c.cy
            Part.ARMS -> c.cy - 1f
            Part.SCARF -> h.cy + h.ry
            Part.HAT -> h.cy - h.ry - 3f
        }
    }

    private fun top() = if (head.r > 0f) head else if (mid.r > 0f) mid else base

    /** Its balls at the present melt. */
    private fun shape() {
        val m = melt
        val s = 1f - 0.5f * m
        val sq = 1f - 0.32f * m
        val wd = 1f + 0.14f * m
        val sag = 0.3f * m * toward
        size(base, baseR, s, sq, wd)
        base.cx = 0f
        base.cy = if (baseR > 0f) -base.ry + 1f else 0f
        size(mid, if (baseR > 0f) midR else 0f, s, sq, wd)
        mid.cy = if (mid.r > 0f) base.cy - base.ry - mid.ry + 3f * s else 0f
        mid.cx = if (mid.r > 0f) sag * (base.cy - mid.cy) else 0f
        size(head, if (mid.r > 0f) headR else 0f, s, sq, wd)
        head.cy = if (head.r > 0f) mid.cy - mid.ry - head.ry + 2.2f * s else 0f
        head.cx = if (head.r > 0f) sag * (base.cy - head.cy) else 0f
    }

    private fun size(b: Ball, r: Float, s: Float, sq: Float, wd: Float) {
        b.r = r * s
        b.rx = r * s * wd
        b.ry = r * s * sq
    }

    companion object {
        // The board's numbers, in its px (1.5 per dp) and seconds.
        /** Its spot, as a share of the width from the side nearer to Thomas. */
        const val SPOT = 0.11f
        const val BASE_R = 12f
        const val MID_R = 8.5f
        const val HEAD_R = 6f
        /** A ball starts this big. */
        const val BALL_START = 3f
        const val MELT_S = 1200.0
        /** Its foot sinks into the drift by this share of its depth. */
        const val FOOT_SINK = 0.6f
        /** Left by Santa's coming, a first ball this big is a base, a later one this big lies beside it. */
        const val LEAST_BASE = 4f
        const val LEAST_LOOSE = 3f

        /** Where Thomas builds it on a screen [screenW] wide while he is at [x]: 0.11 of the width from his nearer side. */
        fun spotFor(screenW: Float, x: Float): Float = if (x > screenW / 2) screenW - SPOT * screenW else SPOT * screenW

        /** Where its middle ball sits on its base, above the foot, as it is set down: before any melt. */
        internal const val MID_SEAT = BASE_R - 1f + BASE_R + MID_R - 3f
        /** Where its head's middle stands above the foot, as it is set down. */
        internal const val HEAD_SEAT = MID_SEAT + MID_R + HEAD_R - 2.2f
    }
}
