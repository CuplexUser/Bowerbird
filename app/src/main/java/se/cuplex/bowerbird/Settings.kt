package se.cuplex.bowerbird

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import se.cuplex.bowerbird.recommend.FeedSettings
import kotlin.math.roundToInt

/** What the user has chosen in the settings. */
class Settings(context: Context) {
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Largest picture height on Wi-Fi and on mobile data. */
    val wifiHeight = Height(stored, "wifiHeight")
    val mobileHeight = Height(stored, "mobileHeight")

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

    private val rumbleState = MutableStateFlow(stored.getBoolean(RUMBLE, true))

    /** Whether Rumble is part of the app. */
    val rumble: StateFlow<Boolean> = rumbleState.asStateFlow()

    fun setRumble(on: Boolean) {
        rumbleState.value = on
        stored.edit().putBoolean(RUMBLE, on).apply()
    }

    private val updatesState = MutableStateFlow(stored.getBoolean(UPDATES, true))

    /** Whether to ask Bowerbird's website for a new version once a day. */
    val lookForUpdates: StateFlow<Boolean> = updatesState.asStateFlow()

    fun setLookForUpdates(on: Boolean) {
        updatesState.value = on
        stored.edit().putBoolean(UPDATES, on).apply()
    }

    private val wordsState = MutableStateFlow(stored.getString(CHAT_WORDS, "").orEmpty())

    /** Words that hide a chat message, separated by commas, as the user typed them. */
    val hiddenChatWords: StateFlow<String> = wordsState.asStateFlow()

    fun setHiddenChatWords(words: String) {
        wordsState.value = words
        stored.edit().putString(CHAT_WORDS, words).apply()
    }

    private val peopleState = MutableStateFlow(
        stored.getStringSet(CHAT_PEOPLE, null).orEmpty()
            .associate { it.substringBefore('\n') to it.substringAfter('\n') },
    )

    /** The names of people whose chat messages are hidden, by ID. */
    val hiddenChatPeople: StateFlow<Map<String, String>> = peopleState.asStateFlow()

    fun setHiddenChatPeople(people: Map<String, String>) {
        peopleState.value = people
        stored.edit().putStringSet(CHAT_PEOPLE, people.map { "${it.key}\n${it.value}" }.toSet())
            .apply()
    }

    private val discoveryPercent get() = (feed.value.discoveryShare * 100).roundToInt()

    fun toJson(): JSONObject = JSONObject().put(DISCOVERY, discoveryPercent)
        .put(HIDE_SHORTS, feed.value.hideShorts).put(SAVE_HISTORY, saveHistory.value)
        .put(RUMBLE, rumble.value).put(UPDATES, lookForUpdates.value)
        .put(CHAT_WORDS, hiddenChatWords.value)
        .put(CHAT_PEOPLE, JSONObject(hiddenChatPeople.value))
        .put("wifiHeight", wifiHeight.value).put("mobileHeight", mobileHeight.value)

    /** Takes over settings from a backup. What it doesn't have stays as it is. */
    fun restore(saved: JSONObject) {
        setFeed(
            FeedSettings(
                discoveryShare = saved.optInt(DISCOVERY, discoveryPercent)
                    .coerceIn(0, 50) / 100.0,
                hideShorts = saved.optBoolean(HIDE_SHORTS, feed.value.hideShorts),
            ),
        )
        setSaveHistory(saved.optBoolean(SAVE_HISTORY, saveHistory.value))
        setRumble(saved.optBoolean(RUMBLE, rumble.value))
        setLookForUpdates(saved.optBoolean(UPDATES, lookForUpdates.value))
        setHiddenChatWords(saved.optString(CHAT_WORDS, hiddenChatWords.value))
        saved.optJSONObject(CHAT_PEOPLE)?.let { people ->
            setHiddenChatPeople(people.keys().asSequence().associateWith(people::getString))
        }
        for ((name, height) in listOf("wifiHeight" to wifiHeight, "mobileHeight" to mobileHeight)) {
            saved.optInt(name).takeIf { it in HEIGHTS }?.let { height.value = it }
        }
    }

    /** Not an inner class, because the Compose compiler makes code for those that fails. */
    class Height(private val stored: SharedPreferences, private val key: String) {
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
        private const val RUMBLE = "rumble"
        private const val UPDATES = "lookForUpdates"
        private const val CHAT_WORDS = "hiddenChatWords"
        private const val CHAT_PEOPLE = "hiddenChatPeople"
    }
}
