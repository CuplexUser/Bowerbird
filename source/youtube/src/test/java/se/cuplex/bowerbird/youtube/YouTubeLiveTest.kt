package se.cuplex.bowerbird.youtube

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import se.cuplex.bowerbird.model.ChatEvent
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
        // YouTube leaves the channel out of some of its answers.
        val first = generateSequence { catalog.search("fireship") }.take(5)
            .first { page -> page.items.any { it is SearchResult.OfChannel } }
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
        val live = catalog.liveNow().items
        println("Live now: ${live.size}, first ${live.first()}")
        assertTrue(live.size >= 10)
        assertTrue(live.all { it.isLive && it.channelName.isNotEmpty() })
        val events = live.take(6).firstNotNullOf { video ->
            runCatching {
                withTimeout(20_000) { YouTubeChat().live(video.id.drop(3)).take(5).toList() }
            }.getOrNull()
        }
        events.forEach(::println)
        assertTrue(events.filterIsInstance<ChatEvent.Added>().any { it.message.text.isNotEmpty() })
    }

    @Test
    fun `chat replay follows the video`() = runBlocking {
        val chat = YouTubeChat()
        assertTrue(chat.firstContinuation(STREAMED) != null)
        assertEquals(null, chat.firstContinuation("aqz-KE-bpKQ"))
        var position = 600_000L
        val events = mutableListOf<ChatEvent>()
        withTimeoutOrNull(12_000) {
            launch {
                delay(4_000)
                position = 1_200_000
            }
            chat.replay(STREAMED) { position }.collect { events += it }
        }
        val restart = events.indexOf(ChatEvent.Restarted)
        println("Replay: $restart messages, then ${events.size - restart - 1} after the jump")
        assertTrue(restart > 5 && events.size - restart > 5)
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
    fun `comments have likes, replies and more pages`() = runBlocking {
        val page = catalog.comments("aqz-KE-bpKQ")!!
        println("Comments: ${page.items.size}")
        page.items.take(4).forEach {
            println("${it.author.name}, ${it.publishedAt}, ${it.likeCount}, ${it.replyCount}: ${it.html.take(80)}")
        }
        assertTrue(page.items.size >= 10)
        assertTrue(page.items.all { it.author.id.startsWith("yt:UC") && it.publishedAt != null })
        assertTrue(page.items.any { (it.likeCount ?: 0) > 100 })
        val replies = page.items.firstNotNullOf { it.replies }()
        println("Replies: ${replies.items.size}, first ${replies.items.first().html.take(80)}")
        assertTrue(replies.items.isNotEmpty())
        val seen = page.items.map { it.id }.toSet()
        assertTrue(page.more!!().items.any { it.id !in seen })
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
        /** A NASA broadcast that YouTube keeps the chat of. */
        const val STREAMED = "Mx-Z-yyhORk"
        const val FIRESHIP = "yt:UCsBjURrPoezykLs9EqgamOA"
    }
}
