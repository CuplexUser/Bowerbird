package se.cuplex.bowerbird.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import se.cuplex.bowerbird.model.Reaction
import java.time.Instant

@Database(
    entities = [
        VideoRow::class, ChannelRow::class, EventRow::class, ImpressionRow::class,
        PositionRow::class,
    ],
    version = 1,
)
@TypeConverters(Converters::class)
internal abstract class BowerbirdDatabase : RoomDatabase() {
    abstract fun dao(): LibraryDao

    companion object {
        fun open(context: Context): BowerbirdDatabase =
            Room.databaseBuilder(context, BowerbirdDatabase::class.java, "bowerbird.db").build()
    }
}

@Dao
internal abstract class LibraryDao {
    // Videos

    /** Adds videos without losing details that an earlier, richer source already gave. */
    @Transaction
    open suspend fun saveVideos(videos: List<VideoRow>, datesAreExact: Boolean) {
        // SQLite limits the number of parameters in one query.
        for (batch in videos.distinctBy { it.id }.chunked(500)) {
            val known = videosById(batch.map { it.id }).associateBy { it.id }
            upsertVideos(batch.map { merge(known[it.id], it, datesAreExact) })
        }
    }

    @Query("SELECT * FROM videos WHERE id IN (:ids)")
    abstract suspend fun videosById(ids: List<String>): List<VideoRow>

    @Upsert
    protected abstract suspend fun upsertVideos(videos: List<VideoRow>)

    @Query(
        """SELECT v.* FROM videos v JOIN channels c ON c.id = v.channelId
        WHERE c.subscribedAt IS NOT NULL AND v.publishedAt > :since
        ORDER BY v.publishedAt DESC LIMIT :limit""",
    )
    abstract fun subscriptionVideos(since: Instant, limit: Int): Flow<List<VideoRow>>

    @Query(
        """SELECT v.* FROM videos v JOIN channels c ON c.id = v.channelId
        WHERE c.subscribedAt IS NOT NULL AND v.publishedAt > :published
        UNION
        SELECT * FROM videos WHERE discoveredAt > :discovered""",
    )
    abstract suspend fun candidates(published: Instant, discovered: Instant): List<VideoRow>

    // Channels

    @Upsert
    abstract suspend fun saveChannel(channel: ChannelRow)

    @Query("SELECT * FROM channels WHERE id = :id")
    abstract suspend fun channel(id: String): ChannelRow?

    @Query("SELECT * FROM channels WHERE subscribedAt IS NOT NULL ORDER BY name COLLATE NOCASE")
    abstract fun subscriptions(): Flow<List<ChannelRow>>

    @Query("SELECT id FROM channels WHERE isBlocked")
    abstract suspend fun blockedChannels(): List<String>

    @Query("UPDATE channels SET checkedAt = :at WHERE id = :id")
    abstract suspend fun markChecked(id: String, at: Instant)

    // Events

    @Insert
    abstract suspend fun addEvent(event: EventRow): Long

    @Query("UPDATE events SET watchedSeconds = :seconds WHERE id = :id")
    abstract suspend fun setWatched(id: Long, seconds: Long)

    @Transaction
    @Query(
        """SELECT e.id AS event_id, e.videoId AS event_videoId, e.at AS event_at,
        e.watchedSeconds AS event_watchedSeconds, e.reaction AS event_reaction, v.*
        FROM events e JOIN videos v ON v.id = e.videoId ORDER BY e.at DESC LIMIT :limit""",
    )
    abstract fun events(limit: Int): Flow<List<EventWithVideo>>

    @Query("DELETE FROM events WHERE videoId = :videoId")
    abstract suspend fun deleteEvents(videoId: String)

    @Query("DELETE FROM events WHERE videoId = :videoId AND reaction = :reaction")
    abstract suspend fun deleteReaction(videoId: String, reaction: Reaction)

    @Query("DELETE FROM events")
    abstract suspend fun deleteAllEvents()

    // Impressions

    @Insert
    abstract suspend fun addImpressions(impressions: List<ImpressionRow>)

    @Query("SELECT * FROM impressions WHERE at > :since")
    abstract suspend fun impressions(since: Instant): List<ImpressionRow>

    @Query("DELETE FROM impressions")
    abstract suspend fun deleteAllImpressions()

    // Positions

    @Upsert
    abstract suspend fun savePosition(position: PositionRow)

    @Query("SELECT positionMs FROM positions WHERE videoId = :videoId")
    abstract suspend fun position(videoId: String): Long?

    @Query("SELECT * FROM positions ORDER BY updatedAt DESC LIMIT 500")
    abstract fun positions(): Flow<List<PositionRow>>

    @Query("DELETE FROM positions WHERE videoId = :videoId")
    abstract suspend fun deletePosition(videoId: String)

    @Query("DELETE FROM positions")
    abstract suspend fun deleteAllPositions()

    // Cleanup

    @Query("DELETE FROM impressions WHERE at < :before")
    abstract suspend fun pruneImpressions(before: Instant)

    /** Watched videos stay, because the history needs their titles and topics. */
    @Query(
        """DELETE FROM videos WHERE updatedAt < :before
        AND id NOT IN (SELECT videoId FROM events)""",
    )
    abstract suspend fun pruneVideos(before: Instant)
}

internal fun merge(known: VideoRow?, new: VideoRow, datesAreExact: Boolean): VideoRow {
    if (known == null) return new
    return new.copy(
        // Most lists only say "3 days ago", so a date that is already known is better.
        publishedAt = if (datesAreExact) {
            new.publishedAt ?: known.publishedAt
        } else {
            known.publishedAt ?: new.publishedAt
        },
        channelName = new.channelName.ifEmpty { known.channelName },
        durationSeconds = new.durationSeconds ?: known.durationSeconds,
        tags = new.tags.ifEmpty { known.tags },
        category = new.category ?: known.category,
        viewCount = new.viewCount ?: known.viewCount,
        isShort = new.isShort || known.isShort,
        thumbnailUrl = new.thumbnailUrl ?: known.thumbnailUrl,
        discoveredAt = new.discoveredAt ?: known.discoveredAt,
    )
}
