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
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.ChatMessage
import se.cuplex.bowerbird.model.ChatPart
import se.cuplex.bowerbird.model.ChatRole
import java.io.IOException

/** Reads public chat anonymously, at the pace YouTube asks for. */
internal class YouTubeChat {
    /** Something that happened at [offsetMs] into a recorded stream. */
    internal class Timed(val offsetMs: Long, val event: ChatEvent)

    fun live(videoId: String): Flow<ChatEvent> = flow {
        var continuation = firstContinuation(videoId)
            ?: error("This stream has no chat, or it is turned off.")
        var isFirst = true
        var failures = 0
        while (true) {
            val answer = try {
                load("get_live_chat", continuation, null)
            } catch (e: IOException) {
                // A phone changes networks now and then, and that shouldn't end the chat.
                if (++failures > MAX_FAILURES) throw e
                delay(2_000L * failures)
                continue
            }
            failures = 0
            val chat = answer ?: return@flow
            val events = events(chat.optJSONArray("actions"))
            val next = continuations(chat).firstOrNull() ?: return@flow
            continuation = next.token
            if (isFirst || events.isEmpty()) {
                events.forEach { emit(it) }
                delay(next.waitMs)
            } else {
                // Messages come in batches, and are easier to read when they are spread out.
                val pause = (next.waitMs / events.size).coerceAtMost(1_000)
                events.forEach {
                    emit(it)
                    delay(pause)
                }
                delay(next.waitMs - pause * events.size)
            }
            isFirst = false
        }
    }.flowOn(Dispatchers.IO)

    fun replay(videoId: String, position: () -> Long): Flow<ChatEvent> = flow {
        // This one can jump to any moment, unlike those that only continue.
        var seek = firstContinuation(videoId) ?: return@flow
        val waiting = ArrayDeque<Timed>()
        var next: String? = null
        var loadedUntil = 0L
        var last = -1L
        var isFirst = true
        var failures = 0
        while (true) {
            val now = position()
            val jumped = last < 0 || now < last - 1_500 || now > maxOf(loadedUntil, last) + 5_000
            try {
                if (jumped) {
                    val chat = load("get_live_chat_replay", seek, now)
                    waiting.clear()
                    if (!isFirst) emit(ChatEvent.Restarted)
                    isFirst = false
                    if (chat != null) {
                        seek = continuations(chat).find { it.isSeek }?.token ?: seek
                        next = continuations(chat).find { !it.isSeek }?.token
                        waiting += timed(chat)
                    } else {
                        next = null
                    }
                    loadedUntil = maxOf(waiting.lastOrNull()?.offsetMs ?: 0, now)
                } else if (next != null && loadedUntil < now + 10_000) {
                    val chat = load("get_live_chat_replay", next, null)
                    val more = chat?.let(::timed).orEmpty()
                    next = chat?.let(::continuations)?.find { !it.isSeek }?.token
                    waiting += more
                    loadedUntil = maxOf(more.lastOrNull()?.offsetMs ?: loadedUntil, loadedUntil)
                }
                // At the end of the recording there is nothing left to load, which is no jump.
                if (next == null) loadedUntil = Long.MAX_VALUE / 2
                failures = 0
            } catch (e: IOException) {
                if (++failures > MAX_FAILURES) throw e
                delay(2_000L * failures)
                continue
            }
            last = now
            while (waiting.isNotEmpty() && waiting.first().offsetMs <= now) {
                emit(waiting.removeFirst().event)
            }
            delay(500)
        }
    }.flowOn(Dispatchers.IO)

    /** Where the chat of a video starts, or null when it has none. */
    fun firstContinuation(videoId: String): String? {
        val answer = post("next", JSONObject().put("videoId", videoId))
        return answer.optJSONObject("contents")?.optJSONObject("twoColumnWatchNextResults")
            ?.optJSONObject("conversationBar")?.optJSONObject("liveChatRenderer")
            ?.let(::continuations)?.firstOrNull()?.token
    }

    /** Null when the chat has ended. */
    private fun load(endpoint: String, continuation: String, offsetMs: Long?): JSONObject? {
        val body = JSONObject().put("continuation", continuation)
        if (offsetMs != null) {
            body.put(
                "currentPlayerState", JSONObject().put("playerOffsetMs", offsetMs.toString()),
            )
        }
        return post("live_chat/$endpoint", body).optJSONObject("continuationContents")
            ?.optJSONObject("liveChatContinuation")
    }

    private class Continuation(val token: String, val waitMs: Long, val isSeek: Boolean)

    private fun continuations(chat: JSONObject): List<Continuation> =
        chat.optJSONArray("continuations").objects().mapNotNull { entry ->
            val name = entry.keys().asSequence().firstOrNull() ?: return@mapNotNull null
            val data = entry.optJSONObject(name)
            val token = data?.optString("continuation")?.orNull() ?: return@mapNotNull null
            val wait = data.optLong("timeoutMs", 1_000).coerceIn(500, 15_000)
            Continuation(token, wait, name == "playerSeekContinuationData")
        }

    internal fun timed(chat: JSONObject): List<Timed> =
        chat.optJSONArray("actions").objects().flatMap { action ->
            val replayed = action.optJSONObject("replayChatItemAction") ?: return@flatMap emptyList()
            val offset = replayed.optString("videoOffsetTimeMsec").toLongOrNull() ?: 0
            events(replayed.optJSONArray("actions")).map { Timed(offset, it) }
        }

    internal fun events(actions: JSONArray?): List<ChatEvent> = actions.objects().mapNotNull {
        it.optJSONObject("addChatItemAction")?.optJSONObject("item")?.let(::message)
            ?.let(ChatEvent::Added)
            ?: it.optJSONObject("removeChatItemAction")?.optString("targetItemId")?.orNull()
                ?.let(ChatEvent::Removed)
            ?: it.optJSONObject("removeChatItemByAuthorAction")?.optString("externalChannelId")
                ?.orNull()?.let(ChatEvent::AuthorRemoved)
    }

    private fun message(item: JSONObject): ChatMessage? {
        val paid = item.optJSONObject("liveChatPaidMessageRenderer")
            ?: item.optJSONObject("liveChatPaidStickerRenderer")
        val member = item.optJSONObject("liveChatMembershipItemRenderer")
        val message = item.optJSONObject("liveChatTextMessageRenderer") ?: paid ?: member
            ?: return null
        val parts = if (member == null) {
            parts(message.optJSONObject("message"))
        } else {
            val news = parts(member.optJSONObject("headerPrimaryText"))
                .ifEmpty { parts(member.optJSONObject("headerSubtext")) }
            val words = parts(member.optJSONObject("message"))
            if (news.isEmpty() || words.isEmpty()) news + words else news + ChatPart(". ") + words
        }
        return ChatMessage(
            id = message.optString("id"),
            author = text(message.optJSONObject("authorName")),
            parts = parts,
            authorId = message.optString("authorExternalChannelId"),
            role = role(message.optJSONArray("authorBadges"), isNewMember = member != null),
            paidAmount = paid?.let { text(it.optJSONObject("purchaseAmountText")) }?.orNull(),
        ).takeIf { it.id.isNotEmpty() }
    }

    private fun role(badges: JSONArray?, isNewMember: Boolean): ChatRole {
        val renderers = badges.objects().mapNotNull {
            it.optJSONObject("liveChatAuthorBadgeRenderer")
        }
        val icons = renderers.map { it.optJSONObject("icon")?.optString("iconType") }
        return when {
            "OWNER" in icons -> ChatRole.OWNER
            "MODERATOR" in icons -> ChatRole.MODERATOR
            // Each channel has its own pictures for its members.
            isNewMember || renderers.any { it.has("customThumbnail") } -> ChatRole.MEMBER
            else -> ChatRole.VIEWER
        }
    }

    internal fun parts(message: JSONObject?): List<ChatPart> {
        if (message == null) return emptyList()
        message.optString("simpleText").orNull()?.let { return listOf(ChatPart(it)) }
        return message.optJSONArray("runs").objects().map { run ->
            val emoji = run.optJSONObject("emoji") ?: return@map ChatPart(run.optString("text"))
            // For ordinary emoji the ID is the character itself. Channel emoji are pictures.
            if (emoji.optBoolean("isCustomEmoji")) {
                ChatPart(
                    emoji.optJSONArray("shortcuts")?.optString(0).orEmpty(),
                    emoji.optJSONObject("image")?.optJSONArray("thumbnails").objects()
                        .lastOrNull()?.optString("url")?.orNull(),
                )
            } else {
                ChatPart(emoji.optString("emojiId"))
            }
        }
    }

    private fun text(value: JSONObject?): String = parts(value).joinToString("") { it.text }

    private fun JSONArray?.objects(): List<JSONObject> =
        if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun post(endpoint: String, body: JSONObject): JSONObject {
        val client = JSONObject().put("clientName", "WEB")
            .put("clientVersion", YoutubeParsingHelper.getClientVersion())
            .put("hl", "en").put("gl", "US")
        body.put("context", JSONObject().put("client", client))
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
            .header("User-Agent", USER_AGENT)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return HttpDownloader.client.newCall(request).execute().use {
            if (!it.isSuccessful) throw IOException("The chat answered with error ${it.code}")
            JSONObject(it.body.string())
        }
    }

    private companion object {
        const val MAX_FAILURES = 5
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36"
    }
}
