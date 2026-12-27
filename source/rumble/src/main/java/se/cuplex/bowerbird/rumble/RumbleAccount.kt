package se.cuplex.bowerbird.rumble

import android.content.Context
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONException
import org.json.JSONObject
import se.cuplex.bowerbird.model.Channel
import java.security.SecureRandom

/**
 * The user's sign-in at Rumble. It happens on Rumble's own page, and only leaves a cookie in the
 * app's web view. The app never sees the password.
 */
class RumbleAccount(context: Context) {
    private val context = context.applicationContext
    private val client = OkHttpClient()
    private val lock = Mutex()
    private var session: RumbleWebSession? = null
    private var closing: Job? = null
    private val scope = MainScope()

    /** Fetches a page from inside a real browser page on rumble.com. */
    suspend fun browse(path: String): RumbleWebSession.Answer = browse(path, follow = true)

    private suspend fun browse(
        path: String,
        follow: Boolean,
    ): RumbleWebSession.Answer = withContext(Dispatchers.Main) {
        lock.withLock {
            closing?.cancel()
            val page = session ?: RumbleWebSession(context).also { session = it }
            try {
                page.fetch(path, follow)
            } finally {
                // A web view needs a lot of memory, so it goes when nobody needs it for a while.
                closing = scope.launch {
                    delay(KEEP_MS)
                    close()
                }
            }
        }
    }

    /** Starts over with a new page, after the user passed a check or signed in. */
    fun close() {
        session?.close()
        session = null
    }

    /** Fails with [RumbleSignedOutException] when nobody is signed in. */
    suspend fun followedChannels(): List<Channel> {
        val channels = LinkedHashMap<String, Channel>()
        for (number in 1..MAX_PAGES) {
            val answer = browse("/account/following" + if (number > 1) "?page=$number" else "")
            if (answer.status == 403) throw RumbleCheckException()
            // The sign-in page is on another site, so a request that leads there gets no answer.
            if (answer.status == 0 && browse("/account/following", follow = false).isRedirect) {
                throw RumbleSignedOutException()
            }
            if (answer.status == 0) throw RumbleException("Rumble can't be reached.")
            if (answer.status !in 200..299) {
                throw RumbleException("Rumble answered with error ${answer.status}.")
            }
            if ("login.php" in answer.url || "auth.rumble.com" in answer.url) {
                throw RumbleSignedOutException()
            }
            val before = channels.size
            runInterruptible(Dispatchers.Default) { RumblePages.channels(answer.body) }
                .forEach { channels[it.id] = it }
            if (channels.size == before || !RumblePages.hasPage(answer.body, number + 1)) break
        }
        return channels.values.toList()
    }

    /** Writes in the chat of a live stream, for everyone to see. */
    suspend fun sendChat(source: RumbleSource, videoId: String, text: String) {
        val chatId = source.chatId(videoId) ?: throw RumbleException("This stream has no chat.")
        val requestId = ByteArray(32).also(SecureRandom()::nextBytes)
            .let { Base64.encodeToString(it, Base64.NO_WRAP or Base64.NO_PADDING) }
        val data = JSONObject().put("request_id", requestId)
            .put("message", JSONObject().put("text", text))
            .put("rant", JSONObject.NULL).put("channel_id", JSONObject.NULL)
        val request = Request.Builder().url("${RumbleChat.API}/$chatId/message")
            .header("Cookie", cookies()).header("Origin", RumblePages.BASE)
            .header("Referer", "${RumblePages.BASE}/")
            .header("User-Agent", WebSettings.getDefaultUserAgent(context))
            .post(
                JSONObject().put("data", data).toString()
                    .toRequestBody("application/json".toMediaType()),
            ).build()
        runInterruptible(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                val body = response.body.string()
                val problem = try {
                    JSONObject(body).optJSONArray("errors").objects().firstOrNull()
                } catch (_: JSONException) {
                    null
                }
                if (problem != null) throw RumbleException(problem.optString("message"))
                if (response.code == 401 || response.code == 403) {
                    throw RumbleException("Rumble didn't accept the message. Try signing in again.")
                }
                if (!response.isSuccessful) {
                    throw RumbleException("Rumble answered with error ${response.code}.")
                }
            }
        }
    }

    suspend fun signOut() {
        withContext(Dispatchers.Main) {
            close()
            // Only Rumble is ever opened in this app's web view while signed in.
            CookieManager.getInstance().run {
                removeAllCookies(null)
                flush()
            }
            WebStorage.getInstance().deleteAllData()
        }
    }

    private fun cookies(): String =
        CookieManager.getInstance().getCookie("${RumblePages.BASE}/").orEmpty()

    private companion object {
        const val KEEP_MS = 2 * 60_000L
        const val MAX_PAGES = 40
    }
}
