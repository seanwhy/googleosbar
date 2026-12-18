package com.meridian11.books.bentobar.bar

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * One bulb of the strand: it hangs from the wire at [x], [y] (where its cap starts) in [color] (0xAARRGGBB). [glow] is
 * how lit it is now, 0.55 to 1; [alpha] the glass's opacity, 0.45 + 0.55 of the glow, so never off and never a flash.
 */
class Bulb internal constructor(val x: Float, val y: Float, val color: Int, private val pace: Float, private val phase: Float) {
    var glow = 1f
        private set
    var alpha = 1f
        private set

    internal fun at(t: Float) {
        glow = 0.55f + 0.45f * (0.5f + 0.5f * sin(t * pace + phase))
        alpha = 0.45f + 0.55f * glow
    }
}

/**
 * String lights (docs/design/2.4/holiday.md, "The pure rules"), from the board's demo: a bulb every 32 dp on a wire
 * that sags 9 dp over each span of 160 dp, under the status bar, each bulb twinkling slowly in its own time (0.5 to 1.4
 * radians a second) and never flashing; [colors] take turns along it ([CLASSIC], [WARM] or [MINT]). The frame is the
 * lights window's: x from the screen's left edge, y from its top, in px; [density] px per dp.
 */
class LightsStrand(val width: Float, val density: Float, val colors: List<Int>, random: Random = Random.Default) {
    private var t = 0f

    /** The bulbs from left to right, the first 12 dp in. */
    val bulbs: List<Bulb> = buildList {
        val palette = colors.ifEmpty { CLASSIC }
        var x = FIRST_DP * density
        var i = 0
        while (x < width) {
            add(Bulb(x, wireY(x), palette[i % palette.size], 0.5f + random.nextFloat() * 0.9f, random.nextFloat() * TURN))
            x += EVERY_DP * density
            i++
        }
    }.onEach { it.at(0f) }

    /** Where the wire is at [x]: [TOP_DP] at each span's ends, [SAG_DP] lower in its middle. */
    fun wireY(x: Float): Float {
        val span = SPAN_DP * density
        val u = (x % span) / span
        return (TOP_DP + 4f * SAG_DP * u * (1f - u)) * density
    }

    /** Moves the twinkle on by [dt] seconds. */
    fun step(dt: Float) {
        t += if (dt.isNaN()) 0f else dt.coerceIn(0f, LONGEST_STEP)
        for (i in bulbs.indices) bulbs[i].at(t)
    }

    companion object {
        const val FIRST_DP = 12f
        const val EVERY_DP = 32f
        const val SPAN_DP = 160f
        const val SAG_DP = 9f
        /** The wire's highest, just under the window's top so its line isn't cut. */
        const val TOP_DP = 1f
        private const val TURN = (2 * PI).toFloat()

        /** Red, green, gold and blue. */
        val CLASSIC = listOf(0xFFE5484D.toInt(), 0xFF46A758.toInt(), 0xFFF5B83D.toInt(), 0xFF3E8EDE.toInt())
        /** One warm white. */
        val WARM = listOf(0xFFFFD59A.toInt())
        /** BentoBar mint: the icon's greens. */
        val MINT = listOf(0xFFA6D3C6.toInt(), 0xFFF2FAF7.toInt(), 0xFF82BEAE.toInt(), 0xFFCDE7DE.toInt())
    }
}
