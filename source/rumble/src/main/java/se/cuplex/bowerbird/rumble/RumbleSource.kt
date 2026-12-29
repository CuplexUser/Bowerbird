package se.cuplex.bowerbird.rumble

import android.content.Context
import android.net.Uri
import android.webkit.WebSettings
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runInterruptible
import okhttp3.HttpUrl.Companion.toHttpUrl
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.ChatEvent
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.model.rawId
import se.cuplex.bowerbird.source.ChannelPage
import se.cuplex.bowerbird.source.OpenedVideo
import se.cuplex.bowerbird.source.Paged
import se.cuplex.bowerbird.source.SearchResult
import se.cuplex.bowerbird.source.VideoSource
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Rumble, read from its public pages. IDs are the addresses there: "rb:v6abcd" for a video, and
 * "rb:c/Name" or "rb:user/name" for a channel.
 */
@UnstableApi
class RumbleSource internal constructor(
    private val http: RumbleHttp,
    private val userAgent: () -> String,
    /** Fetches a page the way a browser does. Null in tests. */
    private val browser: (suspend (path: String) -> RumbleWebSession.Answer)?,
) : VideoSource {
    constructor(context: Context, account: RumbleAccount) : this(
        RumbleHttp { WebSettings.getDefaultUserAgent(context.applicationContext) },
        { WebSettings.getDefaultUserAgent(context.applicationContext) },
        account::browse,
    )

    override val id = "rb"
    override val name = "Rumble"

    /** The last opened pages, because the chat needs what was on them. */
    private val opened: MutableMap<String, RumbleVideoPage> = Collections.synchronizedMap(
        object : LinkedHashMap<String, RumbleVideoPage>() {
            override fun removeEldestEntry(eldest: Map.Entry<String, RumbleVideoPage>) = size > 20
        },
    )

    override suspend fun search(query: String): Paged<SearchResult> = coroutineScope {
        val address = { type: String, page: Int ->
            "https://rumble.com/search/$type".toHttpUrl().newBuilder().addQueryParameter("q", query)
                .apply { if (page > 1) addQueryParameter("page", page.toString()) }.build()
                .run { "$encodedPath?$encodedQuery" }
        }
        // Channels are an extra, so without them the videos are still worth showing.
        val channels = async {
            try {
                work(page(address("channel", 1))) { RumblePages.channels(it) }.take(3)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        val videos = videoPages(1) { address("video", it) }
        Paged(
            channels.await().map(SearchResult::OfChannel) + videos.items.map(SearchResult::OfVideo),
            videos.more?.let(::asResults),
        )
    }

    private fun asResults(more: suspend () -> Paged<Video>): suspend () -> Paged<SearchResult> = {
        val page = more()
        Paged(page.items.map(SearchResult::OfVideo), page.more?.let(::asResults))
    }

    /** Rumble's own suggestions need a browser, which is too slow while typing. */
    override suspend fun suggestions(query: String): List<String> = emptyList()

    override suspend fun channel(channelId: String): ChannelPage {
        val path = "/" + rawId(channelId)
        val html = page(path)
        val channel = work(html) { RumblePages.channel(it, channelId) }
        return ChannelPage(channel, list(html, 1, channel) { "$path?page=$it" })
    }

    override suspend fun recentUploads(channelId: String): List<Video> =
        work(page("/" + rawId(channelId))) { RumblePages.videos(it, Channel(channelId, "")) }
            // A page can show videos of others too, and planned streams come later.
            .filter { it.channelId == channelId }

    /** Rumble loads its own suggestions in a way that apps can't, so its categories have to do. */
    override suspend fun related(videoId: String): List<Video> = related(load(videoId))

    private suspend fun related(page: RumbleVideoPage): List<Video> {
        val category = page.categories.firstOrNull()
        val path = category ?: rawId(page.channel.id).ifEmpty { return emptyList() }
        return work(page("/$path")) { RumblePages.videos(it, page.channel) }
            .filter { it.id != page.video.id }
            // These pages start with live streams, which rarely go with a recorded video.
            .sortedBy { it.isLive != page.video.isLive }
    }

    override suspend fun liveNow(): Paged<Video> =
        videoPages(1) { if (it == 1) "/browse/live" else "/browse/live?page=$it" }.onlyLive()

    private fun Paged<Video>.onlyLive(): Paged<Video> =
        Paged(items.filter { it.isLive }, more?.let { load -> { load().onlyLive() } })

    override suspend fun open(
        videoId: String,
        attempt: Int,
        maxHeight: Int,
        forFile: Boolean,
    ): OpenedVideo? = coroutineScope {
        if (attempt > 1) return@coroutineScope null
        val page = load(videoId)
        val related = async {
            try {
                if (forFile) emptyList() else related(page)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        val streams = work(page("/embed/${page.embedId}/")) { RumblePages.streams(it) }
        val video = page.video.copy(isLive = streams.isLive)
        // The list with all sizes leaves the choice to the player, so a file comes from it last.
        val method = if (forFile && streams.files.isNotEmpty()) 1 - attempt else attempt
        val (media, label) = media(video, streams, method, maxHeight)
            ?: return@coroutineScope null
        OpenedVideo(video, page.channel, page.description, related.await(), media, label)
    }

    private fun media(
        video: Video,
        streams: RumbleStreams,
        method: Int,
        maxHeight: Int,
    ): Pair<MediaSource, String>? {
        val http = DefaultHttpDataSource.Factory().setUserAgent(userAgent())
            .setAllowCrossProtocolRedirects(true)
            .setDefaultRequestProperties(mapOf("Referer" to "${RumblePages.BASE}/"))
        fun item(url: String) = MediaItem.Builder().setMediaId(video.id).setUri(url)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(video.title).setArtist(video.channelName)
                    .setArtworkUri(video.thumbnailUrl?.let(Uri::parse)).build(),
            ).build()
        val hls = streams.hls
        val file = streams.files.firstOrNull { it.height <= maxHeight }
            ?: streams.files.lastOrNull()
        if (method == 0 && hls != null) {
            return HlsMediaSource.Factory(http).createMediaSource(item(hls)) to "HLS"
        }
        if (file == null) return null
        val media = if (file.isPlaylist) {
            // The address doesn't look like a playlist, so say what it is.
            HlsMediaSource.Factory(http).createMediaSource(
                item(file.url).buildUpon()
                    .setMimeType(MimeTypes.APPLICATION_M3U8).build(),
            )
        } else {
            ProgressiveMediaSource.Factory(http).createMediaSource(item(file.url))
        }
        return media to "Direct ${file.height}p"
    }

    override fun chat(videoId: String): Flow<ChatEvent> = flow {
        val page = opened[videoId] ?: load(videoId)
        val chatId = page.chatId ?: throw RumbleException("This stream has no chat.")
        // Quiet chats send a sign of life about once a minute.
        val patient = http.client.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
        emitAll(RumbleChat(patient, chatId, rawId(page.channel.id), page.emotes).events())
    }

    /** What sending a chat message needs to know. */
    internal suspend fun chatId(videoId: String): String? =
        (opened[videoId] ?: load(videoId)).chatId

    override fun webUrl(videoId: String) = "${RumblePages.BASE}/${rawId(videoId)}"

    override fun videoIdFrom(url: String): String? =
        LINK.find(url)?.let { "rb:${it.groupValues[1]}" }

    private suspend fun load(videoId: String): RumbleVideoPage =
        work(page("/" + rawId(videoId))) { RumblePages.videoPage(it) }.also { opened[videoId] = it }

    private suspend fun videoPages(number: Int, path: (Int) -> String): Paged<Video> =
        list(page(path(number)), number, null, path)

    private suspend fun list(
        html: String,
        number: Int,
        owner: Channel?,
        path: (Int) -> String,
    ): Paged<Video> = work(html) {
        val videos = RumblePages.videos(html, owner)
        val hasMore = videos.isNotEmpty() && RumblePages.hasPage(html, number + 1)
        Paged(
            videos,
            if (hasMore) ({ list(page(path(number + 1)), number + 1, owner, path) }) else null,
        )
    }

    /** Most pages answer plain requests. Some only answer browsers. */
    private suspend fun page(path: String): String {
        val (status, body) = runInterruptible(Dispatchers.IO) { http.get(path) }
        if (status in 200..299) return body
        if (status == 404 || status == 410) throw RumbleException("Rumble no longer has this page.")
        if (status != 403 || browser == null) {
            throw RumbleException("Rumble answered with error $status.")
        }
        val answer = browser(path)
        if (answer.status == 403) throw RumbleCheckException()
        if (answer.status !in 200..299) {
            throw RumbleException("Rumble answered with error ${answer.status}.")
        }
        return answer.body
    }

    /** Reading a page takes a while, so it must not hold up the screen. */
    private suspend fun <T> work(html: String, block: (String) -> T): T =
        runInterruptible(Dispatchers.Default) { block(html) }

    private companion object {
        val LINK = Regex("rumble\\.com/(?:shorts/|share/)?(?!videos\\b)(v[0-9a-z]+)(?:[-.?/#]|$)")
    }
}
