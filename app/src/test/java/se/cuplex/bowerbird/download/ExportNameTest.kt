package se.cuplex.bowerbird.download

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportNameTest {
    @Test
    fun removesWhatFileNamesCannotContain() {
        assertEquals("AC DC Live, part 1 2.mp4", exportName("AC/DC: Live, part 1|2?"))
    }

    @Test
    fun keepsLettersOfEveryLanguage() = assertEquals("Snickra själv.mp4", exportName("Snickra själv"))

    @Test
    fun neverReturnsAnEmptyOrHugeName() {
        assertEquals("Video.mp4", exportName("???"))
        assertEquals(104, exportName("a".repeat(500)).length)
    }
}
