package ai.grokbuild.phone.net

import org.json.JSONObject

const val LOG_TAG = "GrokBuild"
const val DIAG_VISIBLE = 100

fun infoLogLine(connGen: Int, type: String, text: String, token: String): String {
    val length = text.length
    val ignoredToken = token.length
    return "connGen=$connGen type=$type textLength=$length tokenLength=$ignoredToken"
}

fun redactLine(line: String, token: String, promptBody: String): String {
    var out = line
    if (token.isNotBlank()) out = out.replace(token, "")
    if (promptBody.isNotBlank()) out = out.replace(promptBody, "")
    return out
}

fun connectionLogLine(connGen: Int, phase: String, code: Int): String =
    "connGen=$connGen type=$phase code=$code"

fun incomingLogLine(connGen: Int, type: String, sessionId: String): String =
    "connGen=$connGen type=$type sessionId=$sessionId"

fun turnLogLine(connGen: Int, phase: String, atMs: Long, durationMs: Long): String =
    if (phase == "start") "connGen=$connGen type=turn_start at=$atMs"
    else "connGen=$connGen type=turn_end durationMs=$durationMs"

fun compactLogLine(connGen: Int, phase: String, before: Long?, after: Long?): String {
    val tokens = buildString {
        if (before != null) append(" tokensBefore=$before")
        if (after != null) append(" tokensAfter=$after")
    }
    return "connGen=$connGen type=compact_$phase$tokens"
}

data class LogEnvelope(val type: String, val connGen: Int, val lines: List<String>)

fun logEnvelope(connGen: Int, lines: List<String>, token: String, promptBody: String): LogEnvelope {
    val safe = lines.map { redactLine(it, token, promptBody) }
    return LogEnvelope(type = "log", connGen = connGen, lines = safe)
}

class PhoneLog(private val limit: Int = 400) {
    private val lines = ArrayDeque<String>()

    fun add(line: String) {
        lines.addLast(line)
        while (lines.size > limit) lines.removeFirst()
    }

    fun snapshot(n: Int = DIAG_VISIBLE): List<String> = lines.takeLast(n).toList()
}

fun crashLine(error: Throwable): String = "crash ${error.javaClass.name}: ${error.message}"

fun deliverCrash(error: Throwable, log: PhoneLog, propagate: (Throwable) -> Unit) {
    log.add(crashLine(error))
    propagate(error)
}

fun retryLine(reason: String, attempt: Int, maxRetries: Int): String =
    "Retrying: $reason ($attempt/$maxRetries)"

fun retryFromUpdate(update: JSONObject): String? {
    val nested = update.optJSONObject("retry_state")
    val state = nested ?: if (update.optString("sessionUpdate") == "retry_state") update else return null
    if (!state.has("attempt") && !state.has("max_retries") && !state.has("reason")) return null
    return retryLine(state.optString("reason"), state.optInt("attempt"), state.optInt("max_retries"))
}

fun stopNotice(how: String): String =
    if (how == "killed") "Desktop window for this session is still running." else ""

fun turnErrorText(message: String): String = message

fun connectionStatusAfterError(connected: Boolean, host: String): String = when {
    connected && host.isNotBlank() -> "Online · $host"
    connected -> "Online"
    else -> "Offline"
}

data class SocketDrop(val resyncHttp: Boolean, val sessionLoad: Boolean)

fun droppedSocketPlan(sessionAlive: Boolean): SocketDrop =
    SocketDrop(resyncHttp = sessionAlive, sessionLoad = false)

/**
 * A drop while the app is in the background waits for the next foreground open.
 * During the device hold, one background reconnect is also allowed.
 * connect() still bumps connGen for that open.
 */
fun reconnectAfterDrop(inForeground: Boolean, holdReconnect: Boolean = false): Boolean =
    inForeground || holdReconnect

/** The one background reconnect of a device hold. A foreground drop does not spend it. */
fun backgroundHoldReconnect(inForeground: Boolean, holding: Boolean, reconnectLeft: Boolean): Boolean =
    !inForeground && holding && reconnectLeft

/** List tap reads disk history. ACP session/load waits until the next prompt. */
fun chatOpenPlan(): SocketDrop = SocketDrop(resyncHttp = true, sessionLoad = false)

object AppDiag {
    val log = PhoneLog()
}
