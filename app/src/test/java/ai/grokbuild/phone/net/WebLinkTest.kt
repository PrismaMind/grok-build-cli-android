package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebLinkTest {
    private val root = "C:\\Users\\dev\\projects\\demo-app"

    @Test
    fun acceptsHttpAndHttpsOnly() {
        assertEquals("https://example.com/a", webUrl("https://example.com/a"))
        assertEquals("http://example.com/a", webUrl("  <http://example.com/a> "))
        assertNull(webUrl("javascript:alert(1)"))
        assertNull(webUrl("file:///C:/note.html"))
        assertNull(webUrl("https://"))
        assertNull(webUrl("notes/readme.html"))
    }

    @Test
    fun visibleLabelKeepsADifferentAddress() {
        assertEquals("docs (https://example.com)", visibleWebLink("docs", "https://example.com"))
        assertEquals("https://example.com", visibleWebLink("https://example.com", "https://example.com"))
        assertEquals("https://example.com", visibleWebLink("  ", "https://example.com"))
    }

    @Test
    fun bareAddressDropsTheTrailingPeriodAndUnbalancedParen() {
        val text = "Otevri https://example.com/a.html. a (https://example.com/b) a https://en.wikipedia.org/wiki/Foo_(bar)."
        val links = webLinksInText(text)
        assertEquals(
            listOf(
                "https://example.com/a.html",
                "https://example.com/b",
                "https://en.wikipedia.org/wiki/Foo_(bar)",
            ),
            links.map { it.url },
        )
        assertEquals("https://example.com/a.html", text.substring(links[0].start, links[0].endExclusive))
        assertTrue(text[links[0].endExclusive] == '.')
    }

    @Test
    fun sentenceKeepsTheProjectFileAndTheWebAddress() {
        val text = "Viz docs/kb/a.html a https://example.com/x."
        val links = chatTextLinks(text, root)
        assertTrue(links[0] is ChatTextLink.File)
        assertTrue((links[0] as ChatTextLink.File).absolutePath.endsWith("\\docs\\kb\\a.html"))
        val web = links[1] as ChatTextLink.Web
        assertEquals("https://example.com/x", web.url)
        assertEquals("https://example.com/x", text.substring(web.start, web.endExclusive))
    }

    @Test
    fun webAddressIsNotAProjectFile() {
        val text = "https://example.com/a.md"
        val links = chatTextLinks(text, root)
        assertEquals(1, links.size)
        assertTrue(links[0] is ChatTextLink.Web)
    }
}
