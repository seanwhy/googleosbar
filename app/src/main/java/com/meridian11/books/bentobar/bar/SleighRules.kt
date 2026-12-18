package com.meridian11.books.bentobar.bar

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Santa's sleigh and its two reindeer (docs/design/2.5/acts.md, "2 · Santa takes him home"), from the board's
 * `sleighStep`, `routeIn` and `routeOut`: down the side farther from Thomas ([from]), along the band to [stopX], and,
 * once he is in and the goodbye is over, on the way it heads ([heading]) and up the other side, out of sight above the
 * top. No Android types; a [Visit] makes it and steps it, and the painter draws the team at [body], [near] and [lead].
 *
 * The path is a cubic swoop down a side, then straight along the band 3 px over the ground. In side widths from the edge
 * and px of height, the swoop's points are (-0.5, 60 above the top), (0.3, a quarter of the ground's height), (0.15,
 * the band) and (1.15, the band): so the only part of it in the middle of the screen is its foot, a few px over the
 * ground. It is built again whenever the ground moved, from the eased ground, so a move mid-swoop is followed. It comes
 * at max(300 px a second, W / 3.2 s), slowing within 110 px of the stop as `top·√(left / 110)`, never under 14; it
 * leaves speeding up to max(420, W / 2.6 s) over 0.9 s, and is [gone] 30 px past the swoop's end.
 *
 * The stop keeps the whole team on the screen, from the sleigh's back (30 px behind its middle) to the lead's nose (124
 * ahead): where Thomas stands if he can be met there, else as near as it may, and he walks to [seatX].
 *
 * One change from the board: when the stop is so near the side it leaves by that the team's lead stands past the foot
 * of that side's swoop, the swoop out starts at the lead instead and lies that much farther out. The board's path went
 * back along the band first, which put the reindeer behind the sleigh. The board's px times density / 1.5.
 */
class Sleigh internal constructor(val screenW: Float, val side: Float, val density: Float, thomasX: Float, ground: Float) {
    enum class Mode { IN, STOPPED, OUT, GONE }

    /** Where one of the team is on the path: its runners' or hooves' middle, its tilt to the path, and up in the air. */
    class Place internal constructor() {
        var x = 0f
            internal set
        var y = 0f
            internal set
        /** Its tilt to the path's tangent, as drawn facing the [heading], in rad: never past 0.5 either way. */
        var tilt = 0f
            internal set
        /** Above the band: the reindeer fly; on it, they gallop (or stand while it is stopped). */
        var air = false
            internal set
    }

    private val k = density / 1.5f

    /** The side it comes down: 1 the right, -1 the left; the one farther from Thomas. */
    val from = if (thomasX < screenW / 2) 1 else -1
    /** The way it heads along the band, and the side it leaves by. */
    val heading = -from
    /** Where the sleigh's middle stops on the band. */
    val stopX: Float = run {
        val lo = if (heading > 0) TEAM_BACK + 4f else TEAM_FRONT + 4f
        val hi = if (heading > 0) TEAM_FRONT + 4f else TEAM_BACK + 4f
        max(lo * k, min(screenW - hi * k, thomasX - heading * SEAT * k))
    }
    /** Where Thomas hops in from: [SEAT] px ahead of its middle. */
    val seatX: Float get() = stopX + heading * SEAT * k

    var mode = Mode.IN
        private set
    /** Seconds since it came: the team gallops by it, at 9 rad a second. */
    var t = 0f
        private set
    /** Seconds into the goodbye (Santa waves), or -1. */
    var bye = -1f
        internal set
    /** Thomas is in: it draws him, in his sit pose at the seat. */
    var rider = false
        internal set

    /** The sleigh, the near reindeer 54 px ahead of it, and the lead 100 px ahead. */
    val body = Place()
    val near = Place()
    val lead = Place()

    val stopped: Boolean get() = mode == Mode.STOPPED
    val gone: Boolean get() = mode == Mode.GONE

    /** How far along the path the sleigh is, and how fast it goes. */
    private var s = 0f
    private var v = 0f
    private var gy = ground

    // The path as a polyline, made once and filled in place: up to 41 points of swoop and three straight ones.
    private val px = FloatArray(POINTS + 3)
    private val py = FloatArray(POINTS + 3)
    private val cum = FloatArray(POINTS + 3)
    private var n = 0
    /** Along the path in: the stop. Along the path out: gone. */
    private var stopAt = 0f
    private var endAt = 0f

    init {
        build()
        place()
    }

    /** Moves it on by [dt] over the visit's (eased) [ground]. */
    internal fun advance(dt: Float, ground: Float) {
        if (gone) return
        t += dt
        if (ground != gy) {
            gy = ground
            build()
            if (mode == Mode.STOPPED) s = stopAt
        }
        when (mode) {
            Mode.IN -> {
                val top = max(FLY * k, screenW / IN_S)
                val left = stopAt - s
                v = if (left < BRAKE * k) max(SLOWEST * k, top * sqrt(max(0f, left) / (BRAKE * k))) else top
                s = min(stopAt, s + v * dt)
                if (stopAt - s < CLOSE) {
                    s = stopAt
                    v = 0f
                    mode = Mode.STOPPED
                }
            }
            Mode.OUT -> {
                val top = max(OUT * k, screenW / OUT_S)
                v = min(top, v + top / ACCEL_S * dt)
                s += v * dt
                if (s >= endAt) mode = Mode.GONE
            }
            else -> {}
        }
        place()
    }

    /** Thomas is in and the goodbye is over: off it goes. */
    internal fun leave() {
        if (mode != Mode.STOPPED) return
        mode = Mode.OUT
        s = 0f
        v = 0f
        build()
        place()
    }

    /** The path for the [mode] it is in, from the eased ground [gy]. */
    private fun build() {
        val band = gy - HOVER * k
        n = 0
        if (mode == Mode.IN || mode == Mode.STOPPED) {
            // Down the far side, along the band to the stop, and on (where the reindeer ahead of it stand).
            swoop(from, band, 0f, reversed = false)
            add(stopX, band)
            stopAt = cum[n - 1]
            add(stopX + heading * AHEAD * k, band)
        } else {
            // From the stop along the band and up the side it heads for, out of sight above the top; on past the end.
            add(stopX, band)
            val foot = if (heading > 0) screenW - SWOOP_X[3] * side else SWOOP_X[3] * side
            val lead = stopX + heading * TEAM_LEAD * k
            // The swoop's foot moved out to the lead if it stands past it: the band runs on to there.
            val shift = heading * max(0f, heading * (lead - foot))
            swoop(heading, band, shift, reversed = true)
            endAt = cum[n - 1] + PAST * k
            val dx = px[n - 1] - px[n - 2]
            val dy = py[n - 1] - py[n - 2]
            val len = max(1e-3f, hypot(dx, dy))
            add(px[n - 1] + dx / len * AHEAD * k, py[n - 1] + dy / len * AHEAD * k)
        }
    }

    /** The swoop down the side at [edge] (-1 left, 1 right) from above the top to the [band], moved [shift] px along. */
    private fun swoop(edge: Int, band: Float, shift: Float, reversed: Boolean) {
        val x0 = sideX(edge, 0, shift)
        val x1 = sideX(edge, 1, shift)
        val x2 = sideX(edge, 2, shift)
        val x3 = sideX(edge, 3, shift)
        val y0 = -ABOVE * k
        val y1 = TOP_SHARE * gy
        for (j in 0..POINTS - 1) {
            val i = if (reversed) POINTS - 1 - j else j
            val t = i / (POINTS - 1f)
            val u = 1f - t
            val a = u * u * u
            val b = 3f * u * u * t
            val c = 3f * u * t * t
            val d = t * t * t
            add(a * x0 + b * x1 + c * x2 + d * x3, a * y0 + b * y1 + (c + d) * band)
        }
    }

    private fun sideX(edge: Int, i: Int, shift: Float) =
        (if (edge < 0) SWOOP_X[i] * side else screenW - SWOOP_X[i] * side) + shift

    private fun add(x: Float, y: Float) {
        px[n] = x
        py[n] = y
        cum[n] = if (n == 0) 0f else cum[n - 1] + hypot(x - px[n - 1], y - py[n - 1])
        n++
    }

    private fun place() {
        put(body, s)
        put(near, s + TEAM_NEAR * k)
        put(lead, s + TEAM_LEAD * k)
    }

    /** [p] at [along] the path (past its end, along its last piece). */
    private fun put(p: Place, along: Float) {
        var i = 1
        while (i < n - 1 && cum[i] < along) i++
        val len = cum[i] - cum[i - 1]
        val u = if (len > 0f) (along - cum[i - 1]) / len else 0f
        val dx = px[i] - px[i - 1]
        val dy = py[i] - py[i - 1]
        p.x = px[i - 1] + dx * u
        p.y = py[i - 1] + dy * u
        p.tilt = atan2(dy, heading * dx).coerceIn(-TILT_MOST, TILT_MOST)
        p.air = p.y < gy - HOVER * k - AIR * k
    }

    companion object {
        // The board's numbers, in its px (1.5 per dp), px a second and seconds.
        const val FLY = 300f
        const val IN_S = 3.2f
        /** It slows within this many px of the stop. */
        const val BRAKE = 110f
        const val SLOWEST = 14f
        /** Its runners above the ground. */
        const val HOVER = 3f
        const val OUT = 420f
        const val OUT_S = 2.6f
        /** It speeds up to its pace out over this many seconds. */
        const val ACCEL_S = 0.9f
        /** The near reindeer and the lead, ahead of the sleigh's middle. */
        const val TEAM_NEAR = 54f
        const val TEAM_LEAD = 100f
        /** The team's ends: the sleigh's back behind its middle, the lead's nose ahead of it. */
        const val TEAM_BACK = 30f
        const val TEAM_FRONT = 124f
        const val TILT_MOST = 0.5f
        /** Thomas's seat, ahead of the sleigh's middle. */
        const val SEAT = 9f
        /** The swoop's points across, in side widths from the edge. */
        private val SWOOP_X = floatArrayOf(-0.5f, 0.3f, 0.15f, 1.15f)
        /** The swoop starts this far above the top, and its second point at this share of the ground's height. */
        private const val ABOVE = 60f
        private const val TOP_SHARE = 0.25f
        /** Gone this far past the swoop's end. */
        private const val PAST = 30f
        /** The straight runs on past the path's ends, for the team ahead of the sleigh. */
        private const val AHEAD = 240f
        /** A reindeer this far above the band flies. */
        private const val AIR = 3f
        /** The swoop's points. */
        private const val POINTS = 41
        /** This close to the stop, in px, it is there. */
        private const val CLOSE = 0.5f
    }
}
