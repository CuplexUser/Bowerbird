package se.cuplex.bowerbird.sharing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class BackupFormatTest {
    private val content = """{"app":"bowerbird","title":"Tïtle 🦢"}""" + "x".repeat(20_000)

    private fun file() = ByteArrayOutputStream().also { BackupFormat.write(content, it) }.toByteArray()

    private fun problem(file: ByteArray) =
        assertThrows(BackupException::class.java) { BackupFormat.read(file.inputStream()) }.message!!

    @Test
    fun `what is written can be read`() {
        assertEquals("BOWERBIRD", file().decodeToString(0, 9))
        assertEquals(content, BackupFormat.read(file().inputStream()))
    }

    @Test
    fun `a backup from before the format had a start of its own can be read`() {
        val old = ByteArrayOutputStream()
        GZIPOutputStream(old).use { it.write(content.toByteArray()) }
        assertEquals(content, BackupFormat.read(old.toByteArray().inputStream()))
    }

    @Test
    fun `a newer format asks for an update`() =
        assertTrue("Update the app" in problem(file().also { it[9] = 3 }))

    @Test
    fun `other files are refused`() {
        for (other in listOf("", "BOWER", "{}", "PK something else")) {
            assertTrue(other, "not a Bowerbird backup" in problem(other.toByteArray()))
        }
    }

    @Test
    fun `a damaged or incomplete file is noticed`() {
        val file = file()
        assertTrue("damaged" in problem(file.copyOf(file.size - 5)))
        assertTrue("damaged" in problem(file.copyOf(10)))
        assertTrue("damaged" in problem(file.copyOf().also { it[file.size - 7] = (it[file.size - 7] + 1).toByte() }))
    }
}
