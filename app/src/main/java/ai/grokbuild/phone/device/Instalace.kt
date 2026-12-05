package ai.grokbuild.phone.device

import org.json.JSONObject

/** Seconds kept after download and pm so the staged apk can be deleted inside the same limit. */
const val INSTALL_DELETE_RESERVE_MS = 5_000L

fun stagingPath(id: String): String = "/data/local/tmp/grokbuild-phone-agent-$id.apk"

fun installArgv(path: String): Array<String> =
    arrayOf("/system/bin/sh", "-c", "pm install -r \"\$1\"", "_", path)

fun openArgv(packageId: String): Array<String> =
    arrayOf(
        "/system/bin/sh",
        "-c",
        "am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p \"\$1\"",
        "_",
        packageId,
    )

fun resolveLauncherArgv(packageId: String): Array<String> =
    arrayOf(
        "cmd", "package", "resolve-activity", "--brief",
        "-a", "android.intent.action.MAIN",
        "-c", "android.intent.category.LAUNCHER",
        packageId,
    )

/** Last `package/activity` line from `cmd package resolve-activity --brief`. */
fun launcherComponent(resolveStdout: String): String? =
    resolveStdout.lineSequence()
        .map { it.trim() }
        .lastOrNull { it.contains('/') && !it.contains(' ') }

fun startComponentArgv(component: String): Array<String> =
    arrayOf("am", "start", "-n", component)

fun installDeleteArgv(path: String): Array<String> =
    arrayOf("/system/bin/rm", "-f", path)

fun packagePathArgv(packageId: String): Array<String> =
    arrayOf("/system/bin/sh", "-c", "pm path \"\$1\"", "_", packageId)

fun dumpsysWindowArgv(): Array<String> = arrayOf("dumpsys", "window")

/** Transfer stays capped at five minutes. Install uses the request limit. */
fun byteReadSeconds(limitSeconds: Int, capAtFiveMinutes: Boolean): Int {
    val seconds = limitSeconds.coerceAtLeast(1)
    return if (capAtFiveMinutes) seconds.coerceAtMost(300) else seconds
}

/** Time left for pm after the delete reserve. Zero or less means pm does not start. */
fun pmBudgetMs(limitMs: Long, elapsedMs: Long): Long =
    limitMs - elapsedMs - INSTALL_DELETE_RESERVE_MS

fun shouldStartPm(budgetMs: Long): Boolean = budgetMs > 0

fun openMatched(foregroundPkg: String?, foregroundName: String?, installedId: String): Boolean {
    if (foregroundPkg.isNullOrBlank() || foregroundPkg != installedId) return false
    val name = foregroundName?.trim().orEmpty()
    return name.isNotEmpty() && name != installedId
}

data class InstalaceCommand(
    val ok: Boolean = false,
    val exitCode: Int = -1,
    val stdout: String = "",
    val stderr: String = "",
    val timedOut: Boolean = false,
)

data class InstalaceFetch(
    val bytes: ByteArray? = null,
    val timedOut: Boolean = false,
    val error: String = "",
)

interface InstalaceIo {
    fun sleep(seconds: Int, limitMs: Long): Boolean
    fun download(timeoutMs: Long): InstalaceFetch
    fun write(path: String, bytes: ByteArray, timeoutMs: Long): InstalaceCommand
    fun exec(argv: Array<String>, timeoutMs: Long): InstalaceCommand
    fun label(packageName: String): String?
}

data class InstalaceRequest(
    val id: String,
    val binderUp: Boolean,
    val limitSeconds: Int,
    val waitSeconds: Int = 0,
    val packageId: String = "",
    val otevrit: Boolean = false,
)

data class InstalaceRun(
    val timedOut: Boolean = false,
    val binderUp: Boolean = true,
    val exitCode: Int = -1,
    val stderr: String = "",
    val stdout: String = "",
    val pathOk: Boolean = false,
    val foregroundName: String = "",
    val foregroundPkg: String = "",
    val triedOpen: Boolean = false,
)

/**
 * One install. A sleep that uses the limit does not download.
 * pm gets only the time left after the download, minus the delete reserve.
 */
fun runInstalace(
    req: InstalaceRequest,
    io: InstalaceIo,
    startedAtNs: Long = System.nanoTime(),
    nowNs: () -> Long = System::nanoTime,
): InstalaceRun {
    val path = stagingPath(req.id)
    fun delete() {
        io.exec(installDeleteArgv(path), INSTALL_DELETE_RESERVE_MS)
    }
    if (!req.binderUp) return InstalaceRun(binderUp = false)
    val limitMs = req.limitSeconds.coerceAtLeast(1) * 1000L
    fun elapsed() = (nowNs() - startedAtNs) / 1_000_000L
    if (req.waitSeconds > 0) {
        val sleepBudget = (limitMs - elapsed()).coerceAtLeast(1L)
        if (io.sleep(req.waitSeconds, sleepBudget)) {
            delete()
            return InstalaceRun(timedOut = true)
        }
    }
    val downloadBudget = pmBudgetMs(limitMs, elapsed())
    if (!shouldStartPm(downloadBudget)) {
        delete()
        return InstalaceRun(timedOut = true)
    }
    val fetched = io.download(downloadBudget)
    if (fetched.timedOut) {
        delete()
        return InstalaceRun(timedOut = true, stderr = fetched.error)
    }
    val bytes = fetched.bytes
    if (bytes == null) {
        delete()
        return InstalaceRun(exitCode = 1, stderr = fetched.error)
    }
    val written = io.write(path, bytes, pmBudgetMs(limitMs, elapsed()).coerceAtLeast(1L))
    if (written.timedOut) {
        delete()
        return InstalaceRun(timedOut = true, stderr = written.stderr, stdout = written.stdout)
    }
    if (!written.ok) {
        delete()
        return InstalaceRun(exitCode = written.exitCode, stderr = written.stderr, stdout = written.stdout)
    }
    val installBudget = pmBudgetMs(limitMs, elapsed())
    if (!shouldStartPm(installBudget)) {
        delete()
        return InstalaceRun(timedOut = true)
    }
    val installed = io.exec(installArgv(path), installBudget)
    if (installed.timedOut) {
        delete()
        return InstalaceRun(
            timedOut = true,
            exitCode = installed.exitCode,
            stderr = installed.stderr,
            stdout = installed.stdout,
        )
    }
    val located = if (req.packageId.isBlank()) {
        InstalaceCommand()
    } else {
        io.exec(packagePathArgv(req.packageId), pmBudgetMs(limitMs, elapsed()).coerceAtLeast(1L))
    }
    val pathOk = located.stdout.contains("package:")
    var foregroundPkg = ""
    var foregroundName = ""
    val triedOpen = installed.exitCode == 0 && pathOk && req.otevrit
    if (triedOpen) {
        val openBudget = pmBudgetMs(limitMs, elapsed()).coerceAtLeast(1L)
        val resolved = io.exec(resolveLauncherArgv(req.packageId), openBudget)
        val component = launcherComponent(resolved.stdout)
        if (component != null) {
            io.exec(startComponentArgv(component), openBudget)
        } else {
            io.exec(openArgv(req.packageId), openBudget)
        }
        for (attempt in 0 until 4) {
            val dump = io.exec(dumpsysWindowArgv(), pmBudgetMs(limitMs, elapsed()).coerceAtLeast(1L))
            foregroundPkg = foregroundPackage(dump.stdout).orEmpty()
            foregroundName = if (foregroundPkg.isEmpty()) "" else io.label(foregroundPkg).orEmpty()
            if (openMatched(foregroundPkg, foregroundName, req.packageId)) break
            if (attempt < 3) io.exec(arrayOf("/system/bin/sleep", "1"), 1_500L)
        }
    }
    delete()
    return InstalaceRun(
        exitCode = installed.exitCode,
        stderr = installed.stderr,
        stdout = installed.stdout,
        pathOk = pathOk,
        foregroundName = foregroundName,
        foregroundPkg = foregroundPkg,
        triedOpen = triedOpen,
    )
}

fun instalaceWire(id: String, run: InstalaceRun): JSONObject =
    JSONObject()
        .put("type", "device_result")
        .put("id", id)
        .put("timedOut", run.timedOut)
        .put("binderUp", run.binderUp)
        .put("exitCode", run.exitCode)
        .put("stderr", run.stderr)
        .put("stdout", run.stdout)
        .put("pathOk", run.pathOk)
        .put("foregroundName", run.foregroundName)
        .put("foregroundPkg", run.foregroundPkg)
        .put("triedOpen", run.triedOpen)
