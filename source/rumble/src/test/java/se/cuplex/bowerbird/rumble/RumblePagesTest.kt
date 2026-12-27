package se.cuplex.bowerbird.rumble

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import okhttp3.OkHttpClient
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.ChatPart
import se.cuplex.bowerbird.model.ChatRole
import java.time.Instant

/** The pages here have the same form as Rumble's, cut down to what matters. */
class RumblePagesTest {
    private fun item(extra: String) = """<script type="application/json">{"items":[{
        "object_type":"video","relative_url":"/v7abc-a-title.html","title":"A \"title\"",
        "upload_date":"2026-12-24T05:26:18+00:00","views":56219,"duration":8407,"is_short":false,
        "thumb":"https://a/t.jpg","tags":["one"],$extra
        "by":{"relative_url":"/c/Ann","name":"Ann"}}]}</script>"""

    @Test
    fun `lists are read from their data`() {
        val video = RumblePages.videos(item(""" "live":false,"livestream_status":0,""")).single()
        assertEquals("rb:v7abc", video.id)
        assertEquals("rb:c/Ann", video.channelId)
        assertEquals("A \"title\"", video.title)
        assertEquals(Instant.parse("2026-12-24T05:26:18Z"), video.publishedAt)
        assertEquals(56_219L, video.viewCount)
        assertEquals(8_407L, video.durationSeconds)
        assertFalse(video.isLive)
    }

    @Test
    fun `live streams count who is watching now`() {
        val video = RumblePages.videos(
            item(""" "live":true,"livestream_status":2,"watching_now":4930,"""),
        ).single()
        assertTrue(video.isLive)
        assertEquals(4_930L, video.viewCount)
    }

    @Test
    fun `a planned stream has the date it starts`() {
        val video = RumblePages.videos(
            item(
                """ "live":false,"live_placeholder":true,"livestream_status":1,
                "live_datetime":"2099-01-01T00:00:00+00:00",""",
            ),
        ).single()
        assertEquals(Instant.parse("2099-01-01T00:00:00Z"), video.publishedAt)
        assertFalse(video.isLive)
    }

    @Test
    fun `lists without data are read from the page`() {
        val video = RumblePages.videos(
            """<div class="videostream"><img src="https://a/t.jpg">
            <span class="videostream__number"> 4.93K </span>
            <div class="videostream__badge videostream__status--live">LIVE</div>
            <a href="/v7klto0-overwatch-ep.038.html?e9s=x"></a><h3>Overwatch</h3>
            <a rel="author" href="/c/Ann?e9s=y"><span class="channel__name">Ann</span></a></div>""",
        ).single()
        assertEquals("rb:v7klto0", video.id)
        assertEquals("rb:c/Ann", video.channelId)
        assertEquals("Ann", video.channelName)
        assertEquals(4_930L, video.viewCount)
        assertTrue(video.isLive)
    }

    @Test
    fun `streams are found although a script follows them`() {
        val streams = RumblePages.streams(
            """f["v7"]={"live":0,"ua":{"mp4":{"360":{"url":"https://a/360.mp4"},
            "720":{"url":"https://a/720.mp4"}},"hls":{"auto":{"url":"https://a/list.m3u8"}}},
            "x":1,loaded:v()}""",
        )
        assertEquals("https://a/list.m3u8", streams.hls)
        assertEquals(listOf(720, 360), streams.files.map { it.height })
        assertFalse(streams.isLive)
        assertThrows(RumbleException::class.java) { RumblePages.streams("<html></html>") }
    }

    @Test
    fun `addresses give IDs`() {
        assertEquals("rb:v7abc", RumblePages.videoId("https://rumble.com/v7abc-title.html"))
        assertEquals("rb:v7abc", RumblePages.videoId("/shorts/v7abc"))
        assertNull(RumblePages.videoId("/videos"))
        assertEquals("rb:c/Ann", RumblePages.channelId("/c/Ann?e9s=1"))
        assertEquals("rb:user/bo", RumblePages.channelId("https://rumble.com/user/bo"))
        assertNull(RumblePages.channelId("/category/news"))
    }

    @Test
    fun `followed channels are read once each`() {
        val channels = RumblePages.channels(
            """<nav><a href="/c/Menu">Menu</a></nav><main><ol><li><img src="https://a/p.jpg">
            <a href="/c/Ann">Ann B</a><span>1.2K followers</span><a href="/c/Ann">More</a></li>
            <li><i class="user-image user-image--img--id-9"></i><a href="/user/bo"><h3>Bo
            <svg><title>Verified</title></svg></h3></a></li></ol></main>
            <style>i.user-image--img--id-9 { background-image: url(https://a/bo.jpg); }</style>""",
        )
        assertEquals(listOf("rb:c/Ann", "rb:user/bo"), channels.map { it.id })
        assertEquals(listOf("Ann B", "Bo"), channels.map { it.name })
        assertEquals(listOf("https://a/p.jpg", "https://a/bo.jpg"), channels.map { it.avatarUrl })
        assertEquals(1_200L, channels.first().subscriberCount)
    }

    @Test
    fun `an empty chat says so`() {
        val empty = JSONObject("""{"type":"init","data":{"messages":[]}}""")
        assertEquals(
            listOf(ChatEvent.Restarted),
            RumbleChat(OkHttpClient(), "1", "c/Ann", emptyMap()).events(empty),
        )
    }

    @Test
    fun `chat shows roles, emotes and paid messages, and takes messages away`() {
        val chat = RumbleChat(OkHttpClient(), "1", "c/Ann", mapOf("wave" to "https://a/w.png"))
        val events = chat.events(
            JSONObject(
                """{"type":"init","data":{"messages":[
                {"id":"1","user_id":"7","text":"hi :wave: :no:"},
                {"id":"2","user_id":"8","channel_id":"5","text":"hello","rant":{"price_cents":500}}],
                "users":[{"id":"7","username":"bo","badges":["moderator"]},
                {"id":"8","username":"ann","badges":[]}],
                "channels":[{"id":"5","username":"Ann","link":"/c/Ann"}]}}""",
            ),
        ).map { (it as ChatEvent.Added).message }
        assertEquals(
            listOf(ChatPart("hi "), ChatPart(":wave:", "https://a/w.png"), ChatPart(" :no:")),
            events[0].parts,
        )
        assertEquals(ChatRole.MODERATOR, events[0].role)
        assertEquals("Ann", events[1].author)
        assertEquals(ChatRole.OWNER, events[1].role)
        assertEquals("$5.00", events[1].paidAmount)
        assertEquals(
            listOf(ChatEvent.Removed("1")),
            chat.events(JSONObject("""{"type":"delete_messages","data":{"message_ids":["1"]}}""")),
        )
        assertEquals(
            listOf(ChatEvent.AuthorRemoved("8")),
            chat.events(JSONObject("""{"type":"mute_users","data":{"user_ids":["8"]}}""")),
        )
    }
}
