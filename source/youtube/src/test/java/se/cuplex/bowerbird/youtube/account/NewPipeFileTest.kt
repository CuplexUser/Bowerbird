package se.cuplex.bowerbird.youtube.account

import com.grack.nanojson.JsonParserException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NewPipeFileTest {
    private fun read(text: String) = NewPipeFile.subscriptions(text.byteInputStream())

    @Test
    fun `only the YouTube channels are read, each of them once`() {
        val id = "UC" + "a".repeat(22)
        val cats = """{"service_id":0,"url":"https://www.youtube.com/channel/$id","name":"Cats"}"""
        val channels = read(
            """{"app_version":"1","subscriptions":[$cats,$cats,
                {"service_id":1,"url":"https://soundcloud.com/x","name":"Other"}]}""",
        )
        assertEquals("yt:$id", channels.single().id)
        assertEquals("Cats", channels.single().name)
    }

    @Test
    fun `other files have no subscriptions or are refused`() {
        assertEquals(emptyList<Any>(), read("""{"playlists":[]}"""))
        assertThrows(JsonParserException::class.java) { read("Channel Id,Channel Url,Channel Title") }
    }
}
