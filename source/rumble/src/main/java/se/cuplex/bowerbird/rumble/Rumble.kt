package se.cuplex.bowerbird.rumble

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class RumbleVideo(
    val title: String,
    val isLive: Boolean,
    val streamUrl: String,
    val chatId: Long,
    /** How the stream data was obtained, for diagnostics. */
    val route: String,
)

data class RumbleChatMessage(val id: String, val author: String, val text: String)

class Rumble(context: Context, private val web: () -> RumbleWebSession) {
    private val http = RumbleHttp(context)

    suspend fun firstLiveUrl(): String = withContext(Dispatchers.IO) {
        val page = get("$BASE/browse/live")
        val path = Regex("href=\"?(/v[0-9a-z]+-[^\"?> ]+\\.html)").find(page.second)
            ?: error("No live streams found on Rumble (HTTP ${page.first})")
        BASE + path.groupValues[1]
    }

    suspend fun resolve(url: String): RumbleVideo {
        val page = withContext(Dispatchers.IO) { get(url) }
        val embedId = Regex("rumble\\.com/embed/(v[0-9a-z]+)").find(page.second)
            ?.groupValues?.get(1) ?: error("Rumble page has no video (HTTP ${page.first})")
        val path = "/embedJS/u3/?request=video&ver=2&v=$embedId"
        val direct = withContext(Dispatchers.IO) { get(BASE + path) }
        val (route, body) = if (direct.first == 200) {
            "plain request" to direct.second
        } else {
            val answer = web().fetch(path)
            check(answer.status == 200) {
                "Rumble refused the video data (plain ${direct.first}, WebView ${answer.status})"
            }
            "WebView (plain request got ${direct.first})" to answer.body
        }
        val json = JSONObject(body)
        return RumbleVideo(
            json.optString("title"),
            json.optInt("live") == 2,
            streamUrl(json) ?: error("Rumble returned no playable stream"),
            embedId.drop(1).toLong(36),
            route,
        )
    }

    /** Public chat as server-sent events. History is replayed on every connection. */
    fun chat(chatId: Long): Flow<RumbleChatMessage> = flow {
        val seen = HashSet<String>()
        val request = Request.Builder()
            .url("https://web7.rumble.com/chat/api/chat/$chatId/stream")
            .header("Accept", "text/event-stream").build()
        val client = http.client.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
        client.newCall(request).execute().use { response ->
            check(response.code == 200) { "Rumble chat answered HTTP ${response.code}" }
            val source = response.body.source()
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val event = JSONObject(line.substring(5))
                val data = event.optJSONObject("data") ?: continue
                val messages = data.optJSONArray("messages") ?: continue
                val users = data.optJSONArray("users")
                val names = (0 until (users?.length() ?: 0)).associate {
                    val user = users!!.getJSONObject(it)
                    user.getString("id") to user.optString("username")
                }
                for (index in 0 until messages.length()) {
                    val message = messages.getJSONObject(index)
                    val id = message.getString("id")
                    if (seen.add(id)) {
                        emit(
                            RumbleChatMessage(
                                id, names[message.optString("user_id")].orEmpty(),
                                message.optString("text"),
                            ),
                        )
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun streamUrl(json: JSONObject): String? {
        val formats = json.optJSONObject("ua") ?: return null
        val hls = formats.optJSONObject("hls")
        hls?.keys()?.forEach { key ->
            hls.optJSONObject(key)?.optString("url")?.takeIf(String::isNotEmpty)
                ?.let { return it }
        }
        val mp4 = formats.optJSONObject("mp4") ?: return null
        val best = mp4.keys().asSequence().mapNotNull(String::toIntOrNull).maxOrNull()
        return best?.let { mp4.getJSONObject(it.toString()).optString("url") }
    }

    private fun get(url: String): Pair<Int, String> =
        http.client.newCall(Request.Builder().url(url).header("Referer", "$BASE/").build())
            .execute().use { it.code to it.body.string() }

    private companion object {
        const val BASE = "https://rumble.com"
    }
}
