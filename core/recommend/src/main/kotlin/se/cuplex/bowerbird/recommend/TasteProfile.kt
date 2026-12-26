package se.cuplex.bowerbird.recommend

import se.cuplex.bowerbird.model.WatchEvent
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * What the user likes right now. It is rebuilt from history instead of updated in place, so
 * deleting history really removes its influence.
 */
class TasteProfile(
    history: List<WatchEvent>,
    private val topics: TopicModel,
    private val now: Instant,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    // Each vector's length, from 0 to 1, tells how much evidence is behind it.
    val longTerm: TopicVector
    val shortTerm: TopicVector
    val disliked: TopicVector
    private val affinities: Map<String, Double>
    private val watchCounts: Map<String, Int>
    private val lengths: Map<Int, WeightedMean>

    init {
        val long = HashMap<String, Double>()
        val short = HashMap<String, Double>()
        val negative = HashMap<String, Double>()
        var longEvidence = 0.0
        var shortEvidence = 0.0
        var negativeEvidence = 0.0
        val channels = HashMap<String, WeightedMean>()
        val lengthByDaypart = HashMap<Int, WeightedMean>()

        for (event in history) {
            if (event.at > now) continue
            val (score, confidence) = event.satisfaction()
            val vector = topics.vector(event.video)
            val longWeight = confidence * decay(event.at, LONG_TERM)
            channels.getOrPut(event.video.channelId, ::WeightedMean).add(score, longWeight)

            // Below 0.3 the user bailed out, which says something about what they don't want.
            if (score >= 0.3) {
                val shortWeight = confidence * decay(event.at, SHORT_TERM)
                long.addScaled(vector, score * longWeight)
                short.addScaled(vector, score * shortWeight)
                longEvidence += score * longWeight
                shortEvidence += score * shortWeight
                event.video.durationSeconds?.takeIf { it > 0 && !event.video.isLive }?.let {
                    lengthByDaypart.getOrPut(daypart(event.at), ::WeightedMean)
                        .add(ln(it.toDouble()), score * longWeight)
                }
            } else {
                val weight = (0.3 - score) / 0.3 * longWeight
                negative.addScaled(vector, weight)
                negativeEvidence += weight
            }
        }
        longTerm = long.scaledBy(longEvidence)
        shortTerm = short.scaledBy(shortEvidence)
        disliked = negative.scaledBy(negativeEvidence)
        affinities = channels.mapValues { it.value.shrunk(NEUTRAL, PRIOR_WEIGHT) }
        watchCounts = history.groupingBy { it.video.channelId }.eachCount()
        lengths = lengthByDaypart
    }

    /** 0 to 1, where [NEUTRAL] means unknown. One good video only moves it a little. */
    fun affinity(channelId: String): Double = affinities[channelId] ?: NEUTRAL

    fun timesWatched(channelId: String): Int = watchCounts[channelId] ?: 0

    /** How well a length matches what the user usually watches at this time of day. */
    fun lengthFit(durationSeconds: Long?): Double {
        val usual = lengths[daypart(now)]
        if (durationSeconds == null || durationSeconds <= 0 || usual == null ||
            usual.weight < 2.0
        ) {
            return 0.5
        }
        return exp(-(ln(durationSeconds.toDouble()) - usual.mean).pow(2) / 2.0)
    }

    private fun decay(at: Instant, halfLife: Duration): Double =
        0.5.pow(Duration.between(at, now).toMinutes().toDouble() / halfLife.toMinutes())

    private fun daypart(at: Instant): Int = at.atZone(zone).hour / 6

    private fun MutableMap<String, Double>.addScaled(vector: TopicVector, scale: Double) =
        vector.forEach { (word, weight) -> merge(word, weight * scale, Double::plus) }

    private fun TopicVector.scaledBy(evidence: Double): TopicVector {
        val strength = evidence / (evidence + HALF_STRENGTH_EVIDENCE)
        return normalized().mapValues { it.value * strength }
    }

    private class WeightedMean {
        private var sum = 0.0
        var weight = 0.0
            private set
        val mean get() = sum / weight

        fun add(value: Double, weight: Double) {
            sum += value * weight
            this.weight += weight
        }

        fun shrunk(prior: Double, priorWeight: Double) =
            (sum + prior * priorWeight) / (weight + priorWeight)
    }

    companion object {
        const val NEUTRAL = 0.3
        private const val PRIOR_WEIGHT = 2.0

        /** This many fully enjoyed videos give a taste half of its possible influence. */
        private const val HALF_STRENGTH_EVIDENCE = 4.0
        private val LONG_TERM: Duration = Duration.ofDays(60)
        private val SHORT_TERM: Duration = Duration.ofDays(3)
    }
}
