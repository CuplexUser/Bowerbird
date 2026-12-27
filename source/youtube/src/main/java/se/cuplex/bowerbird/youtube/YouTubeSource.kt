package se.cuplex.bowerbird.youtube

import android.content.Context
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runInterruptible
import org.schabi.newpipe.extractor.NewPipe
import se.cuplex.bowerbird.model.ChatMessage
import se.cuplex.bowerbird.model.rawId
import se.cuplex.bowerbird.source.VideoSource

@UnstableApi
class YouTubeSource(context: Context) : VideoSource {
    override val id = "yt"
    override val name = "YouTube"

    init {
        NewPipe.init(HttpDownloader)
    }

    private val catalog = YouTubeCatalog()
    private val playback by lazy { YouTubePlayback(context, catalog) }

    override suspend fun search(query: String) = io { catalog.search(query) }

    override suspend fun suggestions(query: String) = io { catalog.suggestions(query) }

    override suspend fun channel(channelId: String) = io { catalog.channel(rawId(channelId)) }

    override suspend fun recentUploads(channelId: String) = io { catalog.feed(rawId(channelId)) }

    override suspend fun related(videoId: String) = io { catalog.related(rawId(videoId)) }

    override suspend fun open(videoId: String, attempt: Int, maxHeight: Int) = io {
        YouTubeClient.entries.getOrNull(attempt)?.let { playback.open(rawId(videoId), it, maxHeight) }
    }

    override fun chat(videoId: String): Flow<ChatMessage> = YouTubeChat().messages(rawId(videoId))

    override fun webUrl(videoId: String) = "https://youtu.be/${rawId(videoId)}"

    override fun videoIdFrom(url: String) = YouTubeCatalog.videoIdFrom(url)?.let { "$id:$it" }
}

internal suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO, block)
