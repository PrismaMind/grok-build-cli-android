package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionArchiveTest {
    private fun row(id: String) = SessionInfo(
        id = id,
        cwd = "C:\\Users\\dev\\projects\\demo",
        title = id,
        summary = "",
        model = "",
        updatedAt = "",
        messages = 1,
        folder = "demo",
    )

    @Test
    fun addHidesTheSessionFromTheMainList() {
        val sessions = listOf(row("a"), row("b"))
        val archived = archivedAfterAdd(emptySet(), "a")
        assertEquals(setOf("a"), archived)
        assertEquals(listOf("b"), visibleSessions(sessions, archived, archiveOpen = false).map { it.id })
        assertEquals(listOf("a"), visibleSessions(sessions, archived, archiveOpen = true).map { it.id })
        assertEquals(1, archiveCount(sessions, archived))
    }

    @Test
    fun severalSessionsArchiveTogether() {
        val archived = archivedAfterAddAll(setOf("a"), setOf("b", "c", " "))
        assertEquals(setOf("a", "b", "c"), archived)
        assertSame(archived, archivedAfterAddAll(archived, setOf("b")))
    }

    @Test
    fun longPressSelectsAndAnotherTapToggles() {
        val first = selectionStep(emptySet(), "a", longPress = true)
        assertEquals(setOf("a"), first.ids)
        assertFalse(first.open)
        val second = selectionStep(first.ids, "b", longPress = false)
        assertEquals(setOf("a", "b"), second.ids)
        val cleared = selectionStep(setOf("a"), "a", longPress = false)
        assertTrue(cleared.ids.isEmpty())
        assertFalse(cleared.open)
        val open = selectionStep(emptySet(), "a", longPress = false)
        assertTrue(open.open)
    }

    @Test
    fun clearingTheLastMarkStaysClearedWhenThePressRepeats() {
        val idle = SelectionGate("", -1)
        val cleared = gatedSelection(setOf("a"), "a", longPress = false, idle, nowMs = 1_000)
        assertTrue(cleared.step.ids.isEmpty())
        assertFalse(cleared.step.open)
        val repeated = gatedSelection(cleared.step.ids, "a", longPress = false, cleared.gate, nowMs = 1_100)
        assertTrue(repeated.step.ids.isEmpty())
        assertFalse(repeated.step.open)
        val later = gatedSelection(emptySet(), "a", longPress = false, cleared.gate, nowMs = 1_400)
        assertTrue(later.step.open)
    }

    @Test
    fun aRepeatedPressDoesNotDropTheMarkJustMade() {
        val idle = SelectionGate("", -1)
        val marked = gatedSelection(emptySet(), "a", longPress = true, idle, nowMs = 1_000)
        assertEquals(setOf("a"), marked.step.ids)
        val repeated = gatedSelection(marked.step.ids, "a", longPress = false, marked.gate, nowMs = 1_100)
        assertEquals(setOf("a"), repeated.step.ids)
        assertFalse(repeated.step.open)
    }

    @Test
    fun openingPutsTheSessionBack() {
        val archived = archivedAfterAdd(setOf("a"), "b")
        val restored = archivedAfterOpen(archived, "b")
        assertEquals(setOf("a"), restored)
        assertSame(archived, archivedAfterOpen(archived, "missing"))
        assertSame(archived, archivedAfterAdd(archived, "a"))
        assertSame(archived, archivedAfterAdd(archived, "  "))
    }

    @Test
    fun storedIdsRoundTrip() {
        val raw = encodeArchived(setOf("one", "two"))
        assertEquals(setOf("one", "two"), decodeArchived(raw))
        assertTrue(decodeArchived(null).isEmpty())
        assertTrue(decodeArchived("not-json").isEmpty())
        assertFalse(decodeArchived("""["", "kept"]""").contains(""))
    }
}
