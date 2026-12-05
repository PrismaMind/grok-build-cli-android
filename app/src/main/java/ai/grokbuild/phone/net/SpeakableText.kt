package ai.grokbuild.phone.net

/**
 * Plain-speech form of a chat bubble for Android TTS.
 * Display stays on [parseMarkdownBlocks]; this path is speak-only.
 */
object SpeakableText {
    private val BARE_URL = Regex("""https?://[^\s\])"'<>]+""")

    fun toSpeakable(raw: String): String {
        if (raw.isBlank()) return ""
        val blocks = runCatching { parseMarkdownBlocks(raw) }.getOrDefault(emptyList())
        val body = if (blocks.isEmpty()) {
            softenBareUrls(inlinesToSpeech(raw))
        } else {
            blocks.mapNotNull { speakBlock(it) }.filter { it.isNotBlank() }.joinToString("\n\n")
        }
        return body
            .replace(Regex("[ \t]+\n"), "\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .replace(Regex("[ \t]{2,}"), " ")
            .trim()
    }

    /**
     * Pieces short enough for [android.speech.tts.TextToSpeech.speak].
     * A longer call is rejected and the play control never stays on pause.
     */
    fun speechSlices(text: String, maxLen: Int): List<String> {
        val max = maxLen.coerceAtLeast(1)
        val src = text.trim()
        if (src.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var i = 0
        while (i < src.length) {
            if (src.length - i <= max) {
                val tail = src.substring(i).trim()
                if (tail.isNotEmpty()) out += tail
                break
            }
            val window = src.substring(i, i + max)
            val breakAt = listOf(
                window.lastIndexOf("\n\n"),
                window.lastIndexOf(". "),
                window.lastIndexOf("? "),
                window.lastIndexOf("! "),
                window.lastIndexOf(' '),
            ).filter { it >= max / 5 }.maxOrNull()
            val end = if (breakAt != null) i + breakAt + 1 else i + max
            val slice = src.substring(i, end.coerceAtMost(src.length)).trim()
            if (slice.isNotEmpty()) out += slice
            val next = end.coerceAtMost(src.length)
            i = if (next > i) next else (i + max).coerceAtMost(src.length)
        }
        return out
    }

    private fun speakBlock(block: MdBlock): String? = when (block) {
        is MdBlock.Heading -> inlinesToSpeech(block.text)
        is MdBlock.Paragraph -> inlinesToSpeech(block.text)
        is MdBlock.Quote -> inlinesToSpeech(block.text)
        is MdBlock.Code -> {
            val short = block.text.lines().joinToString(" ") { it.trim() }.take(120)
            if (short.isBlank()) "code block." else "code block: $short."
        }
        is MdBlock.ListBlock -> block.items.joinToString(". ") { inlinesToSpeech(it) }
        is MdBlock.Table -> speakTable(block)
        MdBlock.Rule -> null
    }

    private fun speakTable(table: MdBlock.Table): String {
        if (table.headers.isEmpty() && table.rows.isEmpty()) return ""
        val sb = StringBuilder("Table: ")
        val maxRows = 12
        table.rows.take(maxRows).forEachIndexed { idx, row ->
            if (idx > 0) sb.append(". ")
            val parts = mutableListOf<String>()
            val cols = maxOf(table.headers.size, row.size)
            for (c in 0 until cols) {
                val h = table.headers.getOrNull(c)?.takeIf { it.isNotBlank() }
                val v = row.getOrNull(c)?.takeIf { it.isNotBlank() } ?: continue
                parts += if (h != null) "$h: $v" else v
            }
            sb.append(parts.joinToString(", "))
        }
        if (table.rows.size > maxRows) {
            sb.append(". More rows are in chat")
        }
        sb.append('.')
        return sb.toString()
    }

    private fun inlinesToSpeech(src: String): String {
        val spans = runCatching { parseInlines(src) }.getOrDefault(emptyList())
        if (spans.isEmpty()) return softenBareUrls(src)
        val sb = StringBuilder()
        for (span in spans) {
            when (span) {
                is MdSpan.Text -> sb.append(span.text)
                is MdSpan.Bold -> sb.append(span.text)
                is MdSpan.Italic -> sb.append(span.text)
                is MdSpan.Code -> sb.append(span.text)
                is MdSpan.Link -> sb.append(
                    span.label.ifBlank { hostOf(span.url) ?: "link" },
                )
            }
        }
        return softenBareUrls(sb.toString())
    }

    private fun softenBareUrls(text: String): String =
        BARE_URL.replace(text) { mr ->
            val url = mr.value.trimEnd('.', ',', ';', ')', ']')
            hostOf(url) ?: "link"
        }

    private fun hostOf(url: String): String? {
        val bare = url.removePrefix("https://").removePrefix("http://")
        val host = bare.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.takeIf { it.isNotBlank() }
    }
}
