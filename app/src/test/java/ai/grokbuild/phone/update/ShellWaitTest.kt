package ai.grokbuild.phone.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ShellWaitTest {
    @Test
    fun aFinishedCommandIsNotATimeout() {
        val proc = ProcessBuilder("cmd.exe", "/c", "exit", "0").start()
        val killed = AtomicBoolean(false)
        val code = ShizukuShell.awaitProcess(proc, 5_000, killed)
        assertEquals(0, code)
        assertFalse(killed.get())
    }

    @Test
    fun aCommandPastTheLimitReturnsWhileItIsStillRunning() {
        val proc = ProcessBuilder("cmd.exe", "/c", "ping", "-n", "20", "127.0.0.1").start()
        val killed = AtomicBoolean(false)
        val started = System.nanoTime()
        try {
            val code = ShizukuShell.awaitProcess(proc, 1_000, killed)
            val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            assertEquals(-1, code)
            assertTrue(killed.get())
            assertTrue("returned after ${elapsedMs}ms", elapsedMs < 4_000)
        } finally {
            proc.destroyForcibly()
            proc.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun aCommandPastTheLimitRunsTheStopHook() {
        val proc = ProcessBuilder("cmd.exe", "/c", "ping", "-n", "20", "127.0.0.1").start()
        val killed = AtomicBoolean(false)
        val hook = AtomicBoolean(false)
        try {
            val code = ShizukuShell.awaitProcess(proc, 1_000, killed) { hook.set(true) }
            assertEquals(-1, code)
            assertTrue(hook.get())
            assertTrue(killed.get())
        } finally {
            proc.destroyForcibly()
            proc.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun stopScriptKillsOnlyTheRecordedPidAndItsChildren() {
        val script = ShizukuShell.commandStopScript("/data/local/tmp/grokbuild-prikaz.pid")
        val guard = script.indexOf("''|0|1")
        val group = script.indexOf("kill -9 -- -\$pid")
        assertTrue(guard >= 0)
        assertTrue(group > guard)
        assertTrue(script.contains("kill -9 \$pid"))
    }
}
