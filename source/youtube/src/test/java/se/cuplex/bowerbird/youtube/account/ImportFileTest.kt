package se.cuplex.bowerbird.youtube.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportFileTest {
    private val since = Instant.parse("2026-11-26T00:00:00Z")
    private val channel = "UC" + "a".repeat(22)

    private fun read(text: String) = read(text.toByteArray())
    private fun read(bytes: ByteArray) = ImportFileReader(since).read(ByteArrayInputStream(bytes))

    private fun entry(
        id: String,
        title: String,
        time: String = "2026-12-20T10:00:00.123Z",
        header: String = "YouTube",
        extra: String = "",
    ) = """{"header":"$header","title":"$title","titleUrl":"https://www.youtube.com/watch?v\u003d$id",
        "subtitles":[{"name":"Someone","url":"https://www.youtube.com/channel/$channel"}],
        "time":"$time","products":["YouTube"]$extra}"""

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, text) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
            }
        }
        return bytes.toByteArray()
    }

    @Test
    fun `watch history keeps recent videos the user chose`() {
        val file = read(
            listOf(
                entry("aaaaaaaaaaa", "Watched One"),
                entry("bbbbbbbbbbb", "Watched Too old", time = "2026-10-01T10:00:00Z"),
                entry("ccccccccccc", "Watched Song", header = "YouTube Music"),
                entry("ddddddddddd", "Watched Ad", extra = ""","details":[{"name":"From Google Ads"}]"""),
                entry("aaaaaaaaaaa", "Watched One", time = "2026-12-20T12:00:00Z"),
                """{"header":"YouTube","title":"Searched for cats","time":"2026-12-20T10:00:00Z",
                    "titleUrl":"https://www.youtube.com/results?search_query=cats"}""",
                """{"header":"YouTube","title":"Watched a video that has been removed",
                    "titleUrl":"https://www.youtube.com/watch?v=eeeeeeeeeee","time":"2026-12-20T10:00:00Z"}""",
            ).joinToString(",", "[", "]"),
        )
        val (video, at) = file.watched.single()
        assertEquals("yt:aaaaaaaaaaa", video.id)
        assertEquals("yt:$channel", video.channelId)
        assertEquals("One", video.title)
        assertEquals(Instant.parse("2026-12-20T10:00:00.123Z"), at)
    }

    @Test
    fun `the word for watched is removed in any language`() {
        val names = listOf("Rust in 100 seconds", "How to cook", "Chess", "Why birds sing", "News")
        for ((before, after) in listOf("Watched " to "", "Har tittat på\u00A0" to "", "" to " angesehen")) {
            assertEquals(names, ImportFileReader.withoutSharedWords(names.map { before + it + after }))
        }
    }

    @Test
    fun `subscriptions come from Takeout with translated file names and from NewPipe`() {
        val csv = "Kanal-id,Kanalens webbadress,Kanalens namn\n" +
            "$channel,http://www.youtube.com/channel/$channel,\"Cats, \"\"dogs\"\" and more\"\n"
        val takeout = read(
            zip(
                "Takeout/YouTube/prenumerationer/prenumerationer.csv" to csv,
                "Takeout/YouTube/videor/film.mp4" to "[not json",
                "Takeout/YouTube/annat.json" to "[broken",
                "Takeout/YouTube/historik/visningshistorik.json" to "[${entry("aaaaaaaaaaa", "Watched One")}]",
            ),
        )
        assertEquals("Cats, \"dogs\" and more", takeout.channels.single().name)
        assertEquals("yt:$channel", takeout.channels.single().id)
        assertEquals(1, takeout.watched.size)

        val newPipe = read(
            """{"app_version":"1","subscriptions":[
                {"service_id":0,"url":"https://www.youtube.com/channel/$channel","name":"Cats"},
                {"service_id":1,"url":"https://soundcloud.com/x","name":"Other"}]}""",
        )
        assertEquals("Cats", newPipe.channels.single().name)
    }

    @Test
    fun `a history that is a web page is recognized`() {
        val page = "<html><a href=\"https://www.youtube.com/watch?v=aaaaaaaaaaa\">One</a></html>"
        assertTrue(read(zip("Takeout/historik.html" to page)).hasHtmlHistory)
    }
}
