package com.meridian11.books.bentobar.bar

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The reindeer that drops by (docs/design/2.5/acts.md, "1 · Reindeer drops by"), from the board's `deerStep`: it comes
 * in from outside the far edge, waits at the foot of Thomas's side, and goes back the way it came. No Android types; a
 * [Visit] makes it and steps it, and the painter draws it at [x] on the ground [y], facing [facing].
 *
 * It comes at [pace]: a canter of 140 px a second, or across the screen in 6 s on a wide one. While Thomas is within its
 * reach (less than 80 px up) it stays 90 px behind him plus its 24 px nose, so the chase never catches him. It stops with
 * its nose 6 px from the edge it heads for, and waits 4.4 s: it looks up 0.6 s, paws twice for 0.55 s (a front hoof
 * scrapes the snow each time), puffs its breath 1.1 s, stares up 0.9 s and shakes its head 0.7 s. Then it turns and
 * canters off the far edge at the same pace, and is [gone] 50 px past it. The board's px times density / 1.5.
 */
class Reindeer internal constructor(val screenW: Float, val density: Float, heading: Int, ground: Float) {
    enum class Mode { COME, WAIT, LEAVE }

    private val k = density / 1.5f

    /** Its pace, in px a second. */
    val pace = max(CANTER * k, screenW / CROSS_S)

    /** Where its hooves stand along the screen: the middle of its body. */
    var x = if (heading < 0) screenW + OFF * k else -OFF * k
        private set
    /** The ground its hooves are on: the visit's one ground. */
    var y = ground
        private set
    /** 1 facing right, -1 facing left. */
    var facing = heading
        private set
    var mode = Mode.COME
        private set
    /** Its gait's phase, in rad: it goes by the ground covered, 0.085 rad a board px. */
    var stride = 0f
        private set
    /** How far its head is raised to look up at Thomas, 0 to 1. */
    var look = 0f
        private set
    /** How far through a paw at the snow, 0 to 1, or -1. */
    var paw = -1f
        private set
    /** How far through a puff of breath, 0 to 1, or -1. */
    var breath = -1f
        private set
    /** How far through shaking its head, 0 to 1, or -1. */
    var shake = -1f
        private set
    /** Off the screen and past it: the visit lets it go. */
    var gone = false
        private set

    /** It trots (it moved); else it stands. */
    val trotting: Boolean get() = speed > 1f
    val leaving: Boolean get() = mode == Mode.LEAVE
    /** Where the front hoof that paws comes down. */
    internal val hoofX: Float get() = x + facing * HOOF * k

    private var speed = 0f
    /** Seconds in this mode. */
    private var mt = 0f
    /** The paw (1 or 2) that scraped already, or 0. */
    private var kicked = 0

    /**
     * Moves it on by [dt]: toward Thomas at [thomasX], held back while he is [inReach], on the visit's [ground]. True on
     * the slice a front hoof scrapes the snow.
     */
    internal fun advance(dt: Float, thomasX: Float, inReach: Boolean, ground: Float): Boolean {
        if (gone) return false
        y = ground
        mt += dt
        var scraped = false
        when (mode) {
            Mode.COME -> {
                val stop = if (facing < 0) (NOSE + STOP) * k else screenW - (NOSE + STOP) * k
                var to = x + facing * pace * dt
                if (inReach) {
                    val keep = thomasX - facing * (GAP + NOSE) * k
                    to = if (facing < 0) max(to, min(x, keep)) else min(to, max(x, keep))
                }
                if (if (facing < 0) to <= stop else to >= stop) {
                    to = stop
                    mode = Mode.WAIT
                    mt = 0f
                }
                speed = if (dt > 0f) abs(to - x) / dt else 0f
                x = to
            }
            Mode.WAIT -> {
                speed = 0f
                var at = mt
                var i = 0
                while (i < WAIT.size && at >= WAIT[i]) {
                    at -= WAIT[i]
                    i++
                }
                val u = if (i < WAIT.size) at / WAIT[i] else 1f
                look = when (i) {
                    0 -> ease(u)
                    5 -> 1f - 0.7f * ease(u)
                    else -> 1f
                }
                paw = if (i == 1 || i == 2) u else -1f
                if (paw >= SCRAPE && kicked != i) {
                    kicked = i
                    scraped = true
                }
                breath = if (i == 3) u else -1f
                shake = if (i == 5) u else -1f
                if (i >= WAIT.size) turn(-facing)
            }
            Mode.LEAVE -> {
                x += facing * pace * dt
                speed = pace
                if (x < -OFF * k || x > screenW + OFF * k) gone = true
            }
        }
        stride += dt * speed / k * GAIT
        return scraped
    }

    /** Santa came: it turns and leaves by its nearer edge, if it isn't leaving already. */
    internal fun turnBack() {
        if (mode != Mode.LEAVE) turn(if (x < screenW / 2) -1 else 1)
    }

    private fun turn(way: Int) {
        mode = Mode.LEAVE
        facing = way
        mt = 0f
        look = 0f
        paw = -1f
        breath = -1f
        shake = -1f
    }

    companion object {
        // The board's numbers, in its px (1.5 per dp), px a second and seconds.
        /** It comes from, and is gone, this far outside an edge. */
        const val OFF = 50f
        const val CANTER = 140f
        /** Across the screen in this many seconds, if that is quicker than the canter. */
        const val CROSS_S = 6f
        /** It keeps this far behind Thomas while he is within its reach, plus its [NOSE]. */
        const val GAP = 90f
        /** Thomas is out of its reach this far up a side. */
        const val REACH = 80f
        /** From its middle to its nose. */
        const val NOSE = 24f
        /** Its nose stops this far from the edge. */
        const val STOP = 6f
        /** The paw's hoof, ahead of its middle. */
        const val HOOF = 14f
        /** How far through a paw the hoof scrapes the snow. */
        const val SCRAPE = 0.55f
        /** Its legs' phase per board px covered, in rad. */
        const val GAIT = 0.085f
        /** Its wait: look up, paw, paw, breath, stare, shake. */
        private val WAIT = floatArrayOf(0.6f, 0.55f, 0.55f, 1.1f, 0.9f, 0.7f)
    }
}
