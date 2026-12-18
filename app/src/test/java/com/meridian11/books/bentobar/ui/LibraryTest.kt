package com.meridian11.books.bentobar.ui

import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.Section
import com.meridian11.books.bentobar.data.fresh
import com.meridian11.books.bentobar.items.CpuItem
import com.meridian11.books.bentobar.items.HolidayItem
import com.meridian11.books.bentobar.items.ItemGroup
import com.meridian11.books.bentobar.items.Items
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The library's rules: it lists the types and nothing else, which of them the bar has, and what the filter shows. */
class LibraryTest {
    private fun fresh(type: String, id: String = type) = Items.of(type)!!.fresh(id, Position.RIGHT)
    private fun shelf(type: String, name: String, blurb: String) = Shelf(Items.of(type)!!, name, blurb, inBar = false)

    private val shelves = listOf(
        shelf("clock", "Clock", "The time in another city"),
        shelf("battery", "Battery details", "Power draw in watts, temperature, time to full"),
        shelf("heat", "Heat", "How warm the device runs"),
        shelf("weather", "Weather", "Temperature and rain for a city"),
    )
    private fun found(query: String) = shelves.matching(query).map { it.name }

    /** A time in the holiday season and one outside it, on this machine's clock: a type that is seasonal is listed in the first only. */
    private fun at(t: String) = LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val inSeason = at("2026-12-12T10:00")
    private val offSeason = at("2027-03-01T12:00")

    @Test fun theFilterMatchesANameAndADescription() {
        assertEquals(listOf("Clock"), found("clo"))
        assertEquals(listOf("Battery details"), found("WATTS"))
        assertEquals(listOf("Weather"), found(" rain "))
        assertEquals(listOf("Clock", "Weather"), found("city"))
        assertTrue(found("zzz").isEmpty())
    }

    @Test fun noFilterShowsEverything() {
        assertSame(shelves, shelves.matching(""))
        assertSame(shelves, shelves.matching("   "))
    }

    @Test fun everyTypeHasOneRowInTheListsOrderWhateverTheLayoutHolds() {
        val types = ItemGroup.entries.flatMap { Items.inGroup(it) }
        // Several items of a type, set up or not, one of a type this version doesn't know: the list is the types.
        val cfg = BarConfig(items = listOf(fresh("cpu"), fresh("clock", "c1").with("zone", "Europe/London"), fresh("clock", "c2").with("zone", "Asia/Tokyo"),
            fresh("timer").with("label", "Tea").copy(section = Section.HIDDEN, whenActive = true), ItemConfig("u", "from-a-newer-version")))
        for (layout in listOf(BarConfig(), cfg)) {
            val all = shelvesOf(layout, { it.type.uppercase() }, { "about " + it.type }, inSeason)
            assertEquals(types, all.map { it.type })
            assertEquals(types.map { it.type.uppercase() }, all.map { it.name })
            assertEquals(types.map { "about " + it.type }, all.map { it.blurb })
        }
    }

    @Test fun aTypeIsInYourBarWhileTheLayoutHasAnItemOfItShownOrHidden() {
        val cfg = BarConfig(items = listOf(fresh("cpu"), fresh("clock", "c1"), fresh("clock", "c2"), fresh("timer").copy(section = Section.HIDDEN, whenActive = true)))
        val inBar = shelvesOf(cfg, { "" }, { "" }, inSeason).filter { it.inBar }.map { it.type.type }.toSet()
        assertEquals(setOf("cpu", "clock", "timer"), inBar)
        assertTrue(shelvesOf(BarConfig(), { "" }, { "" }, inSeason).none { it.inBar })
    }

    @Test fun singleTypeNotOfferedWhileInBar() {
        // Holiday cheer is one per bar: while the layout has one, its row says so and its + is not offered.
        val with = BarConfig(items = listOf(fresh("holiday"), fresh("cpu")))
        val shelves = shelvesOf(with, { "" }, { "" }, inSeason)
        val holiday = shelves.single { it.type == HolidayItem }
        assertTrue(holiday.inBar)
        assertFalse(holiday.addable)
        assertTrue("a type that takes several is offered again", shelves.single { it.type == CpuItem }.let { it.inBar && it.addable })
        assertTrue(shelvesOf(BarConfig(), { "" }, { "" }, inSeason).single { it.type == HolidayItem }.addable)
        // The one rule, for the +, a drag from the library and Duplicate alike.
        assertFalse(with.offers(HolidayItem))
        assertTrue(with.offers(CpuItem))
        assertTrue(BarConfig().offers(HolidayItem))
    }

    @Test fun offSeasonTypeNotListed() {
        assertTrue(shelvesOf(BarConfig(), { "" }, { "" }, inSeason).any { it.type == HolidayItem })
        val off = shelvesOf(BarConfig(), { "" }, { "" }, offSeason)
        assertTrue(off.none { it.type == HolidayItem })
        // Every other type is there all year.
        assertEquals(ItemGroup.entries.flatMap { Items.inGroup(it) } - HolidayItem, off.map { it.type })
        // An item of it in the layout stays in the layout; the library only has no row to add one.
        assertTrue(shelvesOf(BarConfig(items = listOf(fresh("holiday"))), { "" }, { "" }, offSeason).none { it.type == HolidayItem })
    }
}
