package se.cuplex.bowerbird.model

import java.time.Instant

/** A video from any source. IDs carry a source prefix, such as `yt:` or `rb:`. */
data class Video(
    val id: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    /** Null when the source doesn't tell. */
    val publishedAt: Instant?,
    val durationSeconds: Long? = null,
    val tags: List<String> = emptyList(),
    val category: String? = null,
    val viewCount: Long? = null,
    val isLive: Boolean = false,
    val isShort: Boolean = false,
    val thumbnailUrl: String? = null,
    /** Title of the video the user enjoyed that led to this one. */
    val foundThrough: String? = null,
)

data class Channel(
    val id: String,
    val name: String,
    val avatarUrl: String? = null,
    val subscriberCount: Long? = null,
    val description: String? = null,
)

data class ChatMessage(
    val id: String,
    val author: String,
    val parts: List<ChatPart>,
    val authorId: String = "",
    val role: ChatRole = ChatRole.VIEWER,
    /** Formatted amount, such as "$5.00", for paid messages. */
    val paidAmount: String? = null,
) {
    val text: String get() = parts.joinToString("") { it.text }
}

/** A piece of a chat message. With an [imageUrl], the picture is shown instead of the text. */
data class ChatPart(val text: String, val imageUrl: String? = null)

enum class ChatRole { VIEWER, MEMBER, MODERATOR, OWNER }

/** Something that happened in a chat. */
sealed interface ChatEvent {
    data class Added(val message: ChatMessage) : ChatEvent

    /** Taken away by its author or a moderator. */
    data class Removed(val messageId: String) : ChatEvent

    data class AuthorRemoved(val authorId: String) : ChatEvent

    /** The user jumped to another moment of a recorded chat, so what is shown no longer fits. */
    data object Restarted : ChatEvent
}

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

/** The source prefix of a video or channel ID, such as `yt`. */
fun sourceOf(id: String): String = id.substringBefore(':')

/** The ID as the source itself knows it. */
fun rawId(id: String): String = id.substringAfter(':')
