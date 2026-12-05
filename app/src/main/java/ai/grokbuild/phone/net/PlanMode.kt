package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject

/** A file that still says awaiting does not bring a dismissed box back. A live request does. */
fun planBoxVisible(fileAwaiting: Boolean, held: Boolean, live: Boolean): Boolean {
    if (live) return true
    return fileAwaiting && !held
}

fun planStateSettled(state: String): String =
    state.replace("awaiting approval", "not awaiting approval")

fun holdPlanBox(held: Set<String>, sessionId: String): Set<String> {
    val id = sessionId.trim()
    if (id.isEmpty()) return held
    return held + id
}

fun releasePlanBox(held: Set<String>, sessionId: String): Set<String> {
    val id = sessionId.trim()
    if (id.isEmpty()) return held
    return held - id
}

fun encodePlanHolds(ids: Set<String>): String {
    val arr = JSONArray()
    for (id in ids) {
        if (id.isNotBlank()) arr.put(id)
    }
    return arr.toString()
}

fun decodePlanHolds(raw: String?): Set<String> {
    if (raw.isNullOrBlank()) return emptySet()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptySet()
    return buildSet {
        for (i in 0 until arr.length()) {
            val id = arr.optString(i).trim()
            if (id.isNotEmpty()) add(id)
        }
    }
}

data class PlanChoice(val outcome: String, val feedback: String)

/** approved implements, abandoned turns plan mode off, cancelled keeps planning. */
fun planChoice(outcome: String, feedback: String?): PlanChoice? {
    val kind = outcome.trim()
    if (kind != "approved" && kind != "abandoned" && kind != "cancelled") return null
    val note = feedback?.trim().orEmpty()
    if (kind == "cancelled" && note.isEmpty()) return null
    return PlanChoice(kind, if (kind == "cancelled") note else "")
}

fun planChoiceMessage(sessionId: String, acpId: String, outcome: String, feedback: String?): JSONObject? {
    val choice = planChoice(outcome, feedback) ?: return null
    if (sessionId.isBlank() || acpId.isBlank()) return null
    val obj = JSONObject()
        .put("type", "plan_choice")
        .put("sessionId", sessionId)
        .put("acpId", acpId)
        .put("outcome", choice.outcome)
    if (choice.feedback.isNotEmpty()) obj.put("feedback", choice.feedback)
    return obj
}

const val APPROVE_TEXT = "a"
const val REJECT_TEXT = "Reject plan."

data class PlanControls(val approve: String, val reject: String)

data class PlanView(val lines: List<String>, val state: String, val awaiting: Boolean)

private fun present(obj: JSONObject, key: String): Boolean = obj.has(key) && !obj.isNull(key)

fun planEntryLine(entry: JSONObject?): String {
    if (entry == null) return ""
    val parts = mutableListOf<String>()
    if (present(entry, "content")) {
        val content = entry.optString("content").trim()
        if (content.isNotEmpty()) parts += content
    }
    if (present(entry, "priority")) {
        val priority = entry.get("priority").toString().trim()
        if (priority.isNotEmpty()) parts += "priority $priority"
    }
    if (present(entry, "status")) {
        val status = entry.get("status").toString().trim()
        if (status.isNotEmpty()) parts += "status $status"
    }
    return parts.joinToString(" · ")
}

fun planStateLine(mode: JSONObject?): String {
    if (mode == null) return ""
    val parts = mutableListOf<String>()
    if (present(mode, "state")) parts += mode.optString("state")
    if (present(mode, "awaiting_plan_approval")) {
        parts += if (mode.optBoolean("awaiting_plan_approval")) "awaiting approval" else "not awaiting approval"
    }
    return parts.joinToString(" · ")
}

fun planView(plan: JSONArray?, mode: JSONObject?): PlanView {
    val lines = buildList {
        if (plan == null) return@buildList
        for (i in 0 until plan.length()) {
            val line = planEntryLine(plan.optJSONObject(i))
            if (line.isNotEmpty()) add(line)
        }
    }
    val awaiting = mode != null && present(mode, "awaiting_plan_approval") && mode.optBoolean("awaiting_plan_approval")
    return PlanView(lines, planStateLine(mode), awaiting)
}

/**
 * The chat card stays hidden while plan mode is idle.
 * Inactive with no entries and no approval wait is not a plan in use.
 */
fun planCardVisible(lines: List<String>, state: String, awaiting: Boolean): Boolean {
    if (awaiting || lines.isNotEmpty()) return true
    val mode = state.substringBefore("·").trim()
    return mode.isNotEmpty() && !mode.equals("Inactive", ignoreCase = true)
}

/** Null hides Approve, the note field, and Reject. */
fun planControls(awaiting: Boolean): PlanControls? =
    if (awaiting) PlanControls(APPROVE_TEXT, REJECT_TEXT) else null

fun planApproveText(): String = APPROVE_TEXT

fun planRejectText(): String = REJECT_TEXT

/** Blank note is not a prompt. */
fun planNoteText(note: String?): String? = note?.trim()?.ifEmpty { null }

/** `/plan`, `/rewind`, and `/undo` in hello are hints. Tapping them does not send a prompt. */
fun planSlashSend(name: String): String? {
    val text = name.trim()
    if (text.isEmpty() || text == "/plan" || text == "/rewind" || text == "/undo") return null
    return text
}
