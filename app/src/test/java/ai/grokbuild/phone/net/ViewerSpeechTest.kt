package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerSpeechTest {
    @Test
    fun markdownUsesTheSameSpeechCleanupAsBubbles() {
        val speak = viewerSpeakable("notes.md", "## Nadpis\n\nOdstavec s **tučným**.")
        assertFalse(speak.contains("##"))
        assertFalse(speak.contains("**"))
        assertTrue(speak.contains("Nadpis"))
        assertTrue(speak.contains("tučným"))
        assertTrue(viewerCanSpeak("Notes.MD"))
        assertFalse(viewerCanSpeak("photo.png"))
    }

    @Test
    fun htmlDropsTagsScriptsAndDecodesEntities() {
        val raw = "<h1>Ahoj &amp; den</h1><script>secret()</script><p>Text</p>"
        val speak = viewerSpeakable("page.html", raw)
        assertTrue(speak.contains("Ahoj & den"))
        assertTrue(speak.contains("Text"))
        assertFalse(speak.contains("secret"))
        assertFalse(speak.contains("<"))
        assertTrue(viewerCanSpeak("pack.HTM"))
    }

    @Test
    fun plainTextSpeaksTheFileBody() {
        val speak = viewerSpeakable("notes.txt", "Ahoj\nřádek")
        assertTrue(speak.contains("Ahoj"))
        assertTrue(speak.contains("řádek"))
        assertTrue(viewerCanSpeak("NOTES.TXT"))
    }

    @Test
    fun speechButtonPausesTheCurrentClipAndSpeaksWhenTheTextIsReady() {
        assertEquals(PreviewSpeechStep.Pause, previewSpeechStep("Ahoj", "Ahoj", true))
        assertEquals(PreviewSpeechStep.Speak, previewSpeechStep("Ahoj", "Ahoj", false))
        assertEquals(PreviewSpeechStep.Speak, previewSpeechStep("Ahoj", "Jiné", true))
        assertEquals(PreviewSpeechStep.Speak, previewSpeechStep("Ahoj", null, true))
        assertEquals(PreviewSpeechStep.Prepare, previewSpeechStep("  ", "", false))
    }

    @Test
    fun plainFallbackKeepsWordsWhenTheFileIsOnlyARule() {
        val spoken = viewerSpeechOrPlain("notes.txt", "---")
        assertTrue(spoken.contains("---"))
        assertTrue(viewerSpeechOrPlain("notes.txt", "Ahoj svete").contains("Ahoj"))
    }
}
