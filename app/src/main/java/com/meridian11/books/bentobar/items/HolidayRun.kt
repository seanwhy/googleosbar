package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.HolidayChoices.State
import com.meridian11.books.bentobar.util.Now
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * What Holiday cheer has running, in memory only: when the snow down the sides stops, when Thomas's visit ends, whether
 * Santa is taking him home, a press of "Sweep the drift away", whether there is a drift, and a look a debug build staged.
 * The choices are [HolidayChoices]'; this follows them ([follow]: switching snow on starts its time, switching it off
 * ends it), and the effects' layer reads it and says when a time has run out ([sidesExpired], [elfLeft]).
 *
 * Times are [Now.elapsed]'s (they don't move with a change of the wall clock; a debug build's `now +…` moves them as it
 * moves everything else). A restart of the process starts nothing anew: [resume] ends what had a time.
 */
object HolidayRun {
    /** The clock the times are in; a test gives its own. */
    internal var clock: () -> Long = { Now.elapsed() }

    private val sidesAt = MutableStateFlow<Long?>(null)
    /** When the snow down the sides stops ([Now.elapsed]); null: it isn't snowing, or it snows until it is switched off. */
    val sidesUntil: StateFlow<Long?> get() = sidesAt

    private val elfAt = MutableStateFlow<Long?>(null)
    /** When Thomas's visit ends ([Now.elapsed]); null: he isn't visiting, or he stays until he is sent home. */
    val elfUntil: StateFlow<Long?> get() = elfAt

    private val sleigh = MutableStateFlow(false)
    /**
     * Santa is on his way to take Thomas home (the layer says so through [going]): the menu's Thomas line says "Going
     * home" until the sleigh has gone.
     */
    val goingHome: StateFlow<Boolean> get() = sleigh

    private val sweeps = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** "Sweep the drift away" was pressed. Nobody listening, it is gone: nothing waits for a layer that comes later. */
    val sweep: SharedFlow<Unit> get() = sweeps

    /** Set by the layer: the taskbar has a drift. The menu offers Sweep only then. */
    @Volatile var hasDrift: Boolean = false

    private val stagedNow = MutableStateFlow<String?>(null)
    /**
     * Debug builds: a look only the layer can show, staged from adb (`holiday stage drift|nap|midnight`: a full drift,
     * Thomas napping, a burst of confetti now); null: none. `holiday off` ends it.
     */
    val staged: StateFlow<String?> get() = stagedNow

    /** The layer: the snow's time has run out. Snow down the sides goes off, and is written so. */
    fun sidesExpired() = HolidayChoices.update { it.copy(sides = false) }

    /** The layer: Thomas's visit has ended and he has walked off a side. He goes off, and is written so. */
    fun elfLeft() = HolidayChoices.update { it.copy(elf = false) }

    /** The layer: Santa's sleigh is on its way for Thomas ([on]), or has gone. */
    fun going(on: Boolean) { sleigh.value = on }

    /** The menu's "Sweep the drift away". */
    fun sweepDrift() { sweeps.tryEmit(Unit) }

    internal fun stage(look: String?) { stagedNow.value = look }

    /**
     * The choices went from [before] to [after] ([HolidayChoices.onChange]). Snow down the sides switched on starts its
     * time, and so does another length while it snows; switched off, it has none. Thomas's visit likewise.
     */
    fun follow(before: State, after: State, now: Long = clock()) {
        if (!after.sides) sidesAt.value = null
        else if (!before.sides || before.snowFor != after.snowFor) sidesAt.value = after.snowFor.ms?.let { now + it }
        if (!after.elf) elfAt.value = null
        else if (!before.elf || before.elfFor != after.elfFor) elfAt.value = after.elfFor.ms?.let { now + it }
    }

    /**
     * When the process starts (after [HolidayChoices.init]): a snow or a visit that had a time ended with the process that
     * ran it, so it is switched off and nothing starts again by itself after a restart. One with no end goes on.
     */
    fun resume() = HolidayChoices.update { s ->
        s.copy(sides = s.sides && s.snowFor.ms == null, elf = s.elf && s.elfFor.ms == null)
    }
}
