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
import se.cuplex.bowerbird.youtube.account.ExportState
import se.cuplex.bowerbird.youtube.account.GoogleApiException
import se.cuplex.bowerbird.youtube.account.HistoryExport
import se.cuplex.bowerbird.youtube.account.ImportFileReader
import se.cuplex.bowerbird.youtube.account.ImportedFile
import se.cuplex.bowerbird.youtube.account.YouTubeAccount
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant

data class AccountState(
    val connected: Boolean = false,
    val channelName: String? = null,
    val syncedAt: Instant? = null,
    val syncing: Boolean = false,
    val syncProblem: String? = null,
    /** When Google was asked for the history. Null when no request is open. */
    val historyRequestedAt: Instant? = null,
    val historyImportedAt: Instant? = null,
    val historyCount: Int = 0,
    val historyBusy: Boolean = false,
    val historyProblem: String? = null,
    val readingFile: Boolean = false,
    val fileResult: String? = null,
)

/** Brings the user's subscriptions, likes and watch history into the [library]. */
class AccountSync(private val context: Context, private val library: Library) {
    private val google = GoogleAccess(context)
    private val browser = BrowserSignIn(context)
    private val youTube = YouTubeAccount()
    private val export = HistoryExport()
    private val stored = context.getSharedPreferences("account", Context.MODE_PRIVATE)
    private val syncLock = Mutex()
    private val historyLock = Mutex()

    private val _state = MutableStateFlow(
        AccountState(
            connected = stored.getBoolean(CONNECTED, false),
            channelName = stored.getString(CHANNEL_NAME, null),
            syncedAt = time(SYNCED_AT),
            historyRequestedAt = time(REQUESTED_AT),
            historyImportedAt = time(IMPORTED_AT),
            historyCount = stored.getInt(IMPORTED_COUNT, 0),
        ),
    )
    val state = _state.asStateFlow()

    /** Whether the user can choose between the channels of one Google account. */
    val canChooseChannel get() = browser.isAvailable

    /**
     * Starts what [permission] is for. Returns Google's screen if that must be shown first.
     * [openPage] shows a web page.
     */
    suspend fun start(permission: Permission, openPage: (Uri) -> Unit): PendingIntent? {
        try {
            if (permission == Permission.YOUTUBE && needsBrowser()) {
                _state.update { it.copy(syncProblem = null) }
                if (browser.signIn(openPage, ::bringToFront)) sync()
                return null
            }
            if (usesBrowser(permission)) {
                proceed(permission)
                return null
            }
            // Many people have several accounts, and only one of them has their subscriptions.
            val chooseAccount = permission == Permission.HISTORY || !_state.value.connected
            if (permission == Permission.HISTORY) endLastExport()
            val access = google.ask(permission, chooseAccount)
            if (access is Access.NeedsConsent) return access.screen
        } catch (e: Exception) {
            report(permission, e)
            return null
        }
        proceed(permission)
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
    suspend fun continueWith(permission: Permission, answer: Intent?) {
        try {
            google.readAnswer(permission, answer)
        } catch (e: Exception) {
            return report(permission, e)
        }
        proceed(permission)
    }

    private suspend fun proceed(permission: Permission) = when (permission) {
        Permission.YOUTUBE -> sync()
        Permission.HISTORY -> requestHistory()
    }

    /** One permission is good for one export, so the last one has to end before the next. */
    private suspend fun endLastExport() {
        if (!stored.getBoolean(EXPORTED, false)) return
        try {
            withToken(Permission.HISTORY) {
                export.reset(it)
                google.forget(it)
            }
        } catch (_: NeedsConsentException) {
            // It has ended already.
        }
        stored.edit().remove(EXPORTED).apply()
    }

    suspend fun sync() = syncLock.withLock {
        _state.update { it.copy(syncing = true, syncProblem = null) }
        try {
            withToken(Permission.YOUTUBE) { token ->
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
            report(Permission.YOUTUBE, e)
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
            withToken(Permission.YOUTUBE) {
                youTube.revoke(it)
                forget(Permission.YOUTUBE, it)
            }
        } catch (e: Exception) {
            // Without a valid permission there is nothing left to take back.
            if (e !is NeedsConsentException && (e as? GoogleApiException)?.status != 400) {
                return@withLock report(Permission.YOUTUBE, e)
            }
        }
        browser.clear()
        stored.edit().remove(CONNECTED).remove(SYNCED_AT).remove(CHANNEL_NAME).apply()
        // Google takes back every permission at once, also the one for the history.
        endRequest()
        _state.update { it.copy(
                connected = false, channelName = null, syncedAt = null, syncProblem = null,
                historyProblem = null,
            ) }
    }

    private suspend fun requestHistory() = historyLock.withLock {
        _state.update { it.copy(historyBusy = true, historyProblem = null) }
        try {
            withToken(Permission.HISTORY) { token ->
                val job = try {
                    export.start(token, Instant.now().minus(HISTORY))
                } catch (e: GoogleApiException) {
                    if (e.status == 401 || e.status == 403) throw e
                    Log.w(TAG, "Export refused: ${e.status} ${e.reason} ${e.message}")
                    export.reset(token)
                    google.forget(token)
                    throw IOException(
                        "Google wants a new permission for every export. Please ask again.",
                    )
                }
                val now = Instant.now()
                stored.edit().putBoolean(EXPORTED, true).putString(JOB, job).putLong(REQUESTED_AT, now.toEpochMilli()).apply()
                _state.update { it.copy(historyRequestedAt = now) }
            }
            HistoryWorker.start(context)
        } catch (e: Exception) {
            report(Permission.HISTORY, e)
        } finally {
            _state.update { it.copy(historyBusy = false) }
        }
    }

    /** Imports the history if Google has it ready. Returns false while it's still being prepared. */
    suspend fun checkHistory(): Boolean = historyLock.withLock {
        val job = stored.getString(JOB, null) ?: return true
        _state.update { it.copy(historyBusy = true, historyProblem = null) }
        try {
            when (val answer = withToken(Permission.HISTORY) { export.state(it, job) }) {
                ExportState.Preparing -> return false
                ExportState.Failed -> {
                    endRequest()
                    throw IOException("Google could not prepare the history. Please ask again.")
                }
                is ExportState.Ready -> {
                    val count = answer.urls.sumOf { importExport(it) }
                    endRequest()
                    val now = Instant.now()
                    stored.edit().putLong(IMPORTED_AT, now.toEpochMilli())
                        .putInt(IMPORTED_COUNT, count).apply()
                    _state.update { it.copy(historyImportedAt = now, historyCount = count) }
                }
            }
            return true
        } catch (e: Exception) {
            // Without the permission this request is lost, so let the user make a new one.
            if (e is NeedsConsentException) endRequest()
            report(Permission.HISTORY, e)
            return false
        } finally {
            _state.update { it.copy(historyBusy = false) }
        }
    }

    private suspend fun importExport(url: String): Int {
        val file = File(context.cacheDir, "history-export")
        try {
            export.download(url, file)
            val imported = read { file.inputStream() }
            if (imported.watched.isEmpty()) {
                Log.w(TAG, "No history in ${imported.contents}, html=${imported.hasHtmlHistory}")
                // Google sends an archive with only an overview when there is nothing to export.
                if (imported.contents.all { it.endsWith("archive_browser.json") }) {
                    endRequest()
                    throw IOException(
                        "Google's export was empty, so this account has no YouTube history from " +
                            "the last 30 days. Try the account or channel you watch with.",
                    )
                }
                throw IOException("The file from Google had no videos that Bowerbird could read.")
            }
            return save(imported)
        } finally {
            file.delete()
        }
    }

    private fun endRequest() {
        stored.edit().remove(JOB).remove(REQUESTED_AT).putBoolean(EXPORTED, true).apply()
        _state.update { it.copy(historyRequestedAt = null) }
    }

    suspend fun importFile(uri: Uri) {
        _state.update { it.copy(readingFile = true, fileResult = null) }
        val result = try {
            val file = read {
                context.contentResolver.openInputStream(uri) ?: throw IOException("No such file")
            }
            val before = library.subscriptionCount()
            save(file)
            val added = library.subscriptionCount() - before
            when {
                file.watched.isEmpty() && file.hasHtmlHistory ->
                    "This history is a web page. In Google Takeout, choose JSON as the format " +
                        "for history and export it again."
                file.channels.isEmpty() && file.watched.isEmpty() ->
                    "This file has no subscriptions, and nothing watched in the last 30 days."
                else -> "Found ${file.channels.size} channels, $added of them new, and " +
                    "${file.watched.size} videos watched in the last 30 days."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Import failed", e)
            "This file could not be read. Choose one from Google Takeout, NewPipe or PipePipe."
        }
        _state.update { it.copy(readingFile = false, fileResult = result) }
    }

    private suspend fun read(open: () -> java.io.InputStream): ImportedFile =
        withContext(Dispatchers.IO) {
            open().use { ImportFileReader(Instant.now().minus(HISTORY)).read(it) }
        }

    /** Returns how many times the user watched something. */
    private suspend fun save(file: ImportedFile): Int {
        if (file.channels.isNotEmpty()) library.syncSubscriptions(file.channels, emptySet())
        library.importWatched(file.watched)
        library.addDetails()
        return file.watched.size
    }

    /** Full details from YouTube's official interface, or nothing when not connected. */
    suspend fun lookUp(ids: List<String>): List<Video> {
        val own = ids.filter { sourceOf(it) == "yt" }.map(::rawId)
        if (!_state.value.connected || own.isEmpty()) return emptyList()
        return withToken(Permission.YOUTUBE) { youTube.videos(it, own) }
    }

    /** Returns what to tell the user. */
    suspend fun importPlaylists(): String = try {
        withToken(Permission.YOUTUBE) { token ->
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
        withToken(Permission.YOUTUBE) { youTube.sendChat(it, rawId(videoId), text) }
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

    private suspend fun <T> withToken(
        permission: Permission,
        block: suspend (String) -> T,
    ): T {
        val token = token(permission)
        return try {
            block(token)
        } catch (e: GoogleApiException) {
            if (e.status != 401) throw e
            forget(permission, token)
            block(token(permission))
        }
    }

    private suspend fun token(permission: Permission): String {
        if (usesBrowser(permission)) return browser.token() ?: throw NeedsConsentException()
        return when (val access = google.ask(permission)) {
            is Access.Granted -> access.token
            is Access.NeedsConsent -> throw NeedsConsentException()
        }
    }

    private suspend fun forget(permission: Permission, token: String) =
        if (usesBrowser(permission)) browser.expire() else google.forget(token)

    private fun usesBrowser(permission: Permission) =
        permission == Permission.YOUTUBE && browser.isConnected

    private fun report(permission: Permission, error: Exception) {
        if (error is CancellationException) throw error
        Log.w(TAG, "$permission: ${error.javaClass.simpleName} ${(error as? GoogleApiException)?.reason} ${error.message}")
        val text = explain(error)
        _state.update {
            when (permission) {
                Permission.YOUTUBE -> it.copy(syncProblem = text)
                Permission.HISTORY -> it.copy(historyProblem = text)
            }
        }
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
        const val EXPORTED = "historyExported"
        const val JOB = "historyJob"
        const val REQUESTED_AT = "historyRequestedAt"
        const val IMPORTED_AT = "historyImportedAt"
        const val IMPORTED_COUNT = "historyCount"
        const val NO_CONNECTION = "Google can't be reached. Check your connection and try again."
        const val LIKES = 200
        val HISTORY: Duration = Duration.ofDays(30)
    }
}
