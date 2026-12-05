package ai.grokbuild.phone.net

import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

data class SessionInfo(
    val id: String,
    val cwd: String,
    val title: String,
    val summary: String,
    val model: String,
    val updatedAt: String,
    val messages: Int,
    val folder: String,
    val active: Boolean = false,
    val working: Boolean = false,
    val compacting: Boolean = false,
    val createdAt: String = "",
    val lastActionAt: String = "",
    val lastTurnSummary: String = "",
    val effort: String = "",
    val parentSessionId: String = "",
    val parentTitle: String = "",
)

data class SessionRowLine(
    val title: String,
    val founded: String,
    val lastAction: String,
    val activity: String,
    val shortLine: String,
    val parentLine: String = "",
)

enum class RowGesture {
    Tap,
    LongPress,
    Delete,
    Swipe,
}

data class RowAction(
    val open: Boolean,
    val rename: Boolean,
    val confirmDelete: Boolean,
    val remove: Boolean,
    val select: Boolean = false,
)

/** Long press selects. Delete asks first. Swipe removes nothing. Rename stays in the menu. */
fun rowAction(gesture: RowGesture): RowAction = when (gesture) {
    RowGesture.Tap -> RowAction(open = true, rename = false, confirmDelete = false, remove = false)
    RowGesture.LongPress -> RowAction(
        open = false,
        rename = false,
        confirmDelete = false,
        remove = false,
        select = true,
    )
    RowGesture.Delete -> RowAction(open = false, rename = false, confirmDelete = true, remove = false)
    RowGesture.Swipe -> RowAction(open = false, rename = false, confirmDelete = false, remove = false)
}

/** The owning session. A title wins. A missing title keeps a short id. */
fun parentSessionLine(parentTitle: String, parentSessionId: String = ""): String {
    val title = parentTitle.trim().ifBlank { shortSessionId(parentSessionId) }
    if (title.isEmpty()) return ""
    return "From $title"
}

private fun shortSessionId(id: String): String {
    val text = id.trim()
    if (text.isEmpty()) return ""
    return if (text.length <= 8) text else text.take(8)
}

/** Compaction, then a phone turn, then a desktop window, otherwise idle. */
fun sessionActivity(working: Boolean, onDesktop: Boolean, compacting: Boolean = false): String = when {
    compacting -> "Compacting"
    working -> "Working"
    onDesktop -> "On PC"
    else -> ""
}

/**
 * A session that is working or compacting stays ahead of one that already
 * finished. Last action breaks the tie. A desktop window alone does not.
 */
fun orderSessions(sessions: List<SessionInfo>): List<SessionInfo> {
    if (sessions.size < 2) return sessions
    return sessions.sortedWith(
        compareByDescending<SessionInfo> { it.working || it.compacting }
            .thenByDescending { sessionStampMillis(it.lastActionAt.ifBlank { it.updatedAt }) },
    )
}

/** One row's working flag. A change puts a live row back at the front. */
fun sessionsWithWork(sessions: List<SessionInfo>, sessionId: String, working: Boolean): List<SessionInfo> {
    if (sessionId.isBlank()) return sessions
    var changed = false
    val next = sessions.map { row ->
        if (row.id != sessionId || row.working == working) row
        else {
            changed = true
            row.copy(working = working)
        }
    }
    return if (changed) orderSessions(next) else sessions
}

/** One row's compact phase. A change puts a live row back at the front. */
fun sessionsWithCompact(sessions: List<SessionInfo>, sessionId: String, compacting: Boolean): List<SessionInfo> {
    if (sessionId.isBlank()) return sessions
    var changed = false
    val next = sessions.map { row ->
        if (row.id != sessionId || row.compacting == compacting) row
        else {
            changed = true
            row.copy(compacting = compacting)
        }
    }
    return if (changed) orderSessions(next) else sessions
}

private fun sessionStampMillis(value: String): Long {
    val text = value.trim()
    if (text.isEmpty()) return Long.MIN_VALUE
    try {
        return OffsetDateTime.parse(text).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
    }
    return try {
        Instant.parse(text).toEpochMilli()
    } catch (_: DateTimeParseException) {
        Long.MIN_VALUE
    }
}

/**
 * The session list from disk has no compact phase.
 * Keep one only while that row is still working.
 */
fun sessionsKeepingCompact(previous: List<SessionInfo>, next: List<SessionInfo>): List<SessionInfo> {
    val ids = previous.asSequence().filter { it.compacting }.map { it.id }.toSet()
    if (ids.isEmpty()) return next
    var changed = false
    val merged = next.map { row ->
        val keep = row.id in ids && row.working
        if (keep == row.compacting) row
        else {
            changed = true
            row.copy(compacting = keep)
        }
    }
    return if (changed) merged else next
}

/**
 * One meta line: place, message count, then the clocks.
 * The same minute is one clock. The same day does not repeat the date.
 */
fun sessionMeta(place: String, messages: Int, founded: String, lastAction: String): String {
    val parts = ArrayList<String>(3)
    val where = place.trim()
    if (where.isNotEmpty()) parts.add(where)
    parts.add("$messages msg")
    val clocks = compactClocks(founded, lastAction)
    if (clocks.isNotEmpty()) parts.add(clocks)
    return parts.joinToString(" · ")
}

/** Founded, then last action. A repeated day or minute stays out. */
fun compactClocks(founded: String, lastAction: String): String {
    val start = founded.trim()
    val end = lastAction.trim()
    if (start.isEmpty()) return end
    if (end.isEmpty() || start == end) return start
    if (start.length >= 16 && end.length >= 16 && start.take(10) == end.take(10)) {
        return "$start → ${end.substring(11)}"
    }
    return "$start → $end"
}

/**
 * The short line is last_turn_summary. session_summary and last_recap stay off that line.
 * Founded is created_at. Last action falls back to updated_at. Both clocks use the given zone.
 */
fun sessionRowLine(
    title: String,
    createdAt: String,
    updatedAt: String,
    lastActionAt: String,
    lastTurnSummary: String,
    sessionSummary: String,
    lastRecap: String,
    zone: java.time.ZoneId,
    working: Boolean = false,
    onDesktop: Boolean = false,
    compacting: Boolean = false,
    parentTitle: String = "",
    parentSessionId: String = "",
): SessionRowLine {
    val lastSource = lastActionAt.ifBlank { updatedAt }
    return SessionRowLine(
        title = title,
        founded = formatLocalStamp(createdAt, zone),
        lastAction = formatLocalStamp(lastSource, zone),
        activity = sessionActivity(working, onDesktop, compacting),
        shortLine = shortTurnLine(lastTurnSummary, sessionSummary, lastRecap),
        parentLine = parentSessionLine(parentTitle, parentSessionId),
    )
}

fun shortTurnLine(lastTurnSummary: String, sessionSummary: String, lastRecap: String): String {
    val turn = lastTurnSummary.trim()
    if (turn.isEmpty()) return ""
    // Present so a caller cannot treat the other two fields as this line.
    if (turn == sessionSummary && turn == lastRecap) return turn
    return turn
}

data class ProjectInfo(
    val name: String,
    val path: String,
)

data class FsEntry(
    val name: String,
    val path: String,
    val dir: Boolean,
    val mtimeMs: Long = 0,
    /** File bytes from the bridge. Negative means the listing did not include a size. */
    val sizeBytes: Long = -1,
)

data class DirListing(
    val path: String,
    val parent: String,
    val entries: List<FsEntry>,
    val error: String? = null,
)

fun isHtmlFile(path: String): Boolean {
    val n = path.lowercase()
    return n.endsWith(".html") || n.endsWith(".htm")
}

fun isTxtFile(path: String): Boolean = path.lowercase().endsWith(".txt")

fun isImageFile(path: String): Boolean {
    val n = path.lowercase()
    return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") ||
        n.endsWith(".gif") || n.endsWith(".webp") || n.endsWith(".svg")
}

fun canPreviewInWebView(path: String): Boolean =
    isHtmlFile(path) || isImageFile(path) || isMdFile(path) || isTxtFile(path)

/** Stem plus the final suffix, including the dot. A leading-only dot stays in the stem. */
data class FileLabel(val stem: String, val extension: String)

fun fileLabel(name: String): FileLabel {
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.lastIndex) return FileLabel(name, "")
    return FileLabel(name.substring(0, dot), name.substring(dot))
}

/** Images fit to width. HTML, Markdown, and text keep their page scale. */
fun previewLoadsOverview(path: String): Boolean = isImageFile(path)

data class SlashCommand(
    val name: String,
    val hint: String,
)

sealed class ChatItem {
    abstract val at: String

    data class User(
        val text: String,
        override val at: String = "",
        val startsTurn: Boolean = true,
    ) : ChatItem()
    data class Assistant(
        val text: String,
        val streaming: Boolean = false,
        val footer: String = "",
        override val at: String = "",
    ) : ChatItem()
    data class Thought(val text: String, override val at: String = "") : ChatItem()
    data class Tool(
        val id: String,
        val title: String,
        val status: String,
        val input: String,
        val output: String,
        override val at: String = "",
    ) : ChatItem()
    data class System(val text: String, override val at: String = "") : ChatItem()
}

fun toolStatusActive(status: String): Boolean {
    val s = status.trim().lowercase()
    return s.isEmpty() || s == "pending" || s == "in_progress" || s == "running" || s == "inprogress"
}

fun List<ChatItem>.turnLooksActive(): Boolean = any { item ->
    when (item) {
        is ChatItem.Assistant -> item.streaming
        is ChatItem.Tool -> toolStatusActive(item.status)
        else -> false
    }
}

/**
 * Chat row "Grok is working" follows the bridge turn, same as the session list.
 * A notification after the turn does not turn the row back on.
 * During a live turn, a command list follows pending tools and any other update keeps the row.
 */
fun chatBusyAfterUpdate(
    turnLive: Boolean,
    commandUpdate: Boolean,
    itemsLookActive: Boolean,
    queued: Boolean = false,
): Boolean {
    if (queued) return true
    if (!turnLive) return false
    if (commandUpdate) return itemsLookActive
    return true
}

/** Disk history. A pending tool does not keep the row after the bridge turn has ended. */
fun chatBusyFromSnapshot(turnLive: Boolean, stopping: Boolean, queued: Boolean): Boolean =
    stopping || queued || turnLive

/**
 * Live after turn_start until turn_end, or while the session list still says this session is working.
 * An idle list row wins over a turn_start whose turn_end the phone missed.
 */
fun chatTurnLive(
    sessionId: String,
    openTurns: Set<String>,
    listed: Boolean,
    listedWorking: Boolean,
): Boolean {
    if (sessionId.isBlank()) return false
    if (sessionId in openTurns) {
        if (listed && !listedWorking) return false
        return true
    }
    return listedWorking
}

fun compactTokenLabel(n: Long): String {
    if (n <= 0) return ""
    if (n >= 1000) return "${(n + 500) / 1000}k"
    return n.toString()
}

fun compactNotice(started: Boolean, percentage: Int = 0, before: Long = 0, after: Long = 0): String {
    if (started) {
        return if (percentage > 0) "Compacting context ($percentage%)" else "Compacting context"
    }
    val left = compactTokenLabel(before)
    val right = compactTokenLabel(after)
    return if (left.isNotEmpty() && right.isNotEmpty()) {
        "Context compacted ($left → $right)"
    } else {
        "Context compacted"
    }
}

/** True while the latest compact notice has no matching completion after it. */
fun List<ChatItem>.compactingFromHistory(): Boolean {
    val start = indexOfLast { it is ChatItem.System && it.text.startsWith("Compacting context") }
    if (start < 0) return false
    val done = indexOfLast { it is ChatItem.System && it.text.startsWith("Context compacted") }
    return done < start
}

fun MutableList<ChatItem>.markTurnCancelled() {
    for (i in indices) {
        when (val item = this[i]) {
            is ChatItem.Tool -> if (toolStatusActive(item.status)) {
                this[i] = item.copy(status = "cancelled")
            }
            is ChatItem.Assistant -> if (item.streaming) {
                this[i] = item.copy(streaming = false)
            }
            else -> {}
        }
    }
}
