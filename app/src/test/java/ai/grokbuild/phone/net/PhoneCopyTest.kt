package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCopyTest {
    private fun file(name: String, path: String = "C:\\proj\\$name") =
        FsEntry(name = name, path = path, dir = false, mtimeMs = 1)

    @Test
    fun longPressSelectsFilesAndIgnoresFolders() {
        val folder = FsEntry(name = "src", path = "C:\\proj\\src", dir = true, mtimeMs = 1)
        var selected = emptySet<String>()
        selected = fileSelectionAfterToggle(selected, folder)
        assertTrue(selected.isEmpty())
        val note = file("note.txt")
        selected = fileSelectionAfterToggle(selected, note)
        selected = fileSelectionAfterToggle(selected, file("b.kt"))
        assertEquals(setOf(note.path, "C:\\proj\\b.kt"), selected)
        selected = fileSelectionAfterToggle(selected, note)
        assertFalse(selected.contains(note.path))
        assertEquals("note.txt", copyFileName(note.path))
        assertEquals("secret.txt", copyFileName("C:\\proj\\..\\secret.txt"))
        assertEquals(null, copyFileName(".."))
        assertEquals("text/plain", copyMime("App.kt"))
        assertEquals("image/png", copyMime("icon.PNG"))
        assertEquals("1 file saved to the selected folder.", copyResultNotice(1, emptyList()))
        assertTrue(copyResultNotice(1, listOf("a.txt")).contains("failed"))
        println("assert pass file select skips folders and copy notice counts files")
    }

    @Test
    fun uploadKeepsTheFileNameAndReportsThePcFolder() {
        assertEquals("Poznámka.txt", uploadBaseName("C:\\phone\\Poznámka.txt"))
        assertEquals("secret.txt", uploadBaseName("../secret.txt"))
        assertEquals(null, uploadBaseName(".."))
        assertEquals(null, uploadBaseName("CON"))
        assertEquals(null, uploadBaseName("demo."))
        assertEquals("1 file uploaded to PC.", uploadResultNotice(1, emptyList()))
        assertEquals("2 files uploaded to PC.", uploadResultNotice(2, emptyList()))
        assertTrue(uploadResultNotice(1, listOf("clip.mp4: File type not allowed")).contains("failed"))
        assertEquals(
            "File type not allowed",
            uploadFailureText("HTTP 415: {\"ok\":false,\"error\":\"File type not allowed\"}"),
        )
        println("assert pass phone upload name stays a single file in the open folder")
    }
}
