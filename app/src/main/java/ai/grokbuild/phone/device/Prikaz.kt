package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ShellResult
import ai.grokbuild.phone.update.ShizukuShell
import org.json.JSONObject

data class PrikazSentences(
    val empty: String,
    val noShizuku: String,
    val finished: String,
    val timeout: String,
    val stopped: String,
    val lockGrokInstall: String,
    val lockShizukuInstall: String,
    val lockUninstall: String,
)

data class PrikazRun(
    val text: String,
    val code: Int? = null,
    val stdout: String = "",
    val stderr: String = "",
    val ordered: String = "",
    val timedOut: Boolean = false,
    val binderUp: Boolean = true,
    val locked: String? = null,
    val ran: Boolean = false,
)

private const val GROK_PACKAGE = "ai.grokbuild.phone"
private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

private val installShapes = listOf(
    Regex("""(?:^|[;&|\n]\s*)pm\s+install(?:\s|$)"""),
    Regex("""(?:^|[;&|\n]\s*)cmd\s+package\s+install(?:\s|$)"""),
)
private val uninstallShapes = listOf(
    Regex("""(?:^|[;&|\n]\s*)pm\s+uninstall(?:\s|$)"""),
    Regex("""(?:^|[;&|\n]\s*)cmd\s+package\s+uninstall(?:\s|$)"""),
)

fun prikazSentences(raw: JSONObject?): PrikazSentences? {
    if (raw == null) return null
    val empty = raw.optString("empty")
    val noShizuku = raw.optString("noShizuku")
    val finished = raw.optString("finished")
    val timeout = raw.optString("timeout")
    val stopped = raw.optString("stopped")
    val lockGrokInstall = raw.optString("lockGrokInstall")
    val lockShizukuInstall = raw.optString("lockShizukuInstall")
    val lockUninstall = raw.optString("lockUninstall")
    if (listOf(empty, noShizuku, finished, timeout, stopped, lockGrokInstall, lockShizukuInstall, lockUninstall).any { it.isBlank() }) {
        return null
    }
    return PrikazSentences(
        empty,
        noShizuku,
        finished,
        timeout,
        stopped,
        lockGrokInstall,
        lockShizukuInstall,
        lockUninstall,
    )
}

private fun mentionsPackage(command: String, packageName: String): Boolean {
    return Regex("""(?:^|[\s'"])${Regex.escape(packageName)}(?:$|[\s'"])""").containsMatchIn(command)
}

/** The four install and uninstall shapes aimed at the two protected packages. */
fun commandLock(text: String): String? {
    val grok = mentionsPackage(text, GROK_PACKAGE)
    val shizuku = mentionsPackage(text, SHIZUKU_PACKAGE)
    if (!grok && !shizuku) return null
    if (uninstallShapes.any { it.containsMatchIn(text) }) return "uninstall"
    if (!installShapes.any { it.containsMatchIn(text) }) return null
    if (grok) return "grok-install"
    return "shizuku-install"
}

fun lockText(sentences: PrikazSentences, lock: String): String = when (lock) {
    "grok-install" -> sentences.lockGrokInstall
    "shizuku-install" -> sentences.lockShizukuInstall
    "uninstall" -> sentences.lockUninstall
    else -> ""
}

fun visibleCommandOutput(stdout: String, stderr: String, ordered: String = ""): String {
    if (ordered.isNotEmpty()) return ordered
    if (stdout.isNotEmpty() && stderr.isNotEmpty()) return "$stdout\n$stderr"
    return stdout.ifEmpty { stderr }
}

fun prikazWire(id: String, run: PrikazRun): JSONObject {
    val obj = JSONObject()
        .put("type", "device_result")
        .put("id", id)
        .put("text", run.text)
        .put("timedOut", run.timedOut)
        .put("binderUp", run.binderUp)
        .put("ran", run.ran)
        .put("stdout", run.stdout)
        .put("stderr", run.stderr)
        .put("ordered", run.ordered)
    if (run.code != null) obj.put("code", run.code)
    if (run.locked != null) obj.put("locked", run.locked)
    return obj
}

/**
 * Run one command. [onStart] fires only when a process is about to start.
 * A lock, an empty command, and a missing binder do not start one.
 */
const val PRIKAZ_CWD = "/data/local/tmp"

fun commandArgv(text: String): Array<String> = arrayOf(
    "/system/bin/setsid",
    "/system/bin/sh",
    "-c",
    "echo $$ >${ShizukuShell.PRIKAZ_PID_FILE}\n$text",
)

/** The shell starts in [PRIKAZ_CWD]. A relative path from one Příkaz is still there for the next. */
fun commandLaunch(text: String): Pair<Array<String>, String> = commandArgv(text) to PRIKAZ_CWD

fun runPrikaz(
    sentences: PrikazSentences,
    text: String,
    limitSeconds: Int,
    limitLabel: String,
    binderUp: Boolean,
    exec: (Array<String>, Long, String) -> ShellResult,
    onStart: () -> Unit = {},
    stopGroup: () -> Unit = {},
): PrikazRun {
    if (text.isBlank()) {
        return PrikazRun(text = sentences.empty, ran = false)
    }
    val lock = commandLock(text)
    if (lock != null) {
        return PrikazRun(text = lockText(sentences, lock), locked = lock, ran = false)
    }
    if (!binderUp) {
        return PrikazRun(text = sentences.noShizuku, binderUp = false, ran = false)
    }
    onStart()
    val launch = commandLaunch(text)
    val result = exec(launch.first, limitSeconds.coerceAtLeast(1) * 1000L, launch.second)
    if (result.timedOut) runCatching { stopGroup() }
    val stdout = result.stdout
    val stderr = result.stderr
    if (result.timedOut) {
        val body = visibleCommandOutput(stdout, stderr, result.ordered)
        val reply = if (body.isEmpty()) {
            "${sentences.timeout.replace("{limit}", limitLabel)}\n${sentences.stopped}"
        } else {
            "${sentences.timeout.replace("{limit}", limitLabel)}\n$body\n${sentences.stopped}"
        }
        return PrikazRun(
            text = reply,
            code = result.exitCode,
            stdout = stdout,
            stderr = stderr,
            ordered = result.ordered,
            timedOut = true,
            ran = true,
        )
    }
    val body = visibleCommandOutput(stdout, stderr, result.ordered)
    val head = sentences.finished.replace("{code}", result.exitCode.toString())
    return PrikazRun(
        text = if (body.isEmpty()) head else "$head\n$body",
        code = result.exitCode,
        stdout = stdout,
        stderr = stderr,
        ordered = result.ordered,
        timedOut = false,
        ran = true,
    )
}
