package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject

data class WaitingText(val id: String, val text: String)

data class SendClass(val store: Boolean, val cancel: Boolean, val text: String)

/** Same decision the bridge uses. Hned cancels and is not stored. Ordinary send while busy waits. */
fun classifySend(busy: Boolean, immediate: Boolean, text: String): SendClass {
    val body = text.trim()
    if (immediate) return SendClass(store = false, cancel = true, text = body)
    if (busy) return SendClass(store = true, cancel = false, text = body)
    return SendClass(store = false, cancel = false, text = body)
}

fun waitingFromQueued(items: JSONArray?): List<WaitingText> {
    if (items == null) return emptyList()
    val out = ArrayList<WaitingText>(items.length())
    for (i in 0 until items.length()) {
        val obj = items.optJSONObject(i) ?: continue
        val id = obj.optString("id").trim()
        val text = obj.optString("text").trim()
        if (id.isEmpty() || text.isEmpty()) continue
        out += WaitingText(id, text)
    }
    return out
}

fun editWaitingList(items: List<WaitingText>, id: String, text: String): List<WaitingText>? {
    val body = text.trim()
    if (body.isEmpty() || items.none { it.id == id }) return null
    return items.map { if (it.id == id) it.copy(text = body) else it }
}

fun discardWaitingList(items: List<WaitingText>, id: String): List<WaitingText>? {
    if (items.none { it.id == id }) return null
    return items.filter { it.id != id }
}

fun queueEditMessage(id: String, text: String): JSONObject? {
    val body = text.trim()
    if (id.isBlank() || body.isEmpty()) return null
    return JSONObject().put("type", "queue_edit").put("id", id).put("text", body)
}

fun queueDiscardMessage(id: String): JSONObject? {
    if (id.isBlank()) return null
    return JSONObject().put("type", "queue_discard").put("id", id)
}

/** Send one waiting text now. The bridge removes that id and cancels the running turn. */
fun queueNowMessage(id: String): JSONObject? {
    if (id.isBlank()) return null
    return JSONObject().put("type", "queue_now").put("id", id)
}

data class QueueView(val rev: Int, val items: List<WaitingText>, val accepted: Set<String>)

data class AcceptedWait(val items: List<WaitingText>, val accepted: Set<String>)

/**
 * A snapshot replaces the card when its revision is current.
 * A missing revision (negative) changes nothing.
 * After reconnect the local revision is negative, so the next snapshot wins.
 * An id the agent already accepted stays hidden until the server drops it.
 */
fun applyQueue(
    localRev: Int,
    incomingRev: Int,
    incoming: List<WaitingText>,
    accepted: Set<String>,
): QueueView? {
    if (incomingRev < 0) return null
    if (localRev >= 0 && incomingRev < localRev) return null
    val shown = incoming.filter { it.id !in accepted }
    val still = accepted.intersect(incoming.map { it.id }.toSet())
    return QueueView(incomingRev, shown, still)
}

/** The agent echoed this waiting text, so the card no longer holds it. */
fun acceptWaitingText(waiting: List<WaitingText>, text: String?, accepted: Set<String>): AcceptedWait? {
    val body = text?.trim().orEmpty()
    if (body.isEmpty()) return null
    val item = waiting.firstOrNull { it.text == body } ?: return null
    return AcceptedWait(waiting.filter { it.id != item.id }, accepted + item.id)
}

/** A blank draft does not send. The prompt is one text block. */
fun promptMessage(sessionId: String, cwd: String, text: String, immediate: Boolean): JSONObject? {
    val body = text.trim()
    if (body.isEmpty()) return null
    val blocks = JSONArray().put(JSONObject().put("type", "text").put("text", body))
    return JSONObject()
        .put("type", "prompt")
        .put("immediate", immediate)
        .put("sessionId", sessionId)
        .put("cwd", cwd)
        .put("text", body)
        .put("prompt", blocks)
}
