package ai.grokbuild.phone.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class SnimekTest {
    private val signature = byteArrayOf(
        0x89.toByte(),
        0x50,
        0x4E,
        0x47,
        0x0D,
        0x0A,
        0x1A,
        0x0A,
    )

    @Test
    fun signatureIsPngAndTextIsNot() {
        assertTrue(isPng(signature))
        assertFalse(isPng(byteArrayOf()))
        assertFalse(isPng("status 1".encodeToByteArray()))
    }

    @Test
    fun successReturnsTheCapturedBytes() {
        val png = signature + byteArrayOf(0xFF.toByte())
        val seen = mutableListOf<List<String>>()
        val run = runSnimek(binderUp = true, limitSeconds = 30, waitSeconds = 0) { argv, _ ->
            seen += argv.toList()
            SnimekBytes(exitCode = 0, stdout = png, stderr = "")
        }
        assertEquals(listOf("/system/bin/screencap", "-p"), seen.single())
        assertEquals(snimekArgv().toList(), seen.single())
        assertTrue(run.ok)
        assertTrue(run.png.contentEquals(png))
    }

    @Test
    fun timeoutDropsAPartialPng() {
        val piece = signature + byteArrayOf(0x01)
        val run = runSnimek(binderUp = true, limitSeconds = 30, waitSeconds = 0) { _, _ ->
            SnimekBytes(exitCode = -1, stdout = piece, stderr = "cut", timedOut = true)
        }
        assertFalse(run.ok)
        assertTrue(run.timedOut)
        assertEquals(0, run.png.size)
    }

    @Test
    fun missingBinderDoesNotStartAProcess() {
        var called = false
        val run = runSnimek(binderUp = false, limitSeconds = 30, waitSeconds = 0) { _, _ ->
            called = true
            SnimekBytes(exitCode = 0, stdout = signature)
        }
        assertFalse(called)
        assertFalse(run.binderUp)
        assertFalse(run.ok)
    }

    @Test
    fun waitPastTheLimitDoesNotCapture() {
        val seen = mutableListOf<List<String>>()
        var timeoutMs = 0L
        val run = runSnimek(binderUp = true, limitSeconds = 30, waitSeconds = 35) { argv, timeout ->
            seen += argv.toList()
            timeoutMs = timeout
            SnimekBytes(timedOut = true, stderr = "")
        }
        assertEquals(listOf("/system/bin/sleep", "35"), seen.single())
        assertEquals(30_000L, timeoutMs)
        assertTrue(run.timedOut)
        assertEquals(0, run.png.size)
        assertFalse(seen.any { it.first() == "/system/bin/screencap" })
    }

    @Test
    fun finishedWaitStillCaptures() {
        val png = signature + byteArrayOf(0xFF.toByte())
        val seen = mutableListOf<List<String>>()
        val run = runSnimek(binderUp = true, limitSeconds = 30, waitSeconds = 2) { argv, timeout ->
            seen += argv.toList()
            assertEquals(30_000L, timeout)
            if (argv[0].endsWith("sleep")) SnimekBytes(exitCode = 0) else SnimekBytes(exitCode = 0, stdout = png)
        }
        assertEquals(
            listOf(listOf("/system/bin/sleep", "2"), listOf("/system/bin/screencap", "-p")),
            seen,
        )
        assertTrue(run.ok)
        assertTrue(run.png.contentEquals(png))
    }

    @Test
    fun failureKeepsThePhoneSentence() {
        val png = signature + byteArrayOf(0xFF.toByte())
        val run = runSnimek(binderUp = true, limitSeconds = 30, waitSeconds = 0) { _, _ ->
            SnimekBytes(exitCode = 1, stdout = png, stderr = "status 1")
        }
        assertFalse(run.ok)
        assertEquals("status 1", run.stderr)
        assertEquals(0, run.png.size)
    }

    @Test
    fun wireCarriesPngOnlyWhenTheBytesExist() {
        val png = signature + byteArrayOf(0xFF.toByte())
        val ok = snimekWire("7", SnimekRun(ok = true, timedOut = false, binderUp = true, stderr = "", png = png))
        assertEquals(Base64.getEncoder().encodeToString(png), ok.getString("png"))
        assertTrue(ok.getBoolean("ok"))
        val limit = snimekWire(
            "7",
            SnimekRun(ok = false, timedOut = true, binderUp = true, stderr = "", png = byteArrayOf()),
        )
        assertFalse(limit.has("png"))
        assertTrue(limit.getBoolean("timedOut"))
    }
}
