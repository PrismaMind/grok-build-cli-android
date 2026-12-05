package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ShellResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class SkriptTest {
    private val root = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "bridge/device-sentences.json").isFile }
    private val raw = JSONObject(File(root, "bridge/device-sentences.json").readText())
    private val sentences = skriptSentences(raw.getJSONObject("skript").apply {
        val locks = raw.getJSONObject("prikaz")
        put("lockGrokInstall", locks.getString("lockGrokInstall"))
        put("lockShizukuInstall", locks.getString("lockShizukuInstall"))
        put("lockUninstall", locks.getString("lockUninstall"))
    })!!

    private fun stage(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "grok-skript-${System.nanoTime()}")
        dir.mkdirs()
        return File(dir, "stage.sh")
    }

    @Test
    fun fileRunsThenThePhoneCopyIsRemoved() {
        val stage = stage()
        val seen = mutableListOf<List<String>>()
        var started = false
        val run = runSkript(
            sentences = sentences,
            text = "echo UNIQUE-SCRIPT-BODY",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            onStart = { started = true },
            stage = stage,
            exec = { argv, timeoutMs, stdin, cwd ->
                seen += argv.toList()
                if (stdin != null) {
                    assertEquals("echo UNIQUE-SCRIPT-BODY", stdin.readText())
                    assertFalse(stdin.readText().contains(STRICT_PREFIX))
                    ShellResult(ok = true, exitCode = 0)
                } else if (argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "echo UNIQUE-SCRIPT-BODY"))) {
                    assertTrue(timeoutMs in 1L..60_000L)
                    assertEquals(scriptWorkDir("1"), cwd)
                    ShellResult(ok = true, exitCode = 0, stdout = "ok", stderr = "e", ordered = "ok\ne")
                } else {
                    assertEquals(scriptRemoveArgv(workDir = scriptWorkDir("1")).toList(), argv.toList())
                    assertEquals(2_000L, timeoutMs)
                    assertFalse(argv.joinToString(" ").contains("/data/local/tmp/keep.txt"))
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertTrue(started)
        assertTrue(run.ran)
        assertEquals(3, seen.size)
        assertEquals("${sentences.finished.replace("{code}", "0")}\nok\ne", run.text)
        assertFalse(run.text.contains("Script did not run."))
        assertFalse(stage.exists())
        val wire = skriptWire("9", run)
        assertEquals("device_result", wire.getString("type"))
        assertEquals(0, wire.getInt("code"))
        assertFalse(wire.has("status"))
    }

    @Test
    fun otherCodeShowsThatCode() {
        val run = runSkript(
            sentences = sentences,
            text = "exit 4",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            exec = { argv, _, _, _ ->
                if (argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "exit 4"))) {
                    ShellResult(ok = false, exitCode = 4, stdout = "bad", stderr = "")
                } else {
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertEquals(4, run.code)
        assertEquals("Script exited with code 4.\nbad", run.text)
        assertFalse(run.text.contains("Script did not run."))
    }

    @Test
    fun limitDeletesTheScriptAndKeepsTheTextAlreadyRead() {
        var stopped = 0
        val seen = mutableListOf<String>()
        val run = runSkript(
            sentences = sentences,
            text = "echo partial",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            stopGroup = { stopped += 1 },
            exec = { argv, _, _, _ ->
                seen += argv[2]
                if (argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "echo partial"))) {
                    ShellResult(ok = false, exitCode = 137, stdout = "partial", stderr = "", timedOut = true)
                } else {
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        val expected = "${sentences.timeout.replace("{limit}", "1 minute")}\npartial\n${sentences.stopped}"
        assertEquals(expected, run.text)
        assertTrue(run.timedOut)
        assertEquals(1, stopped)
        assertEquals(scriptRemoveArgv(workDir = scriptWorkDir("1"))[2], seen.last())
        val longer = runSkript(
            sentences = sentences,
            text = "sleep 120",
            limitSeconds = 90,
            limitLabel = "90 seconds",
            binderUp = true,
            stage = stage(),
            exec = { argv, timeoutMs, _, _ ->
                if (argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "sleep 120"))) {
                    assertTrue(timeoutMs <= 90_000L)
                    ShellResult(ok = false, exitCode = 137, stdout = "late", timedOut = true)
                } else {
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertTrue(longer.text.contains("90 seconds"))
        assertFalse(longer.text.contains("1 minute"))
        assertTrue(longer.text.contains("late"))
        assertTrue(longer.text.endsWith(sentences.stopped))
    }

    @Test
    fun emptyLockAndMissingBinderDoNotWrite() {
        var calls = 0
        val exec = { _: Array<String>, _: Long, _: File?, _: String? ->
            calls += 1
            ShellResult(ok = true, exitCode = 0)
        }
        val empty = runSkript(
            sentences = sentences,
            text = "  ",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            exec = exec,
        )
        assertEquals(sentences.empty, empty.text)
        assertFalse(empty.ran)
        val locked = runSkript(
            sentences = sentences,
            text = "pm install ai.grokbuild.phone",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            exec = exec,
        )
        assertEquals(sentences.lockGrokInstall, locked.text)
        assertEquals("grok-install", locked.locked)
        assertFalse(locked.ran)
        val binder = runSkript(
            sentences = sentences,
            text = "echo hi",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = false,
            stage = stage(),
            exec = exec,
        )
        assertEquals(sentences.noShizuku, binder.text)
        assertFalse(binder.text.contains("adb", ignoreCase = true))
        assertFalse(binder.text.contains("wireless", ignoreCase = true))
        assertFalse(binder.text.contains("debugging", ignoreCase = true))
        assertEquals(0, calls)
    }

    @Test
    fun aFailedWriteStillRemovesThePhoneFile() {
        val seen = mutableListOf<String>()
        val run = runSkript(
            sentences = sentences,
            text = "echo hi",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            exec = { argv, _, stdin, _ ->
                seen += argv[2]
                if (stdin != null) {
                    ShellResult(ok = false, exitCode = 2, stdout = "", stderr = "read-only")
                } else {
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertEquals("Script exited with code 2.\nread-only", run.text)
        assertFalse(seen.any { it.contains("sh $SCRIPT_PHONE_PATH") })
        assertEquals(scriptRemoveArgv(workDir = scriptWorkDir("1"))[2], seen.last())
    }

    @Test
    fun strictPrefixesTheWrittenScriptAndTheDefaultDoesNot() {
        var strictBody = ""
        var plainBody = ""
        runSkript(
            sentences = sentences,
            text = "echo after-strict",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            strict = true,
            stage = stage(),
            exec = { argv, _, stdin, _ ->
                if (stdin != null) strictBody = stdin.readText()
                if (argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "$STRICT_PREFIX${"echo after-strict"}"))) {
                    ShellResult(ok = true, exitCode = 0, stdout = "after-strict")
                } else {
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        runSkript(
            sentences = sentences,
            text = "echo plain",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            exec = { argv, _, stdin, _ ->
                if (stdin != null) plainBody = stdin.readText()
                ShellResult(ok = true, exitCode = 0)
            },
        )
        assertEquals("$STRICT_PREFIX${"echo after-strict"}", strictBody)
        assertFalse(plainBody.contains("set -euo pipefail"))
        assertEquals("echo plain", plainBody)
    }

    @Test
    fun orderedBodyBeatsStdoutThenStderr() {
        val run = runSkript(
            sentences = sentences,
            text = "echo out",
            limitSeconds = 60,
            limitLabel = "1 minute",
            binderUp = true,
            stage = stage(),
            exec = { argv, _, _, _ ->
                if (argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "echo out"))) {
                    ShellResult(
                        ok = true,
                        exitCode = 0,
                        stdout = "out\nout",
                        stderr = "err",
                        ordered = "out\nerr\nout",
                    )
                } else {
                    ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertEquals("Script exited with code 0.\nout\nerr\nout", run.text)
    }

    @Test
    fun cleanupLogIsWhatTheAgentReadsAfterATimeout() {
        val log = byteRecord(1, "before-limit\n") + byteRecord(2, "err\n")
        val encoded = Base64.getEncoder().encodeToString(log)
        val run = runSkript(
            sentences = sentences,
            text = "echo before-limit",
            limitSeconds = 4,
            limitLabel = "4 sekundy",
            binderUp = true,
            stage = stage(),
            exec = { argv, _, _, _ ->
                when {
                    argv.contentEquals(scriptRunArgv(scriptWorkDir("1"), body = "echo before-limit")) ->
                        ShellResult(ok = false, exitCode = 137, stdout = "", stderr = "", timedOut = true)
                    argv.contentEquals(scriptRemoveArgv(workDir = scriptWorkDir("1"))) ->
                        ShellResult(ok = true, exitCode = 0, stdout = encoded)
                    else -> ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        val head = sentences.timeout.replace("{limit}", "4 sekundy")
        assertTrue(run.text.startsWith(head))
        assertTrue(run.text.contains("before-limit\nerr"))
        assertTrue(run.text.endsWith(sentences.stopped))
        assertFalse(run.text.contains("/data/local/tmp/keep"))
    }

    private fun byteRecord(stream: Int, text: String): ByteArray {
        val body = text.toByteArray(Charsets.UTF_8)
        val out = ByteArray(5 + body.size)
        out[0] = stream.toByte()
        val len = body.size
        out[1] = (len and 0xff).toByte()
        out[2] = ((len shr 8) and 0xff).toByte()
        out[3] = ((len shr 16) and 0xff).toByte()
        out[4] = ((len shr 24) and 0xff).toByte()
        body.copyInto(out, 5)
        return out
    }
}
