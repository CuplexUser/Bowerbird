package se.cuplex.bowerbird.source

import androidx.media3.exoplayer.source.MediaSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.Video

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

    /** Videos that the site shows next to this one. */
    suspend fun related(videoId: String): List<Video>

    /**
     * Loads a video and its streams. Each higher [attempt] uses the next playback method, and
     * null means that no methods are left. [maxHeight] limits the picture, to save data.
     */
    suspend fun open(videoId: String, attempt: Int = 0, maxHeight: Int = 1080): OpenedVideo?

    /** Streams that are live right now, the most popular first. */
    suspend fun liveNow(): Paged<Video>

    /** The chat of a live stream. It ends when the stream does. */
    fun chat(videoId: String): Flow<ChatEvent>

    /** Whether this video, which is no longer live, has a recording of its chat. */
    suspend fun hasChatReplay(videoId: String): Boolean = false

    /** The recorded chat, in step with the [position] of the video in milliseconds. */
    fun chatReplay(videoId: String, position: () -> Long): Flow<ChatEvent> = emptyFlow()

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

class ChannelPage(val channel: Channel, val uploads: Paged<Video>)

class OpenedVideo(
    val video: Video,
    val channel: Channel,
    val description: String,
    val related: List<Video>,
    val media: MediaSource,
    /** How it is being streamed, such as "SABR 1080p", for the details panel. */
    val streamLabel: String,
)
