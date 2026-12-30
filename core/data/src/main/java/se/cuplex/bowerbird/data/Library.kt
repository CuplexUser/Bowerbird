package se.cuplex.bowerbird.data

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Impression
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.recommend.Recommendation
import se.cuplex.bowerbird.recommend.Shown
import se.cuplex.bowerbird.recommend.UserState
import se.cuplex.bowerbird.recommend.outcomes
import se.cuplex.bowerbird.recommend.pickSeeds
import se.cuplex.bowerbird.source.VideoSource
import java.time.Duration
import java.time.Instant

/** Everything the app remembers. It is all stored on the phone. */
class Library(
    context: Context,
    private val sources: Map<String, VideoSource>,
    /** Whether the user wants to see a source. What is stored stays when it is turned off. */
    private val isOn: (sourceId: String) -> Boolean,
    /** Full details by video ID, as far as they can be looked up cheaply. */
    private val lookUp: suspend (ids: List<String>) -> List<Video>,
) {
    private val dao = BowerbirdDatabase.open(context.applicationContext).dao()
    private val stored = context.getSharedPreferences("library", Context.MODE_PRIVATE)

    /** Both feeds refresh at the same time, and the second one can use what the first got. */
    private val refreshing = Mutex()

    val subscriptions: Flow<List<Channel>> =
        dao.subscriptions().map { rows -> rows.map(ChannelRow::toChannel) }

    /** The subscriptions with what they can be sorted by. */
    fun subscriptionDetails(): Flow<List<Subscription>> =
        dao.subscriptionDetails(Instant.now().minus(Duration.ofDays(90))).map { rows ->
            rows.filter { isOn(sourceOf(it.channel.id)) }.map {
                Subscription(
                    it.channel.toChannel(), it.newestAt, it.watched, it.lastWatchedAt,
                )
            }
        }.distinctUntilChanged()

    /** All uploads from subscriptions, newest first, with no ranking. */
    fun subscriptionVideos(): Flow<List<Video>> =
        dao.subscriptionVideos(Instant.now().minus(Duration.ofDays(60)), 400)
            .map { rows ->
                val now = Instant.now()
                rows.map(VideoRow::toVideo) // Without planned ones.
                    .filter { it.publishedAt!! <= now && isOn(sourceOf(it.id)) }
            }

    /** Streams from subscriptions that are live now, as far as is known. */
    fun liveSubscriptions(): Flow<List<Video>> =
        dao.liveSubscriptions(Instant.now().minus(Duration.ofHours(3)))
            .map { rows -> rows.map(VideoRow::toVideo).filter { isOn(sourceOf(it.id)) } }

    val blocked: Flow<Set<String>> = dao.blocked().map { it.toSet() }

    val history: Flow<List<WatchEvent>> = dao.events(HISTORY_LIMIT)
        .map { rows -> rows.map { it.toWatchEvent() } }

    /** Resume positions in milliseconds, by video ID. */
    val positions: Flow<Map<String, Long>> =
        dao.positions().map { rows -> rows.associate { it.videoId to it.positionMs } }

    /** What is known about a channel, if the user subscribed to it or blocked it. */
    suspend fun channel(id: String): Channel? = dao.channel(id)?.toChannel()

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

    /** Likes from before the history was cleared stay away. */
    suspend fun importLikes(likes: List<Pair<Video, Instant>>) {
        val cleared = Instant.ofEpochMilli(stored.getLong(CLEARED_AT, 0))
        val wanted = likes.filter { (_, at) -> at > cleared }
        saveDetails(wanted.map { it.first })
        dao.importLikes(
            wanted.map { (video, at) -> EventRow(0, video.id, at, null, Reaction.LIKED) },
        )
    }

    private suspend fun saveDetails(videos: List<Video>) =
        dao.saveVideos(videos.map { it.toRow() }, datesAreExact = true)

    /** Looks up topics and lengths, which say much more about a video than its title. */
    suspend fun addDetails() {
        val since = Instant.now().minus(DETAILS_AGE)
        val ids = sources.keys.flatMap { dao.withoutDetails("$it:", since, 2_000) }
        if (ids.isEmpty()) return
        try {
            saveDetails(lookUp(ids))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The feeds also work without, and the next refresh tries again.
        }
    }

    /**
     * Finds videos from new channels, through what goes with videos the user enjoyed. Does
     * nothing when that was done recently, unless there is little to show.
     */
    suspend fun discover() = refreshing.withLock {
        val now = Instant.now()
        val used = dao.seeds()
        val subscribed = dao.subscriptions().first().map { it.id }.toSet()
        val stock = candidates().count { it.channelId !in subscribed && !it.isShort }
        val last = used.maxOfOrNull { it.at }
        val pause = if (stock < FULL_STOCK) Duration.ofMinutes(20) else Duration.ofHours(5)
        if (last != null && last > now.minus(pause)) return@withLock
        val seeds = pickSeeds(
            history.first().filter { isOn(sourceOf(it.video.id)) },
            used.map { it.videoId }.toSet(), now,
            count = if (stock < FULL_STOCK) 16 else 6,
        )
        val limit = Semaphore(PARALLEL_REQUESTS / 2)
        coroutineScope {
            seeds.map { seed ->
                async {
                    limit.withPermit {
                        try {
                            val source = sources[sourceOf(seed.id)] ?: return@withPermit
                            // One video can't take over the suggestions.
                            val found = source.related(seed.id)
                                .filter {
                                    it.channelId !in subscribed && !it.isShort && !it.isLive
                                }
                                .take(PER_SEED).map { it.copy(foundThrough = seed.title) }
                            saveDiscoveries(found)
                            dao.saveSeeds(listOf(SeedRow(seed.id, now)))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Another seed, or the next round, will do.
                        }
                    }
                }
            }.awaitAll()
        }
    }

    suspend fun saveVideos(videos: List<Video>) =
        dao.saveVideos(videos.map { it.toRow() }, datesAreExact = false)

    /** Remembers suggestions as material for the feeds. */
    suspend fun saveDiscoveries(videos: List<Video>) = dao.saveVideos(
        videos.map { it.toRow(discoveredAt = Instant.now()) }, datesAreExact = false,
    )

    /** Fetches new uploads for subscriptions that are due. Returns the channels that failed. */
    suspend fun refreshSubscriptions(maxAge: Duration): List<Channel> = refreshing.withLock {
        val failed = fetchUploads(maxAge)
        addDetails()
        failed
    }

    private suspend fun fetchUploads(maxAge: Duration): List<Channel> = coroutineScope {
        val now = Instant.now()
        val limit = Semaphore(PARALLEL_REQUESTS)
        val active = dao.activeChannels(now.minus(Duration.ofDays(21))).toSet()
        dao.subscriptions().first()
            .filter { isOn(sourceOf(it.id)) }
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

    /**
     * Remembers recommendations that were on screen. [learn] is false while the history is
     * paused, because everything would look skipped.
     */
    suspend fun addImpressions(items: List<IndexedValue<Recommendation>>, learn: Boolean) {
        val now = Instant.now()
        dao.addImpressions(
            items.map { (position, item) ->
                ImpressionRow(
                    0, item.video.id, item.video.channelId, now, position,
                    item.features.takeIf { learn },
                )
            },
        )
    }

    /** The channels that the user collected in the Nest, in their own order. */
    fun nest(): Flow<List<Channel>> = dao.nest().map { rows ->
        rows.filter { isOn(sourceOf(it.id)) }.map(NestRow::toChannel)
    }.distinctUntilChanged()

    /** Doesn't change whether the user is subscribed. */
    suspend fun setInNest(channel: Channel, on: Boolean) {
        if (!on) return dao.removeFromNest(channel.id)
        val known = dao.channel(channel.id)
        dao.addToNest(
            channel.copy(
                avatarUrl = channel.avatarUrl ?: known?.avatarUrl,
                subscriberCount = channel.subscriberCount ?: known?.subscriberCount,
            ),
        )
        // Next to a video there is only the name of its channel.
        if (channel.avatarUrl != null || known?.avatarUrl != null) return
        try {
            sources[sourceOf(channel.id)]?.let { dao.updateInNest(it.channel(channel.id).channel) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The picture comes when the channel is opened.
        }
    }

    suspend fun orderNest(ids: List<String>) = dao.orderNest(ids)

    /** Channels whose pages were opened, the latest first. */
    fun openedChannels(): Flow<List<Channel>> = dao.openedChannels().map { rows ->
        rows.filter { isOn(sourceOf(it.id)) }.map(OpenedChannelRow::toChannel)
    }.distinctUntilChanged()

    /** Takes over what a channel's page says about it. [remember] is false while history is paused. */
    suspend fun channelOpened(channel: Channel, remember: Boolean) {
        dao.updateInNest(channel)
        if (!remember) return
        dao.addOpenedChannel(
            OpenedChannelRow(
                channel.id, channel.name, channel.avatarUrl, channel.subscriberCount, Instant.now(),
            ),
            OPENED_CHANNELS,
        )
    }

    val playlists: Flow<List<Playlist>> = dao.playlists()

    fun playlistVideos(id: Long): Flow<List<Video>> =
        dao.playlistVideos(id).map { rows -> rows.map(VideoRow::toVideo) }

    /** The playlists that a video is in. */
    fun playlistsWith(videoId: String): Flow<Set<Long>> =
        dao.playlistsWith(videoId).map { it.toSet() }

    suspend fun createPlaylist(name: String): Long =
        dao.addPlaylist(PlaylistRow(name = name, createdAt = Instant.now()))

    suspend fun renamePlaylist(id: Long, name: String) = dao.renamePlaylist(id, name)

    suspend fun deletePlaylist(id: Long) = dao.deletePlaylist(id)

    suspend fun setInPlaylist(id: Long, video: Video, on: Boolean) {
        if (!on) return dao.removeFromPlaylist(id, video.id)
        saveVideos(listOf(video))
        dao.addToPlaylist(id, listOf(video.id))
    }

    /** Puts the videos of a playlist in the order of [videoIds]. */
    suspend fun orderPlaylist(id: Long, videoIds: List<String>) = dao.orderPlaylist(id, videoIds)

    /** Playlists that were imported before only get what is new. Returns how many are new. */
    suspend fun importPlaylists(playlists: List<ForeignPlaylist>): Int {
        saveDetails(playlists.flatMap { it.videos })
        return dao.importPlaylists(playlists)
    }

    /** What was searched for, the latest first. */
    fun searches(kind: SearchKind): Flow<List<String>> = dao.searches(kind)

    suspend fun addSearch(kind: SearchKind, text: String) =
        dao.addSearch(SearchRow(kind, text, Instant.now()), SEARCHES)

    suspend fun removeSearch(kind: SearchKind, text: String) = dao.deleteSearch(kind, text)

    suspend fun clearSearches(kind: SearchKind) = dao.deleteSearches(kind)

    /** Videos that are saved on the phone or are going to be, the latest first. */
    val downloads: Flow<List<Download>> =
        dao.downloads().map { rows -> rows.map { it.toDownload() } }.distinctUntilChanged()

    suspend fun download(videoId: String): Download? = dao.download(videoId)?.toDownload()

    /** The one that has waited the longest. */
    suspend fun nextDownload(): Download? = dao.nextDownload()?.toDownload()

    /** Whether a video still is among the downloads. */
    fun isDownload(videoId: String): Flow<Boolean> = dao.isDownload(videoId).distinctUntilChanged()

    /**
     * Puts a video at the end of the queue, also when it failed before. Returns false if it is
     * already saved or waiting, so that nothing is downloaded twice.
     */
    suspend fun addDownload(video: Video): Boolean {
        saveVideos(listOf(video))
        return dao.queueDownload(DownloadRow(video.id, Instant.now()))
    }

    /** Returns false if the user has removed it in the meantime. */
    suspend fun finishDownload(video: Video, bytes: Long, description: String): Boolean {
        saveVideos(listOf(video))
        return dao.endDownload(video.id, DownloadState.DONE, bytes, description, null) > 0
    }

    suspend fun failDownload(videoId: String, error: String) {
        dao.endDownload(videoId, DownloadState.FAILED, null, null, error)
    }

    suspend fun removeDownload(videoId: String) = dao.deleteDownload(videoId)

    suspend fun removeFromHistory(videoId: String) {
        dao.deleteEvents(videoId)
        dao.deletePosition(videoId)
        dao.forgetOutcome(videoId)
        dao.deleteDiscoveries(videoId)
    }

    private val _historyCleared = MutableSharedFlow<Unit>()

    /** Tells the feeds that what they show is based on history that is gone. */
    val historyCleared: SharedFlow<Unit> = _historyCleared.asSharedFlow()

    suspend fun clearHistory() {
        dao.deleteAllEvents()
        dao.deleteAllImpressions()
        dao.deleteAllPositions()
        dao.deleteAllSeeds()
        dao.deleteAllDiscoveries()
        dao.deleteOpenedChannels()
        stored.edit().putLong(CLEARED_AT, Instant.now().toEpochMilli()).apply()
        _historyCleared.emit(Unit)
    }

    /** Everything that can't be fetched again. */
    suspend fun backup(): JSONObject {
        val events = dao.allEvents()
        val positions = dao.positions().first()
        val items = dao.allPlaylistItems()
        val needed = events.map { it.videoId } + positions.map { it.videoId } +
            items.map { it.videoId }
        val videos = needed.distinct().chunked(500).flatMap { dao.videosById(it) }
        return Backup(
            dao.allChannels(), videos, events, positions,
            dao.impressions(Instant.now().minus(IMPRESSION_MEMORY)), dao.allPlaylists(), items,
            dao.allSearches(), dao.nestRows(),
        ).toJson()
    }

    /** Replaces everything with a backup. Changes nothing if [saved] can't be read. */
    suspend fun restore(saved: JSONObject) {
        dao.restore(Backup.read(saved))
        _historyCleared.emit(Unit)
    }

    /** Videos the feeds can choose from. */
    suspend fun candidates(): List<Video> {
        val now = Instant.now()
        return dao.candidates(now.minus(Duration.ofDays(45)), now.minus(Duration.ofDays(14)))
            .map(VideoRow::toVideo).filter { isOn(sourceOf(it.id)) }
    }

    suspend fun userState(): UserState {
        val now = Instant.now()
        val history = history.first()
        val impressions = dao.impressions(now.minus(IMPRESSION_MEMORY))
        val shown = impressions.mapNotNull { row ->
            row.features?.let { Shown(row.videoId, row.at, row.position ?: 0, it) }
        }
        return UserState(
            subscriptions = subscriptions.first().map { it.id }.toSet(),
            blockedChannels = dao.blockedChannels().toSet(),
            history = history,
            impressions = impressions.map { Impression(it.videoId, it.channelId, it.at) },
            outcomes = outcomes(shown, history, now),
        )
    }

    suspend fun prune() {
        dao.pruneImpressions(Instant.now().minus(IMPRESSION_MEMORY))
        dao.pruneSeeds(Instant.now().minus(Duration.ofDays(30)))
        dao.pruneVideos(Instant.now().minus(Duration.ofDays(60)))
    }

    private fun DownloadWithVideo.toDownload() = Download(
        video.toVideo(), download.state, download.bytes, download.description.orEmpty(),
        download.error,
    )

    private fun EventWithVideo.toWatchEvent() =
        WatchEvent(video.toVideo(), event.at, event.watchedSeconds, event.reaction)

    private fun Video.toRow(discoveredAt: Instant? = null) = VideoRow(
        id, channelId, channelName, title, publishedAt, durationSeconds, tags, category,
        viewCount, isLive, isShort, thumbnailUrl, Instant.now(), discoveredAt, foundThrough,
    )

    private companion object {
        const val HISTORY_LIMIT = 3_000
        const val PARALLEL_REQUESTS = 8

        /** How many searches of each kind are remembered. */
        const val SEARCHES = 30
        const val OPENED_CHANNELS = 20
        val QUIET_CHANNEL_AGE: Duration = Duration.ofHours(3)
        const val CLEARED_AT = "clearedAt"
        const val PER_SEED = 12

        /** Enough videos from new channels to choose well from. */
        const val FULL_STOCK = 150
        val DETAILS_AGE: Duration = Duration.ofDays(14)
        val IMPRESSION_MEMORY: Duration = Duration.ofDays(30)
    }
}
