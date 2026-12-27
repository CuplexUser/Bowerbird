package se.cuplex.bowerbird.recommend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.WatchEvent
import java.time.Instant
import kotlin.random.Random

class LearningTest {
    private val now = Instant.parse("2026-12-26T18:00:00Z")
    private fun hoursAgo(hours: Long): Instant = now.minusSeconds(hours * 3600)

    private fun video(id: String, channel: String = "channel-$id") =
        Video(id, channel, channel, "title $id", hoursAgo(50), 600)

    private fun shown(id: String, hours: Long) =
        Shown(id, hoursAgo(hours), 0, mapOf(Feature.FRESHNESS to 1.0))

    private fun watched(id: String, hours: Long, seconds: Long = 600) =
        WatchEvent(video(id), hoursAgo(hours), seconds)

    @Test
    fun `a video that was opened is judged by how much was watched`() {
        val (outcome) = outcomes(listOf(shown("a", 5)), listOf(watched("a", 4)), now)
        assertEquals(1.0, outcome.satisfaction!!, 0.001)
    }

    @Test
    fun `watching it before or long after says nothing about the feed`() {
        val events = listOf(watched("a", 60), watched("a", 2))
        assertNull(outcomes(listOf(shown("a", 40)), events, now).single().satisfaction)
    }

    @Test
    fun `rejecting a video counts more than having watched it`() {
        val events = listOf(
            watched("a", 4), WatchEvent(video("a"), hoursAgo(3), reaction = Reaction.NOT_INTERESTED),
        )
        assertEquals(0.0, outcomes(listOf(shown("a", 5)), events, now).single().satisfaction!!, 0.001)
    }

    @Test
    fun `videos still on screen are not skipped yet, and repeats count once`() {
        assertTrue(outcomes(listOf(shown("a", 0)), emptyList(), now).isEmpty())
        assertEquals(1, outcomes(listOf(shown("a", 5), shown("a", 4)), emptyList(), now).size)
    }

    @Test
    fun `seeds are enjoyed videos from different channels that were not used before`() {
        val history = listOf(
            watched("good", 5), watched("used", 5), watched("left early", 5, seconds = 20),
            WatchEvent(video("liked", "same"), hoursAgo(9), reaction = Reaction.LIKED),
            WatchEvent(video("liked too", "same"), hoursAgo(8), reaction = Reaction.LIKED),
        )
        repeat(20) { round ->
            val seeds = pickSeeds(history, setOf("used"), now, 10, Random(round))
            assertEquals(setOf("channel-good", "same"), seeds.map { it.channelId }.toSet())
            assertEquals(2, seeds.size)
        }
    }

    @Test
    fun `recent favorites are picked as seeds more often than old ones`() {
        val history = (0 until 50).map { watched("new-$it", 24) } +
            (0 until 50).map { watched("old-$it", 24 * 60) }
        val recent = (0 until 40).flatMap { pickSeeds(history, emptySet(), now, 5, Random(it)) }
            .count { it.id.startsWith("new") }
        assertTrue("$recent of 200", recent in 160..199)
    }
}
