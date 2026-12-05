package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatFileLinkTest {
    private val root = "C:\\Users\\dev\\projects\\demo-app"

    @Test
    fun relativeAndAbsolutePathsInsideTheProject() {
        assertEquals(
            "$root\\docs\\kb\\a.html",
            resolveProjectFile("docs/kb/a.html", root),
        )
        assertEquals(
            "$root\\docs\\kb\\a.md",
            resolveProjectFile("$root\\docs\\kb\\a.md", root),
        )
        assertEquals(
            "$root\\README.MD",
            resolveProjectFile("README.MD", root),
        )
        assertEquals(
            "$root\\notes\\readme.txt",
            resolveProjectFile("notes/readme.txt", root),
        )
    }

    @Test
    fun projectPrefixStillLandsInsideTheProject() {
        assertEquals(
            "$root\\docs\\kb\\octagram-rotace-sedadla-test.html",
            resolveProjectFile("demo-app/docs/kb/octagram-rotace-sedadla-test.html", root),
        )
    }

    @Test
    fun rejectsPathsOutsideTheProject() {
        assertNull(resolveProjectFile("C:\\Windows\\note.md", root))
        assertNull(resolveProjectFile("../secret.md", root))
        assertNull(resolveProjectFile("docs/../../secret.html", root))
        assertNull(resolveProjectFile("https://example.com/a.md", root))
        assertNull(resolveProjectFile("clip.mp4", root))
        assertNull(resolveProjectFile("docs/", root))
    }

    @Test
    fun findsALinkInASentenceWithoutTheTrailingDot() {
        val text = "Otevři docs/kb/a.html a taky `notes.md`."
        val links = chatFileLinks(text, root)
        assertEquals(listOf("docs/kb/a.html", "notes.md"), links.map { text.substring(it.start, it.endExclusive) })
        assertTrue(links[0].absolutePath.endsWith("\\docs\\kb\\a.html"))
        assertTrue(links[1].absolutePath.endsWith("\\notes.md"))
    }

    @Test
    fun plainTextFileIsALinkWithoutTheTrailingDot() {
        val text = "Viz notes/readme.txt a taky `my_file.txt`."
        val links = chatFileLinks(text, root)
        assertEquals(listOf("notes/readme.txt", "my_file.txt"), links.map { text.substring(it.start, it.endExclusive) })
        assertTrue(links[0].absolutePath.endsWith("\\notes\\readme.txt"))
        assertTrue(links[1].absolutePath.endsWith("\\my_file.txt"))
    }
}
