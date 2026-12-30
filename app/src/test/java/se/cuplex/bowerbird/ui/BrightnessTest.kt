package se.cuplex.bowerbird.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrightnessTest {
    @Test
    fun startsAtWhatThePhoneIsSetTo() {
        for (light in listOf(0.05f, 0.5f, 1f)) {
            assertEquals(light, Brightness.lightOf(Brightness.levelOf(light)), 0.001f)
        }
    }

    @Test
    fun neverGoesCompletelyDark() {
        assertEquals(Brightness.LOWEST, Brightness.levelOf(0f), 0f)
        assertTrue(Brightness.lightOf(Brightness.LOWEST) > 0f)
    }

    @Test
    fun onlyTheLeftSideAwayFromTheButtonsCounts() {
        val screen = IntSize(2340, 1080)
        assertTrue(isForBrightness(Offset(300f, 540f), screen))
        assertFalse(isForBrightness(Offset(1170f, 540f), screen))
        assertFalse(isForBrightness(Offset(300f, 60f), screen))
        assertFalse(isForBrightness(Offset(300f, 1000f), screen))
    }
}
