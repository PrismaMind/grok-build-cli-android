package ai.grokbuild.phone.device

import org.json.JSONObject

data class PathInfo(val directory: Boolean, val size: Long)

data class IoBytes(
    val bytes: ByteArray? = null,
    val timedOut: Boolean = false,
    val tooBig: Boolean = false,
)

data class WriteResult(
    val ok: Boolean,
    val timedOut: Boolean = false,
    val startedDest: Boolean = false,
)

data class ShellText(val stdout: String, val timedOut: Boolean, val ok: Boolean)

data class ShellBytes(val bytes: ByteArray, val timedOut: Boolean, val ok: Boolean)

interface TransferIo {
    fun sleep(seconds: Int, limitMs: Long): Boolean
    fun inspect(path: String): PathInfo?
    fun read(path: String, limitMs: Long): IoBytes
    fun receive(maxBytes: Long): IoBytes
    fun write(path: String, bytes: ByteArray, limitMs: Long): WriteResult
    fun rename(from: String, to: String, limitMs: Long): Boolean
    fun remove(path: String)
    fun send(bytes: ByteArray): Boolean
    fun mkdir(path: String): Boolean
}

data class SouborRequest(
    val download: Boolean,
    val binderUp: Boolean,
    val limitSeconds: Int,
    val waitSeconds: Int,
    val maxBytes: Long,
    val blockedExt: Collection<String>,
    val phonePath: String,
    val fileName: String,
    val folderPath: String,
)

data class SouborRun(
    val ok: Boolean = false,
    val timedOut: Boolean = false,
    val binderUp: Boolean = true,
    val missing: Boolean = false,
    val missingFolder: Boolean = false,
    val folderTarget: Boolean = false,
    val tooBig: Boolean = false,
    val blocked: Boolean = false,
    val replaced: Boolean = false,
    val length: Long = 0,
    val remotePath: String = "",
)

fun baseName(path: String): String {
    val slash = maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\'))
    val base = if (slash >= 0) path.substring(slash + 1) else path
    if (base == "." || base == "..") return ""
    return base
}

fun extensionOf(name: String): String {
    val base = baseName(name)
    val dot = base.lastIndexOf('.')
    if (dot <= 0) return ""
    return base.substring(dot).lowercase()
}

fun kindBlocked(name: String, blockedExt: Collection<String>): Boolean {
    val ext = extensionOf(name)
    if (ext.isEmpty()) return false
    return blockedExt.any { it.equals(ext, ignoreCase = true) }
}

fun joinPhone(folder: String, name: String): String {
    return folder.trimEnd('/', '\\') + "/" + name
}

fun inspectScript(): String =
    "if [ -d \"\$1\" ]; then printf 'dir\\n'; elif [ -f \"\$1\" ]; then printf 'file\\n'; stat -c %s \"\$1\"; else printf 'missing\\n'; fi"

fun inspectArgv(path: String): Array<String> =
    arrayOf("/system/bin/sh", "-c", inspectScript(), "_", path)

fun readArgv(path: String): Array<String> = arrayOf("/system/bin/cat", path)

fun removeArgv(path: String): Array<String> = arrayOf("/system/bin/rm", "-f", path)

fun renameArgv(from: String, to: String): Array<String> =
    arrayOf("/system/bin/mv", "-f", from, to)

fun sleepArgv(seconds: Int): Array<String> = arrayOf("/system/bin/sleep", seconds.toString())

fun mkdirArgv(path: String): Array<String> = arrayOf("/system/bin/mkdir", path)

fun parentPath(path: String): String {
    val trimmed = path.trimEnd('/', '\\')
    val slash = maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    if (slash <= 0) return ""
    return trimmed.substring(0, slash)
}

fun parseInspect(stdout: String): PathInfo? {
    val lines = stdout.replace("\r", "").trim().lines()
    return when (lines.firstOrNull()?.trim()) {
        "dir" -> PathInfo(directory = true, size = 0)
        "file" -> PathInfo(directory = false, size = lines.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L)
        else -> null
    }
}

/**
 * One file transfer. The cap and the blocked kinds arrive from the bridge.
 * A sleep that uses up the limit does not read or write.
 * A missing parent folder is not created. The last folder is created when its parent exists.
 */
fun transfer(req: SouborRequest, io: TransferIo): SouborRun {
    if (!req.binderUp) return SouborRun(binderUp = false)
    val limitMs = req.limitSeconds.coerceAtLeast(1) * 1000L
    if (req.waitSeconds > 0 && io.sleep(req.waitSeconds, limitMs)) {
        return SouborRun(timedOut = true)
    }
    return if (req.download) download(req, io, limitMs) else upload(req, io, limitMs)
}

private fun download(req: SouborRequest, io: TransferIo, limitMs: Long): SouborRun {
    val name = req.fileName.ifBlank { baseName(req.phonePath) }
    val info = io.inspect(req.phonePath)
    if (info == null) return SouborRun(missing = true)
    if (info.directory) return SouborRun(folderTarget = true)
    if (info.size > req.maxBytes) return SouborRun(tooBig = true)
    if (kindBlocked(name, req.blockedExt)) return SouborRun(blocked = true)
    val read = io.read(req.phonePath, limitMs)
    if (read.timedOut) return SouborRun(timedOut = true)
    if (read.tooBig) return SouborRun(tooBig = true)
    val bytes = read.bytes ?: return SouborRun(missing = true)
    if (bytes.size.toLong() > req.maxBytes) return SouborRun(tooBig = true)
    if (!io.send(bytes)) return SouborRun(missing = true)
    return SouborRun(ok = true, length = bytes.size.toLong())
}

private fun upload(req: SouborRequest, io: TransferIo, limitMs: Long): SouborRun {
    val folder = io.inspect(req.folderPath)
    if (folder == null) {
        val parent = parentPath(req.folderPath)
        val parentInfo = if (parent.isEmpty()) null else io.inspect(parent)
        if (parentInfo == null || !parentInfo.directory || !io.mkdir(req.folderPath)) {
            return SouborRun(missingFolder = true)
        }
    } else if (!folder.directory) {
        return SouborRun(missingFolder = true)
    }
    val dest = joinPhone(req.folderPath, req.fileName)
    val target = io.inspect(dest)
    if (target?.directory == true) return SouborRun(folderTarget = true)
    if (kindBlocked(req.fileName, req.blockedExt)) return SouborRun(blocked = true)
    val got = io.receive(req.maxBytes)
    if (got.timedOut) return SouborRun(timedOut = true)
    if (got.tooBig) return SouborRun(tooBig = true)
    val bytes = got.bytes ?: return SouborRun(missing = true)
    if (bytes.size.toLong() > req.maxBytes) return SouborRun(tooBig = true)
    val replaced = target != null && !target.directory
    val part = joinPhone(req.folderPath, req.fileName + ".part")
    val wrote = io.write(part, bytes, limitMs)
    if (wrote.timedOut || !wrote.ok) {
        io.remove(part)
        if (wrote.startedDest) io.remove(dest)
        return if (wrote.timedOut) SouborRun(timedOut = true) else SouborRun(missing = true)
    }
    if (!io.rename(part, dest, limitMs)) {
        io.remove(part)
        return SouborRun(missing = true)
    }
    return SouborRun(ok = true, replaced = replaced, remotePath = dest, length = bytes.size.toLong())
}

fun shellTransfer(
    limitMs: Long,
    exec: (Array<String>, Long) -> ShellText,
    readBytes: (Array<String>, Long) -> ShellBytes,
    writeBytes: (String, ByteArray, Long) -> WriteResult,
    sendBytes: (ByteArray) -> Boolean,
    receiveBytes: (Long) -> IoBytes,
    mkdir: (String, Long) -> Boolean,
): TransferIo {
    val makeDirectory = mkdir
    return object : TransferIo {
    override fun sleep(seconds: Int, limitMs: Long): Boolean =
        exec(sleepArgv(seconds), limitMs).timedOut

    override fun inspect(path: String): PathInfo? {
        val result = exec(inspectArgv(path), limitMs)
        if (result.timedOut) return null
        return parseInspect(result.stdout)
    }

    override fun read(path: String, limitMs: Long): IoBytes {
        val result = readBytes(readArgv(path), limitMs)
        if (result.timedOut) return IoBytes(timedOut = true)
        if (!result.ok) return IoBytes()
        return IoBytes(bytes = result.bytes)
    }

    override fun receive(maxBytes: Long): IoBytes = receiveBytes(maxBytes)

    override fun write(path: String, bytes: ByteArray, limitMs: Long): WriteResult =
        writeBytes(path, bytes, limitMs)

    override fun rename(from: String, to: String, limitMs: Long): Boolean {
        val result = exec(renameArgv(from, to), limitMs)
        return result.ok && !result.timedOut
    }

    override fun remove(path: String) {
        exec(removeArgv(path), limitMs)
    }

    override fun send(bytes: ByteArray): Boolean = sendBytes(bytes)

    override fun mkdir(path: String): Boolean = makeDirectory(path, limitMs)
    }
}

fun souborWire(id: String, run: SouborRun): JSONObject =
    JSONObject()
        .put("type", "device_result")
        .put("id", id)
        .put("ok", run.ok)
        .put("timedOut", run.timedOut)
        .put("binderUp", run.binderUp)
        .put("missing", run.missing)
        .put("missingFolder", run.missingFolder)
        .put("isFolder", run.folderTarget)
        .put("tooBig", run.tooBig)
        .put("blocked", run.blocked)
        .put("replaced", run.replaced)
        .put("length", run.length)
        .put("remotePath", run.remotePath)
