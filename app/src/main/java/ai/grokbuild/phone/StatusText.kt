package ai.grokbuild.phone

fun workPhase(stopping: Boolean, compacting: Boolean, busy: Boolean): String? = when {
    stopping -> "stopping"
    compacting -> "compacting"
    busy -> "working"
    else -> null
}

fun statusHeadline(
    connected: Boolean,
    host: String,
    connectionStatus: String,
    busy: Boolean,
    phase: String? = null,
): String {
    val link = when {
        connected && host.isNotBlank() -> "Online · $host"
        connected -> "Online"
        connectionStatus.isNotBlank() -> connectionStatus
        else -> "Offline"
    }
    val activity = phase ?: if (busy) "working" else null
    return if (activity != null) "$link · $activity" else link
}
