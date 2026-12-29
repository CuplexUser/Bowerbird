package se.cuplex.bowerbird.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.TypeConverter
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.recommend.Feature
import java.time.Instant
import java.util.Locale

@Entity(tableName = "videos", indices = [Index("channelId"), Index("publishedAt")])
data class VideoRow(
    @PrimaryKey val id: String,
    val channelId: String,
    val channelName: String,
    val title: String,
    val publishedAt: Instant?,
    val durationSeconds: Long?,
    val tags: List<String>,
    val category: String?,
    val viewCount: Long?,
    val isLive: Boolean,
    val isShort: Boolean,
    val thumbnailUrl: String?,
    val updatedAt: Instant,
    /** When it last turned up as a suggestion next to something the user watched. */
    val discoveredAt: Instant?,
    val foundThrough: String? = null,
) {
    fun toVideo() = Video(
        id, channelId, channelName, title, publishedAt, durationSeconds, tags, category,
        viewCount, isLive, isShort, thumbnailUrl, foundThrough,
    )
}

@Entity(tableName = "channels")
data class ChannelRow(
    @PrimaryKey val id: String,
    val name: String,
    val avatarUrl: String?,
    val subscriberCount: Long?,
    /** Null when not subscribed. */
    val subscribedAt: Instant?,
    val isBlocked: Boolean = false,
    /** When new uploads were last fetched. */
    val checkedAt: Instant? = null,
) {
    fun toChannel() = Channel(id, name, avatarUrl, subscriberCount)
}

@Entity(tableName = "playlists")
data class PlaylistRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Instant,
    /** Where it was imported from, to recognize it the next time. */
    val importedFrom: String? = null,
)

@Entity(
    tableName = "playlist_items",
    primaryKeys = ["playlistId", "videoId"],
    foreignKeys = [
        ForeignKey(
            entity = PlaylistRow::class, parentColumns = ["id"], childColumns = ["playlistId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("videoId")],
)
data class PlaylistItemRow(val playlistId: Long, val videoId: String, val position: Int)

/**
 * A channel that the user put in the Nest. It has nothing to do with the subscriptions, so it isn't
 * in the same table, where syncing an account could remove it.
 */
@Entity(tableName = "nest")
data class NestRow(
    @PrimaryKey val id: String,
    val name: String,
    val avatarUrl: String?,
    val subscriberCount: Long?,
    val position: Int,
) {
    fun toChannel() = Channel(id, name, avatarUrl, subscriberCount)
}

/** A channel whose page was opened, to suggest it for the Nest. */
@Entity(tableName = "opened_channels")
data class OpenedChannelRow(
    @PrimaryKey val id: String,
    val name: String,
    val avatarUrl: String?,
    val subscriberCount: Long?,
    val at: Instant,
) {
    fun toChannel() = Channel(id, name, avatarUrl, subscriberCount)
}

internal data class SubscriptionRow(
    @Embedded val channel: ChannelRow,
    val newestAt: Instant?,
    val watched: Int,
    val lastWatchedAt: Instant?,
)

enum class SearchKind { VIDEOS, CHANNELS }

/** Something the user searched for. */
@Entity(tableName = "searches", primaryKeys = ["kind", "text"])
data class SearchRow(val kind: SearchKind, val text: String, val at: Instant)

/** A video that is saved on the phone, or is going to be. */
@Entity(tableName = "downloads")
data class DownloadRow(
    @PrimaryKey val videoId: String,
    val addedAt: Instant,
    val state: DownloadState = DownloadState.WAITING,
    /** The size of the finished file. */
    val bytes: Long? = null,
    val description: String? = null,
    /** Why it failed. */
    val error: String? = null,
)

internal data class DownloadWithVideo(
    @Embedded(prefix = "download_") val download: DownloadRow,
    @Embedded val video: VideoRow,
)

/** One viewing, or one explicit reaction. */
@Entity(tableName = "events", indices = [Index("videoId"), Index("at")])
data class EventRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val at: Instant,
    val watchedSeconds: Long?,
    val reaction: Reaction,
)

@Entity(tableName = "impressions", indices = [Index("at")])
data class ImpressionRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoId: String,
    val channelId: String,
    val at: Instant,
    /** Place in the feed, starting at 0. */
    val position: Int? = null,
    /** What the ranking knew, to learn from what the user did next. */
    val features: Map<Feature, Double>? = null,
)

/** A video whose related videos have been looked up. */
@Entity(tableName = "seeds")
data class SeedRow(@PrimaryKey val videoId: String, val at: Instant)

/** Where to resume a video that was not finished. */
@Entity(tableName = "positions")
data class PositionRow(
    @PrimaryKey val videoId: String,
    val positionMs: Long,
    val updatedAt: Instant,
)

data class EventWithVideo(
    @Embedded(prefix = "event_") val event: EventRow,
    @Embedded val video: VideoRow,
)

internal class Converters {
    @TypeConverter
    fun instantToMillis(value: Instant?): Long? = value?.toEpochMilli()

    @TypeConverter
    fun millisToInstant(value: Long?): Instant? = value?.let(Instant::ofEpochMilli)

    @TypeConverter
    fun featuresToText(value: Map<Feature, Double>?): String? = value?.entries
        ?.joinToString(",") { (feature, amount) -> "${feature.name}=${"%.3f".format(Locale.ROOT, amount)}" }

    /** Leaves out features that a newer version of the app no longer has. */
    @TypeConverter
    fun textToFeatures(value: String?): Map<Feature, Double>? = value?.split(',')
        ?.mapNotNull { part ->
            val feature = Feature.entries.find { it.name == part.substringBefore('=') }
            val amount = part.substringAfter('=').toDoubleOrNull()
            if (feature == null || amount == null) null else feature to amount
        }?.toMap()

    @TypeConverter
    fun tagsToText(value: List<String>): String = value.joinToString("\n")

    @TypeConverter
    fun textToTags(value: String): List<String> = value.split('\n').filter(String::isNotEmpty)
}
