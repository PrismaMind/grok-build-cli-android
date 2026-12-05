package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Test

class OutgoingChatTest {
    @Test
    fun sendShowsTheBubbleBeforeTheAgentEcho() {
        val shown = withOutgoingUser(listOf(ChatItem.Assistant("předchozí")), "ahoj")
        assertEquals(listOf("předchozí", "ahoj"), shown.map { textOf(it) })
    }

    @Test
    fun fullEchoDoesNotDuplicateTheBubble() {
        val items = withOutgoingUser(emptyList(), "ahoj").toMutableList()
        val pending = mutableListOf("ahoj")
        placeLiveUserChunk(items, "ahoj", pending)
        assertEquals(listOf("ahoj"), items.map { textOf(it) })
        assertEquals(emptyList<String>(), pending)
    }

    @Test
    fun chunkedEchoDoesNotDuplicateTheBubble() {
        val items = withOutgoingUser(emptyList(), "Hello").toMutableList()
        val pending = mutableListOf("Hello")
        assertEquals("Hello", placeLiveUserChunk(items, "Hel", pending))
        assertEquals("lo", placeLiveUserChunk(items, "lo", pending))
        assertEquals(listOf("Hello"), items.map { textOf(it) })
        assertEquals(emptyList<String>(), pending)
    }

    @Test
    fun diskHistoryKeepsABubbleThatIsNotWrittenYet() {
        val current = listOf(ChatItem.User("starší"), ChatItem.Assistant("odpověď"), ChatItem.User("nová"))
        val fetched = listOf(ChatItem.User("starší"), ChatItem.Assistant("odpověď"))
        val merged = retainOutgoingTail(fetched, current)
        assertEquals("nová", textOf(merged.last()))
    }

    @Test
    fun diskHistoryDoesNotRepeatABubbleItAlreadyHas() {
        val items = listOf(ChatItem.User("nová"), ChatItem.Assistant("hotovo"))
        assertEquals(items, retainOutgoingTail(items, items))
    }

    @Test
    fun trimmedHistoryKeepsABubbleItDoesNotContainYet() {
        val current = listOf(
            ChatItem.User("starší"),
            ChatItem.Tool("1", "read", "completed", "", ""),
            ChatItem.User("teď"),
        )
        val fetched = listOf(
            ChatItem.Tool("1", "read", "completed", "", ""),
            ChatItem.User("starší"),
        )
        val merged = retainOutgoingTail(fetched, current)
        assertEquals("teď", textOf(merged.last()))
        assertEquals("starší", textOf(merged.filterIsInstance<ChatItem.User>().first()))
    }

    @Test
    fun discardRemovesTheBubbleThatHasNotBeenEchoed() {
        val pending = mutableListOf("počkej")
        val left = dropOutgoingUser(listOf(ChatItem.User("počkej")), pending, "počkej")
        assertEquals(emptyList<ChatItem>(), left)
        assertEquals(emptyList<String>(), pending)
    }

    private fun textOf(item: ChatItem): String = when (item) {
        is ChatItem.User -> item.text
        is ChatItem.Assistant -> item.text
        is ChatItem.Thought -> item.text
        is ChatItem.System -> item.text
        is ChatItem.Tool -> item.title
    }
}
