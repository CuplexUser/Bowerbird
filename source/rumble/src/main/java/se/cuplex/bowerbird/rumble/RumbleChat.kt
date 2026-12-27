package se.cuplex.bowerbird.rumble

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.ChatMessage
import se.cuplex.bowerbird.model.ChatPart
import se.cuplex.bowerbird.model.ChatRole
import java.io.IOException
import java.util.Locale

/** Reads the public chat of a stream, which Rumble sends as server-sent events. */
internal class RumbleChat(
    private val client: OkHttpClient,
    private val chatId: String,
    /** The channel that streams, as Rumble's number for it doesn't appear in its address. */
    private val channelPath: String,
    private val emotes: Map<String, String>,
) {
    private class Person(val name: String, val badges: List<String>)

    private val users = HashMap<String, Person>()
    private val channels = HashMap<String, Pair<String, String>>()
    private val seen = HashSet<String>()

    fun events(): Flow<ChatEvent> = flow {
        var failures = 0
        while (true) {
            val before = seen.size
            try {
                if (!listen()) return@flow
            } catch (e: IOException) {
                if (failures >= MAX_FAILURES) throw e
            }
            // Connections break now and then.
            if (seen.size > before) failures = 0
            if (++failures > MAX_FAILURES) return@flow
            delay(1_500L * failures)
        }
    }.flowOn(Dispatchers.IO)

    /** Returns false when there is no chat, or none anymore. */
    private suspend fun FlowCollector<ChatEvent>.listen(): Boolean {
        val request = Request.Builder().url("$API/$chatId/stream")
            .header("Accept", "text/event-stream").build()
        val call = client.newCall(request)
        // Reading blocks, so leaving the chat has to end the connection.
        val ending = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { response ->
                if (response.code == 204) return false
                if (!response.isSuccessful) {
                    throw IOException("The chat answered with error ${response.code}")
                }
                val source = response.body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        events(JSONObject(line.substring(5))).forEach { emit(it) }
                    }
                }
            }
            return true
        } finally {
            ending.dispose()
        }
    }

    fun events(event: JSONObject): List<ChatEvent> {
        val data = event.optJSONObject("data") ?: return emptyList()
        data.optJSONArray("users").objects().forEach { user ->
            users[user.optString("id")] =
                Person(user.optString("username"), user.optJSONArray("badges").texts())
        }
        data.optJSONArray("channels").objects().forEach {
            channels[it.optString("id")] = it.optString("username") to it.optString("link")
        }
        val type = event.optString("type")
        // Without this, an empty chat would look like one that is still loading.
        if (type == "init" && seen.isEmpty() && data.optJSONArray("messages").objects().none()) {
            return listOf(ChatEvent.Restarted)
        }
        return when (type) {
            "init", "messages" -> data.optJSONArray("messages").objects()
                .filter { seen.add(it.optString("id")) }.map { ChatEvent.Added(message(it)) }
            "delete_messages" ->
                data.optJSONArray("message_ids").texts().map(ChatEvent::Removed)
            "mute_users" -> data.optJSONArray("user_ids").texts().map(ChatEvent::AuthorRemoved)
            else -> emptyList()
        }
    }

    private fun message(message: JSONObject): ChatMessage {
        val userId = message.optString("user_id")
        val user = users[userId]
        val channel = channels[message.optString("channel_id")]
        val badges = user?.badges.orEmpty()
        return ChatMessage(
            id = message.optString("id"),
            author = channel?.first ?: user?.name.orEmpty(),
            parts = parts(message.optString("text")),
            authorId = userId,
            role = when {
                channel != null && channel.second.trim('/') == channelPath -> ChatRole.OWNER
                "moderator" in badges || "admin" in badges -> ChatRole.MODERATOR
                badges.any { it in MEMBERS } -> ChatRole.MEMBER
                else -> ChatRole.VIEWER
            },
            paidAmount = message.optJSONObject("rant")?.optLong("price_cents")?.takeIf { it > 0 }
                ?.let { String.format(Locale.US, "$%.2f", it / 100.0) },
        )
    }

    /** Emotes are written like :name: in the text. */
    fun parts(text: String): List<ChatPart> = buildList {
        var end = 0
        for (match in EMOTE.findAll(text)) {
            val picture = emotes[match.groupValues[1]] ?: continue
            if (match.range.first > end) add(ChatPart(text.substring(end, match.range.first)))
            add(ChatPart(match.value, picture))
            end = match.range.last + 1
        }
        if (end < text.length) add(ChatPart(text.substring(end)))
    }

    companion object {
        const val API = "https://web7.rumble.com/chat/api/chat"
        private const val MAX_FAILURES = 4
        private val EMOTE = Regex(":([\\w+-]+):")
        private val MEMBERS = setOf("recurring_subscription", "locals_supporter")
    }
}
