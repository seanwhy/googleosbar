package com.meridian11.books.bentobar.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The level as the design draws it (docs/design/2.5/game.md, the drawing): the night sky, the decorative snow, the
 * chimney, the terrain, the sleigh with the hats of those home, the elves and the bits, on Android's Canvas. The sky and
 * the terrain are pictures kept until the size, the level or a cell changes.
 */
internal class GamePaint {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val blit = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val flakeArms = Path()
    private val oval = RectF()
    private var glow: RadialGradient? = null
    private var glowKey = 0f

    // The pictures kept, and what each was made for: compared field by field, so a frame makes no key.
    private var sky: Bitmap? = null
    private var skyW = 0f
    private var skyH = 0f
    private var skySeed = 0
    private var skyStill = false
    private var ground: Bitmap? = null
    private var groundGeneration = 0
    private var groundVersion = 0
    private var groundCell = 0f
    /** The ids of those home, whose hats peek over the sleigh's side: filled each frame, made anew only for a bigger level. */
    private var hats = IntArray(16)

    /** Draws [s]'s round into a [w] x [h] canvas, the level at 16:9 in the middle of a letterbox. */
    fun draw(c: Canvas, s: GameSession, w: Float, h: Float, still: Boolean) {
        val r = s.round
        val cs = min(w / GameRules.W, h / GameRules.H)
        val lw = cs * GameRules.W
        val lh = cs * GameRules.H
        val ox = (w - lw) / 2
        val oy = (h - lh) / 2
        val px = cs / GameEffects.PX
        fill.color = LETTERBOX
        c.drawRect(0f, 0f, w, h, fill)
        c.save()
        c.translate(ox, oy)
        c.clipRect(0f, 0f, lw, lh)
        c.drawBitmap(skyOf(lw, lh, s.index, still), 0f, 0f, null)
        if (!still) {
            fill.color = 0x8CFFFFFF.toInt()
            val e = s.effects
            for (i in e.flakes.indices) {
                val x = (GameEffects.flakeX(i) + sin(s.clock * 0.6f + e.flakes[i] * 9) * 0.01f) * lw
                c.drawCircle(x, e.flakes[i] * lh, GameEffects.flakeR(i) * px, fill)
            }
        }
        chimney(c, r, cs, px)
        c.drawBitmap(groundOf(r, s.generation, cs, px), 0f, 0f, null)
        sleigh(c, r.sleigh.x, r.sleigh.y, cs, px, s.clock, homeHats(r))
        elves(c, s, cs, px)
        bits(c, s.effects, cs, px)
        c.restore()
    }

    /** Fills [hats] with the ids of those in the sleigh, in the round's order; how many there are. */
    private fun homeHats(r: Round): Int {
        val elves = r.elves
        if (hats.size < elves.size) hats = IntArray(elves.size)
        var n = 0
        for (i in 0 until elves.size) {
            val e = elves[i]
            if (e.fate == Fate.HOME && e.act == Act.GONE) hats[n++] = e.id
        }
        return n
    }

    // ---- The sky and the terrain, kept as pictures

    private fun skyOf(w: Float, h: Float, seed: Int, still: Boolean): Bitmap {
        val kept = sky
        if (kept != null && skyW == w && skyH == h && skySeed == seed && skyStill == still) return kept
        sky?.recycle()
        val b = Bitmap.createBitmap(max(1, w.toInt() + 1), max(1, h.toInt() + 1), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val px = w / GameRules.W / GameEffects.PX
        fill.shader = LinearGradient(0f, 0f, 0f, h, SKY_TOP, SKY_FOOT, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, b.width.toFloat(), b.height.toFloat(), fill)
        fill.shader = null
        var r = 9301L + seed * 49297L
        fun rand(): Float { r = (r * 9301 + 49297) % 233280; return r / 233280f }
        repeat(STAR_COUNT) {
            val x = rand() * w
            val y = rand() * h * 0.6f
            val size = rand() * 1.3f + 0.4f
            fill.color = WHITE
            fill.alpha = ((0.35f + rand() * 0.5f) * 255).toInt()
            c.drawCircle(x, y, size * px, fill)
        }
        fill.alpha = 255
        fill.color = 0xE6F4F0DC.toInt()
        c.drawCircle(w * (0.62f + 0.05f * (seed % 3)), h * 0.16f, h * 0.045f, fill)
        path.reset()
        path.moveTo(0f, h * 0.62f)
        path.cubicTo(w * 0.2f, h * 0.5f, w * 0.36f, h * 0.58f, w * 0.52f, h * 0.52f)
        path.cubicTo(w * 0.7f, h * 0.46f, w * 0.86f, h * 0.54f, w, h * 0.5f)
        path.lineTo(w, h); path.lineTo(0f, h); path.close()
        fill.color = 0xFF2B4760.toInt()
        c.drawPath(path, fill)
        path.reset()
        path.moveTo(0f, h * 0.76f)
        path.cubicTo(w * 0.24f, h * 0.68f, w * 0.5f, h * 0.75f, w * 0.7f, h * 0.7f)
        path.cubicTo(w * 0.85f, h * 0.66f, w * 0.94f, h * 0.7f, w, h * 0.69f)
        path.lineTo(w, h); path.lineTo(0f, h); path.close()
        fill.color = 0xFF35546F.toInt()
        c.drawPath(path, fill)
        sky = b
        skyW = w
        skyH = h
        skySeed = seed
        skyStill = still
        return b
    }

    private fun groundOf(r: Round, generation: Int, cs: Float, px: Float): Bitmap {
        val kept = ground
        if (kept != null && groundGeneration == generation && groundVersion == r.version && groundCell == cs) return kept
        val w = max(1, (cs * GameRules.W).toInt() + 1)
        val h = max(1, (cs * GameRules.H).toInt() + 1)
        val b = ground?.takeIf { it.width == w && it.height == h }?.also { it.eraseColor(0) }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { ground?.recycle() }
        terrain(Canvas(b), r, cs, px)
        ground = b
        groundGeneration = generation
        groundVersion = r.version
        groundCell = cs
        return b
    }

    private fun shade(r: Round, v: Int, x: Int, y: Int): Int {
        if (v >= Cell.GIFT) return WRAP[v - Cell.GIFT]
        var d = 0
        while (d < 3 && r.cell(x, y - 1 - d) != Cell.AIR) d++
        return (if (v == Cell.ICE) ICE else SNOW)[d]
    }

    private fun terrain(c: Canvas, r: Round, cs: Float, px: Float) {
        // Whole pixels, no smoothing: rows of a block meet without a seam.
        val solid = Paint().apply { style = Paint.Style.FILL; isAntiAlias = false }
        for (y in 0 until GameRules.H) {
            var x = 0
            while (x < GameRules.W) {
                val v = r.cell(x, y)
                if (v == Cell.AIR) { x++; continue }
                val f = shade(r, v, x, y)
                var x2 = x + 1
                while (x2 < GameRules.W && r.cell(x2, y) == v && shade(r, v, x2, y) == f) x2++
                solid.color = f
                c.drawRect(floor(x * cs), floor(y * cs), ceil(x2 * cs), ceil((y + 1) * cs), solid)
                x = x2
            }
        }
        line.strokeCap = Paint.Cap.SQUARE
        line.strokeWidth = max(px, cs * 0.2f)
        for (v in intArrayOf(Cell.SNOW, Cell.ICE)) {
            path.reset()
            for (y in 0 until GameRules.H) for (x in 0 until GameRules.W) {
                if (r.cell(x, y) != v) continue
                val sx = x * cs
                val sy = y * cs
                if (r.cell(x, y - 1) == Cell.AIR) { path.moveTo(sx, sy); path.lineTo(sx + cs, sy) }
                if (r.cell(x, y + 1) == Cell.AIR && y + 1 < GameRules.H) { path.moveTo(sx, sy + cs); path.lineTo(sx + cs, sy + cs) }
                if (r.cell(x - 1, y) == Cell.AIR && x > 0) { path.moveTo(sx, sy); path.lineTo(sx, sy + cs) }
                if (r.cell(x + 1, y) == Cell.AIR && x + 1 < GameRules.W) { path.moveTo(sx + cs, sy); path.lineTo(sx + cs, sy + cs) }
            }
            line.color = if (v == Cell.SNOW) SNOW_EDGE else ICE_EDGE
            c.drawPath(path, line)
        }
        path.reset()
        for (y in 1 until GameRules.H) for (x in 0 until GameRules.W) {
            if (r.cell(x, y) == Cell.ICE && (x * 7 + y * 13) % 29 == 0) {
                path.moveTo(x * cs + cs * 0.2f, y * cs + cs * 0.9f)
                path.lineTo(x * cs + cs * 1.4f, y * cs - cs * 0.3f)
            }
        }
        line.color = 0xBFFFFFFF.toInt()
        line.strokeWidth = max(px, cs * 0.16f)
        c.drawPath(path, line)
        line.strokeCap = Paint.Cap.ROUND
        for (box in r.boxes) {
            val whole = (0 until box.w).all { i -> (0 until box.h).all { j -> r.cell(box.x + i, box.y + j) >= Cell.GIFT } }
            if (!whole) continue
            val bx = box.x * cs
            val by = box.y * cs
            val bw = box.w * cs
            val bh = box.h * cs
            fill.color = 0xD9FFFFFF.toInt()
            c.drawRect(bx + bw / 2 - cs * 0.3f, by, bx + bw / 2 + cs * 0.3f, by + bh, fill)
            line.color = OUT
            line.strokeWidth = max(px, cs * 0.14f)
            c.drawRect(bx + px / 2, by + px / 2, bx + bw - px / 2, by + bh - px / 2, line)
        }
    }

    // ---- The chimney and the sleigh

    private fun chimney(c: Canvas, r: Round, cs: Float, px: Float) {
        val cx = (r.chimney.x + 0.5f) * cs
        val mouth = (r.chimney.y - GameRules.ELF_H) * cs
        val w = 7 * cs
        val left = cx - w / 2
        fill.color = 0xFFA8473B.toInt()
        c.drawRect(left, -2 * px, left + w, mouth, fill)
        line.color = 0x8C5A1E18.toInt()
        line.strokeWidth = max(px, cs * 0.14f)
        line.strokeCap = Paint.Cap.BUTT
        var y = mouth - cs * 1.3f
        var row = 0
        while (y > -cs * 1.4f) {
            c.drawLine(left, y, left + w, y, line)
            var x = left + if (row % 2 == 1) cs * 1.2f else cs * 2.4f
            while (x < left + w) { c.drawLine(x, y, x, y + cs * 1.3f, line); x += cs * 2.4f }
            y -= cs * 1.3f
            row++
        }
        line.strokeCap = Paint.Cap.ROUND
        fill.color = 0xFF8E3A2F.toInt()
        c.drawRect(left - cs, mouth - cs * 0.6f, left + w + cs, mouth + cs, fill)
        fill.color = WHITE
        c.drawRect(left - cs, mouth - cs * 0.9f, left + cs * 0.1f, mouth - cs * 0.4f, fill)
        c.drawRect(left + w - cs * 0.1f, mouth - cs * 0.9f, left + w + cs, mouth - cs * 0.4f, fill)
        fill.color = 0xFF21160F.toInt()
        oval.set(cx - (w / 2 - cs * 0.4f), mouth + cs - cs * 0.55f, cx + (w / 2 - cs * 0.4f), mouth + cs + cs * 0.55f)
        c.drawOval(oval, fill)
        line.color = OUT
        line.strokeWidth = max(px, cs * 0.16f)
        line.strokeJoin = Paint.Join.MITER
        c.drawRect(left, -2 * px, left + w, mouth, line)
        c.drawRect(left - cs, mouth - cs * 0.6f, left + w + cs, mouth + cs, line)
        line.strokeJoin = Paint.Join.ROUND
    }

    /** The sleigh standing at [sx], [sy] (its cell; feet row), [u] a cell; the first [home] of [hats] peek over its side. */
    private fun sleigh(c: Canvas, sx: Int, sy: Int, u: Float, px: Float, t: Float, home: Int) {
        val x0 = (sx + 0.5f) * u
        val y0 = (sy + 1) * u
        fun X(x: Float) = x0 + x * u
        fun Y(y: Float) = y0 + y * u
        val key = X(6.6f) * 31 + Y(-9.2f) * 7 + u
        if (glow == null || glowKey != key) {
            glow = RadialGradient(X(6.6f), Y(-9.2f), u * 6, 0x8CFFD682.toInt(), 0x00FFD682, Shader.TileMode.CLAMP)
            glowKey = key
        }
        fill.shader = glow
        c.drawCircle(X(6.6f), Y(-9.2f), u * 6, fill)
        fill.shader = null
        line.color = OUT
        line.strokeWidth = 1.2f * px
        c.save()
        c.rotate((-0.2 * 180 / PI).toFloat(), X(-3.8f), Y(-5.6f))
        oval.set(X(-3.8f) - u * 2.6f, Y(-5.6f) - u * 2.4f, X(-3.8f) + u * 2.6f, Y(-5.6f) + u * 2.4f)
        fill.color = 0xFF9A6B3F.toInt()
        c.drawOval(oval, fill)
        c.drawOval(oval, line)
        c.restore()
        box(c, X(-2.4f), Y(-8.6f), u * 2.2f, u * 2f, GOLD)
        box(c, X(-5.6f), Y(-8.2f), u * 1.8f, u * 1.6f, GREEN)
        line.strokeWidth = px
        for (i in 0 until home) {
            val id = hats[i]
            val second = i / 6 > 0
            val hx = X(-0.6f + (i % 6) * 1.25f + if (second) 0.6f else 0f)
            val hy = Y(-4.6f - (if (second) 0.9f else 0f) + sin(t * 3 + i) * 0.12f)
            fill.color = SKINS[id % SKINS.size]
            c.drawCircle(hx, hy, u * 0.72f, fill)
            c.drawCircle(hx, hy, u * 0.72f, line)
            path.reset()
            path.moveTo(hx - u * 0.8f, hy - u * 0.3f)
            path.quadTo(hx - u * 0.2f, hy - u * 2.2f, hx - u * 1.1f, hy - u * 2.1f)
            path.lineTo(hx + u * 0.8f, hy - u * 0.3f)
            path.close()
            fill.color = HATS[id % HATS.size]
            c.drawPath(path, fill)
            c.drawPath(path, line)
            fill.color = WHITE
            c.drawCircle(hx - u * 1.1f, hy - u * 2.1f, u * 0.3f, fill)
            c.drawCircle(hx - u * 1.1f, hy - u * 2.1f, u * 0.3f, line)
        }
        path.reset()
        path.moveTo(X(-6.6f), Y(-1.4f)); path.lineTo(X(5f), Y(-1.4f))
        path.cubicTo(X(7.2f), Y(-1.4f), X(7.8f), Y(-3.4f), X(7.4f), Y(-4.8f))
        path.cubicTo(X(7.1f), Y(-5.8f), X(5.9f), Y(-5.5f), X(6.2f), Y(-4.6f))
        path.lineTo(X(-4.4f), Y(-4.2f))
        path.cubicTo(X(-5.2f), Y(-4.2f), X(-5.6f), Y(-5.4f), X(-5.6f), Y(-6.3f))
        path.lineTo(X(-6.6f), Y(-7f))
        path.cubicTo(X(-7.4f), Y(-7.1f), X(-7.6f), Y(-6.4f), X(-7.4f), Y(-5.4f))
        path.close()
        fill.color = RED
        c.drawPath(path, fill)
        line.strokeWidth = 1.3f * px
        c.drawPath(path, line)
        line.color = GOLD
        line.strokeWidth = max(1.2f * px, u * 0.3f)
        c.drawLine(X(-6.4f), Y(-2.7f), X(5.6f), Y(-2.7f), line)
        path.reset()
        path.moveTo(X(-7.4f), Y(-0.3f)); path.lineTo(X(6.2f), Y(-0.3f))
        path.cubicTo(X(8.6f), Y(-0.3f), X(9f), Y(-2.6f), X(8.2f), Y(-3.3f))
        path.moveTo(X(-4.6f), Y(-0.3f)); path.lineTo(X(-4.2f), Y(-1.4f))
        path.moveTo(X(3.4f), Y(-0.3f)); path.lineTo(X(3.8f), Y(-1.4f))
        line.color = OUT
        line.strokeWidth = max(2.4f * px, u * 0.62f)
        c.drawPath(path, line)
        line.color = GOLD
        line.strokeWidth = max(1.4f * px, u * 0.36f)
        c.drawPath(path, line)
        line.color = OUT
        line.strokeWidth = max(1.2f * px, u * 0.25f)
        c.drawLine(X(6.6f), Y(-5f), X(6.6f), Y(-8.4f), line)
        line.strokeWidth = px
        box(c, X(6f), Y(-10f), u * 1.2f, u * 1.6f, LANTERN)
    }

    private fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int) {
        fill.color = color
        c.drawRect(x, y, x + w, y + h, fill)
        line.strokeJoin = Paint.Join.MITER
        c.drawRect(x, y, x + w, y + h, line)
        line.strokeJoin = Paint.Join.ROUND
    }

    // ---- The elves and the bits

    private fun elves(c: Canvas, s: GameSession, cs: Float, px: Float) {
        val r = s.round
        val k = cs * 0.165f
        val halo = s.halo()
        val alpha = s.alpha
        val all = r.elves
        for (i in 0 until all.size) {
            val e = all[i]
            if (e.act == Act.GONE) continue
            val f = ((r.step - 1 - e.mv + alpha) / e.rate).coerceIn(0f, 1f)
            var x = (e.px + (e.x - e.px) * f + 0.5f) * cs
            var y = (e.py + (e.y - e.py) * f + 1) * cs
            val pose = when (e.act) {
                Act.FALL -> if (e.glider && e.fall >= GameRules.GLIDE_OPEN) Pose.GLIDE else Pose.FALL
                Act.WALK -> Pose.WALK
                Act.CLIMB -> Pose.CLIMB
                Act.STOP -> Pose.STOP
                Act.BUILD -> Pose.BUILD
                Act.DIG -> Pose.DIG
                Act.SHRUG -> Pose.SHRUG
                Act.DAZED -> Pose.DAZED
                else -> Pose.HOP
            }
            if (e.act == Act.CLIMB) x += e.dir * cs * 0.45f
            var a = 1f
            var kk = k
            if (e.act == Act.HOME) {
                val p = min(1f, (e.t + alpha) / GameRules.HOME_STEPS)
                val sx = (r.sleigh.x + 0.5f) * cs
                val sy = (r.sleigh.y + 1) * cs - 4 * cs
                x += (sx - x) * p
                y = y + (sy - y) * p - sin(p * PI.toFloat()) * 4 * cs
                kk = k * (1 - 0.35f * p)
                a = 1 - max(0f, p - 0.6f) / 0.4f
            }
            if (e.act == Act.DAZED) a = min(1f, (GameRules.DAZE_STEPS - e.t) / 20f)
            if (e.id == halo) {
                oval.set(x - 2.6f * cs, y - 3 * cs - 4 * cs, x + 2.6f * cs, y - 3 * cs + 4 * cs)
                fill.color = 0x597FD6C4
                c.drawOval(oval, fill)
                line.color = MINT
                line.strokeWidth = 2 * px
                c.drawOval(oval, line)
            }
            if (a <= 0f) continue
            val faded = a < 1f
            if (faded) c.saveLayerAlpha(x - 20 * kk, y - 60 * kk, x + 20 * kk, y + 12 * kk, (a * 255).toInt())
            elf(c, x, y, pose, s.clock + e.id * 0.37f, e.dir, kk, e.id, e.climber, e.glider)
            if (faded) c.restore()
        }
    }

    private fun bits(c: Canvas, e: GameEffects, cs: Float, px: Float) {
        val all = e.bits
        for (i in 0 until all.size) {
            val b = all[i]
            if (b.ring) {
                line.color = b.color
                line.alpha = (min(1f, b.life / GameEffects.RING_LIFE) * 255).toInt()
                line.strokeWidth = 2.5f * px
                c.drawCircle(b.x * cs, b.y * cs, b.r * cs * (1.6f - b.life / GameEffects.RING_LIFE * 0.6f), line)
                line.alpha = 255
            } else {
                fill.color = b.color
                fill.alpha = (min(1f, b.life * 1.6f) * ((b.color ushr 24) and 0xFF)).toInt()
                c.drawCircle(b.x * cs, b.y * cs, b.r * cs / GameEffects.PX, fill)
                fill.alpha = 255
            }
        }
    }

    private enum class Pose { WALK, CLIMB, FALL, GLIDE, STOP, BUILD, DIG, SHRUG, DAZED, HOP }

    /** One elf with its feet at [x], [y], facing [facing], [k] pixels a unit: the design's drawing, part for part. */
    private fun elf(c: Canvas, x: Float, y: Float, pose: Pose, t: Float, facing: Int, k: Float, id: Int, climber: Boolean, glider: Boolean) {
        val hat = HATS[id % HATS.size]
        val skin = SKINS[id % SKINS.size]
        val mitt = if (climber) GOLD else hat
        c.save()
        c.translate(x, y)
        c.scale(facing * k, k)
        var legs0 = 0f; var legs1 = 0f
        var arms0 = 0.25f; var arms1 = -0.15f
        var bob = 0f; var sit = 0f; var tilt = 0f
        var open = true
        val ph = t * 14
        val s8 = sin(t * 8)
        val pi = PI.toFloat()
        when (pose) {
            Pose.WALK -> { legs0 = sin(ph) * 0.55f; legs1 = -legs0; arms0 = -sin(ph) * 0.6f; arms1 = -arms0; bob = abs(sin(ph)) * 1.1f }
            Pose.CLIMB -> { val q = sin(t * 7); legs0 = 0.9f + q * 0.5f; legs1 = 0.9f - q * 0.5f; arms0 = pi - 0.75f + q * 0.25f; arms1 = pi + 0.55f - q * 0.25f }
            Pose.FALL -> { val q = sin(t * 16); arms0 = pi - 0.5f + q * 0.35f; arms1 = pi + 0.6f - q * 0.35f; legs0 = 0.35f + q * 0.2f; legs1 = -0.25f - q * 0.2f }
            Pose.GLIDE -> { val q = sin(t * 3); arms0 = pi - 0.42f; arms1 = pi - 0.2f; legs0 = 0.18f + q * 0.12f; legs1 = -0.08f - q * 0.12f }
            Pose.STOP -> { arms0 = pi / 2 + 0.12f; arms1 = -pi / 2 - 0.12f; legs0 = 0.32f; legs1 = -0.32f }
            Pose.BUILD -> { legs0 = 1.05f; legs1 = 0.2f; arms0 = pi / 2 - 0.35f + s8 * 0.3f; arms1 = pi / 2 - 0.6f + s8 * 0.3f; sit = 3f }
            Pose.DIG -> { val d = sin(t * 10); legs0 = 0.45f; legs1 = -0.35f; arms0 = 0.75f + d * 0.45f; arms1 = 0.45f + d * 0.45f; bob = -1 + d }
            Pose.SHRUG -> { arms0 = pi - 1.15f; arms1 = pi + 1.0f; legs0 = 0.12f; legs1 = -0.12f; bob = abs(sin(t * 6)) * 0.8f }
            Pose.DAZED -> { legs0 = 1.45f; legs1 = 1.3f; arms0 = 0.5f; arms1 = 0.7f; sit = 7f; tilt = 0.3f * sin(t * 2.2f); open = false }
            Pose.HOP -> { legs0 = 0.7f; legs1 = 1.1f; arms0 = pi - 0.95f + sin(t * 12) * 0.45f; arms1 = pi + 0.5f }
        }
        c.translate(0f, -bob + sit)
        val hip = -9.5f
        fun up(a: Float) = cos(a) < -0.2f
        if (glider && pose != Pose.GLIDE) flake(c, -6.5f, -17f, 4.2f, 0.3f)
        limb(c, -3.2f, -19.5f, arms1, 9f, 2.8f, ARM_BACK); hand(c, mitt)
        limb(c, -1.2f, hip, legs1, 9.5f, 2.9f, hat); shoe(c); stripes(c, -1.2f, hip, legs1, 9.5f)
        path.reset()
        path.moveTo(-4.8f, -21.5f); path.lineTo(4.8f, -21.5f); path.lineTo(7.4f, -9f)
        for (i in 0 until 5) path.lineTo(7.4f - (i + 0.5f) * 2.96f, if (i % 2 == 1) -9f else -7f)
        path.lineTo(-7.4f, -9f); path.close()
        fillStroke(c, TUNIC, 1f)
        fill.color = BELT
        c.drawRect(-6.3f, -14f, 6.3f, -11.7f, fill)
        line.color = GOLD; line.strokeWidth = 0.8f
        c.drawRect(-1.3f, -14.4f, 1.3f, -11.3f, line)
        limb(c, 1.2f, hip, legs0, 9.5f, 2.9f, hat); shoe(c); stripes(c, 1.2f, hip, legs0, 9.5f)
        var hasHand = false
        if (!up(arms0)) { limb(c, 3.2f, -19.5f, arms0, 9f, 2.8f, TUNIC); hand(c, mitt); hasHand = true }
        val hx0 = endX; val hy0 = endY
        head(c, skin, hat, tilt, open, sin(t * 3) * 1.2f + if (pose == Pose.FALL) 2.5f else 0f)
        if (up(arms0)) { limb(c, 3.2f, -19.5f, arms0, 9f, 2.8f, TUNIC); hand(c, mitt); hasHand = true }
        val hx = if (up(arms0)) endX else hx0
        val hy = if (up(arms0)) endY else hy0
        if (hasHand) when (pose) {
            Pose.GLIDE -> {
                line.color = OUT; line.strokeWidth = 2.4f
                c.drawLine(hx, hy + 2, hx + 1, hy - 24, line)
                line.color = STICK; line.strokeWidth = 1.2f
                c.drawLine(hx, hy + 2, hx + 1, hy - 24, line)
                flake(c, hx + 1, hy - 31, 13f, t * 0.8f)
            }
            Pose.DIG -> {
                val bx = hx + 6
                val by = 2f
                line.color = OUT; line.strokeWidth = 2.6f
                c.drawLine(hx - 2, hy - 3, bx, by - 3, line)
                line.color = STICK; line.strokeWidth = 1.4f
                c.drawLine(hx - 2, hy - 3, bx, by - 3, line)
                path.reset()
                path.moveTo(bx - 3, by - 4); path.lineTo(bx + 3, by - 3); path.lineTo(bx + 2, by + 2)
                path.quadTo(bx - 1, by + 4, bx - 3, by + 1); path.close()
                fillStroke(c, SHOVEL, 0.9f)
            }
            Pose.BUILD -> {
                fill.color = WRAP[floor(t * 2.5f).toInt().mod(3)]
                c.drawRect(hx - 1, hy - 5, hx + 6, hy, fill)
                line.color = OUT; line.strokeWidth = 0.9f
                c.drawRect(hx - 1, hy - 5, hx + 6, hy, line)
                line.color = WHITE; line.strokeWidth = 1.1f
                c.drawLine(hx + 2.5f, hy - 5, hx + 2.5f, hy, line)
            }
            else -> {}
        }
        if (pose == Pose.DAZED) {
            for (i in 0 until 3) {
                val a = t * 2.6f + i * 2.094f
                flake(c, 1 + cos(a) * 9, -44 + sin(a) * 3, 2.4f, t)
            }
            path.reset()
            path.moveTo(-15f, 0f); path.quadTo(-12f, -9f, -4f, -7f); path.quadTo(0f, -11f, 6f, -7f); path.quadTo(14f, -8f, 15f, 0f); path.close()
            fill.color = WHITE
            c.drawPath(path, fill)
            line.color = SNOW_EDGE; line.strokeWidth = 1f
            c.drawPath(path, line)
        }
        c.restore()
    }

    // Where the last limb ended, for its hand or foot and what the hand holds.
    private var endX = 0f
    private var endY = 0f

    private fun limb(c: Canvas, ox: Float, oy: Float, a: Float, len: Float, w: Float, color: Int) {
        endX = ox + sin(a) * len
        endY = oy + cos(a) * len
        line.color = OUT; line.strokeWidth = w + 1.6f
        c.drawLine(ox, oy, endX, endY, line)
        line.color = color; line.strokeWidth = w
        c.drawLine(ox, oy, endX, endY, line)
    }

    private fun shoe(c: Canvas) {
        val ex = endX
        val ey = endY
        oval.set(ex + 1.6f - 3.1f, ey + 0.6f - 1.7f, ex + 1.6f + 3.1f, ey + 0.6f + 1.7f)
        fill.color = SHOE
        c.drawOval(oval, fill)
        line.color = OUT; line.strokeWidth = 0.8f
        c.drawOval(oval, line)
        path.reset()
        path.moveTo(ex + 4.4f, ey + 0.2f); path.quadTo(ex + 6, ey - 1.2f, ex + 5, ey - 2.2f)
        c.drawPath(path, line)
    }

    private fun hand(c: Canvas, color: Int) {
        fill.color = color
        c.drawCircle(endX, endY, 1.9f, fill)
        line.color = OUT; line.strokeWidth = 0.8f
        c.drawCircle(endX, endY, 1.9f, line)
    }

    private fun stripes(c: Canvas, ox: Float, oy: Float, a: Float, len: Float) {
        line.color = WHITE; line.strokeWidth = 2.9f
        for (f in STRIPES) {
            val sx = ox + sin(a) * len * f
            val sy = oy + cos(a) * len * f
            c.drawLine(sx, sy, sx + sin(a) * 1.2f, sy + cos(a) * 1.2f, line)
        }
    }

    private fun head(c: Canvas, skin: Int, hat: Int, tilt: Float, open: Boolean, sway: Float) {
        c.save()
        c.translate(1f, -27.5f)
        c.rotate((tilt * 180 / PI).toFloat())
        path.reset()
        path.moveTo(-4.4f, -1.2f); path.lineTo(-10f, -4.6f); path.lineTo(-4.2f, 2.4f); path.close()
        fillStroke(c, skin, 1f)
        fill.color = skin
        c.drawCircle(0f, 0f, 6.2f, fill)
        c.drawCircle(0f, 0f, 6.2f, line)
        fill.color = CHEEK
        c.drawCircle(3f, 2.2f, 1.4f, fill)
        line.color = OUT; line.strokeWidth = 0.9f
        if (open) {
            fill.color = OUT
            c.drawCircle(2.6f, -0.6f, 0.95f, fill)
        } else {
            path.reset()
            path.moveTo(1.4f, -0.4f); path.quadTo(2.6f, 0.6f, 3.8f, -0.4f)
            c.drawPath(path, line)
        }
        oval.set(3.6f - 1.3f, 2.8f - 1.3f, 3.6f + 1.3f, 2.8f + 1.3f)
        c.drawArc(oval, (0.2 * 180 / PI).toFloat(), (1.4 * 180 / PI).toFloat(), false, line)
        path.reset()
        path.moveTo(-5.6f, -4.8f); path.quadTo(-2f, -16f, -8 + sway, -17f); path.quadTo(-11 + sway, -15f, -12 + sway, -11.5f)
        path.quadTo(-6f, -12f, 6.2f, -4.8f); path.close()
        fillStroke(c, hat, 1f)
        fill.color = WHITE
        c.drawCircle(-12 + sway, -11f, 2.3f, fill)
        c.drawCircle(-12 + sway, -11f, 2.3f, line)
        path.reset()
        path.moveTo(-6.6f, -6.4f); path.lineTo(7f, -6.4f); path.quadTo(8.2f, -4.9f, 7f, -3.4f); path.lineTo(-6.6f, -3.4f)
        path.quadTo(-7.8f, -4.9f, -6.6f, -6.4f); path.close()
        fillStroke(c, WHITE, 1f)
        c.restore()
    }

    private fun fillStroke(c: Canvas, color: Int, width: Float) {
        fill.color = color
        c.drawPath(path, fill)
        line.color = OUT; line.strokeWidth = width
        c.drawPath(path, line)
    }

    /** A six-armed snowflake: a white core on a dark rim. */
    private fun flake(c: Canvas, x: Float, y: Float, r: Float, rot: Float) {
        c.save()
        c.translate(x, y)
        c.rotate((rot * 180 / PI).toFloat())
        val arms = flakeArms
        arms.reset()
        for (k in 0 until 6) {
            val a = k * PI.toFloat() / 3
            val ca = cos(a)
            val sa = sin(a)
            arms.moveTo(0f, 0f); arms.lineTo(ca * r, sa * r)
            val bx = ca * r * 0.55f
            val by = sa * r * 0.55f
            val b = r * 0.3f
            arms.moveTo(bx, by); arms.lineTo(bx + cos(a + 0.7f) * b, by + sin(a + 0.7f) * b)
            arms.moveTo(bx, by); arms.lineTo(bx + cos(a - 0.7f) * b, by + sin(a - 0.7f) * b)
        }
        line.color = OUT; line.strokeWidth = max(1.6f, r * 0.26f)
        c.drawPath(arms, line)
        line.color = WHITE; line.strokeWidth = max(0.9f, r * 0.13f)
        c.drawPath(arms, line)
        c.restore()
    }

    companion object {
        const val LETTERBOX = 0xFF101A19.toInt()
        private const val SKY_TOP = 0xFF132536.toInt()
        private const val SKY_FOOT = 0xFF2C4A63.toInt()
        private const val STAR_COUNT = 70
        /** Where a leg's two white stripes are, along it. */
        private val STRIPES = floatArrayOf(0.3f, 0.65f)
        private const val OUT = 0xFF16302D.toInt()
        private const val WHITE = -0x1
        private const val RED = 0xFFD23A44.toInt()
        private const val GREEN = 0xFF2E8C5A.toInt()
        private const val GOLD = 0xFFE8B64A.toInt()
        private const val MINT = 0xFF7FD6C4.toInt()
        private const val LANTERN = 0xFFFFD98A.toInt()
        private const val TUNIC = GREEN
        private const val ARM_BACK = 0xFF257349.toInt()
        private const val BELT = 0xFF3B2B1C.toInt()
        private const val SHOE = 0xFF5A3A22.toInt()
        private const val STICK = 0xFF8A5A3B.toInt()
        private const val SHOVEL = 0xFFB9C6CF.toInt()
        private const val CHEEK = 0x73D65454
        private const val SNOW_EDGE = 0xFF9DB3C6.toInt()
        private const val ICE_EDGE = 0xFF4F89A8.toInt()
        private val SNOW = intArrayOf(WHITE, 0xFFF0F5F9.toInt(), 0xFFE4EDF4.toInt(), 0xFFD9E5EF.toInt())
        private val ICE = intArrayOf(0xFFCDEAF6.toInt(), 0xFFADDAEE.toInt(), 0xFF9BCFE7.toInt(), 0xFF8DC5E0.toInt())
        private val WRAP = intArrayOf(RED, GREEN, GOLD)

        /** Each elf's hat, by its id: Thomas's red first. */
        val HATS = intArrayOf(RED, 0xFF2F6FD0.toInt(), 0xFF7B52C7.toInt(), 0xFFE07A1F.toInt(), 0xFF138A85.toInt(), 0xFFC8457F.toInt(),
            0xFFD9A21B.toInt(), 0xFF3E8E3A.toInt(), 0xFF5B6BD6.toInt(), 0xFFB5562F.toInt(), 0xFF1F86B5.toInt(), 0xFF9A4FB0.toInt())
        private val SKINS = intArrayOf(0xFFF1C7A1.toInt(), 0xFFE3AE84.toInt(), 0xFFC98E62.toInt(), 0xFF9C6644.toInt(), 0xFFF3D3B8.toInt(), 0xFFB87A50.toInt())

        private val thumbs = arrayOfNulls<Bitmap>(Levels.all.size)

        /** Level [i] as a 160 x 90 picture for the level list: the terrain, the chimney and the sleigh in flat colours. */
        @Synchronized
        fun thumb(i: Int): Bitmap = thumbs[i] ?: run {
            val r = GameRules.newRound(Levels.all[i])
            val w = GameRules.W
            val h = GameRules.H
            val px = IntArray(w * h)
            for (y in 0 until h) for (x in 0 until w) {
                val v = r.cell(x, y)
                val q = y.toFloat() / h
                px[y * w + x] = when {
                    v != Cell.AIR -> {
                        val top = r.cell(x, y - 1) == Cell.AIR
                        val deep = !top && r.cell(x, y - 2) != Cell.AIR && r.cell(x, y - 3) != Cell.AIR
                        if (v == Cell.ICE) (if (top) 0xFFCDEAF6 else if (deep) 0xFF8DC5E0 else 0xFFADDAEE).toInt()
                        else (if (top) 0xFFFFFFFF else if (deep) 0xFFD9E5EF else 0xFFF0F5F9).toInt()
                    }
                    abs(x - r.chimney.x) <= 3 && y <= r.chimney.y - GameRules.ELF_H + 1 -> 0xFFA8473B.toInt()
                    abs(x - r.sleigh.x - 1) <= 6 && y >= r.sleigh.y - 4 && y <= r.sleigh.y - 1 -> RED
                    abs(x - r.sleigh.x - 1) <= 7 && y == r.sleigh.y -> GOLD
                    else -> rgb((19 + 25 * q).toInt(), (37 + 37 * q).toInt(), (54 + 45 * q).toInt())
                }
            }
            Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).also { thumbs[i] = it }
        }

        private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
