package ai.grokbuild.phone.net

data class RewindGestureState(
    val show: Boolean,
    val label: String,
    val dialog: String,
)

data class RewindCall(
    val method: String,
    val sessionId: String,
)

const val REWIND_FILES_STAY = "Files on disk will stay untouched."

/** Hide the gesture only after JSON-RPC -32601. Missing name is not enough. */
fun rewindGesture(code: Int?): RewindGestureState {
    if (code == -32601) return RewindGestureState(show = false, label = "", dialog = "")
    return RewindGestureState(
        show = true,
        label = "Rewind conversation here",
        dialog = REWIND_FILES_STAY,
    )
}

fun rewindCall(sessionId: String): RewindCall {
    val sid = sessionId.trim()
    if (sid.isEmpty()) throw IllegalArgumentException("sessionId required")
    return RewindCall(method = "rewind/to", sessionId = sid)
}

fun RewindCall.isRewindPrompt(): Boolean {
    if (method.contains("prompt") || method == "/rewind" || method == "/undo") return true
    if (method.contains("/rewind") || method.contains("/undo") || method.contains("--restore-code")) {
        return true
    }
    return sessionId.contains("/rewind") || sessionId.contains("/undo") ||
        sessionId.contains("--restore-code")
}
