package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ShellResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StavTest {
    private val root = generateSequence(File(checkNotNull(System.getProperty("user.dir")))) { it.parentFile }
        .first { File(it, "bridge/device-sentences.json").isFile }
    private val sentences = stavSentences(
        JSONObject(File(root, "bridge/device-sentences.json").readText()).getJSONObject("stav"),
    )!!
    private val sample = """
        mCurrentFocus=Window{aaa u0 com.android.systemui/.shade.NotificationShade}
        topResumedActivity=ActivityRecord{abc123 u0 com.google.android.apps.maps/.MapsActivity t12}
        application-label:'Maps'
        application-label-cs:'Mapy'
    """.trimIndent()

    @Test
    fun dumpsysNamesTheForegroundAppWithScreenControlOff() {
        val text = stavReply(
            sentences,
            binderUp = true,
            dumpsys = sample,
            timedOut = false,
            limitLabel = "15 sekund",
        )
        assertEquals(
            sentences.controlOff
                .replace("{name}", "Mapy")
                .replace("{package}", "com.google.android.apps.maps"),
            text,
        )
        assertTrue(text.contains("Screen control is off."))
        assertTrue(text.contains("Enable screen control before interacting with the screen."))
        assertFalse(text.contains("Screen control is on."))
    }

    @Test
    fun dumpsysWithoutApplicationLabelUsesApplicationLabel() {
        val bare = """
            mCurrentFocus=Window{5b02857 u0 ai.grokbuild.phone/ai.grokbuild.phone.MainActivity}
        """.trimIndent()
        val titles = shippedTitles()
        val title = applicationLabel(titles, "ai.grokbuild.phone")
        val text = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = true,
            titles = titles,
            exec = { _, _ -> ShellResult(ok = true, stdout = bare) },
        )
        assertEquals(
            sentences.controlOff
                .replace("{name}", checkNotNull(title))
                .replace("{package}", "ai.grokbuild.phone"),
            text,
        )
        assertFalse(text.contains("phone (ai.grokbuild.phone)"))
    }

    private fun shippedTitles(): AppTitles {
        val xml = File(root, "app/src/main/res/values/strings.xml").readText()
        val title = checkNotNull(Regex("""<string name="app_name">([^<]*)</string>""").find(xml)).groupValues[1]
        return AppTitles { pkg -> if (pkg == "ai.grokbuild.phone") title else null }
    }

    @Test
    fun limitTextNamesTheLimitThatWasRunning() {
        val text = stavReply(
            sentences,
            binderUp = true,
            dumpsys = sample,
            timedOut = true,
            limitLabel = "15 sekund",
        )
        assertEquals(sentences.timeout.replace("{limit}", "15 sekund"), text)
        val longer = stavReply(
            sentences,
            binderUp = true,
            dumpsys = sample,
            timedOut = true,
            limitLabel = "45 sekund",
        )
        assertTrue(longer.contains("45 sekund"))
        assertFalse(longer.contains("15 sekund"))
        assertFalse(longer.contains("com.google.android.apps.maps"))
    }

    @Test
    fun missingBinderUsesTheShizukuSentence() {
        var calls = 0
        val text = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = false,
            exec = { _, _ ->
                calls += 1
                ShellResult(ok = false, stdout = sample)
            },
        )
        assertEquals(0, calls)
        assertEquals(sentences.noShizuku, text)
        assertEquals(
            stavReply(sentences, binderUp = false, dumpsys = sample, timedOut = false, limitLabel = "15 sekund"),
            text,
        )
        assertFalse(text.contains("adb", ignoreCase = true))
        assertFalse(text.contains("wireless", ignoreCase = true))
        assertFalse(text.contains("debugging", ignoreCase = true))
    }

    @Test
    fun runStavReadsTheShellDumpsysAndKeepsControlOff() {
        val seen = mutableListOf<List<String>>()
        val text = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = true,
            exec = { argv, timeoutMs ->
                assertTrue(timeoutMs in 1..15_000)
                seen += argv.toList()
                ShellResult(ok = true, exitCode = 0, stdout = sample)
            },
        )
        assertEquals(
            stavReply(sentences, binderUp = true, dumpsys = sample, timedOut = false, limitLabel = "15 sekund"),
            text,
        )
        assertEquals(listOf("dumpsys", "window"), seen[0])
        assertEquals(listOf("dumpsys", "package", "com.google.android.apps.maps"), seen[1])
        assertEquals(DEVICE_HOLD_MS, 15L * 60L * 1000L)
    }

    @Test
    fun aReadTreeTurnsScreenControlOnAndAFailedTreeDoesNot() {
        val on = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = true,
            exec = { _, _ -> ShellResult(ok = true, stdout = sample) },
            readControl = { true },
        )
        assertTrue(on.contains("Screen control is on."))
        assertTrue(on.contains("Mapy (com.google.android.apps.maps)"))
        assertFalse(on.contains("Screen control is off."))
        val off = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = true,
            exec = { _, _ -> ShellResult(ok = true, stdout = sample) },
            readControl = { false },
        )
        assertTrue(off.contains("Screen control is off."))
        assertFalse(off.contains("Status timed out"))
    }

    @Test
    fun aLockedScreenStopsBeforeTheTreeAndDoesNotAskForAPin() {
        var tree = 0
        val locked = """
            mDreamingLockscreen=true
            isStatusBarKeyguard=false
            topResumedActivity=ActivityRecord{abc123 u0 com.google.android.apps.maps/.MapsActivity t12}
        """.trimIndent()
        val text = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = true,
            exec = { _, _ -> ShellResult(ok = true, stdout = locked) },
            readControl = {
                tree += 1
                true
            },
        )
        assertEquals(0, tree)
        assertEquals(sentences.locked, text)
        assertFalse(text.contains("PIN"))
    }

    @Test
    fun timedOutShellStillHandsBackTextAndTheReplyIsTheLimitSentence() {
        val text = runStav(
            sentences = sentences,
            limitSeconds = 15,
            limitLabel = "15 sekund",
            binderUp = true,
            exec = { _, _ ->
                ShellResult(ok = false, stdout = sample, timedOut = true)
            },
        )
        assertEquals(sentences.timeout.replace("{limit}", "15 sekund"), text)
        assertFalse(text.contains("com.google.android.apps.maps"))
    }
}
