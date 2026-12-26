package se.cuplex.bowerbird.recommend

import se.cuplex.bowerbird.model.Video
import kotlin.math.ln
import kotlin.math.sqrt

/** A sparse vector of topic words. */
typealias TopicVector = Map<String, Double>

internal fun TopicVector.normalized(): TopicVector {
    val length = sqrt(values.sumOf { it * it })
    return if (length == 0.0) this else mapValues { it.value / length }
}

/** Cosine similarity of two normalized vectors. */
internal infix fun TopicVector.similarity(other: TopicVector): Double {
    val (small, large) = if (size <= other.size) this to other else other to this
    return small.entries.sumOf { (word, weight) -> weight * (large[word] ?: 0.0) }
}

/** Turns videos into topic vectors, where words that appear everywhere count for little. */
class TopicModel(corpus: Collection<Video>) {
    private val documentCount = corpus.size
    private val documentFrequency: Map<String, Int> =
        corpus.flatMap { words(it).keys }.groupingBy { it }.eachCount()
    private val cache = HashMap<String, TopicVector>()

    fun vector(video: Video): TopicVector = cache.getOrPut(video.id) {
        words(video).mapValues { (word, count) ->
            val frequency = documentFrequency[word] ?: 0
            count * ln((documentCount + 1.0) / (frequency + 1.0)).coerceAtLeast(0.05)
        }.normalized()
    }

    private fun words(video: Video): Map<String, Double> {
        val result = HashMap<String, Double>()
        tokenize(video.title).forEach { result.merge(it, 1.0, Double::plus) }
        // Creators often pad their tags, so all tags together weigh about as much as a title.
        val tagWords = video.tags.flatMap(::tokenize).distinct()
        tagWords.forEach { result.merge(it, 5.0 / maxOf(5, tagWords.size), Double::plus) }
        video.category?.let { result["category:${it.lowercase()}"] = 1.0 }
        return result
    }

    private companion object {
        val SEPARATORS = Regex("[^\\p{L}\\p{N}]+")
        val STOP_WORDS = setOf(
            "the", "and", "for", "with", "you", "your", "this", "that", "from", "are", "was",
            "how", "what", "why", "when", "who", "not", "but", "all", "can", "has", "have",
            "his", "her", "its", "our", "they", "will", "just", "new", "out", "now", "about",
            "video", "official", "full", "episode", "och", "att", "det", "som", "för", "med",
            "den", "till", "inte", "jag",
        )

        fun tokenize(text: String): List<String> = text.lowercase().split(SEPARATORS)
            .filter { it.length > 2 && it !in STOP_WORDS && !it.all(Char::isDigit) }
    }
}
