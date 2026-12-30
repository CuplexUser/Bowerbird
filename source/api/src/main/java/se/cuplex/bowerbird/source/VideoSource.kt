package se.cuplex.bowerbird.source

import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.Video
import java.time.Instant
import kotlin.math.abs

/**
 * A site that videos come from. The rest of the app only knows this interface. Every video and
 * channel ID starts with [id] and a colon.
 */
interface VideoSource {
    val id: String
    val name: String

    suspend fun search(query: String): Paged<SearchResult>

    suspend fun suggestions(query: String): List<String>

    suspend fun channel(channelId: String): ChannelPage

    /** The newest uploads, fetched as cheaply as possible because every subscription is polled. */
    suspend fun recentUploads(channelId: String): List<Video>

    /** Live streams that the channel has planned, the first one first. */
    suspend fun upcoming(channelId: String): List<Upcoming> = emptyList()

    /** Videos that the site shows next to this one. */
    suspend fun related(videoId: String): List<Video>

    /**
     * Loads a video and its streams. Each higher [attempt] uses the next playback method, and
     * null means that no methods are left. [maxHeight] limits the picture, to save data.
     * [forFile] asks for one size in formats that every device can play from an MP4 file, H.264
     * and AAC, as far as the site has them.
     */
    suspend fun open(
        videoId: String,
        attempt: Int = 0,
        maxHeight: Int = 1080,
        forFile: Boolean = false,
    ): OpenedVideo?

    /** Streams that are live right now, the most popular first. */
    suspend fun liveNow(): Paged<Video>

    /** The chat of a live stream. It ends when the stream does. */
    fun chat(videoId: String): Flow<ChatEvent>

    /** Whether this video, which is no longer live, has a recording of its chat. */
    suspend fun hasChatReplay(videoId: String): Boolean = false

    /** The recorded chat, in step with the [position] of the video in milliseconds. */
    fun chatReplay(videoId: String, position: () -> Long): Flow<ChatEvent> = emptyFlow()

    /** Whether [comments] can be asked for. */
    val hasComments: Boolean get() = false

    /** What people wrote about a video, the most popular first. Null when that is turned off. */
    suspend fun comments(videoId: String): Paged<Comment>? = null

    /** The public web address, for sharing. */
    fun webUrl(videoId: String): String

    /** The video ID in a shared link, or null when the link belongs to something else. */
    fun videoIdFrom(url: String): String?
}

/** A page of results. [more] loads the next page and is null at the end. */
class Paged<out T>(val items: List<T>, val more: (suspend () -> Paged<T>)?)

sealed interface SearchResult {
    data class OfVideo(val video: Video) : SearchResult
    data class OfChannel(val channel: Channel) : SearchResult
}

class Comment(
    val id: String,
    val author: Channel,
    /** The text with its links and line breaks. */
    val html: String,
    /** About when, as sites only say how long ago it was. */
    val publishedAt: Instant?,
    /** Null when the source doesn't tell. */
    val likeCount: Long?,
    val isPinned: Boolean,
    val isLikedByCreator: Boolean,
    val replyCount: Int,
    /** Loads the replies. Null when there are none. */
    val replies: (suspend () -> Paged<Comment>)?,
)

/** A live stream that hasn't started. */
class Upcoming(
    val video: Video,
    val startsAt: Instant,
    /** How many people are already there. Null when the source doesn't tell. */
    val waiting: Long?,
)

class ChannelPage(val channel: Channel, val uploads: Paged<Video>)

class OpenedVideo(
    val video: Video,
    val channel: Channel,
    val description: String,
    val related: List<Video>,
    val media: MediaSource,
    /** How it is being streamed, such as "SABR 1080p", for the details panel. */
    val streamLabel: String,
    /** Null when the source or the channel doesn't tell. */
    val likeCount: Long? = null,
    /**
     * The picture sizes that [VideoSource.open] can choose from, as in [qualityOf], the largest
     * first. Empty when [media] has all of them and the player chooses.
     */
    val qualities: List<Int> = emptyList(),
) {
    fun with(related: List<Video>) = OpenedVideo(
        video, channel, description, related, media, streamLabel, likeCount, qualities,
    )
}

/**
 * What people call the size of a picture. That is 1080 for 1920x1080, but also for a wide movie of
 * 1920x800 and for an upright video of 1080x1920.
 */
fun qualityOf(width: Int, height: Int): Int {
    val lines = when {
        width <= 0 -> height
        width > height -> maxOf(height, width * 9 / 16)
        else -> width
    }
    return QUALITIES.minBy { abs(it - lines) }
}

private val QUALITIES = listOf(144, 240, 360, 480, 720, 1080, 1440, 2160, 4320)
