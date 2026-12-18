package com.meridian11.books.bentobar.items

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.data.HolidayChoices.Amount
import com.meridian11.books.bentobar.data.HolidayChoices.ElfFor
import com.meridian11.books.bentobar.data.HolidayChoices.Lights
import com.meridian11.books.bentobar.data.HolidayChoices.SnowFor
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.ui.ChoiceLabel
import com.meridian11.books.bentobar.ui.ChoiceRow
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.MenuSegment
import com.meridian11.books.bentobar.ui.Motion
import com.meridian11.books.bentobar.ui.OptionHelp
import com.meridian11.books.bentobar.ui.SwitchRow
import com.meridian11.books.bentobar.ui.rememberTick
import com.meridian11.books.bentobar.util.Sym

/** The lines under "Snow down the sides" and under Thomas stand in by this much: they belong to it, or to him. */
private val UNDER = 28.dp

/** Thomas's tricks stand in under "Thomas visits for" in the options by this much: they are his. */
private val TRICKS = 18.dp

/**
 * Holiday cheer's popup: the countdown in its head, then each effect as a line with a tick while it is on. Snow down the
 * sides has its time left, how much, settling and (while there is a drift) a sweep under it; Thomas his time left (or
 * "Going home" while Santa comes for him) and, while he is on, his three tricks under him. Without "Display over other
 * apps" the ask and its Allow come first, whatever is on, in the device's colors; with No animations or while presenting
 * the effects are paused, their lines dimmed, and a note says why. The game has no line here: it is hidden from 2.5.1
 * (docs/design/2.5/game.md), and only a debug build's hook opens it.
 */
@Composable
internal fun HolidayMenu(host: MenuHost) {
    rememberTick()
    val s by HolidayChoices.state.collectAsState()
    val sidesUntil by HolidayRun.sidesUntil.collectAsState()
    val elfUntil by HolidayRun.elfUntil.collectAsState()
    val goingHome by HolidayRun.goingHome.collectAsState()
    val config by Store.config.collectAsState()
    val context = LocalContext.current
    val allowed = HolidayItem.allowed()
    val t = HolidayRules.local(HolidayItem.clock())
    val now = HolidayRun.clock()
    val paused = when {
        config.presenting -> R.string.holiday_paused_presenting
        config.noAnimations -> R.string.holiday_paused_motion
        Motion.scale(context) == 0f -> R.string.holiday_paused_system
        else -> null
    }
    val on = paused == null
    fun choose(change: (HolidayChoices.State) -> HolidayChoices.State) = HolidayChoices.update(change)
    MenuCard(Sym.AC_UNIT, stringResource(R.string.item_holiday_title), HolidayText.head(t)) {
        if (!allowed && HolidayItem.asks(Access.OVERLAY)) {
            MenuNote(stringResource(HolidayItem.explain(Access.OVERLAY)))
            MenuEntry(Sym.TOGGLE_ON, stringResource(HolidayItem.allow(Access.OVERLAY))) {
                host.close()
                HolidayItem.onAllow(Access.OVERLAY)
                Accesses.open(Env.app, Access.OVERLAY)
            }
        }
        paused?.let { MenuNote(stringResource(it)) }
        MenuEntry(Sym.SNOWING, stringResource(R.string.holiday_bar_snow), enabled = on, checked = s.barSnow) {
            choose { it.copy(barSnow = !it.barSnow) }
        }
        val snowLeft = HolidayRules.minutesLeft(sidesUntil, now)?.let { stringResource(R.string.common_bar_minutes, it) }
        MenuEntry(Sym.WEATHER_SNOWY, stringResource(R.string.holiday_sides), detail = snowLeft?.takeIf { s.sides }, enabled = on, checked = s.sides) {
            choose { it.copy(sides = !it.sides) }
        }
        if (s.sides) {
            ChoiceLabel(stringResource(R.string.holiday_how_much))
            MenuSegment(amounts().map { it.second }, Amount.entries.indexOf(s.amount)) { i -> choose { it.copy(amount = Amount.entries[i]) } }
            MenuEntry(Sym.DESKTOP_WINDOWS, stringResource(R.string.holiday_settle), modifier = Modifier.padding(start = UNDER), enabled = on, checked = s.settle) {
                choose { it.copy(settle = !it.settle) }
            }
            if (HolidayRun.hasDrift) MenuEntry(Sym.CLEAR_ALL, stringResource(R.string.holiday_sweep), modifier = Modifier.padding(start = UNDER), enabled = on) {
                HolidayRun.sweepDrift()
            }
        }
        val visit = when {
            goingHome -> stringResource(R.string.holiday_elf_going)
            !s.elf -> null
            elfUntil == null -> stringResource(R.string.holiday_elf_no_end)
            else -> HolidayRules.minutesLeft(elfUntil, now)?.let { stringResource(R.string.holiday_elf_left, it) }
        }
        MenuEntry(Sym.SELF_IMPROVEMENT, stringResource(R.string.holiday_elf), detail = visit, enabled = on, checked = s.elf) {
            choose { it.copy(elf = !it.elf) }
        }
        if (s.elf) {
            MenuEntry(Sym.AVG_PACE, stringResource(R.string.holiday_deer), modifier = Modifier.padding(start = UNDER), enabled = on, checked = s.deer) {
                choose { it.copy(deer = !it.deer) }
            }
            MenuEntry(Sym.HANDYMAN, stringResource(R.string.holiday_shovel), modifier = Modifier.padding(start = UNDER), enabled = on, checked = s.shovel) {
                choose { it.copy(shovel = !it.shovel) }
            }
            MenuEntry(Sym.SEVERE_COLD, stringResource(R.string.holiday_snowman), modifier = Modifier.padding(start = UNDER), enabled = on, checked = s.snowman) {
                choose { it.copy(snowman = !it.snowman) }
            }
        }
        MenuEntry(Sym.EMOJI_OBJECTS, stringResource(R.string.holiday_lights), enabled = on, checked = s.lights) {
            choose { it.copy(lights = !it.lights) }
        }
        MenuEntry(Sym.AUTO_AWESOME, stringResource(R.string.holiday_confetti), detail = stringResource(R.string.holiday_confetti_detail),
            enabled = on, checked = s.confetti) {
            choose { it.copy(confetti = !it.confetti) }
        }
        MenuNote(stringResource(R.string.holiday_note, HolidayText.lastDay(t)))
    }
}

@Composable
private fun amounts() = listOf(
    Amount.LIGHT to stringResource(R.string.holiday_amount_light),
    Amount.STEADY to stringResource(R.string.holiday_amount_steady),
    Amount.HEAVY to stringResource(R.string.holiday_amount_heavy),
)

/**
 * The same choices in the item's options, on the window's own rows, after Show as; Thomas's three tricks always, under
 * "Thomas visits for", each with a line of help. No button for the game, which is hidden (see [HolidayMenu]). The line for a missing "Display over other apps" is the options' own,
 * above, in Holiday cheer's words ([HolidayItem.wantsNow] says when, [HolidayItem.explain] what).
 */
@Composable
internal fun HolidayOptions() {
    val s by HolidayChoices.state.collectAsState()
    val t = HolidayRules.local(HolidayItem.clock())
    fun choose(change: (HolidayChoices.State) -> HolidayChoices.State) = HolidayChoices.update(change)
    SwitchRow(stringResource(R.string.holiday_bar_snow), s.barSnow) { on -> choose { it.copy(barSnow = on) } }
    SwitchRow(stringResource(R.string.holiday_sides), s.sides) { on -> choose { it.copy(sides = on) } }
    ChoiceRow(stringResource(R.string.holiday_how_much_snow), amounts(), s.amount) { a -> choose { it.copy(amount = a) } }
    ChoiceRow(stringResource(R.string.holiday_snow_for), listOf(
        SnowFor.QUARTER to stringResource(R.string.holiday_snow_for_15m),
        SnowFor.HOUR to stringResource(R.string.holiday_snow_for_1h),
        SnowFor.ALWAYS to stringResource(R.string.holiday_snow_for_always),
    ), s.snowFor) { f -> choose { it.copy(snowFor = f) } }
    SwitchRow(stringResource(R.string.holiday_settle), s.settle) { on -> choose { it.copy(settle = on) } }
    SwitchRow(stringResource(R.string.holiday_elf), s.elf) { on -> choose { it.copy(elf = on) } }
    ChoiceRow(stringResource(R.string.holiday_elf_for), listOf(
        ElfFor.TEN to stringResource(R.string.holiday_elf_for_10m),
        ElfFor.ALWAYS to stringResource(R.string.holiday_elf_for_always),
    ), s.elfFor) { f -> choose { it.copy(elfFor = f) } }
    Column(Modifier.padding(start = TRICKS)) {
        SwitchRow(stringResource(R.string.holiday_deer), s.deer, help = stringResource(R.string.holiday_deer_help)) { on -> choose { it.copy(deer = on) } }
        SwitchRow(stringResource(R.string.holiday_shovel), s.shovel, help = stringResource(R.string.holiday_shovel_help)) { on -> choose { it.copy(shovel = on) } }
        SwitchRow(stringResource(R.string.holiday_snowman), s.snowman, help = stringResource(R.string.holiday_snowman_help)) { on -> choose { it.copy(snowman = on) } }
    }
    SwitchRow(stringResource(R.string.holiday_lights), s.lights) { on -> choose { it.copy(lights = on) } }
    ChoiceRow(stringResource(R.string.holiday_light_colors), listOf(
        Lights.CLASSIC to stringResource(R.string.holiday_lights_classic),
        Lights.WARM to stringResource(R.string.holiday_lights_warm),
        Lights.MINT to stringResource(R.string.holiday_lights_mint),
    ), s.lightColors) { c -> choose { it.copy(lightColors = c) } }
    SwitchRow(stringResource(R.string.holiday_confetti), s.confetti) { on -> choose { it.copy(confetti = on) } }
    OptionHelp(stringResource(R.string.holiday_options_note, HolidayText.lastDay(t)))
}
