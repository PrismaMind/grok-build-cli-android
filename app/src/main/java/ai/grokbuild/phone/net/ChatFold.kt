package ai.grokbuild.phone.net

/** One row of the folded chat. [index] is the source position and stays put as the list grows at the end. */
sealed class ChatRow {
    data class Summary(val steps: List<ChatItem>, val firstIndex: Int) : ChatRow()
    data class Item(val item: ChatItem, val index: Int) : ChatRow()
}

data class FoldedChat(
    val pin: ChatItem.User?,
    val rows: List<ChatRow>,
)

/**
 * Pin the message that started the latest turn.
 * Collapse two or more thoughts and tools between texts.
 * A system line, an assistant text, and a user message each close the open run.
 */
fun foldChat(items: List<ChatItem>): FoldedChat {
    var pinAt = -1
    for (i in items.indices.reversed()) {
        val item = items[i]
        if (item is ChatItem.User && item.startsTurn) {
            pinAt = i
            break
        }
    }
    val rows = mutableListOf<ChatRow>()
    val bucket = mutableListOf<ChatItem>()
    var bucketAt = -1
    fun flush() {
        when (bucket.size) {
            0 -> Unit
            1 -> rows += ChatRow.Item(bucket[0], bucketAt)
            else -> rows += ChatRow.Summary(bucket.toList(), bucketAt)
        }
        bucket.clear()
        bucketAt = -1
    }
    items.forEachIndexed { index, item ->
        if (index == pinAt) {
            flush()
            return@forEachIndexed
        }
        when (item) {
            is ChatItem.User, is ChatItem.Assistant, is ChatItem.System -> {
                flush()
                rows += ChatRow.Item(item, index)
            }
            is ChatItem.Thought, is ChatItem.Tool -> {
                if (bucket.isEmpty()) bucketAt = index
                bucket += item
            }
        }
    }
    flush()
    val pin = if (pinAt >= 0) items[pinAt] as ChatItem.User else null
    return FoldedChat(pin, rows)
}

fun summaryIdentity(row: ChatRow.Summary): String = "sum:${row.firstIndex}"

fun userIdentity(row: ChatRow.Item): String = "user:${row.index}"

fun summaryLabel(steps: List<ChatItem>): String {
    val thoughts = steps.count { it is ChatItem.Thought }
    val tools = steps.filterIsInstance<ChatItem.Tool>()
    val counts = linkedMapOf<String, Int>()
    for (tool in tools) {
        val name = toolVerb(tool.title)
        counts[name] = (counts[name] ?: 0) + 1
    }
    val kinds = (if (thoughts > 0) 1 else 0) + counts.size
    var label = when {
        kinds == 1 && thoughts > 0 -> "Thinking · $thoughts"
        kinds == 1 && counts.size == 1 -> {
            val (name, count) = counts.entries.first()
            "${name.replaceFirstChar { it.titlecase() }} · $count"
        }
        else -> {
            val bits = mutableListOf(stepCount(steps.size))
            if (thoughts > 0) bits += "thinking $thoughts"
            for ((name, count) in counts) bits += "$name $count"
            bits.joinToString(" · ")
        }
    }
    val active = tools.any { toolStatusActive(it.status) }
    val failed = tools.any { failedStatus(it.status) }
    val cancelled = tools.any { it.status.equals("cancelled", ignoreCase = true) }
    if (active) label = "Running · $label"
    if (failed) label += " · error"
    else if (!active && cancelled) label += " · cancelled"
    return label
}

private fun failedStatus(status: String): Boolean {
    val s = status.trim().lowercase()
    return s == "failed" || s == "error"
}

private fun stepCount(count: Int): String = if (count == 1) "1 step" else "$count steps"

private fun toolVerb(title: String): String {
    val name = title.lowercase()
    return when {
        name.startsWith("read") || name == "open_page" -> "read"
        name.contains("replace") || name.startsWith("write") || name.contains("edit") -> "edit"
        name.contains("grep") || name.contains("search") || name.contains("list_dir") || name.contains("glob") -> "search"
        name.contains("shell") || name.contains("terminal") || name.contains("bash") || name.contains("pwsh") -> "shell"
        else -> "tool"
    }
}
