package se.cuplex.bowerbird.youtube

import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonWriter
import okhttp3.Request
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.utils.Utils
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfo
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.comments.CommentsInfo
import org.schabi.newpipe.extractor.comments.CommentsInfoItem
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.search.filter.YoutubeFilters
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.w3c.dom.Element
import org.w3c.dom.Node
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.source.ChannelPage
import se.cuplex.bowerbird.source.Comment
import se.cuplex.bowerbird.source.Paged
import se.cuplex.bowerbird.source.SearchResult
import se.cuplex.bowerbird.source.Upcoming
import org.schabi.newpipe.extractor.MultiInfoItemsCollector
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeLockupStreamInfoItemExtractor
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamInfoItemExtractor
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import javax.xml.parsers.DocumentBuilderFactory

/** Search, channels and upload lists. Blocks, and uses no Android code so it can run in tests. */
internal class YouTubeCatalog {
    private val youtube = ServiceList.YouTube

    fun search(query: String): Paged<SearchResult> {
        val factory = youtube.searchQHFactory
        val everything = factory.availableContentFilter.filterGroups
            .flatMap { it.filterItems.asList() }.first { it.name == YoutubeFilters.ALL }
        val handler = factory.fromQuery(query, listOf(everything), null)
        val info = SearchInfo.getInfo(youtube, handler)
        return page(info.relatedItems, info.nextPage, ::searchResult) {
            SearchInfo.getMoreItems(youtube, handler, it).let { more -> more.items to more.nextPage }
        }
    }

    fun suggestions(query: String): List<String> =
        youtube.suggestionExtractor.suggestionList(query)

    fun channel(id: String): ChannelPage {
        val url = "$BASE/channel/$id"
        val info = ChannelInfo.getInfo(youtube, url)
        val channel = Channel(
            "yt:$id", info.name, info.avatarUrl.orNull(),
            info.subscriberCount.takeIf { it >= 0 }, info.description.orNull(),
        )
        // Items in a channel's own list don't repeat whose they are.
        val convert = { item: StreamInfoItem -> video(item, channel) }
        val uploads = page(info.relatedItems, info.nextPage, convert) {
            ChannelInfo.getMoreItems(youtube, url, it).let { more -> more.items to more.nextPage }
        }
        return ChannelPage(channel, uploads)
    }

    /** The channel's RSS feed: the 15 newest uploads with exact dates in one small request. */
    fun feed(id: String): List<Video> {
        val request = Request.Builder().url("$BASE/feeds/videos.xml?channel_id=$id").build()
        val document = HttpDownloader.client.newCall(request).execute().use {
            check(it.isSuccessful) { "YouTube feed answered HTTP ${it.code}" }
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(it.body.byteStream())
        }
        val entries = document.getElementsByTagName("entry")
        return (0 until entries.length).map { index ->
            val entry = entries.item(index) as Element
            val videoId = entry.text("yt:videoId")!!
            Video(
                id = "yt:$videoId",
                channelId = "yt:$id",
                channelName = entry.text("name").orEmpty(),
                title = entry.text("title").orEmpty(),
                publishedAt = OffsetDateTime.parse(entry.text("published")).toInstant(),
                viewCount = entry.first("media:statistics")?.getAttribute("views")?.toLongOrNull(),
                isShort = "/shorts/" in entry.first("link")?.getAttribute("href").orEmpty(),
                thumbnailUrl = thumbnail(videoId),
            )
        }
    }

    /** Streams that haven't started are the first ones on the Live page of a channel. */
    fun upcoming(id: String): List<Upcoming> {
        // The start is only there as text. This asks for it in UTC and as day/month/year.
        val language = Localization("en", "GB")
        val body = YoutubeParsingHelper.prepareDesktopJsonBuilder(language, ContentCountry("GB"))
            .value("browseId", id).value("params", LIVE_PAGE).done()
        val answer = YoutubeParsingHelper.getJsonPostResponse(
            "browse", JsonWriter.string(body).toByteArray(), language,
        )
        return upcoming(id, answer)
    }

    internal fun upcoming(id: String, answer: JsonObject): List<Upcoming> {
        val name = answer.getObject("metadata").getObject("channelMetadataRenderer")
            .getString("title").orEmpty()
        val tabs = answer.getObject("contents").getObject("twoColumnBrowseResultsRenderer")
            .getArray("tabs").filterIsInstance<JsonObject>().map { it.getObject("tabRenderer") }
        // A channel without streams has no such page, and YouTube answers with another one.
        val items = tabs.firstOrNull { it.getBoolean("selected") }
            ?.getObject("content")?.getObject("richGridRenderer")?.getArray("contents").orEmpty()
        return items.filterIsInstance<JsonObject>().mapNotNull { item ->
            val lockup = item.getObject("richItemRenderer").getObject("content")
                .getObject("lockupViewModel")
            val videoId = lockup.getString("contentId") ?: return@mapNotNull null
            val details = lockup.getObject("metadata").getObject("lockupMetadataViewModel")
            val facts = details.getObject("metadata").getObject("contentMetadataViewModel")
                .getArray("metadataRows").filterIsInstance<JsonObject>()
                .flatMap { it.getArray("metadataParts").filterIsInstance<JsonObject>() }
                .mapNotNull { it.getObject("text").getString("content") }
            val start = facts.firstNotNullOfOrNull { SCHEDULED.find(it) }
                ?: return@mapNotNull null
            Upcoming(
                Video(
                    id = "yt:$videoId",
                    channelId = "yt:$id",
                    channelName = name,
                    title = details.getObject("title").getString("content").orEmpty(),
                    publishedAt = null,
                    thumbnailUrl = thumbnail(videoId),
                ),
                LocalDateTime.parse(start.groupValues[1], START).toInstant(ZoneOffset.UTC),
                facts.firstNotNullOfOrNull { WAITING.find(it) }
                    ?.let { Utils.mixedNumberWordToLong(it.groupValues[1].replace(",", "")) },
            )
        }.sortedBy { it.startsAt }
    }

    /** The list next to a video, without loading the video itself. */
    fun related(videoId: String): List<Video> {
        val body = YoutubeParsingHelper
            .prepareDesktopJsonBuilder(youtube.localization, youtube.contentCountry)
            .value("videoId", videoId).done()
        val answer = YoutubeParsingHelper.getJsonPostResponse(
            "next", JsonWriter.string(body).toByteArray(), youtube.localization,
        )
        val items = answer.getObject("contents")?.getObject("twoColumnWatchNextResults")
            ?.getObject("secondaryResults")?.getObject("secondaryResults")?.getArray("results")
        val collector = MultiInfoItemsCollector(youtube.serviceId)
        val dates = youtube.getTimeAgoParser(youtube.localization)
        for (item in items.orEmpty().filterIsInstance<JsonObject>()) {
            val lockup = item.getObject("lockupViewModel")
            val old = item.getObject("compactVideoRenderer")
            if (lockup?.getString("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO") {
                collector.commit(YoutubeLockupStreamInfoItemExtractor(lockup, dates))
            } else if (old != null) {
                collector.commit(YoutubeStreamInfoItemExtractor(old, dates))
            }
        }
        return collector.items.mapNotNull { video(it) }
    }

    /** YouTube's own page of live streams. It has no further pages. */
    fun liveNow(): Paged<Video> {
        val kiosk = youtube.kioskList.getExtractorById("Recommended Lives", null)
        kiosk.fetchPage()
        val videos = kiosk.initialPage.items.mapNotNull { video(it) }.filter { it.isLive }
        return Paged(videos.distinctBy { it.id }.sortedByDescending { it.viewCount ?: 0 }, null)
    }

    /** The most popular comments first. Null when they are turned off. */
    fun comments(videoId: String): Paged<Comment>? {
        val url = "$BASE/watch?v=$videoId"
        val extractor = youtube.getCommentsExtractor(url)
        extractor.fetchPage()
        if (extractor.isCommentsDisabled) return null
        val first = extractor.initialPage
        return comments(url, first.items, first.nextPage)
    }

    private fun comments(url: String, items: List<CommentsInfoItem>, next: Page?): Paged<Comment> =
        page(items, next, { comment(url, it) }) {
            CommentsInfo.getMoreItems(youtube, url, it).let { more -> more.items to more.nextPage }
        }

    private fun comment(url: String, item: CommentsInfoItem): Comment? {
        val replies = item.replies?.takeIf(Page::isValid)
        return Comment(
            id = item.commentId ?: return null,
            author = Channel(
                "yt:${item.uploaderId.orEmpty()}", item.uploaderName.orEmpty(),
                item.uploaderAvatarUrl.orNull(),
            ),
            html = item.commentText?.content.orEmpty(),
            publishedAt = item.uploadDate?.offsetDateTime()?.toInstant(),
            likeCount = item.likeCount.takeIf { it >= 0 }?.toLong(),
            isPinned = item.isPinned,
            isLikedByCreator = item.isHeartedByUploader,
            replyCount = item.replyCount.coerceAtLeast(0),
            replies = replies?.let { page ->
                {
                    io {
                        val more = CommentsInfo.getMoreItems(youtube, url, page)
                        comments(url, more.items, more.nextPage)
                    }
                }
            },
        )
    }

    fun video(item: InfoItem, owner: Channel? = null): Video? {
        if (item !is StreamInfoItem) return null
        val videoId = videoIdFrom(item.url) ?: return null
        val channelId = owner?.id
            ?: CHANNEL.find(item.uploaderUrl.orEmpty())?.let { "yt:${it.groupValues[1]}" }
            ?: return null
        val live = item.streamType == StreamType.LIVE_STREAM
        return Video(
            id = "yt:$videoId",
            channelId = channelId,
            channelName = owner?.name ?: item.uploaderName.orEmpty(),
            title = item.name,
            publishedAt = item.uploadDate?.offsetDateTime()?.toInstant(),
            durationSeconds = item.duration.takeIf { it > 0 },
            viewCount = item.viewCount.takeIf { it >= 0 },
            isLive = live,
            isShort = item.isShortFormContent || "/shorts/" in item.url,
            thumbnailUrl = thumbnail(videoId),
        )
    }

    private fun searchResult(item: InfoItem): SearchResult? = when (item) {
        is ChannelInfoItem -> CHANNEL.find(item.url)?.let {
            SearchResult.OfChannel(
                Channel(
                    "yt:${it.groupValues[1]}", item.name, item.thumbnailUrl.orNull(),
                    item.subscriberCount.takeIf { count -> count >= 0 },
                    item.description.orNull(),
                ),
            )
        }
        else -> video(item)?.let(SearchResult::OfVideo)
    }

    private fun <I, T : Any> page(
        items: List<I>,
        next: Page?,
        convert: (I) -> T?,
        load: (Page) -> Pair<List<I>, Page?>,
    ): Paged<T> = Paged(
        items.mapNotNull(convert),
        next?.takeIf(Page::isValid)?.let { page ->
            {
                val (moreItems, morePage) = io { load(page) }
                page(moreItems, morePage, convert, load)
            }
        },
    )

    private fun Element.first(tag: String): Element? = getElementsByTagName(tag).item(0) as? Element

    private fun Element.text(tag: String): String? = first(tag)?.let(Node::getTextContent)

    companion object {
        const val BASE = "https://www.youtube.com"

        /** Asks for the Live page of a channel. */
        private const val LIVE_PAGE = "EgdzdHJlYW1z8gYECgJ6AA%3D%3D"
        private val SCHEDULED = Regex("^Scheduled for (\\d{1,2}/\\d{1,2}/\\d{4}, \\d{1,2}:\\d{2})$")
        private val START = DateTimeFormatter.ofPattern("d/M/uuuu, H:mm")
        private val WAITING = Regex("^([\\d.,]+[KM]?) waiting$")
        private val CHANNEL = Regex("channel/(UC[\\w-]{22})")
        private val VIDEO = Regex(
            "(?:youtube\\.com/(?:watch\\?(?:[^#]*&)?v=|live/|shorts/|embed/)|youtu\\.be/)" +
                "([\\w-]{11})",
        )

        fun videoIdFrom(url: String): String? = VIDEO.find(url)?.groupValues?.get(1)

        /** 4:3 with black bars, but unlike the larger sizes it exists for every video. */
        fun thumbnail(videoId: String) = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
    }
}

internal fun String?.orNull(): String? = this?.takeIf(String::isNotBlank)
