package se.cuplex.bowerbird.youtube

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import se.cuplex.bowerbird.model.ChatMessage

/** Reads public live chat anonymously, at the pace YouTube asks for. */
internal class YouTubeChat {
    fun messages(videoId: String): Flow<ChatMessage> = flow {
        val page = get("https://www.youtube.com/live_chat?is_popout=1&v=$videoId")
        val key = find(page, "\"INNERTUBE_API_KEY\":\"([^\"]+)\"")
        val version = find(page, "\"INNERTUBE_CLIENT_VERSION\":\"([^\"]+)\"")
        var state = JSONObject(initialData(page)).getJSONObject("contents")
            .getJSONObject("liveChatRenderer")
        while (true) {
            parse(state.optJSONArray("actions")).forEach { emit(it) }
            val next = nextContinuation(state) ?: return@flow
            delay(next.second)
            val body = JSONObject()
                .put("continuation", next.first)
                .put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject().put("clientName", "WEB").put("clientVersion", version),
                    ),
                )
            val answer = post(
                "https://www.youtube.com/youtubei/v1/live_chat/get_live_chat?key=$key" +
                    "&prettyPrint=false",
                body,
            )
            state = answer.optJSONObject("continuationContents")
                ?.optJSONObject("liveChatContinuation") ?: return@flow
        }
    }.flowOn(Dispatchers.IO)

    private fun nextContinuation(state: JSONObject): Pair<String, Long>? {
        val entry = state.optJSONArray("continuations")?.optJSONObject(0) ?: return null
        val data = entry.keys().asSequence().map { entry.getJSONObject(it) }.first()
        return data.getString("continuation") to
            data.optLong("timeoutMs", 1_000).coerceIn(500, 15_000)
    }

    private fun parse(actions: JSONArray?): List<ChatMessage> {
        if (actions == null) return emptyList()
        return (0 until actions.length()).mapNotNull { index ->
            val item = actions.getJSONObject(index).optJSONObject("addChatItemAction")
                ?.optJSONObject("item") ?: return@mapNotNull null
            val paid = item.optJSONObject("liveChatPaidMessageRenderer")
            val message = item.optJSONObject("liveChatTextMessageRenderer") ?: paid
                ?: return@mapNotNull null
            ChatMessage(
                message.getString("id"),
                message.optJSONObject("authorName")?.optString("simpleText").orEmpty(),
                runs(message.optJSONObject("message")),
                paid?.optJSONObject("purchaseAmountText")?.optString("simpleText"),
            )
        }
    }

    internal fun runs(message: JSONObject?): String {
        val runs = message?.optJSONArray("runs") ?: return ""
        return (0 until runs.length()).joinToString("") { index ->
            val run = runs.getJSONObject(index)
            val emoji = run.optJSONObject("emoji") ?: return@joinToString run.optString("text")
            // For ordinary emoji the ID is the character itself. Channel emoji are pictures.
            if (emoji.optBoolean("isCustomEmoji")) {
                emoji.optJSONArray("shortcuts")?.optString(0).orEmpty()
            } else {
                emoji.optString("emojiId")
            }
        }
    }

    private fun initialData(page: String): String {
        val marker = Regex("(?:window\\[\"ytInitialData\"]|var ytInitialData)\\s*=\\s*")
            .find(page) ?: error("Live chat is not available for this video")
        // JSONObject stops at the end of the first object, so trailing script text is harmless.
        return page.substring(marker.range.last + 1)
    }

    private fun find(page: String, pattern: String): String =
        Regex(pattern).find(page)?.groupValues?.get(1) ?: error("Chat page has no $pattern")

    private fun get(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .header("Accept-Language", "en-US").header("Cookie", "SOCS=CAI").build()
        return HttpDownloader.client.newCall(request).execute().use { it.body.string() }
    }

    private fun post(url: String, body: JSONObject): JSONObject {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return HttpDownloader.client.newCall(request).execute().use {
            check(it.isSuccessful) { "Live chat answered HTTP ${it.code}" }
            JSONObject(it.body.string())
        }
    }

    private companion object {
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"
    }
}
