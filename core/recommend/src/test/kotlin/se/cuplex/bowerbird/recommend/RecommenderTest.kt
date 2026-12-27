package se.cuplex.bowerbird.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import se.cuplex.bowerbird.model.Impression
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random

class RecommenderTest {
    private val now = Instant.parse("2026-12-26T18:00:00Z")
    private val recommender = Recommender(zone = ZoneOffset.UTC)

    private fun hoursAgo(hours: Number): Instant =
        now.minusSeconds((hours.toDouble() * 3600).toLong())

    private fun video(
        id: String,
        channel: String,
        title: String = "upload $id",
        hours: Number = 5,
        duration: Long? = 600,
        views: Long? = null,
        short: Boolean = false,
    ) = Video(id, channel, channel, title, hoursAgo(hours), duration, viewCount = views,
        isShort = short)

    private fun watched(video: Video, fraction: Double, daysAgo: Number = 1) = WatchEvent(
        video, hoursAgo(daysAgo.toDouble() * 24),
        ((video.durationSeconds ?: 600) * fraction).toLong(),
    )

    private fun assertChannelRules(feed: List<Recommendation>) {
        val channels = feed.map { it.video.channelId }
        channels.zipWithNext().forEach { (a, b) -> assertTrue("$a twice in a row", a != b) }
        channels.windowed(Recommender.WINDOW, partialWindows = true).forEach { window ->
            window.groupingBy { it }.eachCount().forEach { (channel, count) ->
                assertTrue("$channel $count times in $window", count <= Recommender.MAX_IN_WINDOW)
            }
        }
    }

    /** One channel posts 30 videos a day and is also the user's favorite. */
    private val flood = (1..30).map { video("flood-$it", "flood", hours = it * 0.8) }
    private val normal = (1..50).map { video("normal-$it", "channel-$it", hours = 10 + it) }
    private val floodFan = UserState(
        subscriptions = normal.map { it.channelId }.toSet() + "flood",
        history = (1..20).map { watched(video("old-$it", "flood", hours = 100), 1.0, 2) },
    )

    @Test
    fun `a prolific favorite channel does not flood the feed`() {
        val feed = recommender.forYou(flood + normal, floodFan, now)
        assertEquals(30, feed.size)
        assertChannelRules(feed)
        val fromFlood = feed.filter { it.video.channelId == "flood" }
        assertTrue("the favorite should still appear", fromFlood.isNotEmpty())
        assertTrue(fromFlood.size <= 3)
        assertEquals(29, fromFlood.first().moreFromChannel)
    }

    @Test
    fun `refreshing does not get around the daily channel budget`() {
        var user = floodFan
        repeat(8) {
            val feed = recommender.forYou(flood + normal, user, now)
            assertChannelRules(feed)
            user = user.copy(
                impressions = user.impressions +
                    feed.map { Impression(it.video.id, it.video.channelId, now) },
            )
        }
        val shown = user.impressions.filter { it.channelId == "flood" }
            .distinctBy { it.videoId }.size
        val highestBudget = Recommender.BASE_DAILY_BUDGET + Recommender.EXTRA_DAILY_BUDGET
        assertTrue("$shown flood videos in one day", shown in 1..highestBudget)
    }

    @Test
    fun `a favorite far ahead of everything else still gets two of ten places`() {
        val stale = (1..20).map { video("stale-$it", "stale-$it", hours = 2_000) }
        val feed = recommender.forYou(flood + stale, floodFan, now, 20)
        assertChannelRules(feed)
        assertEquals(2, feed.take(10).count { it.video.channelId == "flood" })
    }

    @Test
    fun `new uploads do not reset the daily channel budget`() {
        val shownEarlier = (1..6).map { Impression("flood-earlier-$it", "flood", hoursAgo(3)) }
        val today = recommender.forYou(
            flood + normal, floodFan.copy(impressions = shownEarlier), now,
        )
        assertEquals(0, today.count { it.video.channelId == "flood" })
        val tomorrow = recommender.forYou(
            flood + normal, floodFan.copy(impressions = shownEarlier), now.plusSeconds(86_400),
        )
        assertTrue(tomorrow.any { it.video.channelId == "flood" })
    }

    @Test
    fun `refreshing shows new videos first but never empties a small feed`() {
        val few = (1..4).flatMap { c -> (1..5).map { video("v-$c-$it", "c-$c", hours = it) } }
        var user = UserState((1..4).map { "c-$it" }.toSet())
        val first = recommender.forYou(few, user, now, 4)
        user = user.copy(
            impressions = first.map { Impression(it.video.id, it.video.channelId, now) },
        )
        val second = recommender.forYou(few, user, now, 4)
        assertTrue(second.none { new -> first.any { it.video.id == new.video.id } })
        repeat(6) {
            val feed = recommender.forYou(few, user, now, 4)
            assertEquals(4, feed.size)
            user = user.copy(
                impressions = user.impressions +
                    feed.map { Impression(it.video.id, it.video.channelId, now) },
            )
        }
    }

    @Test
    fun `the feed gets shorter rather than breaking the channel rules`() {
        val feed = recommender.forYou(
            flood + video("other", "other"), UserState(setOf("flood", "other")), now,
        )
        assertChannelRules(feed)
        assertTrue(feed.size <= 3)
    }

    @Test
    fun `new to you excludes subscribed, blocked and familiar channels`() {
        val familiar = (1..3).map { watched(video("f-$it", "familiar"), 1.0) }
        val user = UserState(setOf("subscribed"), setOf("blocked"), familiar)
        val candidates = listOf("subscribed", "blocked", "familiar", "fresh")
            .flatMap { channel -> (1..3).map { video("$channel-new-$it", channel) } }
        val feed = recommender.newToYou(candidates, user, now, random = Random(1))
        assertEquals(setOf("fresh"), feed.map { it.video.channelId }.toSet())
    }

    @Test
    fun `new to you matches interests but leaves room to explore`() {
        val history = (1..10).map {
            watched(video("h-$it", "c-$it", "woodworking joinery bench $it"), 1.0)
        }
        val wood = (1..30).map { video("wood-$it", "wood-$it", "woodworking bench project $it") }
        val other = (1..30).map { video("other-$it", "other-$it", "celebrity gossip update $it") }
        val feed = recommender.newToYou(
            wood + other, UserState(history = history), now, 20, Random(1),
        )
        val matches = feed.filterNot { it.isExploration }
        println("New to you: ${matches.count { "wood" in it.video.id }} of ${matches.size} match")
        assertEquals(20, feed.size)
        assertEquals(3, feed.count { it.isExploration })
        assertTrue(feed.filterNot { it.isExploration }.all { "wood" in it.video.id })
        assertTrue(feed.filter { it.isExploration }.any { "other" in it.video.id })
    }

    @Test
    fun `new to you can sort a long list of unknown topics`() {
        // Java checks whether a sort order contradicts itself, but only notices in long lists.
        val videos = (1..600).map { video("v-$it", "c-$it") }
        repeat(20) { round ->
            assertEquals(30, recommender.newToYou(videos, UserState(), now, 30, Random(round)).size)
        }
    }

    @Test
    fun `for you keeps the discovery share`() {
        val subscribed = (1..40).map { video("s-$it", "s-$it") }
        val discovery = (1..40).map { video("d-$it", "d-$it") }
        val user = UserState(subscribed.map { it.channelId }.toSet())
        val feed = recommender.forYou(subscribed + discovery, user, now, 20)
        assertEquals(4, feed.count { it.video.id.startsWith("d-") })
    }

    @Test
    fun `for you has only subscriptions when the discovery share is zero`() {
        val subscribed = (1..5).map { video("s-$it", "s-$it") }
        val discovery = (1..40).map { video("d-$it", "d-$it") }
        val none = Recommender(settings = FeedSettings(discoveryShare = 0.0), zone = ZoneOffset.UTC)
        val user = UserState(subscribed.map { it.channelId }.toSet())
        assertEquals(5, none.forYou(subscribed + discovery, user, now, 20).size)
        // Someone without subscriptions would otherwise see nothing.
        assertEquals(20, none.forYou(discovery, UserState(), now, 20).size)
    }

    /** Chess videos in the top 10 for a cooking fan who just watched [count] chess videos. */
    private fun chessAfter(count: Int): Int {
        val cooking = (1..20).map { video("cook-$it", "cook-$it", "pasta cooking recipe $it") }
        val chess = (1..20).map { video("chess-$it", "chess-$it", "chess opening strategy $it") }
        val history = (1..30).map {
            watched(video("hc-$it", "hc-$it", "pasta cooking recipe old $it"), 1.0, 10 + it)
        } + (1..count).map {
            watched(video("hx-$it", "hx-$it", "chess opening strategy old $it"), 1.0, it * 0.4)
        }
        val all = cooking + chess
        val user = UserState(all.map { it.channelId }.toSet(), history = history)
        return recommender.forYou(all, user, now, 10)
            .count { it.video.id.startsWith("chess") }
    }

    @Test
    fun `the feed follows a change of interest gradually`() {
        val shares = listOf(0, 1, 3, 6, 12).associateWith(::chessAfter)
        println("Chess videos in the top 10, by number watched: $shares")
        assertTrue("one odd video took over", shares.getValue(1) <= 3)
        assertTrue("too slow to follow", shares.getValue(6) >= 4)
        assertTrue("the old interest vanished", shares.getValue(6) <= 8)
    }

    @Test
    fun `videos that keep being ignored make room for others`() {
        val ignored = (1..10).map { video("ignored-$it", "i-$it", hours = 5) }
        val fresh = (1..10).map { video("other-$it", "o-$it", hours = 9) }
        val user = UserState(
            (ignored + fresh).map { it.channelId }.toSet(),
            impressions = (1..4).flatMap { day ->
                ignored.map { Impression(it.id, it.channelId, hoursAgo(day * 24)) }
            },
        )
        val feed = recommender.forYou(ignored + fresh, user, now, 10)
        assertTrue(feed.all { it.video.id.startsWith("other") })
    }

    @Test
    fun `abandoned videos count against their channel and topic`() {
        val clickbait = (1..6).map { watched(video("b-$it", "bait", "shocking reveal"), 0.03) }
        val feed = recommender.forYou(
            listOf(
                video("bait-new", "bait", "shocking reveal again"),
                video("neutral", "neutral", "quiet garden walk"),
            ),
            UserState(setOf("bait", "neutral"), history = clickbait), now,
        )
        assertEquals("neutral", feed.first().video.id)
    }

    @Test
    fun `less from this channel removes it for a while`() {
        val reaction = WatchEvent(
            video("x-1", "x"), hoursAgo(24), reaction = Reaction.LESS_FROM_CHANNEL,
        )
        val candidates = listOf(video("x-2", "x"), video("y-1", "y"))
        fun channels(at: Instant) = recommender.forYou(
            candidates, UserState(setOf("x", "y"), history = listOf(reaction)), at,
        ).map { it.video.channelId }.toSet()
        assertEquals(setOf("y"), channels(now))
        assertEquals(setOf("x", "y"), channels(now.plus(Duration.ofDays(31))))
    }

    @Test
    fun `watched videos and shorts are left out`() {
        val seen = video("seen", "a")
        val feed = recommender.forYou(
            listOf(seen, video("short", "b", short = true), video("ok", "c")),
            UserState(setOf("a", "b", "c"), history = listOf(watched(seen, 1.0))), now,
        )
        assertEquals(listOf("ok"), feed.map { it.video.id })
    }

    @Test
    fun `a week-old video stays fresh for a rare poster but not for a daily one`() {
        val rare = listOf(video("rare", "rare", hours = 168), video("r0", "rare", hours = 1200))
        val daily = (7..20).map { video("daily-$it", "daily", hours = it * 24) }
        val feed = recommender.forYou(rare + daily, UserState(setOf("rare", "daily")), now)
        assertEquals("rare", feed.first().video.id)
    }

    @Test
    fun `seeding uses the last 30 days only`() {
        val imported = listOf(5, 29, 31, 400).map {
            WatchEvent(video("i-$it", "c"), hoursAgo(it * 24))
        }
        assertEquals(
            listOf("i-5", "i-29"),
            Recommender.seedHistory(imported, now).map { it.video.id },
        )
    }

    @Test
    fun `learning moves weights toward behavior without running away`() {
        fun features(freshness: Double, popularity: Double) = Feature.entries.associateWith {
            when (it) {
                Feature.FRESHNESS -> freshness
                Feature.POPULARITY -> popularity
                else -> 0.3
            }
        }
        // This user enjoys popular videos and leaves new ones.
        val session = (0 until 20).map {
            if (it % 2 == 0) Outcome(features(0.1, 0.9), 1.0, it)
            else Outcome(features(0.9, 0.1), 0.05, it)
        }
        var ranker = Ranker()
        repeat(200) { ranker = ranker.trainedOn(session) }
        assertTrue(ranker.weights.getValue(Feature.POPULARITY) > 1.0)
        assertTrue(ranker.weights.getValue(Feature.FRESHNESS) < 1.0)
        assertTrue(ranker.weights.values.all { it in -10.0..10.0 })
    }
}
