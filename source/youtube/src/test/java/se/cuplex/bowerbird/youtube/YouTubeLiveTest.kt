package se.cuplex.bowerbird.youtube

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import se.cuplex.bowerbird.source.SearchResult
import java.time.Duration
import java.time.Instant

/** Shows quickly whether YouTube changed something. Run with -Plive. */
class YouTubeLiveTest {
    private val catalog = YouTubeCatalog()

    @Before
    fun setUp() = NewPipe.init(HttpDownloader)

    @Test
    fun `search finds videos and channels, with more pages`() = runBlocking {
        val first = catalog.search("fireship")
        val videos = first.items.filterIsInstance<SearchResult.OfVideo>().map { it.video }
        val channels = first.items.filterIsInstance<SearchResult.OfChannel>().map { it.channel }
        println("Search: ${videos.size} videos, ${channels.size} channels, first ${channels.firstOrNull()}")
        videos.take(3).forEach(::println)
        assertTrue(videos.size >= 8)
        assertTrue(channels.any { it.id == FIRESHIP && it.avatarUrl != null })
        assertTrue(videos.count { it.durationSeconds != null } > videos.size / 2)
        val second = first.more!!()
        val seen = videos.map { it.id }.toSet()
        assertTrue(second.items.filterIsInstance<SearchResult.OfVideo>().any { it.video.id !in seen })
    }

    @Test
    fun `channel page has uploads, with more pages`() = runBlocking {
        val page = catalog.channel(FIRESHIP.drop(3))
        println("Channel: ${page.channel.name}, ${page.channel.subscriberCount}, ${page.uploads.items.size}")
        println(page.uploads.items.first())
        assertEquals("Fireship", page.channel.name)
        assertTrue(page.uploads.items.size >= 20)
        assertTrue(page.uploads.items.all { it.channelId == FIRESHIP && it.publishedAt != null })
        assertTrue(page.uploads.more!!().items.isNotEmpty())
    }

    @Test
    fun `feed has exact dates`() {
        val feed = catalog.feed(FIRESHIP.drop(3))
        println("Feed: ${feed.size}, newest ${feed.first()}")
        assertTrue(feed.size >= 10)
        assertTrue(feed.all { it.title.isNotEmpty() && it.viewCount != null })
        assertTrue(feed.first().publishedAt!! > Instant.now().minus(Duration.ofDays(120)))
    }

    @Test
    fun `live chat delivers messages`() = runBlocking {
        val live = catalog.search("live news").items.filterIsInstance<SearchResult.OfVideo>()
            .map { it.video }.filter { it.isLive }
        println("Live results: ${live.size}")
        val message = live.take(4).firstNotNullOf { video ->
            runCatching {
                withTimeout(20_000) { YouTubeChat().messages(video.id.drop(3)).first() }
            }.getOrNull()
        }
        assertTrue(message.id.isNotEmpty())
    }

    @Test
    fun `related videos load without the video`() {
        val related = catalog.related("aqz-KE-bpKQ")
        println("Related: ${related.size}")
        related.take(3).forEach(::println)
        assertTrue(related.size >= 8)
        assertTrue(related.all { it.channelId.startsWith("yt:UC") && it.title.isNotEmpty() })
    }

    @Test
    fun `chat shows real emoji and names channel emoji`() {
        val message = JSONObject(
            """{"runs":[{"text":"hi "},{"emoji":{"emojiId":"\uD83E\uDDA2","shortcuts":[":swan:"]}},
            {"emoji":{"emojiId":"UC1/x","shortcuts":[":_wave:"],"isCustomEmoji":true}}]}""",
        )
        assertEquals("hi \uD83E\uDDA2:_wave:", YouTubeChat().runs(message))
    }

    @Test
    fun `links are recognized`() {
        listOf(
            "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            "https://m.youtube.com/watch?app=desktop&v=aqz-KE-bpKQ&t=10",
            "https://youtu.be/aqz-KE-bpKQ?si=abc",
            "https://www.youtube.com/live/aqz-KE-bpKQ",
            "https://www.youtube.com/shorts/aqz-KE-bpKQ",
        ).forEach { assertEquals("aqz-KE-bpKQ", YouTubeCatalog.videoIdFrom(it)) }
        assertEquals(null, YouTubeCatalog.videoIdFrom("https://example.com/watch?v=aqz-KE-bpKQ"))
    }

    private companion object {
        const val FIRESHIP = "yt:UCsBjURrPoezykLs9EqgamOA"
    }
}
