package com.meridian11.books.bentobar.items

import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.ui.accessRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The accesses some items need: each has its words, and Setup has one row for each that a registered type needs. */
class AccessesTest {
    private class Needs(type: String, override val needs: List<Access>) : ItemType(type, 0, "sym", 0) {
        override val group = ItemGroup.TOOLS
        override fun state(item: ItemConfig) = ItemState()
    }

    @Test fun everyAccessHasItsWords() {
        for (access in Access.entries) {
            assertNotEquals("$access: no title", 0, Accesses.title(access))
            assertNotEquals("$access: no explanation", 0, Accesses.explain(access))
            assertNotEquals("$access: no button", 0, Accesses.allow(access))
        }
        assertEquals("no two say the same", Access.entries.size, Access.entries.map { Accesses.title(it) }.toSet().size)
    }

    @Test fun setupHasOneRowForEachAccessATypeNeedsInTheirOwnOrder() {
        val types = listOf(
            Needs("brightness", listOf(Access.WRITE_SETTINGS)),
            Needs("mirror", listOf(Access.CAMERA)),
            Needs("plain", emptyList()),
            Needs("both", listOf(Access.WRITE_SETTINGS, Access.CAMERA)),
        )
        assertEquals(listOf(Access.CAMERA, Access.WRITE_SETTINGS), accessRows(types))
    }

    private fun wall(t: String) = LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /**
     * Setup's rows are for the types the library offers now and those in the layout: a type for a season (Holiday cheer)
     * has none out of it for someone who never had the item, and keeps it while one is in the layout.
     */
    @Test fun setupHasRowsOnlyForTypesOfferedNowOrInTheLayout() {
        val types = listOf(Needs("brightness", listOf(Access.WRITE_SETTINGS)), HolidayItem)
        val july = wall("2027-07-04T12:00")
        assertEquals(listOf(Access.WRITE_SETTINGS), accessRows(types, july, placed = emptySet()))
        assertEquals(listOf(Access.WRITE_SETTINGS, Access.OVERLAY), accessRows(types, july, placed = setOf(HolidayItem.type)))
        assertEquals(listOf(Access.WRITE_SETTINGS, Access.OVERLAY), accessRows(types, wall("2026-12-12T10:00"), placed = emptySet()))
        assertEquals("only the given types count, whatever the layout names", listOf(Access.OVERLAY),
            accessRows(listOf(HolidayItem), july, placed = setOf(HolidayItem.type, "brightness")))
    }

    @Test fun noTypeThatNeedsOneNoRow() {
        assertEquals(emptyList<Access>(), accessRows(emptyList()))
        assertEquals(emptyList<Access>(), accessRows(listOf(Needs("plain", emptyList()))))
    }
}
