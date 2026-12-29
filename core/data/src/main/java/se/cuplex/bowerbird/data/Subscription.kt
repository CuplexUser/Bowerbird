package se.cuplex.bowerbird.data

import se.cuplex.bowerbird.model.Channel
import java.text.Collator
import java.time.Instant

/** A channel the user subscribes to, with what the list of channels can be sorted by. */
data class Subscription(
    val channel: Channel,
    /** When it came into this app. */
    val addedAt: Instant,
    /** When its newest known video came out. */
    val newestAt: Instant?,
    /** How many of its videos were watched lately. */
    val watched: Int,
    /** When one of its videos was last watched. */
    val lastWatchedAt: Instant? = null,
)

enum class ChannelOrder { NEWEST, LAST_WATCHED, MOST_WATCHED, NAME, ADDED }

/** Channels that are equal in the chosen [order] follow each other by name. */
fun List<Subscription>.inOrder(order: ChannelOrder): List<Subscription> {
    // Unlike plain text order, this puts é next to e and doesn't mind capital letters.
    val names = Collator.getInstance().apply { strength = Collator.SECONDARY }
    val byName = Comparator<Subscription> { a, b -> names.compare(a.channel.name, b.channel.name) }
    return when (order) {
        ChannelOrder.NAME -> sortedWith(byName)
        ChannelOrder.NEWEST ->
            sortedWith(compareByDescending<Subscription> { it.newestAt ?: Instant.MIN }.then(byName))
        ChannelOrder.LAST_WATCHED -> sortedWith(
            compareByDescending<Subscription> { it.lastWatchedAt ?: Instant.MIN }.then(byName),
        )
        ChannelOrder.MOST_WATCHED ->
            sortedWith(compareByDescending<Subscription> { it.watched }.then(byName))
        ChannelOrder.ADDED ->
            sortedWith(compareByDescending<Subscription> { it.addedAt }.then(byName))
    }
}
