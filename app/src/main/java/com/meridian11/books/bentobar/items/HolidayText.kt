package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.items.HolidayRules.Day
import com.meridian11.books.bentobar.util.Dates
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Holiday cheer's words, from the app's text and read each time (so a change of language is followed): the bar's short
 * ones, the spoken description's full ones, and the menu's head and dates. The rules that pick them are [HolidayRules].
 */
internal object HolidayText {
    /** The bar's: "13 days", "5 days to 2027", "42 min to 2027". */
    fun bar() = HolidayRules.Words(
        days = { Env.plural(R.plurals.holiday_bar_days, it) },
        eve = Env.str(R.string.holiday_bar_eve),
        christmas = Env.str(R.string.holiday_bar_christmas),
        daysTo = { d, y -> Env.plural(R.plurals.holiday_bar_days_to, d, d, y) },
        hoursTo = { h, y -> Env.str(R.string.holiday_bar_hours_to, h, y) },
        minutesTo = { m, y -> Env.str(R.string.holiday_bar_minutes_to, m, y) },
        happy = { Env.str(R.string.holiday_bar_happy, it) },
    )

    /** The same in full words: "13 days until Christmas", "42 minutes until 2027". */
    private fun spoken() = HolidayRules.Words(
        days = { Env.plural(R.plurals.holiday_desc_days, it) },
        eve = Env.str(R.string.holiday_bar_eve),
        christmas = Env.str(R.string.holiday_bar_christmas),
        daysTo = { d, y -> Env.plural(R.plurals.holiday_desc_days_to, d, d, y) },
        hoursTo = { h, y -> Env.plural(R.plurals.holiday_desc_hours_to, h, h, y) },
        minutesTo = { m, y -> Env.plural(R.plurals.holiday_desc_minutes_to, m, m, y) },
        happy = { Env.str(R.string.holiday_bar_happy, it) },
    )

    /** The spoken description and tooltip: the countdown in full words, or the item's name where the snowflake stands alone. */
    fun desc(t: LocalDateTime): String = HolidayRules.barText(t, spoken()) ?: Env.str(R.string.item_holiday_title)

    /** The menu's head: the countdown in full words; from 2 to 6 January until when, and out of the season when it is back. */
    fun head(t: LocalDateTime): String = when (HolidayRules.day(t)) {
        Day.QUIET -> Env.str(R.string.holiday_until, lastDay(t))
        Day.OFF_SEASON -> Env.str(R.string.holiday_back_on, Dates.format(DAY, LocalDate.of(t.year, 12, 1)))
        else -> desc(t)
    }

    /** The season's last day, 6 January, as the device writes a date ("January 6", "6 January"). */
    fun lastDay(t: LocalDateTime): String = Dates.format(DAY, LocalDate.of(if (t.monthValue == 1) t.year else t.year + 1, 1, 6))

    /** A day of a month, in the locale's order. */
    private const val DAY = "MMMMd"
}
