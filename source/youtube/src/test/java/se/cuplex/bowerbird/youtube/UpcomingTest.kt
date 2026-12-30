package se.cuplex.bowerbird.youtube

import com.grack.nanojson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class UpcomingTest {
    private val catalog = YouTubeCatalog()

    private fun item(id: String, title: String, vararg facts: String) = """
        {"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"$id","metadata":
        {"lockupMetadataViewModel":{"title":{"content":"$title"},"metadata":
        {"contentMetadataViewModel":{"metadataRows":[{"metadataParts":[
        ${facts.joinToString { """{"text":{"content":"$it"}}""" }}]}]}}}}}}}}"""

    private fun page(vararg items: String) = JsonParser.`object`().from(
        """{"metadata":{"channelMetadataRenderer":{"title":"NASA"}},
        "contents":{"twoColumnBrowseResultsRenderer":{"tabs":[
        {"tabRenderer":{"title":"Home"}},
        {"tabRenderer":{"title":"Live","selected":true,"content":{"richGridRenderer":{
        "contents":[${items.joinToString()}]}}}}]}}}""",
    )

    @Test
    fun `finds what is planned, the first one first`() {
        val found = catalog.upcoming(
            "UC1",
            page(
                item("b", "Later", "1.2K waiting", "Scheduled for 06/01/2027, 12:00"),
                item("a", "Sooner", "Scheduled for 31/12/2026, 19:00"),
                item("c", "On now", "247 watching"),
                item("d", "Over", "60K", "Streamed 6d ago"),
            ),
        )
        assertEquals(listOf("yt:a", "yt:b"), found.map { it.video.id })
        assertEquals(listOf(null, 1200L), found.map { it.waiting })
        assertEquals(Instant.parse("2026-12-31T19:00:00Z"), found[0].startsAt)
        assertEquals("NASA", found[0].video.channelName)
        assertEquals("yt:UC1", found[0].video.channelId)
    }

    @Test
    fun `a page without a list has nothing planned`() {
        assertTrue(catalog.upcoming("UC1", page()).isEmpty())
        assertTrue(catalog.upcoming("UC1", JsonParser.`object`().from("{}")).isEmpty())
    }
}
