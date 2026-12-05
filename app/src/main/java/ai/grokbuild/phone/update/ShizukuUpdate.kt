package ai.grokbuild.phone.update

import java.io.File
import java.security.MessageDigest
import java.util.Locale

/** Local install of the phone APK through a Shizuku shell, without wireless debugging. */
object ShizukuUpdate {
    const val REMOTE_APK = "/data/local/tmp/grok-build-phone-update.apk"
    const val REMOTE_LOG = "/data/local/tmp/grok-build-phone-update.log"
    const val ACTIVITY = "ai.grokbuild.phone/.MainActivity"

    fun copyArgv(): Array<String> = arrayOf("sh", "-c", "cat > $REMOTE_APK")

    fun sizeArgv(): Array<String> = arrayOf("sh", "-c", "wc -c < $REMOTE_APK")

    /**
     * The outer shell exits at once. `setsid` keeps `pm install` alive after this
     * process is replaced, and the same shell starts the new app.
     */
    fun installCommand(): String =
        "setsid sh -c 'pm install -r $REMOTE_APK > $REMOTE_LOG 2>&1; " +
            "echo EXIT:\$? >> $REMOTE_LOG; " +
            "if grep -q Success $REMOTE_LOG; then am start -n $ACTIVITY; rm -f $REMOTE_APK; fi' " +
            "</dev/null >/dev/null 2>&1 &"

    fun installArgv(): Array<String> = arrayOf("sh", "-c", installCommand())

    fun logArgv(): Array<String> = arrayOf("sh", "-c", "cat $REMOTE_LOG 2>/dev/null || true")

    /** Whole megabytes and kilobytes. */
    fun formatByteSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 0.1) return String.format(Locale.US, "%.1f MB", mb)
        val kb = bytes / 1024.0
        if (kb >= 1.0) return String.format(Locale.US, "%.0f KB", kb)
        return "$bytes B"
    }

    /**
     * Read against the file size, plus average speed once the clock has moved.
     * A short sample stays as size only, so the first packets do not show a spike.
     */
    fun downloadDetail(read: Long, total: Long, elapsedMs: Long): String {
        val have = read.coerceAtLeast(0L)
        val all = total.coerceAtLeast(0L)
        val size = when {
            all > 0L && have > 0L -> "${formatByteSize(have)} / ${formatByteSize(all)}"
            all > 0L -> formatByteSize(all)
            have > 0L -> formatByteSize(have)
            else -> return ""
        }
        if (have <= 0L || elapsedMs < 400L) return size
        val perSec = (have * 1000.0 / elapsedMs.toDouble()).toLong()
        val rate = formatByteSize(perSec)
        if (rate.isEmpty()) return size
        return "$size · $rate/s"
    }

    /** Download fills 0.12..0.70. Later steps stay ahead of that. */
    fun downloadFraction(read: Long, total: Long): Float {
        if (total <= 0L || read <= 0L) return 0.12f
        val ratio = (read.toDouble() / total.toDouble()).coerceIn(0.0, 1.0)
        return (0.12 + 0.58 * ratio).toFloat()
    }

    fun parseByteCount(text: String): Long? =
        Regex("""\d+""").find(text.trim())?.value?.toLongOrNull()

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sameDigest(actual: String, expected: String): Boolean {
        val want = expected.trim()
        if (want.isEmpty()) return true
        return actual.equals(want, ignoreCase = true)
    }

    sealed class InstallOutcome {
        data object Pending : InstallOutcome()
        data object Success : InstallOutcome()
        data class Failure(val text: String) : InstallOutcome()
    }

    fun installOutcome(log: String): InstallOutcome {
        if (log.contains("Success")) return InstallOutcome.Success
        val failure = log.lineSequence().map { it.trim() }.firstOrNull {
            it.startsWith("Failure [") || it.startsWith("Error:")
        }
        if (failure != null) return InstallOutcome.Failure(failure.take(300))
        val exit = Regex("""EXIT:(-?\d+)""").find(log)?.groupValues?.get(1)?.toIntOrNull()
        if (exit != null && exit != 0) {
            return InstallOutcome.Failure("install exited with code $exit")
        }
        if (exit == 0) return InstallOutcome.Failure("install did not succeed")
        return InstallOutcome.Pending
    }
}
