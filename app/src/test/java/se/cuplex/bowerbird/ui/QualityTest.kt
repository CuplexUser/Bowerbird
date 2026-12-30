package se.cuplex.bowerbird.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import se.cuplex.bowerbird.source.qualityOf

class QualityTest {
    @Test
    fun ordinaryVideosAreNamedByTheirHeight() {
        assertEquals(1080, qualityOf(1920, 1080))
        assertEquals(480, qualityOf(854, 480))
        assertEquals(144, qualityOf(256, 144))
    }

    @Test
    fun otherShapesCountAsTheSizeTheyBelongTo() {
        assertEquals(1080, qualityOf(1920, 800))
        assertEquals(1080, qualityOf(1080, 1920))
        assertEquals(480, qualityOf(640, 480))
    }

    @Test
    fun withoutAWidthTheHeightCounts() = assertEquals(720, qualityOf(0, 720))
}
