package se.cuplex.bowerbird.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessagesTest {
    @Test
    fun saysWhereAVideoWasSaved() {
        assertEquals("Saved to Music", savedMessage(listOf("Music"), emptyList()))
        assertEquals("Saved to 2 playlists", savedMessage(listOf("Music", "Later"), emptyList()))
        assertEquals("Removed from Later", savedMessage(emptyList(), listOf("Later")))
        assertEquals("Playlists changed", savedMessage(listOf("Music"), listOf("Later")))
    }

    @Test
    fun saysNothingWhenNothingChanged() = assertNull(savedMessage(emptyList(), emptyList()))

    @Test
    fun offersMatchingSearches() {
        val searches = listOf("piano", "Woodworking", "wood stove", "wooden boat", "driftwood")
        assertEquals(searches, searches.matching(" "))
        assertEquals(listOf("Woodworking", "wood stove", "wooden boat"), searches.matching("wood"))
    }
}
