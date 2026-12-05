package ai.grokbuild.phone.update

import java.io.InputStream
import java.io.InputStreamReader

data class OrderedStreams(val stdout: String, val stderr: String, val ordered: String)

const val ORDER_LIB_PATH = "/data/local/tmp/libgrokorder.so"
const val ORDER_LOG_PATH = "/data/local/tmp/grokbuild-order.bin"

/**
 * The shell starts with [lib] already loaded, so each write is recorded
 * before the next command. [cwd] is TMPDIR for that process.
 */
fun orderArgv(
    command: Array<String>,
    cwd: String?,
    lib: String = ORDER_LIB_PATH,
    log: String = ORDER_LOG_PATH,
): Array<String> {
    val prefix = mutableListOf("/system/bin/env", "LD_PRELOAD=$lib", "GROK_ORDER_LOG=$log")
    if (!cwd.isNullOrEmpty()) prefix.add("TMPDIR=$cwd")
    return (prefix + command).toTypedArray()
}

/**
 * Bytes written by libgrokorder: one byte of stream (1 stdout, 2 stderr),
 * a little-endian length, then that many bytes.
 * An incomplete trailing record is dropped.
 */
fun parseOrderLog(bytes: ByteArray): OrderedStreams? {
    if (bytes.isEmpty()) return null
    val pieces = ArrayList<Pair<Boolean, String>>()
    var i = 0
    while (i + 5 <= bytes.size) {
        val stream = bytes[i].toInt() and 0xff
        val len = (bytes[i + 1].toInt() and 0xff) or
            ((bytes[i + 2].toInt() and 0xff) shl 8) or
            ((bytes[i + 3].toInt() and 0xff) shl 16) or
            ((bytes[i + 4].toInt() and 0xff) shl 24)
        i += 5
        if (len < 0 || i + len > bytes.size) break
        val text = String(bytes, i, len, Charsets.UTF_8)
        i += len
        when (stream) {
            1 -> pieces.add(false to text)
            2 -> pieces.add(true to text)
        }
    }
    if (pieces.isEmpty()) return null
    return joinedStreams(pieces)
}

/**
 * Text from the two pipes in the order the reads returned.
 * The marked streams stay separate. [ordered] is what the agent reads.
 */
class StreamOrder {
    private val pieces = mutableListOf<Pair<Boolean, String>>()
    private val lock = Any()

    fun add(stderr: Boolean, text: String) {
        if (text.isEmpty()) return
        synchronized(lock) { pieces.add(stderr to text) }
    }

    fun finish(): OrderedStreams = synchronized(lock) { joinedStreams(pieces.toList()) }
}

fun joinedStreams(pieces: List<Pair<Boolean, String>>): OrderedStreams {
    val out = StringBuilder()
    val err = StringBuilder()
    val order = StringBuilder()
    for ((stderr, text) in pieces) {
        if (stderr) err.append(text) else out.append(text)
        order.append(text)
    }
    return OrderedStreams(out.toString().trim(), err.toString().trim(), order.toString().trim())
}

fun readStreamsInOrder(stdout: InputStream, stderr: InputStream): OrderedStreams {
    val order = StreamOrder()
    val outThread = drainStream(stdout, stderr = false, order)
    val errThread = drainStream(stderr, stderr = true, order)
    outThread.join()
    errThread.join()
    return order.finish()
}

internal fun drainStream(stream: InputStream, stderr: Boolean, order: StreamOrder) = Thread {
    runCatching {
        InputStreamReader(stream).buffered().use { reader ->
            val buf = CharArray(1024)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                order.add(stderr, String(buf, 0, n))
            }
        }
    }
}.also { it.isDaemon = true; it.start() }
