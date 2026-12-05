package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnfinishedTurnTest {
    private val stamp = "2026-10-01T12:34:40.015591200Z"

    private fun user(text: String) = TurnEvent(sessionUpdate = "user_message_chunk", text = text)

    private fun tool(id: String, status: String, command: String, title: String = "run_terminal_command") =
        TurnEvent(
            sessionUpdate = "tool_call",
            toolCallId = id,
            title = title,
            status = status,
            name = "run_terminal_command",
            command = command,
        )

    private fun unfinishedRows() = listOf(
        user("starší úkol"),
        tool("call-old", "pending", "curl http://127.0.0.1:8787/health", "starý health"),
        user("dodělej měření"),
        tool("call-run", "in_progress", "gradle test", "spustit testy"),
    )

    private fun finishedRows() = listOf(
        user("starší úkol"),
        tool("call-old", "pending", "curl http://127.0.0.1:8787/health", "starý health"),
        user("hotový turn"),
        tool("call-done", "completed", "grok --version", "ověřit verzi"),
        TurnEvent(sessionUpdate = "tool_call_update", toolCallId = "call-done", status = "completed"),
        TurnEvent(sessionUpdate = "turn_completed"),
        TurnEvent(sessionUpdate = "session_recap"),
    )

    @Test
    fun noTurnCompletedShowsTheBarAtUpdatedAt() {
        val bar = unfinishedBar(unfinishedRows(), stamp, otherWindow = false)
        assertTrue(bar.show)
        assertEquals(stamp, bar.updatedAt)
        assertFalse(bar.readDefault)
        assertFalse(bar.otherWindow)
        assertEquals("", bar.notice)
        assertTrue(bar.toolLines.contains("gradle test"))
        assertFalse(bar.toolLines.contains("curl"))
    }

    @Test
    fun pendingToolShowsTheBarAfterTurnCompleted() {
        val bar = unfinishedBar(
            finishedRows() + tool("call-left", "pending", "adb devices", "ověřit telefon"),
            stamp,
            otherWindow = false,
        )
        assertTrue(bar.show)
        assertTrue(bar.readDefault)
        assertTrue(bar.toolLines.contains("[pending] adb devices"))
    }

    @Test
    fun inProgressToolShowsTheBar() {
        val bar = unfinishedBar(unfinishedRows(), stamp, otherWindow = false)
        assertTrue(bar.show)
        assertTrue(bar.toolLines.contains("[in_progress] gradle test"))
    }

    @Test
    fun finishedTurnWithRecapHidesTheBar() {
        val bar = unfinishedBar(finishedRows(), stamp, otherWindow = false)
        assertFalse(bar.show)
        assertTrue(bar.readDefault)
        assertEquals(stamp, bar.updatedAt)
    }

    @Test
    fun readSendsNothingAndContinueUsesToolLines() {
        val lines = unfinishedBar(unfinishedRows(), stamp, otherWindow = false).toolLines
        assertNull(continueBlocks(read = true, otherWindow = false, toolLines = lines))
        val toolsOnly = continueBlocks(read = false, otherWindow = false, toolLines = lines)
        assertEquals(lines, toolsOnly!![0].text)
        assertTrue(toolsOnly[0].text.contains("gradle test"))
    }

    @Test
    fun oldHandoffDoesNotHideUnfinishedTools() {
        val rows = unfinishedRows() + user("PŘIPOMÍNKA PO KOMPAKCI\nHotovo v tomhle úkolu: grok --version")
        val bar = unfinishedBar(rows, stamp, otherWindow = false)
        assertTrue(bar.show)
        assertTrue(bar.toolLines.contains("gradle test"))
    }

    @Test
    fun desktopSendAsksBeforeAPromptAndStillStops() {
        assertEquals(DesktopSend.Ask, desktopSendPlan(onDesktop = true, text = "ahoj"))
        assertEquals(DesktopSend.Deliver, desktopSendPlan(onDesktop = false, text = "ahoj"))
        assertEquals(DesktopSend.Deliver, desktopSendPlan(onDesktop = true, text = "  "))
        assertEquals(DesktopSend.Deliver, desktopSendPlan(onDesktop = true, text = "/stop"))
        assertEquals(DesktopSend.Deliver, desktopSendPlan(onDesktop = true, text = "  /cancel "))
        assertEquals(DesktopSend.Deliver, desktopSendPlan(onDesktop = true, text = "ahoj", leaderShared = true))
        assertTrue(isDesktopRefusal(OTHER_WINDOW_TEXT))
        assertTrue(isDesktopRefusal("  $OTHER_WINDOW_TEXT  "))
        assertFalse(isDesktopRefusal("jiná chyba"))
    }

    @Test
    fun otherWindowWarnsAndDoesNotSend() {
        val bar = unfinishedBar(unfinishedRows(), stamp, otherWindow = true)
        assertTrue(bar.show)
        assertTrue(bar.otherWindow)
        assertEquals(OTHER_WINDOW_TEXT, bar.notice)
        assertNull(continueBlocks(read = false, otherWindow = true, toolLines = bar.toolLines))
    }

    @Test
    fun barDoesNotEnableRestoreCode() {
        val bar = unfinishedBar(unfinishedRows(), stamp, otherWindow = true)
        val blocks = continueBlocks(read = false, otherWindow = false, toolLines = bar.toolLines)
        val blob = "$bar $blocks"
        assertFalse(blob.contains("--restore-code"))
    }
}
