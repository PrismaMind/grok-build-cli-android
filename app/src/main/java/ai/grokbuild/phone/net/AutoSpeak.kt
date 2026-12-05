package ai.grokbuild.phone.net

data class AutoSpeakDue(
    val text: String?,
    val spoken: Int,
)

/**
 * Assistant text that appeared or grew since [before].
 * A null [before] means the chat was loaded from history, so nothing is new.
 */
fun freshAssistantTexts(before: List<String>?, after: List<String>): List<String> {
    if (before == null) return emptyList()
    val fresh = ArrayList<String>()
    val common = minOf(before.size, after.size)
    for (i in 0 until common) {
        if (after[i] != before[i] && after[i].isNotBlank()) fresh += after[i]
    }
    for (i in common until after.size) {
        if (after[i].isNotBlank()) fresh += after[i]
    }
    return fresh
}

/**
 * Text to read aloud for one step of a live turn.
 * [before] is the assistant bubbles already on screen when the turn started.
 * While the last bubble is still streaming, it stays unspoken. Earlier finished
 * bubbles are read as soon as the model moves on. [spoken] is how many finished
 * bubbles were already sent to speech.
 */
fun autoSpeakDue(
    before: List<String>?,
    after: List<String>,
    tailOpen: Boolean,
    enabled: Boolean,
    stopped: Boolean,
    spoken: Int,
): AutoSpeakDue {
    if (!enabled || stopped || before == null) return AutoSpeakDue(null, spoken)
    val fresh = freshAssistantTexts(before, after)
    val ready = if (tailOpen) fresh.size - 1 else fresh.size
    val end = ready.coerceAtLeast(0)
    val from = spoken.coerceIn(0, fresh.size)
    if (from >= end) return AutoSpeakDue(null, from)
    val piece = fresh.subList(from, end).filter { it.isNotBlank() }
    if (piece.isEmpty()) return AutoSpeakDue(null, end)
    return AutoSpeakDue(piece.joinToString("\n\n"), end)
}

/** The whole unread assistant text, used when the turn is finished. */
fun autoSpeakCandidate(
    before: List<String>?,
    after: List<String>,
    enabled: Boolean,
    stopped: Boolean,
): String? = autoSpeakDue(before, after, tailOpen = false, enabled = enabled, stopped = stopped, spoken = 0).text

/** True while the newest row is an assistant bubble that is still growing. */
fun assistantTailOpen(items: List<ChatItem>): Boolean {
    val last = items.lastOrNull()
    return last is ChatItem.Assistant && last.streaming
}

fun assistantTexts(items: List<ChatItem>): List<String> =
    items.filterIsInstance<ChatItem.Assistant>().map { it.text }

/**
 * Baseline after disk history replaces the chat.
 * Those bubbles are already on screen, so a later turn reads only text that arrives after this.
 */
fun autoSpeakMarkFromHistory(items: List<ChatItem>): List<String> = assistantTexts(items)
