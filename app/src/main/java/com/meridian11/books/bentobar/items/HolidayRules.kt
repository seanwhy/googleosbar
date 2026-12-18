package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.data.HolidayChoices
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * The season and what Holiday cheer says in it, by the device's clock and time zone, and when its effects may show. Pure:
 * the caller passes the local time ([local] of `Now.wall()`), so a time-zone change or `now +…` moves everything at once.
 *
 * From 1 December to 6 January: the days to Christmas, Christmas Eve, Merry Christmas, the days to the new year, on
 * 31 December the hours and in its last hour the minutes, Happy 2027 on 1 January, then the snowflake alone. Outside
 * the season nothing.
 */
object HolidayRules {
    enum class Day { COUNTDOWN, EVE, CHRISTMAS, TO_NEW_YEAR, NEW_YEARS_EVE, NEW_YEAR, QUIET, OFF_SEASON }

    /** [ms] (wall-clock time) as the clock reads in [zone]: the device's own unless a test says otherwise. */
    fun local(ms: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), zone)

    fun day(t: LocalDateTime): Day = when (t.monthValue) {
        12 -> when (t.dayOfMonth) {
            in 1..23 -> Day.COUNTDOWN
            24 -> Day.EVE
            25 -> Day.CHRISTMAS
            31 -> Day.NEW_YEARS_EVE
            else -> Day.TO_NEW_YEAR
        }
        1 -> when (t.dayOfMonth) {
            1 -> Day.NEW_YEAR
            in 2..6 -> Day.QUIET
            else -> Day.OFF_SEASON
        }
        else -> Day.OFF_SEASON
    }

    /** 1 December 00:00 to 6 January 23:59:59. */
    fun inSeason(t: LocalDateTime): Boolean = day(t) != Day.OFF_SEASON

    /** Days from [t]'s date to the next Christmas Day (0 on the day), by the date and not by 24 hours. */
    fun daysToChristmas(t: LocalDateTime): Int {
        val date = t.toLocalDate()
        val thisYear = LocalDate.of(t.year, 12, 25)
        return ChronoUnit.DAYS.between(date, if (date.isAfter(thisYear)) thisYear.plusYears(1) else thisYear).toInt()
    }

    /** The year that starts next, or the one that just started on 1 January. */
    fun coming(t: LocalDateTime): Int = if (t.monthValue == 1 && t.dayOfMonth == 1) t.year else t.year + 1

    /**
     * What a countdown is said with ([barText]): the bar's short words, or the spoken description's full ones. [days]: to
     * Christmas; [daysTo], [hoursTo], [minutesTo]: how many, and the year they lead to; [happy]: the year that started.
     */
    data class Words(
        val days: (Int) -> String,
        val eve: String,
        val christmas: String,
        val daysTo: (Int, Int) -> String,
        val hoursTo: (Int, Int) -> String,
        val minutesTo: (Int, Int) -> String,
        val happy: (Int) -> String,
    )

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE

    /**
     * The words for [t]; null where the snowflake stands alone (2 to 6 January) or nothing does (out of season). The
     * hours to midnight on 31 December and the minutes in its last hour are rounded up, so the bar never says 0.
     */
    fun barText(t: LocalDateTime, w: Words): String? = when (day(t)) {
        Day.COUNTDOWN -> w.days(daysToChristmas(t))
        Day.EVE -> w.eve
        Day.CHRISTMAS -> w.christmas
        Day.TO_NEW_YEAR -> w.daysTo(ChronoUnit.DAYS.between(t.toLocalDate(), LocalDate.of(t.year + 1, 1, 1)).toInt(), coming(t))
        Day.NEW_YEARS_EVE -> {
            val left = Duration.between(t, t.toLocalDate().plusDays(1).atStartOfDay()).toMillis()
            if (t.hour == 23) w.minutesTo(up(left, MINUTE), coming(t)) else w.hoursTo(up(left, HOUR), coming(t))
        }
        Day.NEW_YEAR -> w.happy(coming(t))
        Day.QUIET, Day.OFF_SEASON -> null
    }

    private fun up(ms: Long, unit: Long): Int = ((ms + unit - 1) / unit).toInt().coerceAtLeast(1)

    /**
     * The item's [ItemType.refreshMs] at [t]: its words change only on a whole minute (a day, an hour, a minute), so the
     * Ticker computes them again on its first tick in each minute, and every second in the last two minutes of the year
     * and the first of the new one, so the year turns in the bar in the second the confetti bursts. The Ticker computes
     * an item again once `refreshMs - SLACK_MS` has passed since the last time ([TickRules.due]), asking at each tick:
     * so the answer is the time since the minute began, and the slack, and a millisecond.
     */
    fun refreshMs(t: LocalDateTime): Long =
        if (nearNewYear(t, before = 2, after = 1)) 1_000L else t.second * 1_000L + t.nano / 1_000_000 + TickRules.SLACK_MS + 1

    /** [t] is in the last [before] minutes of 31 December or the first [after] minutes of 1 January. Reads fields alone. */
    fun nearNewYear(t: LocalDateTime, before: Int, after: Int): Boolean =
        (t.monthValue == 12 && t.dayOfMonth == 31 && t.hour == 23 && t.minute >= 60 - before) ||
            (t.monthValue == 1 && t.dayOfMonth == 1 && t.hour == 0 && t.minute < after)

    /**
     * The choices once "Display over other apps" has been asked of Android again ([granted]: it is given). After a press of
     * Holiday cheer's own Allow ([HolidayChoices.State.asked]) with every effect off (snow in the bar, down the sides,
     * Thomas and the lights; the confetti, on by default, doesn't count), Snow down the sides and Thomas come on, so that
     * something shows; with one on already the press is only spent. Not given, or given with no such press (Setup's own
     * row, Android's settings): nothing changes. Applied wherever the access is read again, so it happens once.
     */
    fun afterAllow(s: HolidayChoices.State, granted: Boolean): HolidayChoices.State = when {
        !granted || !s.asked -> s
        s.barSnow || s.sides || s.elf || s.lights -> s.copy(asked = false)
        else -> s.copy(sides = true, elf = true, asked = false)
    }

    /** The minutes from [now] to [until] (both elapsed time), rounded up, as the menu says them; null with no end or none left. */
    fun minutesLeft(until: Long?, now: Long): Int? = until?.takeIf { it > now }?.let { up(it - now, MINUTE) }

    /**
     * What the effects' layer is told, all of it from what `BarController.check` already has: whether the bar's strip
     * is on view, an app window lies under the bar (a full-screen app that kept it), the keyboard is up, a panel of the
     * system's lies over a snow window, BentoBar is presenting, its motion is off, and the date is in the season.
     */
    data class LayerFacts(
        val stripOnView: Boolean,
        val appUnderBar: Boolean,
        val keyboardUp: Boolean,
        val panelOver: Boolean,
        val presenting: Boolean,
        val motionOff: Boolean,
        val inSeason: Boolean,
    )

    /** The effects over the screen show only while all of [f] says so; else every one of their windows goes. */
    fun layerShows(f: LayerFacts): Boolean =
        f.stripOnView && !f.appUnderBar && !f.keyboardUp && !f.panelOver && !f.presenting && !f.motionOff && f.inSeason

    /** The lights also hide while an app's window lies against the bar's lower edge, so they never cover its title bar. */
    fun lightsShow(f: LayerFacts, appAgainstBar: Boolean): Boolean = layerShows(f) && !appAgainstBar
}
