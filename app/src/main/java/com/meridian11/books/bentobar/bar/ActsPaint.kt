package com.meridian11.books.bentobar.bar

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Draws the characters of Thomas's acts (docs/design/2.5/acts.md, "Drawing") on Android's Canvas, from what the rules
 * hold: the reindeer that drops by, Santa's sleigh with Santa, his two reindeer and their reins, the snowman as it is
 * built and as it melts, and the snow the acts throw about. [HolidayPaint.acts] calls it in the board's order, and draws
 * Thomas himself; the sleigh draws him once he rides in it.
 *
 * Each is drawn in the board's own px (1.5 per dp) around its point, times density / 1.5, mirrored by the way it faces and
 * turned by the path's tilt, as on the board; a window whose canvas its reach ([HolidayGeometry]) lies outside of skips
 * it. Every Paint and Path is made once (the fixed shapes are built in their own frames when this object is first used),
 * so a frame makes no object; the layer draws on the main thread only.
 */
internal object ActsPaint {
    private const val OUT = 0xFF16302D.toInt()
    private const val RED = 0xFFD23A44.toInt()
    private const val GOLD = 0xFFE8B64A.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SNOW = 0xFFF6F9FC.toInt()
    private const val DRIFT = 0xFFF8FBFD.toInt()
    private const val RIM = 0xFF466482.toInt() // rgba(70,100,130,…)
    private const val SHADE = 0xFF7896B4.toInt() // rgba(120,150,180,…)

    // The reindeer.
    private const val COAT = 0xFF8A5A3B.toInt()
    private const val COAT_FAR = 0xFF6E4530.toInt()
    private const val PALE = 0xFFE6C9A3.toInt()
    private const val ANTLER = 0xFFC9A06A.toInt()
    private const val ANTLER_FAR = 0xFFA8834F.toInt()
    private const val HOOF = 0xFF3B2B1C.toInt()
    private const val NOSE = 0xFF2A1E1A.toInt()
    private const val REIN = 0xFF3B2B1C.toInt()

    // Santa and his sleigh.
    private const val BODY = 0xFFA8232D.toInt()
    private const val SKIN = 0xFFF1C7A1.toInt()
    private const val BEARD = 0xFFF4F6F8.toInt()
    private const val BELT = 0xFF2B2522.toInt()
    private const val SACK = 0xFF9A7650.toInt()
    private const val GIFT = 0xFF0B6660.toInt()
    private const val SANTA_NOSE = 0xFFE8A08C.toInt()

    // The snowman.
    private const val CARROT = 0xFFEE8A2E.toInt()
    private const val TWIG = 0xFF6B4A2E.toInt()
    private const val HAT = 0xFF22292B.toInt()

    private const val PI_F = PI.toFloat()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    /** Lines with round ends and joins, as on the board. */
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    /** Sets this paint's color to [rgb] at [alpha] (0 to 1), whatever alpha [rgb] had. */
    private fun Paint.tone(rgb: Int, alpha: Float) {
        color = (rgb and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24)
    }

    private fun deg(rad: Float) = Math.toDegrees(rad.toDouble()).toFloat()

    // ---- the fixed shapes, in their own frames ----------------------------------------------------------------------

    /** An antler of four tines from [ox], [oy] of the reindeer's head. */
    private fun antler(ox: Float, oy: Float) = Path().apply {
        moveTo(ox, oy)
        quadTo(ox - 2.5f, oy - 6f, ox - 5.5f, oy - 10.5f)
        moveTo(ox - 1.2f, oy - 4.2f)
        lineTo(ox + 2.6f, oy - 8.2f)
        moveTo(ox - 3.4f, oy - 7.8f)
        lineTo(ox - 2.4f, oy - 12.6f)
        moveTo(ox - 5.5f, oy - 10.5f)
        lineTo(ox - 8.4f, oy - 12f)
    }

    private val antlerFar = antler(5.2f, -13.2f)
    private val antlerNear = antler(7.4f, -13.8f)
    private val ear = Path().apply {
        moveTo(5.6f, -11.6f)
        quadTo(2f, -14.8f, 1f, -12.6f)
        quadTo(3f, -10.6f, 5.6f, -10.8f)
        close()
    }

    private val sack = Path().apply {
        moveTo(-28f, -24f)
        quadTo(-33.5f, -36f, -25f, -40.5f)
        quadTo(-18.5f, -42.5f, -17f, -35f)
        lineTo(-17f, -24f)
        close()
    }
    private val ribbon = Path().apply {
        moveTo(-25f, -45.5f)
        lineTo(-25f, -39.5f)
        moveTo(-28.5f, -42.5f)
        lineTo(-21.5f, -42.5f)
    }
    private val suit = Path().apply {
        moveTo(-20f, -18f)
        lineTo(-20.5f, -31f)
        quadTo(-20f, -37f, -13f, -37f)
        quadTo(-6.5f, -37f, -6f, -31f)
        lineTo(-5.5f, -18f)
        close()
    }
    private val beard = Path().apply {
        moveTo(-18.6f, -43f)
        quadTo(-19.6f, -34.5f, -13f, -32f)
        quadTo(-5.8f, -33.6f, -6.1f, -41.6f)
        quadTo(-9f, -39.6f, -12.2f, -40.4f)
        quadTo(-15.8f, -39.6f, -18.6f, -43f)
        close()
    }
    private val santaHat = Path().apply {
        moveTo(-18.8f, -46f)
        quadTo(-16f, -56f, -24.5f, -55.5f)
        quadTo(-28f, -54f, -27.8f, -50.5f)
        quadTo(-23f, -51.5f, -6.4f, -46f)
        close()
    }
    private val furBand = Path().apply {
        moveTo(-19.4f, -49.6f)
        lineTo(-5.8f, -49.6f)
        quadTo(-4.6f, -48f, -5.8f, -46.4f)
        lineTo(-19.4f, -46.4f)
        quadTo(-20.6f, -48f, -19.4f, -49.6f)
        close()
    }
    private val sleighBody = Path().apply {
        moveTo(-27f, -6f)
        lineTo(17f, -6f)
        quadTo(24.5f, -6f, 24.5f, -12f)
        quadTo(24.5f, -17.5f, 19f, -17.5f)
        lineTo(6f, -17.5f)
        quadTo(0f, -17.5f, -4f, -21f)
        lineTo(-17f, -31f)
        quadTo(-24f, -35.5f, -27.5f, -28.5f)
        quadTo(-29.5f, -20f, -27f, -6f)
        close()
    }
    /** The gold trim along the body, and its curl at the back. */
    private val trim = Path().apply {
        moveTo(-26.2f, -10f)
        lineTo(21.5f, -10f)
        moveTo(-24.5f, -15f)
        quadTo(-25f, -24f, -19f, -27f)
    }
    /** The runner with its curl ahead, and its two struts. */
    private val runner = Path().apply {
        moveTo(-26f, 0f)
        lineTo(22f, 0f)
        quadTo(30.5f, 0f, 30.5f, -6.5f)
        quadTo(30.5f, -11.5f, 25.5f, -11f)
        moveTo(-16f, 0f)
        lineTo(-16f, -6f)
        moveTo(12f, 0f)
        lineTo(12f, -6f)
    }

    // ---- the reindeer -----------------------------------------------------------------------------------------------

    private const val STAND = 0
    private const val TROT = 1
    private const val FLY = 2

    /** The reindeer that drops by, moved by [dx], [dy] into the window's canvas. */
    fun deer(c: Canvas, r: Reindeer, dx: Float, dy: Float) {
        if (r.gone) return
        val gait = if (r.trotting) TROT else STAND
        deer(c, dx + r.x, dy + r.y, r.facing, 0f, r.density, r.stride, gait, r.look, r.paw, r.breath, r.shake, false)
    }

    /**
     * A reindeer at Thomas's scale, its hooves at [x], [y], facing [facing], turned by [tilt]: about 40 px long and 44 tall
     * to its antlers. Its legs swing by [ph] in its [gait]; [look] turns its head up (0 to 1); [paw], [breath] and [shake]
     * are how far through a scrape of a front hoof, a puff of breath and a shake of its head (-1: none); one of the
     * sleigh's team wears a [harness].
     */
    private fun deer(
        c: Canvas, x: Float, y: Float, facing: Int, tilt: Float, density: Float, ph: Float, gait: Int,
        look: Float, paw: Float, breath: Float, shake: Float, harness: Boolean,
    ) {
        val k = density / 1.5f
        val off = HolidayGeometry.actor(x, y, facing, tilt, density, HolidayGeometry.DEER, 0, 0) { l, t, r, b ->
            c.quickReject(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
        }
        if (off) return
        c.save()
        c.translate(x, y)
        c.scale(facing * k, k)
        if (tilt != 0f) c.rotate(deg(tilt))
        val s = sin(ph)
        var nearFront = 0.06f
        var farFront = -0.04f
        var nearBack = -0.06f
        var farBack = 0.04f
        var bob = 0f
        if (gait == TROT) {
            nearFront = 0.5f * s
            farBack = 0.5f * s
            farFront = -0.5f * s
            nearBack = -0.5f * s
            bob = abs(s) * 1.2f
        } else if (gait == FLY) {
            val w = 0.15f * s
            nearFront = 1.25f + w
            farFront = 1.0f - w
            nearBack = -1.05f - w
            farBack = -0.85f + w
        }
        if (paw >= 0f) {
            nearFront = if (paw < 0.6f) 0.9f * sin(PI_F * paw / 1.2f)
            else 0.9f * (1f - (paw - 0.6f) / 0.4f) - 0.3f * sin(PI_F * (paw - 0.6f) / 0.4f)
        }
        c.translate(0f, -bob)
        leg(c, 8f, farFront, COAT_FAR)
        leg(c, -10f, farBack, COAT_FAR)
        fill.color = COAT
        line.color = OUT
        line.strokeWidth = 1f
        c.drawOval(-13.5f, -17.5f - 6.8f, 13.5f, -17.5f + 6.8f, fill)
        c.drawOval(-13.5f, -17.5f - 6.8f, 13.5f, -17.5f + 6.8f, line)
        fill.color = PALE
        c.drawOval(1f - 8.6f, -13.4f - 2.2f, 1f + 8.6f, -13.4f + 2.2f, fill)
        oval(c, -13.6f, -21.2f, 2.8f, 1.9f, -0.4f, outlined = true)
        leg(c, 10f, nearFront, COAT)
        leg(c, -8f, nearBack, COAT)
        if (harness) {
            fill.color = RED
            c.drawRect(1.6f, -24.4f, 1.6f + 3.4f, -24.4f + 13.6f, fill)
            line.color = OUT
            line.strokeWidth = 1f
            c.drawRect(1.6f, -24.4f, 1.6f + 3.4f, -24.4f + 13.6f, line)
            fill.color = GOLD
            c.drawCircle(3.3f, -17.5f, 1.1f, fill)
        }

        // The neck and head, turned up to look and shaking.
        c.save()
        c.translate(9f, -20f)
        var turn = -0.6f * look
        if (shake >= 0f) turn += 0.28f * sin(shake * 26f) * (1f - shake)
        c.rotate(deg(turn))
        line.color = OUT
        line.strokeWidth = 7.6f
        c.drawLine(0f, 0f, 5.5f, -8.5f, line)
        line.color = COAT
        line.strokeWidth = 6f
        c.drawLine(0f, 0f, 5.5f, -8.5f, line)
        line.color = RED
        line.strokeWidth = 2.2f
        c.drawLine(-1.2f, -3.9f, 4f, -0.5f, line)
        fill.color = GOLD
        c.drawCircle(2.4f, 0.4f, 1.5f, fill)
        line.color = OUT
        line.strokeWidth = 0.7f
        c.drawCircle(2.4f, 0.4f, 1.5f, line)
        antlerOf(c, antlerFar, ANTLER_FAR)
        fill.color = COAT
        line.strokeWidth = 1f
        c.drawPath(ear, fill)
        c.drawPath(ear, line)
        oval(c, 8f, -10.6f, 5.6f, 4f, 0.32f, outlined = true)
        fill.color = PALE
        oval(c, 12.2f, -8.4f, 2.8f, 2.3f, 0.2f, outlined = true)
        fill.color = NOSE
        c.drawCircle(14.6f, -8.9f, 1.2f, fill)
        fill.color = OUT
        c.drawCircle(8.6f, -11.9f, 0.85f, fill)
        antlerOf(c, antlerNear, ANTLER)
        if (breath >= 0f) {
            line.strokeWidth = 0.6f
            for (i in 0 until 3) {
                val p = breath * 1.3f - i * 0.18f
                if (p <= 0f || p >= 1f) continue
                val a = (1f - p) * 0.9f
                val bx = 16.5f + p * 7f
                val by = -9f - p * 6f - i * 1.2f
                val br = 1.3f + p * 2.6f
                fill.tone(SNOW, a)
                c.drawCircle(bx, by, br, fill)
                line.tone(RIM, 0.5f * a)
                c.drawCircle(bx, by, br, line)
            }
        }
        c.restore()
        c.restore()
    }

    /** A leg 13 px long from the body at [hx], at [a] rad from straight down, in [color] over its outline, and its hoof. */
    private fun leg(c: Canvas, hx: Float, a: Float, color: Int) {
        val ex = hx + sin(a) * 13f
        val ey = -13f + cos(a) * 13f
        line.color = OUT
        line.strokeWidth = 4.1f
        c.drawLine(hx, -13f, ex, ey, line)
        line.color = color
        line.strokeWidth = 2.5f
        c.drawLine(hx, -13f, ex, ey, line)
        fill.color = HOOF
        oval(c, ex + 0.3f, ey - 0.2f, 1.9f, 1.4f, a, outlined = false)
    }

    private fun antlerOf(c: Canvas, p: Path, color: Int) {
        line.color = OUT
        line.strokeWidth = 3.1f
        c.drawPath(p, line)
        line.color = color
        line.strokeWidth = 1.7f
        c.drawPath(p, line)
    }

    /** An ellipse around [cx], [cy] turned by [rot] rad, in the fill's color, outlined 1 px if [outlined]. */
    private fun oval(c: Canvas, cx: Float, cy: Float, rx: Float, ry: Float, rot: Float, outlined: Boolean) {
        c.save()
        c.translate(cx, cy)
        c.rotate(deg(rot))
        c.drawOval(-rx, -ry, rx, ry, fill)
        if (outlined) {
            line.color = OUT
            line.strokeWidth = 1f
            c.drawOval(-rx, -ry, rx, ry, line)
        }
        c.restore()
    }

    // ---- Santa's sleigh ---------------------------------------------------------------------------------------------

    /**
     * Santa's sleigh along its path, moved by [dx], [dy] into the window's canvas: the lead reindeer, the near one, the
     * reins, then the sleigh with Santa and, once he is in, Thomas ([e]). The team flies above the band, gallops on it at
     * 9 rad a second, and stands while the sleigh is stopped.
     */
    fun team(c: Canvas, sl: Sleigh, e: Elf, dx: Float, dy: Float) {
        if (sl.gone) return
        val d = sl.density
        val k = d / 1.5f
        val h = sl.heading
        val body = sl.body
        val near = sl.near
        val lead = sl.lead
        val moving = !sl.stopped
        teamDeer(c, dx + lead.x, dy + lead.y, h, lead.tilt, d, sl.t * GALLOP + LEAD_PHASE, gait(moving, lead))
        teamDeer(c, dx + near.x, dy + near.y, h, near.tilt, d, sl.t * GALLOP, gait(moving, near))
        line.color = REIN
        line.strokeWidth = 0.9f * k
        for (i in 0 until HolidayGeometry.REINS) {
            HolidayGeometry.reinEnds(sl, i) { ax, ay, bx, by -> rein(c, dx, dy, k, ax, ay, bx, by) }
        }
        sleigh(c, dx + body.x, dy + body.y, h, body.tilt, d, sl.t, sl.bye, if (sl.rider) e else null)
    }

    private fun gait(moving: Boolean, p: Sleigh.Place) = if (!moving) STAND else if (p.air) FLY else TROT

    /** One of the sleigh's team: in harness, its head still, no hoof scraping, no breath, no shake. */
    private fun teamDeer(c: Canvas, x: Float, y: Float, facing: Int, tilt: Float, density: Float, ph: Float, gait: Int) =
        deer(c, x, y, facing, tilt, density, ph, gait, look = 0f, paw = -1f, breath = -1f, shake = -1f, harness = true)

    /** A rein from ([ax], [ay]) to ([bx], [by]) of the effects' frame, sagging 3 px under its lower end. */
    private fun rein(c: Canvas, dx: Float, dy: Float, k: Float, ax: Float, ay: Float, bx: Float, by: Float) {
        path.rewind()
        path.moveTo(dx + ax, dy + ay)
        path.quadTo(dx + (ax + bx) / 2f, dy + max(ay, by) + HolidayGeometry.REIN_SAG * k, dx + bx, dy + by)
        c.drawPath(path, line)
    }

    /**
     * The sleigh, its runners' middle at [x], [y], facing [facing], turned by [tilt]: Santa with his sack and a gift behind
     * him, waving his front arm through the goodbye ([bye] seconds into it, -1 with none), and [rider] in front of him.
     */
    private fun sleigh(
        c: Canvas, x: Float, y: Float, facing: Int, tilt: Float, density: Float, t: Float, bye: Float, rider: Elf?,
    ) {
        val k = density / 1.5f
        val off = HolidayGeometry.actor(x, y, facing, tilt, density, HolidayGeometry.SLEIGH, 0, 0) { l, tt, r, b ->
            c.quickReject(l.toFloat(), tt.toFloat(), r.toFloat(), b.toFloat())
        }
        if (off) return
        c.save()
        c.translate(x, y)
        c.scale(facing * k, k)
        if (tilt != 0f) c.rotate(deg(tilt))
        line.color = OUT
        line.strokeWidth = 1f
        fill.color = SACK
        c.drawPath(sack, fill)
        c.drawPath(sack, line)
        fill.color = GIFT
        c.drawRect(-28.5f, -45.5f, -21.5f, -39.5f, fill)
        c.drawRect(-28.5f, -45.5f, -21.5f, -39.5f, line)
        line.color = GOLD
        line.strokeWidth = 1.2f
        c.drawPath(ribbon, line)
        santaArm(c, -16f, -33f, 0.5f, 9f)

        fill.color = RED
        line.color = OUT
        line.strokeWidth = 1f
        c.drawPath(suit, fill)
        c.drawPath(suit, line)
        line.color = WHITE
        line.strokeWidth = 2.4f
        c.drawLine(-6.8f, -34f, -6.2f, -19f, line)
        fill.color = BELT
        c.drawRect(-20.5f, -25f, -20.5f + 15.2f, -25f + 2.8f, fill)
        line.color = GOLD
        line.strokeWidth = 0.8f
        c.drawRect(-10.4f, -25.4f, -10.4f + 3f, -25.4f + 3.6f, line)

        fill.color = SKIN
        line.color = OUT
        line.strokeWidth = 1f
        c.drawCircle(-12.5f, -42.5f, 6.3f, fill)
        c.drawCircle(-12.5f, -42.5f, 6.3f, line)
        fill.color = BEARD
        c.drawPath(beard, fill)
        c.drawPath(beard, line)
        // The moustache.
        oval(c, -9.4f, -40.6f, 2.5f, 1.2f, -0.15f, outlined = true)
        fill.color = SANTA_NOSE
        c.drawCircle(-6.9f, -42.4f, 1.3f, fill)
        fill.color = OUT
        c.drawCircle(-9.2f, -44.6f, 0.85f, fill)
        fill.color = RED
        line.color = OUT
        line.strokeWidth = 1f
        c.drawPath(santaHat, fill)
        c.drawPath(santaHat, line)
        fill.color = WHITE
        c.drawCircle(-28f, -50.2f, 2.3f, fill)
        c.drawCircle(-28f, -50.2f, 2.3f, line)
        c.drawPath(furBand, fill)
        c.drawPath(furBand, line)
        val waving = bye >= 0f
        santaArm(c, -8.5f, -33f, if (waving) PI_F - 0.75f + sin(t * 10f) * 0.35f else 1.3f, if (waving) 10f else 8f)

        if (rider != null) {
            c.save()
            c.translate(Sleigh.SEAT, RIDER_Y)
            HolidayPaint.thomas(c, rider, Elf.Pose.RIDE, 1)
            c.restore()
        }

        fill.color = BODY
        line.color = OUT
        line.strokeWidth = 1f
        c.drawPath(sleighBody, fill)
        c.drawPath(sleighBody, line)
        line.color = GOLD
        line.strokeWidth = 1.5f
        c.drawPath(trim, line)
        fill.color = GOLD
        c.drawCircle(-19f, -27f, 1.4f, fill)
        line.color = OUT
        line.strokeWidth = 3.9f
        c.drawPath(runner, line)
        line.color = GOLD
        line.strokeWidth = 2.2f
        c.drawPath(runner, line)
        c.restore()
    }

    /** One of Santa's arms from [ox], [oy] at [a] rad from straight down, [len] long, and its white glove. */
    private fun santaArm(c: Canvas, ox: Float, oy: Float, a: Float, len: Float) {
        val ex = ox + sin(a) * len
        val ey = oy + cos(a) * len
        line.color = OUT
        line.strokeWidth = 4.6f
        c.drawLine(ox, oy, ex, ey, line)
        line.color = RED
        line.strokeWidth = 3f
        c.drawLine(ox, oy, ex, ey, line)
        fill.color = BEARD
        c.drawCircle(ex, ey, 2f, fill)
        line.color = OUT
        line.strokeWidth = 0.8f
        c.drawCircle(ex, ey, 2f, line)
    }

    // ---- the snowman ------------------------------------------------------------------------------------------------

    /**
     * The snowman as it stands (as far as it is built, melted by [Snowman.melt]) and a second ball left lying beside it,
     * moved by [dx], [dy] into the window's canvas; nothing once it is gone.
     */
    fun snowman(c: Canvas, sm: Snowman, dx: Float, dy: Float) {
        if (sm.gone) return
        val k = sm.density / 1.5f
        if (sm.base.r > 0f) body(c, sm, dx, dy, k)
        if (sm.looseR > 0f) ball(c, dx + sm.looseX, dy + sm.looseY, sm.looseR, 0f, k)
    }

    /** The snowman as it stands, its foot's middle on the drift. */
    private fun body(c: Canvas, sm: Snowman, dx: Float, dy: Float, k: Float) {
        val x = dx + sm.x
        val y = dy + sm.footY
        val reach = HolidayGeometry.SNOWMAN
        if (c.quickReject(x + reach.left * k, y + reach.top * k, x + reach.right * k, y + reach.bottom * k)) return
        val m = sm.melt
        val s = 1f - 0.5f * m
        val d = sm.toward
        val base = sm.base
        val mid = sm.mid
        val head = sm.head
        val hasMid = mid.r > 0f
        val hasHead = head.r > 0f
        c.save()
        c.translate(x, y)
        c.scale(k, k)

        if (hasMid && sm.has(Snowman.Part.ARMS)) {
            line.color = TWIG
            line.strokeWidth = 1.4f
            for (side in SIDES) {
                val ox = mid.cx + side * mid.rx * 0.85f
                val oy = mid.cy - 1f
                val a = side * (0.95f + 0.55f * m)
                val ex = ox + sin(a) * 11f * s
                val ey = oy - cos(a) * 11f * s
                c.drawLine(ox, oy, ex, ey, line)
                // A twig off it.
                val tx = ox + (ex - ox) * 0.6f
                val ty = oy + (ey - oy) * 0.6f
                c.drawLine(tx, ty, ox + (ex - ox) * 0.75f + side * 1.5f, oy + (ey - oy) * 0.75f - 3f * s, line)
            }
        }
        snowball(c, base)
        if (hasMid) snowball(c, mid)
        if (hasHead) snowball(c, head)

        if (hasHead && hasMid && sm.has(Snowman.Part.SCARF)) {
            val ny = mid.cy - mid.ry + 0.8f * s
            val w = head.rx * 1.05f
            // Its end, hanging on the far side and swinging out as it melts.
            c.save()
            c.translate(head.cx - d * w * 0.55f, ny + 1f)
            c.rotate(deg(d * (0.15f + 0.4f * m)))
            fill.color = RED
            c.drawRect(-1.5f * s, 0f, 1.5f * s, 9f * s, fill)
            line.color = OUT
            line.strokeWidth = 0.7f
            c.drawRect(-1.5f * s, 0f, 1.5f * s, 9f * s, line)
            line.color = WHITE
            line.strokeWidth = 0.9f
            c.drawLine(-1.5f * s, 4f * s, 1.5f * s, 4f * s, line)
            c.drawLine(-1.5f * s, 7f * s, 1.5f * s, 7f * s, line)
            c.restore()
            val nx = (head.cx + mid.cx) / 2f
            fill.color = RED
            c.drawOval(nx - w, ny - 1.9f * s, nx + w, ny + 1.9f * s, fill)
            line.color = OUT
            line.strokeWidth = 0.7f
            c.drawOval(nx - w, ny - 1.9f * s, nx + w, ny + 1.9f * s, line)
            line.color = WHITE
            line.strokeWidth = 0.9f
            c.drawLine(nx - w * 0.35f, ny - 1.5f * s, nx - w * 0.35f, ny + 1.5f * s, line)
            c.drawLine(nx + w * 0.35f, ny - 1.5f * s, nx + w * 0.35f, ny + 1.5f * s, line)
        }

        fill.color = OUT
        if (hasMid && sm.has(Snowman.Part.BUTTONS)) {
            for (i in -1..1) c.drawCircle(mid.cx + d * 0.6f, mid.cy + i * 3.4f * s + 1.5f * m, 0.85f * s + 0.2f, fill)
        }
        if (hasHead) {
            // The eyes and the mouth slide down as it melts, and the carrot droops.
            if (sm.has(Snowman.Part.EYES)) {
                val ey = head.cy - 1.3f + 1.4f * m
                for (side in SIDES) c.drawCircle(head.cx + side * 2.1f * s + d * 0.8f, ey, 0.95f * s + 0.15f, fill)
            }
            if (sm.has(Snowman.Part.MOUTH)) {
                for (i in 0 until 4) {
                    val u = i - 1.5f
                    val my = head.cy + 3.1f * s - 0.35f * u * u + 1.2f * m
                    c.drawCircle(head.cx + d * 0.8f + u * 1.5f * s, my, 0.55f * s + 0.1f, fill)
                }
            }
            if (sm.has(Snowman.Part.NOSE)) {
                val bx = head.cx + d * 0.8f
                val by = head.cy + 0.5f
                path.rewind()
                path.moveTo(bx, by - 1.2f * s)
                path.lineTo(bx + d * 7f * s, by + 1f + 3.5f * m)
                path.lineTo(bx, by + 1.2f * s)
                path.close()
                fill.color = CARROT
                c.drawPath(path, fill)
                line.color = OUT
                line.strokeWidth = 0.6f
                c.drawPath(path, line)
            }
            if (sm.has(Snowman.Part.HAT)) {
                c.save()
                c.translate(head.cx, head.cy - head.ry + 0.8f)
                c.rotate(deg(-d * (0.12f + 0.45f * m)))
                c.scale(s, s)
                fill.color = HAT
                line.color = OUT
                line.strokeWidth = 0.7f
                c.drawRect(-4.2f, -8f, 4.2f, 0f, fill)
                c.drawRect(-4.2f, -8f, 4.2f, 0f, line)
                fill.color = RED
                c.drawRect(-4.2f, -2.9f, 4.2f, -2.9f + 1.7f, fill)
                fill.color = HAT
                c.drawOval(-6.6f, -1.4f, 6.6f, 1.4f, fill)
                c.drawOval(-6.6f, -1.4f, 6.6f, 1.4f, line)
                c.restore()
            }
        }
        c.restore()
    }

    /** One of its balls: snow with a rim, and a shade arc low on the side away from the light. */
    private fun snowball(c: Canvas, b: Snowman.Ball) {
        fill.color = DRIFT
        c.drawOval(b.cx - b.rx, b.cy - b.ry, b.cx + b.rx, b.cy + b.ry, fill)
        line.tone(RIM, 0.6f)
        line.strokeWidth = 0.9f
        c.drawOval(b.cx - b.rx, b.cy - b.ry, b.cx + b.rx, b.cy + b.ry, line)
        line.tone(SHADE, 0.28f)
        line.strokeWidth = 1.3f
        val sx = b.rx * 0.72f
        val sy = b.ry * 0.72f
        c.drawArc(b.cx - sx, b.cy - sy, b.cx + sx, b.cy + sy, SHADE_FROM, SHADE_SWEEP, false, line)
    }

    /** The ball Thomas is making, rolling, lifting or holding, moved by [dx], [dy] into the window's canvas. */
    fun ballInMaking(c: Canvas, sm: Snowman, dx: Float, dy: Float) {
        if (sm.gone || !sm.ballOut) return
        ball(c, dx + sm.ballX, dy + sm.ballY, sm.ballR, sm.ballTurn, sm.density / 1.5f)
    }

    /** A loose snowball of [r] board px around [x], [y], turned by [turn] as it rolled: three shade dots show it. */
    private fun ball(c: Canvas, x: Float, y: Float, r: Float, turn: Float, k: Float) {
        if (r <= 0.3f) return
        val reach = (r + 1f) * k
        if (c.quickReject(x - reach, y - reach, x + reach, y + reach)) return
        c.save()
        c.translate(x, y)
        c.scale(k, k)
        fill.color = DRIFT
        c.drawCircle(0f, 0f, r, fill)
        line.tone(RIM, 0.6f)
        line.strokeWidth = 0.9f
        c.drawCircle(0f, 0f, r, line)
        fill.tone(SHADE, 0.35f)
        for (i in 0 until 3) {
            val a = turn + i * 2.1f
            c.drawCircle(cos(a) * r * 0.55f, sin(a) * r * 0.55f, max(0.5f, r * 0.11f), fill)
        }
        c.restore()
    }

    // ---- the snow the acts throw ------------------------------------------------------------------------------------

    /** A hoof's puffs, the shovel's clumps flying, and the puffs they break into, moved by [dx], [dy] into the canvas. */
    fun bits(c: Canvas, v: Visit, dx: Float, dy: Float) {
        val puffs = v.puffs
        val clumps = v.clumps
        if (puffs.isEmpty() && clumps.isEmpty()) return
        val k = v.density / 1.5f
        c.save()
        c.translate(dx, dy)
        line.strokeWidth = 0.6f * k
        for (i in puffs.indices) {
            val p = puffs[i]
            if (c.quickReject(p.x - p.r - 1f, p.y - p.r - 1f, p.x + p.r + 1f, p.y + p.r + 1f)) continue
            fill.tone(SNOW, p.alpha)
            c.drawCircle(p.x, p.y, p.r, fill)
            line.tone(RIM, 0.5f * p.alpha)
            c.drawCircle(p.x, p.y, p.r, line)
        }
        line.strokeWidth = 0.9f * k
        for (i in clumps.indices) {
            val b = clumps[i]
            if (c.quickReject(b.x - b.r - 1f, b.y - b.r - 1f, b.x + b.r + 1f, b.y + b.r + 1f)) continue
            fill.color = DRIFT
            c.drawCircle(b.x, b.y, b.r, fill)
            line.tone(RIM, 0.6f)
            c.drawCircle(b.x, b.y, b.r, line)
        }
        c.restore()
    }

    /** The team gallops at this many rad a second; the lead a little ahead of the near one in its stride. */
    private const val GALLOP = 9f
    private const val LEAD_PHASE = 1.3f
    /** Thomas sits this high in the sleigh, at its seat. */
    private const val RIDER_Y = -10f
    /** A snowball's shade arc, from 1.9 rad round to 2.9, in degrees. */
    private const val SHADE_FROM = 108.862f
    private const val SHADE_SWEEP = 57.296f
    private val SIDES = intArrayOf(-1, 1)
}
