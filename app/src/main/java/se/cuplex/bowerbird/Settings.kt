package se.cuplex.bowerbird

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import se.cuplex.bowerbird.data.ChannelOrder
import se.cuplex.bowerbird.recommend.FeedSettings
import kotlin.math.roundToInt

enum class Shade { AUTO, LIGHT, DARK }

/** How the app looks. */
data class Look(
    /** With AUTO, it follows the phone. */
    val shade: Shade = Shade.AUTO,
    /** Makes the dark colors nearly black. */
    val darker: Boolean = false,
    /** Takes the colors from the wallpaper, which works from Android 12 on. */
    val wallpaper: Boolean = false,
)

/** What the user has chosen in the settings. */
class Settings(context: Context) {
    private val stored = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Largest picture height on Wi-Fi and on mobile data. */
    val wifiHeight = Height(stored, "wifiHeight")
    val mobileHeight = Height(stored, "mobileHeight")

    /** Largest picture height of downloads. A size larger takes about twice the space. */
    val downloadHeight = Height(stored, "downloadHeight", 720)

    private val downloadState = MutableStateFlow(stored.getBoolean(DOWNLOAD_WIFI, true))

    /** Whether downloads wait for Wi-Fi. */
    val downloadOnWifiOnly: StateFlow<Boolean> = downloadState.asStateFlow()

    fun setDownloadOnWifiOnly(on: Boolean) {
        downloadState.value = on
        stored.edit().putBoolean(DOWNLOAD_WIFI, on).apply()
    }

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

    private val lookState = MutableStateFlow(
        Look(
            shadeFrom(stored.getString(SHADE, null)) ?: Shade.AUTO,
            stored.getBoolean(DARKER, false), stored.getBoolean(WALLPAPER, false),
        ),
    )
    val look: StateFlow<Look> = lookState.asStateFlow()

    fun setLook(look: Look) {
        lookState.value = look
        stored.edit().putString(SHADE, look.shade.name).putBoolean(DARKER, look.darker)
            .putBoolean(WALLPAPER, look.wallpaper).apply()
    }

    private fun shadeFrom(name: String?) = Shade.entries.find { it.name == name }

    private val floatingState = MutableStateFlow(stored.getBoolean(FLOATING, true))

    /** Whether a video goes on in a small window when the user leaves the app. */
    val floatingWindow: StateFlow<Boolean> = floatingState.asStateFlow()

    fun setFloatingWindow(on: Boolean) {
        floatingState.value = on
        stored.edit().putBoolean(FLOATING, on).apply()
    }

    fun setLookForUpdates(on: Boolean) {
        updatesState.value = on
        stored.edit().putBoolean(UPDATES, on).apply()
    }

    private val orderState = MutableStateFlow(
        orderFrom(stored.getString(CHANNEL_ORDER, null)) ?: ChannelOrder.NEWEST,
    )

    /** How the list of subscriptions is sorted. */
    val channelOrder: StateFlow<ChannelOrder> = orderState.asStateFlow()

    fun setChannelOrder(order: ChannelOrder) {
        orderState.value = order
        stored.edit().putString(CHANNEL_ORDER, order.name).apply()
    }

    private fun orderFrom(name: String?) = ChannelOrder.entries.find { it.name == name }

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
        .put(FLOATING, floatingWindow.value).put(SHADE, look.value.shade.name)
        .put(DARKER, look.value.darker).put(WALLPAPER, look.value.wallpaper)
        .put(CHANNEL_ORDER, channelOrder.value.name).put(CHAT_WORDS, hiddenChatWords.value)
        .put(CHAT_PEOPLE, JSONObject(hiddenChatPeople.value))
        .put("wifiHeight", wifiHeight.value).put("mobileHeight", mobileHeight.value)
        .put("downloadHeight", downloadHeight.value).put(DOWNLOAD_WIFI, downloadOnWifiOnly.value)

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
        setFloatingWindow(saved.optBoolean(FLOATING, floatingWindow.value))
        setLook(
            Look(
                shadeFrom(saved.optString(SHADE)) ?: look.value.shade,
                saved.optBoolean(DARKER, look.value.darker),
                saved.optBoolean(WALLPAPER, look.value.wallpaper),
            ),
        )
        orderFrom(saved.optString(CHANNEL_ORDER))?.let(::setChannelOrder)
        setHiddenChatWords(saved.optString(CHAT_WORDS, hiddenChatWords.value))
        saved.optJSONObject(CHAT_PEOPLE)?.let { people ->
            setHiddenChatPeople(people.keys().asSequence().associateWith(people::getString))
        }
        setDownloadOnWifiOnly(saved.optBoolean(DOWNLOAD_WIFI, downloadOnWifiOnly.value))
        for ((name, height) in listOf(
            "wifiHeight" to wifiHeight, "mobileHeight" to mobileHeight,
            "downloadHeight" to downloadHeight,
        )) {
            saved.optInt(name).takeIf { it in HEIGHTS }?.let { height.value = it }
        }
    }

    /** Not an inner class, because the Compose compiler makes code for those that fails. */
    class Height(
        private val stored: SharedPreferences,
        private val key: String,
        default: Int = DEFAULT_HEIGHT,
    ) {
        private val state = MutableStateFlow(stored.getInt(key, default))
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
        private const val DOWNLOAD_WIFI = "downloadOnWifiOnly"
        private const val DISCOVERY = "discoveryPercent"
        private const val HIDE_SHORTS = "hideShorts"
        private const val SAVE_HISTORY = "saveHistory"
        private const val RUMBLE = "rumble"
        private const val UPDATES = "lookForUpdates"
        private const val FLOATING = "floatingWindow"
        private const val SHADE = "shade"
        private const val DARKER = "darker"
        private const val WALLPAPER = "wallpaperColors"
        private const val CHANNEL_ORDER = "channelOrder"
        private const val CHAT_WORDS = "hiddenChatWords"
        private const val CHAT_PEOPLE = "hiddenChatPeople"
    }
}
