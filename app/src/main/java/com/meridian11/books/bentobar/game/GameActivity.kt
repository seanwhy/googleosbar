package com.meridian11.books.bentobar.game

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import android.view.Menu
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.items.Background
import com.meridian11.books.bentobar.items.Env
import kotlin.random.Random

/**
 * "To the sleigh", Play with Thomas (docs/design/2.5/game.md, "The window"): an ordinary window of BentoBar's, never an
 * overlay, with no permission and nothing for the accessibility service. Not exported, in a task of its own
 * (`taskAffinity`, `singleTask`), so that it opens beside the settings window rather than over it; [open] is the one way
 * in. Hidden since 2.5.1: nothing in the app calls it, only a debug build's hook (`./bento debug holiday game`).
 *
 * The round lives in a [GameModel], so a new size or theme (the window made again) keeps it. Losing the window's focus
 * pauses it, and nothing goes on by itself: Space or Go on. Frames run only while the window is resumed, has the focus
 * and a round runs ([GameWindow]). The keys (1 to 5, Space, F, R, Esc) are [GameKeys], taken here before the window's
 * views see them, whatever has the focus; the system's shortcut list names the same ones.
 */
class GameActivity : ComponentActivity() {
    private lateinit var model: GameModel
    private lateinit var keys: GameKeys
    private var focused by mutableStateOf(false)
    private var resumed by mutableStateOf(false)

    /** This window's game. */
    internal val session: GameSession get() = model.session

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Env.init(this)
        GameProgress.writer = Background.executor("game")
        GameProgress.open(noBackupFilesDir)
        model = ViewModelProvider(this)[GameModel::class.java]
        keys = GameKeys(model.session)
        enableEdgeToEdge()
        captionInHeaderColor()
        setContent { GameWindow(model.session, active = focused && resumed) }
    }

    /** The system's caption on the header's ground, its buttons drawn for it; nothing of the game's is placed in it. */
    private fun captionInHeaderColor() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
        val light = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        val ground = WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND
        val buttons = WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS
        window.insetsController?.setSystemBarsAppearance(if (light) ground or buttons else ground, ground or buttons)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        resumed = false
        super.onPause()
    }

    // Another window, the launcher or a system panel took the focus: the round pauses, and stays paused when it comes back.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused = hasFocus
        if (!hasFocus) model.session.focusLost()
    }

    // Every key comes here before the window's views: a game key acts once and no focused control sees it (Space never
    // presses the focused button too); any other goes on as usual (Tab, Enter on a control, the system's shortcuts).
    // RestrictedApi: androidx's core ComponentActivity marks its override of the platform's public
    // Activity.dispatchKeyEvent as the library's own; overriding the platform method and calling super is its normal use.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keys.take(event) || super.dispatchKeyEvent(event)

    /** The system's list of shortcuts, under the game's title: the keys that do something now ([GameKeys.listed]). */
    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += KeyboardShortcutGroup(getString(R.string.game_shortcuts), keys.listed().map { (does, code) -> KeyboardShortcutInfo(getString(does), code, 0) })
    }

    companion object {
        /** Opens the game's window, in this process, in a task of its own (a debug build's `holiday game`; hidden from the app). */
        fun open(context: Context) {
            Env.init(context)
            try {
                context.startActivity(Intent(context, GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                // Its own window, declared in the manifest: nothing should refuse it, and a click must never take the bar down.
                Log.w(TAG, "can't open the game: ${e.javaClass.simpleName}")
            }
        }

        private const val TAG = "BentoBarGame"
    }
}

/** Holds the window's game while the window is made again for a new size, theme or text size. */
class GameModel : ViewModel() {
    val session = GameSession { GameProgress.finished(it) }
}

/** Where the window is in a level: its start card, a round being played, or the card at its end. */
enum class Phase { INTRO, PLAY, OVER }

/** Why a click gave no job, at the bottom of the level for a moment: [text], with a job's name ([job]) where it takes one. */
@Immutable
data class Hint(@StringRes val text: Int, @StringRes val job: Int?, val serial: Int)

/** One of the header's dots: an elf by [id] and how its round went; [id] -1 for one still to drop. */
@Immutable
data class Dot(val id: Int, val fate: Fate)

/** What the window's controls show of a round, as one value: it changes, and they are drawn again, only when this does. */
@Immutable
data class Shown(val status: Status, val total: Int, val left: List<Int>, val dots: List<Dot>, val thomasHome: Boolean) {
    companion object {
        fun of(r: Round): Shown {
            val elves = r.elves.sortedWith(compareBy({ if (it.fate == Fate.HOME) 0 else 1 }, { it.id }))
            val dots = elves.map { Dot(it.id, it.fate) } + List(r.total - r.elves.size) { Dot(-1, Fate.NONE) }
            return Shown(GameRules.status(r), r.total, Job.entries.map { r.left(it) }, dots, r.elves.firstOrNull()?.fate == Fate.HOME)
        }
    }
}

/**
 * The window's game: which level, where in it ([phase]), paused, Faster, the chosen job, the level list, the first press
 * of "Let them all go home", the note under the level, and the [round] the rules play. The rules run in whole steps of
 * 1/30 s ([tick], at most [MAX_STEPS] a frame, three times as many with Faster); a frame draws the leftover part of a
 * step ([alpha]). [won] hears of a level won, by its index.
 */
@Stable
class GameSession(private val won: (Int) -> Unit = {}) {
    var index by mutableIntStateOf(0); private set
    var phase by mutableStateOf(Phase.INTRO); private set
    var paused by mutableStateOf(false); private set
    var fast by mutableStateOf(false); private set
    var job by mutableStateOf(firstJob(Levels.all[0])); private set
    /** The level list is open. */
    var picker by mutableStateOf(false); private set
    /** "Let them all go home" was pressed once; a second press within [CONFIRM_MS] ends the round. */
    var confirm by mutableStateOf(false); private set
    var hint by mutableStateOf<Hint?>(null); private set
    var round: Round = GameRules.newRound(Levels.all[0]); private set
    var shown by mutableStateOf(Shown.of(round)); private set
    /** Counts the rounds this window started: a drawing of the terrain belongs to one. */
    var generation = 0; private set
    /** Grows with each frame and each change to the round: what the level's drawing reads, so that only it is drawn again. */
    var frame by mutableLongStateOf(0L); private set
    /** The part of a step drawn ahead of the last whole one, 0 to 1. */
    var alpha = 1f; private set
    /** Seconds of frames that ran: the poses and the decorative snow move by it, the rules never. */
    var clock = 0f; private set
    /** Where the mouse is over the level, in cells; null while it isn't. */
    var hover by mutableStateOf<Offset?>(null)
    /** The puffs and sparkles, and the decorative snow: the drawing's, from the rules' events. */
    val effects = GameEffects()
    private var acc = 0.0
    private var hints = 0

    val level: Level get() = Levels.all[index]

    /** The round moves on its own: frames are wanted (while the window also has the focus). */
    val running: Boolean get() = phase == Phase.PLAY && !paused && !picker

    /** A level's start card, its round new. */
    fun goLevel(i: Int) {
        index = i.coerceIn(Levels.all.indices)
        newRound()
        phase = Phase.INTRO
        job = firstJob(level)
    }

    fun start() {
        phase = Phase.PLAY
        paused = false
        picker = false
    }

    /** The same level from its start, playing at once. */
    fun restart() {
        newRound()
        start()
    }

    /** Space: starts from the start card, pauses or goes on while playing; nothing on an end card (false). */
    fun togglePause(): Boolean = when (phase) {
        Phase.INTRO -> { start(); true }
        Phase.PLAY -> { paused = !paused; true }
        Phase.OVER -> false
    }

    fun toggleFast() { fast = !fast }

    fun choose(j: Job) { job = j }

    fun showLevels(open: Boolean) { picker = open }

    /** The first press asks for a second ([confirm]); the second, within [CONFIRM_MS], ends the round. */
    fun endRound() {
        if (phase != Phase.PLAY) return
        if (!confirm) { confirm = true; return }
        confirm = false
        GameRules.endRound(round)
        sync()
    }

    /** The first press waited too long ([CONFIRM_MS]): the next is a first one again. */
    fun forgetConfirm() { confirm = false }

    fun forgetHint(h: Hint) { if (hint == h) hint = null }

    /** The window lost its focus: a round being played pauses, and stays so until Space or Go on. */
    fun focusLost() { if (phase == Phase.PLAY) paused = true }

    /**
     * A click ([touch] false) or a tap at [cx], [cy] in cells, with the chosen job: the elf there takes it, or the note says
     * why none can. Jobs can be given while paused. [still]: no puff for it ("No animations").
     */
    fun tap(cx: Float, cy: Float, touch: Boolean, still: Boolean) {
        if (phase != Phase.PLAY || picker) return
        when (val p = GameRules.pick(round, cx, cy, job, touch)) {
            is Pick.Elf -> if (GameRules.assign(round, p.id, job)) { drain(still); sync() }
            is Pick.Refused -> hintOf(p.reason, job)?.let { hint = Hint(it, if (it == R.string.game_hint_none) nameOf(job) else null, ++hints) }
            Pick.None -> {}
        }
    }

    /** The elf under the mouse that would take the chosen job: the halo and the pointer's hand. */
    fun halo(): Int? {
        val at = hover ?: return null
        if (phase != Phase.PLAY || picker) return null
        return (GameRules.pick(round, at.x, at.y, job, false) as? Pick.Elf)?.id
    }

    /** One frame of [seconds]: the whole steps due (none while not [running]), the effects, and a new drawing. */
    fun tick(seconds: Double, still: Boolean) {
        clock += seconds.toFloat()
        if (running) {
            acc += seconds * (if (fast) GameRules.FAST_STEPS else 1)
            val per = 1.0 / GameRules.STEPS_PER_SECOND
            var n = 0
            while (acc >= per && n < MAX_STEPS) {
                step(still)
                acc -= per
                n++
            }
            if (n == MAX_STEPS) acc = 0.0
            alpha = (acc / per).toFloat().coerceIn(0f, 1f)
            sync()
        }
        effects.move(seconds.toFloat(), still)
        frame++
    }

    /** [steps] whole steps of the rules, as frames run them, whatever the window's state: a test's way to move a round. */
    internal fun run(steps: Int) {
        repeat(steps) { step(still = true) }
        alpha = 1f
        sync()
    }

    private fun step(still: Boolean) {
        GameRules.step(round)
        drain(still)
    }

    private fun drain(still: Boolean) {
        effects.take(round.events, still)
        round.events.clear()
    }

    /** What the controls show, and the end of the round: the end card, and a won level's tick. */
    private fun sync() {
        shown = Shown.of(round)
        if (round.outcome != Outcome.RUNNING && phase == Phase.PLAY) {
            phase = Phase.OVER
            paused = false
            confirm = false
            hint = null
            if (round.outcome == Outcome.WON) won(index)
        }
        frame++
    }

    private fun newRound() {
        round = GameRules.newRound(level)
        generation++
        acc = 0.0
        alpha = 1f
        paused = false
        picker = false
        confirm = false
        hint = null
        hover = null
        effects.clear()
        sync()
    }

    companion object {
        /** At most this many steps in one frame; a longer gap is dropped, not caught up. */
        const val MAX_STEPS = 12
        /** How long the first press of "Let them all go home" waits for the second. */
        const val CONFIRM_MS = 3_000L
        /** How long the note under the level stays. */
        const val HINT_MS = 2_000L

        /** The job a level opens with: its first, in the job bar's order. */
        fun firstJob(level: Level): Job = Job.entries.firstOrNull { (level.jobs[it] ?: 0) > 0 } ?: Job.DIG

        @StringRes fun nameOf(job: Job): Int = when (job) {
            Job.CLIMB -> R.string.game_job_climb
            Job.GLIDE -> R.string.game_job_glide
            Job.STOP -> R.string.game_job_stop
            Job.BUILD -> R.string.game_job_build
            Job.DIG -> R.string.game_job_dig
        }

        /** What the note under the level says for [reason] with [job]; null where it says nothing (a dazed elf, a round over). */
        @StringRes fun hintOf(reason: Refusal, job: Job): Int? = when (reason) {
            Refusal.NONE_LEFT -> R.string.game_hint_none
            Refusal.ICE -> R.string.game_hint_ice
            Refusal.ALREADY -> when (job) {
                Job.CLIMB -> R.string.game_hint_climbs
                Job.GLIDE -> R.string.game_hint_glides
                Job.DIG -> R.string.game_hint_digging
                else -> null
            }
            Refusal.NOT_ON_GROUND -> when (job) {
                Job.STOP -> R.string.game_hint_ground_stop
                Job.BUILD -> R.string.game_hint_ground_build
                Job.DIG -> R.string.game_hint_ground_dig
                else -> null
            }
            Refusal.OVER, Refusal.BUSY -> null
        }
    }
}

/**
 * The game's keys (game.md, "Controls"): 1 to 5 choose Climb, Glide, Stop, Build, Dig; Space starts, pauses and goes on;
 * F turns Faster on and off; R restarts the level; Esc closes the level list. With Ctrl, Alt or Meta held a key is the
 * system's. A key held down does its thing once. Space and the job keys are the game's whatever they do now (Space
 * on the end card does nothing, and presses nothing either); Esc only while the level list is open. What a press took,
 * its release takes too, so a control that has the keyboard never sees half of it.
 */
internal class GameKeys(private val session: GameSession) {
    private val taken = mutableSetOf<Int>()

    /** Whether [event] is the game's: it acted on its press (once, not again while held), and its release goes with it. */
    fun take(event: KeyEvent): Boolean = when (event.action) {
        KeyEvent.ACTION_DOWN -> down(event)
        KeyEvent.ACTION_UP -> taken.remove(event.keyCode)
        else -> false
    }

    private fun down(event: KeyEvent): Boolean {
        val code = event.keyCode
        if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        if (event.repeatCount > 0) return code in taken
        val did = when (code) {
            KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> { session.choose(Job.CLIMB); true }
            KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> { session.choose(Job.GLIDE); true }
            KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> { session.choose(Job.STOP); true }
            KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> { session.choose(Job.BUILD); true }
            KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> { session.choose(Job.DIG); true }
            KeyEvent.KEYCODE_SPACE -> { session.togglePause(); true }
            KeyEvent.KEYCODE_F -> { session.toggleFast(); true }
            KeyEvent.KEYCODE_R -> { session.restart(); true }
            KeyEvent.KEYCODE_ESCAPE -> session.picker.also { if (it) session.showLevels(false) }
            else -> false
        }
        if (did) taken += code
        return did
    }

    /** What the system's list shows: each key that does something now, with what it does. */
    fun listed(): List<Pair<Int, Int>> = buildList {
        Job.entries.forEachIndexed { i, j -> add(GameSession.nameOf(j) to KeyEvent.KEYCODE_1 + i) }
        when (session.phase) {
            Phase.INTRO -> add(R.string.game_start to KeyEvent.KEYCODE_SPACE)
            Phase.PLAY -> add((if (session.paused) R.string.game_go_on else R.string.game_pause) to KeyEvent.KEYCODE_SPACE)
            Phase.OVER -> {}
        }
        add(R.string.game_faster to KeyEvent.KEYCODE_F)
        add(R.string.game_restart to KeyEvent.KEYCODE_R)
        if (session.picker) add(R.string.game_back to KeyEvent.KEYCODE_ESCAPE)
    }
}

/**
 * The puffs and sparkles the rules' events make, and the slow decorative snow: the drawing's own, never the rules'. In
 * cells, so a new window size changes nothing. Nothing of it is made while [still] ("No animations"), and what there is
 * goes. At most [MAX] bits at once.
 */
class GameEffects {
    internal class Bit(var x: Float, var y: Float, val vx: Float, var vy: Float, var life: Float, val r: Float, val color: Int, val ring: Boolean)

    internal val bits = ArrayList<Bit>()
    /** Where each decorative flake is down the level, 0 to 1. */
    internal val flakes = FloatArray(FLAKES) { (it * 61 % 1000) / 1000f }
    private val rnd = Random(2512)

    fun clear() = bits.clear()

    fun take(events: List<Event>, still: Boolean) {
        if (still) return
        for (ev in events) {
            val x = ev.x + 0.5f
            val y = ev.y + 1f
            when (ev.kind) {
                Event.Kind.DIG -> puff(x, y - 1, 6, WHITE, 120f)
                Event.Kind.DAZE, Event.Kind.DEEP -> puff(x, y - 1, 14, WHITE, 140f)
                Event.Kind.LAND -> puff(x, y, 4, WHITE, 40f)
                Event.Kind.DROP -> puff(x, y - GameRules.ELF_H, 5, 0xB33C322D.toInt(), 30f)
                Event.Kind.HOME -> repeat(12) {
                    bits += Bit(x, y - 3, (rnd.nextFloat() - 0.5f) * 160f / PX, (-rnd.nextFloat() * 160f - 40f) / PX, 0.9f,
                        1.6f + rnd.nextFloat() * 1.8f, STARS[it % 3], false)
                }
                Event.Kind.JOB, Event.Kind.GO -> bits += Bit(x, y - 3, 0f, 0f, RING_LIFE, 2f, MINT, true)
                Event.Kind.BOX -> puff(x, y - 1, 3, GOLD, 50f)
                Event.Kind.BLOCKED -> {}
            }
        }
        if (bits.size > MAX) bits.subList(0, bits.size - MAX).clear()
    }

    /** [dt] seconds on: the bits fall and fade, the flakes drift down. Each frame, so nothing is made: the list closes up in place. */
    fun move(dt: Float, still: Boolean) {
        if (still) { bits.clear(); return }
        var kept = 0
        for (i in 0 until bits.size) {
            val b = bits[i]
            b.life -= dt
            if (b.life <= 0f) continue
            if (!b.ring) {
                b.vy += GRAVITY * dt
                b.x += b.vx * dt
                b.y += b.vy * dt
            }
            bits[kept++] = b
        }
        while (bits.size > kept) bits.removeAt(bits.size - 1)
        for (i in flakes.indices) flakes[i] = (flakes[i] + flakeSpeed(i) * dt) % 1f
    }

    private fun puff(x: Float, y: Float, n: Int, color: Int, up: Float) = repeat(n) {
        bits += Bit(x, y, (rnd.nextFloat() - 0.5f) * 90f / PX, (-rnd.nextFloat() * up - 10f) / PX, 0.6f + rnd.nextFloat() * 0.4f,
            1.5f + rnd.nextFloat() * 2.5f, color, false)
    }

    internal companion object {
        const val MAX = 240
        const val FLAKES = 46
        const val RING_LIFE = 0.45f
        /** The design's pixels in a cell: its speeds and sizes are in pixels of a 1280-wide level. */
        const val PX = 8f
        const val GRAVITY = 260f / PX
        const val WHITE = -0x1
        const val GOLD = 0xFFE8B64A.toInt()
        const val MINT = 0xFF7FD6C4.toInt()
        val STARS = intArrayOf(GOLD, WHITE, 0xFFD23A44.toInt())

        fun flakeX(i: Int) = (i * 97 % 1000) / 1000f
        fun flakeR(i: Int) = 0.8f + (i % 5) * 0.35f
        fun flakeSpeed(i: Int) = 0.025f + (i % 7) * 0.006f
    }
}
