package se.cuplex.bowerbird.data

import org.junit.Assert.assertEquals
import org.junit.Test
import se.cuplex.bowerbird.recommend.Feature
import java.time.Instant

class MergeTest {
    private val exact = Instant.parse("2026-12-22T20:12:56Z")
    private val rough = Instant.parse("2026-12-23T18:00:00Z")

    private fun row(published: Instant?, duration: Long? = null, tags: List<String> = emptyList()) =
        VideoRow(
            "yt:a", "yt:c", "Channel", "Title", published, duration, tags, null, null, false,
            false, null, rough, null,
        )

    @Test
    fun `a rough date never replaces a known one`() {
        assertEquals(exact, merge(row(exact), row(rough), datesAreExact = false).publishedAt)
        assertEquals(exact, merge(row(rough), row(exact), datesAreExact = true).publishedAt)
    }

    @Test
    fun `a feed without details keeps the details that are known`() {
        val merged = merge(row(exact, 384, listOf("rust")), row(exact), datesAreExact = true)
        assertEquals(384L, merged.durationSeconds)
        assertEquals(listOf("rust"), merged.tags)
    }

    @Test
    fun `features survive being stored, and unknown ones are left out`() {
        val features = mapOf(Feature.FRESHNESS to 0.25, Feature.LIVE to 1.0)
        val text = Converters().featuresToText(features)
        assertEquals(features, Converters().textToFeatures("$text,REMOVED_FEATURE=0.5"))
    }
}
