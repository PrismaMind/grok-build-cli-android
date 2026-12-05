package ai.grokbuild.phone.net

const val VIEWER_SPEECH_MAX_BYTES = 1_000_000

enum class PreviewSpeechStep { Pause, Speak, Prepare }

/** Pause the clip that is already playing. Speak loaded text. Prepare when the file is not loaded yet. */
fun previewSpeechStep(text: String, playingText: String?, isPlaying: Boolean): PreviewSpeechStep {
    if (text.isNotBlank() && playingText == text && isPlaying) return PreviewSpeechStep.Pause
    if (text.isNotBlank()) return PreviewSpeechStep.Speak
    return PreviewSpeechStep.Prepare
}

fun viewerCanSpeak(path: String): Boolean = isMdFile(path) || isHtmlFile(path) || isTxtFile(path)

fun viewerSpeakable(path: String, raw: String): String {
    val source = if (isHtmlFile(path)) htmlToPlain(raw) else raw
    return SpeakableText.toSpeakable(source)
}

/** Speech text for a preview. If markdown cleanup yields nothing, read the plain words. */
fun viewerSpeechOrPlain(path: String, raw: String): String {
    val spoken = runCatching { viewerSpeakable(path, raw) }.getOrDefault("")
    if (spoken.isNotBlank()) return spoken
    val plain = if (isHtmlFile(path)) htmlToPlain(raw) else raw
    return plain.replace(Regex("\\s+"), " ").trim()
}

fun htmlToPlain(html: String): String {
    var text = html
    text = SCRIPT_BLOCK.replace(text, " ")
    text = STYLE_BLOCK.replace(text, " ")
    text = BR_TAG.replace(text, "\n")
    text = LI_TAG.replace(text, "\n")
    text = BLOCK_END.replace(text, "\n")
    text = TAG.replace(text, " ")
    text = ENTITY.replace(text) { match -> decodeEntity(match.groupValues[1]) }
    return text
}

private val SCRIPT_BLOCK = Regex("(?is)<script\\b[^>]*>.*?</script>")
private val STYLE_BLOCK = Regex("(?is)<style\\b[^>]*>.*?</style>")
private val BR_TAG = Regex("(?i)<br\\s*/?>")
private val LI_TAG = Regex("(?i)<li\\b[^>]*>")
private val BLOCK_END = Regex("(?i)</(?:p|div|h[1-6]|li|tr|blockquote|section|article|pre)>")
private val TAG = Regex("<[^>]+>")
private val ENTITY = Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);")

private val NAMED_ENTITIES = mapOf(
    "amp" to "&",
    "lt" to "<",
    "gt" to ">",
    "quot" to "\"",
    "apos" to "'",
    "nbsp" to " ",
)

private fun decodeEntity(body: String): String {
    val named = NAMED_ENTITIES[body.lowercase()]
    if (named != null) return named
    val code = when {
        body.startsWith("#x", ignoreCase = true) -> body.drop(2).toIntOrNull(16)
        body.startsWith("#") -> body.drop(1).toIntOrNull()
        else -> null
    } ?: return "&$body;"
    return if (code in 1..0x10FFFF) Character.toChars(code).concatToString() else "&$body;"
}
