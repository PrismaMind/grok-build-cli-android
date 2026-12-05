package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFoldTest {
    @Test
    fun lastStarterIsPinnedAndLeavesTheList() {
        val folded = foldChat(listOf(user("starší"), thought("h"), tool("read_file"), asst("hotovo"), user("teď")))
        assertEquals("teď", folded.pin?.text)
        assertEquals("starší", (folded.rows.first() as ChatRow.Item).item.let { (it as ChatItem.User).text })
        assertTrue(folded.rows.none { it is ChatRow.Item && (it.item as? ChatItem.User)?.text == "teď" })
    }

    @Test
    fun stepsBetweenTextsCollapseAndASingleStepStays() {
        val folded = foldChat(
            listOf(
                user("úkol"),
                thought("nejdřív"),
                tool("read_file", id = "1"),
                tool("grep", id = "2"),
                asst("rozumím"),
                thought("ještě"),
                asst("hotovo"),
            ),
        )
        val summary = folded.rows[0] as ChatRow.Summary
        assertEquals(3, summary.steps.size)
        assertEquals("3 steps · thinking 1 · read 1 · search 1", summaryLabel(summary.steps))
        assertTrue(folded.rows[1] is ChatRow.Item && (folded.rows[1] as ChatRow.Item).item is ChatItem.Assistant)
        assertTrue(folded.rows[2] is ChatRow.Item && (folded.rows[2] as ChatRow.Item).item is ChatItem.Thought)
        assertTrue((folded.rows[3] as ChatRow.Item).item is ChatItem.Assistant)
    }

    @Test
    fun followUpStaysInTheListAndSplitsTheRun() {
        val folded = foldChat(
            listOf(
                user("úkol"),
                tool("read_file", id = "1"),
                tool("read_file", id = "2"),
                user("doplň", startsTurn = false),
                tool("grep", id = "3"),
                asst("beru"),
            ),
        )
        assertEquals("úkol", folded.pin?.text)
        assertEquals("Read · 2", summaryLabel((folded.rows[0] as ChatRow.Summary).steps))
        val follow = (folded.rows[1] as ChatRow.Item).item as ChatItem.User
        assertEquals("doplň", follow.text)
        assertTrue(folded.rows[2] is ChatRow.Item)
        assertTrue((folded.rows[3] as ChatRow.Item).item is ChatItem.Assistant)
    }

    @Test
    fun compactionClosesTheSummaryAndKeepsThePin() {
        val folded = foldChat(
            listOf(
                user("úkol"),
                tool("read_file", id = "1"),
                tool("grep", id = "2"),
                ChatItem.System("Compacting context (81%)"),
                ChatItem.System("Context compacted (206k → 41k)"),
                tool("read_file", id = "3"),
                tool("read_file", id = "4"),
                asst("pokračuju"),
            ),
        )
        assertEquals("úkol", folded.pin?.text)
        assertTrue(folded.rows[0] is ChatRow.Summary)
        assertEquals("Compacting context (81%)", ((folded.rows[1] as ChatRow.Item).item as ChatItem.System).text)
        assertEquals("Context compacted (206k → 41k)", ((folded.rows[2] as ChatRow.Item).item as ChatItem.System).text)
        assertTrue(folded.rows[3] is ChatRow.Summary)
        assertTrue((folded.rows[4] as ChatRow.Item).item is ChatItem.Assistant)
    }

    @Test
    fun cancelledRunIsMarkedAndALiveToolSaysItIsRunning() {
        assertEquals(
            "2 steps · read 1 · edit 1 · cancelled",
            summaryLabel(listOf(tool("read_file", "completed", "1"), tool("search_replace", "cancelled", "2"))),
        )
        assertEquals(
            "Running · Read · 2",
            summaryLabel(listOf(tool("read_file", "completed", "1"), tool("read_file", "in_progress", "2"))),
        )
        assertEquals(
            "Search · 2 · error",
            summaryLabel(listOf(tool("grep", "completed", "1"), tool("grep", "failed", "2"))),
        )
    }

    @Test
    fun echoPromotesAFollowUpOntoThePin() {
        val items = withOutgoingUser(listOf(user("úkol"), asst("jdu")), "ještě", startsTurn = false).toMutableList()
        assertEquals("úkol", foldChat(items).pin?.text)
        val pending = mutableListOf("ještě")
        placeLiveUserChunk(items, "ještě", pending)
        assertTrue((items.last() as ChatItem.User).startsTurn)
        assertEquals("ještě", foldChat(items).pin?.text)
        assertEquals(emptyList<String>(), pending)
    }

    @Test
    fun hnedPromotesTheQueuedLine() {
        val items = promoteOutgoingStarter(
            listOf(user("úkol"), tool("read_file"), user("hned", startsTurn = false)),
            "hned",
        )
        assertEquals("hned", foldChat(items).pin?.text)
        assertEquals("úkol", ((foldChat(items).rows.first() as ChatRow.Item).item as ChatItem.User).text)
        assertTrue((items.last() as ChatItem.User).startsTurn)
    }

    private fun user(text: String, startsTurn: Boolean = true) =
        ChatItem.User(text, at = "", startsTurn = startsTurn)

    private fun asst(text: String) = ChatItem.Assistant(text)

    private fun thought(text: String) = ChatItem.Thought(text)

    private fun tool(title: String, status: String = "completed", id: String = title) =
        ChatItem.Tool(id, title, status, "", "")
}
