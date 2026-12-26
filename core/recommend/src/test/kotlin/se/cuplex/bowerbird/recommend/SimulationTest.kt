package se.cuplex.bowerbird.recommend

import org.junit.Assert.assertTrue
import org.junit.Test
import se.cuplex.bowerbird.model.Impression
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Simulated people use the feed for 30 days. This shows whether the engine beats a plain
 * chronological feed in a world with known tastes. It cannot show how well it fits a real person.
 */
class SimulationTest {
    private val topics = listOf(
        "chess opening endgame tactics", "pasta baking recipe kitchen", "guitar chords song lesson",
        "rocket launch orbit engine", "woodworking joinery bench plane", "football match goals league",
        "retro computer repair chip", "hiking mountain trail camping", "election politics debate news",
        "minecraft redstone survival build",
    ).map { it.split(" ") }
    private val start = Instant.parse("2026-11-01T18:00:00Z")

    private class Channel(val id: String, val topic: Int, val postsPerDay: Double)

    @Test
    fun `beats a chronological feed for simulated users`() {
        var engine = 0.0
        var chronological = 0.0
        val users = 12
        repeat(users) { seed ->
            engine += simulate(seed, chronological = false)
            chronological += simulate(seed, chronological = true)
        }
        println(
            "Mean enjoyment of the top 10 over days 11 to 30: engine %.3f, chronological %.3f"
                .format(engine / users, chronological / users),
        )
        assertTrue(engine > chronological * 1.2)
    }

    private fun simulate(seed: Int, chronological: Boolean): Double {
        val random = Random(seed)
        val liked = topics.indices.shuffled(random).take(3).toSet()
        val channels = (0 until 60).map {
            // A few channels post many times a day, most post a few times a week.
            Channel("c$it", it % topics.size, if (it < 5) 12.0 else 0.4)
        }
        val quality = channels.associate { it.id to random.nextDouble(0.5, 1.0) }
        val subscriptions = channels.filter { it.topic in liked || random.nextDouble() < 0.4 }
            .map { it.id }.toSet()
        val published = ArrayList<Video>()
        var user = UserState(subscriptions)
        var ranker = Ranker()
        var total = 0.0
        var counted = 0

        for (day in 0 until 30) {
            val now = start.plusSeconds(day * 86_400L)
            for (channel in channels) {
                var expected = channel.postsPerDay
                while (expected > 0) {
                    if (random.nextDouble() < expected) {
                        val words = topics[channel.topic].shuffled(random).take(3)
                        val at = now.minusSeconds(random.nextLong(1, 86_400))
                        published += Video(
                            "v${published.size}", channel.id, channel.id,
                            words.joinToString(" "), at, 600,
                        )
                    }
                    expected -= 1
                }
            }
            val recent = published.filter { it.publishedAt!! > now.minusSeconds(7 * 86_400L) }
            val recommendations = if (chronological) {
                val seen = user.history.map { it.video.id }.toSet()
                recent.filter { it.channelId in subscriptions && it.id !in seen }
                    .sortedByDescending { it.publishedAt!! }.take(10).map { it to null }
            } else {
                Recommender(ranker, zone = ZoneOffset.UTC).forYou(recent, user, now, 10)
                    .map { it.video to it.features }
            }
            val outcomes = ArrayList<Outcome>()
            val events = ArrayList<WatchEvent>()
            recommendations.forEachIndexed { position, (video, features) ->
                val channel = channels.first { it.id == video.channelId }
                val enjoyment =
                    if (channel.topic in liked) quality.getValue(channel.id) else 0.08
                if (day >= 10) {
                    total += enjoyment
                    counted++
                }
                val opened = random.nextDouble() < enjoyment
                if (opened) events += WatchEvent(video, now, (enjoyment * 480).toLong())
                features?.let {
                    outcomes += Outcome(it, if (opened) enjoyment else null, position)
                }
            }
            ranker = ranker.trainedOn(outcomes)
            user = user.copy(
                history = user.history + events,
                impressions = user.impressions +
                    recommendations.map { Impression(it.first.id, it.first.channelId, now) },
            )
        }
        return total / counted
    }
}
