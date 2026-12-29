package se.cuplex.bowerbird.data

import org.junit.Assert.assertEquals
import org.junit.Test
import se.cuplex.bowerbird.model.Channel
import java.time.Instant

class SubscriptionTest {
    private fun channel(
        name: String,
        added: Long = 0,
        newest: Long? = null,
        watched: Int = 0,
        lastWatched: Long? = null,
    ) = Subscription(
        Channel("yt:$name", name), Instant.ofEpochSecond(added),
        newest?.let(Instant::ofEpochSecond), watched, lastWatched?.let(Instant::ofEpochSecond),
    )

    private val channels = listOf(
        channel("zebra", added = 1, newest = 5, watched = 2, lastWatched = 8),
        channel("Émile", added = 3, newest = null, watched = 0),
        channel("apple", added = 1, newest = 9, watched = 0),
        channel("Fox", added = 2, newest = 5, watched = 7, lastWatched = 6),
    )

    private fun names(order: ChannelOrder) = channels.inOrder(order).map { it.channel.name }

    @Test
    fun `names ignore capitals and accents`() =
        assertEquals(listOf("apple", "Émile", "Fox", "zebra"), names(ChannelOrder.NAME))

    @Test
    fun `newest puts channels without videos last`() =
        assertEquals(listOf("apple", "Fox", "zebra", "Émile"), names(ChannelOrder.NEWEST))

    @Test
    fun `last watched puts channels that were never watched last, by name`() =
        assertEquals(listOf("zebra", "Fox", "apple", "Émile"), names(ChannelOrder.LAST_WATCHED))

    @Test
    fun `most watched and added fall back to the name`() {
        assertEquals(listOf("Fox", "zebra", "apple", "Émile"), names(ChannelOrder.MOST_WATCHED))
        assertEquals(listOf("Émile", "Fox", "apple", "zebra"), names(ChannelOrder.ADDED))
    }
}
