package se.cuplex.bowerbird.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.recommend.Feature
import java.time.Instant

class BackupTest {
    private val at = Instant.ofEpochMilli(1_766_000_000_000)

    @Test
    fun `everything comes back the way it was`() {
        val channels = listOf(
            ChannelRow("yt:a", "Ann \"A\"", "https://a", 12, at),
            ChannelRow("rb:c/b", "Bo", null, null, null, isBlocked = true),
        )
        val video = VideoRow(
            "yt:v", "yt:a", "Ann", "Tïtle 🦢", at, 60, listOf("one", "two"), "Music", 5,
            isLive = false, isShort = true, thumbnailUrl = null, updatedAt = at,
            discoveredAt = null,
        )
        val events = listOf(
            EventRow(0, "yt:v", at, 30, Reaction.NONE), EventRow(0, "yt:v", at, null, Reaction.LIKED),
        )
        val positions = listOf(PositionRow("yt:v", 12_000, at))
        val impressions = listOf(
            ImpressionRow(0, "yt:v", "yt:a", at, 3, mapOf(Feature.entries.first() to 0.5)),
            ImpressionRow(0, "yt:v", "yt:a", at),
        )
        val playlists = listOf(
            PlaylistRow(4, "Mine", at), PlaylistRow(7, "Empty", at, importedFrom = "yt:PL1"),
        )
        val items = listOf(PlaylistItemRow(4, "yt:v", 0), PlaylistItemRow(4, "yt:w", 1))
        val searches = listOf(
            SearchRow(SearchKind.VIDEOS, "wood \"joints\"", at), SearchRow(SearchKind.CHANNELS, "Ann", at),
        )
        val nest = listOf(
            NestRow("yt:c", "Cy", "https://c", 3, 0), NestRow("yt:a", "Ann", null, null, 1),
        )
        val saved = Backup(
            channels, listOf(video), events, positions, impressions, playlists, items, searches,
            nest,
        ).toJson()
        val back = Backup.read(JSONObject(saved.toString()))
        assertEquals(playlists, back.playlists)
        assertEquals(items, back.playlistItems)
        assertEquals(channels, back.channels)
        assertEquals(video, back.videos.single().copy(updatedAt = at))
        assertEquals(events, back.events)
        assertEquals(positions, back.positions)
        assertEquals(impressions, back.impressions)
        assertEquals(searches, back.searches)
        assertEquals(nest, back.nest)
    }

    @Test
    fun `a backup from before there were playlists, searches and a Nest still works`() {
        val old = JSONObject()
        listOf("channels", "videos", "events", "positions", "impressions")
            .forEach { old.put(it, JSONArray()) }
        assertEquals(emptyList<PlaylistRow>(), Backup.read(old).playlists)
        assertEquals(emptyList<SearchRow>(), Backup.read(old).searches)
        // Restoring it then leaves the Nest alone, instead of emptying it.
        assertNull(Backup.read(old).nest)
    }

    @Test
    fun `an unrelated file is refused`() {
        assertThrows(JSONException::class.java) { Backup.read(JSONObject("{}")) }
    }
}
