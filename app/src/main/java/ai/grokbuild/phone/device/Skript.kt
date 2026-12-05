package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ORDER_LOG_PATH
import ai.grokbuild.phone.update.ShellResult
import ai.grokbuild.phone.update.parseOrderLog
import org.json.JSONObject
import java.io.File
import java.util.Base64

data class SkriptSentences(
    val empty: String,
    val noShizuku: String,
    val finished: String,
    val timeout: String,
    val stopped: String,
    val lockGrokInstall: String,
    val lockShizukuInstall: String,
    val lockUninstall: String,
)

data class SkriptRun(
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

const val SCRIPT_PHONE_PATH = "/data/local/tmp/grokbuild-phone-agent.sh"
const val STRICT_PREFIX = "set -euo pipefail\n"
private const val REMOVE_MS = 2_000L

fun scriptWorkDir(id: String): String {
    val safe = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "x" }
    return "/data/local/tmp/grok-agent-$safe"
}

fun scriptBody(text: String, strict: Boolean): String =
    if (strict) STRICT_PREFIX + text else text

fun skriptSentences(raw: JSONObject?): SkriptSentences? {
    if (raw == null) return null
    val empty = raw.optString("empty")
    val noShizuku = raw.optString("noShizuku")
    val finished = raw.optString("finished")
    val timeout = raw.optString("timeout")
    val stopped = raw.optString("stopped")
    val lockGrokInstall = raw.optString("lockGrokInstall")
    val lockShizukuInstall = raw.optString("lockShizukuInstall")
    val lockUninstall = raw.optString("lockUninstall")
    val fields = listOf(
        empty,
        noShizuku,
        finished,
        timeout,
        stopped,
        lockGrokInstall,
        lockShizukuInstall,
        lockUninstall,
    )
    if (fields.any { it.isBlank() }) return null
    return SkriptSentences(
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

fun scriptWriteArgv(phonePath: String = SCRIPT_PHONE_PATH): Array<String> =
    arrayOf("/system/bin/sh", "-c", "cat > $phonePath")

fun scriptPrepareArgv(workDir: String, phonePath: String = SCRIPT_PHONE_PATH): Array<String> =
    arrayOf("/system/bin/sh", "-c", "rm -f $ORDER_LOG_PATH; mkdir -p $workDir && cat > $phonePath")

/** One shell prints the order log and then deletes that log, the private directory, and the tool script. */
fun scriptRemoveArgv(phonePath: String = SCRIPT_PHONE_PATH, workDir: String): Array<String> =
    arrayOf(
        "/system/bin/sh",
        "-c",
        "base64 $ORDER_LOG_PATH 2>/dev/null; rm -f $ORDER_LOG_PATH; rm -rf $workDir; rm -f $phonePath",
    )

internal fun orderFromCleanup(stdout: String): ai.grokbuild.phone.update.OrderedStreams? {
    val compact = stdout.trim()
    if (compact.isEmpty()) return null
    val bytes = try {
        Base64.getMimeDecoder().decode(compact)
    } catch (_: IllegalArgumentException) {
        return null
    }
    return parseOrderLog(bytes)
}

/** [workDir] is the process directory and TMPDIR. It is not a line of the script. */
fun scriptRunArgv(workDir: String, body: String): Array<String> {
    check(workDir.isNotEmpty())
    return commandArgv(body)
}

fun skriptWire(id: String, run: SkriptRun): JSONObject {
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

private fun lockSentences(sentences: SkriptSentences) = PrikazSentences(
    empty = sentences.empty,
    noShizuku = sentences.noShizuku,
    finished = sentences.finished,
    timeout = sentences.timeout,
    stopped = sentences.stopped,
    lockGrokInstall = sentences.lockGrokInstall,
    lockShizukuInstall = sentences.lockShizukuInstall,
    lockUninstall = sentences.lockUninstall,
)

private fun skriptText(sentences: SkriptSentences, limitLabel: String, result: ShellResult, timedOut: Boolean): String {
    val body = visibleCommandOutput(result.stdout, result.stderr, result.ordered)
    if (timedOut) {
        val head = sentences.timeout.replace("{limit}", limitLabel)
        return if (body.isEmpty()) "$head\n${sentences.stopped}" else "$head\n$body\n${sentences.stopped}"
    }
    val head = sentences.finished.replace("{code}", result.exitCode.toString())
    return if (body.isEmpty()) head else "$head\n$body"
}

private fun skriptResult(sentences: SkriptSentences, limitLabel: String, result: ShellResult, timedOut: Boolean) = SkriptRun(
    text = skriptText(sentences, limitLabel, result, timedOut),
    code = result.exitCode,
    stdout = result.stdout,
    stderr = result.stderr,
    ordered = result.ordered,
    timedOut = timedOut,
    ran = true,
)

/**
 * Run one script the way a command runs, then delete the file on the phone.
 * [onStart] fires only when that file is about to be written.
 * An empty script, a lock, and a missing binder do not write one.
 */
fun runSkript(
    sentences: SkriptSentences,
    text: String,
    limitSeconds: Int,
    limitLabel: String,
    binderUp: Boolean,
    exec: (Array<String>, Long, File?, String?) -> ShellResult,
    onStart: () -> Unit = {},
    stopGroup: () -> Unit = {},
    phonePath: String = SCRIPT_PHONE_PATH,
    workId: String = "1",
    strict: Boolean = false,
    stage: File,
): SkriptRun {
    if (text.isBlank()) return SkriptRun(text = sentences.empty, ran = false)
    val lock = commandLock(text)
    if (lock != null) {
        return SkriptRun(text = lockText(lockSentences(sentences), lock), locked = lock, ran = false)
    }
    if (!binderUp) return SkriptRun(text = sentences.noShizuku, binderUp = false, ran = false)
    val workDir = scriptWorkDir(workId)
    stage.parentFile?.mkdirs()
    val body = scriptBody(text, strict)
    stage.writeText(body, Charsets.UTF_8)
    val limitMs = limitSeconds.coerceAtLeast(1) * 1000L
    var run = SkriptRun(text = sentences.empty, ran = false)
    try {
        onStart()
        val startedAt = System.nanoTime()
        fun remaining() = (limitMs - (System.nanoTime() - startedAt) / 1_000_000L).coerceAtLeast(1L)
        val prepared = exec(scriptPrepareArgv(workDir, phonePath), remaining(), stage, null)
        if (prepared.timedOut) {
            run = skriptResult(sentences, limitLabel, prepared, timedOut = true)
        } else if (prepared.exitCode != 0) {
            run = skriptResult(sentences, limitLabel, prepared, timedOut = false)
        } else {
            val result = exec(scriptRunArgv(workDir, body), remaining(), null, workDir)
            if (result.timedOut) runCatching { stopGroup() }
            run = skriptResult(sentences, limitLabel, result, result.timedOut)
        }
    } finally {
        val cleaned = runCatching { exec(scriptRemoveArgv(phonePath, workDir), REMOVE_MS, null, null) }.getOrNull()
        val logged = cleaned?.let { orderFromCleanup(it.stdout) }
        if (logged != null && run.ran) {
            val merged = ShellResult(
                ok = run.code == 0 && !run.timedOut,
                exitCode = run.code ?: -1,
                stdout = logged.stdout,
                stderr = logged.stderr,
                ordered = logged.ordered,
                timedOut = run.timedOut,
            )
            run = skriptResult(sentences, limitLabel, merged, run.timedOut)
        }
        runCatching { stage.delete() }
    }
    return run
}
