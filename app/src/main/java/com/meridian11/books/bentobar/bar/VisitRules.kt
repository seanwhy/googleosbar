package com.meridian11.books.bentobar.bar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** One of Thomas's acts (docs/design/2.5/acts.md): one at a time, beside his round. */
enum class Act { DEER, SHOVEL, SNOWMAN, SANTA }

/** What a click on Thomas made him do (2.5.1), in the order the clicks of a visit take: turn round, jump, shovel. */
enum class Poke { TURN, JUMP, SHOVEL }

/** Which of his tricks the Holiday item's options leave on. Santa always comes: every visit ends with him. */
data class Tricks(val deer: Boolean = true, val shovel: Boolean = true, val snowman: Boolean = true)

/**
 * The drift on the ground, as Thomas's acts see it, in the visit's frame (x from the screen's left, in px): how deep it
 * is at [depth], and [take], which leaves `keep` of each column in `[from, to)` and says how much it took.
 */
interface Drift {
    fun depth(x: Float): Float
    fun take(from: Float, to: Float, keep: Float): Float
}

/** A scoop of snow the shovel flicked back over his shoulder: it flies up, and falls apart into puffs at its top. */
class Clump internal constructor(x: Float, y: Float, internal var vx: Float, internal var vy: Float, val r: Float) {
    var x = x
        internal set
    var y = y
        internal set
    internal var life = Visit.CLUMP_S
}

/**
 * One visit of Thomas's (docs/design/2.5/acts.md): his round, and the acts that share the stage with it. It decides when
 * an act may start and plays it, telling [elf] what to do in each of its phases; it makes and steps the [deer], the
 * [sleigh] and the [snowman], and the little things the acts throw about ([puffs], [clumps]). No Android types; the
 * layer steps it, and the painter draws what it reads here.
 *
 * **One act at a time.** One may start only while Thomas is on the ground (his round walking or standing, the ground
 * settled, and between the sides' feet); the reindeer also while he waves from a side. Never during a climb, a slide, a
 * sit or a nap, and none once Santa is on his way. The clocks run on his own time (`elf.t`), so nothing comes while the
 * effects are paused: the reindeer every 240 to 420 s, the first snowman 180 to 360 s in and the next 480 to 720 s after
 * it started (only while none stands), the shovel not in the first minute nor within 240 s of the last, and then with a
 * chance of 0.4 as a walk starts over deep snow. Afterwards the round goes on with the leg the act interrupted.
 *
 * **Santa ends every visit** ([goHome]), and any act kindly: the reindeer turns back, the shovel goes, a snowman stays as
 * built. The visit is [gone] once the sleigh has left with Thomas and nobody else is about.
 *
 * **A click on him** (2.5.1, [poke]) turns him round, makes him jump, or gets his shovel out, in turn; only while he is
 * [pokeable]: on the ground as an act may start there, no act on, not mid-jump, Santa not coming.
 *
 * **The snowman** outlives the visit. While the visit lasts it steps it (melting while no snow falls, [snowFalling]);
 * once it is [gone] the layer keeps it and steps it itself, melting. One still standing from an earlier visit is handed
 * in through [snowman], so that Thomas builds no second one beside it.
 *
 * The frame is the layer's: x from the screen's left ([screenW] wide), y from the status bar's lower edge, in px;
 * [climbH] is the sides' height, [side] a side window's width. The board's px are taken times [density] / 1.5.
 */
class Visit(val screenW: Float, val climbH: Float, val side: Float, val density: Float, private val random: Random) {
    /** The phases of the acts: the reindeer's, the shovel's, the snowman's and Santa's, in that order. */
    enum class Phase {
        NOTICE, RUN, CLIMB, CLING, DOWN,
        GO, OUT, SCOOP, AWAY,
        MAKE, ROLL1, BACK, MAKE2, ROLL2, LIFT, PACK, PLACE, DRESS, STEP, ADMIRE,
        READY, HOP, BYE, OFF,
    }

    private val k = density / 1.5f

    /** Thomas. */
    val elf = Elf(screenW, climbH, density)
    /** The tricks the options leave on; read whenever one may start. */
    var tricks = Tricks()
    /** The drift, while Snow down the sides keeps one: the shovel needs it, the reindeer paws it, a snowball takes it up. */
    var drift: Drift? = null
        set(value) {
            field = value
            snowman?.drift = value
        }
    /** Snow falls down the sides: a snowman doesn't melt while Thomas is here. */
    var snowFalling = false

    /** The act on now, or none. */
    var act: Act? = null
        private set
    /** The act's phase. */
    internal var phase: Phase? = null
        private set
    var deer: Reindeer? = null
        private set
    var sleigh: Sleigh? = null
        private set
    /** The snowman of this visit, or one still standing from an earlier one that the layer handed in. */
    var snowman: Snowman? = null
        set(value) {
            field = value
            value?.drift = drift
        }

    private val blown = ArrayList<Puff>()
    private val flying = ArrayList<Clump>()
    /** Snow kicked up by a hoof, or what a flicked scoop fell apart into. */
    val puffs: List<Puff> get() = blown
    val clumps: List<Clump> get() = flying

    /** Santa is on his way, or Thomas is with him and they haven't gone yet. */
    val goingHome: Boolean get() = leaving && !gone
    /** Thomas has gone home with Santa and nobody of the visit is left about: the layer lets it go (not the snowman). */
    val gone: Boolean get() = elf.gone && deer == null && sleigh == null && flying.isEmpty() && blown.isEmpty()
    /** Something moves: the layer draws at 30 frames a second. Thomas asleep alone, or a snowman, counts as still. */
    val moving: Boolean
        get() = !gone &&
            ((!elf.gone && !elf.napping) || deer != null || sleigh != null || flying.isNotEmpty() || blown.isNotEmpty())

    // The clocks, on his own time.
    internal var deerDue = between(DEER_EVERY_FROM, DEER_EVERY_TO)
        private set
    internal var snowmanDue = between(SNOWMAN_FIRST_FROM, SNOWMAN_FIRST_TO)
        private set
    internal var shovelDue = SHOVEL_FIRST
        private set

    /** An act a debug build asked for: it starts at the next moment it may. */
    private var staged: Act? = null
    private var leaving = false
    /** Seconds in the act's phase. */
    private var pt = 0f
    private var groundAt = 0f
    private var placed = false

    // The reindeer's act: Thomas's nearer side, and whether he was up it (the wall variant).
    private var wall = 0
    private var onWall = false

    // The shovel's act: the stretch, the way along it, and the scoop on now.
    private var way = 0
    private var stretchStart = 0f
    private var stretchEnd = 0f
    private var x0 = 0f
    private var took = false
    private var threw = false
    private var load = 0f
    /** A click's shovel with no deep stretch ahead: [POKE_SCOOPS] scoops where he stands, none of them a step. */
    private var here = false
    private var scoops = 0

    /** What the next click does; the rotation is the visit's, kept from click to click. */
    private var nextPoke = Poke.TURN

    // The snowman's act: its spot, the way to the middle, and how far each part of the work has got.
    private var spot = 0f
    private var d = 0
    private var rolled = 0f
    private var part = 0
    private var backed = 0f
    /** What the rolling balls took up already, from..to: each column once. */
    private var takenLo = Float.NaN
    private var takenHi = Float.NaN

    /** The ground is at [y]: the one ground for everyone of the visit. A move ends a shovel act: the drift falls away. */
    fun ground(y: Float) {
        if (placed && abs(y - groundAt) > SnowField.SAME_GROUND && act == Act.SHOVEL) endShovel()
        groundAt = y
        placed = true
        elf.ground(y)
    }

    /**
     * The visit is over: Santa's sleigh comes down the side farther from Thomas and takes him home. The act on now ends
     * kindly: the reindeer turns and leaves by its nearer edge, the shovel goes back in his pocket at once, a snowman in
     * the making stays as built, and Thomas comes down from a side, or stands up, before he goes to the sleigh.
     */
    fun goHome() {
        if (leaving || elf.gone) return
        leaving = true
        staged = null
        val e = elf
        if (act == Act.SNOWMAN) {
            val sm = snowman
            if (sm != null && !sm.leave()) snowman = null
        }
        deer?.turnBack()
        e.goHome()
        sleigh = Sleigh(screenW, side, density, e.x, e.groundY)
        act = Act.SANTA
        phase(Phase.READY)
    }

    /**
     * Debug builds' staged acts (`holiday stage deer|shovel|snowman|santa`): [act] starts at the next moment it may, a
     * snowman in the place of one that stands. A shovel needs a stretch of deep drift toward his nearer side then: the
     * layer fills that corner first. Santa comes at once.
     */
    fun stage(act: Act) {
        if (leaving || elf.gone) return
        if (act == Act.SANTA) goHome() else staged = act
    }

    /** Moves everything on by [dt] seconds, in slices of at most 0.05 s (see [inSlices]). */
    fun step(dt: Float) {
        if (gone) return
        inSlices(dt) { advance(it) }
    }

    private fun advance(dt: Float) {
        val e = elf
        e.begin(dt)
        if (!e.gone) {
            if (act != null) {
                play(dt)
            } else {
                if (e.follow(dt)) thinkShovel()
                // A click's jump or turn first: no act starts mid-air or mid-turn.
                if (act == null && !e.tricking) mayStart()
            }
            e.settle()
        }
        deer?.let { r ->
            if (r.advance(dt, e.x, !e.gone && !e.riding && e.lift < Reindeer.REACH * k, e.groundY)) scrape(r)
            if (r.gone) deer = null
        }
        sleigh?.let { s ->
            s.advance(dt, e.groundY)
            if (s.gone) {
                sleigh = null
                if (act == Act.SANTA) {
                    e.away()
                    done()
                }
            }
        }
        snowman?.let { sm ->
            sm.groundAt(e.groundY)
            sm.advance(dt, melting = !snowFalling)
            if (sm.gone) snowman = null
        }
        bits(dt)
    }

    // ---- A click on him (2.5.1) -------------------------------------------------------------------------------------------

    /**
     * A click does something now: not going home and not gone, no act on, on the ground as an act may start there
     * ([onGround]: not up a side, the ground settled, his round walking or standing, between the sides' feet), and not
     * mid-jump. Clicks during a jump, an act, a climb, a slide, a sit or a nap do nothing.
     */
    val pokeable: Boolean get() = !elf.gone && !leaving && act == null && !elf.jumping && onGround()

    /** Why a click does nothing now, in a few words for a debug build's hook; null: it does something ([pokeable]). */
    val whyNot: String?
        get() {
            if (pokeable) return null
            val e = elf
            return when {
                e.gone -> "gone"
                leaving -> "going home"
                act != null -> "busy (${act?.name?.lowercase()})"
                e.jumping -> "mid-jump"
                e.lift > 0f -> "up a side"
                e.groundMoving -> "the ground moves"
                e.doing != Elf.Pose.WALK && e.doing != Elf.Pose.STAND -> e.doing.name.lowercase()
                else -> "at the edge"
            }
        }

    /**
     * A click on him: while [pokeable], the next of [Poke.TURN], [Poke.JUMP] and [Poke.SHOVEL] in turn (the first of a
     * visit turns him), the shovel passed over while its trick is switched off; what he did, or null and nothing changes.
     *
     * - TURN: he turns round where he is and walks the other way ([Elf.turnRound]).
     * - JUMP: a jump where he stands; his round waits for it and goes on as it was ([Elf.jump]).
     * - SHOVEL: the shovel act toward where he faces over a deep stretch there ([stretch]), or else a short one where he
     *   stands: the shovel out, [POKE_SCOOPS] scoops in place, each flicking a clump of the act's least size and taking
     *   what drift is there (maybe none), and the shovel away. Either counts for the act's own clock ([shovelDue]).
     */
    fun poke(): Poke? {
        if (!pokeable) return null
        val p = if (nextPoke == Poke.SHOVEL && !tricks.shovel) Poke.TURN else nextPoke
        val e = elf
        when (p) {
            Poke.TURN -> e.turnRound()
            Poke.JUMP -> e.jump()
            Poke.SHOVEL -> if (stretch(e.x, if (e.facing > 0) screenW else 0f)) startShovel() else startShovelHere()
        }
        nextPoke = when (p) {
            Poke.TURN -> Poke.JUMP
            Poke.JUMP -> Poke.SHOVEL
            Poke.SHOVEL -> Poke.TURN
        }
        return p
    }

    // ---- When an act may start -----------------------------------------------------------------------------------------

    /** On the ground: not up a side, his round walking or standing, the ground settled, between the sides' feet. */
    private fun onGround(): Boolean {
        val e = elf
        return e.lift == 0f && !e.groundMoving && (e.doing == Elf.Pose.WALK || e.doing == Elf.Pose.STAND) &&
            e.x >= Elf.EDGE * k && e.x <= screenW - Elf.EDGE * k
    }

    private fun mayStart() {
        if (leaving) return
        val e = elf
        val ground = onGround()
        val waving = e.lift > 0f && e.doing == Elf.Pose.WAVE
        val asked = staged
        if (asked == Act.DEER || (tricks.deer && e.t >= deerDue)) {
            val near = if (e.x < screenW / 2) -1 else 1
            val fromWall = if (near < 0) e.x else screenW - e.x
            val toward = e.walkTarget - e.x
            val towards = e.doing == Elf.Pose.WALK && (if (near < 0) toward < 0f else toward > 0f) &&
                fromWall <= min(DEER_NEAR * screenW, DEER_NEAR_MOST * k)
            if (waving || (ground && (asked == Act.DEER || towards))) {
                if (asked == Act.DEER) staged = null
                startDeer(waving)
                return
            }
        }
        if (ground && (asked == Act.SNOWMAN || (tricks.snowman && snowman?.standing != true && e.t >= snowmanDue))) {
            if (asked == Act.SNOWMAN) staged = null
            startSnowman()
            return
        }
        if (asked == Act.SHOVEL && ground) {
            staged = null
            if (stretch(e.x, if (e.x > screenW / 2) screenW else 0f)) startShovel()
        }
    }

    /** As a walk of his round starts: now and then, over a deep stretch along it, the walk is shovelled. */
    private fun thinkShovel() {
        val e = elf
        if (act != null || leaving || !tricks.shovel || drift == null || e.t < shovelDue) return
        if (random.nextFloat() >= SHOVEL_CHANCE) return
        if (onGround() && stretch(e.x, e.walkTarget)) startShovel()
    }

    private fun play(dt: Float) {
        pt += dt
        when (act) {
            Act.DEER -> deerAct(dt)
            Act.SHOVEL -> shovelAct(dt)
            Act.SNOWMAN -> snowmanAct(dt)
            Act.SANTA -> santaAct(dt)
            null -> {}
        }
    }

    private fun phase(p: Phase) {
        phase = p
        pt = 0f
    }

    private fun done() {
        act = null
        phase = null
        pt = 0f
    }

    private fun between(from: Float, to: Float) = from + random.nextFloat() * (to - from)

    // ---- 1 · Reindeer drops by: notice → run → climb → cling → down (from a side: notice → cling) ----------------------

    private fun startDeer(waving: Boolean) {
        val e = elf
        wall = if (e.x < screenW / 2) -1 else 1
        onWall = waving
        deer = Reindeer(screenW, density, wall, e.groundY)
        act = Act.DEER
        phase(Phase.NOTICE)
        deerDue = e.t + between(DEER_EVERY_FROM, DEER_EVERY_TO)
    }

    private fun deerAct(dt: Float) {
        val e = elf
        val wallX = if (wall < 0) Elf.EDGE * k else screenW - Elf.EDGE * k
        when (phase) {
            Phase.NOTICE -> {
                e.notice(pt, wall)
                if (pt >= NOTICE_S) {
                    e.noticed()
                    phase(if (e.lift > 0f) Phase.CLIMB else Phase.RUN)
                }
            }
            Phase.RUN -> if (e.runTo(wallX, dt)) phase(Phase.CLIMB)
            Phase.CLIMB -> {
                // Out of its reach: 0.45 of the side's height from its top, or 80 px up if the ground is higher than that.
                val top = min(HIDE * climbH, e.groundY - Reindeer.REACH * k)
                if (e.climbTo(top, wall, dt)) phase(Phase.CLING)
            }
            Phase.CLING -> {
                e.cling(wall)
                val r = deer
                if (r == null || (r.leaving && abs(r.x - wallX) >= DEER_SAFE * screenW)) {
                    if (onWall) done() else phase(Phase.DOWN)
                }
            }
            Phase.DOWN -> if (e.slideDown(dt)) done()
            else -> done()
        }
    }

    /** A front hoof scraped: snow flies if the drift there is over 1 px deep. */
    private fun scrape(r: Reindeer) {
        val at = r.hoofX
        val depth = drift?.depth(at) ?: return
        if (depth <= 1f * k) return
        repeat(4) {
            blown += Puff(
                at, elf.groundY - depth, -r.facing * (30f + random.nextFloat() * 40f) * k,
                -(40f + random.nextFloat() * 40f) * k, (0.8f + random.nextFloat()) * k, 0.9f,
            )
        }
    }

    // ---- 3 · Shovels the drift: go → out → scoop … → away ------------------------------------------------------------

    /**
     * A stretch along his way from [from] toward [target]: from where the drift first gets deeper than 6 px to where it
     * is under 1 px, a snowman, or a third of the width; at least 36 px long, and on to the screen's edge at a side's
     * foot. True if there is one, kept in [stretchStart], [stretchEnd] and [way].
     */
    private fun stretch(from: Float, target: Float): Boolean {
        val dr = drift ?: return false
        val edge = Elf.EDGE * k
        val to = when {
            target <= edge + k -> 0f
            target >= screenW - edge - k -> screenW
            else -> target
        }
        val dir = if (to > from) 1 else -1
        var start = Float.NaN
        var end = Float.NaN
        var x = from
        while (if (dir > 0) x <= to else x >= to) {
            if (x >= 0f && x < screenW) {
                if (underSnowman(x)) {
                    if (!start.isNaN()) break
                } else {
                    val v = dr.depth(x)
                    if (start.isNaN()) {
                        if (v > SHOVEL_DEEP * k) start = x
                    } else {
                        if (v < k || abs(x - start) > screenW * SHOVEL_MOST) break
                        end = x
                    }
                }
            }
            x += dir * SnowField.COLUMN
        }
        if (start.isNaN() || end.isNaN() || abs(end - start) < SHOVEL_LEAST * k) return false
        stretchStart = start
        stretchEnd = end
        way = dir
        return true
    }

    private fun underSnowman(x: Float): Boolean {
        val sm = snowman ?: return false
        return sm.base.r > 0f && !sm.gone && abs(x - sm.x) < (Snowman.BASE_R + CLEAR) * k
    }

    private fun startShovel() {
        took = false
        threw = false
        load = 0f
        here = false
        act = Act.SHOVEL
        phase(Phase.GO)
    }

    /** A click's shovel with no deep stretch ahead: out where he stands, facing as he does. */
    private fun startShovelHere() {
        val e = elf
        startShovel()
        here = true
        scoops = 0
        way = e.facing
        e.dig(way, SHOVEL_REST_AT, 0f, 0f)
        phase(Phase.OUT)
    }

    private fun shovelAct(dt: Float) {
        val e = elf
        val edge = Elf.EDGE * k
        when (phase) {
            Phase.GO -> {
                val at = max(edge, min(screenW - edge, stretchStart - way * BLADE_NEAR * k))
                if (e.walkTo(at, dt)) {
                    e.dig(way, SHOVEL_REST_AT, 0f, 0f)
                    phase(Phase.OUT)
                }
            }
            Phase.OUT -> {
                val u = min(1f, pt / SHOVEL_OUT_S)
                e.dig(way, SHOVEL_REST_AT + (1f - SHOVEL_REST_AT) * u, u, 0f)
                if (u >= 1f) {
                    phase(Phase.SCOOP)
                    x0 = e.x
                }
            }
            Phase.SCOOP -> {
                val p = min(1f, pt / SCOOP_S)
                // In place (a click's), no step: the blade skims the ground where it is, 20 to 26 px ahead of his feet.
                if (p < PUSH_END && !here) e.shuffle(x0 + way * SCOOP * k * ease(p / PUSH_END), Elf.PUSH_PACE, dt)
                if (p >= TAKE_AT && !took) {
                    val far = if (here) BLADE_FAR else SCOOP + BLADE_FAR
                    load = takeUp(x0 + way * BLADE_NEAR * k, x0 + way * far * k, SCOOP_LEAVES)
                    took = true
                }
                if (p >= FLICK_AT && !threw) {
                    flick()
                    threw = true
                }
                e.dig(way, p, 1f, if (took && !threw) scoopBall() else 0f)
                if (p >= 1f) {
                    val front = e.x + way * BLADE_FAR * k
                    val past = if (way > 0) front >= stretchEnd else front <= stretchEnd
                    val wall = if (way < 0) e.x - SCOOP * k < edge else e.x + SCOOP * k > screenW - edge
                    if (here) scoops++
                    if (if (here) scoops >= POKE_SCOOPS else past || wall) {
                        phase(Phase.AWAY)
                    } else {
                        pt = 0f
                        x0 = e.x
                        took = false
                        threw = false
                        load = 0f
                    }
                }
            }
            Phase.AWAY -> {
                val u = min(1f, pt / SHOVEL_AWAY_S)
                e.dig(way, SHOVEL_REST_AT, 1f - u, 0f)
                if (u >= 1f) endShovel()
            }
            else -> endShovel()
        }
    }

    private fun endShovel() {
        elf.putShovelAway()
        shovelDue = elf.t + SHOVEL_REST
        here = false
        done()
    }

    /** Takes up the drift between [a] and [b], but none under a snowman; what it took, in px of height summed. */
    private fun takeUp(a: Float, b: Float, keep: Float): Float {
        val dr = drift ?: return 0f
        val lo = min(a, b)
        val hi = max(a, b)
        val sm = snowman
        if (sm == null || sm.base.r <= 0f || sm.gone) return dr.take(lo, hi, keep)
        val skipLo = sm.x - (Snowman.BASE_R + CLEAR) * k
        val skipHi = sm.x + (Snowman.BASE_R + CLEAR) * k
        var took = 0f
        if (lo < skipLo) took += dr.take(lo, min(hi, skipLo), keep)
        if (hi > skipHi) took += dr.take(max(lo, skipHi), hi, keep)
        return took
    }

    /**
     * The scoop on the blade as a ball's radius, in the board's px: its load counted in the board's px and columns; a
     * click's scoop in place is always the least.
     */
    private fun scoopBall() = if (here) SCOOP_BALL else min(SCOOP_BALL_MOST, SCOOP_BALL + SCOOP_BALL_GROWS * sqrt(load / (k * k)))

    /** The scoop leaves the blade backward over his shoulder, and falls apart at the top of its arc; one in place always. */
    private fun flick() {
        if (!here && load < k * k) return
        val e = elf
        val s = e.shovel
        s.pose(FLICK_AT)
        flying += Clump(
            e.x + e.facing * s.bladeX * k, e.groundY - e.lift + s.bladeY * k,
            -e.facing * (40f + random.nextFloat() * 30f) * k, -(55f + random.nextFloat() * 25f) * k, scoopBall() * k,
        )
    }

    // ---- 4 · Builds a snowman: go → make → roll1 → back → make2 → roll2 → lift → pack → place → dress → step → admire ---

    private fun startSnowman() {
        val e = elf
        // A staged one takes the place of one that stands.
        snowman?.drop()
        spot = Snowman.spotFor(screenW, e.x)
        d = if (spot < screenW / 2) 1 else -1
        val hat = random.nextFloat() >= SCARF_CHANCE
        snowman = Snowman(spot, d, density, hat).also { it.groundAt(e.groundY) }
        snowmanDue = e.t + between(SNOWMAN_EVERY_FROM, SNOWMAN_EVERY_TO)
        rolled = 0f
        part = 0
        backed = 0f
        takenLo = Float.NaN
        takenHi = Float.NaN
        act = Act.SNOWMAN
        phase(Phase.GO)
    }

    private fun snowmanAct(dt: Float) {
        val e = elf
        val sm = snowman
        if (sm == null) {
            done()
            return
        }
        val at1 = spot + d * ROLL1 * k
        val end2 = spot + d * (Snowman.BASE_R + Snowman.MID_R + 1f) * k
        val at2 = end2 + d * ROLL2 * k
        val pi = PI.toFloat()
        when (phase) {
            Phase.GO, Phase.BACK -> {
                val first = phase == Phase.GO
                val to = (if (first) at1 else at2) + d * (Snowman.BALL_START + BALL_GAP) * k
                if (e.walkTo(to, dt)) phase(if (first) Phase.MAKE else Phase.MAKE2)
            }
            Phase.MAKE, Phase.MAKE2 -> {
                val u = min(1f, pt / MAKE_S)
                val first = phase == Phase.MAKE
                val bx = if (first) at1 else at2
                val r = Snowman.BALL_START * u
                sm.ballAt(bx, r, r, 0f, held = false)
                e.reachFor(Elf.Pose.PACK, -d, bx, sm.footAt(bx) - r * k)
                if (u >= 1f) {
                    rolled = 0f
                    phase(if (first) Phase.ROLL1 else Phase.ROLL2)
                }
            }
            Phase.ROLL1, Phase.ROLL2 -> {
                val first = phase == Phase.ROLL1
                val len = (if (first) ROLL1 else ROLL2) * k
                val from = if (first) at1 else at2
                val most = if (first) Snowman.BASE_R else Snowman.MID_R
                val step = min(len - rolled, PUSH * k * dt)
                rolled += step
                val r = Snowman.BALL_START + (most - Snowman.BALL_START) * (rolled / len)
                val bx = from - d * rolled
                sm.ballAt(bx, r, r, sm.ballTurn - d * step / max(2f * k, r * k), held = false)
                pack(bx, r)
                e.shuffle(bx + d * (r + BALL_GAP) * k, Elf.PUSH_PACE, dt)
                e.reachFor(Elf.Pose.PUSH, -d, bx + d * r * 0.5f * k, sm.footAt(bx) - r * 1.3f * k)
                if (rolled >= len) {
                    if (first) {
                        sm.placeBall(Snowman.BASE_R)
                        e.letGo()
                        phase(Phase.BACK)
                    } else {
                        phase(Phase.LIFT)
                    }
                }
            }
            Phase.LIFT -> {
                val u = min(1f, pt / LIFT_S)
                val top = 2f * Snowman.BASE_R + Snowman.MID_R + 2f
                val bx: Float
                val up: Float
                if (u < 0.5f) {
                    bx = end2
                    up = Snowman.MID_R + (top - Snowman.MID_R) * ease(u / 0.5f)
                } else {
                    val v = ease((u - 0.5f) / 0.5f)
                    bx = end2 + (spot - end2) * v
                    up = top + (Snowman.MID_SEAT - top) * v
                }
                sm.ballAt(bx, up, Snowman.MID_R, sm.ballTurn, held = false)
                val fromX = end2 + d * (Snowman.MID_R + BALL_GAP) * k
                val toX = spot + d * (Snowman.BASE_R + 7f) * k
                e.shuffle(fromX + (toX - fromX) * ease(u), Elf.LIFT_PACE, dt)
                e.reachFor(Elf.Pose.LIFT, -d, bx, sm.footAt(spot) - up * k + Snowman.MID_R * 0.8f * k)
                if (u >= 1f) {
                    sm.placeBall(Snowman.MID_R)
                    phase(Phase.PACK)
                }
            }
            Phase.PACK -> {
                val u = min(1f, pt / PACK_S)
                val bx = e.x - d * HANDS * k
                sm.ballAt(bx, HELD_UP, max(0.5f, Snowman.HEAD_R * ease(u)), 0f, held = true)
                e.reachFor(Elf.Pose.PACK, -d, bx, sm.footAt(e.x) - HELD_UP * k)
                if (u >= 1f) phase(Phase.PLACE)
            }
            Phase.PLACE -> {
                val u = min(1f, pt / PLACE_S)
                val v = ease(u)
                val from = e.x - d * HANDS * k
                val bx = from + (spot - from) * v
                val up = HELD_UP + (Snowman.HEAD_SEAT - HELD_UP) * v + 5f * sin(pi * u)
                sm.ballAt(bx, up, Snowman.HEAD_R, 0f, held = true)
                e.reachFor(Elf.Pose.REACH, -d, bx, sm.footAt(spot) - up * k, PLACE_HOP * k * sin(pi * u))
                if (u >= 1f) {
                    e.letGo()
                    sm.placeBall(Snowman.HEAD_R)
                    part = 0
                    phase(Phase.DRESS)
                }
            }
            Phase.DRESS -> {
                val wear = part == DRESS.size
                val name = if (wear) (if (sm.hat) Snowman.Part.HAT else Snowman.Part.SCARF) else DRESS[part]
                val u = min(1f, pt / (if (wear) WEAR_S else DAB_S))
                val py = sm.partY(name)
                val hop = if (-py > HIGH) DAB_HOP * k * sin(pi * u) else 0f
                e.reachFor(Elf.Pose.REACH, -d, spot + sm.partX(name) * k, sm.footY + py * k, hop)
                if (u >= 0.5f) sm.put(name)
                if (u >= 1f) {
                    e.letGo()
                    part++
                    pt = 0f
                    if (part > DRESS.size) phase(Phase.STEP)
                }
            }
            Phase.STEP -> {
                e.backOff(-d, dt)
                backed += Elf.BACK_SPEED * k * dt
                if (backed >= STEP_BACK * k) phase(Phase.ADMIRE)
            }
            Phase.ADMIRE -> {
                e.cheer(-d)
                if (pt >= ADMIRE_S) {
                    sm.finish()
                    done()
                }
            }
            else -> done()
        }
    }

    /** A rolling ball takes up the drift under it: each column it first rolls over keeps 40 %. */
    private fun pack(bx: Float, r: Float) {
        val dr = drift ?: return
        val lo = bx - 0.5f * r * k
        val hi = bx + 0.5f * r * k
        if (takenLo.isNaN()) {
            dr.take(lo, hi, ROLL_LEAVES)
            takenLo = lo
            takenHi = hi
            return
        }
        if (lo < takenLo) {
            dr.take(lo, takenLo, ROLL_LEAVES)
            takenLo = lo
        }
        if (hi > takenHi) {
            dr.take(takenHi, hi, ROLL_LEAVES)
            takenHi = hi
        }
    }

    // ---- 2 · Santa takes him home: ready → hop → bye → off -------------------------------------------------------------

    private fun santaAct(dt: Float) {
        val e = elf
        val s = sleigh ?: return
        when (phase) {
            Phase.READY -> {
                val there = abs(e.x - s.seatX) <= CLOSE
                when {
                    !e.ready -> e.getReady(dt)
                    !there -> e.walkTo(s.seatX, dt)
                    s.mode == Sleigh.Mode.IN -> e.await(s.from, -LOOK_UP)
                    else -> e.await(s.heading, 0f)
                }
                if (e.ready && s.stopped && abs(e.x - s.seatX) <= CLOSE) {
                    e.await(s.heading, 0f)
                    phase(Phase.HOP)
                }
            }
            Phase.HOP -> {
                val u = min(1f, pt / HOP_S)
                e.hopIn(s.seatX, s.heading, u)
                if (u >= 1f) {
                    e.ride()
                    s.rider = true
                    phase(Phase.BYE)
                }
            }
            Phase.BYE -> {
                s.bye = pt
                e.wave(true)
                if (pt >= BYE_S) {
                    s.bye = -1f
                    e.wave(false)
                    s.leave()
                    phase(Phase.OFF)
                }
            }
            else -> {}
        }
    }

    // ---- Little things: puffs of snow, and the shovel's scoops ---------------------------------------------------------

    private fun bits(dt: Float) {
        fall(blown, dt, k)
        var alive = 0
        for (i in flying.indices) {
            val c = flying[i]
            c.life -= dt
            c.vy += CLUMP_FALL * k * dt
            c.x += c.vx * dt
            c.y += c.vy * dt
            if (c.life <= 0f) {
                burst(c)
                continue
            }
            flying[alive++] = c
        }
        while (flying.size > alive) flying.removeAt(flying.size - 1)
    }

    private fun burst(c: Clump) {
        repeat(BURST) {
            blown += Puff(
                c.x + (random.nextFloat() - 0.5f) * c.r * 2f, c.y + (random.nextFloat() - 0.5f) * c.r,
                c.vx * 0.3f + (random.nextFloat() - 0.5f) * 50f * k, c.vy * 0.2f - random.nextFloat() * 25f * k,
                (0.8f + random.nextFloat() * 1.3f) * k, 1f,
            )
        }
    }

    companion object {
        // The board's numbers, in its px (1.5 per dp), px a second and seconds of his time.
        const val DEER_EVERY_FROM = 240f
        const val DEER_EVERY_TO = 420f
        /** The reindeer comes as he walks toward his nearer side, within this share of the width of it... */
        const val DEER_NEAR = 0.25f
        /** ...and no farther than this. */
        const val DEER_NEAR_MOST = 450f
        /** The "!" before he runs. */
        const val NOTICE_S = 0.7f
        /** He hides up his side until his feet are this share of its height from the top. */
        const val HIDE = 0.45f
        /** He comes down once the reindeer leaving is this share of the width from his side. */
        const val DEER_SAFE = 0.35f

        const val SHOVEL_FIRST = 60f
        const val SHOVEL_REST = 240f
        const val SHOVEL_CHANCE = 0.4f
        /** A stretch starts where the drift is deeper than this... */
        const val SHOVEL_DEEP = 6f
        /** ...is at least this long... */
        const val SHOVEL_LEAST = 36f
        /** ...and at most this share of the width. */
        const val SHOVEL_MOST = 1f / 3f
        /** One scoop: a step of [SCOOP] px over [SCOOP_S]. */
        const val SCOOP = 16f
        const val SCOOP_S = 0.9f
        /** The blade's reach ahead of his feet while he pushes: from its near edge to its tip. */
        const val BLADE_NEAR = 20f
        const val BLADE_FAR = 26f
        /** A scooped column keeps this share. */
        const val SCOOP_LEAVES = 0.15f
        const val SHOVEL_OUT_S = 0.5f
        const val SHOVEL_AWAY_S = 0.4f
        /** In a scoop: the push ends, the snow is taken, the scoop flies. */
        const val PUSH_END = 0.35f
        const val TAKE_AT = 0.38f
        const val FLICK_AT = 0.72f
        /** The shovel's pose while it comes out and goes away. */
        const val SHOVEL_REST_AT = 0.8f
        /** The scoop's ball: min(4.4, 1.8 + 0.3·√load). */
        const val SCOOP_BALL = 1.8f
        const val SCOOP_BALL_GROWS = 0.3f
        const val SCOOP_BALL_MOST = 4.4f
        /** A clump flies this long, falling at [CLUMP_FALL] px a second², then breaks into [BURST] puffs. */
        const val CLUMP_S = 0.32f
        const val CLUMP_FALL = 300f
        const val BURST = 6
        /** The shovel keeps this far off a snowman's base. */
        const val CLEAR = 8f
        /** A click's shovel with no deep stretch ahead: this many scoops where he stands. */
        const val POKE_SCOOPS = 3

        const val SNOWMAN_FIRST_FROM = 180f
        const val SNOWMAN_FIRST_TO = 360f
        const val SNOWMAN_EVERY_FROM = 480f
        const val SNOWMAN_EVERY_TO = 720f
        /** The rolls: the first ball from this far out to the spot, the second this long; pushed at [PUSH] px a second. */
        const val ROLL1 = 130f
        const val ROLL2 = 80f
        const val PUSH = 34f
        /** A column a ball rolls over keeps this share. */
        const val ROLL_LEAVES = 0.4f
        /** He stands this far beyond a ball's edge to push it. */
        const val BALL_GAP = 8f
        const val MAKE_S = 0.6f
        const val LIFT_S = 1.2f
        const val PACK_S = 0.8f
        const val PLACE_S = 0.7f
        /** Each part he puts on, and the scarf or hat last. */
        const val DAB_S = 0.4f
        const val WEAR_S = 0.6f
        const val SCARF_CHANCE = 0.55f
        /** The head in his hands: this far ahead of him, this high. */
        const val HANDS = 9f
        const val HELD_UP = 15f
        /** His hops: placing the head, and putting on a part higher than [HIGH]. */
        const val PLACE_HOP = 9f
        const val DAB_HOP = 6f
        const val HIGH = 34f
        const val STEP_BACK = 36f
        const val ADMIRE_S = 1.8f

        const val HOP_S = 0.55f
        const val BYE_S = 1.5f
        /** He looks up at the coming sleigh, in rad. */
        const val LOOK_UP = 0.22f
        /** Within this many px of the seat, he is at it. */
        private const val CLOSE = 0.5f

        /** What he puts on, in order, before the scarf or hat. */
        private val DRESS =
            arrayOf(Snowman.Part.EYES, Snowman.Part.NOSE, Snowman.Part.MOUTH, Snowman.Part.BUTTONS, Snowman.Part.ARMS)
    }
}
