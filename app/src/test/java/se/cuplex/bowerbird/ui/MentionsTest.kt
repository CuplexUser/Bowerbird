package se.cuplex.bowerbird.ui

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MentionsTest {
    private fun typed(text: String, cursor: Int = text.length) =
        TextFieldValue(text, TextRange(cursor))

    @Test
    fun startsAfterTwoCharacters() {
        assertNull(typed("@").mention())
        assertNull(typed("@a").mention())
        assertEquals("an", typed("@an").mention())
        assertEquals("ann", typed("hi @ann").mention())
    }

    @Test
    fun onlyInsideAName() {
        assertNull(typed("hello").mention())
        assertNull(typed("me@example").mention())
        assertNull(typed("@anna ").mention())
        assertEquals("an", typed("@an and you", cursor = 3).mention())
    }

    @Test
    fun replacesTheWholeWord() {
        assertEquals(typed("hi @Anna_B "), typed("hi @an").withMention("Anna_B"))
        assertEquals(typed("@Anna_B and you", 8), typed("@ann and you", 3).withMention("Anna_B"))
    }

    @Test
    fun theLatestThatStartWithItComeFirst() {
        val authors = listOf("@Joanna", "Bob", "@Anna", "Joanna", "andy", "@Anna")
        assertEquals(listOf("Anna", "andy", "Joanna"), matchingNames("an", authors))
        assertEquals(listOf("Joanna"), matchingNames("anna", authors))
    }
}
