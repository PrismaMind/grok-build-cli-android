package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ShellResult
import ai.grokbuild.phone.update.ShizukuShell
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PrikazTest {
    private val root = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "bridge/device-sentences.json").isFile }
    private val sentences = prikazSentences(
        JSONObject(File(root, "bridge/device-sentences.json").readText()).getJSONObject("prikaz"),
    )!!

    @Test
    fun exitZeroShowsTheCodeAndBothOutputs() {
        var started = false
        val seen = mutableListOf<List<String>>()
        val run = runPrikaz(
            sentences = sentences,
            text = "echo hi",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            onStart = { started = true },
            exec = { argv, timeoutMs, cwd ->
                assertEquals(60_000L, timeoutMs)
                assertEquals(PRIKAZ_CWD, cwd)
                seen += argv.toList()
                ShellResult(ok = true, exitCode = 0, stdout = "hi", stderr = "oops")
            },
        )
        assertTrue(started)
        assertTrue(run.ran)
        assertEquals(
            listOf(
                "/system/bin/setsid",
                "/system/bin/sh",
                "-c",
                "echo $$ >/data/local/tmp/grokbuild-prikaz.pid\necho hi",
            ),
            seen.single(),
        )
        assertFalse(seen.single().last().contains("kill -9 -- -"))
        assertEquals("${sentences.finished.replace("{code}", "0")}\nhi\noops", run.text)
        assertFalse(run.text.contains("Command did not run."))
        val wire = prikazWire("7", run)
        assertEquals("device_result", wire.getString("type"))
        assertEquals(run.text, wire.getString("text"))
        assertFalse(wire.has("status"))
        assertFalse(wire.has("messages"))
    }

    @Test
    fun emptyExitKeepsOnlyTheCodeSentence() {
        val result = ShizukuShell.failedShellResult(exit = 3, stdout = "", stderr = "", timedOut = false)
        val run = runPrikaz(
            sentences = sentences,
            text = "exit 3",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            exec = { _, _, _ -> result },
        )
        assertEquals(sentences.finished.replace("{code}", "3"), run.text)
        assertEquals("", run.stderr)
        assertFalse(run.text.contains(checkNotNull(result.message)))
        for (failed in listOf(ShizukuShell.shellUnavailable(), ShizukuShell.shellDidNotStart())) {
            val hidden = runPrikaz(
                sentences = sentences,
                text = "exit 3",
                limitSeconds = 60,
                limitLabel = "1 minuta",
                binderUp = true,
                exec = { _, _, _ -> failed },
            )
            assertFalse(hidden.text.contains(checkNotNull(failed.message)))
        }
    }

    @Test
    fun nonzeroCodeShowsThatCodeAndTheOutput() {
        val run = runPrikaz(
            sentences = sentences,
            text = "exit 3",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            exec = { _, _, _ -> ShellResult(ok = false, exitCode = 3, stdout = "out", stderr = "err") },
        )
        assertEquals(3, run.code)
        assertEquals("Command exited with code 3.\nout\nerr", run.text)
        assertTrue(run.text.contains("out"))
        assertTrue(run.text.contains("err"))
        assertFalse(run.text.contains("Command did not run."))
    }

    @Test
    fun limitKeepsTheTextAlreadyReadAndSaysTheCommandStopped() {
        var stopped = 0
        val run = runPrikaz(
            sentences = sentences,
            text = "echo partial; sleep 120",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            exec = { _, _, _ ->
                ShellResult(ok = false, exitCode = 137, stdout = "partial", stderr = "", timedOut = true)
            },
            stopGroup = { stopped += 1 },
        )
        val expected = "${sentences.timeout.replace("{limit}", "1 minute")}\npartial\n${sentences.stopped}"
        assertEquals(expected, run.text)
        assertTrue(run.timedOut)
        assertTrue(run.ran)
        assertEquals(1, stopped)
        val longer = runPrikaz(
            sentences = sentences,
            text = "sleep 120",
            limitSeconds = 90,
            limitLabel = "90 seconds",
            binderUp = true,
            exec = { _, timeoutMs, _ ->
                assertEquals(90_000L, timeoutMs)
                ShellResult(ok = false, exitCode = 137, stdout = "late", timedOut = true)
            },
        )
        assertTrue(longer.text.contains("90 seconds"))
        assertFalse(longer.text.contains("1 minute"))
        assertTrue(longer.text.contains("late"))
        assertTrue(longer.text.endsWith(sentences.stopped))
        assertTrue(longer.text.startsWith("Command timed out."))
        assertTrue(longer.text.contains("Try again with a longer timeout."))
    }

    @Test
    fun fourShapesDoNotRunAndReadingStillDoes() {
        val cases = listOf(
            "pm install ai.grokbuild.phone" to sentences.lockGrokInstall,
            "pm install -r moe.shizuku.privileged.api" to sentences.lockShizukuInstall,
            "cmd package install ai.grokbuild.phone" to sentences.lockGrokInstall,
            "pm uninstall ai.grokbuild.phone" to sentences.lockUninstall,
            "cmd package uninstall --user 0 moe.shizuku.privileged.api" to sentences.lockUninstall,
            "pm uninstall moe.shizuku.privileged.api" to sentences.lockUninstall,
        )
        for ((command, expected) in cases) {
            var calls = 0
            var started = false
            val run = runPrikaz(
                sentences = sentences,
                text = command,
                limitSeconds = 60,
                limitLabel = "1 minuta",
                binderUp = true,
                onStart = { started = true },
                exec = { _, _, _ ->
                    calls += 1
                    ShellResult(ok = true, exitCode = 0)
                },
            )
            assertEquals(command, 0, calls)
            assertFalse(started)
            assertFalse(run.ran)
            assertEquals(expected, run.text)
            val wire = prikazWire("1", run)
            assertEquals(expected, wire.getString("text"))
            assertFalse(wire.has("status"))
        }
        var started = false
        val read = runPrikaz(
            sentences = sentences,
            text = "pm path ai.grokbuild.phone",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            onStart = { started = true },
            exec = { argv, _, cwd ->
                assertEquals(PRIKAZ_CWD, cwd)
                assertEquals(commandArgv("pm path ai.grokbuild.phone").toList(), argv.toList())
                ShellResult(ok = true, exitCode = 0, stdout = "package:/system")
            },
        )
        assertTrue(started)
        assertTrue(read.ran)
        assertNull(commandLock("echo pm install ai.grokbuild.phone"))
        assertTrue(read.text.contains(sentences.finished.replace("{code}", "0")))
        assertTrue(read.text.contains("package:/system"))
    }

    @Test
    fun missingBinderDoesNotRunAndDoesNotMentionWirelessDebugging() {
        var calls = 0
        val run = runPrikaz(
            sentences = sentences,
            text = "echo hi",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = false,
            exec = { _, _, _ ->
                calls += 1
                ShellResult(ok = true, stdout = "hi")
            },
        )
        assertEquals(0, calls)
        assertFalse(run.ran)
        assertFalse(run.binderUp)
        assertEquals(sentences.noShizuku, run.text)
        assertFalse(run.text.contains("adb", ignoreCase = true))
        assertFalse(run.text.contains("wireless", ignoreCase = true))
        assertFalse(run.text.contains("debugging", ignoreCase = true))
    }

    @Test
    fun orderedBodyIsWhatTheAgentReads() {
        val run = runPrikaz(
            sentences = sentences,
            text = "echo out",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            exec = { _, _, _ ->
                ShellResult(
                    ok = true,
                    exitCode = 0,
                    stdout = "out\nout",
                    stderr = "err",
                    ordered = "out\nerr\nout",
                )
            },
        )
        assertEquals("Command exited with code 0.\nout\nerr\nout", run.text)
    }

    @Test
    fun emptyCommandDoesNotStart() {
        var calls = 0
        var started = false
        val run = runPrikaz(
            sentences = sentences,
            text = "  ",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            onStart = { started = true },
            exec = { _, _, _ ->
                calls += 1
                ShellResult(ok = true)
            },
        )
        assertEquals(0, calls)
        assertFalse(started)
        assertEquals(sentences.empty, run.text)
    }

    @Test
    fun relativeWriteStartsInTheSharedTempDir() {
        val write = commandLaunch("echo REL-BODY > grok-rel.txt")
        val read = commandLaunch("cat grok-rel.txt")
        assertEquals(PRIKAZ_CWD, write.second)
        assertEquals("/data/local/tmp", write.second)
        assertEquals(read.second, write.second)
        assertTrue(write.first.last().contains("echo REL-BODY > grok-rel.txt"))
        assertTrue(read.first.last().contains("cat grok-rel.txt"))
        var cwd = ""
        runPrikaz(
            sentences = sentences,
            text = "echo REL-BODY > grok-rel.txt",
            limitSeconds = 20,
            limitLabel = "20 sekund",
            binderUp = true,
            exec = { _, _, dir ->
                cwd = dir
                ShellResult(ok = true, exitCode = 0, stdout = "REL-BODY")
            },
        )
        assertEquals(PRIKAZ_CWD, cwd)
    }
}
