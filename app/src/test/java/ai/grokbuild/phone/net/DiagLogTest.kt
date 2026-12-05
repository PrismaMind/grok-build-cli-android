package ai.grokbuild.phone.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagLogTest {
    private val prompt = "PROMPT_BODY_do_not_log_9f3a"
    private val token = "TOKEN_do_not_log_b7c1"

    @Test
    fun infoLineHasConnGenAndTypeWithoutPromptOrToken() {
        val line = infoLogLine(connGen = 4, type = "prompt", text = prompt, token = token)
        assertTrue(line.contains("connGen=4"))
        assertTrue(line.contains("type=prompt"))
        assertTrue(line.contains("textLength=${prompt.length}"))
        assertFalse(line.contains(prompt))
        assertFalse(line.contains(token))
        val envelope = logEnvelope(4, listOf(line, "saw $prompt and $token"), token, prompt)
        assertEquals("log", envelope.type)
        val encoded = envelope.lines.joinToString("\n")
        assertFalse(encoded.contains(prompt))
        assertFalse(encoded.contains(token))
        assertEquals(LOG_TAG, "GrokBuild")
    }

    @Test
    fun ringKeepsNewestAndExposesLastHundred() {
        val log = PhoneLog(limit = 400)
        repeat(150) { log.add("line-$it") }
        val last = log.snapshot(100)
        assertEquals(100, last.size)
        assertEquals("line-50", last.first())
        assertEquals("line-149", last.last())
    }

    @Test
    fun crashRecordsThenPropagates() {
        val log = PhoneLog()
        val error = IllegalStateException("disk-full-marker")
        val thrown = runCatching {
            deliverCrash(error, log) { throw it }
        }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        assertEquals("disk-full-marker", thrown?.message)
        assertTrue(log.snapshot().any { it.contains("disk-full-marker") })
    }

    @Test
    fun retryStateRendersTheRetryLine() {
        val line = retryLine("stall", 2, 4)
        assertTrue(line.contains("Retrying"))
        assertTrue(line.contains("stall"))
        assertTrue(line.contains("2"))
        assertTrue(line.contains("4"))
        val items = mutableListOf<ChatItem>()
        applyAcpUpdate(
            items,
            JSONObject("""{"sessionUpdate":"retry_state","retry_state":{"reason":"stall","attempt":2,"max_retries":4}}"""),
        )
        val shown = (items.single() as ChatItem.System).text
        assertEquals(line, shown)
    }

    @Test
    fun killedStopMentionsDesktopWindowAndCancelledDoesNot() {
        val killed = stopNotice("killed")
        assertTrue(killed.contains("Desktop window"))
        assertTrue(killed.contains("still running"))
        val cancelled = stopNotice("cancelled")
        assertEquals("", cancelled)
        assertFalse(cancelled.contains("still running"))
    }

    @Test
    fun bridgeErrorStaysOutOfTheConnectionStatus() {
        val bubble = ChatItem.System(turnErrorText("ACP timeout session/prompt"))
        assertEquals("ACP timeout session/prompt", (bubble as ChatItem.System).text)
        val status = connectionStatusAfterError(connected = true, host = "100.64.0.10")
        assertEquals("Online · 100.64.0.10", status)
        assertFalse(status.contains("timeout"))
        assertFalse(status.contains("ACP"))
    }

    @Test
    fun droppedSocketResyncsHttpAndDoesNotLoad() {
        val plan = droppedSocketPlan(sessionAlive = true)
        assertTrue(plan.resyncHttp)
        assertFalse(plan.sessionLoad)
    }

    @Test
    fun backgroundDropWaitsUntilTheAppIsVisible() {
        assertFalse(reconnectAfterDrop(inForeground = false))
        assertTrue(reconnectAfterDrop(inForeground = true))
        assertFalse(backgroundHoldReconnect(inForeground = true, holding = true, reconnectLeft = true))
        assertFalse(backgroundHoldReconnect(inForeground = false, holding = false, reconnectLeft = true))
        assertFalse(backgroundHoldReconnect(inForeground = false, holding = true, reconnectLeft = false))
        assertTrue(backgroundHoldReconnect(inForeground = false, holding = true, reconnectLeft = true))
        assertTrue(reconnectAfterDrop(inForeground = false, holdReconnect = true))
    }

    @Test
    fun openingAChatReadsHttpHistoryAndDoesNotLoad() {
        val plan = chatOpenPlan()
        assertTrue(plan.resyncHttp)
        assertFalse(plan.sessionLoad)
    }

    @Test
    fun compactAndTurnLinesKeepTheFieldsTheyAreGiven() {
        val start = turnLogLine(3, "start", 1_700_000_000_000, -1)
        assertTrue(start.contains("connGen=3"))
        assertTrue(start.contains("type=turn_start"))
        assertTrue(start.contains("at=1700000000000"))
        val end = turnLogLine(3, "end", 0, 1500)
        assertTrue(end.contains("durationMs=1500"))
        val compact = compactLogLine(3, "completed", 2000, 400)
        assertTrue(compact.contains("tokensBefore=2000"))
        assertTrue(compact.contains("tokensAfter=400"))
        val open = connectionLogLine(3, "open", 0)
        assertTrue(open.contains("connGen=3"))
        assertTrue(open.contains("type=open"))
        val incoming = incomingLogLine(3, "error", "01a0abc")
        assertTrue(incoming.contains("type=error"))
        assertTrue(incoming.contains("sessionId=01a0abc"))
    }
}
