package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.data.HolidayChoices
import com.meridian11.books.bentobar.items.HolidayRules.Day
import com.meridian11.books.bentobar.items.HolidayRules.LayerFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The season by the device's own clock: what each date and time says in the bar, and when the effects may show. */
class HolidayRulesTest {
    private val words = HolidayRules.Words(
        days = { if (it == 1) "1 day" else "$it days" },
        eve = "Christmas Eve",
        christmas = "Merry Christmas",
        daysTo = { d, y -> "$d days to $y" },
        hoursTo = { h, y -> "$h h to $y" },
        minutesTo = { m, y -> "$m min to $y" },
        happy = { "Happy $it" },
    )

    private fun at(t: String) = LocalDateTime.parse(t)

    private fun says(t: String, day: Day, text: String?) {
        assertEquals("$t: the day", day, HolidayRules.day(at(t)))
        assertEquals("$t: the bar", text, HolidayRules.barText(at(t), words))
    }

    @Test fun dayOfEachDate() {
        says("2026-12-12T10:00", Day.COUNTDOWN, "13 days")
        assertEquals(13, HolidayRules.daysToChristmas(at("2026-12-12T10:00")))
        says("2026-12-23T23:59", Day.COUNTDOWN, "2 days")
        assertEquals(2, HolidayRules.daysToChristmas(at("2026-12-23T23:59")))
        says("2026-12-24T00:00", Day.EVE, "Christmas Eve")
        says("2026-12-24T23:59:59", Day.EVE, "Christmas Eve")
        says("2026-12-25T00:00", Day.CHRISTMAS, "Merry Christmas")
        says("2026-12-25T18:30", Day.CHRISTMAS, "Merry Christmas")
        // Days to 1 January counted by the date, not by 24 hours.
        says("2026-12-26T00:00", Day.TO_NEW_YEAR, "6 days to 2027")
        says("2026-12-26T23:00", Day.TO_NEW_YEAR, "6 days to 2027")
        says("2026-12-30T23:59", Day.TO_NEW_YEAR, "2 days to 2027")
        says("2026-12-31T18:00", Day.NEW_YEARS_EVE, "6 h to 2027")
        // In the last hour the minutes, rounded up.
        says("2026-12-31T23:18", Day.NEW_YEARS_EVE, "42 min to 2027")
        says("2026-12-31T23:18:30", Day.NEW_YEARS_EVE, "42 min to 2027")
        says("2027-01-01T00:00", Day.NEW_YEAR, "Happy 2027")
        says("2027-01-01T23:59:59", Day.NEW_YEAR, "Happy 2027")
        says("2027-01-02T00:00", Day.QUIET, null)
        says("2027-01-06T23:59:59", Day.QUIET, null)
        says("2027-01-07T00:00", Day.OFF_SEASON, null)
        says("2026-11-30T23:59", Day.OFF_SEASON, null)
        says("2027-07-04T12:00", Day.OFF_SEASON, null)
        says("2026-12-01T00:00", Day.COUNTDOWN, "24 days")
        assertEquals(24, HolidayRules.daysToChristmas(at("2026-12-01T00:00")))
    }

    @Test fun newYearsEveCountsWholeHoursUpAndTheLastHourInMinutes() {
        says("2026-12-31T00:00", Day.NEW_YEARS_EVE, "24 h to 2027")
        says("2026-12-31T18:00:01", Day.NEW_YEARS_EVE, "6 h to 2027")
        says("2026-12-31T22:00", Day.NEW_YEARS_EVE, "2 h to 2027")
        says("2026-12-31T22:59:59", Day.NEW_YEARS_EVE, "2 h to 2027")
        says("2026-12-31T23:00", Day.NEW_YEARS_EVE, "60 min to 2027")
        says("2026-12-31T23:59", Day.NEW_YEARS_EVE, "1 min to 2027")
        // Never "0 min": the last half second is still a minute to go.
        says("2026-12-31T23:59:59.500", Day.NEW_YEARS_EVE, "1 min to 2027")
    }

    @Test fun theSeasonIsTheFirstOfDecemberToTheSixthOfJanuary() {
        assertFalse(HolidayRules.inSeason(at("2026-11-30T23:59:59.999")))
        assertTrue(HolidayRules.inSeason(at("2026-12-01T00:00")))
        assertTrue(HolidayRules.inSeason(at("2027-01-06T23:59:59")))
        assertFalse(HolidayRules.inSeason(at("2027-01-07T00:00")))
        assertFalse(HolidayRules.inSeason(at("2027-06-15T12:00")))
    }

    @Test fun theComingYearIsTheNextOneOrTheOneThatJustStarted() {
        assertEquals(2027, HolidayRules.coming(at("2026-12-01T00:00")))
        assertEquals(2027, HolidayRules.coming(at("2026-12-31T23:59:59")))
        assertEquals(2027, HolidayRules.coming(at("2027-01-01T00:00")))
        assertEquals(2027, HolidayRules.coming(at("2027-01-01T23:59")))
    }

    @Test fun theDayIsTheDevicesLocalDayWhereverItIs() {
        // The same instant: midnight has come in Tokyo, not yet in Los Angeles (a time-zone change while travelling).
        val instant = ZonedDateTime.parse("2027-01-01T00:30+09:00[Asia/Tokyo]").toInstant().toEpochMilli()
        val tokyo = HolidayRules.local(instant, ZoneId.of("Asia/Tokyo"))
        val la = HolidayRules.local(instant, ZoneId.of("America/Los_Angeles"))
        assertEquals(Day.NEW_YEAR, HolidayRules.day(tokyo))
        assertEquals("Happy 2027", HolidayRules.barText(tokyo, words))
        assertEquals(Day.NEW_YEARS_EVE, HolidayRules.day(la))
        // 07:30 there: 16½ hours to go, said as 17.
        assertEquals("17 h to 2027", HolidayRules.barText(la, words))
    }

    private val shows = LayerFacts(stripOnView = true, appUnderBar = false, keyboardUp = false, panelOver = false, presenting = false,
        motionOff = false, inSeason = true)

    @Test fun layerShowsNeedsEveryFact() {
        assertTrue(HolidayRules.layerShows(shows))
        val flipped = listOf(
            "the strip off view" to shows.copy(stripOnView = false),
            "an app under the bar" to shows.copy(appUnderBar = true),
            "the keyboard up" to shows.copy(keyboardUp = true),
            "a panel over a snow window" to shows.copy(panelOver = true),
            "presenting" to shows.copy(presenting = true),
            "no animations" to shows.copy(motionOff = true),
            "out of season" to shows.copy(inSeason = false),
        )
        for ((why, facts) in flipped) assertFalse(why, HolidayRules.layerShows(facts))
    }

    @Test fun lightsHideForAnAppAgainstTheBar() {
        assertTrue(HolidayRules.lightsShow(shows, appAgainstBar = false))
        assertFalse(HolidayRules.lightsShow(shows, appAgainstBar = true))
        // And never where the layer doesn't show at all.
        assertFalse(HolidayRules.lightsShow(shows.copy(keyboardUp = true), appAgainstBar = false))
    }

    @Test fun theMinutesLeftAreRoundedUp() {
        val min = 60_000L
        assertEquals(15, HolidayRules.minutesLeft(15 * min, 0))
        assertEquals(14, HolidayRules.minutesLeft(15 * min, min))
        assertEquals(14, HolidayRules.minutesLeft(15 * min, min + 1))
        assertEquals(1, HolidayRules.minutesLeft(15 * min, 15 * min - 1))
        assertNull("its time is up", HolidayRules.minutesLeft(15 * min, 15 * min))
        assertNull("no end", HolidayRules.minutesLeft(null, 0))
    }

    @Test fun nothingIsSaidOutOfSeason() {
        assertNull(HolidayRules.barText(at("2027-02-14T12:00"), words))
    }

    /**
     * What the bar shows at each of the Ticker's ticks from [from] to [to]: the ticks come on the second (5 ms after it),
     * every [everyMs] (2 s under battery saver), and the item's words are worked out again only when its
     * `refreshMs` has passed since they last were ([TickRules.due], as `TickLoop` asks it). Each tick's words must be the
     * words for its own time: none is a tick late, let alone the half minute a flat 30 s refresh allowed.
     */
    private fun ticksFrom(from: String, to: String, everyMs: Long = 1_000L): Int {
        var t = at(from).plusNanos(5_000_000)
        val end = at(to)
        var elapsed = 10_000_000L
        var last: Long? = null
        var said: String? = null
        var computed = 0
        while (t.isBefore(end)) {
            if (last == null || TickRules.due(elapsed, last, HolidayRules.refreshMs(t))) {
                said = HolidayRules.barText(t, words)
                last = elapsed
                computed++
            }
            assertEquals("the bar at $t", HolidayRules.barText(t, words), said)
            t = t.plusNanos(everyMs * 1_000_000)
            elapsed += everyMs
        }
        return computed
    }

    /** At midnight on New Year's Eve the bar says Happy 2027 at the first tick of the year, as the confetti bursts. */
    @Test fun theYearTurnsInTheBarOnTheFirstTickAfterMidnight() {
        ticksFrom("2026-12-31T23:57:00", "2027-01-01T00:03:00")
        ticksFrom("2026-12-31T23:57:00", "2027-01-01T00:03:00", everyMs = 2_000L)
        assertEquals("every second around midnight", 1_000L, HolidayRules.refreshMs(at("2026-12-31T23:58:00")))
        assertEquals(1_000L, HolidayRules.refreshMs(at("2026-12-31T23:59:59.500")))
        assertEquals(1_000L, HolidayRules.refreshMs(at("2027-01-01T00:00:01")))
        assertEquals(1_000L, HolidayRules.refreshMs(at("2027-01-01T00:00:59.999")))
    }

    /** Every other change of the words falls on a whole minute too, and is shown at its first tick; between, nothing is worked out. */
    @Test fun theWordsChangeOnTheFirstTickOfTheirMinute() {
        ticksFrom("2026-12-24T23:58:30", "2026-12-25T00:01:30")
        ticksFrom("2026-12-31T17:58:30", "2026-12-31T18:01:30")
        ticksFrom("2026-12-31T22:58:30", "2026-12-31T23:03:30")
        ticksFrom("2026-12-31T22:58:30", "2026-12-31T23:03:30", everyMs = 2_000L)
        ticksFrom("2027-01-01T23:59:00", "2027-01-02T00:01:00")
        // An ordinary hour: once a minute, where the flat 30 s asked twice.
        assertEquals(60, ticksFrom("2026-12-12T10:00:00", "2026-12-12T11:00:00"))
        assertTrue("a minute's first tick asks again", HolidayRules.refreshMs(at("2026-12-12T10:00:00.005")) - TickRules.SLACK_MS <= 1_000L)
        assertTrue("its later ticks don't", HolidayRules.refreshMs(at("2026-12-12T10:00:30.005")) - TickRules.SLACK_MS > 30_000L)
    }

    /**
     * Holiday cheer's own Allow was pressed (`asked`) and the access is found given with every effect off: Snow down the
     * sides and Thomas come on, once, so that something shows. Confetti, on by default, doesn't count as an effect on.
     */
    @Test fun afterAllowSwitchesSidesAndThomasOnce() {
        val asked = HolidayChoices.State(asked = true)
        assertTrue("confetti is on by default", asked.confetti)
        val after = HolidayRules.afterAllow(asked, granted = true)
        assertEquals(asked.copy(sides = true, elf = true, asked = false), after)
        assertEquals("once: the press is spent", after, HolidayRules.afterAllow(after, granted = true))
        // Switched off again later, they stay off.
        val off = after.copy(sides = false, elf = false)
        assertEquals(off, HolidayRules.afterAllow(off, granted = true))
    }

    /** With any effect on already (snow in the bar, the sides, Thomas, the lights), the press is only spent. */
    @Test fun afterAllowWithSomethingOnOnlyClearsAsked() {
        val asked = HolidayChoices.State(asked = true)
        for (on in listOf(asked.copy(barSnow = true), asked.copy(sides = true), asked.copy(elf = true), asked.copy(lights = true)))
            assertEquals("$on", on.copy(asked = false), HolidayRules.afterAllow(on, granted = true))
    }

    /** Given from Setup's row or Android's settings, with no press of Holiday cheer's own Allow: nothing comes on. */
    @Test fun afterAllowWithoutAskedChangesNothing() {
        val plain = HolidayChoices.State()
        assertEquals(plain, HolidayRules.afterAllow(plain, granted = true))
        val some = plain.copy(lights = true, deer = false)
        assertEquals(some, HolidayRules.afterAllow(some, granted = true))
    }

    /** Pressed but not given (yet): the press waits for the access, and nothing comes on. */
    @Test fun afterAllowNotGrantedChangesNothing() {
        val asked = HolidayChoices.State(asked = true)
        assertEquals(asked, HolidayRules.afterAllow(asked, granted = false))
        assertEquals(asked.copy(lights = true), HolidayRules.afterAllow(asked.copy(lights = true), granted = false))
    }
}
