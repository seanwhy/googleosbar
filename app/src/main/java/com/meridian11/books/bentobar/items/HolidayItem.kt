package com.meridian11.books.bentobar.items

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.items.HolidayRules.Day
import com.meridian11.books.bentobar.ui.Setup
import com.meridian11.books.bentobar.util.Now
import com.meridian11.books.bentobar.util.Sym
import kotlinx.coroutines.flow.update

/**
 * Holiday cheer: a snowflake in the bar with the days to Christmas, and on to the new year, whose menu holds the season's
 * effects: snow in the bar, snow down the screen's sides settling on the taskbar, Thomas the elf, string lights and
 * confetti at midnight. One per bar. From 1 December to 6 January ([HolidayRules]); outside the season it draws nothing
 * and the library doesn't offer it.
 *
 * The choices are the device's ([HolidayChoices]), never the item's options, so a copied layout turns nothing on; what
 * runs is [HolidayRun]'s. Every effect but snow in the bar draws over other apps and needs "Display over other apps"
 * ([Access.OVERLAY]); the menu and the options lead with the ask whenever it is not given, in the season, and its own
 * Allow is remembered, so that the access arriving switches the main effects on ([HolidayRules.afterAllow]). Removing the
 * item ends the effects; the bar merely hiding ends nothing (the layer hides them meanwhile).
 */
object HolidayItem : ItemType("holiday", R.string.item_holiday_title, Sym.AC_UNIT, R.string.item_holiday_desc) {
    override val group = ItemGroup.TOOLS
    override val single = true
    override val needs = listOf(Access.OVERLAY)
    // The words change on a whole minute, and the year turns in the bar with the confetti: HolidayRules.refreshMs says when.
    override val refreshMs: Long get() = HolidayRules.refreshMs(HolidayRules.local(clock()))
    // "Thomas the elf" with "Until you send him home" beside it.
    override val menuWidthDp = 380

    /** The wall clock the season is read by: [Now.wall], which a debug build's `now +…` moves. A test gives its own. */
    internal var clock: () -> Long = { Now.wall() }

    override fun offered(now: Long): Boolean = HolidayRules.inSeason(HolidayRules.local(now))

    override fun state(item: ItemConfig): ItemState {
        val t = HolidayRules.local(clock())
        return when (val day = HolidayRules.day(t)) {
            Day.OFF_SEASON -> ItemState()
            Day.QUIET -> ItemState(icon = icon, desc = HolidayText.desc(t))
            // New Year's Eve's words tick: its place keeps the widest of them, so its neighbors don't move each minute.
            else -> ItemState(icon = icon, text = HolidayRules.barText(t, HolidayText.bar()), desc = HolidayText.desc(t),
                widthKey = if (day == Day.NEW_YEARS_EVE) type else null)
        }
    }

    /**
     * Removed from the bar: the effects end (Undo brings the item back, not them), and a press of its Allow is forgotten.
     * How they were set is kept.
     */
    override fun settle(why: Settle) {
        if (why == Settle.LEFT_LAYOUT)
            HolidayChoices.update { it.copy(barSnow = false, sides = false, elf = false, lights = false, asked = false) }
    }

    // ---- "Display over other apps"

    /** The question to Android: is "Display over other apps" given? A test counts it. */
    internal var granted: () -> Boolean = { Accesses.granted(Env.app, Access.OVERLAY) }

    /** Debug builds: the access as a staged look has it (given in every stage but `noaccess`); null: as Android has it. */
    @Volatile private var stagedAccess: Boolean? = null
    private var askedAt: Long? = null

    /**
     * Asks Android whether "Display over other apps" is given, and puts the answer in [Setup]'s state, where the menu, the
     * settings and the effects' layer observe it: it may have been given in Android's settings with BentoBar's window shut.
     * Given after a press of the item's own Allow, the main effects come on ([HolidayRules.afterAllow]).
     */
    internal fun askAccess() {
        val given = granted()
        Setup.state.update { s ->
            if ((Access.OVERLAY in s.access) == given) s else s.copy(access = if (given) s.access + Access.OVERLAY else s.access - Access.OVERLAY)
        }
        HolidayChoices.update { HolidayRules.afterAllow(it, given) }
    }

    /** Whether the menu counts the access as given: as [Setup] observes it, or as a debug build staged it. */
    @Composable internal fun allowed(): Boolean {
        val setup by Setup.state.collectAsState()
        return stagedAccess ?: (Access.OVERLAY in setup.access)
    }

    override fun onLive() { askedAt = null }

    override fun menuOpening(item: ItemConfig) = askAccess()

    override fun sample(now: Long) {
        // Off the season the item is a quiet snowflake or nothing, and nothing of it needs the access: Android isn't asked.
        if (!offered(clock())) return
        val at = askedAt
        if (at == null || now - at >= 5_000L || now < at) { askedAt = now; askAccess() }
    }

    /**
     * Whether the item asks for [access] while Android hasn't given it: "Display over other apps" whenever it is in its
     * season, with every effect off as much as with one on, so that the ask comes first and an effect switched on shows.
     */
    internal fun asks(access: Access): Boolean = access != Access.OVERLAY || offered(clock())

    @Composable override fun wantsNow(item: ItemConfig, access: Access): Boolean = asks(access)

    // The ask in Holiday cheer's own words, which name what draws over other apps, with a plain Allow.
    override fun explain(access: Access): Int = if (access == Access.OVERLAY) R.string.holiday_ask else super.explain(access)

    override fun allow(access: Access): Int = if (access == Access.OVERLAY) R.string.common_allow else super.allow(access)

    /** Its own Allow: remembered, the device's and never the layout's, until the access is next found given. */
    override fun onAllow(access: Access) {
        if (access == Access.OVERLAY) HolidayChoices.update { it.copy(asked = true) }
    }

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { _, host -> HolidayMenu(host) }

    override val options: @Composable (ItemConfig, (ItemConfig) -> Unit) -> Unit = { _, _ -> HolidayOptions() }

    // ---- for tests on a device (debug builds)

    override val stages = listOf("stage sides", "stage elf", "stage noaccess", "stage lights")

    /** The choices as they were before the first stage, put back by `off`; null: nothing staged. */
    private var beforeStaging: HolidayChoices.State? = null

    /**
     * `holiday`: the choices and what runs. `holiday stage barsnow|sides|drift|elf|nap|lights|midnight|noaccess`: switches
     * that on (each on top of the last), with the access counted as given in the menu but for `noaccess`; `drift`, `nap`
     * and `midnight` also stage what only the layer shows ([HolidayRun.staged]). Thomas's acts likewise (2.5, acts.md):
     * `deer` (the reindeer drops by), `shovel` (snow down the sides and a drift deep enough in his nearer corner, and he
     * shovels it), `snowman` (he builds one, in the place of one that stands) and `santa` (Santa comes for him at once);
     * each switches Thomas on, and starts at the next moment the act may. `holiday off` or `holiday stage off` puts the
     * choices back as they were before the first stage.
     *
     * Those layer-only looks aren't in [stages]: what they change is drawn over other apps, not in the menu, which a stage
     * there must change (`MenuCompositionTest`).
     */
    override fun debug(args: List<String>): String? = when {
        args.isEmpty() -> said()
        args == listOf("off") || args == listOf("stage", "off") -> { unstage(); said() }
        args.size != 2 || args[0] != "stage" -> null
        else -> stage(args[1])?.let { said() }
    }

    private fun stage(look: String): Unit? {
        val change: (HolidayChoices.State) -> HolidayChoices.State = when (look) {
            "barsnow" -> { s -> s.copy(barSnow = true) }
            "sides" -> { s -> s.copy(sides = true) }
            "drift" -> { s -> s.copy(sides = true, settle = true) }
            "elf", "nap", "deer", "snowman", "santa" -> { s -> s.copy(elf = true) }
            "shovel" -> { s -> s.copy(elf = true, sides = true, settle = true) }
            "lights" -> { s -> s.copy(lights = true) }
            "midnight" -> { s -> s.copy(confetti = true) }
            // The menu says the access is missing whatever is on.
            "noaccess" -> { s -> s }
            else -> return null
        }
        if (beforeStaging == null) beforeStaging = HolidayChoices.state.value
        stagedAccess = look != "noaccess"
        if (look in LAYER_LOOKS) HolidayRun.stage(look)
        HolidayChoices.update(change)
        return Unit
    }

    private fun unstage() {
        stagedAccess = null
        HolidayRun.stage(null)
        beforeStaging?.let { before -> HolidayChoices.update { before } }
        beforeStaging = null
    }

    private val LAYER_LOOKS = setOf("drift", "nap", "midnight", "deer", "shovel", "snowman", "santa")

    private fun said(): String {
        val s = HolidayChoices.state.value
        val now = HolidayRun.clock()
        fun left(until: Long?) = until?.let { "${(it - now) / 1000}s" } ?: "none"
        return "holiday: barSnow=${s.barSnow} sides=${s.sides} amount=${s.amount.id} settle=${s.settle} snowFor=${s.snowFor.id} " +
            "elf=${s.elf} elfFor=${s.elfFor.id} deer=${s.deer} shovel=${s.shovel} snowman=${s.snowman} lights=${s.lights} " +
            "lightColors=${s.lightColors.id} confetti=${s.confetti} asked=${s.asked}; " +
            "sidesLeft=${left(HolidayRun.sidesUntil.value)} elfLeft=${left(HolidayRun.elfUntil.value)} goingHome=${HolidayRun.goingHome.value} " +
            "drift=${HolidayRun.hasDrift} " +
            "staged=${HolidayRun.staged.value ?: "none"} access=${stagedAccess?.let { "staged $it" } ?: (Access.OVERLAY in Setup.state.value.access)}"
    }
}
