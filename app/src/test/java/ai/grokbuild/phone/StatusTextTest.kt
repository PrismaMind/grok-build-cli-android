package ai.grokbuild.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class StatusTextTest {
    @Test
    fun connectedIgnoresStuckCancelledStatus() {
        val text = statusHeadline(
            connected = true,
            host = "100.64.0.10",
            connectionStatus = "Cancelled",
            busy = false,
        )
        assertEquals("Online · 100.64.0.10", text)
        assertFalse(text.contains("Cancelled", ignoreCase = true))
    }

    @Test
    fun busyShowsWorkingNotCancelled() {
        val text = statusHeadline(
            connected = true,
            host = "100.64.0.10",
            connectionStatus = "Stopping…",
            busy = true,
        )
        assertEquals("Online · 100.64.0.10 · working", text)
    }

    @Test
    fun offlineKeepsConnectionMessage() {
        val text = statusHeadline(
            connected = false,
            host = "100.64.0.10",
            connectionStatus = "Offline: timeout",
            busy = false,
        )
        assertEquals("Offline: timeout", text)
    }

    @Test
    fun compactingReplacesWorking() {
        val text = statusHeadline(
            connected = true,
            host = "100.64.0.10",
            connectionStatus = "Online · 100.64.0.10",
            busy = true,
            phase = workPhase(stopping = false, compacting = true, busy = true),
        )
        assertEquals("Online · 100.64.0.10 · compacting", text)
    }

    @Test
    fun stoppingReplacesCompacting() {
        val phase = workPhase(stopping = true, compacting = true, busy = true)
        assertEquals("stopping", phase)
    }
}
