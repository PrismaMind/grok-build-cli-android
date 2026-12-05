package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FsPreviewTest {
    @Test
    fun htmlAndImagesPreview() {
        assertTrue(canPreviewInWebView("C:\\proj\\docs\\kb\\proposals\\s4.html"))
        assertTrue(canPreviewInWebView("frame.JPG"))
        assertTrue(canPreviewInWebView("notes.md"))
        assertTrue(canPreviewInWebView("readme.TXT"))
        assertFalse(canPreviewInWebView("clip.mp4"))
        assertTrue(isHtmlFile("pack.HTML"))
    }

    @Test
    fun fileLabelKeepsTheFinalSuffix() {
        assertEquals(FileLabel("notes", ".md"), fileLabel("notes.md"))
        assertEquals(FileLabel("notes.backup", ".MD"), fileLabel("notes.backup.MD"))
        assertEquals(FileLabel("README", ""), fileLabel("README"))
        assertEquals(FileLabel(".gitignore", ""), fileLabel(".gitignore"))
        assertEquals(FileLabel("archive.", ""), fileLabel("archive."))
    }

    @Test
    fun overviewOnlyForImages() {
        assertFalse(previewLoadsOverview("docs/kb/octagram-rotace-sedadla-test.html"))
        assertFalse(previewLoadsOverview("notes.md"))
        assertFalse(previewLoadsOverview("readme.txt"))
        assertTrue(previewLoadsOverview("frame.JPG"))
    }
}
