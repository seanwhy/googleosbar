package com.meridian11.books.bentobar.bar

import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * When the confetti goes off (docs/design/2.4/holiday.md, "The pure rules"): at 00:00:00 on 1 January by the device's
 * clock and time zone, and only if the layer shows at that moment. Nothing is saved up for later: a check that comes
 * more than [LATE_S] seconds after midnight (the screen was off, the bar hidden) fires nothing.
 */
object ConfettiRules {
    /** Bits in the burst. */
    const val BURST = 220
    /** The most bits in the air at once: the rain comes only while there are fewer. */
    const val MOST = 450
    /** Seconds of rain after the burst. */
    const val RAIN_S = 3f
    /** Seconds until the last bit is gone. */
    const val LASTS_S = 8f
    /** How late a check after midnight may come and still fire: a tick that came a little late. */
    const val LATE_S = 10L

    /**
     * Whether midnight on 1 January passed between the last check, [prev], and this one, [now] (local times, so a time
     * zone that changed is the new one's midnight), with the layer showing now. Each midnight lies between exactly one
     * pair of checks, so it fires once.
     */
    fun fires(prev: LocalDateTime, now: LocalDateTime, layerShows: Boolean): Boolean {
        if (!layerShows) return false
        val midnight = LocalDateTime.of(now.year, 1, 1, 0, 0)
        return prev.isBefore(midnight) && !now.isBefore(midnight) && !now.isAfter(midnight.plusSeconds(LATE_S))
    }
}

/**
 * One bit of confetti: its middle at [x], [y] in px, [size] long and half as wide, in [color] (0xAARRGGBB), turned by
 * [angle] radians and squashed to [squash] of its length as it spins (a flat bit seen edge on), at [alpha].
 */
class Bit internal constructor(
    x: Float,
    y: Float,
    internal var vx: Float,
    internal var vy: Float,
    val size: Float,
    val color: Int,
    private val rot: Float,
    internal var spin: Float,
    private val spinPace: Float,
    private val flutter: Float,
    private val phase: Float,
    internal var life: Float,
) {
    var x = x
        internal set
    var y = y
        internal set
    var angle = rot + spin * 0.3f
        private set
    var squash = cos(spin)
        private set
    val alpha: Float get() = life.coerceIn(0f, 1f)

    internal fun move(dt: Float, age: Float, k: Float) {
        vy += 260f * k * dt
        vx *= 0.35f.pow(dt)
        vy = min(vy, 120f * k + size * 6f)
        x += (vx + sin(age * flutter + phase) * 30f * k) * dt
        y += vy * dt
        spin += spinPace * dt
        life -= dt
        angle = rot + spin * 0.3f
        squash = cos(spin)
    }
}

/**
 * Confetti at midnight, from the board's New Year demo: [ConfettiRules.BURST] bits burst downward from the item's
 * place ([originX], [originY]), then three seconds of rain from the top across the [width] (while fewer than
 * [ConfettiRules.MOST] are in the air), and after eight seconds the last is gone ([done]). The frame is the confetti window's, which covers the screen below the status bar, in px;
 * a bit below [height] is gone. The board was drawn for 1.5 px per dp: its sizes and speeds are taken times [density] / 1.5.
 */
class Confetti(
    originX: Float,
    originY: Float,
    val width: Float,
    val height: Float,
    private val random: Random,
    val density: Float = 1.5f,
) {
    private val k = density / 1.5f
    private val live = ArrayList<Bit>(ConfettiRules.MOST)
    /** The bits in the air. */
    val bits: List<Bit> get() = live
    private var age = 0f
    private var owed = 0f

    /** Eight seconds passed: nothing is left, and the window can go. */
    val done: Boolean get() = age >= ConfettiRules.LASTS_S

    init {
        repeat(ConfettiRules.BURST) {
            val a = random.nextFloat() * PI.toFloat()
            val speed = (150f + random.nextFloat() * 520f) * k
            add(originX, originY, cos(a) * speed * 1.3f, sin(a) * speed * 0.55f, 6f + random.nextFloat() * 2f)
        }
    }

    /** Moves everything on by [dt] seconds, in slices of at most 0.05 s (see [inSlices]). */
    fun step(dt: Float) {
        inSlices(dt) { advance(it) }
        if (done) live.clear()
    }

    private fun advance(dt: Float) {
        if (done) return
        age += dt
        var kept = 0
        for (i in live.indices) {
            val b = live[i]
            b.move(dt, age, k)
            if (b.y > height + 12f * k || b.life <= 0f) continue
            live[kept++] = b
        }
        while (live.size > kept) live.removeAt(live.size - 1)
        if (age <= ConfettiRules.RAIN_S) {
            owed += RAIN_RATE * dt
            while (owed >= 1f) {
                owed -= 1f
                if (live.size >= ConfettiRules.MOST) continue
                // A bit of the rain is gone by the eighth second like the rest.
                val life = min(6f + random.nextFloat() * 2f, ConfettiRules.LASTS_S - age)
                add(random.nextFloat() * width, -8f * k, (random.nextFloat() - 0.5f) * 60f * k,
                    (40f + random.nextFloat() * 60f) * k, life)
            }
        }
    }

    private fun add(x: Float, y: Float, vx: Float, vy: Float, life: Float) {
        live += Bit(
            x, y, vx, vy,
            size = (5f + random.nextFloat() * 6f) * k,
            color = COLORS[random.nextInt(COLORS.size)],
            rot = random.nextFloat() * TURN,
            spin = random.nextFloat() * TURN,
            spinPace = 4f + random.nextFloat() * 8f,
            flutter = 2f + random.nextFloat() * 3f,
            phase = random.nextFloat() * TURN,
            life = life,
        )
    }

    companion object {
        /** Bits a second in the rain: the board's four a frame at 60. */
        const val RAIN_RATE = 240f
        private const val TURN = (2 * PI).toFloat()
        /** Red, green, gold, blue, mint, white and the bauble's gold. */
        val COLORS = intArrayOf(
            0xFFE5484D.toInt(), 0xFF46A758.toInt(), 0xFFF5B83D.toInt(), 0xFF3E8EDE.toInt(),
            0xFFA6D3C6.toInt(), 0xFFFFFFFF.toInt(), 0xFFE8B64A.toInt(),
        )
    }
}
