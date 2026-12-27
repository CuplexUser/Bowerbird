package se.cuplex.bowerbird.rumble

import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.cuplex.bowerbird.model.ChatEvent

@UnstableApi
class RumbleLiveTest {
    private val http = RumbleHttp { AGENT }
    private val source = RumbleSource(http, { AGENT }, browser = null)

    @Test
    fun `live list has streams, with more pages`() = runBlocking {
        val first = source.liveNow()
        println("Live: ${first.items.size}, first ${first.items.first()}")
        assertTrue(first.items.size >= 10)
        assertTrue(first.items.all { it.isLive && it.title.isNotEmpty() && it.channelName.isNotEmpty() })
        val second = first.more!!()
        assertTrue(second.items.any { video -> first.items.none { it.id == video.id } })
    }

    @Test
    fun `channel has videos, with more pages`() = runBlocking {
        val page = source.channel(CHANNEL)
        println("${page.channel}: ${page.uploads.items.size}, first ${page.uploads.items.first()}")
        assertTrue(page.channel.name.isNotEmpty() && page.channel.avatarUrl != null)
        assertTrue((page.channel.subscriberCount ?: 0) > 1_000)
        assertTrue(page.uploads.items.size >= 10)
        assertTrue(page.uploads.more!!().items.isNotEmpty())
        val uploads = source.recentUploads(CHANNEL)
        assertTrue(uploads.isNotEmpty() && uploads.all { it.channelId == CHANNEL })
        assertTrue(uploads.count { it.publishedAt != null } > uploads.size / 2)
    }

    @Test
    fun `video page has details, streams and related videos`() = runBlocking {
        val id = source.channel(CHANNEL).uploads.items.first { !it.isLive && it.durationSeconds != null }.id
        val page = RumblePages.videoPage(http.get("/" + id.drop(3)).second)
        println("${page.video}\n${page.channel}\n${page.categories} ${page.embedId}")
        println(page.description.take(200))
        assertEquals(id, page.video.id)
        assertEquals(CHANNEL, page.channel.id)
        val streams = RumblePages.streams(http.get("/embed/${page.embedId}/").second)
        println("HLS ${streams.hls}, files ${streams.files.map { it.height }}")
        assertTrue(streams.hls != null || streams.files.isNotEmpty())
        assertTrue(!streams.isLive)
        assertTrue(source.related(id).size >= 5)
    }

    @Test
    fun `live chat delivers messages`() = runBlocking {
        val events = source.liveNow().items.take(5).firstNotNullOf { video ->
            runCatching { withTimeout(25_000) { source.chat(video.id).take(5).toList() } }
                .onFailure(::println).getOrNull()
        }
        events.forEach(::println)
        assertTrue(events.filterIsInstance<ChatEvent.Added>().all { it.message.author.isNotEmpty() })
    }

    private companion object {
        const val CHANNEL = "rb:c/TheAlphaWarriorShow"
        const val AGENT = "Mozilla/5.0 (Linux; Android 16; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"
    }
}
