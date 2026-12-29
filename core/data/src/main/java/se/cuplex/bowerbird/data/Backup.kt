package se.cuplex.bowerbird.data

import org.json.JSONArray
import org.json.JSONObject
import se.cuplex.bowerbird.model.Reaction
import java.time.Instant

/** What a backup file holds of the database. Accounts are never part of it. */
internal class Backup(
    val channels: List<ChannelRow>,
    val videos: List<VideoRow>,
    val events: List<EventRow>,
    val positions: List<PositionRow>,
    val impressions: List<ImpressionRow>,
    val playlists: List<PlaylistRow>,
    val playlistItems: List<PlaylistItemRow>,
    val searches: List<SearchRow>,
    /** In their order. Null when the backup is from before there was a Nest. */
    val nest: List<NestRow>?,
) {
    fun toJson(): JSONObject = JSONObject()
        .put(
            "channels",
            channels.toArray {
                put("id", it.id).put("name", it.name).putOpt("avatar", it.avatarUrl)
                    .putOpt("subscribers", it.subscriberCount)
                    .putOpt("subscribedAt", it.subscribedAt?.toEpochMilli())
                    .put("blocked", it.isBlocked)
            },
        )
        .put(
            "videos",
            videos.toArray {
                put("id", it.id).put("channelId", it.channelId).put("channel", it.channelName)
                    .put("title", it.title).putOpt("publishedAt", it.publishedAt?.toEpochMilli())
                    .putOpt("seconds", it.durationSeconds).put("tags", JSONArray(it.tags))
                    .putOpt("category", it.category).putOpt("views", it.viewCount)
                    .put("short", it.isShort).putOpt("thumbnail", it.thumbnailUrl)
            },
        )
        .put(
            "events",
            events.toArray {
                put("videoId", it.videoId).put("at", it.at.toEpochMilli())
                    .putOpt("watched", it.watchedSeconds).put("reaction", it.reaction.name)
            },
        )
        .put(
            "positions",
            positions.toArray {
                put("videoId", it.videoId).put("ms", it.positionMs)
                    .put("at", it.updatedAt.toEpochMilli())
            },
        )
        .put(
            "impressions",
            impressions.toArray {
                put("videoId", it.videoId).put("channelId", it.channelId)
                    .put("at", it.at.toEpochMilli()).putOpt("position", it.position)
                    .putOpt("features", Converters().featuresToText(it.features))
            },
        )
        .put(
            "playlists",
            playlists.toArray { playlist ->
                put("id", playlist.id).put("name", playlist.name)
                    .put("at", playlist.createdAt.toEpochMilli())
                    .putOpt("from", playlist.importedFrom)
                    .put(
                        "videos",
                        JSONArray(
                            playlistItems.filter { it.playlistId == playlist.id }
                                .map { it.videoId },
                        ),
                    )
            },
        )
        .put(
            "searches",
            searches.toArray {
                put("kind", it.kind.name).put("text", it.text).put("at", it.at.toEpochMilli())
            },
        )
        .putOpt(
            "nest",
            nest?.toArray {
                put("id", it.id).put("name", it.name).putOpt("avatar", it.avatarUrl)
                    .putOpt("subscribers", it.subscriberCount)
            },
        )

    companion object {
        /** Throws a JSONException if anything that matters is missing. */
        fun read(saved: JSONObject): Backup {
            val now = Instant.now()
            // Backups from before version 0.3.0 have none.
            val playlists = if (saved.has("playlists")) saved.rows("playlists") { this } else emptyList()
            // Older backups have none.
            val searches = if (saved.has("searches")) saved.rows("searches") { this } else emptyList()
            return Backup(
                saved.rows("channels") {
                    ChannelRow(
                        getString("id"), getString("name"), text("avatar"), number("subscribers"),
                        number("subscribedAt")?.let(Instant::ofEpochMilli), optBoolean("blocked"),
                    )
                },
                saved.rows("videos") {
                    val tags = optJSONArray("tags") ?: JSONArray()
                    VideoRow(
                        getString("id"), getString("channelId"), getString("channel"),
                        getString("title"), number("publishedAt")?.let(Instant::ofEpochMilli),
                        number("seconds"), List(tags.length(), tags::getString), text("category"),
                        number("views"), isLive = false, isShort = optBoolean("short"),
                        thumbnailUrl = text("thumbnail"), updatedAt = now, discoveredAt = null,
                    )
                },
                saved.rows("events") {
                    EventRow(
                        0, getString("videoId"), Instant.ofEpochMilli(getLong("at")),
                        number("watched"),
                        Reaction.entries.find { it.name == optString("reaction") } ?: Reaction.NONE,
                    )
                },
                saved.rows("positions") {
                    PositionRow(
                        getString("videoId"), getLong("ms"), Instant.ofEpochMilli(getLong("at")),
                    )
                },
                saved.rows("impressions") {
                    ImpressionRow(
                        0, getString("videoId"), getString("channelId"),
                        Instant.ofEpochMilli(getLong("at")), number("position")?.toInt(),
                        Converters().textToFeatures(text("features")),
                    )
                },
                playlists.map {
                    PlaylistRow(
                        it.getLong("id"), it.getString("name"),
                        Instant.ofEpochMilli(it.getLong("at")), it.text("from"),
                    )
                },
                playlists.flatMap {
                    val videos = it.getJSONArray("videos")
                    List(videos.length()) { index ->
                        PlaylistItemRow(it.getLong("id"), videos.getString(index), index)
                    }
                },
                searches.mapNotNull {
                    val kind = SearchKind.entries.find { kind -> kind.name == it.getString("kind") }
                        ?: return@mapNotNull null
                    SearchRow(kind, it.getString("text"), Instant.ofEpochMilli(it.getLong("at")))
                },
                if (!saved.has("nest")) null else saved.rows("nest") { this }.mapIndexed { index, it ->
                    NestRow(
                        it.getString("id"), it.getString("name"), it.text("avatar"),
                        it.number("subscribers"), index,
                    )
                },
            )
        }

        private fun <T> List<T>.toArray(write: JSONObject.(T) -> Unit) =
            JSONArray(map { row -> JSONObject().apply { write(row) } })

        private fun <T> JSONObject.rows(name: String, read: JSONObject.() -> T): List<T> {
            val rows = getJSONArray(name)
            return List(rows.length()) { rows.getJSONObject(it).read() }
        }

        private fun JSONObject.text(name: String) = if (has(name)) getString(name) else null

        private fun JSONObject.number(name: String) = if (has(name)) getLong(name) else null
    }
}
