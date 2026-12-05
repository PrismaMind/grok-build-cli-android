package ai.grokbuild.phone.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstalaceTest {
    @Test
    fun sourceHasNoSentencesAndNoAapt() {
        val source = javaClass.classLoader!!
            .getResourceAsStream("ai/grokbuild/phone/device/Instalace.kt")
        val text = source?.readBytes()?.toString(Charsets.UTF_8)
        if (text != null) {
            assertFalse(text.contains("Aplikace je"))
            assertFalse(text.contains("aapt"))
        }
        val fromTree = java.io.File("src/main/java/ai/grokbuild/phone/device/Instalace.kt")
        val body = if (fromTree.isFile) fromTree.readText() else instalaceSource()
        assertFalse(body.contains("Aplikace je"))
        assertFalse(body.contains("aapt"))
        assertFalse(body.contains("setsid"))
    }

    @Test
    fun byteBudgetAndPackageMatch() {
        assertEquals(300, byteReadSeconds(600, capAtFiveMinutes = true))
        assertEquals(600, byteReadSeconds(600, capAtFiveMinutes = false))
        assertEquals(1, byteReadSeconds(0, capAtFiveMinutes = false))
        assertEquals(0L, pmBudgetMs(10_000L, 5_000L))
        assertFalse(shouldStartPm(0L))
        assertFalse(shouldStartPm(pmBudgetMs(10_000L, 5_000L)))
        assertTrue(shouldStartPm(pmBudgetMs(10_000L, 4_000L)))
        assertTrue(openMatched("ai.grokbuild.fixture", "Zkušební", "ai.grokbuild.fixture"))
        assertFalse(openMatched("ai.grokbuild.fixture", "ai.grokbuild.fixture", "ai.grokbuild.fixture"))
        assertFalse(openMatched("ai.grokbuild.fixture", "", "ai.grokbuild.fixture"))
        assertFalse(openMatched("com.android.settings", "Nastavení", "ai.grokbuild.fixture"))
        assertEquals("/data/local/tmp/grokbuild-phone-agent-4.apk", stagingPath("4"))
        assertFalse(installArgv(stagingPath("4")).joinToString(" ").contains("setsid"))
        assertTrue(installArgv(stagingPath("4")).joinToString(" ").contains("pm install -r"))
        assertTrue(openArgv("ai.grokbuild.fixture").joinToString(" ").contains("android.intent.category.LAUNCHER"))
        assertEquals(
            "ai.grokbuild.fixture/.MainActivity",
            launcherComponent("priority=0\nai.grokbuild.fixture/.MainActivity\n"),
        )
        assertEquals(null, launcherComponent("no activity"))
    }

    @Test
    fun sleepDoesNotDownloadAndTimeoutDeletesInsteadOfInstalling() {
        val io = RecordingIo(sleepTimedOut = true)
        val run = runInstalace(sample(waitSeconds = 305), io, startedAtNs = 0L, nowNs = { 0L })
        assertTrue(run.timedOut)
        assertTrue(io.downloads.isEmpty())
        assertEquals(listOf(installDeleteArgv(stagingPath("1")).toList()), io.execs.map { it.toList() })
    }

    @Test
    fun fiveSecondsLeftDoesNotStartPm() {
        var reads = 0
        val io = RecordingIo(bytes = byteArrayOf(1, 2))
        val run = runInstalace(
            sample(),
            io,
            startedAtNs = 0L,
            nowNs = {
                reads += 1
                if (reads <= 2) 0L else 6_000_000_000L
            },
        )
        assertTrue(run.timedOut)
        assertEquals(1, io.downloads.size)
        assertTrue(io.execs.none { it.joinToString(" ").contains("pm install") })
        assertEquals(installDeleteArgv(stagingPath("1")).toList(), io.execs.last().toList())
    }

    @Test
    fun aDownBinderDoesNotCallPm() {
        val io = RecordingIo()
        val run = runInstalace(sample(binderUp = false), io)
        assertFalse(run.binderUp)
        assertTrue(io.execs.isEmpty())
        assertTrue(io.downloads.isEmpty())
    }

    private fun sample(
        binderUp: Boolean = true,
        waitSeconds: Int = 0,
        otevrit: Boolean = false,
    ) = InstalaceRequest(
        id = "1",
        binderUp = binderUp,
        limitSeconds = 10,
        waitSeconds = waitSeconds,
        packageId = "ai.grokbuild.fixture",
        otevrit = otevrit,
    )

    private fun instalaceSource(): String {
        val candidates = listOf(
            java.io.File("app/src/main/java/ai/grokbuild/phone/device/Instalace.kt"),
            java.io.File("src/main/java/ai/grokbuild/phone/device/Instalace.kt"),
        )
        return candidates.firstOrNull { it.isFile }?.readText() ?: error("Instalace.kt missing")
    }
}

private class RecordingIo(
    private val sleepTimedOut: Boolean = false,
    private val bytes: ByteArray? = null,
) : InstalaceIo {
    val downloads = mutableListOf<Long>()
    val execs = mutableListOf<Array<String>>()

    override fun sleep(seconds: Int, limitMs: Long): Boolean = sleepTimedOut

    override fun download(timeoutMs: Long): InstalaceFetch {
        downloads += timeoutMs
        return InstalaceFetch(bytes = bytes)
    }

    override fun write(path: String, bytes: ByteArray, timeoutMs: Long): InstalaceCommand =
        InstalaceCommand(ok = true, exitCode = 0)

    override fun exec(argv: Array<String>, timeoutMs: Long): InstalaceCommand {
        execs += argv
        val text = argv.joinToString(" ")
        val stdout = if (text.contains("pm path")) "package:/data/app/fixture.apk" else ""
        return InstalaceCommand(ok = true, exitCode = 0, stdout = stdout)
    }

    override fun label(packageName: String): String? = "Zkušební"
}
