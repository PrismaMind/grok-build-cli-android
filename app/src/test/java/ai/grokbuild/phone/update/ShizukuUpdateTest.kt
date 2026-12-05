package ai.grokbuild.phone.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShizukuUpdateTest {
    @Test
    fun installDetachesAndUsesTheShellPath() {
        val cmd = ShizukuUpdate.installCommand()
        assertTrue(cmd.startsWith("setsid "))
        assertTrue(cmd.contains("pm install -r ${ShizukuUpdate.REMOTE_APK}"))
        assertTrue(cmd.contains("echo EXIT:\$?"))
        assertTrue(cmd.contains("am start -n ${ShizukuUpdate.ACTIVITY}"))
        assertTrue(cmd.trimEnd().endsWith("&"))
        assertFalse(cmd.contains("/sdcard"))
        assertFalse(cmd.contains("adb"))
        assertEquals("sh", ShizukuUpdate.copyArgv()[0])
        assertEquals("cat > ${ShizukuUpdate.REMOTE_APK}", ShizukuUpdate.copyArgv()[2])
        println("assert pass shizuku install detaches onto /data/local/tmp")
    }

    @Test
    fun logDecidesSuccessFailureOrStillRunning() {
        assertTrue(ShizukuUpdate.installOutcome("") is ShizukuUpdate.InstallOutcome.Pending)
        assertTrue(ShizukuUpdate.installOutcome("Success") is ShizukuUpdate.InstallOutcome.Success)
        val failed = ShizukuUpdate.installOutcome("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]\nEXIT:1")
        assertEquals(
            "Failure [INSTALL_FAILED_VERSION_DOWNGRADE]",
            (failed as ShizukuUpdate.InstallOutcome.Failure).text,
        )
        val code = ShizukuUpdate.installOutcome("EXIT:137")
        assertTrue((code as ShizukuUpdate.InstallOutcome.Failure).text.contains("137"))
        assertEquals(20L, ShizukuUpdate.parseByteCount("20\n"))
        assertEquals(null, ShizukuUpdate.parseByteCount("nope"))
        println("assert pass install log outcome")
    }

    @Test
    fun downloadMovesForwardAndDigestMustMatch() {
        assertEquals(0.12f, ShizukuUpdate.downloadFraction(0, 100), 0.001f)
        val mid = ShizukuUpdate.downloadFraction(50, 100)
        assertTrue(mid > 0.12f && mid < 0.70f)
        assertEquals(0.70f, ShizukuUpdate.downloadFraction(100, 100), 0.001f)
        val file = File.createTempFile("grok-update", ".apk")
        file.writeText("apk")
        try {
            val hex = ShizukuUpdate.sha256Hex(file)
            assertEquals(64, hex.length)
            assertTrue(ShizukuUpdate.sameDigest(hex, hex.uppercase()))
            assertFalse(ShizukuUpdate.sameDigest(hex, "00"))
            assertTrue(ShizukuUpdate.sameDigest(hex, ""))
        } finally {
            file.delete()
        }
        println("assert pass download fraction and digest")
    }

    @Test
    fun downloadLineShowsSizeAndAverageSpeed() {
        assertEquals("18.8 MB", ShizukuUpdate.formatByteSize(19_747_491))
        assertEquals("18.8 MB", ShizukuUpdate.downloadDetail(0, 19_747_491, 0))
        assertEquals(
            "1.0 MB / 2.0 MB",
            ShizukuUpdate.downloadDetail(1024L * 1024L, 2L * 1024L * 1024L, 100),
        )
        assertEquals(
            "1.0 MB / 2.0 MB · 1.0 MB/s",
            ShizukuUpdate.downloadDetail(1024L * 1024L, 2L * 1024L * 1024L, 1000),
        )
        assertEquals("0.5 MB/s", ShizukuUpdate.downloadDetail(512L * 1024L, 0, 1000).substringAfter(" · "))
        assertEquals("50 KB/s", ShizukuUpdate.downloadDetail(50L * 1024L, 0, 1000).substringAfter(" · "))
        assertEquals("", ShizukuUpdate.downloadDetail(0, 0, 5000))
    }
}
