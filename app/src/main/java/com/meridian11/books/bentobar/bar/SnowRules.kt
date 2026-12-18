package com.meridian11.books.bentobar.bar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlin.random.Random

/**
 * One snowflake as it shows: its middle at [x], [y] and its radius [r], in the field's pixels; [alpha] its opacity (its
 * own, times the fade before a side window's inner edge); [star] a six-armed star rather than a dot, turned [turn]
 * radians. The rules move it in place, so no flake is made per frame, and the painter only reads it.
 */
class Flake internal constructor() {
    var x = 0f
        internal set
    var y = 0f
        internal set
    var r = 0f
        internal set
    var alpha = 1f
        internal set
    var star = false
        internal set
    var turn = 0f
        internal set

    /** Down, in px a second. */
    internal var fall = 0f
    /** How far it sways either way, in px. */
    internal var sway = 0f
    /** The sway's pace, in radians a second (a star turns at 0.6 of it). */
    internal var pace = 1f
    internal var phase = 0f
    /** Its own opacity, before the fade at the inner edge. */
    internal var own = 1f
    /** How much of the wind it takes: a big flake more. */
    internal var drag = 0f
}

/** A little snow thrown off the drift (the ground moved, or the sweep went by): it falls and is gone within a second. */
class Puff internal constructor(x: Float, y: Float, internal var vx: Float, internal var vy: Float, val r: Float, life: Float) {
    var x = x
        internal set
    var y = y
        internal set
    internal var life = life
    val alpha: Float get() = life.coerceIn(0f, 1f)
}

/**
 * Snow down the sides (docs/design/2.4/holiday.md, "The pure rules"), from the board's `Snow` demo: flakes that fall at
 * the screen's outer edges and the drift they build on the ground. No Android types; the layer steps it and
 * `HolidayPaint.snow` draws it in each window.
 *
 * The field's frame is the layer's: x from the screen's left edge, y from the status bar's lower edge (the top of the
 * side windows), in px. [width] is the screen's, [height] reaches the screen's bottom (the lowest a ground can be),
 * [side] is a side window's width, [density] px per dp. The board was drawn for 1.5 px per dp, so its lengths and speeds
 * are taken times density / 1.5 ([k]); the drift's own numbers are the spec's (12 dp at most, columns of 4 px).
 *
 * Flakes spawn within [side] of either edge, most of them near it (`side * rnd^1.4` in), sway, take a slow wind, fade
 * over the last 36 px before a side window's inner edge and die there. Those that reach the ground pile up in [drift]
 * while it snows and Settle is on. Once the snow stops it melts slowly, a full drift in twenty minutes as the board has
 * it; with Settle off it goes in about twenty seconds (0.9 px a second at 1.5 px per dp). It falls away in [puffs] when
 * the ground moves ([ground]), and [sweep] clears it from left to right. Thomas's acts see it as a [Drift]: the reindeer
 * paws it, the shovel and a rolling snowball take it up.
 */
class SnowField(val width: Float, val height: Float, val side: Float, val density: Float, val random: Random) : Drift {
    /** How much snow: flakes a second, and the most in flight. */
    enum class Amount(val rate: Float, val cap: Int) { LIGHT(12f, 50), STEADY(32f, 130), HEAVY(80f, 300) }

    /** Flakes a second while [falling]. */
    var rate = Amount.STEADY.rate
    /** The most flakes in flight; past it, the rate's flakes are let go. */
    var cap = Amount.STEADY.cap

    /** Sets [rate] and [cap] for one of Light, Steady and Heavy. */
    fun amount(a: Amount) {
        rate = a.rate
        cap = a.cap
    }

    /** New flakes come while it is true. A field is made because it snows, so it starts true. */
    var falling = true
    /** Snow that lands builds the drift ("Settle on the taskbar"). */
    var settle = true

    private val k = density / 1.5f
    private val live = ArrayList<Flake>()
    private val spare = ArrayList<Flake>()
    private val blown = ArrayList<Puff>()

    /** The flakes in flight. */
    val flakes: List<Flake> get() = live
    /** Snow thrown off the drift, falling. */
    val puffs: List<Puff> get() = blown

    /** The drift's height over each column of [COLUMN] px from the left, in px; column i stands at i * 4 + 2. */
    val drift = FloatArray(max(1, ceil(width / COLUMN).toInt()))
    /** The most each column holds: [DRIFT_DP] with a soft, uneven top. */
    private val most = FloatArray(drift.size) { i ->
        DRIFT_DP * density * (0.62f + 0.2f * sin(i * 0.21f) + 0.18f * sin(i * 0.047f + 1.3f))
    }

    /** Where the drift stands: the taskbar's top edge, or the screen's bottom with none. */
    var groundY = height
        private set

    /** A column of the drift is tall enough to be drawn. */
    var hasDrift = false
        private set

    /** Nothing falls or will, no drift and no puffs: nothing is left to draw, and the windows can go. */
    val idle: Boolean get() = !falling && live.isEmpty() && blown.isEmpty() && !hasDrift

    private var t = 0f
    private var owed = 0f
    /** The sweep's front, in px from the left, or below 0 with no sweep. */
    private var front = -1f

    /**
     * The ground is now at [y]. A ground that moved drops the drift (part of it as puffs, falling from where it was)
     * and the drift starts anew on the new edge, so no snow hangs where a taskbar was.
     */
    fun ground(y: Float) {
        if (abs(y - groundY) <= SAME_GROUND) return
        for (i in drift.indices) {
            if (drift[i] > 0.5f && random.nextFloat() < 0.5f) {
                blown += Puff(
                    i * COLUMN, groundY - drift[i], (random.nextFloat() - 0.5f) * 40f * k,
                    (20f + random.nextFloat() * 40f) * k, (1f + random.nextFloat() * 2f) * k, 1.2f,
                )
            }
            drift[i] = 0f
        }
        groundY = y
        hasDrift = false
        front = -1f
    }

    /** How far around its middle [f] is drawn, in px: a star's arms and the rim. The painter skips it beyond. */
    fun reach(f: Flake): Float = f.r * 1.6f + 2f * k

    /** How far around its middle [p] is drawn, in px, with its rim. */
    fun reach(p: Puff): Float = p.r + 1f

    /** Starts clearing the drift from left to right, in about a second, with puffs. */
    fun sweep() {
        front = 0f
    }

    /** How deep the drift is at [x]: its column's height, the nearest column's off the screen. */
    override fun depth(x: Float): Float = drift[column(x)]

    /** Each column whose middle (i * 4 + 2) is between [from] and [to] (either way round; the far end left out) keeps [keep]. */
    override fun take(from: Float, to: Float, keep: Float): Float {
        val lo = min(from, to)
        val hi = max(from, to)
        val first = max(0, ceil((lo - COLUMN / 2) / COLUMN).toInt())
        val end = min(drift.size, ceil((hi - COLUMN / 2) / COLUMN).toInt())
        var took = 0f
        for (i in first until end) {
            val left = drift[i] * keep
            took += drift[i] - left
            drift[i] = left
        }
        return took
    }

    /** Debug builds' staged look (`holiday stage drift`): the whole drift at once, every column as tall as it may be. */
    internal fun fill() {
        for (i in drift.indices) drift[i] = most[i]
        hasDrift = true
    }

    /** Moves everything on by [dt] seconds, in slices of at most 0.05 s (see [inSlices]). */
    fun step(dt: Float) = inSlices(dt) { advance(it) }

    private fun advance(dt: Float) {
        t += dt
        if (falling) {
            owed += rate * dt
            while (owed >= 1f) {
                owed -= 1f
                if (live.size < cap) live += spawn()
            }
        } else {
            owed = 0f
        }
        val wind = (8f * sin(t / 9f) + 4f * sin(t / 3.7f)) * k
        // The last flakes after the snow stops melt as they land.
        val builds = falling && settle
        var kept = 0
        for (i in live.indices) {
            val f = live[i]
            f.y += f.fall * dt
            f.x += (wind * f.drag + cos(t * f.pace + f.phase) * f.sway * f.pace) * dt
            val edge = edgeAlpha(f.x)
            val col = column(f.x)
            when {
                f.x < -10f * k || f.x > width + 10f * k || edge <= 0f -> spare += f
                f.y + f.r >= groundY - drift[col] -> {
                    if (builds) land(col, f.r)
                    spare += f
                }
                else -> {
                    f.alpha = f.own * edge
                    if (f.star) f.turn = t * 0.6f * f.pace
                    live[kept++] = f
                }
            }
        }
        while (live.size > kept) live.removeAt(live.size - 1)

        // Steeper than 1.1 px a column, it slides to the lower side.
        for (i in 0 until drift.size - 1) {
            val d = drift[i] - drift[i + 1]
            if (abs(d) > SLOPE) {
                val m = (d - sign(d) * SLOPE) * 0.3f
                drift[i] -= m
                drift[i + 1] += m
            }
        }
        val melt = when {
            !settle -> QUICK_MELT * k
            !falling -> DRIFT_DP * density / MELT_S
            else -> 0f
        }
        if (melt > 0f) for (i in drift.indices) drift[i] = max(0f, drift[i] - melt * dt)

        if (front >= 0f) {
            val next = front + width * 1.1f * dt
            val from = floor(front / COLUMN).toInt().coerceAtLeast(0)
            val to = min(drift.size, floor(next / COLUMN).toInt())
            for (i in from until to) {
                if (drift[i] > 0.5f && random.nextFloat() < 0.6f) {
                    blown += Puff(
                        i * COLUMN, groundY - drift[i], (40f + random.nextFloat() * 90f) * k,
                        -(40f + random.nextFloat() * 80f) * k, (1f + random.nextFloat() * 2f) * k, 1f,
                    )
                }
            }
            // Everything behind the front stays clear while it passes, what slid back into it too.
            for (i in 0 until to) drift[i] = 0f
            front = if (next >= width) -1f else next
        }

        fall(blown, dt, k)

        var any = false
        for (h in drift) if (h > SHOWS) {
            any = true
            break
        }
        hasDrift = any
    }

    /** A flake landed in column [col]: snow there and half as much on either side, less the fuller a column is. */
    private fun land(col: Int, r: Float) {
        put(col, r, 1f)
        if (col > 0) put(col - 1, r, 0.5f)
        if (col < drift.size - 1) put(col + 1, r, 0.5f)
    }

    private fun put(i: Int, add: Float, share: Float) {
        val m = most[i]
        if (drift[i] >= m) return
        drift[i] = min(m, drift[i] + add * share * max(0.05f, 1f - drift[i] / m))
    }

    private fun spawn(): Flake {
        val f = if (spare.isEmpty()) Flake() else spare.removeAt(spare.size - 1)
        val inward = side * random.nextFloat().pow(1.4f)
        f.x = if (random.nextFloat() < 0.5f) inward else width - inward
        f.y = -6f * k
        val r = 1.2f + random.nextFloat().pow(1.8f) * 2.6f
        f.r = r * k
        f.drag = r / 3f
        f.fall = (18f + r * 15f + random.nextFloat() * 10f) * k
        f.sway = (5f + random.nextFloat() * 16f) * k
        f.pace = 0.6f + random.nextFloat() * 1.4f
        f.phase = random.nextFloat() * TURN
        f.own = 0.7f + random.nextFloat() * 0.3f
        f.star = r > 3f && random.nextFloat() < 0.5f
        f.alpha = f.own * edgeAlpha(f.x)
        f.turn = 0f
        return f
    }

    /** 1 out at the edge, down to 0 at a side window's inner edge over the last 36 px (the board's). */
    private fun edgeAlpha(x: Float) = ((side - min(x, width - x)) / (FADE * k)).coerceIn(0f, 1f)

    private fun column(x: Float) = floor(x / COLUMN).toInt().coerceIn(0, drift.size - 1)

    companion object {
        /** A column of the drift, in px. */
        const val COLUMN = 4f
        /** The drift's tallest, in dp. */
        const val DRIFT_DP = 12f
        /** Seconds a full drift takes to melt once the snow stops (with Settle on): twenty minutes. */
        const val MELT_S = 1200f
        /** px a second at 1.5 px per dp the drift goes with Settle off. */
        const val QUICK_MELT = 0.9f
        /** The steepest the drift's top stands, in px a column. */
        const val SLOPE = 1.1f
        /** A column is drawn above this, in px. */
        const val SHOWS = 0.15f
        /** The fade before a side window's inner edge, in px at 1.5 px per dp. */
        const val FADE = 36f
        /** A ground that moved less than this, in px, has not moved. */
        const val SAME_GROUND = 0.5f
    }
}

/**
 * Snow in the bar (docs/design/2.4/holiday.md, "How things look"): the same flakes in a small field with no ground,
 * the strip's own, drifting down through it at about 12 dp a second and round again at the top. A flake every 26 dp or
 * so of the strip, each at 55 to 85% opacity, small and round; the strip draws them in its text color behind its items.
 * The field's frame is the strip's: x from its left end, y from its top, in px.
 */
class BarSnow(val width: Float, val height: Float, val density: Float, private val random: Random) {
    private val live = ArrayList<Flake>()
    /** The flakes, always the same number of them. */
    val flakes: List<Flake> get() = live
    private var t = 0f

    init {
        val n = max(2, (width / (SPACING_DP * density)).roundToInt())
        repeat(n) {
            val f = Flake()
            seed(f)
            f.y = -f.r + random.nextFloat() * (height + 2f * f.r)
            live += f
        }
    }

    /** Moves the flakes on by [dt] seconds, in slices of at most 0.05 s (see [inSlices]). */
    fun step(dt: Float) = inSlices(dt) { advance(it) }

    private fun advance(dt: Float) {
        t += dt
        for (i in live.indices) {
            val f = live[i]
            f.y += f.fall * dt
            f.x += cos(t * f.pace + f.phase) * f.sway * f.pace * dt
            if (f.x < -f.r) f.x += width + 2f * f.r else if (f.x > width + f.r) f.x -= width + 2f * f.r
            if (f.y - f.r > height) {
                seed(f)
                f.y = -f.r
            }
        }
    }

    private fun seed(f: Flake) {
        f.r = (1.3f + random.nextFloat() * 0.6f) * density
        f.x = random.nextFloat() * width
        f.fall = (10f + random.nextFloat() * 4f) * density
        f.sway = (1.5f + random.nextFloat() * 2.5f) * density
        f.pace = 0.6f + random.nextFloat()
        f.phase = random.nextFloat() * TURN
        f.own = 0.55f + random.nextFloat() * 0.3f
        f.alpha = f.own
        f.star = false
    }

    companion object {
        /** About one flake for this many dp of the strip, as on the board. */
        const val SPACING_DP = 26f
    }
}

private const val TURN = (2 * PI).toFloat()

/** Puffs fall at 160 px a second² (the board's, times [k]) and fade over about 0.6 s; the faded are let go. */
internal fun fall(puffs: ArrayList<Puff>, dt: Float, k: Float) {
    var alive = 0
    for (i in puffs.indices) {
        val p = puffs[i]
        p.life -= dt * 1.6f
        if (p.life <= 0f) continue
        p.vy += 160f * k * dt
        p.x += p.vx * dt
        p.y += p.vy * dt
        puffs[alive++] = p
    }
    while (puffs.size > alive) puffs.removeAt(puffs.size - 1)
}

/** The longest slice the effects are moved by at once, in seconds: a flake moves a few px at most. */
internal const val SLICE = 0.05f
/**
 * The longest step the effects take, in seconds. Frames that stopped (the layer was hidden, the device slept) count as
 * this much, so an effect comes back as it was; a drift alone, stepped twice a second, still melts in real time.
 */
internal const val LONGEST_STEP = 0.5f

/**
 * Runs [advance] over [dt] seconds in slices of at most [SLICE]; a [dt] beyond [LONGEST_STEP] counts as that, and one
 * below 0 (a clock set back) as nothing.
 */
internal inline fun inSlices(dt: Float, advance: (Float) -> Unit) {
    var left = if (dt.isNaN()) 0f else dt.coerceIn(0f, LONGEST_STEP)
    while (left > 1e-6f) {
        val slice = min(left, SLICE)
        advance(slice)
        left -= slice
    }
}
