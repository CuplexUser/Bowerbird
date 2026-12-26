package se.cuplex.bowerbird.recommend

import java.util.EnumMap
import kotlin.math.exp
import kotlin.math.ln

/** Everything the ranking looks at. Each value is between 0 and 1. */
enum class Feature(internal val defaultWeight: Double) {
    CHANNEL_AFFINITY(3.0),
    SUBSCRIBED(0.6),
    LONG_TERM_TOPIC(2.2),
    RECENT_TOPIC(1.8),
    DISLIKED_TOPIC(-2.5),
    FRESHNESS(1.6),
    LENGTH_FIT(0.5),
    POPULARITY(0.4),
    LIVE(0.3),
}

typealias Features = Map<Feature, Double>

/** What happened to a video after it was shown, with the features it had at that time. */
data class Outcome(
    val features: Features,
    /** Null when the user scrolled past it. */
    val satisfaction: Double?,
    /** Position in the feed, starting at 0. */
    val position: Int,
)

/** A small logistic model. It has few enough weights to learn from one person's behavior. */
class Ranker(weights: Map<Feature, Double> = emptyMap()) {
    val weights: Map<Feature, Double> =
        Feature.entries.associateWith { weights[it] ?: it.defaultWeight }

    fun score(features: Features): Double = sigmoid(BIAS + contributions(features).values.sum())

    /** How much each feature raised or lowered the score. */
    fun contributions(features: Features): Map<Feature, Double> =
        features.mapValuesTo(EnumMap(Feature::class.java)) { (feature, value) ->
            weights.getValue(feature) * value
        }

    /** Learns from a session. Weights are pulled toward the defaults so they can't run away. */
    fun trainedOn(outcomes: List<Outcome>): Ranker {
        val updated = EnumMap(weights)
        for (outcome in outcomes) {
            val label = outcome.satisfaction ?: 0.0
            // Skipping is weak evidence, and weaker still far down where it may not be noticed.
            val importance =
                if (outcome.satisfaction != null) 1.0 else 0.15 / ln(outcome.position + Math.E)
            val error = label - Ranker(updated).score(outcome.features)
            for ((feature, value) in outcome.features) {
                val weight = updated.getValue(feature)
                val pull = PULL * (feature.defaultWeight - weight)
                updated[feature] = weight + importance * (LEARNING_RATE * error * value + pull)
            }
        }
        return Ranker(updated)
    }

    private companion object {
        const val BIAS = -3.5
        const val LEARNING_RATE = 0.08
        const val PULL = 0.004

        fun sigmoid(x: Double) = 1.0 / (1.0 + exp(-x))
    }
}
