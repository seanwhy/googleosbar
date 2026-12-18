package com.meridian11.books.bentobar.compose

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.meridian11.books.bentobar.bar.Act
import com.meridian11.books.bentobar.bar.Box
import com.meridian11.books.bentobar.bar.Elf
import com.meridian11.books.bentobar.bar.HolidayGeometry
import com.meridian11.books.bentobar.bar.HolidayLayerRules
import com.meridian11.books.bentobar.bar.HolidayPaint
import com.meridian11.books.bentobar.bar.SnowField
import com.meridian11.books.bentobar.bar.Snowman
import com.meridian11.books.bentobar.bar.Visit
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.min
import kotlin.random.Random

/**
 * What the holiday painter draws of Thomas's acts (docs/design/2.5/acts.md, "Drawing") lies inside the boxes the layer
 * counts for its windows (`HolidayGeometry`, `HolidayLayerRules.acts`): a window is up only while something is drawn in
 * it, so a part drawn outside its character's box would be cut off at a window's edge, or drawn in a window that isn't
 * up. Each act is played through by the real rules and drawn on Android's Canvas frame by frame, and every pixel drawn is
 * checked. Each also draws something at all.
 *
 * With the environment variable `BENTOBAR_PICTURES` naming a directory, the poses and the cast are written there as
 * PNGs, to look at beside the design board.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [37])
class HolidayPaintTest {
    /** The board's screen: 1280 by 528 below a status bar of [TOP] px, its ground above a 52 px taskbar. */
    private val width = 1280
    private val climbH = 528f
    private val ground = climbH - 52f
    private val frame = 1f / 30f

    private class Fixed(private val value: Float) : Random() {
        override fun nextBits(bitCount: Int) = 0
        override fun nextFloat() = value
    }

    private fun side(density: Float) = min(width * 0.17f, 300f * density)

    private fun windows(density: Float) = HolidayGeometry.of(Box(0, 0, width, TOP + climbH.toInt()), TOP, 52, density)

    private fun visit(random: Random = Fixed(0.99f), density: Float = 1.5f) =
        Visit(width.toFloat(), climbH, side(density), density, random).apply { ground(ground) }

    private val bitmap = Bitmap.createBitmap(width, TOP + climbH.toInt(), Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val pixels = IntArray(bitmap.width * bitmap.height)

    /**
     * Draws [v] and [kept] as one full-screen window would (the effects' frame starts [TOP] px down), and checks every
     * pixel drawn against Thomas's box, the actors' boxes and the little snow the acts throw about; [what] names the
     * moment in a failure. Returns how many pixels were drawn.
     */
    private fun check(v: Visit?, kept: Snowman?, what: String): Int {
        bitmap.eraseColor(Color.TRANSPARENT)
        HolidayPaint.acts(canvas, v, kept, 0f, TOP.toFloat())
        val s = HolidayLayerRules.Scene().apply { access = true; shows = true }
        val g = windows(v?.density ?: kept?.density ?: 1.5f)
        HolidayLayerRules.acts(s, v, kept, g, screenLeft = 0)
        val e = v?.elf?.takeIf { !it.gone && !it.riding }
        if (e != null) s.thomas(HolidayGeometry.thomas(e.x, e.y, e.density, 0, TOP)) else s.thomas(null)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        var drawn = 0
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            if (Color.alpha(pixels[y * bitmap.width + x]) == 0) continue
            drawn++
            val px = Box(x, y, x + 1, y + 1)
            if (s.thomasIn(px) || s.actorIn(px) || nearBits(v, x, y)) continue
            fail("$what: a pixel drawn at $x, $y lies in no box (Thomas ${e?.pose}, act ${v?.act})")
        }
        return drawn
    }

    /** A puff or a clump the acts threw is drawn around its middle, as far as its radius and rim. */
    private fun nearBits(v: Visit?, x: Int, y: Int): Boolean {
        v ?: return false
        val fx = x + 0.5f
        val fy = y + 0.5f - TOP
        for (p in v.puffs) if (kotlin.math.hypot(fx - p.x, fy - p.y) <= p.r + 1.5f) return true
        for (c in v.clumps) if (kotlin.math.hypot(fx - c.x, fy - c.y) <= c.r + 1.5f) return true
        return false
    }

    /** Steps [v] until [until], at most [most] seconds, checking every third frame. */
    private fun play(v: Visit, what: String, most: Float = 120f, kept: Snowman? = null, until: (Visit) -> Boolean) {
        var t = 0f
        var n = 0
        while (!until(v)) {
            assertTrue("$what: not within $most s", t < most)
            v.step(frame)
            t += frame
            if (n++ % 3 == 0) check(v, kept, "$what at ${"%.2f".format(t)} s")
        }
    }

    @Test fun thomasInEveryPoseStaysInHisBox() {
        for (density in listOf(1.5f, 3f)) for (facing in listOf(1, -1)) {
            for ((name, e) in poses(density, facing)) {
                bitmap.eraseColor(Color.TRANSPARENT)
                HolidayPaint.elf(canvas, e, 0f, TOP.toFloat())
                val box = HolidayGeometry.thomas(e.x, e.y, density, 0, TOP)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                var drawn = 0
                for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                    if (Color.alpha(pixels[y * bitmap.width + x]) == 0) continue
                    drawn++
                    if (x < box.left || x >= box.right || y < box.top || y >= box.bottom)
                        fail("$name facing $facing at $density: a pixel at $x, $y outside $box")
                }
                assertTrue("$name draws him", drawn > 100)
            }
        }
    }

    /** Thomas in each of his poses, at 640, 300 of the effects' frame, by the moves the acts make. */
    private fun poses(density: Float, facing: Int): List<Pair<String, Elf>> {
        val k = density / 1.5f
        fun elf(at: Float = 640f, set: Elf.() -> Unit): Elf = Elf(width.toFloat(), climbH, density).apply {
            ground(300f)
            walkTo(at, 1f, speed = 10_000f)
            walkTo(at + facing, 0.001f)
            set()
        }
        return listOf(
            "walk" to elf { walkTo(800f * facing + 640f, 0.1f) },
            "run" to elf { runTo(640f + facing * 500f, 0.07f) },
            "surprised" to elf { notice(0.12f, -facing) },
            "surprised, the bubble at its biggest" to elf { notice(0.16f, -facing) },
            "climb" to elf { climbTo(100f, facing, 0.3f) },
            "cling" to elf { climbTo(100f, facing, 0.3f); notice(0.2f, facing) },
            "hop" to elf { hopIn(640f, facing, 0.5f) },
            "cheer" to elf { cheer(facing) },
            "push" to elf { reachFor(Elf.Pose.PUSH, facing, 640f + facing * 14f * k, 300f - 8f * k) },
            "pack" to elf { reachFor(Elf.Pose.PACK, facing, 640f + facing * 9f * k, 300f - 15f * k) },
            "lift" to elf { reachFor(Elf.Pose.LIFT, facing, 640f + facing * 4f * k, 300f - 38f * k) },
            "reach high" to elf { reachFor(Elf.Pose.REACH, facing, 640f + facing * 12f * k, 300f - 50f * k, hop = 6f * k) },
            "await" to elf { await(facing, -0.22f) },
            "nap" to elf { napNow() },
        ) + listOf(0f, 0.2f, 0.35f, 0.45f, 0.55f, 0.65f, 0.72f, 0.8f, 0.9f).map { p ->
            "shovel at $p" to elf { dig(facing, p, 1f, if (p > 0.38f && p < 0.72f) 4.4f else 0f) }
        } + listOf(
            "shovel coming out" to elf { dig(facing, 0.9f, 0.4f, 0f) },
        )
    }

    @Test fun santasPickupStaysInTheBoxesTheLayerCounts() {
        for (density in listOf(1.5f, 2f)) {
            // Sent home as he walks in near the left: the sleigh comes down the right, and leaves up the left.
            val v = visit(density = density)
            play(v, "walking in") { it.elf.x >= 100f }
            v.goHome()
            play(v, "Santa from the right at $density") { it.gone }
            // Near the right: down the left, and up the right.
            val w = visit(density = density)
            play(w, "walking right") { it.elf.x >= 1100f }
            w.goHome()
            play(w, "Santa from the left at $density") { it.gone }
        }
    }

    @Test fun theReindeerChaseStaysInTheBoxes() {
        for (density in listOf(1.5f, 2f)) {
            val v = visit(density = density)
            v.stage(Act.DEER)
            play(v, "the chase at $density") { it.deer != null }
            play(v, "the chase at $density") { it.deer == null && it.act == null }
            // And Santa coming in the middle of a chase: the reindeer turns back.
            val w = visit(density = density)
            w.stage(Act.DEER)
            play(w, "a chase") { it.deer != null && it.deer!!.mode == com.meridian11.books.bentobar.bar.Reindeer.Mode.WAIT }
            w.goHome()
            play(w, "Santa during a chase") { it.gone }
        }
    }

    @Test fun theSnowmanStaysInItsBoxesBuiltAndMelting() {
        for (density in listOf(1.5f, 2f)) for (hat in listOf(true, false)) {
            // Fixed(0.99): a hat; Fixed(0.3): a scarf.
            val v = visit(random = Fixed(if (hat) 0.99f else 0.3f), density = density)
            v.stage(Act.SNOWMAN)
            play(v, "building at $density") { it.act == Act.SNOWMAN }
            play(v, "building at $density") { it.act == null }
            val sm = v.snowman!!
            assertTrue(sm.standing)
            // Melting, after the visit: the layer keeps it.
            for (m in listOf(0.2f, 0.5f, 0.8f, 0.97f)) {
                sm.advance((m - sm.melt) * Snowman.MELT_S.toFloat(), melting = true)
                assertTrue(check(null, sm, "melted to $m at $density") > 50)
            }
        }
        // Santa during the build leaves a half-built one, and a second ball beside it.
        val v = visit()
        v.stage(Act.SNOWMAN)
        play(v, "the second ball") { sm -> sm.snowman.let { it != null && it.base.r > 0f && it.mid.r == 0f && it.ballOut && it.ballR > 6f } }
        v.goHome()
        play(v, "Santa during the build") { it.gone }
        val left = v.snowman!!
        assertTrue(left.looseR > 0f)
        assertTrue(check(null, left, "half built") > 50)
    }

    @Test fun shovellingStaysInTheBoxes() {
        for (density in listOf(1.5f, 2f)) {
            val v = visit(density = density)
            val field = SnowField(width.toFloat(), climbH, side(density), density, Random(3)).apply {
                ground(ground)
                fill()
            }
            v.drift = field
            // Well away from the edge, so that a stretch of drift lies between him and it.
            play(v, "walking in") { it.elf.x >= 300f }
            v.stage(Act.SHOVEL)
            play(v, "shovelling at $density") { it.act == Act.SHOVEL }
            play(v, "shovelling at $density") { it.act == null }
        }
    }

    /** With `BENTOBAR_PICTURES`, the poses and the cast, three times the board's size, to look at beside the board. */
    @Test fun pictures() {
        val dir = System.getenv("BENTOBAR_PICTURES")?.takeIf { it.isNotBlank() }?.let { File(it) } ?: return
        dir.mkdirs()
        val sheet = Bitmap.createBitmap(1800, 1500, Bitmap.Config.ARGB_8888)
        val c = Canvas(sheet)
        c.drawColor(0xFFE9EEEC.toInt())
        val all = poses(1.5f, 1)
        for ((i, pose) in all.withIndex()) {
            c.save()
            // His feet on each cell's line, wherever the pose put him.
            c.translate((i % 8) * 220f + 110f - 3f * pose.second.x, (i / 8) * 300f + 260f - 3f * (TOP + pose.second.y))
            c.scale(3f, 3f)
            HolidayPaint.elf(c, pose.second, 0f, TOP.toFloat())
            c.restore()
        }
        File(dir, "holiday-poses.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // The chase, the pickup and the build: a frame every so often, three times the board's size, around who acts.
        val shots = listOf<Triple<String, (Visit) -> Unit, (Visit) -> Pair<Float, Float>>>(
            Triple("deer", { v -> v.stage(Act.DEER) }, { v -> v.deer?.let { it.x to it.y - 20f } ?: (v.elf.x to v.elf.y - 30f) }),
            Triple("santa", { v -> repeat(240) { v.step(frame) }; v.goHome() }, { v -> v.sleigh?.body?.let { it.x to it.y - 30f } ?: (v.elf.x to v.elf.y) }),
            Triple("snowman", { v -> v.stage(Act.SNOWMAN) }, { v -> v.elf.x to v.elf.y - 25f }),
        )
        for ((name, start, focus) in shots) {
            val v = visit(random = Fixed(0.3f))
            start(v)
            val page = Bitmap.createBitmap(1800, 1500, Bitmap.Config.ARGB_8888)
            val pc = Canvas(page)
            pc.drawColor(0xFF24384A.toInt())
            var n = 0
            var t = 0f
            var next = 0f
            while (!v.gone && t < 90f && n < 30) {
                v.step(frame)
                t += frame
                if (t >= next) {
                    next = t + if (name == "santa") 0.4f else 1.2f
                    val (fx, fy) = focus(v)
                    pc.save()
                    pc.clipRect((n % 6) * 300f, (n / 6) * 300f, (n % 6) * 300f + 298f, (n / 6) * 300f + 298f)
                    pc.translate((n % 6) * 300f + 150f - 3f * fx, (n / 6) * 300f + 150f - 3f * (TOP + fy))
                    pc.scale(3f, 3f)
                    HolidayPaint.acts(pc, v, null, 0f, TOP.toFloat())
                    pc.restore()
                    n++
                }
                if (name == "snowman" && v.act == null && t > 5f) break
            }
            File(dir, "holiday-$name.png").outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private companion object {
        const val TOP = 40
    }
}
