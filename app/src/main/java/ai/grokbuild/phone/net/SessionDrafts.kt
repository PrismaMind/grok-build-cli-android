package ai.grokbuild.phone.net

import org.json.JSONObject

const val SESSION_DRAFT_LIMIT = 30
const val SESSION_DRAFT_CHARS = 16_000

/**
 * Unsent composer text belongs to one session until that session sends it.
 * A blank string removes the entry. The newest session stays when the map is full.
 */
fun storeSessionDraft(
    drafts: Map<String, String>,
    sessionId: String,
    text: String,
): Map<String, String> {
    val id = sessionId.trim()
    if (id.isEmpty()) return drafts
    val next = LinkedHashMap<String, String>(drafts.size + 1)
    for ((key, value) in drafts) {
        if (key != id && value.isNotEmpty()) next[key] = value
    }
    if (text.isEmpty()) return next
    next[id] = text.take(SESSION_DRAFT_CHARS)
    while (next.size > SESSION_DRAFT_LIMIT) {
        val eldest = next.keys.firstOrNull { it != id } ?: break
        next.remove(eldest)
    }
    return next
}

fun sessionDraft(drafts: Map<String, String>, sessionId: String): String =
    drafts[sessionId.trim()].orEmpty()

fun encodeSessionDrafts(drafts: Map<String, String>): String {
    val obj = JSONObject()
    for ((key, value) in drafts) {
        if (key.isNotBlank() && value.isNotEmpty()) obj.put(key, value)
    }
    return obj.toString()
}

fun decodeSessionDrafts(raw: String?): Map<String, String> {
    if (raw.isNullOrBlank()) return emptyMap()
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
    val out = LinkedHashMap<String, String>()
    val keys = obj.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        val value = obj.optString(key)
        if (key.isNotBlank() && value.isNotEmpty()) out[key] = value
    }
    return out
}
