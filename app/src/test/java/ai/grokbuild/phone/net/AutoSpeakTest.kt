package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoSpeakTest {
    @Test
    fun speaksOnlyAssistantTextThatArrivedDuringTheTurn() {
        val spoken = autoSpeakCandidate(
            before = listOf("starší odpověď"),
            after = listOf("starší odpověď", "hotovo, APK je v dropu"),
            enabled = true,
            stopped = false,
        )
        assertEquals("hotovo, APK je v dropu", spoken)
    }

    @Test
    fun speaksTheFinishedTextWhenABubbleGrew() {
        val spoken = autoSpeakCandidate(
            before = listOf("starší", "Hel"),
            after = listOf("starší", "Hello"),
            enabled = true,
            stopped = false,
        )
        assertEquals("Hello", spoken)
    }

    @Test
    fun joinsSeveralNewBubblesOnce() {
        val spoken = autoSpeakCandidate(
            before = emptyList(),
            after = listOf("Nejdřív se podívám.", "Hotovo."),
            enabled = true,
            stopped = false,
        )
        assertEquals("Nejdřív se podívám.\n\nHotovo.", spoken)
    }

    @Test
    fun readsAFinishedBubbleWhileTheNextOneIsStillArriving() {
        val first = autoSpeakDue(
            before = listOf("starší"),
            after = listOf("starší", "Podívám se.", "a ještě"),
            tailOpen = true,
            enabled = true,
            stopped = false,
            spoken = 0,
        )
        assertEquals("Podívám se.", first.text)
        assertEquals(1, first.spoken)
        val growing = autoSpeakDue(
            before = listOf("starší"),
            after = listOf("starší", "Hel"),
            tailOpen = true,
            enabled = true,
            stopped = false,
            spoken = 0,
        )
        assertNull(growing.text)
        val rest = autoSpeakDue(
            before = listOf("starší"),
            after = listOf("starší", "Podívám se.", "Hotovo."),
            tailOpen = false,
            enabled = true,
            stopped = false,
            spoken = first.spoken,
        )
        assertEquals("Hotovo.", rest.text)
        assertEquals(2, rest.spoken)
    }

    @Test
    fun staysQuietWhenOffStoppedOrHistory() {
        val after = listOf("starší", "nová")
        assertNull(autoSpeakCandidate(listOf("starší"), after, enabled = false, stopped = false))
        assertNull(autoSpeakCandidate(listOf("starší"), after, enabled = true, stopped = true))
        assertNull(autoSpeakCandidate(null, after, enabled = true, stopped = false))
        assertNull(autoSpeakCandidate(after, after, enabled = true, stopped = false))
        assertNull(autoSpeakCandidate(listOf("starší"), listOf("starší", "   "), enabled = true, stopped = false))
    }

    @Test
    fun historyReloadDoesNotReadMessagesAlreadyOnScreen() {
        val loaded = listOf(
            ChatItem.User("otevři to"),
            ChatItem.Assistant("první"),
            ChatItem.Thought("ještě"),
            ChatItem.Assistant("druhá"),
            ChatItem.Assistant("třetí"),
        )
        val seen = autoSpeakMarkFromHistory(loaded)
        val quiet = autoSpeakDue(
            before = seen,
            after = seen,
            tailOpen = false,
            enabled = true,
            stopped = false,
            spoken = 0,
        )
        assertNull(quiet.text)
        val next = autoSpeakDue(
            before = seen,
            after = seen + "nová, až po načtení",
            tailOpen = false,
            enabled = true,
            stopped = false,
            spoken = 0,
        )
        assertEquals("nová, až po načtení", next.text)
        assertEquals(1, next.spoken)
    }

    @Test
    fun historyReloadLeavesTheOpenTailUntilItFinishes() {
        val loaded = listOf(
            ChatItem.Assistant("hotová"),
            ChatItem.Assistant("píšu", streaming = true),
        )
        val seen = autoSpeakMarkFromHistory(loaded)
        val grown = listOf("hotová", "píšu dál")
        val stillOpen = autoSpeakDue(
            before = seen,
            after = grown,
            tailOpen = true,
            enabled = true,
            stopped = false,
            spoken = 0,
        )
        assertNull(stillOpen.text)
        val closed = autoSpeakDue(
            before = seen,
            after = grown,
            tailOpen = false,
            enabled = true,
            stopped = false,
            spoken = 0,
        )
        assertEquals("píšu dál", closed.text)
    }

    @Test
    fun assistantTextsSkipUserThoughtsAndTools() {
        val texts = assistantTexts(
            listOf(
                ChatItem.User("udělej to"),
                ChatItem.Thought("přemýšlím"),
                ChatItem.Tool("1", "read", "done", "", ""),
                ChatItem.Assistant("hotovo"),
                ChatItem.System("Kontext zkompaktován"),
            ),
        )
        assertEquals(listOf("hotovo"), texts)
    }
}
