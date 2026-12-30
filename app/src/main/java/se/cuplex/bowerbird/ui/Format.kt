package se.cuplex.bowerbird.ui

import android.icu.text.CompactDecimalFormat
import android.text.format.DateUtils
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.recommend.Feature
import se.cuplex.bowerbird.recommend.Recommendation
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun formatDuration(seconds: Long): String = DateUtils.formatElapsedTime(seconds)
    .removePrefix("0")

internal fun formatCount(count: Long): String =
    CompactDecimalFormat.getInstance(Locale.US, CompactDecimalFormat.CompactStyle.SHORT)
        .format(count)

/** In English like the rest of the app, unlike Android's version that follows the phone. */
internal fun formatAge(at: Instant, now: Instant = Instant.now()): String {
    val minutes = Duration.between(at, now).toMinutes()
    val (count, unit) = when {
        minutes < 1 -> return "just now"
        minutes < 60 -> minutes to "minute"
        minutes < 24 * 60 -> minutes / 60 to "hour"
        minutes < 14 * 24 * 60 -> minutes / (24 * 60) to "day"
        minutes < 60 * 24 * 60 -> minutes / (7 * 24 * 60) to "week"
        minutes < 365 * 24 * 60 -> minutes / (30 * 24 * 60) to "month"
        else -> minutes / (365 * 24 * 60) to "year"
    }
    return "$count $unit${if (count == 1L) "" else "s"} ago"
}

/** When a planned stream starts, in the time zone of the phone. */
internal fun formatStart(
    at: Instant,
    is24Hour: Boolean,
    now: Instant = Instant.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    if (at <= now) return "Starting soon"
    val start = at.atZone(zone)
    val time = start.format(DateTimeFormatter.ofPattern(if (is24Hour) "HH:mm" else "h:mm a", Locale.US))
    val today = now.atZone(zone).toLocalDate()
    val day = when (start.toLocalDate()) {
        today -> "Today"
        today.plusDays(1) -> "Tomorrow"
        else -> start.format(DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US))
    }
    return "$day at $time"
}

/** Views and age, as far as they are known. */
internal fun Video.facts(likeCount: Long? = null): String = listOfNotNull(
    viewCount?.let { if (isLive) "${formatCount(it)} watching" else "${formatCount(it)} views" },
    likeCount?.let(::formatLikes),
    publishedAt?.takeUnless { isLive }?.let(::formatAge),
).joinToString(", ")

internal fun formatLikes(count: Long) = if (count == 1L) "1 like" else "${formatCount(count)} likes"

/** The main reason for a recommendation in one short sentence, or null when it says little. */
internal fun Recommendation.reason(): String? {
    if (isExploration) return "Something different, to see if you like it"
    video.foundThrough?.let { return "Goes with “$it”" }
    fun value(feature: Feature) = features[feature] ?: 0.0
    return when {
        value(Feature.LIVE) == 1.0 -> "Live now"
        value(Feature.CHANNEL_AFFINITY) > 0.55 -> "From a channel you enjoy"
        value(Feature.RECENT_TOPIC) > 0.45 -> "Like what you watched this week"
        value(Feature.LONG_TERM_TOPIC) > 0.4 -> "Matches your interests"
        value(Feature.POPULARITY) > 0.7 -> "More popular than usual for this channel"
        else -> null
    }
}

internal val Feature.label: String
    get() = when (this) {
        Feature.CHANNEL_AFFINITY -> "How much you enjoy this channel"
        Feature.SUBSCRIBED -> "You subscribe to it"
        Feature.LONG_TERM_TOPIC -> "Your long-term interests"
        Feature.RECENT_TOPIC -> "What you watched lately"
        Feature.DISLIKED_TOPIC -> "Topics you skip"
        Feature.FRESHNESS -> "How new it is"
        Feature.LENGTH_FIT -> "Length you like at this hour"
        Feature.POPULARITY -> "Popularity on its channel"
        Feature.LIVE -> "It's live"
    }
