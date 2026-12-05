package ai.grokbuild.phone.net

const val EXTRA_TASK_SESSION = "ai.grokbuild.phone.task_session"
const val ACTION_OPEN_TASK = "ai.grokbuild.phone.OPEN_TASK"
const val TASK_OPEN_LIST = "grokbuild://open?session="
const val TASK_CHANNEL_ID = "session_done"
const val LISTEN_CHANNEL_ID = "session_listen"
const val TASK_NOTIFICATION_ID = 4101
const val LISTEN_NOTIFICATION_ID = 4102
const val TASK_NOTICE_LIMIT = 8

data class TaskNotice(
    val sessionId: String,
    val title: String,
    val detail: String,
)

data class TaskNoticeCopy(
    val title: String,
    val text: String,
    val lines: List<String>,
    /** Empty opens the session list. One session opens that chat. */
    val openSessionId: String,
)

enum class NotificationAsk { None, System, AppSettings }

/** A cancelled turn, or one that still has a queue, has not finished the task. */
fun taskDone(stopped: Boolean, queueLeft: Int): Boolean = !stopped && queueLeft <= 0

/**
 * Pop when this chat is not on screen.
 * The open chat already shows the result.
 */
fun showTaskNotice(inForeground: Boolean, openSessionId: String?, finishedSessionId: String): Boolean {
    if (finishedSessionId.isBlank()) return false
    if (!inForeground) return true
    return openSessionId != finishedSessionId
}

/** Stay awake while a session is busy, or while a device reply is still inside its hold. */
fun listenerNeeded(sessionBusy: Boolean, holding: Boolean): Boolean = sessionBusy || holding

/** Stay awake while this session still has a queue, another session is working, or a device hold applies. */
fun keepListener(queueLeft: Int, othersWorking: Boolean, holding: Boolean = false): Boolean =
    queueLeft > 0 || othersWorking || holding

/**
 * stopService before startForeground kills the process.
 * A notification shade pauses and resumes in one moment, so that stop must wait.
 */
fun listenerMayStop(promoted: Boolean): Boolean = promoted

/**
 * First open asks the system. After a permanent refusal, the app opens its notification settings.
 * A denial that can still be asked again returns to the system dialog.
 */
fun notificationAsk(sdk: Int, granted: Boolean, askedBefore: Boolean, showRationale: Boolean): NotificationAsk {
    if (sdk < 33 || granted) return NotificationAsk.None
    if (!askedBefore || showRationale) return NotificationAsk.System
    return NotificationAsk.AppSettings
}

/** The automatic prompt happens once. Later asks stay on the Settings button. */
fun askNotificationPermission(sdk: Int, granted: Boolean, askedBefore: Boolean): Boolean =
    sdk >= 33 && !granted && !askedBefore

fun sessionNoticeTitle(title: String): String = clipNotice(title, 80).ifBlank { "Session" }

fun taskNoticeLine(item: TaskNotice): String {
    val name = sessionNoticeTitle(item.title)
    val detail = clipNotice(item.detail, 140)
    if (detail.isEmpty() || detail == "Done") return name
    return "$name — $detail"
}

/** Identity of the tap. A blank id opens the list. PendingIntent matching ignores extras. */
fun taskOpenData(sessionId: String): String = TASK_OPEN_LIST + sessionId.trim()

/**
 * Session from a completion tap.
 * Null is not that tap. Blank opens the list, because several sessions finished.
 * The extra wins. The data uri remains when a sender drops the extra.
 */
fun taskSessionFromOpen(hasExtra: Boolean, extra: String?, data: String?): String? {
    if (hasExtra) return extra.orEmpty()
    val raw = data?.trim().orEmpty()
    if (!raw.startsWith(TASK_OPEN_LIST)) return null
    return raw.removePrefix(TASK_OPEN_LIST)
}

fun taskNoticeCopy(items: List<TaskNotice>): TaskNoticeCopy {
    val last = items.last()
    val lines = items.map { taskNoticeLine(it) }
    if (items.size == 1) {
        return TaskNoticeCopy(
            title = sessionNoticeTitle(last.title),
            text = clipNotice(last.detail, 140).ifBlank { "Done" },
            lines = lines,
            openSessionId = last.sessionId,
        )
    }
    return TaskNoticeCopy(
        title = "Completed · ${items.size}",
        text = lines.last(),
        lines = lines,
        openSessionId = "",
    )
}

/**
 * One shade card. Android replaces a notification with the same id and does not append lines.
 * A dismissed card starts empty. A card that is still posted keeps its lines and adds the new one.
 */
fun nextTaskNotices(stillPosted: Boolean, posted: List<TaskNotice>, next: TaskNotice): List<TaskNotice> {
    val base = if (stillPosted) posted else emptyList()
    val added = base + next
    if (added.size <= TASK_NOTICE_LIMIT) return added
    return added.takeLast(TASK_NOTICE_LIMIT)
}

/** Last finished assistant line. A bubble that is still streaming is not the result. */
fun assistantSnippet(items: List<ChatItem>, limit: Int = 140): String {
    val text = items.asReversed().firstNotNullOfOrNull { item ->
        if (item is ChatItem.Assistant && !item.streaming && item.text.isNotBlank()) item.text else null
    }.orEmpty()
    return clipNotice(text, limit)
}

fun clipNotice(text: String, limit: Int): String {
    val flat = text.replace(Regex("\\s+"), " ").trim()
    if (limit <= 0) return ""
    if (flat.length <= limit) return flat
    if (limit == 1) return "…"
    return flat.take(limit - 1).trimEnd() + "…"
}
