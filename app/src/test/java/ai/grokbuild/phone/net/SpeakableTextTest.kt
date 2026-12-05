package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakableTextTest {
    @Test
    fun table_separatorDoesNotSurviveAsDashRun_andCellsAreReadable() {
        val raw = """
            | Nazev | Cena |
            |-------|------|
            | Ruze | 120 |
            | Tulipan | 80 |
        """.trimIndent()
        val speak = SpeakableText.toSpeakable(raw)
        assertFalse("separator dashes must not remain as long run", Regex("-{3,}").containsMatchIn(speak))
        assertFalse("pipe markup must not be spoken", speak.contains("|"))
        assertTrue(speak.contains("Nazev") || speak.contains("Ruze"))
        assertTrue(speak.contains("120"))
        assertTrue(speak.contains("80"))
        assertTrue(speak.contains("Ruze") || speak.contains("Tulipan"))
    }

    @Test
    fun boldAndItalic_markersStripped() {
        val speak = SpeakableText.toSpeakable("To je **dulezite** a *lehke* plus __silne__ a _em_.")
        assertFalse(speak.contains("**"))
        assertFalse(speak.contains("__"))
        assertTrue(speak.contains("dulezite"))
        assertTrue(speak.contains("lehke"))
        assertTrue(speak.contains("silne"))
    }

    @Test
    fun list_markersNotSpokenAsSyntax() {
        val raw = """
            - jedna
            - dve
            1. first
            2. second
        """.trimIndent()
        val speak = SpeakableText.toSpeakable(raw)
        assertFalse(speak.trimStart().startsWith("- "))
        assertTrue(speak.contains("jedna"))
        assertTrue(speak.contains("dve"))
        assertTrue(speak.contains("first"))
        assertTrue(speak.contains("second"))
    }

    @Test
    fun fencedCode_noFenceMarkers() {
        val raw = "pred\n```js\nconst x = 1;\n```\npo"
        val speak = SpeakableText.toSpeakable(raw)
        assertFalse(speak.contains("```"))
        assertTrue(speak.contains("pred"))
        assertTrue(speak.contains("po"))
        assertFalse("language tag alone as fence junk", speak.trim() == "js")
    }

    @Test
    fun heading_hashesStripped() {
        val speak = SpeakableText.toSpeakable("## Nadpis sekce\n\nOdstavec.")
        assertFalse(speak.contains("##"))
        assertFalse(speak.startsWith("#"))
        assertTrue(speak.contains("Nadpis sekce"))
        assertTrue(speak.contains("Odstavec"))
    }

    @Test
    fun gfmLink_speaksLabelNotUrlMarkup() {
        val speak = SpeakableText.toSpeakable("Viz [dokumentace](https://example.com/path) pro detail.")
        assertFalse(speak.contains("]("))
        assertTrue(speak.contains("dokumentace"))
        assertFalse(speak.contains("](https://"))
    }

    @Test
    fun bareUrl_doesNotExpandQueryNoise_hostOk() {
        val speak = SpeakableText.toSpeakable("Otevri https://example.com/foo?x=1&y=2 prosim.")
        assertTrue(speak.contains("example.com") || speak.contains("link") || speak.contains("Otevri"))
        assertFalse("query string should be softened", speak.contains("x=1&y=2"))
    }

    @Test
    fun horizontalRule_notSpokenAsDashes() {
        val speak = SpeakableText.toSpeakable("nahore\n\n---\n\ndole")
        assertFalse(Regex("-{3,}").containsMatchIn(speak))
        assertTrue(speak.contains("nahore"))
        assertTrue(speak.contains("dole"))
    }

    @Test
    fun emptyAndBlank_safe() {
        assertEquals("", SpeakableText.toSpeakable(""))
        assertEquals("", SpeakableText.toSpeakable("   \n  "))
    }

    @Test
    fun longPlainLineStillSpeaks() {
        val line = "Ahoj svete. ".repeat(2000)
        val speak = SpeakableText.toSpeakable(line)
        assertTrue(speak.startsWith("Ahoj"))
        assertTrue(speak.length > 1000)
    }

    @Test
    fun longSpeechIsSplitUnderTheEngineLimit() {
        val text = "Slovo cislo. ".repeat(800)
        val slices = SpeakableText.speechSlices(text, 350)
        assertTrue(slices.size > 1)
        assertTrue(slices.all { it.length <= 350 })
        val words = text.trim().split(Regex("\\s+"))
        val spoken = slices.joinToString(" ").split(Regex("\\s+"))
        assertEquals(words, spoken)
    }

    @Test(timeout = 3000)
    fun manyDotsDoNotHangSpeech() {
        val line = "a.".repeat(4000)
        val speak = SpeakableText.toSpeakable(line)
        assertTrue(speak.contains("a."))
    }
}
