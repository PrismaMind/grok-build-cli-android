package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class SessionRowTest {
    private val prague = ZoneId.of("Europe/Prague")
    private val updatedAt = "2026-10-01T20:05:39.141603900Z"

    @Test
    fun shortLineIsLastTurnSummaryAndClocksUsePrague() {
        val title = "TITLE_generated_alpha"
        val lastTurn = "TURN_LINE_ultra_gamma"
        val sessionSummary = "SUMMARY_session_beta"
        val lastRecap = "RECAP_long_delta"
        val createdAt = "2026-10-01T18:00:00Z"
        val lastActionAt = "2026-10-02T01:00:00.000Z"
        val line = sessionRowLine(
            title = title,
            createdAt = createdAt,
            updatedAt = updatedAt,
            lastActionAt = lastActionAt,
            lastTurnSummary = lastTurn,
            sessionSummary = sessionSummary,
            lastRecap = lastRecap,
            zone = prague,
        )
        assertEquals(lastTurn, line.shortLine)
        assertEquals(title, line.title)
        assertEquals("2026-10-01 20:00", line.founded)
        assertEquals("2026-10-02 03:00", line.lastAction)
        assertEquals("", line.activity)
        assertNotEquals(sessionSummary, line.shortLine)
        assertNotEquals(lastRecap, line.shortLine)
        assertNotEquals(formatLocalStamp(updatedAt, prague), line.lastAction)
        assertEquals(
            "proj · 3 msg · 2026-10-01 20:00 → 2026-10-02 03:00",
            sessionMeta("proj", 3, line.founded, line.lastAction),
        )
    }

    @Test
    fun metaKeepsOneClockAndDoesNotRepeatTheDay() {
        assertEquals("2026-10-01 22:05", compactClocks("2026-10-01 22:05", "2026-10-01 22:05"))
        assertEquals("2026-10-01 20:00 → 22:05", compactClocks("2026-10-01 20:00", "2026-10-01 22:05"))
        assertEquals(
            "dir · 0 msg · 2026-10-01 22:05",
            sessionMeta(" dir ", 0, "", "2026-10-01 22:05"),
        )
    }

    @Test
    fun lastActionFallsBackToUpdatedAt() {
        val line = sessionRowLine(
            title = "t",
            createdAt = "",
            updatedAt = updatedAt,
            lastActionAt = "",
            lastTurnSummary = "",
            sessionSummary = "",
            lastRecap = "",
            zone = prague,
        )
        assertEquals("", line.founded)
        assertEquals("2026-10-01 22:05", line.lastAction)
    }

    @Test
    fun parentLineNamesTheOwningSession() {
        assertEquals("", parentSessionLine("", ""))
        assertEquals("From Goal session", parentSessionLine(" Goal session ", ""))
        assertEquals(
            "From 01a1a01b",
            parentSessionLine(" ", "01a1a01b-5dc7-7762-866e-2912e88f822e"),
        )
        val line = sessionRowLine(
            title = "Adversarial verification",
            createdAt = "",
            updatedAt = updatedAt,
            lastActionAt = "",
            lastTurnSummary = "",
            sessionSummary = "SUMMARY_session_beta",
            lastRecap = "RECAP_long_delta",
            zone = prague,
            working = true,
            parentTitle = "Goal session",
            parentSessionId = "01a1a01b-5dc7-7762-866e-2912e88f822e",
        )
        assertEquals("From Goal session", line.parentLine)
        assertEquals("Working", line.activity)
        assertEquals("", line.shortLine)
    }

    @Test
    fun activityIsWorkingBeforeDesktop() {
        assertEquals("Compacting", sessionActivity(working = true, onDesktop = true, compacting = true))
        assertEquals("Working", sessionActivity(working = true, onDesktop = true))
        assertEquals("Working", sessionActivity(working = true, onDesktop = false))
        assertEquals("On PC", sessionActivity(working = false, onDesktop = true))
        assertEquals("", sessionActivity(working = false, onDesktop = false))
    }

    @Test
    fun compactFlagStaysOnAWorkingRowAfterRefresh() {
        val idle = SessionInfo(
            id = "idle",
            cwd = "c",
            title = "t",
            summary = "",
            model = "",
            updatedAt = "",
            messages = 0,
            folder = "",
        )
        val busy = idle.copy(id = "busy", working = true, compacting = true)
        val started = sessionsWithCompact(listOf(idle, idle.copy(id = "busy", working = true)), "busy", true)
        assertEquals("busy", started[0].id)
        assertTrue(started[0].compacting)
        assertFalse(started[1].compacting)
        val refreshed = sessionsKeepingCompact(
            previous = listOf(idle, busy),
            next = listOf(idle, idle.copy(id = "busy", working = true)),
        )
        assertTrue(refreshed[1].compacting)
        val finished = sessionsKeepingCompact(
            previous = listOf(idle, busy),
            next = listOf(idle, idle.copy(id = "busy", working = false)),
        )
        assertFalse(finished[1].compacting)
        assertFalse(sessionsWithCompact(started, "busy", false).first { it.id == "busy" }.compacting)
    }

    @Test
    fun workFlagChangesOnlyTheNamedSession() {
        val idle = SessionInfo(
            id = "idle",
            cwd = "c",
            title = "t",
            summary = "",
            model = "",
            updatedAt = "",
            messages = 0,
            folder = "",
        )
        val busy = idle.copy(id = "busy")
        val rows = listOf(idle, busy)
        val started = sessionsWithWork(rows, "busy", true)
        assertEquals("busy", started[0].id)
        assertTrue(started[0].working)
        assertFalse(started[1].working)
        assertEquals(started, sessionsWithWork(started, "missing", false))
        assertEquals(started, sessionsWithWork(started, "busy", true))
        val stopped = sessionsWithWork(started, "busy", false)
        assertFalse(stopped[0].working)
        assertFalse(stopped[1].working)
    }

    @Test
    fun runningSessionSortsAheadOfANewerFinishedOne() {
        fun row(
            id: String,
            at: String,
            working: Boolean = false,
            compacting: Boolean = false,
            active: Boolean = false,
        ) = SessionInfo(
            id = id,
            cwd = "c",
            title = id,
            summary = "",
            model = "",
            updatedAt = at,
            messages = 0,
            folder = "",
            active = active,
            working = working,
            compacting = compacting,
            lastActionAt = at,
        )
        val finished = row("done", "2026-11-03T06:30:38.494Z")
        val running = row("live", "2026-11-03T06:30:05.435Z", working = true)
        val olderLive = row("old", "2026-11-03T06:00:00.000Z", working = true)
        val onPc = row("pc", "2026-11-02T13:06:15.000Z", active = true)
        assertEquals(
            listOf("live", "old", "done", "pc"),
            orderSessions(listOf(onPc, finished, olderLive, running)).map { it.id },
        )
        val started = sessionsWithWork(listOf(finished, running.copy(working = false)), "live", true)
        assertEquals(listOf("live", "done"), started.map { it.id })
        val stopped = sessionsWithWork(started, "live", false)
        assertEquals(listOf("done", "live"), stopped.map { it.id })
        val compacting = sessionsWithCompact(listOf(finished, running.copy(working = false)), "live", true)
        assertEquals("live", compacting[0].id)
        assertTrue(compacting[0].compacting)
    }

    @Test
    fun openingAChatStillReadsHttpHistory() {
        val plan = chatOpenPlan()
        assertTrue(plan.resyncHttp)
        assertFalse(plan.sessionLoad)
    }

    @Test
    fun swipeDoesNotRemoveAndLongPressDoesNotOpen() {
        val swipe = rowAction(RowGesture.Swipe)
        assertFalse(swipe.remove)
        assertFalse(swipe.open)
        val longPress = rowAction(RowGesture.LongPress)
        assertTrue(longPress.select)
        assertFalse(longPress.rename)
        assertFalse(longPress.open)
        assertFalse(longPress.remove)
        val delete = rowAction(RowGesture.Delete)
        assertTrue(delete.confirmDelete)
        assertFalse(delete.remove)
    }
}
