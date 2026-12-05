package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject

const val OTHER_WINDOW_TEXT = "Another window on the PC is running this session."
const val LEADER_WINDOW_TEXT = "This session is open on PC. Your message goes there."

private const val HANDOFF_HEADER = "PŘIPOMÍNKA PO KOMPAKCI"
private const val HANDOFF_HEADER_EN = "POST-COMPACTION REMINDER"

private val OPEN_STATUS = setOf("pending", "in_progress", "inprogress")

data class TurnEvent(
    val sessionUpdate: String,
    val toolCallId: String = "",
    val title: String = "",
    val status: String = "",
    val name: String = "",
    val command: String = "",
    val text: String = "",
)

data class PromptBlock(val type: String = "text", val text: String)

data class UnfinishedBar(
    val show: Boolean,
    val updatedAt: String,
    val otherWindow: Boolean,
    val readDefault: Boolean,
    val notice: String,
    val toolLines: String,
)

private data class TrackedTool(
    val name: String,
    var title: String,
    var status: String,
    var command: String,
)

fun JSONObject.toTurnEvent(): TurnEvent {
    val raw = optJSONObject("rawInput")
    val command = str("command").ifBlank { raw?.str("command").orEmpty() }.ifBlank { raw?.str("cmd").orEmpty() }
    val text = str("text").ifBlank { optJSONObject("content")?.str("text").orEmpty() }
    return TurnEvent(
        sessionUpdate = str("sessionUpdate"),
        toolCallId = str("toolCallId"),
        title = str("title"),
        status = str("status"),
        name = str("name").ifBlank {
            optJSONObject("_meta")?.optJSONObject("x.ai/tool")?.str("name").orEmpty()
        },
        command = command,
        text = text,
    )
}

fun JSONArray.toTurnEvents(): List<TurnEvent> {
    val list = ArrayList<TurnEvent>(length())
    for (i in 0 until length()) {
        val obj = optJSONObject(i) ?: continue
        list += obj.toTurnEvent()
    }
    return list
}

private fun isRealUser(event: TurnEvent): Boolean {
    if (event.sessionUpdate != "user_message_chunk") return false
    val text = event.text.trim()
    if (text.isEmpty()) return false
    if (text.startsWith(HANDOFF_HEADER) || text.startsWith(HANDOFF_HEADER_EN)) return false
    if (text.startsWith("<system-reminder>")) return false
    return true
}

private fun sinceLastRealUser(events: List<TurnEvent>): List<TurnEvent> {
    var start = 0
    for (i in events.indices) {
        if (isRealUser(events[i])) start = i + 1
    }
    return events.subList(start, events.size)
}

private fun collectTools(events: List<TurnEvent>): List<TrackedTool> {
    val tools = linkedMapOf<String, TrackedTool>()
    for (event in events) {
        when (event.sessionUpdate) {
            "tool_call" -> {
                val id = event.toolCallId.ifBlank { "t${tools.size}" }
                tools[id] = TrackedTool(
                    name = event.name.ifBlank { event.title.ifBlank { "tool" } },
                    title = event.title,
                    status = event.status.ifBlank { "pending" }.lowercase(),
                    command = event.command,
                )
            }
            "tool_call_update" -> {
                val tool = tools[event.toolCallId] ?: continue
                if (event.status.isNotBlank()) tool.status = event.status.lowercase()
                if (event.title.isNotBlank()) tool.title = event.title
                if (event.command.isNotBlank()) tool.command = event.command
            }
        }
    }
    return tools.values.toList()
}

private fun toolLine(tool: TrackedTool): String {
    val name = (tool.title.ifBlank { tool.name }).replace(Regex("\\s+"), " ").trim()
    val command = tool.command.replace(Regex("\\s+"), " ").trim().take(160)
    return if (command.isBlank()) "$name [${tool.status}]" else "$name [${tool.status}] $command"
}

fun lastToolLines(events: List<TurnEvent>): String =
    collectTools(sinceLastRealUser(events)).takeLast(4).joinToString("\n", transform = ::toolLine)

fun unfinishedBar(events: List<TurnEvent>, updatedAt: String, otherWindow: Boolean): UnfinishedBar {
    val slice = sinceLastRealUser(events)
    val tools = collectTools(slice)
    val turnCompleted = slice.any { it.sessionUpdate == "turn_completed" }
    val openTool = tools.any { it.status in OPEN_STATUS }
    return UnfinishedBar(
        show = !turnCompleted || openTool,
        updatedAt = updatedAt,
        otherWindow = otherWindow,
        readDefault = turnCompleted,
        notice = if (otherWindow) OTHER_WINDOW_TEXT else "",
        toolLines = tools.takeLast(4).joinToString("\n", transform = ::toolLine),
    )
}

enum class DesktopSend {
    Deliver,
    Ask,
}

/** An embedded desktop window blocks a prompt. A leader window takes it. */
fun desktopSendPlan(onDesktop: Boolean, text: String, leaderShared: Boolean = false): DesktopSend {
    if (leaderShared) return DesktopSend.Deliver
    val body = text.trim()
    if (!onDesktop || body.isEmpty()) return DesktopSend.Deliver
    if (body.equals("/stop", ignoreCase = true) || body.equals("/cancel", ignoreCase = true)) {
        return DesktopSend.Deliver
    }
    return DesktopSend.Ask
}

fun isDesktopRefusal(message: String): Boolean = message.trim() == OTHER_WINDOW_TEXT

/** Read only and another PC window send nothing. Continue sends the tool lines. */
fun continueBlocks(read: Boolean, otherWindow: Boolean, toolLines: String): List<PromptBlock>? {
    if (read || otherWindow) return null
    val lines = toolLines.trim()
    if (lines.isEmpty()) return null
    return listOf(PromptBlock(text = lines))
}
