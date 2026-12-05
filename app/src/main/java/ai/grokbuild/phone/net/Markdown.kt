package ai.grokbuild.phone.net

sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class Code(val lang: String, val text: String) : MdBlock()
    data class ListBlock(val ordered: Boolean, val items: List<String>) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data object Rule : MdBlock()
}

sealed class MdSpan {
    data class Text(val text: String) : MdSpan()
    data class Bold(val text: String) : MdSpan()
    data class Italic(val text: String) : MdSpan()
    data class Code(val text: String) : MdSpan()
    data class Link(val label: String, val url: String) : MdSpan()
}

fun parseMarkdownBlocks(src: String): List<MdBlock> {
    val lines = src.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val out = ArrayList<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            i++
            continue
        }
        if (trimmed.startsWith("```")) {
            val lang = trimmed.removePrefix("```").trim()
            val buf = StringBuilder()
            i++
            while (i < lines.size && !lines[i].trim().startsWith("```")) {
                if (buf.isNotEmpty()) buf.append('\n')
                buf.append(lines[i])
                i++
            }
            if (i < lines.size) i++
            out += MdBlock.Code(lang, buf.toString())
            continue
        }
        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            out += MdBlock.Rule
            i++
            continue
        }
        val heading = Regex("^(#{1,6})\\s+(.*)$").matchEntire(trimmed)
        if (heading != null) {
            out += MdBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
            i++
            continue
        }
        if (trimmed.startsWith(">")) {
            val parts = ArrayList<String>()
            while (i < lines.size && lines[i].trim().startsWith(">")) {
                parts += lines[i].trim().removePrefix(">").trim()
                i++
            }
            out += MdBlock.Quote(parts.joinToString(" "))
            continue
        }
        if (isTableRow(trimmed) && i + 1 < lines.size && isTableSep(lines[i + 1].trim())) {
            val headers = splitTableRow(trimmed)
            i += 2
            val rows = ArrayList<List<String>>()
            while (i < lines.size && isTableRow(lines[i].trim())) {
                rows += splitTableRow(lines[i].trim())
                i++
            }
            out += MdBlock.Table(headers, rows)
            continue
        }
        val bullet = Regex("^[-*+]\\s+(.*)$").matchEntire(trimmed)
        if (bullet != null) {
            val items = ArrayList<String>()
            while (i < lines.size) {
                val m = Regex("^[-*+]\\s+(.*)$").matchEntire(lines[i].trim()) ?: break
                items += m.groupValues[1]
                i++
            }
            out += MdBlock.ListBlock(false, items)
            continue
        }
        val numbered = Regex("^\\d+[.)]\\s+(.*)$").matchEntire(trimmed)
        if (numbered != null) {
            val items = ArrayList<String>()
            while (i < lines.size) {
                val m = Regex("^\\d+[.)]\\s+(.*)$").matchEntire(lines[i].trim()) ?: break
                items += m.groupValues[1]
                i++
            }
            out += MdBlock.ListBlock(true, items)
            continue
        }
        val para = StringBuilder(trimmed)
        i++
        while (i < lines.size) {
            val n = lines[i].trim()
            if (n.isEmpty()) break
            if (n.startsWith("```") || n.startsWith("#") || n == "---" ||
                n.startsWith(">") || n.matches(Regex("^[-*+]\\s+.*")) ||
                n.matches(Regex("^\\d+[.)]\\s+.*")) || isTableRow(n)
            ) break
            para.append(' ').append(n)
            i++
        }
        out += MdBlock.Paragraph(para.toString())
    }
    return out
}

fun parseInlines(src: String): List<MdSpan> {
    val out = ArrayList<MdSpan>()
    val s = src
    val protected = fileTokenRanges(s)
    var i = 0
    fun flushText(from: Int, to: Int) {
        if (to > from) out += MdSpan.Text(s.substring(from, to))
    }
    while (i < s.length) {
        val cover = protected.firstOrNull { i in it }
        if (cover != null) {
            out += MdSpan.Text(s.substring(i, cover.last + 1))
            i = cover.last + 1
            continue
        }
        if (s.startsWith("![", i)) {
            val parsed = parseLink(s, i + 1) // skip !
            if (parsed != null) {
                out += MdSpan.Text(parsed.first.ifBlank { "image" })
                i = parsed.third
                continue
            }
        }
        if (s[i] == '[') {
            val parsed = parseLink(s, i)
            if (parsed != null) {
                out += MdSpan.Link(parsed.first, parsed.second)
                i = parsed.third
                continue
            }
        }
        if (s[i] == '`') {
            val end = s.indexOf('`', i + 1)
            if (end > i) {
                out += MdSpan.Code(s.substring(i + 1, end))
                i = end + 1
                continue
            }
        }
        if (s.startsWith("**", i) || s.startsWith("__", i)) {
            val mark = s.substring(i, i + 2)
            val end = s.indexOf(mark, i + 2)
            if (end > i) {
                out += MdSpan.Bold(s.substring(i + 2, end))
                i = end + 2
                continue
            }
        }
        if ((s[i] == '*' || s[i] == '_') && i + 1 < s.length && s[i + 1] != ' ') {
            val mark = s[i]
            val end = s.indexOf(mark, i + 1)
            if (end > i + 1) {
                out += MdSpan.Italic(s.substring(i + 1, end))
                i = end + 1
                continue
            }
        }
        val next = nextSpecial(s, i + 1, protected)
        flushText(i, next)
        i = next
    }
    return out
}

private fun nextSpecial(s: String, from: Int, protected: List<IntRange>): Int {
    var j = from
    while (j < s.length) {
        val cover = protected.firstOrNull { j in it }
        if (cover != null) {
            j = cover.last + 1
            continue
        }
        val c = s[j]
        if (c == '`' || c == '[' || c == '*' || c == '_' || (c == '!' && j + 1 < s.length && s[j + 1] == '[')) {
            return j
        }
        j++
    }
    return s.length
}

/** Triple: label, url, index after. */
private fun parseLink(s: String, at: Int): Triple<String, String, Int>? {
    if (at >= s.length || s[at] != '[') return null
    val close = s.indexOf(']', at + 1)
    if (close < 0) return null
    if (close + 1 >= s.length || s[close + 1] != '(') return null
    val end = s.indexOf(')', close + 2)
    if (end < 0) return null
    val label = s.substring(at + 1, close)
    val url = s.substring(close + 2, end)
    return Triple(label, url, end + 1)
}

private fun isTableRow(line: String): Boolean =
    line.startsWith("|") && line.endsWith("|") && line.count { it == '|' } >= 2

private fun isTableSep(line: String): Boolean =
    isTableRow(line) && line.replace("|", "").replace(":", "").replace("-", "").replace(" ", "").isEmpty()

private fun splitTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

/**
 * Width of one column. [header] is the single-line width of the heading.
 * The column is at least that wide, so the heading stays on one line.
 * Body cells at most twice the median stay on one line too.
 * A body cell longer than that wraps.
 */
fun tableColumnWidth(header: Int, body: List<Int>): Int {
    val heading = header.coerceAtLeast(0)
    return maxOf(heading, ordinaryColumnWidth(body))
}

private fun ordinaryColumnWidth(cellWidths: List<Int>): Int {
    val sorted = cellWidths.filter { it > 0 }.sorted()
    if (sorted.isEmpty()) return 0
    if (sorted.size == 1) return sorted[0]
    val median = sorted[(sorted.size - 1) / 2]
    val limit = median.toLong() * 2
    return sorted.filter { it.toLong() <= limit }.max()
}

fun isMdFile(path: String): Boolean = path.lowercase().endsWith(".md")

/** Text a fenced block puts on the clipboard: the inside of the fence, blank blocks omitted. */
fun codeBlockCopyText(block: MdBlock.Code): String? = block.text.takeIf { it.isNotBlank() }

fun fencedBlockCopies(src: String): List<String> =
    parseMarkdownBlocks(src).filterIsInstance<MdBlock.Code>().mapNotNull { codeBlockCopyText(it) }
