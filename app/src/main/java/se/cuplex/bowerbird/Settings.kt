package se.cuplex.bowerbird

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user has chosen in the settings. */
class Settings(context: Context) {
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Largest picture height on Wi-Fi and on mobile data. */
    val wifiHeight = Height("wifiHeight")
    val mobileHeight = Height("mobileHeight")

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
    }
}
