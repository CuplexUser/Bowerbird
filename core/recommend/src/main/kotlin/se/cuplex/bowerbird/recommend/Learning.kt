package se.cuplex.bowerbird.recommend

import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import java.time.Duration
import java.time.Instant
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random

/** A video in a feed, with what the ranking knew about it at that time. */
data class Shown(val videoId: String, val at: Instant, val position: Int, val features: Features)

/**
 * What became of the videos in the feeds, oldest first. A video that was shown several times on
 * one day counts once, and the newest ones are left out because the user may still pick them.
 */
fun outcomes(shown: List<Shown>, history: List<WatchEvent>, now: Instant): List<Outcome> {
    val events = history.groupBy { it.video.id }
    return shown.sortedBy { it.at }.distinctBy { it.videoId to it.at.epochSecond / 86_400 }
        .mapNotNull { item ->
            val answers = events[item.videoId].orEmpty()
                .filter { it.at >= item.at && it.at < item.at.plus(ANSWER_TIME) }
            if (answers.isEmpty() && item.at > now.minus(STILL_LOOKING)) return@mapNotNull null
            // Saying something about a video is clearer than how long it was watched.
            val answer = answers.lastOrNull { it.reaction != Reaction.NONE }
                ?: answers.maxByOrNull { it.satisfaction().score }
            Outcome(item.features, answer?.satisfaction()?.score, item.position)
        }
}

/**
 * Picks enjoyed videos to look for similar ones with. Recent favorites are likely, but not
 * certain, so that the suggestions keep changing. Each channel is used once.
 */
fun pickSeeds(
    history: List<WatchEvent>,
    used: Set<String>,
    now: Instant,
    count: Int,
    random: Random = Random.Default,
): List<Video> = history
    .filter { it.video.id !in used && it.at <= now }
    .mapNotNull { event ->
        val (score, confidence) = event.satisfaction()
        if (score < 0.6) return@mapNotNull null
        val age = Duration.between(event.at, now).toMinutes().toDouble()
        val weight = score * confidence * 0.5.pow(age / SEED_HALF_LIFE.toMinutes())
        // The largest of these keys are a random sample in proportion to the weights.
        event.video to ln(random.nextDouble().coerceAtLeast(1e-12)) / weight.coerceAtLeast(1e-9)
    }
    .sortedByDescending { it.second }.map { it.first }
    .distinctBy { it.channelId }.take(count)

private val ANSWER_TIME: Duration = Duration.ofHours(24)
private val STILL_LOOKING: Duration = Duration.ofMinutes(30)
private val SEED_HALF_LIFE: Duration = Duration.ofDays(14)
