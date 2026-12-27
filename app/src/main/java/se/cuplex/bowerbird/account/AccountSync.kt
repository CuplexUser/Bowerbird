package se.cuplex.bowerbird.account

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import se.cuplex.bowerbird.MainActivity
import se.cuplex.bowerbird.data.ForeignPlaylist
import se.cuplex.bowerbird.data.Library
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.rawId
import se.cuplex.bowerbird.model.sourceOf
import se.cuplex.bowerbird.youtube.account.GoogleApiException
import se.cuplex.bowerbird.youtube.account.NewPipeFile
import se.cuplex.bowerbird.youtube.account.YouTubeAccount
import java.io.IOException
import java.time.Instant

data class AccountState(
    val connected: Boolean = false,
    val channelName: String? = null,
    val syncedAt: Instant? = null,
    val syncing: Boolean = false,
    val syncProblem: String? = null,
    val readingFile: Boolean = false,
    val fileResult: String? = null,
)

/** Brings the user's subscriptions, likes and playlists into the [library]. */
class AccountSync(private val context: Context, private val library: Library) {
    private val google = GoogleAccess(context)
    private val browser = BrowserSignIn(context)
    private val youTube = YouTubeAccount()
    private val stored = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val syncLock = Mutex()

    private val _state = MutableStateFlow(
        AccountState(
            connected = stored.getBoolean(CONNECTED, false),
            channelName = stored.getString(CHANNEL_NAME, null),
            syncedAt = time(SYNCED_AT),
        ),
    )
    val state = _state.asStateFlow()

    /** Whether the user can choose between the channels of one Google account. */
    val canChooseChannel get() = browser.isAvailable

    /**
     * Connects and syncs. Returns Google's screen if that must be shown first. [openPage] shows a
     * web page.
     */
    suspend fun start(openPage: (Uri) -> Unit): PendingIntent? {
        try {
            if (needsBrowser()) {
                _state.update { it.copy(syncProblem = null) }
                if (browser.signIn(openPage, ::bringToFront)) sync()
                return null
            }
            if (!browser.isConnected) {
                // Many people have several accounts, and only one of them has their subscriptions.
                val access = google.ask(chooseAccount = !_state.value.connected)
                if (access is Access.NeedsConsent) return access.screen
            }
        } catch (e: Exception) {
            report(e)
            return null
        }
        sync()
        return null
    }

    private suspend fun needsBrowser() = browser.isAvailable &&
        (!_state.value.connected || browser.isConnected && browser.token() == null)

    /** Closes the browser page, which was opened on top of the app. */
    private fun bringToFront() {
        val app = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        context.startActivity(app)
    }

    /** Continues after Google's screen has closed. */
    suspend fun continueWith(answer: Intent?) {
        try {
            google.readAnswer(answer)
        } catch (e: Exception) {
            return report(e)
        }
        sync()
    }

    suspend fun sync() = syncLock.withLock {
        _state.update { it.copy(syncing = true, syncProblem = null) }
        try {
            withToken { token ->
                val name = youTube.channelName(token)
                val channels = youTube.subscriptions(token)
                library.syncSubscriptions(
                    channels, stored.getStringSet(SYNCED_CHANNELS, null).orEmpty(),
                )
                library.importLikes(youTube.likes(token, LIKES))
                val now = Instant.now()
                stored.edit().putBoolean(CONNECTED, true).putLong(SYNCED_AT, now.toEpochMilli())
                    .putString(CHANNEL_NAME, name)
                    .putStringSet(SYNCED_CHANNELS, channels.map { it.id }.toSet()).apply()
                _state.update { it.copy(connected = true, channelName = name, syncedAt = now) }
            }
        } catch (e: Exception) {
            report(e)
        } finally {
            _state.update { it.copy(syncing = false) }
        }
    }

    /**
     * Takes back the permission. What was imported stays, until another channel is connected and
     * its subscriptions take the place of these.
     */
    suspend fun disconnect() = syncLock.withLock {
        try {
            withToken {
                youTube.revoke(it)
                forget(it)
            }
        } catch (e: Exception) {
            // Without a valid permission there is nothing left to take back.
            if (e !is NeedsConsentException && (e as? GoogleApiException)?.status != 400) {
                return@withLock report(e)
            }
        }
        browser.clear()
        stored.edit().remove(CONNECTED).remove(SYNCED_AT).remove(CHANNEL_NAME).apply()
        _state.update {
            it.copy(connected = false, channelName = null, syncedAt = null, syncProblem = null)
        }
    }

    /** Adds the subscriptions from a file that NewPipe or PipePipe exported. */
    suspend fun importFile(uri: Uri) {
        _state.update { it.copy(readingFile = true, fileResult = null) }
        val result = try {
            val channels = withContext(Dispatchers.IO) {
                val file = context.contentResolver.openInputStream(uri)
                    ?: throw IOException("No such file")
                file.use(NewPipeFile::subscriptions)
            }
            if (channels.isEmpty()) {
                "This file has no YouTube subscriptions."
            } else {
                val before = library.subscriptionCount()
                library.syncSubscriptions(channels, emptySet())
                val added = library.subscriptionCount() - before
                "Channels in the file: ${channels.size}. New ones: $added."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Import failed", e)
            "This file could not be read. Choose a subscriptions file from NewPipe or PipePipe."
        }
        _state.update { it.copy(readingFile = false, fileResult = result) }
    }

    /** Full details from YouTube's official interface, or nothing when not connected. */
    suspend fun lookUp(ids: List<String>): List<Video> {
        val own = ids.filter { sourceOf(it) == "yt" }.map(::rawId)
        if (!_state.value.connected || own.isEmpty()) return emptyList()
        return withToken { youTube.videos(it, own) }
    }

    /** Returns what to tell the user. */
    suspend fun importPlaylists(): String = try {
        withToken { token ->
            val found = youTube.playlists(token)
            val videos = youTube.videos(token, found.flatMap { it.third }).associateBy { it.id }
            val added = library.importPlaylists(
                found.map { (id, name, ids) ->
                    ForeignPlaylist("yt:$id", name, ids.mapNotNull { videos["yt:$it"] })
                },
            )
            if (found.isEmpty()) {
                "This YouTube channel has no playlists of its own."
            } else {
                "Found ${found.size} playlists, $added of them new. YouTube doesn't let apps " +
                    "read Watch later."
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: NeedsConsentException) {
        "Google asks for your permission again. Sync your account in Settings first."
    } catch (e: Exception) {
        Log.w(TAG, "Playlists: ${(e as? GoogleApiException)?.reason} ${e.message}")
        explain(e) ?: "The playlists could not be read."
    }

    /** Writes in the chat of a live stream. Returns what went wrong, or null when it was sent. */
    suspend fun sendChat(videoId: String, text: String): String? = try {
        withToken { youTube.sendChat(it, rawId(videoId), text) }
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Chat: ${(e as? GoogleApiException)?.reason} ${e.message}")
        when ((e as? GoogleApiException)?.reason) {
            "rateLimitExceeded" -> "You're writing too fast. Wait a moment and try again."
            "liveChatEnded" -> "This chat has ended."
            "liveChatDisabled" -> "The chat is turned off."
            "forbidden" -> "YouTube doesn't let your channel write in this chat."
            "youtubeSignupRequired" -> "Your Google account needs a YouTube channel to write."
            else -> explain(e) ?: "The message was not sent."
        }
    }

    private suspend fun <T> withToken(block: suspend (String) -> T): T {
        val token = token()
        return try {
            block(token)
        } catch (e: GoogleApiException) {
            if (e.status != 401) throw e
            forget(token)
            block(token())
        }
    }

    private suspend fun token(): String {
        if (browser.isConnected) return browser.token() ?: throw NeedsConsentException()
        return when (val access = google.ask()) {
            is Access.Granted -> access.token
            is Access.NeedsConsent -> throw NeedsConsentException()
        }
    }

    private suspend fun forget(token: String) =
        if (browser.isConnected) browser.expire() else google.forget(token)

    private fun report(error: Exception) {
        if (error is CancellationException) throw error
        Log.w(TAG, "Sync: ${error.javaClass.simpleName} ${(error as? GoogleApiException)?.reason} ${error.message}")
        val text = explain(error)
        _state.update { it.copy(syncProblem = text) }
    }

    private fun explain(error: Exception): String? = when (error) {
        is ApiException -> when (error.statusCode) {
            CommonStatusCodes.CANCELED -> null // The user knows.
            CommonStatusCodes.NETWORK_ERROR -> NO_CONNECTION
            CommonStatusCodes.DEVELOPER_ERROR ->
                "Google doesn't recognize this build. Its package name and fingerprint must be " +
                    "registered in the Google Cloud project."
            else -> "Google sign-in failed (${error.statusCode}). ${error.message.orEmpty()}"
        }
        is GoogleApiException -> when (error.reason) {
            "SERVICE_DISABLED", "accessNotConfigured" ->
                "This Google API is turned off in the Google Cloud project."
            "quotaExceeded" -> "YouTube's daily limit for this app is reached. Try again tomorrow."
            else -> "Google refused the request: ${error.message}"
        }
        is NeedsConsentException -> "Google needs your permission again. Please ask once more."
        is PermissionNotGiven -> "The permission was not given, so nothing was imported."
        is java.net.UnknownHostException, is java.net.ConnectException,
        is java.net.SocketTimeoutException -> NO_CONNECTION
        else -> error.message ?: "Something went wrong. Please try again."
    }

    private fun time(key: String): Instant? =
        stored.getLong(key, 0).takeIf { it > 0 }?.let(Instant::ofEpochMilli)

    private class NeedsConsentException : IOException()

    private companion object {
        const val TAG = "BowerbirdAccount"
        const val CONNECTED = "connected"
        const val SYNCED_AT = "syncedAt"
        const val SYNCED_CHANNELS = "syncedChannels"
        const val CHANNEL_NAME = "channelName"
        const val NO_CONNECTION = "Google can't be reached. Check your connection and try again."
        const val LIKES = 200
    }
}
