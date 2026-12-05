package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemBackTest {
    private val root = "C:\\Users\\dev\\projects\\demo-app"
    private val docs = "$root\\docs"
    private val kb = "$docs\\kb"

    @Test
    fun backNeverLeavesTheAppFromTheSessionList() {
        assertEquals(SystemBack.Stay, systemBack(AppPlace.Sessions))
        assertEquals(SystemBack.CloseArchive, systemBack(AppPlace.Sessions, archiveOpen = true))
        assertEquals(SystemBack.Sessions, systemBack(AppPlace.Chat, archiveOpen = true))
    }

    @Test
    fun otherScreensReturnToThePreviousOne() {
        assertEquals(SystemBack.Sessions, systemBack(AppPlace.Chat))
        assertEquals(SystemBack.Sessions, systemBack(AppPlace.NewSession))
        assertEquals(SystemBack.Sessions, systemBack(AppPlace.Settings))
        assertEquals(SystemBack.Settings, systemBack(AppPlace.Diagnostics))
        assertEquals(SystemBack.ClosePreview, systemBack(AppPlace.Preview))
    }

    @Test
    fun fileManagerWalksUpUntilTheProjectRootThenLeaves() {
        assertEquals(SystemBack.Folder(docs), systemBack(AppPlace.Files, kb, docs, root))
        assertEquals(SystemBack.Folder(root), systemBack(AppPlace.Files, docs, root, root))
        assertEquals(
            SystemBack.LeaveFiles,
            systemBack(AppPlace.Files, root, "C:\\Users\\dev\\projects", root),
        )
    }

    @Test
    fun fileManagerDoesNotClimbOutOfTheProject() {
        assertEquals(
            SystemBack.LeaveFiles,
            systemBack(AppPlace.Files, "C:\\Users\\dev\\projects", "C:\\Users\\dev", root),
        )
        assertFalse(isInsideFsPath("$root-extra\\docs", root))
        assertEquals(
            SystemBack.LeaveFiles,
            systemBack(AppPlace.Files, "$root-extra\\docs", "$root-extra", root),
        )
    }

    @Test
    fun missingParentInsideTheProjectLandsOnTheRoot() {
        assertEquals(SystemBack.Folder(root), fileManagerBack(kb, null, root))
        assertEquals(SystemBack.Folder(root), fileManagerBack(kb, "C:\\Users\\dev\\projects", root))
    }

    @Test
    fun pathsIgnoreSlashAndCase() {
        assertTrue(sameFsPath("C:/Users/dev/projects/demo-app/", root))
        assertEquals(
            SystemBack.Folder("C:/Users/dev/projects/demo-app/docs"),
            systemBack(AppPlace.Files, "c:/users/dev/projects/demo-app/docs/kb", "C:/Users/dev/projects/demo-app/docs", root),
        )
    }

    @Test
    fun filesWithoutASessionWalkUpThenLeave() {
        assertEquals(SystemBack.Folder(root), systemBack(AppPlace.Files, docs, root, null))
        assertEquals(
            SystemBack.LeaveFiles,
            systemBack(AppPlace.Files, "C:\\Users\\dev\\projects", "C:\\Users\\dev\\projects", null),
        )
    }
}
