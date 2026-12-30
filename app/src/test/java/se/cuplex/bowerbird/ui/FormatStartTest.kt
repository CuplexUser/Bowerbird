package se.cuplex.bowerbird.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class FormatStartTest {
    private val now = Instant.parse("2026-12-30T21:30:00Z")

    private fun start(at: String, is24Hour: Boolean = true) =
        formatStart(Instant.parse(at), is24Hour, now, ZoneId.of("Europe/Stockholm"))

    @Test
    fun usesTheTimeZoneOfThePhone() {
        assertEquals("Today at 23:00", start("2026-12-30T22:00:00Z"))
        // In UTC, this is still the same day.
        assertEquals("Tomorrow at 00:15", start("2026-12-30T23:15:00Z"))
        assertEquals("Tomorrow at 8:00 PM", start("2026-12-31T19:00:00Z", is24Hour = false))
        assertEquals("Wednesday, January 6 at 13:00", start("2027-01-06T12:00:00Z"))
    }

    @Test
    fun aLateStreamStartsSoon() = assertEquals("Starting soon", start("2026-12-30T21:00:00Z"))
}
