package se.cuplex.bowerbird

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import se.cuplex.bowerbird.recommend.FeedSettings
import kotlin.math.roundToInt

/** What the user has chosen in the settings. */
class Settings(context: Context) {
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Largest picture height on Wi-Fi and on mobile data. */
    val wifiHeight = Height("wifiHeight")
    val mobileHeight = Height("mobileHeight")

    private val feedState = MutableStateFlow(
        FeedSettings(
            discoveryShare = stored.getInt(DISCOVERY, 20) / 100.0,
            hideShorts = stored.getBoolean(HIDE_SHORTS, true),
        ),
    )

    /** How the feeds are put together. */
    val feed: StateFlow<FeedSettings> = feedState.asStateFlow()

    fun setFeed(settings: FeedSettings) {
        feedState.value = settings
        stored.edit().putInt(DISCOVERY, (settings.discoveryShare * 100).roundToInt())
            .putBoolean(HIDE_SHORTS, settings.hideShorts).apply()
    }

    private val historyState = MutableStateFlow(stored.getBoolean(SAVE_HISTORY, true))

    /** Whether to remember what is watched. */
    val saveHistory: StateFlow<Boolean> = historyState.asStateFlow()

    fun setSaveHistory(save: Boolean) {
        historyState.value = save
        stored.edit().putBoolean(SAVE_HISTORY, save).apply()
    }

    inner class Height(private val key: String) {
        private val state = MutableStateFlow(stored.getInt(key, DEFAULT_HEIGHT))
        val flow: StateFlow<Int> = state.asStateFlow()

        var value: Int
            get() = state.value
            set(height) {
                state.value = height
                stored.edit().putInt(key, height).apply()
            }
    }

    companion object {
        val HEIGHTS = listOf(1080, 720, 480, 360)
        private const val DEFAULT_HEIGHT = 1080
        private const val DISCOVERY = "discoveryPercent"
        private const val HIDE_SHORTS = "hideShorts"
        private const val SAVE_HISTORY = "saveHistory"
    }
}
