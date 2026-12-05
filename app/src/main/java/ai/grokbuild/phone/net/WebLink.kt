package ai.grokbuild.phone.net

data class WebLink(
    val start: Int,
    val endExclusive: Int,
    val url: String,
)

sealed class ChatTextLink {
    abstract val start: Int
    abstract val endExclusive: Int

    data class File(
        override val start: Int,
        override val endExclusive: Int,
        val absolutePath: String,
    ) : ChatTextLink()

    data class Web(
        override val start: Int,
        override val endExclusive: Int,
        val url: String,
    ) : ChatTextLink()
}

private val BARE_URL = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)
private val TRAILING = charArrayOf('.', ',', ';', ':', '!', '?', '\'', '"')

/** http(s) address, or null when the text must not open a browser. */
fun webUrl(raw: String): String? {
    var url = raw.trim()
    if (url.startsWith("<") && url.endsWith(">") && url.length > 2) {
        url = url.substring(1, url.length - 1).trim()
    }
    val schemeSep = url.indexOf("://")
    if (schemeSep <= 0) return null
    val scheme = url.substring(0, schemeSep).lowercase()
    if (scheme != "http" && scheme != "https") return null
    val rest = url.substring(schemeSep + 3)
    if (rest.isEmpty()) return null
    if (rest.any { it.isWhitespace() || it == '<' || it == '>' || it == '"' || it == '\'' }) return null
    return url
}

/** Label kept as written, with the address in parentheses when it differs. */
fun visibleWebLink(label: String, url: String): String {
    val shown = label.trim()
    if (shown.isEmpty() || shown == url) return url
    return "$shown ($url)"
}

fun webLinksInText(text: String): List<WebLink> {
    if (text.isEmpty()) return emptyList()
    return BARE_URL.findAll(text).mapNotNull { match ->
        val trimmed = trimBareUrl(match.value)
        val url = webUrl(trimmed) ?: return@mapNotNull null
        WebLink(match.range.first, match.range.first + trimmed.length, url)
    }.toList()
}

/**
 * Previewable project files and http(s) addresses in one left-to-right pass.
 * A file token wins when the two ranges overlap.
 */
fun chatTextLinks(text: String, projectRoot: String): List<ChatTextLink> {
    if (text.isEmpty()) return emptyList()
    val files = if (projectRoot.isBlank()) emptyList() else chatFileLinks(text, projectRoot)
    val webs = webLinksInText(text).filter { web ->
        files.none { file -> web.start < file.endExclusive && file.start < web.endExclusive }
    }
    val out = ArrayList<ChatTextLink>(files.size + webs.size)
    files.forEach { out += ChatTextLink.File(it.start, it.endExclusive, it.absolutePath) }
    webs.forEach { out += ChatTextLink.Web(it.start, it.endExclusive, it.url) }
    out.sortBy { it.start }
    return out
}

private fun trimBareUrl(raw: String): String {
    var end = raw.length
    while (end > 0 && raw[end - 1] in TRAILING) end--
    while (end > 0 && raw[end - 1] == ')') {
        val slice = raw.substring(0, end)
        if (slice.count { it == '(' } >= slice.count { it == ')' }) break
        end--
    }
    return raw.substring(0, end)
}
