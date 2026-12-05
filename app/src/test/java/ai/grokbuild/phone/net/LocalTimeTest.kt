package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.TimeZone

class LocalTimeTest {
    private val prague = ZoneId.of("Europe/Prague")

    @Test
    fun utcStampUsesTheDeviceZone() {
        assertEquals(
            "2026-10-01 22:05",
            formatLocalStamp("2026-10-01T20:05:39.141603900Z", prague),
        )
        assertEquals(
            "2026-01-15 21:05",
            formatLocalStamp("2026-01-15T20:05:39Z", prague),
        )
        assertEquals(
            "2026-10-01 16:05",
            formatLocalStamp("2026-10-01T20:05:39Z", ZoneId.of("America/New_York")),
        )
    }

    @Test
    fun offsetStampIsTheSameInstant() {
        assertEquals(
            "2026-10-01 22:05",
            formatLocalStamp("2026-10-01T22:05:39+02:00", prague),
        )
    }

    @Test
    fun stampWithoutAZoneStaysAWallClock() {
        assertEquals("", formatLocalStamp("  "))
        assertEquals("2026-10-01 20:05", formatLocalStamp("2026-10-01T20:05:39"))
    }

    @Test
    fun bubbleStampIsPragueToTheSecond() {
        assertEquals("2026-10-01 22:05:39", formatBubbleStamp("2026-10-01T20:05:39.141603900Z"))
        assertEquals("2026-01-15 21:05:39", formatBubbleStamp("2026-01-15T20:05:39.999Z"))
        assertEquals("", formatBubbleStamp("  "))
        assertFalse(formatBubbleStamp("2026-10-01T20:05:39.141603900Z").contains('.'))
    }

    @Test
    fun acceptClockUsesTheGivenZone() {
        val ms = Instant.parse("2026-10-01T20:05:39Z").toEpochMilli()
        assertEquals("22:05:39", formatAcceptedAt(ms, TimeZone.getTimeZone("Europe/Prague")))
        assertEquals("16:05:39", formatAcceptedAt(ms, TimeZone.getTimeZone("America/New_York")))
    }
}
