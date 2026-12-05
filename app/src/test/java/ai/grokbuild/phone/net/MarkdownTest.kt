package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test
    fun headingsListsAndCode() {
        val src = """
            # Title
            Some **bold** and `code`.
            - one
            - two
            ```kotlin
            val x = 1
            ```
        """.trimIndent()
        val blocks = parseMarkdownBlocks(src)
        assertTrue(blocks[0] is MdBlock.Heading)
        assertEquals(1, (blocks[0] as MdBlock.Heading).level)
        assertTrue(blocks[1] is MdBlock.Paragraph)
        assertTrue(blocks[2] is MdBlock.ListBlock)
        assertEquals(2, (blocks[2] as MdBlock.ListBlock).items.size)
        assertTrue(blocks[3] is MdBlock.Code)
        assertTrue((blocks[3] as MdBlock.Code).text.contains("val x"))
        val spans = parseInlines("Some **bold** and `code`.")
        assertTrue(spans.any { it is MdSpan.Bold && it.text == "bold" })
        assertTrue(spans.any { it is MdSpan.Code && it.text == "code" })
    }

    @Test
    fun holeTableKeepsEachCellInItsColumn() {
        val src = """
            | Díra | Co chybí | Co s tím Chase udělal |
            |---|---|---|
            | Focus u stínu | SF a UF mají u jednoho archetypu stejné stínové jméno | V dílu 4 říká, že focus z archetypu nepozná. |
        """.trimIndent()
        val table = parseMarkdownBlocks(src).single() as MdBlock.Table
        assertEquals(listOf("Díra", "Co chybí", "Co s tím Chase udělal"), table.headers)
        assertEquals(3, table.rows.single().size)
        assertEquals("Focus u stínu", table.rows.single()[0])
        assertTrue(table.rows.single()[2].contains("nepozná"))
    }

    @Test
    fun headingStaysOneLineWhenTheCellsAreDigits() {
        assertEquals(48, tableColumnWidth(48, listOf(8, 8, 8)))
    }

    @Test
    fun oneLongBodyCellWrapsAndOrdinaryCellsStay() {
        assertEquals(110, tableColumnWidth(80, listOf(90, 100, 110, 900)))
    }

    @Test
    fun columnKeepsTheWidestWhenCellsAreClose() {
        assertEquals(480, tableColumnWidth(100, listOf(400, 420, 450, 480)))
    }

    @Test
    fun oneShortCellDoesNotShrinkAColumnOfLongOnes() {
        assertEquals(840, tableColumnWidth(40, listOf(40, 800, 820, 840)))
    }

    @Test
    fun aHeadingAloneSetsTheColumn() {
        assertEquals(900, tableColumnWidth(900, emptyList()))
        assertEquals(0, tableColumnWidth(0, emptyList()))
    }

    @Test
    fun tableAndLink() {
        val src = """
            | a | b |
            | --- | --- |
            | 1 | 2 |
            See [docs](https://example.com).
        """.trimIndent()
        val blocks = parseMarkdownBlocks(src)
        val table = blocks[0] as MdBlock.Table
        assertEquals(listOf("a", "b"), table.headers)
        assertEquals("2", table.rows[0][1])
        val spans = parseInlines("See [docs](https://example.com).")
        val link = spans.filterIsInstance<MdSpan.Link>().single()
        assertEquals("docs", link.label)
        assertEquals("https://example.com", link.url)
    }

    @Test
    fun underscoreInAFileNameIsNotItalic() {
        val spans = parseInlines("Open docs/my_file.md please")
        assertEquals(listOf("Open docs/my_file.md please"), spans.filterIsInstance<MdSpan.Text>().map { it.text })
        assertTrue(spans.none { it is MdSpan.Italic })
    }

    @Test
    fun fencedBlockCopyIsOnlyTheInside() {
        val src = """
            Spusť:

            ```text
            /goal Implement and empirically verify the approved plan file: docs/plans/faze-1-web-plan.md

            Scope rules (mandatory):
            - That file is the complete specification.
            ```

            Hotovo. `inline` stays in the message.
        """.trimIndent()
        assertEquals(
            listOf(
                """
                /goal Implement and empirically verify the approved plan file: docs/plans/faze-1-web-plan.md

                Scope rules (mandatory):
                - That file is the complete specification.
                """.trimIndent(),
            ),
            fencedBlockCopies(src),
        )
    }

    @Test
    fun eachFenceCopiesOnItsOwnAndABlankFenceDoesNot() {
        val src = """
            ```
            first
            ```
            mezi
            ```kotlin
            second
            ```
            ```
            ```
        """.trimIndent()
        assertEquals(listOf("first", "second"), fencedBlockCopies(src))
    }

    @Test
    fun sessionInfoStyleIsVisible() {
        val src = "**Title:** Hello\n\n**Session ID:** abc\n\nHotovo."
        val blocks = parseMarkdownBlocks(src)
        assertTrue(blocks.isNotEmpty())
        assertTrue(blocks.any { it is MdBlock.Paragraph && it.text.contains("Hotovo") })
    }

    @Test
    fun mergeKeepsLongerLiveAssistant() {
        val current = listOf(ChatItem.Assistant("finální odpověď která je delší"))
        val fetched = listOf(ChatItem.Tool("1", "read_file", "completed", "", "ok"))
        val merged = mergeFetchedChat(current, fetched)
        assertTrue(merged.any { it is ChatItem.Assistant && it.text.contains("finální") })
    }
}
