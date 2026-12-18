package com.meridian11.books.bentobar.game

import kotlin.math.abs
import kotlin.math.sign

/** What a cell of the level is: air, snow, ice, or a gift in one of three wrappings (the look only). */
object Cell {
    const val AIR = 0
    const val SNOW = 1
    const val ICE = 2
    /** The first wrapping; the others are [GIFT] + 1 and [GIFT] + 2. */
    const val GIFT = 3
    const val WRAPPINGS = 3

    /** Snow and gifts can be dug; ice can't. */
    fun diggable(v: Int): Boolean = v == SNOW || v >= GIFT
}

/** What an elf does. [grounded] are the acts on the ground: a job that needs the ground can be given then. */
enum class Act {
    FALL, WALK, CLIMB, STOP, BUILD, DIG, SHRUG, DAZED, HOME, GONE;

    val grounded: Boolean get() = this == WALK || this == STOP || this == BUILD || this == DIG || this == SHRUG
}

/** The jobs, in the job bar's order (keys 1 to 5). */
enum class Job { CLIMB, GLIDE, STOP, BUILD, DIG }

/** How an elf's round ended: still about (or not yet decided), in the sleigh, or out (dazed, or into the deep snow). */
enum class Fate { NONE, HOME, OUT }

/** A place in cells: the column, and the row of an elf's feet. */
data class Spot(val x: Int, val y: Int)

/** A box a builder laid: [x], [y] its top-left cell, [wrap] the gift's cell value. For drawing its ribbon. */
data class Box(val x: Int, val y: Int, val w: Int, val h: Int, val wrap: Int)

/** Something the drawing turns into a puff or a sparkle, at a cell; [id] is the elf's. */
data class Event(val kind: Kind, val id: Int, val x: Int, val y: Int) {
    enum class Kind {
        /** An elf came out of the chimney. */
        DROP,
        /** A fall of 4 cells or more ended on its feet. */
        LAND,
        /** A fall too far ended in a snow pile. */
        DAZE,
        /** An elf fell out of the bottom, into the deep snow. */
        DEEP,
        /** A box was laid; at its middle. */
        BOX,
        /** A builder had no room to step up and walks on. */
        BLOCKED,
        /** A row was dug; at the digger's new feet. */
        DIG,
        /** An elf reached the sleigh. */
        HOME,
        /** A job was given. */
        JOB,
        /** A stopper was let go. */
        GO,
    }
}

/**
 * One elf (game.md, "An elf"). [x], [y] are its column and the row of its feet; it has no width in the rules and stands
 * [GameRules.ELF_H] cells tall. [t] counts steps in the current act, [n] is the boxes left in a Build, [fall] the cells
 * fallen. [climber] and [glider] last for the round. For drawing only: [px], [py] are where it was before its last move,
 * [mv] the step of that move and [rate] its length in steps, so a frame can draw it between the two.
 */
class Elf internal constructor(val id: Int, x: Int, y: Int, dir: Int, step: Int) {
    var x = x; internal set
    var y = y; internal set
    /** +1 facing right, -1 facing left. */
    var dir = dir; internal set
    var act = Act.FALL; internal set
    var t = 0; internal set
    var n = 0; internal set
    var fall = 0; internal set
    var climber = false; internal set
    var glider = false; internal set
    var fate = Fate.NONE; internal set
    var px = x; internal set
    var py = y; internal set
    var mv = step; internal set
    var rate = 1; internal set
}

/**
 * One round of a [level]: the cells (a [GameRules.W] x [GameRules.H] grid, row 0 at the top, one [Cell] value a cell),
 * the elves in the order they appeared, the counts, and the [events] of the steps since the caller last cleared them.
 * [version] grows whenever a cell changes, so a drawing of the terrain can be kept until then.
 */
class Round internal constructor(val level: Level, val cells: ByteArray, val chimney: Spot, val sleigh: Spot) {
    val total: Int get() = level.elves
    val need: Int get() = level.need
    val every: Int get() = level.every

    var step = 0; internal set
    var version = 1; internal set
    var released = 0; internal set
    var home = 0; internal set
    var out = 0; internal set
    var outcome = Outcome.RUNNING; internal set
    /** Ended by "Let them all go home" rather than by itself. */
    var early = false; internal set

    internal val jobs = IntArray(Job.entries.size) { level.jobs[Job.entries[it]] ?: 0 }
    internal val elfList = ArrayList<Elf>()
    internal val boxList = ArrayList<Box>()

    val elves: List<Elf> get() = elfList
    val boxes: List<Box> get() = boxList
    /** What happened since the caller last cleared it; the rules only add to it. */
    val events = ArrayList<Event>()

    /** How many of [job] are left. */
    fun left(job: Job): Int = jobs[job.ordinal]

    /** The cell at [x], [y]; outside the level, air. */
    fun cell(x: Int, y: Int): Int =
        if (x < 0 || x >= GameRules.W || y < 0 || y >= GameRules.H) Cell.AIR else cells[y * GameRules.W + x].toInt()

    fun solid(x: Int, y: Int): Boolean = cell(x, y) != Cell.AIR

    internal fun set(x: Int, y: Int, v: Int) {
        if (x >= 0 && x < GameRules.W && y >= 0 && y < GameRules.H) cells[y * GameRules.W + x] = v.toByte()
    }
}

enum class Outcome { RUNNING, WON, LOST }

/** Why an elf can't take a job: the note under the level says it (game.md, "Giving a job"). */
enum class Refusal {
    /** The round has ended. */
    OVER,
    /** Dazed (home and gone are never picked). No note. */
    BUSY,
    /** None of the job is left in this level: "No Dig left in this level". */
    NONE_LEFT,
    /** A climber given Climb, a glider Glide, a digger Dig: "That elf climbs already" and so on. */
    ALREADY,
    /** Stop, Build or Dig for an elf in the air or on a wall: "Only an elf on the ground can stop" and so on. */
    NOT_ON_GROUND,
    /** Dig on ice, or over the level's last row: "Ice can't be dug: try a snowy spot". */
    ICE,
}

/** What a click or a tap gives the chosen job to. */
sealed interface Pick {
    /** The elf that takes it. */
    data class Elf(val id: Int) : Pick
    /** Elves were there, and none can take it: why the nearest can't. */
    data class Refused(val reason: Refusal) : Pick
    /** Nobody there. */
    data object None : Pick
}

/** The note at the top of the level, one at a time (game.md, "The end of a round"). */
enum class Note { PAUSED, STOPPERS, CANT_WIN, ENOUGH }

/**
 * Where a round stands: [about] elves in the level and not dazed, of whom [stopping] stop, [waiting] still to drop.
 */
data class Status(
    val outcome: Outcome,
    val early: Boolean,
    val home: Int,
    val out: Int,
    val about: Int,
    val waiting: Int,
    val stopping: Int,
    val need: Int,
) {
    /** Enough are home, about or still to drop to win. */
    val canWin: Boolean get() = home + about + waiting >= need
    /** Every elf still about stops, and none is to drop. */
    val onlyStoppers: Boolean get() = waiting == 0 && about > 0 && about == stopping

    /** The one note to show while the round runs ([paused] is the window's), the first in game.md's order; null for none. */
    fun note(paused: Boolean): Note? = when {
        outcome != Outcome.RUNNING -> null
        paused -> Note.PAUSED
        onlyStoppers -> Note.STOPPERS
        !canWin -> Note.CANT_WIN
        home >= need && about + waiting > 0 -> Note.ENOUGH
        else -> null
    }
}

/**
 * The rules of "To the sleigh" (docs/design/2.5/game.md, "The rules"), as the design's prototype plays them, number for
 * number: fixed steps of 1/30 s, whole numbers, no clock and no randomness, so the same level with the same jobs at the
 * same steps gives the same round, cell for cell. Drawing only interpolates between steps; the window runs the steps.
 */
object GameRules {
    /** One step is 1/30 s. */
    const val STEPS_PER_SECOND = 30
    /** Faster runs three steps for each one. */
    const val FAST_STEPS = 3
    /** The level, in cells (16:9). */
    const val W = 160
    const val H = 90
    /** One character of a level's map is 2 x 2 cells. */
    const val MAP_SCALE = 2
    /** An elf stands 6 cells tall (its column only: elves have no width in the rules). */
    const val ELF_H = 6
    /** Walks 1 cell every 3 steps: 10 cells a second. */
    const val WALK_EVERY = 3
    /** Walks up a rise of 1 or 2 cells; 3 or more is a wall. */
    const val STEP_UP = 2
    /** Walks down a drop of up to 3 cells; 4 or more is a fall. */
    const val STEP_DOWN = 3
    /** A fall of 30 cells or more (five elf heights) ends dazed, out of the round. */
    const val DAZE_FALL = 30
    /** A glider's snowflake opens after 8 cells of falling... */
    const val GLIDE_OPEN = 8
    /** ...then it sinks 1 cell every 3 steps; before that 1 cell a step. */
    const val GLIDE_EVERY = 3
    /** Climbs 1 cell every 4 steps. */
    const val CLIMB_EVERY = 4
    /** A walker turns round when its next cell is within 3 cells of a stopping elf ahead of it. */
    const val STOP_REACH = 3
    /** Boxes in one Build. */
    const val BUILD_BOXES = 6
    /** A box is 4 cells long and 2 high. */
    const val BOX_W = 4
    const val BOX_H = 2
    /** After a box the builder steps 3 cells on (and [BOX_H] up). */
    const val BOX_ADVANCE = 3
    /** One box every 12 steps. */
    const val BUILD_EVERY = 12
    /** A hole is 3 + 1 + 3 = 7 cells wide, centred on the digger. */
    const val DIG_HALF = 3
    /** Digs one row every 6 steps. */
    const val DIG_EVERY = 6
    /** A shrug when a Build runs out or a Dig hits ice. */
    const val SHRUG_STEPS = 15
    /** Sits dazed 2.5 s, then leaves the level. */
    const val DAZE_STEPS = 75
    /** The hop into the sleigh. */
    const val HOME_STEPS = 15
    /** The first elf drops at step 20. */
    const val RELEASE_FIRST = 20
    /** The sleigh takes an elf whose column is within 4 of its marker... */
    const val SLEIGH_REACH = 4
    /** ...and whose feet are 0 to 5 cells above its runners. */
    const val SLEIGH_DEPTH = 5
    /** How far around an elf's body a click still finds it... */
    const val HIT_PAD = 1
    /** ...and a tap or a pen. */
    const val HIT_PAD_TOUCH = 3

    /** A fall this long or longer that ends on its feet raises a [Event.Kind.LAND] puff. */
    private const val LAND_PUFF = 4
    /** The steps a builder's step up after a box is drawn over. */
    private const val BOX_STEP_RATE = 6

    /** A new round of [level], at step 0, nobody out yet. */
    fun newRound(level: Level): Round {
        val cells = ByteArray(W * H)
        var chimney: Spot? = null
        var sleigh: Spot? = null
        val s = MAP_SCALE
        level.map.forEachIndexed { r, row ->
            for (c in row.indices) {
                val ch = row[c]
                val v = when (ch) {
                    '#' -> Cell.SNOW
                    '=' -> Cell.ICE
                    else -> Cell.AIR
                }
                if (ch == 'C') chimney = Spot(c * s, r * s + s - 1)
                if (ch == 'S') sleigh = Spot(c * s, r * s + s - 1)
                for (dy in 0 until s) for (dx in 0 until s) cells[(r * s + dy) * W + c * s + dx] = v.toByte()
            }
        }
        return Round(level, cells, requireNotNull(chimney) { "a level has a chimney" }, requireNotNull(sleigh) { "a level has a sleigh" })
    }

    /**
     * One step: the next elf drops if one is due, every elf is updated once in the order they appeared, and the round
     * ends once every elf has appeared and is gone. An ended round takes no more steps.
     */
    fun step(r: Round) {
        if (r.outcome != Outcome.RUNNING) return
        if (r.released < r.total && r.step >= RELEASE_FIRST && (r.step - RELEASE_FIRST) % r.every == 0) spawn(r)
        for (e in r.elfList) update(r, e)
        if (r.released == r.total && r.elfList.all { it.act == Act.GONE }) r.outcome = if (r.home >= r.need) Outcome.WON else Outcome.LOST
        r.step++
    }

    /** Why [e] can't take [job] now; null when it can. Stop on a stopping elf lets it go, whatever is left. */
    fun refuses(r: Round, e: Elf, job: Job): Refusal? {
        if (r.outcome != Outcome.RUNNING) return Refusal.OVER
        if (e.act == Act.HOME || e.act == Act.DAZED || e.act == Act.GONE) return Refusal.BUSY
        if (job == Job.STOP && e.act == Act.STOP) return null
        if (r.left(job) <= 0) return Refusal.NONE_LEFT
        if (job == Job.CLIMB) return if (e.climber) Refusal.ALREADY else null
        if (job == Job.GLIDE) return if (e.glider) Refusal.ALREADY else null
        if (!e.act.grounded) return Refusal.NOT_ON_GROUND
        if (job == Job.DIG) {
            if (e.act == Act.DIG) return Refusal.ALREADY
            if (r.cell(e.x, e.y + 1) == Cell.ICE || e.y + 1 >= H - 1) return Refusal.ICE
        }
        return null
    }

    /**
     * Gives [job] to the elf [id]: true when it takes it. A job taken costs one; Stop on a stopper lets it go and gives
     * the Stop back. Jobs can be given between steps, paused or not.
     */
    fun assign(r: Round, id: Int, job: Job): Boolean {
        val e = r.elfList.getOrNull(id) ?: return false
        if (refuses(r, e, job) != null) return false
        if (job == Job.STOP && e.act == Act.STOP) {
            walkOn(e)
            r.jobs[Job.STOP.ordinal]++
            say(r, Event.Kind.GO, e)
            return true
        }
        r.jobs[job.ordinal]--
        when (job) {
            Job.CLIMB -> e.climber = true
            Job.GLIDE -> e.glider = true
            Job.STOP -> { e.act = Act.STOP; e.t = 0 }
            Job.BUILD -> { e.act = Act.BUILD; e.t = 0; e.n = BUILD_BOXES }
            Job.DIG -> { e.act = Act.DIG; e.t = 0 }
        }
        say(r, Event.Kind.JOB, e)
        return true
    }

    /**
     * The elf a click ([touch] false) or a tap at [cx], [cy], in cells, gives [job] to: of the elves whose body (3 cells
     * wide around its column, [ELF_H] tall, grown by [HIT_PAD] or [HIT_PAD_TOUCH]) holds the point, the nearest that can
     * take it; with none that can, why the nearest can't. Elves home or gone are never picked.
     */
    fun pick(r: Round, cx: Float, cy: Float, job: Job, touch: Boolean): Pick {
        val pad = if (touch) HIT_PAD_TOUCH else HIT_PAD
        var best: Elf? = null
        var bestD = Float.POSITIVE_INFINITY
        var why: Refusal? = null
        var whyD = Float.POSITIVE_INFINITY
        for (e in r.elfList) {
            if (e.act == Act.GONE || e.act == Act.HOME) continue
            val mx = e.x + 0.5f
            val my = e.y + 1 - ELF_H / 2f
            if (abs(cx - mx) > 1.5f + pad || abs(cy - my) > ELF_H / 2f + pad) continue
            val d = (cx - mx) * (cx - mx) + (cy - my) * (cy - my)
            val w = refuses(r, e, job)
            if (w == null && d < bestD) {
                best = e
                bestD = d
            }
            if (w != null && d < whyD) {
                why = w
                whyD = d
            }
        }
        return best?.let { Pick.Elf(it.id) } ?: why?.let { Pick.Refused(it) } ?: Pick.None
    }

    /** "Let them all go home": the round ends now, and who is in the sleigh counts. */
    fun endRound(r: Round) {
        if (r.outcome != Outcome.RUNNING) return
        r.early = true
        r.outcome = if (r.home >= r.need) Outcome.WON else Outcome.LOST
    }

    fun status(r: Round): Status {
        var about = 0
        var stopping = 0
        for (e in r.elfList) {
            if (e.act == Act.GONE || e.act == Act.HOME || e.act == Act.DAZED) continue
            about++
            if (e.act == Act.STOP) stopping++
        }
        return Status(r.outcome, r.early, r.home, r.out, about, r.total - r.released, stopping, r.need)
    }

    private fun say(r: Round, kind: Event.Kind, e: Elf, x: Int = e.x, y: Int = e.y) {
        r.events += Event(kind, e.id, x, y)
    }

    private fun move(r: Round, e: Elf, x: Int, y: Int, rate: Int) {
        e.px = e.x
        e.py = e.y
        e.x = x
        e.y = y
        e.mv = r.step
        e.rate = rate
    }

    private fun startFall(e: Elf) {
        e.act = Act.FALL
        e.t = 0
        e.fall = 0
    }

    private fun walkOn(e: Elf) {
        e.act = Act.WALK
        e.t = 0
    }

    /** The next elf appears at the chimney, falling, facing right; the first is Thomas, id 0. */
    private fun spawn(r: Round) {
        val e = Elf(r.released, r.chimney.x, r.chimney.y, 1, r.step)
        r.elfList += e
        r.released++
        say(r, Event.Kind.DROP, e)
    }

    /** Room for an elf standing at [x], [y]: its [ELF_H] cells are air and inside the level's top. */
    private fun clearFor(r: Round, x: Int, y: Int): Boolean {
        for (k in 0 until ELF_H) if (y - k < 0 || r.solid(x, y - k)) return false
        return true
    }

    /** A stopping elf ahead of [e], within [STOP_REACH] of its next cell [nx] and less than [ELF_H] rows from it. */
    private fun stopperAhead(r: Round, e: Elf, nx: Int): Boolean = r.elfList.any { s ->
        s !== e && s.act == Act.STOP && (s.x - e.x).sign == e.dir && abs(nx - s.x) <= STOP_REACH && abs(s.y - e.y) < ELF_H
    }

    private fun update(r: Round, e: Elf) {
        when (e.act) {
            Act.GONE -> return
            Act.HOME -> { if (++e.t >= HOME_STEPS) e.act = Act.GONE; return }
            Act.DAZED -> { if (++e.t >= DAZE_STEPS) e.act = Act.GONE; return }
            else -> {}
        }
        if (e.act.grounded) {
            while (e.y > 0 && r.solid(e.x, e.y)) e.y-- // a box was laid where it stood: it stands on the box
            if (!r.solid(e.x, e.y + 1)) startFall(e) // the ground went (dug away): it falls
        }
        when (e.act) {
            Act.FALL -> fall(r, e)
            Act.WALK -> if (++e.t >= WALK_EVERY) { e.t = 0; walk(r, e) }
            Act.CLIMB -> climb(r, e)
            Act.STOP -> e.t++
            Act.BUILD -> build(r, e)
            Act.DIG -> dig(r, e)
            Act.SHRUG -> if (++e.t >= SHRUG_STEPS) walkOn(e)
            else -> {}
        }
        val takes = e.act == Act.WALK || e.act == Act.FALL || e.act == Act.BUILD || e.act == Act.SHRUG
        if (takes && atSleigh(r, e)) {
            e.act = Act.HOME
            e.t = 0
            e.fate = Fate.HOME
            r.home++
            say(r, Event.Kind.HOME, e)
        }
    }

    private fun walk(r: Round, e: Elf) {
        val nx = e.x + e.dir
        if (nx < 0 || nx >= W || stopperAhead(r, e, nx)) { // the window's sides are walls
            e.dir = -e.dir
            return
        }
        if (r.solid(nx, e.y)) {
            var h = 1
            while (h <= STEP_UP && r.solid(nx, e.y - h)) h++
            if (h <= STEP_UP) {
                move(r, e, nx, e.y - h, WALK_EVERY)
                return
            }
            if (e.climber) {
                e.act = Act.CLIMB
                e.t = 0
                return
            }
            e.dir = -e.dir
            return
        }
        var d = 0
        while (d <= STEP_DOWN && !r.solid(nx, e.y + 1 + d)) d++
        if (d <= STEP_DOWN) {
            move(r, e, nx, e.y + d, WALK_EVERY)
        } else {
            move(r, e, nx, e.y, WALK_EVERY)
            startFall(e)
        }
    }

    private fun fall(r: Round, e: Elf) {
        if (!r.solid(e.x, e.y + 1)) {
            val gliding = e.glider && e.fall >= GLIDE_OPEN
            if (gliding && ++e.t < GLIDE_EVERY) return
            e.t = 0
            move(r, e, e.x, e.y + 1, if (gliding) GLIDE_EVERY else 1)
            e.fall++
            if (e.y >= H) { // into the deep snow under the level
                e.act = Act.GONE
                e.fate = Fate.OUT
                r.out++
                say(r, Event.Kind.DEEP, e, e.x, H - 1)
                return
            }
        }
        if (r.solid(e.x, e.y + 1)) {
            if (e.fall >= DAZE_FALL && !e.glider) {
                e.act = Act.DAZED
                e.t = 0
                e.fate = Fate.OUT
                r.out++
                say(r, Event.Kind.DAZE, e)
            } else {
                walkOn(e)
                if (e.fall >= LAND_PUFF) say(r, Event.Kind.LAND, e)
            }
            e.fall = 0
        }
    }

    private fun climb(r: Round, e: Elf) {
        if (++e.t < CLIMB_EVERY) return
        e.t = 0
        if (!r.solid(e.x + e.dir, e.y)) { // over the top
            move(r, e, e.x + e.dir, e.y, CLIMB_EVERY)
            walkOn(e)
            return
        }
        val above = e.y - ELF_H
        if (above < 0 || r.solid(e.x, above)) { // an overhang or the top edge: lets go
            e.dir = -e.dir
            startFall(e)
            return
        }
        move(r, e, e.x, e.y - 1, CLIMB_EVERY)
    }

    private fun build(r: Round, e: Elf) {
        if (++e.t < BUILD_EVERY) return
        e.t = 0
        val wrap = Cell.GIFT + (BUILD_BOXES - e.n) % Cell.WRAPPINGS
        var laid = false
        for (i in 1..BOX_W) for (j in 0 until BOX_H) { // the box fills only air
            val x = e.x + e.dir * i
            val y = e.y - j
            if (x >= 0 && x < W && y >= 0 && r.cell(x, y) == Cell.AIR) {
                r.set(x, y, wrap)
                laid = true
            }
        }
        if (laid) {
            r.boxList += Box(if (e.dir > 0) e.x + 1 else e.x - BOX_W, e.y - BOX_H + 1, BOX_W, BOX_H, wrap)
            r.version++
            say(r, Event.Kind.BOX, e, e.x + e.dir * 2, e.y)
        }
        e.n--
        val nx = e.x + e.dir * BOX_ADVANCE
        val ny = e.y - BOX_H
        if (nx < 0 || nx >= W || !clearFor(r, nx, ny)) { // no room to step up: stops, walks on
            walkOn(e)
            say(r, Event.Kind.BLOCKED, e)
            return
        }
        move(r, e, nx, ny, BOX_STEP_RATE)
        if (e.n == 0) {
            e.act = Act.SHRUG
            e.t = 0
        }
    }

    private fun dig(r: Round, e: Elf) {
        if (++e.t < DIG_EVERY) return
        e.t = 0
        val row = e.y + 1
        if (row >= H - 1 || r.cell(e.x, row) == Cell.ICE) { // ice, or the level's frozen last row
            e.act = Act.SHRUG
            e.t = 0
            return
        }
        for (x in e.x - DIG_HALF..e.x + DIG_HALF) if (Cell.diggable(r.cell(x, row))) r.set(x, row, Cell.AIR)
        r.version++
        say(r, Event.Kind.DIG, e, e.x, row)
        move(r, e, e.x, row, DIG_EVERY)
    }

    private fun atSleigh(r: Round, e: Elf): Boolean {
        val s = r.sleigh
        return abs(e.x - s.x) <= SLEIGH_REACH && e.y <= s.y && e.y >= s.y - SLEIGH_DEPTH
    }
}
