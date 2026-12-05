package ai.grokbuild.phone.net

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val MISSING_USAGE = "no usage recorded"
const val INTERRUPTED = "interrupted"
const val COST_SCALE = 1e10

private val USAGE_KEYS = listOf(
    "turnNumber",
    "endedAt",
    "inputTokens",
    "outputTokens",
    "cachedReadTokens",
    "cacheCreationTokens",
    "reasoningTokens",
    "totalTokens",
    "modelCalls",
    "turnCount",
    "primaryModelId",
)

private val DURATION_KEYS = listOf("apiDurationMs", "elapsed_ms")

fun formatAcceptedAt(ms: Long, zone: TimeZone = TimeZone.getDefault()): String {
    val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    fmt.timeZone = zone
    return fmt.format(Date(ms))
}

private val PRAGUE = ZoneId.of("Europe/Prague")

/** Bubble creation time in Prague, to the second. */
fun formatBubbleStamp(raw: String): String =
    formatLocalStamp(raw, PRAGUE, "yyyy-MM-dd HH:mm:ss")

fun bubbleNow(): String = Instant.now().toString()

/** UTC or offset stamp rendered in [zone]. A stamp with no zone is left as a wall clock. */
fun formatLocalStamp(
    raw: String,
    zone: ZoneId = ZoneId.systemDefault(),
    pattern: String = "yyyy-MM-dd HH:mm",
): String {
    val text = raw.trim()
    if (text.isEmpty()) return ""
    val instant = parseStamp(text) ?: return text.take(16).replace('T', ' ')
    return DateTimeFormatter.ofPattern(pattern).withZone(zone).format(instant)
}

private fun parseStamp(text: String): Instant? {
    try {
        return OffsetDateTime.parse(text).toInstant()
    } catch (_: DateTimeParseException) {
    }
    return try {
        Instant.parse(text)
    } catch (_: DateTimeParseException) {
        null
    }
}

fun formatCost(ticks: Double): String {
    if (ticks.isNaN() || ticks.isInfinite()) return ""
    val value = ticks / COST_SCALE
    val neg = value < 0
    val raw = String.format(Locale.US, "%.10f", kotlin.math.abs(value)).trimEnd('0').trimEnd('.')
    return "cost ${if (neg) "-" else ""}${raw.ifEmpty { "0" }}"
}

private fun present(obj: JSONObject?, key: String): Boolean {
    return obj != null && obj.has(key) && !obj.isNull(key)
}

fun timingLine(acceptedAt: Long?, endedAt: Long?, killed: Boolean): String {
    if (acceptedAt == null || endedAt == null) return ""
    val duration = (endedAt - acceptedAt).coerceAtLeast(0)
    val line = "${formatAcceptedAt(acceptedAt)} · $duration ms"
    return if (killed) "$line · $INTERRUPTED" else line
}

/** One horizontal line. Newlines in a footer or session total become separators. */
fun usageScrollText(text: String): String =
    text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" · ")

fun usageBody(usage: JSONObject?): String {
    if (usage == null) return MISSING_USAGE
    val lines = mutableListOf<String>()
    for (key in USAGE_KEYS) {
        if (present(usage, key)) lines += "$key ${usage.get(key)}"
    }
    if (present(usage, "costUsdTicks")) {
        val ticks = usage.get("costUsdTicks").toString().toDoubleOrNull()
        if (ticks != null) {
            val price = formatCost(ticks)
            if (price.isNotEmpty()) lines += price
        }
    }
    val durations = DURATION_KEYS.filter { present(usage, it) }.map { "$it ${usage.get(it)}" }
    if (lines.isEmpty()) return (listOf(MISSING_USAGE) + durations).joinToString("\n")
    return (lines + durations).joinToString("\n")
}

fun describeTurn(
    acceptedAt: Long? = null,
    endedAt: Long? = null,
    killed: Boolean = false,
    usage: JSONObject? = null,
    elapsedMs: Long? = null,
    apiDurationMs: Long? = null,
    usageError: String = "",
): String {
    val parts = mutableListOf<String>()
    val timing = timingLine(acceptedAt, endedAt, killed)
    if (timing.isNotEmpty()) parts += timing
    if (usageError.isNotBlank()) {
        parts += usageError
        return parts.joinToString("\n")
    }
    val merged = JSONObject()
    var any = false
    if (usage != null) {
        for (key in usage.keys()) {
            if (!usage.isNull(key)) merged.put(key, usage.get(key))
        }
        any = true
    }
    if (apiDurationMs != null && !present(merged, "apiDurationMs")) {
        merged.put("apiDurationMs", apiDurationMs)
        any = true
    }
    if (elapsedMs != null && !present(merged, "elapsed_ms")) {
        merged.put("elapsed_ms", elapsedMs)
        any = true
    }
    parts += if (any) usageBody(merged) else MISSING_USAGE
    return parts.joinToString("\n")
}

sealed class UsageRead {
    data class Json(val json: JSONObject) : UsageRead()
    data class Error(val text: String) : UsageRead()
    data object Missing : UsageRead()
}

fun classifyUsage(text: String?): UsageRead {
    val raw = text ?: ""
    val line = raw.lineSequence().map { it.trim() }.firstOrNull { Regex("Turn \\d+ not found").containsMatchIn(it) }
    if (line != null) return UsageRead.Error(line)
    if (Regex("No usage recorded", RegexOption.IGNORE_CASE).containsMatchIn(raw)) return UsageRead.Missing
    val start = raw.indexOf('{')
    val end = raw.lastIndexOf('}')
    if (start >= 0 && end > start) {
        val parsed = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
        if (parsed != null) return UsageRead.Json(parsed)
    }
    if (raw.isBlank()) return UsageRead.Missing
    return UsageRead.Error(raw.trim())
}

fun pickUsage(json: JSONObject, turnNumber: Int?): UsageRead {
    if (turnNumber == null) {
        val session = json.optJSONObject("session")
        return UsageRead.Json(session ?: json)
    }
    if (json.has("turns") && !json.isNull("turns")) {
        val turns = json.optJSONArray("turns") ?: JSONArray()
        for (i in 0 until turns.length()) {
            val turn = turns.optJSONObject(i) ?: continue
            if (turn.has("turnNumber") && !turn.isNull("turnNumber") && turn.optInt("turnNumber") == turnNumber) {
                return UsageRead.Json(turn)
            }
        }
        return UsageRead.Error("Turn $turnNumber not found")
    }
    if (json.has("turnNumber") && !json.isNull("turnNumber") && json.optInt("turnNumber") == turnNumber) {
        return UsageRead.Json(json)
    }
    return UsageRead.Error("Turn $turnNumber not found")
}

fun sessionUsagePlan(active: Boolean, sessionId: String): List<String>? {
    if (active || sessionId.isBlank()) return null
    return listOf("usage", sessionId)
}

fun turnUsagePlan(active: Boolean, hasUsage: Boolean, sessionId: String, turnNumber: Int?): List<String>? {
    if (hasUsage || active || sessionId.isBlank() || turnNumber == null) return null
    return listOf("usage", sessionId, turnNumber.toString())
}

fun renderClassified(result: UsageRead): String = when (result) {
    is UsageRead.Missing -> MISSING_USAGE
    is UsageRead.Error -> result.text.ifBlank { MISSING_USAGE }
    is UsageRead.Json -> usageBody(result.json)
}

fun attachTurnFooter(items: MutableList<ChatItem>, footer: String) {
    if (footer.isBlank()) return
    val lastUser = items.indexOfLast { it is ChatItem.User }
    var idx = -1
    for (i in items.indices) {
        if (i > lastUser && items[i] is ChatItem.Assistant) idx = i
    }
    if (idx >= 0) {
        val assistant = items[idx] as ChatItem.Assistant
        items[idx] = assistant.copy(footer = footer, streaming = false)
    } else {
        items += ChatItem.System(footer)
    }
}
