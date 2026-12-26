package se.cuplex.bowerbird.recommend

import se.cuplex.bowerbird.model.Reaction
import se.cuplex.bowerbird.model.WatchEvent
import kotlin.math.min

/** How much the user enjoyed something (0 to 1), and how much that observation can be trusted. */
data class Satisfaction(val score: Double, val confidence: Double)

private const val GOOD_LIVE_MINUTES = 20.0
private const val GOOD_LONG_WATCH_MINUTES = 15.0

fun WatchEvent.satisfaction(): Satisfaction {
    when (reaction) {
        Reaction.LIKED -> return Satisfaction(1.0, 1.5)
        Reaction.NOT_INTERESTED -> return Satisfaction(0.0, 1.5)
        Reaction.LESS_FROM_CHANNEL -> return Satisfaction(0.0, 4.0)
        Reaction.NONE -> Unit
    }
    // Imported history only says that a video was opened, so it is a weak positive.
    val watched = watchedSeconds ?: return Satisfaction(0.7, 0.5)
    val minutes = watched / 60.0
    val duration = video.durationSeconds
    if (video.isLive || duration == null || duration <= 0) {
        return Satisfaction(min(1.0, minutes / GOOD_LIVE_MINUTES), 1.0)
    }
    // Finishing 80% counts as finishing. Fifteen minutes of a three-hour video is also a good
    // watch, so time spent can make up for a low fraction.
    val fraction = min(1.0, watched / (duration * 0.8))
    return Satisfaction(maxOf(fraction, min(1.0, minutes / GOOD_LONG_WATCH_MINUTES)), 1.0)
}
