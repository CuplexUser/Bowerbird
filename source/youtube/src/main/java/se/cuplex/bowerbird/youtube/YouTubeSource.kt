package se.cuplex.bowerbird.youtube

import android.content.Context
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runInterruptible
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.exceptions.AntiBotLoginRequiredException
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.rawId
import se.cuplex.bowerbird.source.VideoSource
import java.io.IOException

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

    override suspend fun upcoming(channelId: String) = io { catalog.upcoming(rawId(channelId)) }

    override suspend fun related(videoId: String) = io { catalog.related(rawId(videoId)) }

    override suspend fun open(
        videoId: String,
        attempt: Int,
        maxHeight: Int,
        forFile: Boolean,
    ) = io {
        YouTubeClient.order(forFile).getOrNull(attempt)?.let {
            try {
                playback.open(rawId(videoId), it, maxHeight, forFile)
            } catch (e: AntiBotLoginRequiredException) {
                throw IOException(
                    "YouTube takes this connection for a robot. That usually passes after a while, " +
                        "or on another network.",
                    e,
                )
            }
        }
    }

    override suspend fun liveNow() = io { catalog.liveNow() }

    override fun chat(videoId: String): Flow<ChatEvent> = YouTubeChat().live(rawId(videoId))

    override suspend fun hasChatReplay(videoId: String) =
        io { YouTubeChat().firstContinuation(rawId(videoId)) != null }

    override fun chatReplay(videoId: String, position: () -> Long): Flow<ChatEvent> =
        YouTubeChat().replay(rawId(videoId), position)

    override val hasComments = true

    override suspend fun comments(videoId: String) = io { catalog.comments(rawId(videoId)) }

    override fun webUrl(videoId: String) = "https://youtu.be/${rawId(videoId)}"

    override fun videoIdFrom(url: String) = YouTubeCatalog.videoIdFrom(url)?.let { "$id:$it" }
}

internal suspend fun <T> io(block: () -> T): T = runInterruptible(Dispatchers.IO, block)
