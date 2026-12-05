package ai.grokbuild.phone.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatBusyTest {
    @Test
    fun pendingTerminalKeepsTurnActive() {
        val items = listOf(
            ChatItem.User("udělej APK"),
            ChatItem.Tool(
                id = "1",
                title = "run_terminal_command",
                status = "pending",
                input = "cp apk /tmp/out/",
                output = "",
            ),
        )
        assertTrue(items.turnLooksActive())
    }

    @Test
    fun completedToolsAreIdle() {
        val items = listOf(
            ChatItem.Tool("1", "read_file", "completed", "a.kt", "ok"),
            ChatItem.Assistant("hotovo"),
        )
        assertFalse(items.turnLooksActive())
    }

    @Test
    fun finishedAssistantIsIdleAfterResyncSnapshot() {
        val items = listOf(
            ChatItem.User("udělej to"),
            ChatItem.Tool("1", "read_file", "completed", "a.kt", "ok"),
            ChatItem.Assistant("hotovo, APK is in /tmp/out/"),
        )
        assertFalse(items.turnLooksActive())
    }

    @Test
    fun markTurnCancelledClearsPending() {
        val items = mutableListOf<ChatItem>(
            ChatItem.Tool("1", "run_terminal_command", "pending", "cp", ""),
            ChatItem.Assistant("…", streaming = true),
        )
        items.markTurnCancelled()
        assertFalse(items.turnLooksActive())
        val tool = items[0] as ChatItem.Tool
        val assistant = items[1] as ChatItem.Assistant
        assertTrue(tool.status == "cancelled")
        assertFalse(assistant.streaming)
    }

    @Test
    fun trailingUpdateDoesNotReviveAFinishedTurn() {
        assertFalse(chatBusyAfterUpdate(turnLive = false, commandUpdate = false, itemsLookActive = true))
        assertFalse(chatBusyAfterUpdate(turnLive = false, commandUpdate = true, itemsLookActive = true))
        assertFalse(chatBusyAfterUpdate(turnLive = false, commandUpdate = false, itemsLookActive = false))
    }

    @Test
    fun liveTurnStaysBusyUntilTheBridgeEndsIt() {
        assertTrue(chatBusyAfterUpdate(turnLive = true, commandUpdate = false, itemsLookActive = false))
        assertTrue(chatBusyAfterUpdate(turnLive = true, commandUpdate = true, itemsLookActive = true))
        assertFalse(chatBusyAfterUpdate(turnLive = true, commandUpdate = true, itemsLookActive = false))
    }

    @Test
    fun queuedTextKeepsTheRowAfterTheTurn() {
        assertTrue(
            chatBusyAfterUpdate(
                turnLive = false,
                commandUpdate = false,
                itemsLookActive = false,
                queued = true,
            ),
        )
    }

    @Test
    fun finishedSnapshotDoesNotFollowAPendingTool() {
        assertFalse(chatBusyFromSnapshot(turnLive = false, stopping = false, queued = false))
        assertTrue(chatBusyFromSnapshot(turnLive = true, stopping = false, queued = false))
        assertTrue(chatBusyFromSnapshot(turnLive = false, stopping = true, queued = false))
        assertTrue(chatBusyFromSnapshot(turnLive = false, stopping = false, queued = true))
    }

    @Test
    fun idleListRowEndsATurnThePhoneDidNotSeeFinish() {
        assertFalse(chatTurnLive("s", openTurns = setOf("s"), listed = true, listedWorking = false))
        assertTrue(chatTurnLive("s", openTurns = setOf("s"), listed = true, listedWorking = true))
        assertTrue(chatTurnLive("s", openTurns = setOf("s"), listed = false, listedWorking = false))
        assertTrue(chatTurnLive("s", openTurns = emptySet(), listed = true, listedWorking = true))
        assertFalse(chatTurnLive("s", openTurns = emptySet(), listed = true, listedWorking = false))
        assertFalse(chatTurnLive("", openTurns = setOf("s"), listed = true, listedWorking = true))
    }
}
