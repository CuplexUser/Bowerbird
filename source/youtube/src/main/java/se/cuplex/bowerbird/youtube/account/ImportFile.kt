package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonArray
import com.grack.nanojson.JsonObject
import com.grack.nanojson.JsonParserException
import com.grack.nanojson.JsonReader
import se.cuplex.bowerbird.model.Channel
import se.cuplex.bowerbird.model.Video
import se.cuplex.bowerbird.youtube.YouTubeCatalog
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.time.Instant
import java.time.format.DateTimeParseException
import java.util.zip.ZipInputStream

/** What a file from Google Takeout, NewPipe or PipePipe contained. */
class ImportedFile(
    val channels: List<Channel>,
    /** Watched videos and when, each at most once a day. Only basic details are known. */
    val watched: List<Pair<Video, Instant>>,
    /** True when it had a watch history as a web page, whose dates depend on the language. */
    val hasHtmlHistory: Boolean,
    /** Names and sizes only, to find out why nothing was found. */
    val contents: List<String>,
)

/** Recognizes the file by its content, because Takeout translates the file names. */
class ImportFileReader(private val since: Instant) {
    private val channels = LinkedHashMap<String, Channel>()
    private val activities = ArrayList<Activity>()
    private val contents = ArrayList<String>()
    private var hasHtmlHistory = false

    fun read(input: InputStream): ImportedFile {
        val stream = BufferedInputStream(input)
        if (stream.startsWith("PK")) {
            readZip(ZipInputStream(stream))
        } else {
            readFile(stream)
        }
        return ImportedFile(channels.values.toList(), watched(), hasHtmlHistory, contents)
    }

    private fun readZip(zip: ZipInputStream) {
        while (true) {
            val entry = zip.nextEntry ?: break
            val type = entry.name.substringAfterLast('.').lowercase()
            contents += entry.name
            // An archive can also contain the user's own videos, which are large.
            if (type !in setOf("json", "csv", "html")) continue
            try {
                readFile(BufferedInputStream(KeepOpen(zip)))
            } catch (_: JsonParserException) {
                // Some other JSON file that is none of our business.
            }
        }
    }

    private fun readFile(stream: BufferedInputStream) {
        when {
            stream.startsWith("[") -> readActivities(JsonReader.from(stream))
            stream.startsWith("{") -> readNewPipe(JsonReader.from(stream))
            stream.startsWith("<") -> if ("youtube.com/watch" in stream.bufferedReader().readText()) {
                hasHtmlHistory = true
            }
            else -> stream.bufferedReader().forEachLine(::readCsvLine)
        }
    }

    /** Reads one entry at a time, because years of history don't fit in a phone's memory. */
    private fun readActivities(reader: JsonReader) {
        reader.array()
        while (reader.next()) {
            (readValue(reader) as? JsonObject)?.let(::activity)?.let(activities::add)
        }
    }

    /** The current value with everything in it. */
    private fun readValue(reader: JsonReader): Any? = when (reader.current()) {
        JsonReader.Type.OBJECT -> JsonObject().also {
            reader.`object`()
            while (reader.next()) {
                val key = reader.key()
                it[key] = readValue(reader)
            }
        }
        JsonReader.Type.ARRAY -> JsonArray().also {
            reader.array()
            while (reader.next()) it.add(readValue(reader))
        }
        else -> reader.value()
    }

    private fun activity(entry: JsonObject): Activity? {
        val at = try {
            Instant.parse(entry.getString("time") ?: return null)
        } catch (_: DateTimeParseException) {
            return null
        }
        if (at < since) return null
        // Music would drown out everything else, and ads were not the user's choice.
        if (entry.getString("header").orEmpty().contains("Music")) return null
        if (!entry.getArray("details").isNullOrEmpty()) return null
        val videoId = YouTubeCatalog.videoIdFrom(entry.getString("titleUrl").orEmpty()) ?: return null
        // Deleted videos have no channel.
        val channel = entry.getArray("subtitles")?.firstOrNull() as? JsonObject ?: return null
        val channelId = CHANNEL.find(channel.getString("url").orEmpty())?.value ?: return null
        return Activity(
            videoId, entry.getString("title").orEmpty(), channelId,
            channel.getString("name").orEmpty(), at,
        )
    }

    private fun readNewPipe(reader: JsonReader) {
        reader.`object`()
        while (reader.next()) {
            val isList = reader.key() == "subscriptions"
            val value = readValue(reader)
            if (!isList) continue
            for (entry in (value as? List<*>).orEmpty().filterIsInstance<JsonObject>()) {
                CHANNEL.find(entry.getString("url").orEmpty())?.let {
                    addChannel(it.value, entry.getString("name").orEmpty())
                }
            }
        }
    }

    private fun readCsvLine(line: String) {
        val (id, title) = CSV_CHANNEL.find(line)?.destructured ?: return
        addChannel(
            id,
            if (title.startsWith('"')) title.trim('"').replace("\"\"", "\"") else title,
        )
    }

    private fun addChannel(id: String, name: String) {
        channels["yt:$id"] = Channel("yt:$id", name)
    }

    private fun watched(): List<Pair<Video, Instant>> {
        val titles = withoutSharedWords(activities.map { it.title })
        return activities.zip(titles)
            .distinctBy { (activity) -> activity.videoId to activity.at.epochSecond / 86_400 }
            .map { (activity, title) ->
                Video(
                    "yt:${activity.videoId}", "yt:${activity.channelId}", activity.channelName,
                    title, publishedAt = null,
                    thumbnailUrl = YouTubeCatalog.thumbnail(activity.videoId),
                ) to activity.at
            }
    }

    private class Activity(
        val videoId: String,
        val title: String,
        val channelId: String,
        val channelName: String,
        val at: Instant,
    )

    /** The JSON reader and others close what they read, which would end the whole archive. */
    private class KeepOpen(input: InputStream) : FilterInputStream(input) {
        override fun close() = Unit
    }

    internal companion object {
        private val CHANNEL = Regex("UC[\\w-]{22}")
        private val CSV_CHANNEL = Regex("^\"?(UC[\\w-]{22})\"?,[^,]*,(.*)$")

        /** Whether the first characters after white space and a byte order mark are [text]. */
        private fun BufferedInputStream.startsWith(text: String): Boolean {
            mark(64)
            val start = ByteArray(64)
            var size = 0
            while (size < start.size) {
                val count = read(start, size, start.size - size)
                if (count < 0) break
                size += count
            }
            reset()
            return String(start, 0, size, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
                .startsWith(text)
        }

        /**
         * Google writes "Watched <title>" in the language of the account, before or after the
         * title. The words that most entries share are therefore not part of the titles.
         */
        fun withoutSharedWords(titles: List<String>): List<String> {
            val normal = titles.map { it.replace('\u00A0', ' ').trim() }
            if (normal.size < 5) return normal.map { it.removePrefix("Watched ") }
            val start = sharedStart(normal)
            val end = sharedStart(normal.map { it.reversed() }).reversed()
            return normal.map {
                it.removePrefix(start).removeSuffix(end).trim().ifEmpty { it }
            }
        }

        private fun sharedStart(titles: List<String>): String {
            var shared = ""
            while (true) {
                val longer = titles.filter { it.startsWith(shared) }
                    .mapNotNull { title ->
                        val space = title.indexOf(' ', shared.length)
                        if (space < 0) null else title.take(space + 1)
                    }
                    .groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return shared
                if (longer.value * 2 <= titles.size) return shared
                shared = longer.key
            }
        }
    }
}
