package se.cuplex.bowerbird.rumble

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime

/** What a video page says, apart from the streams. */
internal class RumbleVideoPage(
    val video: Video,
    val channel: Channel,
    val description: String,
    /** Rumble's embedded player uses another ID than its pages. */
    val embedId: String,
    val chatId: String?,
    /** Pictures that the channel offers for its chat, by name. */
    val emotes: Map<String, String>,
    /** Pages with similar videos, such as "category/news". */
    val categories: List<String>,
)

internal class RumbleFile(val url: String, val height: Int, val isPlaylist: Boolean)

internal class RumbleStreams(val isLive: Boolean, val hls: String?, val files: List<RumbleFile>)

/** Reads Rumble's public pages. Uses no Android code, so it can run in tests. */
internal object RumblePages {
    const val BASE = "https://rumble.com"
    private val VIDEO_PATH =
        Regex("^(?:https://rumble\\.com)?/(?:shorts/)?(?!videos\\b)(v[0-9a-z]+)(?:[-.?]|$)")
    private val CHANNEL_PATH = Regex("^(?:https://rumble\\.com)?/((?:c|user)/[^/?#]+)")

    /**
     * The videos in a list. Most lists carry complete data for Rumble's own scripts, and the rest
     * only has what is written on the page. [owner] is for lists that don't repeat whose they are.
     */
    fun videos(html: String, owner: Channel? = null): List<Video> {
        val page = parse(html)
        val items = data(page).flatMap { it.optJSONArray("items").objects() }
            .filter { it.optString("object_type") == "video" }
        val videos = if (items.isNotEmpty()) {
            items.mapNotNull(::video)
        } else {
            page.select(".videostream, .video-item").mapNotNull { video(it, owner) }
        }
        return videos.distinctBy { it.id }
    }

    /** Whether a list goes on after page [number]. */
    fun hasPage(html: String, number: Int): Boolean =
        Regex("[?&](?:amp;)?page=$number\\b").containsMatchIn(html)

    /** The channels in a list of search results or followed channels. */
    fun channels(html: String): List<Channel> {
        val page = parse(html)
        val fromData = data(page).flatMap { it.optJSONArray("items").objects() }
            .mapNotNull { item ->
                channel(item).takeIf { item.optString("object_type") in setOf("channel", "user") }
            }
        if (fromData.isNotEmpty()) return fromData.distinctBy { it.id }
        val main = page.selectFirst("main") ?: page.body()
        return main.select("a[href]").mapNotNull { link ->
            val id = channelId(link.attr("href")) ?: return@mapNotNull null
            val card = link.closest("article, li, tr, .channel-item, [data-channel-id]") ?: link
            val name = card.selectFirst(
                ".channel-item--title, .channel__name, [class*=title], [class*=name], h3, h4",
            )?.text()?.ifBlank { null } ?: link.text().ifBlank { null }
                ?: return@mapNotNull null
            Channel(
                id, name.trim(),
                card.selectFirst("img[src^=http]")?.attr("src") ?: picture(html, card),
                Regex("([\\d.,]+[KMB]?) followers", RegexOption.IGNORE_CASE).find(card.text())
                    ?.groupValues?.get(1)?.let(::count),
            )
        }.distinctBy { it.id }
    }

    /** The owner of a channel page. */
    fun channel(html: String, id: String): Channel {
        val page = parse(html)
        val name = page.selectFirst(".channel-header--title h1")?.text()
            ?: page.title().ifBlank { rawName(id) }
        return Channel(
            id, name, page.selectFirst("img.channel-header--img")?.attr("src"),
            page.selectFirst(".channel-header--title span")?.text()
                ?.substringBefore(' ')?.let(::count),
        )
    }

    fun videoPage(html: String): RumbleVideoPage {
        val page = parse(html)
        val about = page.select("script[type=application/ld+json]")
            .flatMap { json(it.data()) }.find { it.optString("@type") == "VideoObject" }
            ?: throw RumbleException("Rumble has no video at this address.")
        val embedId = Regex("/embed/(v[0-9a-z]+)").find(about.optString("embedUrl"))
            ?.groupValues?.get(1) ?: throw RumbleException("This video can't be played here.")
        val id = videoId(about.optString("url"))
            ?: throw RumbleException("Rumble sent an unexpected page.")
        val author = page.selectFirst("a.media-by--a")
        val channel = Channel(
            author?.attr("href")?.let(::channelId) ?: "rb:",
            author?.selectFirst(".media-heading-name")?.text().orEmpty(),
            picture(html, author),
            author?.selectFirst(".media-heading-num-followers")?.text()
                ?.substringBefore(' ')?.let(::count),
        )
        val tags = page.select("a.video-category-tag")
        val categories = tags.map { it.attr("href") }.filter { it.startsWith("/category/") }
        val live = page.selectFirst(".media-description-info-stream-time")?.text()
            .orEmpty().contains("Streaming now", ignoreCase = true)
        val words = page.selectFirst("[data-js=media_long_description_container]")?.let(::lines)
        return RumbleVideoPage(
            Video(
                id = id,
                channelId = channel.id,
                channelName = channel.name,
                title = about.optString("name"),
                publishedAt = instant(about.optString("uploadDate")),
                durationSeconds = seconds(about.optString("duration")),
                tags = tags.filter { "video-category-tag-tag" in it.classNames() }
                    .map { it.text().trim().lowercase() },
                category = tags.firstOrNull { it.attr("href") in categories }?.text()?.trim(),
                // For a live stream, this isn't how many are watching now.
                viewCount = about.optJSONObject("interactionStatistic")
                    ?.optLong("userInteractionCount", -1)?.takeIf { it >= 0 && !live },
                isLive = live,
                thumbnailUrl = about.optString("thumbnailUrl").ifEmpty { null },
            ),
            channel,
            words ?: about.optString("description"),
            embedId,
            Regex("RumbleChat\\(\\s*\"[^\"]*\",\\s*\"[^\"]*\",\\s*(\\d+)").find(html)
                ?.groupValues?.get(1),
            Regex("name:\"([^\"]+)\",is_subs_only:\\w+,position:\\d+,file:\"([^\"]+)\"")
                .findAll(html).associate { it.groupValues[1] to it.groupValues[2] },
            categories.map { it.removePrefix("/") },
        )
    }

    /** The streams that Rumble's embedded player would use. */
    fun streams(embedPage: String): RumbleStreams {
        val start = embedPage.indexOf("\"ua\":{")
        if (start < 0) throw RumbleException("Rumble doesn't allow playing this video here.")
        // JSONObject stops at the end of the object, so the script after it is harmless.
        val formats = JSONObject(embedPage.substring(start + 5))
        val hls = formats.optJSONObject("hls")
        val files = listOf("mp4" to false, "tar" to true).flatMap { (name, isPlaylist) ->
            val sizes = formats.optJSONObject(name) ?: return@flatMap emptyList()
            sizes.keys().asSequence().mapNotNull { size ->
                val url = sizes.optJSONObject(size)?.optString("url")?.ifEmpty { null }
                val height = size.toIntOrNull()
                if (url == null || height == null) null else RumbleFile(url, height, isPlaylist)
            }.toList()
        }
        return RumbleStreams(
            isLive = Regex("\"live\":2\\b").containsMatchIn(embedPage),
            hls = hls?.keys()?.asSequence()?.firstNotNullOfOrNull { name ->
                hls.optJSONObject(name)?.optString("url")?.ifEmpty { null }
            },
            files = files.sortedByDescending { it.height },
        )
    }

    fun videoId(url: String): String? =
        VIDEO_PATH.find(url)?.let { "rb:${it.groupValues[1]}" }

    fun channelId(url: String): String? =
        CHANNEL_PATH.find(url)?.let { "rb:${it.groupValues[1]}" }

    /** Numbers are written like "4.93K". */
    fun count(text: String): Long? {
        val match = Regex("([\\d.,]+)\\s*([KMB]?)", RegexOption.IGNORE_CASE).find(text)
            ?: return null
        val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        val factor = when (match.groupValues[2].uppercase()) {
            "K" -> 1_000
            "M" -> 1_000_000
            "B" -> 1_000_000_000
            else -> 1
        }
        return Math.round(number * factor)
    }

    private fun video(item: JSONObject): Video? {
        val by = item.optJSONObject("by") ?: return null
        val status = item.optInt("livestream_status")
        val live = item.optBoolean("live") && status == 2
        val isPlanned = !live && status != 0 || item.optBoolean("live_placeholder")
        val planned = instant(item.text("live_datetime")).takeIf { isPlanned }
        return Video(
            id = videoId(item.optString("relative_url")) ?: return null,
            channelId = channelId(by.optString("relative_url")) ?: return null,
            channelName = by.text("name") ?: by.text("title") ?: return null,
            title = item.optString("title"),
            // A planned stream counts from its start, so that no feed shows it before.
            publishedAt = planned?.takeIf { it > Instant.now() }
                ?: instant(item.text("upload_date")),
            durationSeconds = item.optLong("duration").takeIf { it > 0 },
            tags = item.optJSONArray("tags").texts(),
            viewCount = item.optLong(if (live) "watching_now" else "views", -1).takeIf { it >= 0 },
            isLive = live,
            isShort = item.optBoolean("is_short"),
            thumbnailUrl = item.text("thumb"),
        )
    }

    private fun video(item: Element, owner: Channel?): Video? {
        val link = item.select("a[href]").firstNotNullOfOrNull { videoId(it.attr("href")) }
            ?: return null
        val author = item.selectFirst("a[rel=author]")
        val channelId = author?.attr("href")?.let(::channelId) ?: owner?.id ?: return null
        val live = item.selectFirst(".videostream__status--live, .video-item--live") != null
        if (item.selectFirst(".videostream__status--upcoming, .video-item--upcoming") != null) {
            return null
        }
        val views = if (live) {
            item.selectFirst(".videostream__number, .video-item--watching")
        } else {
            item.selectFirst(".videostream__views, .video-item--views, .videostream__number")
        }
        return Video(
            id = link,
            channelId = channelId,
            channelName = author?.selectFirst(".channel__name, .ellipsis-1")?.text()
                ?: author?.text()?.ifBlank { null } ?: owner?.name.orEmpty(),
            title = item.selectFirst("h3")?.text().orEmpty(),
            publishedAt = instant(item.selectFirst("time[datetime]")?.attr("datetime")),
            durationSeconds = item.selectFirst(
                ".videostream__status--duration, .video-item--duration",
            )?.let { it.attr("data-value").ifEmpty { it.text() } }?.let(::clock),
            viewCount = views?.let { it.attr("data-value").ifEmpty { it.text() } }?.let(::count),
            isLive = live,
            thumbnailUrl = item.selectFirst("img")?.attr("src")?.ifEmpty { null },
        )
    }

    private fun channel(item: JSONObject): Channel? {
        val id = channelId(item.optString("relative_url")) ?: return null
        return Channel(
            id, item.text("name") ?: item.text("title") ?: rawName(id), item.text("thumb"),
            item.optLong("followers", -1).takeIf { it >= 0 },
        )
    }

    private fun parse(html: String): Document = Jsoup.parse(html, BASE).also {
        // Badges are drawings with a name, which isn't part of the channel's name.
        it.select("svg").remove()
    }

    private fun rawName(id: String) = id.substringAfter('/')

    /** Profile pictures are set in a style sheet, by a class that is different for each one. */
    private fun picture(html: String, author: Element?): String? {
        val name = author?.selectFirst("[class*=user-image--img--id-]")?.classNames()
            ?.find { it.startsWith("user-image--img--id-") } ?: return null
        return Regex("${Regex.escape(name)}\\s*\\{\\s*background-image:\\s*url\\(([^)]+)\\)")
            .find(html)?.groupValues?.get(1)
    }

    /** Text with its line breaks. */
    private fun lines(element: Element): String {
        val copy = element.clone()
        copy.select("template, script, style, button").remove()
        copy.select("br").forEach { it.after("\\n") }
        copy.select("p").forEach { it.after("\\n\\n") }
        return copy.text().replace("\\n", "\n").lines().joinToString("\n") { it.trim() }
            .replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun data(page: Document): List<JSONObject> =
        page.select("script[type=application/json]").flatMap { json(it.data()) }

    private fun json(text: String): List<JSONObject> = try {
        val trimmed = text.trim()
        if (trimmed.startsWith("[")) JSONArray(trimmed).objects() else listOf(JSONObject(trimmed))
    } catch (_: JSONException) {
        emptyList()
    }

    private fun instant(text: String?): Instant? = try {
        text?.ifEmpty { null }?.let { OffsetDateTime.parse(it).toInstant() }
    } catch (_: DateTimeException) {
        null
    }

    /** From a form like PT00H08M06S. */
    private fun seconds(text: String): Long? =
        Regex("PT(\\d+)H(\\d+)M(\\d+)S").find(text)?.destructured
            ?.let { (h, m, s) -> h.toLong() * 3_600 + m.toLong() * 60 + s.toLong() }
            ?.takeIf { it > 0 }

    /** From a form like 1:23:59. */
    private fun clock(text: String): Long? {
        val parts = text.trim().split(':').map { it.toLongOrNull() ?: return null }
        return parts.fold(0L) { sum, part -> sum * 60 + part }.takeIf { it > 0 }
    }

    /** Android's JSON library turns null into the text "null". */
    private fun JSONObject.text(name: String): String? =
        if (isNull(name)) null else optString(name).ifEmpty { null }
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

internal fun JSONArray?.texts(): List<String> =
    if (this == null) emptyList()
    else (0 until length()).map { optString(it) }.filter(String::isNotEmpty)
