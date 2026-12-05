package ai.grokbuild.phone.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnFooterTest {
    private val acceptedAt = 1_700_000_000_000L

    @Test
    fun normalTurnShowsAcceptTimeAndDuration() {
        val line = describeTurn(
            acceptedAt = acceptedAt,
            endedAt = acceptedAt + 1500,
            killed = false,
            usage = JSONObject("""{"inputTokens":4}"""),
        )
        assertTrue(line.contains(formatAcceptedAt(acceptedAt)))
        assertTrue(line.contains("1500 ms"))
        assertFalse(line.contains("interrupted"))
        assertTrue(line.contains("inputTokens 4"))
    }

    @Test
    fun killedTurnShowsDurationAndInterrupted() {
        val line = describeTurn(acceptedAt = acceptedAt, endedAt = acceptedAt + 800, killed = true)
        assertTrue(line.contains("800 ms"))
        assertTrue(line.contains("interrupted"))
        assertTrue(line.contains(formatAcceptedAt(acceptedAt)))
        assertTrue(line.contains(MISSING_USAGE))
    }

    @Test
    fun durationKeysOnlyWhenPresent() {
        val withBoth = usageBody(JSONObject("""{"inputTokens":1,"apiDurationMs":42,"elapsed_ms":90}"""))
        assertTrue(withBoth.contains("apiDurationMs 42"))
        assertTrue(withBoth.contains("elapsed_ms 90"))
        val without = usageBody(JSONObject("""{"inputTokens":1}"""))
        assertFalse(without.contains("apiDurationMs"))
        assertFalse(without.contains("elapsed_ms"))
        val parent = describeTurn(usage = JSONObject("""{"outputTokens":2}"""), elapsedMs = 15)
        assertTrue(parent.contains("elapsed_ms 15"))
        assertTrue(parent.contains("outputTokens 2"))
        assertFalse(parent.contains("apiDurationMs"))
    }

    @Test
    fun usageRendersOnlyPresentKeysAndPriceOver1e10() {
        val turn = usageBody(
            JSONObject("""{"turnNumber":3,"inputTokens":11,"outputTokens":7,"costUsdTicks":25000000000,"modelUsage":{"ignored":true}}"""),
        )
        assertTrue(turn.contains("turnNumber 3"))
        assertTrue(turn.contains("inputTokens 11"))
        assertTrue(turn.contains("outputTokens 7"))
        assertTrue(turn.contains("cost 2.5"))
        assertEquals("cost 2.5", formatCost(25000000000.0))
        assertFalse(turn.contains("modelUsage"))
        assertFalse(turn.contains("cachedReadTokens"))
        val session = usageBody(JSONObject("""{"turnCount":2,"totalTokens":18,"primaryModelId":"grok-4"}"""))
        assertTrue(session.contains("turnCount 2"))
        assertTrue(session.contains("totalTokens 18"))
        assertTrue(session.contains("primaryModelId grok-4"))
        assertFalse(session.contains("inputTokens"))
    }

    @Test
    fun missingUsageIsTheSentenceNotAZero() {
        val line = describeTurn()
        assertTrue(line.contains(MISSING_USAGE))
        assertFalse(line.contains("totalTokens"))
        assertFalse(line.contains("cost"))
        val recorded = renderClassified(classifyUsage("No usage recorded"))
        assertEquals(MISSING_USAGE, recorded)
        assertFalse(recorded.contains("0"))
    }

    @Test
    fun unknownTurnIsAnError() {
        val classified = classifyUsage("Turn 999 not found")
        assertTrue(classified is UsageRead.Error)
        assertTrue((classified as UsageRead.Error).text.contains("Turn 999 not found"))
        val picked = pickUsage(JSONObject("""{"turns":[{"turnNumber":1,"inputTokens":2}]}"""), 999)
        assertTrue(picked is UsageRead.Error)
        assertEquals("Turn 999 not found", (picked as UsageRead.Error).text)
        val shown = describeTurn(usageError = picked.text)
        assertTrue(shown.contains("Turn 999 not found"))
    }

    @Test
    fun usageScrollTextCollapsesTheFooterToOneLine() {
        val line = usageScrollText("18:00:00 · 10 ms\ninputTokens 9\ncost 1\n")
        assertFalse(line.contains("\n"))
        assertEquals("18:00:00 · 10 ms · inputTokens 9 · cost 1", line)
    }

    @Test
    fun usagePlansNeverLoadASession() {
        assertNull(sessionUsagePlan(active = true, sessionId = "abc"))
        assertEquals(listOf("usage", "abc"), sessionUsagePlan(active = false, sessionId = "abc"))
        assertNull(turnUsagePlan(active = false, hasUsage = true, sessionId = "abc", turnNumber = 3))
        assertNull(turnUsagePlan(active = true, hasUsage = false, sessionId = "abc", turnNumber = 3))
        assertNull(turnUsagePlan(active = false, hasUsage = false, sessionId = "abc", turnNumber = null))
        val plan = turnUsagePlan(active = false, hasUsage = false, sessionId = "abc", turnNumber = 3)
        assertEquals(listOf("usage", "abc", "3"), plan)
        assertFalse(plan!!.any { it == "session/load" || it == "--restore-code" })
        val session = pickUsage(
            JSONObject("""{"session":{"totalTokens":20,"turnCount":1},"turns":[]}"""),
            null,
        )
        val text = renderClassified(session)
        assertTrue(text.contains("totalTokens 20"))
        assertFalse(text.contains("turnNumber"))
    }

    @Test
    fun footerAttachesToTheLastAssistant() {
        val items = mutableListOf<ChatItem>(
            ChatItem.User("q"),
            ChatItem.Assistant("a", streaming = true),
        )
        attachTurnFooter(items, describeTurn(acceptedAt = acceptedAt, endedAt = acceptedAt + 10, usage = JSONObject("""{"outputTokens":1}""")))
        val assistant = items[1] as ChatItem.Assistant
        assertFalse(assistant.streaming)
        assertTrue(assistant.footer.contains("outputTokens 1"))
        assertTrue(assistant.footer.contains("10 ms"))
    }

    @Test
    fun footerDoesNotReplaceAnEarlierTurn() {
        val items = mutableListOf<ChatItem>(
            ChatItem.User("q1"),
            ChatItem.Assistant("A", footer = "turnNumber 1\ninputTokens 1"),
            ChatItem.User("q2"),
        )
        attachTurnFooter(items, "turnNumber 2\ninputTokens 9")
        val assistant = items[1] as ChatItem.Assistant
        assertEquals("turnNumber 1\ninputTokens 1", assistant.footer)
        assertFalse(assistant.footer.contains("inputTokens 9"))
        val system = items.last() as ChatItem.System
        assertTrue(system.text.contains("turnNumber 2"))
        assertTrue(system.text.contains("inputTokens 9"))
    }
}
