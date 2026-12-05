package ai.grokbuild.phone.device

import org.json.JSONObject
import java.util.Base64

data class SnimekBytes(
    val exitCode: Int = -1,
    val stdout: ByteArray = byteArrayOf(),
    val stderr: String = "",
    val timedOut: Boolean = false,
)

data class SnimekRun(
    val ok: Boolean,
    val timedOut: Boolean,
    val binderUp: Boolean,
    val stderr: String,
    val png: ByteArray,
)

private val PNG_SIGNATURE = byteArrayOf(
    0x89.toByte(),
    0x50,
    0x4E,
    0x47,
    0x0D,
    0x0A,
    0x1A,
    0x0A,
)

fun snimekArgv(): Array<String> = arrayOf("/system/bin/screencap", "-p")

fun isPng(bytes: ByteArray): Boolean {
    if (bytes.size < PNG_SIGNATURE.size) return false
    return PNG_SIGNATURE.indices.all { bytes[it] == PNG_SIGNATURE[it] }
}

/**
 * One screenshot. [waitSeconds] is only the limit exam: sleep uses the same ceiling as the capture.
 * A missing binder and a timed-out sleep do not start screencap.
 */
fun runSnimek(
    binderUp: Boolean,
    limitSeconds: Int,
    waitSeconds: Int,
    exec: (Array<String>, Long) -> SnimekBytes,
): SnimekRun {
    if (!binderUp) {
        return SnimekRun(ok = false, timedOut = false, binderUp = false, stderr = "", png = byteArrayOf())
    }
    val limitMs = limitSeconds.coerceAtLeast(1) * 1000L
    if (waitSeconds > 0) {
        val sleep = exec(arrayOf("/system/bin/sleep", waitSeconds.toString()), limitMs)
        if (sleep.timedOut) {
            return SnimekRun(
                ok = false,
                timedOut = true,
                binderUp = true,
                stderr = sleep.stderr,
                png = byteArrayOf(),
            )
        }
    }
    val shot = exec(snimekArgv(), limitMs)
    if (shot.timedOut) {
        return SnimekRun(ok = false, timedOut = true, binderUp = true, stderr = shot.stderr, png = byteArrayOf())
    }
    val png = if (shot.exitCode == 0 && isPng(shot.stdout)) shot.stdout else byteArrayOf()
    return SnimekRun(
        ok = png.isNotEmpty(),
        timedOut = false,
        binderUp = true,
        stderr = shot.stderr,
        png = png,
    )
}

fun snimekWire(id: String, run: SnimekRun): JSONObject {
    val obj = JSONObject()
        .put("type", "device_result")
        .put("id", id)
        .put("ok", run.ok)
        .put("timedOut", run.timedOut)
        .put("binderUp", run.binderUp)
        .put("stderr", run.stderr)
    if (run.png.isNotEmpty()) {
        obj.put("png", Base64.getEncoder().encodeToString(run.png))
    }
    return obj
}
