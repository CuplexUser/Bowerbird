package se.cuplex.bowerbird.recommend

import se.cuplex.bowerbird.model.Impression
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.EnumMap
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** Everything the engine knows about the user. */
data class UserState(
    val subscriptions: Set<String> = emptySet(),
    val blockedChannels: Set<String> = emptySet(),
    val history: List<WatchEvent> = emptyList(),
    val impressions: List<Impression> = emptyList(),
    /** What the user did with earlier recommendations, oldest first. */
    val outcomes: List<Outcome> = emptyList(),
)

data class FeedSettings(
    /** Share of For you that comes from channels outside the subscriptions. */
    val discoveryShare: Double = 0.2,
    /** Share of New to you spent on topics the engine knows little about. */
    val explorationShare: Double = 0.15,
    val hideShorts: Boolean = true,
)

data class Recommendation(
    val video: Video,
    val score: Double,
    val features: Features,
    /** Largest influences first, for "Why am I seeing this?". */
    val reasons: List<Pair<Feature, Double>>,
    /** True when it was picked to test a new topic. */
    val isExploration: Boolean,
    /** Other unwatched videos from this channel that were held back. */
    val moreFromChannel: Int,
)

class Recommender(
    private val ranker: Ranker = Ranker(),
    private val settings: FeedSettings = FeedSettings(),
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun forYou(
        candidates: List<Video>,
        user: UserState,
        now: Instant,
        limit: Int = 30,
    ): List<Recommendation> {
        val scored = score(candidates, user, now)
        val (subscribed, discovery) = scored.partition { it.video.channelId in user.subscriptions }
        // Without subscriptions there is nothing else to show.
        if (settings.discoveryShare == 0.0 && user.subscriptions.isNotEmpty()) {
            return arrange(subscribed, user, now, limit) { listOf(subscribed) }
        }
        return arrange(scored, user, now, limit) { picked ->
            val found = picked.count { it.video.channelId !in user.subscriptions }
            val wantsDiscovery = found < ((picked.size + 1) * settings.discoveryShare).toInt()
            if (wantsDiscovery) listOf(discovery, subscribed) else listOf(subscribed, discovery)
        }
    }

    fun newToYou(
        candidates: List<Video>,
        user: UserState,
        now: Instant,
        limit: Int = 30,
        random: Random = Random.Default,
    ): List<Recommendation> {
        val watched = user.history.groupingBy { it.video.channelId }.eachCount()
        val scored = score(
            candidates.filter {
                it.channelId !in user.subscriptions &&
                    (watched[it.channelId] ?: 0) <= BARELY_WATCHED
            },
            user, now,
        )
        // Unknown topics rank low by definition, so exploring needs its own order. Topics the
        // user has rejected are not unknown and stay out.
        val exploration = scored
            .filter { it.features.getValue(Feature.DISLIKED_TOPIC) < 0.2 }
            // Each video draws its random part once, or the sort order would contradict itself.
            .map { it to 1 - it.features.getValue(Feature.LONG_TERM_TOPIC) + random.nextDouble() * 0.5 }
            .sortedByDescending { it.second }
            .map { (item) -> item.copy(isExploration = true) }
        return arrange(scored, user, now, limit) { picked ->
            val explored = picked.count { it.isExploration }
            val wantsExploration =
                explored < ((picked.size + 1) * settings.explorationShare).toInt()
            if (wantsExploration) listOf(exploration, scored) else listOf(scored)
        }
    }

    private fun score(
        candidates: List<Video>,
        user: UserState,
        now: Instant,
    ): List<Recommendation> {
        val seen = user.history.mapTo(HashSet()) { it.video.id }
        val muted = user.history
            .filter {
                it.reaction == Reaction.LESS_FROM_CHANNEL &&
                    Duration.between(it.at, now) < MUTE_TIME
            }
            .mapTo(HashSet()) { it.video.channelId }
        val usable = candidates.distinctBy { it.id }.filter {
            it.id !in seen && it.channelId !in user.blockedChannels && it.channelId !in muted &&
                !(settings.hideShorts && it.isShort) &&
                (it.publishedAt?.let { published -> published <= now } ?: true)
        }
        val topics = TopicModel((candidates + user.history.map { it.video }).distinctBy { it.id })
        val profile = TasteProfile(user.history, topics, now, zone)

        val usableByChannel = usable.groupBy { it.channelId }
        return candidates.groupBy { it.channelId }.flatMap { (channelId, uploads) ->
            val unseen = usableByChannel[channelId].orEmpty()
            val halfLife = freshnessHalfLife(uploads)
            val typicalViews = uploads.mapNotNull { it.viewCount }.sorted()
                .let { it.getOrNull(it.size / 2) }
            unseen.map { video ->
                val features = features(video, profile, topics, user, now, halfLife, typicalViews)
                Recommendation(
                    video = video,
                    score = ranker.score(features),
                    features = features,
                    reasons = ranker.contributions(features).toList()
                        .filter { it.second != 0.0 }.sortedByDescending { it.second },
                    isExploration = false,
                    moreFromChannel = 0,
                )
            }.sortedByDescending { it.score }.take(CANDIDATES_PER_CHANNEL)
                .map { it.copy(moreFromChannel = unseen.size - 1) }
        }.sortedByDescending { it.score }
    }

    private fun features(
        video: Video,
        profile: TasteProfile,
        topics: TopicModel,
        user: UserState,
        now: Instant,
        halfLife: Duration,
        typicalViews: Long?,
    ): Features {
        val vector = topics.vector(video)
        val views = video.viewCount
        return EnumMap<Feature, Double>(Feature::class.java).apply {
            put(Feature.CHANNEL_AFFINITY, profile.affinity(video.channelId))
            put(Feature.SUBSCRIBED, if (video.channelId in user.subscriptions) 1.0 else 0.0)
            put(Feature.LONG_TERM_TOPIC, spread(vector similarity profile.longTerm))
            put(Feature.RECENT_TOPIC, spread(vector similarity profile.shortTerm))
            put(Feature.DISLIKED_TOPIC, spread(vector similarity profile.disliked))
            put(
                Feature.FRESHNESS,
                when (val published = video.publishedAt) {
                    // A source that doesn't tell the date gets no credit for being recent.
                    null -> if (video.isLive) 1.0 else UNKNOWN_FRESHNESS
                    else -> if (video.isLive) 1.0 else 0.5.pow(
                        Duration.between(published, now).seconds.toDouble() / halfLife.seconds,
                    )
                },
            )
            put(Feature.LENGTH_FIT, profile.lengthFit(video.durationSeconds))
            put(
                Feature.POPULARITY,
                if (views == null || typicalViews == null || typicalViews == 0L) {
                    0.5
                } else {
                    (views.toDouble() / typicalViews).let { it / (1 + it) }
                },
            )
            put(Feature.LIVE, if (video.isLive) 1.0 else 0.0)
        }
    }

    /**
     * Builds the list one item at a time. [pools] gives the lists to try for the next slot, in
     * order. The channel rules are never relaxed: the feed gets shorter instead.
     */
    private fun arrange(
        scored: List<Recommendation>,
        user: UserState,
        now: Instant,
        limit: Int,
        pools: (List<Recommendation>) -> List<List<Recommendation>>,
    ): List<Recommendation> {
        val topics = TopicModel(scored.map { it.video })
        val today = now.atZone(zone).toLocalDate()
        // Every video shown or picked today counts once against its channel's budget.
        val spent = HashMap<String, MutableSet<String>>()
        val shownToday = HashSet<String>()
        user.impressions.filter { it.at.atZone(zone).toLocalDate() == today }.forEach {
            shownToday += it.videoId
            spent.getOrPut(it.channelId, ::HashSet) += it.videoId
        }
        val daysIgnored = user.impressions.groupBy { it.videoId }.mapValues { (_, shown) ->
            shown.map { it.at.atZone(zone).toLocalDate() }.filter { it != today }.distinct().size
        }
        val picked = ArrayList<Recommendation>()
        val pickedIds = HashSet<String>()
        val perChannel = HashMap<String, Int>()

        fun allowed(item: Recommendation): Boolean {
            val channel = item.video.channelId
            val affinity = item.features.getValue(Feature.CHANNEL_AFFINITY)
            val budget = BASE_DAILY_BUDGET + (affinity * EXTRA_DAILY_BUDGET).roundToInt()
            return item.video.id !in pickedIds &&
                picked.lastOrNull()?.video?.channelId != channel &&
                picked.takeLast(WINDOW - 1).count { it.video.channelId == channel } <
                MAX_IN_WINDOW &&
                (item.video.id in shownToday || (spent[channel]?.size ?: 0) < budget)
        }

        fun adjusted(item: Recommendation): Double {
            val repeats = perChannel[item.video.channelId] ?: 0
            val vector = topics.vector(item.video)
            val crowding = picked.takeLast(TOPIC_WINDOW)
                .sumOf { topics.vector(it.video) similarity vector } / TOPIC_WINDOW
            return item.score * REPEAT_FACTOR.pow(repeats) * (1 - TOPIC_PENALTY * crowding) *
                IGNORED_FACTOR.pow(daysIgnored[item.video.id] ?: 0) *
                // Refreshing should bring something else first, without hiding what was there.
                (if (item.video.id in shownToday) SHOWN_TODAY_FACTOR else 1.0)
        }

        while (picked.size < limit) {
            val next = pools(picked).firstNotNullOfOrNull { pool ->
                val options = pool.filter(::allowed)
                // An exploration pool has its own order, which the score must not override.
                if (options.firstOrNull()?.isExploration == true) {
                    options.first()
                } else {
                    options.maxByOrNull(::adjusted)
                }
            } ?: break
            picked += next
            pickedIds += next.video.id
            perChannel.merge(next.video.channelId, 1, Int::plus)
            spent.getOrPut(next.video.channelId, ::HashSet) += next.video.id
        }
        return picked
    }

    /**
     * A daily news channel is stale after a day, while a monthly essay stays interesting for
     * weeks. The half-life follows how often the channel posts.
     */
    private fun freshnessHalfLife(uploads: List<Video>): Duration {
        val times = uploads.mapNotNull { it.publishedAt }.sorted()
        if (times.size < 2) return Duration.ofDays(5)
        val interval = Duration.between(times.first(), times.last()).dividedBy(times.size - 1L)
        return interval.multipliedBy(2).coerceIn(Duration.ofHours(12), Duration.ofDays(14))
    }

    /** Real similarities are mostly below 0.4. This spreads them over the 0 to 1 range. */
    private fun spread(similarity: Double) = 1 - exp(-4 * similarity)

    companion object {
        const val WINDOW = 10
        const val MAX_IN_WINDOW = 2
        const val BASE_DAILY_BUDGET = 3
        const val EXTRA_DAILY_BUDGET = 3
        private const val CANDIDATES_PER_CHANNEL = 3
        private const val REPEAT_FACTOR = 0.5
        private const val TOPIC_WINDOW = 8
        private const val TOPIC_PENALTY = 0.3
        private const val IGNORED_FACTOR = 0.7
        private const val SHOWN_TODAY_FACTOR = 0.5
        private const val BARELY_WATCHED = 1
        private const val UNKNOWN_FRESHNESS = 0.1
        private val MUTE_TIME: Duration = Duration.ofDays(30)

        /** The part of an imported history used to start the profile. */
        fun seedHistory(
            imported: List<WatchEvent>,
            now: Instant,
            window: Duration = Duration.ofDays(30),
        ): List<WatchEvent> = imported.filter { it.at <= now && it.at >= now.minus(window) }
    }
}
