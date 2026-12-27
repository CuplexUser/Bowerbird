package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.youtube.YouTubeCatalog
import se.cuplex.bowerbird.youtube.io
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.concurrent.ConcurrentHashMap

/** Reads the user's own YouTube account through the official YouTube Data API. */
class YouTubeAccount {
    private val api = GoogleApi()

    /** The name of the user's own channel, or null for an account without one. */
    suspend fun channelName(token: String): String? =
        api.get("$API/channels?part=snippet&mine=true".toHttpUrl(), token).getArray("items")
            .orEmpty().filterIsInstance<JsonObject>().firstOrNull()
            ?.getObject("snippet")?.getString("title")

    suspend fun subscriptions(token: String): List<Channel> = buildList {
        val url = "$API/subscriptions?part=snippet&mine=true&maxResults=$PAGE".toHttpUrl()
        forEachItem(url, token, limit = Int.MAX_VALUE) { item ->
            val snippet = item.getObject("snippet")
            val id = snippet?.getObject("resourceId")?.getString("channelId")
            if (id != null) add(Channel("yt:$id", snippet.getString("title").orEmpty(), picture(snippet)))
        }
    }.distinctBy { it.id }

    /** The most recent likes and when each was given. */
    suspend fun likes(token: String, limit: Int): List<Pair<Video, Instant>> {
        val likedAt = LinkedHashMap<String, Instant>()
        // "LL" is the playlist that YouTube keeps liked videos in.
        val url = "$API/playlistItems?part=snippet&playlistId=LL&maxResults=$PAGE".toHttpUrl()
        try {
            forEachItem(url, token, limit) { item ->
                val snippet = item.getObject("snippet")
                val id = snippet?.getObject("resourceId")?.getString("videoId")
                val at = snippet?.getString("publishedAt")?.let(::instant)
                if (id != null && at != null) likedAt[id] = at
            }
        } catch (e: GoogleApiException) {
            if (e.status != 404) throw e // An account without likes has no such playlist.
        }
        return videos(token, likedAt.keys).map { it to likedAt.getValue(it.id.drop(3)) }
    }

    /** IDs and names of the playlists that the user made, with the plain IDs of their videos. */
    suspend fun playlists(token: String): List<Triple<String, String, List<String>>> {
        val names = LinkedHashMap<String, String>()
        val url = "$API/playlists?part=snippet&mine=true&maxResults=$PAGE".toHttpUrl()
        forEachItem(url, token, limit = Int.MAX_VALUE) { item ->
            item.getString("id")?.let {
                names[it] = item.getObject("snippet")?.getString("title").orEmpty()
            }
        }
        return names.map { (id, name) ->
            val videos = ArrayList<String>()
            val items = "$API/playlistItems?part=contentDetails&maxResults=$PAGE".toHttpUrl()
                .newBuilder().addQueryParameter("playlistId", id).build()
            forEachItem(items, token, limit = Int.MAX_VALUE) { item ->
                item.getObject("contentDetails")?.getString("videoId")?.let(videos::add)
            }
            Triple(id, name, videos)
        }
    }

    /** Full details, by plain YouTube ID. Deleted and private videos are left out. */
    suspend fun videos(token: String, ids: Collection<String>): List<Video> =
        ids.distinct().chunked(PAGE).flatMap { batch ->
            val url = "$API/videos?part=snippet,contentDetails,statistics,liveStreamingDetails".toHttpUrl().newBuilder()
                .addQueryParameter("id", batch.joinToString(",")).build()
            api.get(url, token).getArray("items").orEmpty()
                .filterIsInstance<JsonObject>().mapNotNull(::video)
        }

    private val chatIds = ConcurrentHashMap<String, String>()

    /** Writes in the chat of a live stream, for everyone to see, as the user's channel. */
    suspend fun sendChat(token: String, videoId: String, text: String) {
        val chatId = chatIds[videoId] ?: api.get(
            "$API/videos?part=liveStreamingDetails&id=$videoId".toHttpUrl(), token,
        ).getArray("items").orEmpty().filterIsInstance<JsonObject>().firstOrNull()
            ?.getObject("liveStreamingDetails")?.getString("activeLiveChatId")
            ?.also { chatIds[videoId] = it }
            ?: throw IOException("This stream has no open chat.")
        val message = JsonObject.builder().`object`("snippet")
            .value("liveChatId", chatId).value("type", "textMessageEvent")
            .`object`("textMessageDetails").value("messageText", text).end()
            .end().done()
        api.post(
            "$API/liveChat/messages?part=snippet".toHttpUrl(), JsonWriter.string(message), token,
        )
    }

    /** Takes back every permission the user gave the app. */
    suspend fun revoke(token: String) = io {
        val body = FormBody.Builder().add("token", token).build()
        val request = Request.Builder().url("https://oauth2.googleapis.com/revoke").post(body)
        api.client.newCall(request.build()).execute().use {
            if (!it.isSuccessful) throw GoogleApi.error(it.code, it.body.string())
        }
    }

    private suspend fun forEachItem(
        url: HttpUrl,
        token: String,
        limit: Int,
        action: (JsonObject) -> Unit,
    ) {
        var count = 0
        var page: String? = null
        do {
            val answer = api.get(
                url.newBuilder().apply { page?.let { addQueryParameter("pageToken", it) } }.build(),
                token,
            )
            val items = answer.getArray("items").orEmpty().filterIsInstance<JsonObject>()
            items.forEach(action)
            count += items.size
            page = answer.getString("nextPageToken")
        } while (page != null && items.isNotEmpty() && count < limit)
    }

    internal companion object {
        private const val API = "https://www.googleapis.com/youtube/v3"
        private const val PAGE = 50

        /** The API gives numbers, but the rest of YouTube names its categories. */
        private val CATEGORIES = mapOf(
            "1" to "Film & Animation", "2" to "Autos & Vehicles", "10" to "Music",
            "15" to "Pets & Animals", "17" to "Sports", "19" to "Travel & Events",
            "20" to "Gaming", "22" to "People & Blogs", "23" to "Comedy",
            "24" to "Entertainment", "25" to "News & Politics", "26" to "Howto & Style",
            "27" to "Education", "28" to "Science & Technology",
            "29" to "Nonprofits & Activism",
        )

        fun video(item: JsonObject): Video? {
            val id = item.getString("id") ?: return null
            val snippet = item.getObject("snippet") ?: return null
            val channelId = snippet.getString("channelId") ?: return null
            return Video(
                id = "yt:$id",
                channelId = "yt:$channelId",
                channelName = snippet.getString("channelTitle").orEmpty(),
                title = snippet.getString("title").orEmpty(),
                // A planned stream counts from its start, so that no feed shows it before.
                publishedAt = (
                    item.getObject("liveStreamingDetails")?.getString("scheduledStartTime")
                        ?.takeIf { snippet.getString("liveBroadcastContent") == "upcoming" }
                        ?: snippet.getString("publishedAt")
                    )?.let(::instant),
                durationSeconds = item.getObject("contentDetails")?.getString("duration")
                    ?.let(::seconds)?.takeIf { it > 0 },
                tags = snippet.getArray("tags").orEmpty().filterIsInstance<String>(),
                category = CATEGORIES[snippet.getString("categoryId")],
                viewCount = item.getObject("statistics")?.getString("viewCount")?.toLongOrNull(),
                isLive = snippet.getString("liveBroadcastContent") == "live",
                thumbnailUrl = YouTubeCatalog.thumbnail(id),
            )
        }

        private fun picture(snippet: JsonObject): String? {
            val sizes = snippet.getObject("thumbnails") ?: return null
            return (sizes.getObject("medium") ?: sizes.getObject("default"))?.getString("url")
        }

        private fun instant(text: String): Instant? = try {
            Instant.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }

        private fun seconds(text: String): Long? = try {
            Duration.parse(text).seconds
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
