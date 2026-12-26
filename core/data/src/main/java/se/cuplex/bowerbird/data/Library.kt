package se.cuplex.bowerbird.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Impression
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.recommend.UserState
import se.cuplex.bowerbird.source.VideoSource
import java.time.Duration
import java.time.Instant

/** Everything the app remembers. It is all stored on the phone. */
class Library(context: Context, private val sources: Map<String, VideoSource>) {
    private val dao = BowerbirdDatabase.open(context.applicationContext).dao()

    val subscriptions: Flow<List<Channel>> =
        dao.subscriptions().map { rows -> rows.map(ChannelRow::toChannel) }

    /** All uploads from subscriptions, newest first, with no ranking. */
    fun subscriptionVideos(): Flow<List<Video>> =
        dao.subscriptionVideos(Instant.now().minus(Duration.ofDays(60)), 400)
            .map { rows -> rows.map(VideoRow::toVideo) }

    val history: Flow<List<WatchEvent>> = dao.events(HISTORY_LIMIT)
        .map { rows -> rows.map { it.toWatchEvent() } }

    /** Resume positions in milliseconds, by video ID. */
    val positions: Flow<Map<String, Long>> =
        dao.positions().map { rows -> rows.associate { it.videoId to it.positionMs } }

    suspend fun setSubscribed(channel: Channel, subscribed: Boolean) {
        val known = dao.channel(channel.id)
        dao.saveChannel(
            ChannelRow(
                channel.id, channel.name, channel.avatarUrl ?: known?.avatarUrl,
                channel.subscriberCount ?: known?.subscriberCount,
                if (subscribed) known?.subscribedAt ?: Instant.now() else null,
                isBlocked = known?.isBlocked == true && !subscribed,
                checkedAt = known?.checkedAt,
            ),
        )
    }

    suspend fun setBlocked(channel: Channel, blocked: Boolean) {
        val known = dao.channel(channel.id)
        dao.saveChannel(
            ChannelRow(
                channel.id, channel.name, channel.avatarUrl ?: known?.avatarUrl,
                channel.subscriberCount ?: known?.subscriberCount,
                known?.subscribedAt.takeUnless { blocked }, blocked, known?.checkedAt,
            ),
        )
    }

    /**
     * Makes the subscriptions follow another account. [previous] are the channels of the last
     * sync, to recognize the ones the user has left there since.
     */
    suspend fun syncSubscriptions(channels: List<Channel>, previous: Set<String>) {
        val now = Instant.now()
        val rows = channels.map { ChannelRow(it.id, it.name, it.avatarUrl, it.subscriberCount, now) }
        // An empty answer is more likely a hiccup than someone leaving every channel.
        val gone = if (rows.isEmpty()) emptySet() else previous - rows.map { it.id }.toSet()
        dao.syncChannels(rows, gone)
    }

    suspend fun subscriptionCount(): Int = dao.subscriptionCount()

    /** Adds videos watched elsewhere. How long they were watched is not known. */
    suspend fun importWatched(watched: List<Pair<Video, Instant>>) = dao.importEvents(
        watched.map { (video) -> video.toRow() }.distinctBy { it.id },
        watched.map { (video, at) -> EventRow(0, video.id, at, null, Reaction.NONE) },
    )

    suspend fun importLikes(likes: List<Pair<Video, Instant>>) {
        saveDetails(likes.map { it.first })
        dao.importEvents(
            emptyList(), likes.map { (video, at) -> EventRow(0, video.id, at, null, Reaction.LIKED) },
        )
    }

    /** IDs of watched YouTube videos with an unknown length and no tags, most recent first. */
    suspend fun watchedWithoutDetails(): List<String> = dao.watchedWithoutDetails("yt:", 1_000)

    suspend fun saveDetails(videos: List<Video>) =
        dao.saveVideos(videos.map { it.toRow() }, datesAreExact = true)

    suspend fun saveVideos(videos: List<Video>) =
        dao.saveVideos(videos.map { it.toRow() }, datesAreExact = false)

    /** Remembers suggestions as material for the feeds. */
    suspend fun saveDiscoveries(videos: List<Video>) = dao.saveVideos(
        videos.map { it.toRow(discoveredAt = Instant.now()) }, datesAreExact = false,
    )

    /** Fetches new uploads for subscriptions that are due. Returns the channels that failed. */
    suspend fun refreshSubscriptions(maxAge: Duration): List<Channel> = coroutineScope {
        val now = Instant.now()
        val limit = Semaphore(PARALLEL_REQUESTS)
        val active = dao.activeChannels(now.minus(Duration.ofDays(21))).toSet()
        dao.subscriptions().first()
            .filter { row ->
                // Many subscriptions are to channels that rarely post, so those can wait.
                val age = if (row.id in active) maxAge else maxOf(maxAge, QUIET_CHANNEL_AGE)
                row.checkedAt?.let { it < now.minus(age) } ?: true
            }
            .map { row ->
                async {
                    limit.withPermit {
                        try {
                            val source = sources[sourceOf(row.id)] ?: return@withPermit null
                            val uploads = source.recentUploads(row.id)
                            dao.saveVideos(uploads.map { it.toRow() }, datesAreExact = true)
                            dao.markChecked(row.id, now)
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            row.toChannel()
                        }
                    }
                }
            }.awaitAll().filterNotNull()
    }

    suspend fun startWatching(video: Video): Long {
        dao.saveVideos(listOf(video.toRow()), datesAreExact = false)
        return dao.addEvent(EventRow(0, video.id, Instant.now(), 0, Reaction.NONE))
    }

    suspend fun setWatched(eventId: Long, seconds: Long) = dao.setWatched(eventId, seconds)

    suspend fun react(video: Video, reaction: Reaction) {
        dao.saveVideos(listOf(video.toRow()), datesAreExact = false)
        dao.addEvent(EventRow(0, video.id, Instant.now(), null, reaction))
    }

    suspend fun setLiked(video: Video, liked: Boolean) =
        if (liked) react(video, Reaction.LIKED) else dao.deleteReaction(video.id, Reaction.LIKED)

    /** Null [positionMs] means that the video is finished. */
    suspend fun savePosition(videoId: String, positionMs: Long?) =
        if (positionMs == null) {
            dao.deletePosition(videoId)
        } else {
            dao.savePosition(PositionRow(videoId, positionMs, Instant.now()))
        }

    suspend fun position(videoId: String): Long? = dao.position(videoId)

    suspend fun addImpressions(videos: List<Video>) {
        val now = Instant.now()
        dao.addImpressions(videos.map { ImpressionRow(0, it.id, it.channelId, now) })
    }

    suspend fun removeFromHistory(videoId: String) {
        dao.deleteEvents(videoId)
        dao.deletePosition(videoId)
    }

    suspend fun clearHistory() {
        dao.deleteAllEvents()
        dao.deleteAllImpressions()
        dao.deleteAllPositions()
    }

    /** Videos the feeds can choose from. */
    suspend fun candidates(): List<Video> {
        val now = Instant.now()
        return dao.candidates(now.minus(Duration.ofDays(45)), now.minus(Duration.ofDays(14)))
            .map(VideoRow::toVideo)
    }

    suspend fun userState(): UserState = UserState(
        subscriptions = subscriptions.first().map { it.id }.toSet(),
        blockedChannels = dao.blockedChannels().toSet(),
        history = history.first(),
        impressions = dao.impressions(Instant.now().minus(IMPRESSION_MEMORY))
            .map { Impression(it.videoId, it.channelId, it.at) },
    )

    suspend fun prune() {
        dao.pruneImpressions(Instant.now().minus(IMPRESSION_MEMORY))
        dao.pruneVideos(Instant.now().minus(Duration.ofDays(60)))
    }

    private fun EventWithVideo.toWatchEvent() =
        WatchEvent(video.toVideo(), event.at, event.watchedSeconds, event.reaction)

    private fun Video.toRow(discoveredAt: Instant? = null) = VideoRow(
        id, channelId, channelName, title, publishedAt, durationSeconds, tags, category,
        viewCount, isLive, isShort, thumbnailUrl, Instant.now(), discoveredAt,
    )

    private companion object {
        const val HISTORY_LIMIT = 3_000
        const val PARALLEL_REQUESTS = 8
        val QUIET_CHANNEL_AGE: Duration = Duration.ofHours(3)
        val IMPRESSION_MEMORY: Duration = Duration.ofDays(30)
    }
}
