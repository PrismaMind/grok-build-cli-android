package ai.grokbuild.phone.net

import org.json.JSONArray

/**
 * Phone-side archive of session ids.
 * The session directory on disk stays where the CLI left it.
 * Opening a session from the archive puts that id back on the main list.
 */
fun archivedAfterAdd(ids: Set<String>, sessionId: String): Set<String> {
    val id = sessionId.trim()
    if (id.isEmpty() || id in ids) return ids
    return ids + id
}

fun archivedAfterAddAll(ids: Set<String>, sessionIds: Set<String>): Set<String> {
    val more = sessionIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    if (more.isEmpty() || more.all { it in ids }) return ids
    return ids + more
}

data class SelectionStep(val ids: Set<String>, val open: Boolean)

data class SelectionGate(val id: String, val atMs: Long)

data class GatedSelection(val step: SelectionStep, val gate: SelectionGate)

/**
 * A long press on an empty set starts a multi-select.
 * While the set is not empty, a press adds or removes that id.
 * Removing the last id leaves the mode and does not open the session.
 */
fun selectionStep(ids: Set<String>, sessionId: String, longPress: Boolean): SelectionStep {
    val id = sessionId.trim()
    if (id.isEmpty()) return SelectionStep(ids, open = false)
    if (id in ids) return SelectionStep(ids - id, open = false)
    if (ids.isNotEmpty()) return SelectionStep(ids + id, open = false)
    if (longPress) return SelectionStep(setOf(id), open = false)
    return SelectionStep(emptySet(), open = true)
}

/**
 * One press changes the mark once.
 * Clearing the last mark hides the selection bar and the list shifts, so the same press can arrive again.
 * That repeat must not put the mark back and must not open the session.
 */
fun gatedSelection(
    ids: Set<String>,
    sessionId: String,
    longPress: Boolean,
    gate: SelectionGate,
    nowMs: Long,
    quietMs: Long = 300,
): GatedSelection {
    val id = sessionId.trim()
    val step = selectionStep(ids, id, longPress)
    val held = gate.atMs >= 0 &&
        gate.id == id &&
        id.isNotEmpty() &&
        nowMs >= gate.atMs &&
        nowMs - gate.atMs < quietMs
    if (held) return GatedSelection(SelectionStep(ids, open = false), gate)
    return GatedSelection(step, SelectionGate(id, nowMs))
}

fun archivedAfterOpen(ids: Set<String>, sessionId: String): Set<String> {
    val id = sessionId.trim()
    if (id.isEmpty() || id !in ids) return ids
    return ids - id
}

/** Main list hides archived ids. The archive folder shows only those ids. */
fun visibleSessions(
    sessions: List<SessionInfo>,
    archived: Set<String>,
    archiveOpen: Boolean,
): List<SessionInfo> {
    return if (archiveOpen) sessions.filter { it.id in archived }
    else sessions.filter { it.id !in archived }
}

fun archiveCount(sessions: List<SessionInfo>, archived: Set<String>): Int =
    sessions.count { it.id in archived }

fun encodeArchived(ids: Set<String>): String {
    val arr = JSONArray()
    for (id in ids) {
        if (id.isNotBlank()) arr.put(id)
    }
    return arr.toString()
}

fun decodeArchived(raw: String?): Set<String> {
    if (raw.isNullOrBlank()) return emptySet()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptySet()
    return buildSet {
        for (i in 0 until arr.length()) {
            val id = arr.optString(i).trim()
            if (id.isNotEmpty()) add(id)
        }
    }
}
