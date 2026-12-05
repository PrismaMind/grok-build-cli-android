package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionProjectsTest {
    private fun row(
        id: String,
        cwd: String,
        folder: String = "",
        working: Boolean = false,
        compacting: Boolean = false,
        lastActionAt: String = "",
    ) = SessionInfo(
        id = id,
        cwd = cwd,
        title = id,
        summary = "",
        model = "",
        updatedAt = "2026-10-01T10:00:00Z",
        messages = 1,
        folder = folder.ifBlank { pathTail(cwd) },
        working = working,
        compacting = compacting,
        lastActionAt = lastActionAt,
    )

    private fun pathTail(cwd: String): String {
        val parts = cwd.replace('/', '\\').trim().trim('\\').split('\\').filter { it.isNotEmpty() }
        return parts.lastOrNull().orEmpty()
    }

    @Test
    fun groupsFollowFirstSeenAndKeepRowOrder() {
        val app = "C:\\Users\\dev\\projects\\app"
        val other = "C:\\Users\\dev\\projects\\other"
        val sections = projectSections(
            listOf(
                row("a2", app, lastActionAt = "2026-10-31T12:00:00Z"),
                row("b1", other, lastActionAt = "2026-10-30T12:00:00Z"),
                row("a1", app, lastActionAt = "2026-10-29T12:00:00Z"),
            ),
            emptySet(),
        )
        assertEquals(listOf("app", "other"), sections.map { it.title })
        assertEquals(listOf("a2", "a1"), sections[0].shown.map { it.id })
        assertEquals("2026-10-31T12:00:00Z", sections[0].lastActionAt)
        assertEquals(2, sections[0].count)
        assertEquals(0, sections[0].hiddenCount)
    }

    @Test
    fun samePathWithDifferentSlashesIsOneProject() {
        val sections = projectSections(
            listOf(
                row("a", "C:/Users/dev/projects/app"),
                row("b", "C:\\Users\\dev\\projects\\app"),
            ),
            emptySet(),
        )
        assertEquals(1, sections.size)
        assertEquals(listOf("a", "b"), sections[0].shown.map { it.id })
        assertEquals("app", sections[0].title)
    }

    @Test
    fun sharedFolderNameShowsTheParent() {
        val sections = projectSections(
            listOf(
                row("a", "C:\\Users\\dev\\projects\\app"),
                row("b", "C:\\Users\\dev\\other\\app"),
            ),
            emptySet(),
        )
        assertEquals(listOf("app · projects", "app · other"), sections.map { it.title })
    }

    @Test
    fun sharedParentFallsBackToTheFullPath() {
        val first = "C:\\work\\a\\lib"
        val second = "D:\\work\\a\\lib"
        val sections = projectSections(listOf(row("a", first), row("b", second)), emptySet())
        assertEquals(listOf(first, second), sections.map { it.title })
    }

    @Test
    fun blankCwdIsOneUntitledProject() {
        val sections = projectSections(
            listOf(row("a", "", folder = ""), row("b", "  ", folder = "")),
            emptySet(),
        )
        assertEquals(1, sections.size)
        assertEquals("No folder", sections[0].title)
        assertEquals(listOf("a", "b"), sections[0].shown.map { it.id })
    }

    @Test
    fun collapsedProjectKeepsFiveAndPinsLiveRows() {
        val cwd = "C:\\Users\\dev\\projects\\app"
        val rows = (1..8).map { n ->
            row(
                id = "s$n",
                cwd = cwd,
                working = n == 7,
                compacting = n == 8,
            )
        }
        val collapsed = projectSections(rows, emptySet())
        assertEquals(PROJECT_PREVIEW, 5)
        assertEquals(listOf("s1", "s2", "s3", "s4", "s5", "s7", "s8"), collapsed[0].shown.map { it.id })
        assertEquals(1, collapsed[0].hiddenCount)
        assertFalse(collapsed[0].expanded)
        assertTrue(collapsed[0].working)
        assertTrue(collapsed[0].compacting)

        val open = projectSections(rows, setOf(collapsed[0].key))
        assertEquals((1..8).map { "s$it" }, open[0].shown.map { it.id })
        assertEquals(0, open[0].hiddenCount)
        assertTrue(open[0].expanded)
    }

    @Test
    fun finishedRowInsideThePreviewIsNotPinnedAgain() {
        val cwd = "C:\\Users\\dev\\projects\\app"
        val rows = listOf(
            row("s1", cwd, working = true),
            row("s2", cwd),
            row("s3", cwd, compacting = true),
        )
        val section = projectSections(rows, emptySet(), limit = 2).single()
        assertEquals(listOf("s1", "s2", "s3"), section.shown.map { it.id })
        assertEquals(0, section.hiddenCount)
    }
}
