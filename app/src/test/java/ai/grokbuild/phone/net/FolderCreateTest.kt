package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderCreateTest {
    private val projects = "C:\\Users\\dev\\projects"

    @Test
    fun openDirectoryAsksForAName() {
        val plan = planNewFolder(projects, projects, currentExists = true)
        assertEquals(FolderPlan.AskName(projects), plan)
        assertEquals(
            FolderPlan.AskName(projects),
            planNewFolder(projects, "C:/Users/dev/projects/", currentExists = true),
        )
    }

    @Test
    fun typedPathAndShortNameBecomeTheNewFolder() {
        assertEquals(
            FolderPlan.Make("$projects\\demo"),
            planNewFolder(projects, "$projects\\demo", currentExists = true),
        )
        assertEquals(
            FolderPlan.Make("$projects\\demo"),
            planNewFolder(projects, "demo", currentExists = true),
        )
        assertEquals(
            FolderPlan.Make("$projects\\a\\b"),
            planNewFolder(projects, "a/b", currentExists = true),
        )
    }

    @Test
    fun missingOpenPathIsCreatedInsteadOfAsking() {
        assertEquals(
            FolderPlan.Make("$projects\\demo"),
            planNewFolder("$projects\\demo", "$projects\\demo", currentExists = false),
        )
    }

    @Test
    fun sessionUsesAnOpenDirectoryAndCreatesANewOne() {
        assertEquals(FolderPlan.Ready(projects), planSessionFolder(projects, projects, currentExists = true))
        assertEquals(
            FolderPlan.Make("$projects\\demo"),
            planSessionFolder(projects, "$projects\\demo", currentExists = true),
        )
        assertEquals(
            FolderPlan.Make("$projects\\demo"),
            planSessionFolder(projects, "demo", currentExists = true),
        )
    }

    @Test
    fun filesCreatesAChildAndRefusesAClosedListing() {
        assertEquals(FolderPlan.Make("$projects\\src"), filesNewFolder(projects, null, "src"))
        assertEquals(FolderPlan.Make("$projects\\src"), filesNewFolder("$projects\\", null, " src "))
        assertEquals(FolderPlan.Invalid("Open a folder first"), filesNewFolder(null, null, "src"))
        assertEquals(FolderPlan.Invalid("Open a folder first"), filesNewFolder("  ", null, "src"))
        assertEquals(FolderPlan.Invalid("Could not open this folder"), filesNewFolder(projects, "ENOENT", "src"))
        assertEquals(
            FolderPlan.Invalid("Name is reserved by Windows"),
            filesNewFolder(projects, null, "CON"),
        )
    }

    @Test
    fun namesWindowsRejectsStayInvalid() {
        assertEquals(
            FolderPlan.Invalid("Name is reserved by Windows"),
            planNamedFolder(projects, "CON"),
        )
        assertEquals(
            FolderPlan.Invalid("Name contains an invalid character"),
            planNamedFolder(projects, "a/b"),
        )
        assertNull(folderNameProblem("my app"))
        assertTrue(planNewFolder(projects, "..\\secret", currentExists = true) is FolderPlan.Invalid)
        assertTrue(planNewFolder(projects, "\\\\server\\share", currentExists = true) is FolderPlan.Invalid)
        assertEquals(FolderPlan.Invalid("Enter a path"), planNewFolder(projects, "  ", currentExists = true))
    }

    @Test
    fun bridgeErrorUsesTheJsonMessage() {
        assertEquals(
            "Path is outside the projects folder",
            bridgeFailureText(
                "HTTP 403: {\"ok\":false,\"error\":\"Path is outside the projects folder\"}",
                "Failed to create folder",
            ),
        )
        assertEquals(
            "Bridge doesn't support folder creation yet. Try again shortly.",
            bridgeFailureText("HTTP 404: {\"error\":\"not found\"}", "Failed to create folder"),
        )
        assertEquals(
            "Failed to create folder",
            bridgeFailureText("offline", "Failed to create folder"),
        )
    }

    @Test
    fun missingDirectoryHintStaysShort() {
        assertEquals(
            "This folder doesn't exist yet. Create it or edit the path.",
            missingFolderNote("ENOENT: no such file or directory, scandir 'C:\\missing'"),
        )
        assertEquals("", missingFolderNote(null))
        assertEquals("", missingFolderNote("EPERM"))
    }
}
