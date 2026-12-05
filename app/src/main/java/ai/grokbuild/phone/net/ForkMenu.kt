package ai.grokbuild.phone.net

data class ForkChoice(
    val id: String,
    val label: String,
)

data class ForkMenuState(
    val show: Boolean,
    val label: String,
    val choices: List<ForkChoice>,
)

data class ForkCall(
    val method: String,
    val sessionId: String,
    val choice: String,
)

/** Hide Fork only after JSON-RPC -32601. Missing name is not enough. */
fun forkMenu(code: Int?): ForkMenuState {
    if (code == -32601) return ForkMenuState(show = false, label = "", choices = emptyList())
    return ForkMenuState(
        show = true,
        label = "Fork",
        choices = listOf(
            ForkChoice(id = "same-tree", label = "Same tree"),
            ForkChoice(id = "worktree", label = "Worktree"),
        ),
    )
}

fun forkCall(sessionId: String, choice: String): ForkCall {
    if (choice != "same-tree" && choice != "worktree") {
        throw IllegalArgumentException("bad fork choice")
    }
    val sid = sessionId.trim()
    if (sid.isEmpty()) throw IllegalArgumentException("sessionId required")
    return ForkCall(method = "x.ai/session/fork", sessionId = sid, choice = choice)
}

fun ForkCall.isPrompt(): Boolean =
    method.contains("prompt") || method == "/fork" || choice.contains("/fork") ||
        sessionId.contains("/fork")
