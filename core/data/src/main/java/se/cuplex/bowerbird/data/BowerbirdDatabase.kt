package se.cuplex.bowerbird.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverters
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Reaction
import java.time.Instant

@Database(
    entities = [
        VideoRow::class, ChannelRow::class, EventRow::class, ImpressionRow::class,
        PositionRow::class, SeedRow::class, PlaylistRow::class, PlaylistItemRow::class,
        SearchRow::class, DownloadRow::class, NestRow::class, OpenedChannelRow::class,
    ],
    version = 5,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5),
    ],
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

    /** Streams of subscribed channels that were live the last time anyone looked. */
    @Query(
        """SELECT v.* FROM videos v JOIN channels c ON c.id = v.channelId
        WHERE c.subscribedAt IS NOT NULL AND v.isLive AND v.updatedAt > :since
        ORDER BY v.viewCount DESC""",
    )
    abstract fun liveSubscriptions(since: Instant): Flow<List<VideoRow>>

    @Query("SELECT id FROM channels WHERE isBlocked")
    abstract fun blocked(): Flow<List<String>>

    @Query(
        """SELECT v.* FROM videos v JOIN channels c ON c.id = v.channelId
        WHERE c.subscribedAt IS NOT NULL AND v.publishedAt > :published
        UNION
        SELECT * FROM videos WHERE discoveredAt > :discovered""",
    )
    abstract suspend fun candidates(published: Instant, discovered: Instant): List<VideoRow>

    // Seeds

    @Query("SELECT * FROM seeds")
    abstract suspend fun seeds(): List<SeedRow>

    @Upsert
    abstract suspend fun saveSeeds(seeds: List<SeedRow>)

    @Query("DELETE FROM seeds WHERE at < :before")
    abstract suspend fun pruneSeeds(before: Instant)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addUnknownVideos(videos: List<VideoRow>)

    /**
     * Subscription and imported videos that were never looked up, and those without a length,
     * which are live, planned, or were so the last time. The lookup goes through the user's
     * account, so it must not include what was watched or suggested in this app.
     */
    @Query(
        """SELECT id FROM videos WHERE (category IS NULL OR durationSeconds IS NULL)
        AND id LIKE :prefix || '%' AND (
            (publishedAt > :since
                AND channelId IN (SELECT id FROM channels WHERE subscribedAt IS NOT NULL))
            OR id IN (SELECT videoId FROM events
                WHERE watchedSeconds IS NULL AND reaction = 'NONE'))
        ORDER BY publishedAt DESC LIMIT :limit""",
    )
    abstract suspend fun withoutDetails(prefix: String, since: Instant, limit: Int): List<String>

    @Query("DELETE FROM seeds")
    abstract suspend fun deleteAllSeeds()

    /** Forgets which videos led to suggestions, and with that the suggestions themselves. */
    @Query("UPDATE videos SET discoveredAt = NULL, foundThrough = NULL WHERE discoveredAt IS NOT NULL")
    abstract suspend fun deleteAllDiscoveries()

    @Query(
        """UPDATE videos SET discoveredAt = NULL, foundThrough = NULL
        WHERE foundThrough = (SELECT title FROM videos WHERE id = :videoId)""",
    )
    abstract suspend fun deleteDiscoveries(videoId: String)

    // Channels

    /**
     * Subscribes to [channels] and drops [gone] ones. A channel that is known here but not
     * subscribed to was left or blocked by the user on purpose, so it stays that way.
     */
    @Transaction
    open suspend fun syncChannels(channels: List<ChannelRow>, gone: Set<String>) {
        val known = allChannels().associateBy { it.id }
        saveChannels(
            channels.mapNotNull { new ->
                val old = known[new.id] ?: return@mapNotNull new
                old.copy(name = new.name, avatarUrl = new.avatarUrl ?: old.avatarUrl)
                    .takeIf { old.subscribedAt != null && it != old }
            },
        )
        gone.chunked(500).forEach { deleteChannels(it) }
    }

    @Query("SELECT * FROM channels")
    abstract suspend fun allChannels(): List<ChannelRow>

    @Upsert
    protected abstract suspend fun saveChannels(channels: List<ChannelRow>)

    @Query("DELETE FROM channels WHERE id IN (:ids) AND NOT isBlocked")
    protected abstract suspend fun deleteChannels(ids: List<String>)

    @Query("SELECT COUNT(*) FROM channels WHERE subscribedAt IS NOT NULL")
    abstract suspend fun subscriptionCount(): Int

    /** Channels with a video published after [since]. */
    @Query("SELECT DISTINCT channelId FROM videos WHERE publishedAt > :since")
    abstract suspend fun activeChannels(since: Instant): List<String>

    @Upsert
    abstract suspend fun saveChannel(channel: ChannelRow)

    @Query("SELECT * FROM channels WHERE id = :id")
    abstract suspend fun channel(id: String): ChannelRow?

    @Query("SELECT * FROM channels WHERE subscribedAt IS NOT NULL ORDER BY name COLLATE NOCASE")
    abstract fun subscriptions(): Flow<List<ChannelRow>>

    /** Planned videos have a date in the future, and a tap by mistake is not watching. */
    @Query(
        """SELECT c.*,
        (SELECT MAX(v.publishedAt) FROM videos v WHERE v.channelId = c.id
            AND v.publishedAt <= CAST(strftime('%s', 'now') AS INTEGER) * 1000) AS newestAt,
        (SELECT COUNT(DISTINCT e.videoId) FROM events e JOIN videos w ON w.id = e.videoId
            WHERE w.channelId = c.id AND e.reaction = 'NONE' AND e.at > :watchedSince
            AND (e.watchedSeconds IS NULL OR e.watchedSeconds >= 30)) AS watched,
        (SELECT MAX(e.at) FROM events e JOIN videos w ON w.id = e.videoId
            WHERE w.channelId = c.id AND e.reaction = 'NONE'
            AND (e.watchedSeconds IS NULL OR e.watchedSeconds >= 30)) AS lastWatchedAt
        FROM channels c WHERE c.subscribedAt IS NOT NULL""",
    )
    abstract fun subscriptionDetails(watchedSince: Instant): Flow<List<SubscriptionRow>>

    @Query("SELECT id FROM channels WHERE isBlocked")
    abstract suspend fun blockedChannels(): List<String>

    @Query("UPDATE channels SET checkedAt = :at WHERE id = :id")
    abstract suspend fun markChecked(id: String, at: Instant)

    // Nest

    @Query("SELECT * FROM nest ORDER BY position")
    abstract fun nest(): Flow<List<NestRow>>

    @Query("SELECT * FROM nest ORDER BY position")
    abstract suspend fun nestRows(): List<NestRow>

    @Upsert
    protected abstract suspend fun saveNest(rows: List<NestRow>)

    /** Adds a channel at the end, unless it is there already. */
    @Transaction
    open suspend fun addToNest(channel: Channel) {
        val rows = nestRows()
        if (rows.any { it.id == channel.id }) return
        val position = (rows.lastOrNull()?.position ?: -1) + 1
        saveNest(listOf(channel.toNestRow(position)))
    }

    @Query("DELETE FROM nest WHERE id = :id")
    abstract suspend fun removeFromNest(id: String)

    /** Channels that aren't in [ids], such as those of a site that is turned off, go last. */
    @Transaction
    open suspend fun orderNest(ids: List<String>) {
        val rows = nestRows()
        val places = ids.withIndex().associate { it.value to it.index }
        saveNest(
            rows.sortedBy { places[it.id] ?: Int.MAX_VALUE }
                .mapIndexed { index, row -> row.copy(position = index) },
        )
    }

    /** Takes over a new name or picture, without losing what [channel] doesn't tell. */
    @Transaction
    open suspend fun updateInNest(channel: Channel) {
        val old = nestRows().find { it.id == channel.id } ?: return
        val new = old.copy(
            name = channel.name.ifEmpty { old.name },
            avatarUrl = channel.avatarUrl ?: old.avatarUrl,
            subscriberCount = channel.subscriberCount ?: old.subscriberCount,
        )
        if (new != old) saveNest(listOf(new))
    }

    @Query("DELETE FROM nest")
    protected abstract suspend fun deleteNest()

    @Query("SELECT * FROM opened_channels ORDER BY at DESC")
    abstract fun openedChannels(): Flow<List<OpenedChannelRow>>

    @Transaction
    open suspend fun addOpenedChannel(row: OpenedChannelRow, keep: Int) {
        saveOpenedChannel(row)
        pruneOpenedChannels(keep)
    }

    @Upsert
    protected abstract suspend fun saveOpenedChannel(row: OpenedChannelRow)

    @Query(
        """DELETE FROM opened_channels WHERE id NOT IN
        (SELECT id FROM opened_channels ORDER BY at DESC LIMIT :keep)""",
    )
    protected abstract suspend fun pruneOpenedChannels(keep: Int)

    @Query("DELETE FROM opened_channels")
    abstract suspend fun deleteOpenedChannels()

    // Events

    @Insert
    abstract suspend fun addEvent(event: EventRow): Long

    /** Adds what is not there yet, so importing the same thing twice changes nothing. */
    @Transaction
    open suspend fun importLikes(likes: List<EventRow>) {
        val known = allEvents().filter { it.reaction == Reaction.LIKED }.map { it.videoId }.toHashSet()
        addEvents(likes.filter { it.videoId !in known })
    }

    @Query("SELECT * FROM events")
    abstract suspend fun allEvents(): List<EventRow>

    @Insert
    protected abstract suspend fun addEvents(events: List<EventRow>)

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

    /** Keeps that a video was shown, but no longer learns from it. */
    @Query("UPDATE impressions SET features = NULL WHERE videoId = :videoId")
    abstract suspend fun forgetOutcome(videoId: String)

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

    // Playlists

    @Query(
        """SELECT p.id, p.name, COUNT(i.videoId) AS count,
        (SELECT v.thumbnailUrl FROM playlist_items f JOIN videos v ON v.id = f.videoId
            WHERE f.playlistId = p.id ORDER BY f.position LIMIT 1) AS thumbnailUrl
        FROM playlists p LEFT JOIN playlist_items i ON i.playlistId = p.id
        GROUP BY p.id ORDER BY p.name COLLATE NOCASE""",
    )
    abstract fun playlists(): Flow<List<Playlist>>

    @Query(
        """SELECT v.* FROM playlist_items i JOIN videos v ON v.id = i.videoId
        WHERE i.playlistId = :id ORDER BY i.position""",
    )
    abstract fun playlistVideos(id: Long): Flow<List<VideoRow>>

    @Query("SELECT playlistId FROM playlist_items WHERE videoId = :videoId")
    abstract fun playlistsWith(videoId: String): Flow<List<Long>>

    @Insert
    abstract suspend fun addPlaylist(playlist: PlaylistRow): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    abstract suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    abstract suspend fun deletePlaylist(id: Long)

    @Query("DELETE FROM playlist_items WHERE playlistId = :id AND videoId = :videoId")
    abstract suspend fun removeFromPlaylist(id: Long, videoId: String)

    /** Adds the videos to the end, without those that are in it already. */
    @Transaction
    open suspend fun addToPlaylist(id: Long, videoIds: List<String>) {
        val start = (lastPosition(id) ?: -1) + 1
        addPlaylistItems(
            videoIds.mapIndexed { index, videoId -> PlaylistItemRow(id, videoId, start + index) },
        )
    }

    /** Videos that were added in the meantime stay at the end. */
    @Transaction
    open suspend fun orderPlaylist(id: Long, videoIds: List<String>) =
        videoIds.forEachIndexed { index, videoId -> setPosition(id, videoId, index) }

    @Query("UPDATE playlist_items SET position = :position WHERE playlistId = :id AND videoId = :videoId")
    protected abstract suspend fun setPosition(id: Long, videoId: String, position: Int)

    /** Returns how many playlists are new here. */
    @Transaction
    open suspend fun importPlaylists(playlists: List<ForeignPlaylist>): Int {
        val known = allPlaylists().associateBy { it.importedFrom }
        var added = 0
        playlists.forEach { new ->
            val id = known[new.id]?.id ?: addPlaylist(
                PlaylistRow(name = new.name, createdAt = Instant.now(), importedFrom = new.id),
            ).also { added++ }
            addToPlaylist(id, new.videos.map { it.id })
        }
        return added
    }

    @Query("SELECT MAX(position) FROM playlist_items WHERE playlistId = :id")
    protected abstract suspend fun lastPosition(id: Long): Int?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun addPlaylistItems(items: List<PlaylistItemRow>)

    @Query("SELECT * FROM playlists")
    abstract suspend fun allPlaylists(): List<PlaylistRow>

    @Query("SELECT * FROM playlist_items ORDER BY playlistId, position")
    abstract suspend fun allPlaylistItems(): List<PlaylistItemRow>

    @Insert
    protected abstract suspend fun addPlaylists(playlists: List<PlaylistRow>)

    @Query("DELETE FROM playlists")
    protected abstract suspend fun deleteAllPlaylists()

    // Searches

    @Query("SELECT text FROM searches WHERE kind = :kind ORDER BY at DESC")
    abstract fun searches(kind: SearchKind): Flow<List<String>>

    /** Puts a search at the top, and forgets the oldest when there are more than [keep]. */
    @Transaction
    open suspend fun addSearch(search: SearchRow, keep: Int) {
        // The same words with other capital letters are the same search.
        deleteSearch(search.kind, search.text)
        saveSearches(listOf(search))
        pruneSearches(search.kind, keep)
    }

    @Upsert
    protected abstract suspend fun saveSearches(searches: List<SearchRow>)

    @Query("DELETE FROM searches WHERE kind = :kind AND text = :text COLLATE NOCASE")
    abstract suspend fun deleteSearch(kind: SearchKind, text: String)

    @Query("DELETE FROM searches WHERE kind = :kind")
    abstract suspend fun deleteSearches(kind: SearchKind)

    @Query(
        """DELETE FROM searches WHERE kind = :kind AND text NOT IN
        (SELECT text FROM searches WHERE kind = :kind ORDER BY at DESC LIMIT :keep)""",
    )
    protected abstract suspend fun pruneSearches(kind: SearchKind, keep: Int)

    @Query("SELECT * FROM searches")
    abstract suspend fun allSearches(): List<SearchRow>

    @Query("DELETE FROM searches")
    protected abstract suspend fun deleteAllSearches()

    // Downloads

    @Transaction
    @Query("$DOWNLOADS ORDER BY d.addedAt DESC")
    abstract fun downloads(): Flow<List<DownloadWithVideo>>

    @Transaction
    @Query("$DOWNLOADS WHERE d.videoId = :videoId")
    abstract suspend fun download(videoId: String): DownloadWithVideo?

    @Transaction
    @Query("$DOWNLOADS WHERE d.state = 'WAITING' ORDER BY d.addedAt LIMIT 1")
    abstract suspend fun nextDownload(): DownloadWithVideo?

    @Query("SELECT EXISTS (SELECT 1 FROM downloads WHERE videoId = :videoId)")
    abstract fun isDownload(videoId: String): Flow<Boolean>

    /** Returns false for a video that is already saved or waiting, and leaves it as it is. */
    @Transaction
    open suspend fun queueDownload(download: DownloadRow): Boolean {
        val known = download(download.videoId)?.download
        if (known != null && known.state != DownloadState.FAILED) return false
        saveDownload(download)
        return true
    }

    @Upsert
    protected abstract suspend fun saveDownload(download: DownloadRow)

    /** Changes nothing if the user has removed it in the meantime. */
    @Query(
        """UPDATE downloads SET state = :state, bytes = :bytes, description = :description,
        error = :error WHERE videoId = :videoId""",
    )
    abstract suspend fun endDownload(
        videoId: String,
        state: DownloadState,
        bytes: Long?,
        description: String?,
        error: String?,
    ): Int

    @Query("DELETE FROM downloads WHERE videoId = :videoId")
    abstract suspend fun deleteDownload(videoId: String)

    // Backup

    @Transaction
    open suspend fun restore(backup: Backup) {
        deleteAllEvents()
        deleteAllImpressions()
        deleteAllPositions()
        deleteAllSeeds()
        deleteAllDiscoveries()
        deleteAllChannels()
        deleteAllPlaylists()
        deleteAllSearches()
        backup.videos.chunked(500).forEach { addUnknownVideos(it) }
        saveChannels(backup.channels)
        addEvents(backup.events)
        addImpressions(backup.impressions)
        backup.positions.forEach { savePosition(it) }
        addPlaylists(backup.playlists)
        addPlaylistItems(backup.playlistItems)
        saveSearches(backup.searches)
        // A backup from before there was a Nest says nothing about it.
        backup.nest?.let {
            deleteNest()
            saveNest(it)
        }
        deleteOpenedChannels()
    }

    @Query("DELETE FROM channels")
    protected abstract suspend fun deleteAllChannels()

    // Cleanup

    @Query("DELETE FROM impressions WHERE at < :before")
    abstract suspend fun pruneImpressions(before: Instant)

    /** Watched videos stay, because the history needs their titles and topics. */
    @Query(
        """DELETE FROM videos WHERE updatedAt < :before
        AND id NOT IN (SELECT videoId FROM events)
        AND id NOT IN (SELECT videoId FROM playlist_items)
        AND id NOT IN (SELECT videoId FROM downloads)""",
    )
    abstract suspend fun pruneVideos(before: Instant)

    private companion object {
        const val DOWNLOADS = """SELECT d.videoId AS download_videoId,
            d.addedAt AS download_addedAt, d.state AS download_state, d.bytes AS download_bytes,
            d.description AS download_description, d.error AS download_error, v.*
            FROM downloads d JOIN videos v ON v.id = d.videoId"""
    }
}

private fun Channel.toNestRow(position: Int) =
    NestRow(id, name, avatarUrl, subscriberCount, position)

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
        foundThrough = new.foundThrough ?: known.foundThrough,
    )
}
