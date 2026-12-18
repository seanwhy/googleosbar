package com.meridian11.books.bentobar.bar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Thomas the elf (docs/design/2.4/holiday.md, "The pure rules"; his acts are docs/design/2.5/acts.md), from the board's
 * `Elf` demo: his round as a state machine, in px and seconds, with no Android types; the layer steps him and
 * `HolidayPaint.elf` draws him in every window he overlaps.
 *
 * He walks in from the left along the ground to the right edge, climbs the right side until his feet are at 42% of the
 * side's height (counted from its top, as on the board), waves for 2.4 s, slides down, walks to the middle, stands, walks
 * to the left edge, climbs to 30%, waves, slides, walks to a fifth of the width, sits, naps for 6 s, stands, and goes
 * round again. The nap spot is a fifth in from the left, so he never naps over the taskbar's corner. [goHome] ends the
 * visit: down from a side if he is on one, or up if he sits, and then [ready] for Santa's sleigh.
 *
 * Since 2.5 he has acts beside his round: a [Visit] decides when they start and tells him what to do in each phase of one
 * (run for a side, hold on, push a snowball, shovel, hop into the sleigh) through the internal moves below. While an act
 * runs his round waits, and it goes on with the leg it left. A bare Elf only walks his round, and once sent home he
 * waits where he is: what happens then is the visit's.
 *
 * Since 2.5.1 a click on him can turn him round ([turnRound]: the round goes on from a walk the way he then faces) or
 * make him jump where he stands ([jump]: his round waits for it and goes on as it was); the visit says when.
 *
 * The frame is the layer's: x from the screen's left edge ([screenW] wide), y from the status bar's lower edge, in px.
 * [climbH] is the sides' height from there down to the screen's bottom, which the climbs are measured on; his hat never
 * goes above its top. The board was drawn for 1.5 px per dp, so every length and speed of it is taken times
 * [density] / 1.5: walking 46 px a second, climbing 28, sliding 150, and to a ground that moved 260 down and 180 up.
 * What his limbs and the shovel do is given in the board's own px, in his own frame (facing right, his feet at 0, 0),
 * for the painter to draw times density / 1.5 as it draws him.
 */
class Elf(val screenW: Float, val climbH: Float, val density: Float) {
    /**
     * What he is doing, for the painter's rig. 2.4's seven, and 2.5's for the acts: [RUN] for a side, [SURPRISED] by the
     * reindeer's bell, [CLING] up a side out of its reach, [HOP] into the sleigh, [RIDE] in it, [CHEER] (a standing wave
     * at his snowman), [PUSH] a snowball, [PACK] one, [LIFT] the middle ball, [REACH] to put on a part, [SHOVEL].
     */
    enum class Pose {
        WALK, STAND, CLIMB, WAVE, SLIDE, SIT, NAP,
        RUN, SURPRISED, CLING, HOP, RIDE, CHEER, PUSH, PACK, LIFT, REACH, SHOVEL,
    }

    /**
     * The shovel in his front hand, where it is in a scoop, and the pose that goes with it (acts.md, "Pose keyframes"):
     * angles in rad from straight down, + forward; points in the board's px in his frame. Moved in place, never made anew.
     */
    class Shovel internal constructor() {
        /** How much of it shows: 0 in his pocket, 1 in his hand; it grows in and shrinks away. */
        var show = 0f
            internal set
        /** Where it is in a scoop, 0 to 1: the push to 0.35, the lift to 0.55, the flick to 0.8, then back. */
        var at = 0.8f
            private set
        /** The snow riding on the blade, as a ball's radius; 0 with none. */
        var load = 0f
            internal set
        /** His front arm. */
        var front = 0f
            private set
        /** The handle, through his front mitt. */
        var handle = 0f
            private set
        /** How far he leans forward. */
        var lean = 0f
            private set
        /** His front hand: the front arm's end. */
        var handX = 0f
            private set
        var handY = 0f
            private set
        /** The blade's tip, 19 px on along the handle: it skims the ground while he pushes. */
        var bladeX = 0f
            private set
        var bladeY = 0f
            private set
        /** The grip, 8 px back along the handle, which his back arm reaches for. */
        var gripX = 0f
            private set
        var gripY = 0f
            private set

        init {
            pose(0.8f)
        }

        /** The pose at [p] of a scoop, eased between the keyframes. */
        internal fun pose(p: Float) {
            at = p
            var i = 1
            while (i < KEYS.size - 1 && p > KEYS[i][0]) i++
            val a = KEYS[i - 1]
            val b = KEYS[i]
            val u = ease((p - a[0]) / (b[0] - a[0]))
            front = a[1] + (b[1] - a[1]) * u
            handle = a[2] + (b[2] - a[2]) * u
            lean = a[3] + (b[3] - a[3]) * u
            handX = SHOULDER_X + sin(front) * ARM
            handY = SHOULDER_Y + cos(front) * ARM
            val dx = sin(handle)
            val dy = cos(handle)
            bladeX = handX + dx * BLADE
            bladeY = handY + dy * BLADE
            gripX = handX - dx * GRIP
            gripY = handY - dy * GRIP
        }

        internal fun putAway() {
            show = 0f
            load = 0f
            pose(0.8f)
        }

        private companion object {
            /** [p, front arm, handle, lean]. */
            val KEYS = arrayOf(
                floatArrayOf(0f, 1.0f, 0.9f, 0.1f),
                floatArrayOf(0.35f, 1.1f, 0.95f, 0.12f),
                floatArrayOf(0.55f, 1.6f, 1.35f, 0.06f),
                floatArrayOf(0.8f, 2.9f, 3.55f, 0f),
                floatArrayOf(1f, 1.0f, 0.9f, 0.1f),
            )
            /** His front shoulder, and his arm's length to the mitt. */
            const val SHOULDER_X = 3.2f
            const val SHOULDER_Y = -19.5f
            const val ARM = 9f
            const val BLADE = 19f
            const val GRIP = 8f
        }
    }

    /** The board's px to this screen's. */
    private val k = density / 1.5f

    /** Where he stands along the screen: the middle of his feet. */
    var x = -ENTER * k
        private set
    /** How high his feet are above the ground: above 0 on a side, or on the sleigh's seat. */
    var lift = 0f
        private set
    /** A hop off the ground on top of his [lift], in px: up into the sleigh, or putting a snowman's head on. */
    var hop = 0f
        private set
    var pose = Pose.WALK
        private set
    /** 1 facing right, -1 facing left. */
    var facing = 1
        private set
    /** Seconds since he came: what his hat, his waves and his z's swing by, and what the act clocks count. */
    var t = 0f
        private set
    /** His stride's phase, in rad: his legs and arms swing by its sine as he walks, runs, climbs or pushes. */
    var stride = 0f
        private set
    /** His head tipped back, in rad: looking up for the sleigh. */
    var look = 0f
        private set
    /** Seconds since the "!" over his head came, or -1 with none. */
    var bubble = -1f
        private set
    /** Waving goodbye from the sleigh. */
    var waving = false
        private set
    /** In the sleigh: it draws him, in his sit pose at its seat, and he is not drawn by himself. */
    var riding = false
        private set
    /** His arms reach for a point ([aimX], [aimY]: board px, his frame) while he pushes, packs, lifts or reaches. */
    var aiming = false
        private set
    var aimX = 0f
        private set
    var aimY = 0f
        private set
    /** The shovel, while he has it out ([Shovel.show] above 0). */
    val shovel = Shovel()
    /** Gone home in Santa's sleigh: nothing of him is drawn, and steps do nothing. */
    var gone = false
        private set
    /** Asleep at the nap spot: the layer draws him at 8 frames a second. */
    val napping: Boolean get() = !gone && pose == Pose.NAP

    /** Where his feet are: the ground he stands on (on its way to a ground that moved) less his [lift] and [hop]. */
    val y: Float get() = eased - lift - hop
    /** The ground under him, on its way to a ground that moved: the one ground everyone of his visit stands on. */
    val groundY: Float get() = eased

    /** The "!" pops in: from nothing to 1.25 at 0.16 s, and back to 1 by 0.3 s; 0 with none. */
    val bubbleScale: Float
        get() = when {
            bubble < 0f -> 0f
            bubble < POP_TOP_S -> POP_MOST * bubble / POP_TOP_S
            bubble < POP_S -> POP_MOST - (POP_MOST - 1f) * (bubble - POP_TOP_S) / (POP_S - POP_TOP_S)
            else -> 1f
        }

    /** His startled hop as the "!" pops, in the board's px: up to 3.5 and down again over 0.3 s. */
    val startle: Float
        get() = if (pose != Pose.SURPRISED || bubble < 0f || bubble >= POP_S) 0f
        else STARTLE * sin(PI.toFloat() * bubble / POP_S)

    /** The ground he was given, and the one under him on its way there. */
    private var target = climbH
    private var eased = climbH
    private var placed = false

    /** The ground is still on its way to the one he was given. */
    internal var groundMoving = false
        private set

    private var leg = 0
    private var held = 0f
    private var dir = 1
    private var leaving = false
    /** Sent home while sitting or napping: he stands up first, for [UP_S]. */
    private var rising = false
    private var risen = 0f

    /** Sent home, he is down from a side and on his feet: the visit takes him to the sleigh. */
    internal var ready = false
        private set

    /** Seconds into a click's jump, or -1 with none: his round waits meanwhile ([jump]). */
    private var jumped = -1f
    /** What is left of the stand a click's turn begins with ([turnRound]): his round waits meanwhile. */
    private var turning = 0f

    /** In a click's jump: off the ground by [hop], his round waiting. */
    internal val jumping: Boolean get() = jumped >= 0f

    /** A click's jump or turn is under way: no act starts meanwhile. */
    internal val tricking: Boolean get() = jumped >= 0f || turning > 0f

    private class Leg(val act: Pose, val to: Float = 0f, val side: Int = 0, val hold: Float = 0f)

    /** The round. A walk's [Leg.to] is an x; a climb's a share of [climbH] from the top his feet stop at. */
    private val plan = arrayOf(
        Leg(Pose.WALK, to = screenW - EDGE * k),
        Leg(Pose.CLIMB, side = 1, to = 0.42f),
        Leg(Pose.WAVE, hold = 2.4f),
        Leg(Pose.SLIDE),
        Leg(Pose.WALK, to = screenW * 0.55f),
        Leg(Pose.STAND, hold = 1.2f),
        Leg(Pose.WALK, to = EDGE * k),
        Leg(Pose.CLIMB, side = -1, to = 0.30f),
        Leg(Pose.WAVE, hold = 1.8f),
        Leg(Pose.SLIDE),
        Leg(Pose.WALK, to = screenW * NAP_SPOT),
        Leg(Pose.SIT, hold = 1f),
        Leg(Pose.NAP, hold = 6f),
        Leg(Pose.STAND, hold = 0.8f),
    )

    /** The leg of his round he is on, or the one an act interrupted. */
    internal val doing: Pose get() = plan[leg].act

    /** Where the walk of his round goes, while [doing] is a walk. */
    internal val walkTarget: Float get() = plan[leg].to

    /**
     * The ground is at [y]: the taskbar's top edge, or the screen's bottom with none. The first is taken as it is; a
     * later one he drops or hops to (sliding meanwhile), and on a side he holds on where he is until he slides down.
     */
    fun ground(y: Float) {
        target = y
        if (!placed) {
            eased = y
            placed = true
        }
    }

    /**
     * The visit is over: whatever he was doing ends (the shovel goes back in his pocket, the "!" and his reaching with
     * it), and he gets [ready] for the sleigh: down from a side first, or up for half a second if he sits or naps.
     */
    fun goHome() {
        if (leaving || gone) return
        leaving = true
        shovel.putAway()
        bubble = -1f
        hop = 0f
        jumped = -1f
        turning = 0f
        aiming = false
        look = 0f
        waving = false
        rising = lift == 0f && (doing == Pose.SIT || doing == Pose.NAP)
        risen = 0f
        ready = lift == 0f && !rising
    }

    /**
     * Debug builds' staged look (`holiday stage nap`): asleep at the nap spot now, his whole nap ahead, then up and round
     * again. Nothing once he has been sent home.
     */
    internal fun napNow() {
        if (leaving || gone) return
        x = screenW * NAP_SPOT
        lift = 0f
        hop = 0f
        jumped = -1f
        turning = 0f
        dir = 1
        facing = 1
        leg = plan.indexOfFirst { it.act == Pose.NAP }
        held = 0f
        pose = Pose.NAP
    }

    /** Moves him on by [dt] seconds, in slices of at most 0.05 s (see [inSlices]): his round, or getting ready to go. */
    fun step(dt: Float) {
        if (gone) return
        inSlices(dt) {
            begin(it)
            if (leaving) getReady(it) else follow(it)
            settle()
        }
    }

    // ---- What a slice is made of; a Visit runs them itself -------------------------------------------------------------

    /** His time, while he is here, and the ground eased on (which goes on after he has gone, for those still about). */
    internal fun begin(dt: Float) {
        if (!gone) t += dt
        val gap = target - eased
        groundMoving = abs(gap) > SETTLED
        if (groundMoving) {
            val reach = (if (gap > 0f) DROP else HOP) * k * dt
            val move = if (abs(gap) <= reach) gap else sign(gap) * reach
            eased = if (abs(gap) <= reach) target else eased + move
            // On a side he holds on where he is; a ground that comes up to him lifts him.
            if (lift > 0f && !riding && !gone) lift = max(0f, lift + move)
        } else {
            eased = target
        }
    }

    /** While the ground still moves he shows his slide on it (2.4), unless he is up a side, hopping or riding. */
    internal fun settle() {
        if (groundMoving && lift == 0f && !riding && pose != Pose.HOP && !gone) pose = Pose.SLIDE
    }

    /**
     * His round, by [dt]; true as a walk leg starts (when the shovel may come out). A click's jump, then what is left of a
     * turn's stand, come first: the round waits for them, and goes on with the time they leave.
     */
    internal fun follow(dt: Float): Boolean {
        var left = dt
        if (jumped >= 0f) {
            jumped += left
            if (jumped < JUMP_S) {
                pose = Pose.HOP
                hop = JUMP_UP * k * sin(PI.toFloat() * jumped / JUMP_S)
                return false
            }
            left = jumped - JUMP_S
            jumped = -1f
            hop = 0f
        }
        if (turning > 0f) {
            pose = Pose.STAND
            turning -= left
            if (turning > 0f) return false
            left = -turning
            turning = 0f
        }
        return round(left)
    }

    /** The leg he is on, by [dt]; true as a walk leg starts. */
    private fun round(dt: Float): Boolean {
        val p = plan[leg]
        when (p.act) {
            Pose.WALK -> if (walkTo(p.to, dt)) return next()
            Pose.CLIMB -> {
                facing = p.side
                pose = Pose.CLIMB
                stride += CLIMB_PACE * dt
                val top = max(p.to * climbH, TALL * k)
                lift += CLIMB * k * dt
                if (eased - lift <= top) {
                    lift = max(0f, eased - top)
                    return next()
                }
            }
            Pose.SLIDE -> if (slideDown(dt)) return next()
            else -> {
                pose = p.act
                facing = if (p.act == Pose.WAVE) wall() else dir
                held += dt
                if (held >= p.hold) return next()
            }
        }
        return false
    }

    /** Sent home: down from a side, or up from sitting, until he is [ready]; then he stands where he is. */
    internal fun getReady(dt: Float) {
        when {
            ready -> pose = Pose.STAND
            lift > 0f -> if (slideDown(dt)) ready = true
            else -> {
                pose = Pose.STAND
                risen += dt
                if (risen >= UP_S) ready = true
            }
        }
    }

    // ---- A click (2.5.1): the visit says when ----------------------------------------------------------------------------

    /**
     * A click turns him round where he is: facing the other way at once, he stands for [TURN_S] and walks on that way.
     * His round goes on from its next walk leg, in its order from the one he is on, whose target lies the way he now
     * faces from where he is; the legs after that walk follow as ever. At a side's foot, facing that side, no walk goes
     * that way: he climbs it.
     */
    internal fun turnRound() {
        val way = -facing
        var to = -1
        for (i in plan.indices) {
            val j = (leg + i) % plan.size
            val p = plan[j]
            if (p.act == Pose.WALK && (p.to - x) * way > CLOSE) {
                to = j
                break
            }
        }
        if (to < 0) to = plan.indexOfFirst { it.act == Pose.CLIMB && it.side == way }
        leg = to
        held = 0f
        dir = way
        facing = way
        pose = Pose.STAND
        turning = TURN_S
    }

    /** A click's jump where he stands: up [JUMP_UP] and down again over [JUMP_S], smoothly, in his hop's pose. */
    internal fun jump() {
        jumped = 0f
        pose = Pose.HOP
    }

    // ---- The moves a visit's acts are made of --------------------------------------------------------------------------

    /** Walks toward [to] at [speed] (the board's px a second; his walk unless said); true once he is there. */
    internal fun walkTo(to: Float, dt: Float, speed: Float = WALK): Boolean {
        pose = Pose.WALK
        stride += WALK_PACE * (speed / WALK) * dt
        return go(to, speed * k * dt)
    }

    /** Runs for [to] at his run, twice his walk; true once he is there. */
    internal fun runTo(to: Float, dt: Float): Boolean {
        pose = Pose.RUN
        stride += RUN_PACE * dt
        return go(to, RUN * k * dt)
    }

    private fun go(to: Float, reach: Float): Boolean {
        lift = 0f
        if (to != x) {
            dir = if (to > x) 1 else -1
            facing = dir
        }
        if (abs(to - x) <= reach) {
            x = to
            return true
        }
        x += dir * reach
        return false
    }

    /** The "!" for [age] seconds: surprised and facing away from [wall] (the way the bell comes), or clinging up it. */
    internal fun notice(age: Float, wall: Int) {
        bubble = age
        if (lift > 0f) {
            pose = Pose.CLING
            facing = wall
        } else {
            pose = Pose.SURPRISED
            facing = -wall
        }
    }

    internal fun noticed() {
        bubble = -1f
    }

    /** Up the side at [wall] at the hurried climb, until his feet are at [top]; true once there (or higher already). */
    internal fun climbTo(top: Float, wall: Int, dt: Float): Boolean {
        facing = wall
        val stop = max(top, TALL * k)
        if (eased - lift <= stop + CLOSE) {
            // There: onto the top exactly, unless he is higher already.
            if (eased - lift > stop) lift = eased - stop
            return true
        }
        pose = Pose.CLIMB
        lift = min(eased - stop, lift + CLIMB_FAST * k * dt)
        stride += HURRY_PACE * dt
        return false
    }

    internal fun cling(wall: Int) {
        pose = Pose.CLING
        facing = wall
    }

    /** Slides down his side; true once his feet are on the ground. */
    internal fun slideDown(dt: Float): Boolean {
        pose = Pose.SLIDE
        facing = wall()
        lift = max(0f, lift - SLIDE * k * dt)
        return lift == 0f
    }

    /** The shovel out, facing [way]: at [at] of a scoop, [show] of it in his hand, a ball of [load] on the blade. */
    internal fun dig(way: Int, at: Float, show: Float, load: Float) {
        pose = Pose.SHOVEL
        facing = way
        shovel.show = show
        shovel.load = load
        shovel.pose(at)
    }

    internal fun putShovelAway() = shovel.putAway()

    /** Moved to [to] by his work (a scoop's step, a rolling ball, the ball he lifts), his legs at [pace] rad a second. */
    internal fun shuffle(to: Float, pace: Float, dt: Float) {
        x = to
        stride += pace * dt
    }

    /** In [how] (push, pack, lift, reach), facing [way], his arms reaching for [wx], [wy]; [hop] px off the ground. */
    internal fun reachFor(how: Pose, way: Int, wx: Float, wy: Float, hop: Float = 0f) {
        pose = how
        facing = way
        this.hop = hop
        aiming = true
        aimX = (wx - x) * facing / k
        aimY = (wy - (eased - lift - hop)) / k
    }

    internal fun letGo() {
        aiming = false
        hop = 0f
    }

    /** Steps back from his snowman, still facing it ([way]). */
    internal fun backOff(way: Int, dt: Float) {
        pose = Pose.WALK
        facing = way
        lift = 0f
        x -= way * BACK_SPEED * k * dt
        stride -= BACK_PACE * dt
    }

    /** A standing wave, facing [way]. */
    internal fun cheer(way: Int) {
        pose = Pose.CHEER
        facing = way
    }

    /** Waits for the sleigh, facing [way], his head tipped back by [look]. */
    internal fun await(way: Int, look: Float) {
        pose = Pose.STAND
        facing = way
        this.look = look
    }

    /** Hopping into the sleigh at [seat], facing [way], [u] of the hop done: up onto the seat, over a 20 px arc. */
    internal fun hopIn(seat: Float, way: Int, u: Float) {
        pose = Pose.HOP
        facing = way
        x = seat
        look = 0f
        lift = SEAT_UP * k * ease(u)
        hop = HOP_UP * k * sin(PI.toFloat() * u)
    }

    internal fun ride() {
        pose = Pose.RIDE
        hop = 0f
        riding = true
    }

    internal fun wave(on: Boolean) {
        waving = on
    }

    /** Off in the sleigh: the visit is over. */
    internal fun away() {
        gone = true
        riding = false
        waving = false
    }

    /** The nearer side: where he faces on a wall. */
    private fun wall() = if (x > screenW / 2) 1 else -1

    /** On to the next leg; true if it is a walk. */
    private fun next(): Boolean {
        leg = (leg + 1) % plan.size
        held = 0f
        return plan[leg].act == Pose.WALK
    }

    companion object {
        // The board's numbers, in its px (1.5 per dp) and px a second.
        /** He starts this far off the left edge. */
        const val ENTER = 24f
        /** Where he stands to climb, from the edge: his feet touch it. */
        const val EDGE = 13f
        /** From his soles to his hat's tip. */
        const val TALL = 47f
        const val WALK = 46f
        const val CLIMB = 28f
        const val SLIDE = 150f
        /** Running for a side: twice his walk. */
        const val RUN = 92f
        /** Climbing out of a reindeer's reach. */
        const val CLIMB_FAST = 70f
        /** Stepping back from his snowman. */
        const val BACK_SPEED = 30f
        /** To a ground that went down. */
        const val DROP = 260f
        /** To a ground that came up. */
        const val HOP = 180f
        /** The nap spot, as a share of the width from the left. */
        const val NAP_SPOT = 0.2f
        /** A ground less than this many px off is reached. */
        const val SETTLED = 0.5f
        /** Seconds he takes to stand up when sent home sitting or napping. */
        const val UP_S = 0.5f
        /** The sleigh's seat, above the ground; and the hop's arc into it. */
        const val SEAT_UP = 13f
        const val HOP_UP = 20f
        /** A click's jump: this high, over this long. */
        const val JUMP_UP = 22f
        const val JUMP_S = 0.55f
        /** A click's turn: he stands this long, facing the other way, before he walks on. */
        const val TURN_S = 0.25f

        // His stride's pace, in rad a second (the walk's at his walking speed).
        const val WALK_PACE = 8f
        const val CLIMB_PACE = 6f
        const val RUN_PACE = 16f
        const val HURRY_PACE = 15f
        const val PUSH_PACE = 5f
        const val LIFT_PACE = 4f
        const val BACK_PACE = 6f

        /** A climb this close to its top, in px, is there. */
        private const val CLOSE = 0.5f

        /** The "!" pops to [POP_MOST] at [POP_TOP_S] and settles at 1 by [POP_S]. */
        private const val POP_MOST = 1.25f
        private const val POP_TOP_S = 0.16f
        private const val POP_S = 0.3f
        private const val STARTLE = 3.5f
    }
}

/** The smooth step: 0 at 0, 1 at 1, flat at both ends; [u] is held to 0..1. */
internal fun ease(u: Float): Float {
    val v = u.coerceIn(0f, 1f)
    return v * v * (3f - 2f * v)
}
