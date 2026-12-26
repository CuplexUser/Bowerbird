package se.cuplex.bowerbird.model

import java.time.Instant

/** A video from any source. IDs carry a source prefix, such as `yt:` or `rb:`. */
data class Video(
    val id: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val publishedAt: Instant,
    val durationSeconds: Long? = null,
    val tags: List<String> = emptyList(),
    val category: String? = null,
    val viewCount: Long? = null,
    val isLive: Boolean = false,
    val isShort: Boolean = false,
)

/** One time the user watched, or explicitly reacted to, a video. */
data class WatchEvent(
    val video: Video,
    val at: Instant,
    /** Null when unknown, as in imported history. */
    val watchedSeconds: Long? = null,
    val reaction: Reaction = Reaction.NONE,
)

enum class Reaction { NONE, LIKED, NOT_INTERESTED, LESS_FROM_CHANNEL }

/** A video that was visible in a feed. */
data class Impression(val videoId: String, val channelId: String, val at: Instant)
