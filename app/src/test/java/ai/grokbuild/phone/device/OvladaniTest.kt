package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ShellResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OvladaniTest {
    @Before
    fun resetMemory() {
        ScreenControl.clear()
    }

    @Test
    fun defaultListingKeepsTextAndDropsTheEmptyPlace() {
        val nodes = parseNodes(fixtureXml())!!
        val lines = prvekLines(nodes, whole = false, width = 1080, height = 2400)
        assertEquals("obrazovka=0,0-1080,2400", lines.first())
        assertTrue(lines.any { it.contains("text=Uložit") && it.contains("klik=ano") && it.contains("pole=ne") })
        assertTrue(lines.any { it.contains("popis=Poznámka") && it.contains("pole=ano") })
        assertEquals(2, lines.count { it.contains("text=Hotovo") })
        assertTrue(lines.any { it.contains("text=Čeká") })
        assertFalse(lines.any { it.contains("id=ai.grokbuild.fixture:id/mimo") })
        assertFalse(lines.any { it.contains("id=ai.grokbuild.fixture:id/prazdny") })
        val whole = prvekLines(nodes, whole = true, width = 1080, height = 2400)
        assertTrue(whole.any { it.contains("id=ai.grokbuild.fixture:id/mimo") })
        assertTrue(whole.any { it.contains("id=ai.grokbuild.fixture:id/prazdny") })
        val save = lines.first { it.contains("text=Uložit") }
        assertTrue(save.matches(Regex("""\d+\. text=Uložit \| popis= \| id=ai.grokbuild.fixture:id/ulozit \| misto=\d+,\d+-\d+,\d+ \| klik=ano \| pole=ne""")))
        val hotovo = lines.filter { it.contains("text=Hotovo") }
        assertTrue(hotovo[0].substringAfter("id=") != hotovo[1].substringAfter("id="))
        assertTrue(hotovo[0].substringAfter("misto=") != hotovo[1].substringAfter("misto="))
    }

    @Test
    fun twoHotovoMatchesDoNotPickOneAndATokenHitsTheCenter() {
        val nodes = parseNodes(fixtureXml())!!
        val many = tapAim(nodes, false, "Hotovo", "", "", "", 1080, 2400)
        assertTrue(many is TapAim.Many)
        val one = tapAim(nodes, false, "Uložit", "", "", "", 1080, 2400)
        assertTrue(one is TapAim.One)
        val part = tapAim(nodes, false, "Ulož", "", "", "", 1080, 2400)
        assertTrue(part is TapAim.Partial)
        assertEquals("Uložit", (part as TapAim.Partial).whole)
        assertEquals(90, centerOf((one as TapAim.One).node).x)
        assertEquals(30, centerOf(one.node).y)
        val token = parsePlace("misto=40,10-140,50")
        assertEquals(Pt(90, 30), token)
        val off = tapAim(nodes, false, "", "", "", "99999,99999", 1080, 2400)
        assertTrue(off is TapAim.OffScreen)
        assertNull(parsePlace("vedle"))
        val bad = tapAim(nodes, false, "", "", "", "vedle", 1080, 2400)
        assertTrue(bad is TapAim.BadPlace)
    }

    @Test
    fun nowhereToTypeAndATextThatDidNotLand() {
        val nodes = parseNodes(fixtureXml())!!
        assertTrue(nodes.none { it.focused })
        assertTrue(writeAim(nodes, "") is WriteAim.Nowhere)
        val field = nodes.first { it.popis == "Poznámka" }
        assertTrue(writeAim(nodes, "Poznámka") is WriteAim.Field)
        assertFalse(textLanded(nodes, field, "Ahoj světe"))
        val landed = nodes.map { if (it.id == field.id) it.copy(text = "Ahoj světe") else it }
        assertTrue(textLanded(landed, field, "Ahoj světe"))
    }

    @Test
    fun keysGesturesShadeAndPackageLock() {
        assertEquals(4, keyCode("Zpět"))
        assertEquals(4, keyCode("Zpet"))
        assertEquals(3, keyCode("Domů"))
        assertEquals(3, keyCode("Domu"))
        assertEquals(187, keyCode("Přehled"))
        assertEquals(187, keyCode("Prehled"))
        assertEquals(66, keyCode("Enter"))
        assertNull(keyCode("Esc"))
        val up = directionSwipe("nahoru", 1080, 2400)!!
        assertTrue(up.first.y > up.second.y)
        assertInside(up.first, 1080, 2400)
        assertInside(up.second, 1080, 2400)
        val across = directionSwipe("doprava", 1080, 2400)!!
        assertInside(across.first, 1080, 2400)
        assertInside(across.second, 1080, 2400)
        assertNull(directionSwipe("bokem", 1080, 2400))
        assertTrue(notificationShade("mCurrentFocus=Window{a u0 NotificationShade}"))
        assertFalse(notificationShade("mCurrentFocus=Window{a u0 com.example/.Main}"))
        assertTrue(screenLocked("mDreamingLockscreen=true"))
        assertTrue(screenLocked("isStatusBarKeyguard=true"))
        assertFalse(screenLocked("mDreamingLockscreen=false"))
        val calls = mutableListOf<String>()
        val wrong = runOvladani(
            OvladaniRequest(akce = "klepnout", binderUp = true, limitSeconds = 30, text = "Uložit", onlyPackage = "com.other"),
            exec = { argv, _ ->
                calls += argv[0]
                ShellResult(ok = true, stdout = windowDump("com.google.android.apps.maps"))
            },
        )
        assertTrue(wrong.wrongApp)
        assertFalse(calls.contains("input"))
        assertFalse(calls.contains("uiautomator"))
    }

    @Test
    fun missingBinderAndADumpWithoutXmlDoNotTouchTheScreen() {
        var calls = 0
        val down = runOvladani(
            OvladaniRequest(akce = "prvky", binderUp = false, limitSeconds = 30),
            exec = { _, _ ->
                calls += 1
                ShellResult(ok = false)
            },
        )
        assertEquals(0, calls)
        assertFalse(down.binderUp)
        val argv = mutableListOf<String>()
        val unread = runOvladani(
            OvladaniRequest(akce = "klepnout", binderUp = true, limitSeconds = 30, text = "Uložit"),
            exec = { command, _ ->
                argv += command[0]
                when (command[0]) {
                    "dumpsys" -> ShellResult(ok = true, stdout = windowDump("ai.grokbuild.fixture"))
                    "uiautomator" -> ShellResult(ok = false, stdout = "ERROR")
                    else -> ShellResult(ok = true)
                }
            },
        )
        assertFalse(unread.xmlRead)
        assertFalse(argv.contains("input"))
        assertFalse(ScreenControl.on(System.currentTimeMillis()))
    }

    @Test
    fun theLimitExamDoesNotDumpOrTouch() {
        val argv = mutableListOf<String>()
        val result = runOvladani(
            OvladaniRequest(akce = "prvky", binderUp = true, limitSeconds = 30, waitSeconds = 35),
            exec = { command, _ ->
                argv += command[0]
                ShellResult(ok = command[0] != "sleep", timedOut = command[0] == "sleep" || command.last() == "35")
            },
        )
        assertTrue(result.timedOut)
        assertFalse(result.reason == "tap" || result.reason == "gesture")
        assertTrue(argv.contains("sleep") || argv.contains("/system/bin/sleep"))
        assertFalse(argv.contains("uiautomator"))
        assertFalse(argv.contains("input"))
        assertTrue(argv.contains("rm"))
    }

    @Test
    fun aFieldThatAlreadyHasOtherTextIsNotPasted() {
        val argv = mutableListOf<String>()
        val result = runOvladani(
            OvladaniRequest(akce = "psat", binderUp = true, limitSeconds = 30, text = "druhý", pole = "Poznámka"),
            exec = { command, _ ->
                argv += command[0]
                when (command[0]) {
                    "dumpsys" -> ShellResult(ok = true, stdout = windowDump("ai.grokbuild.fixture"))
                    "cat" -> ShellResult(ok = true, stdout = fixtureXml("po klepnutí"))
                    else -> ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertEquals("occupied", result.reason)
        assertEquals("po klepnutí", result.poleText)
        assertFalse(argv.contains("input"))
    }

    @Test
    fun replaceClearsTheFieldThenPastes() {
        val argv = mutableListOf<List<String>>()
        var cats = 0
        var pasted: String? = null
        val result = runOvladani(
            OvladaniRequest(
                akce = "psat",
                binderUp = true,
                limitSeconds = 30,
                text = "druhý",
                pole = "Poznámka",
                nahradit = true,
            ),
            exec = { command, _ ->
                argv += command.toList()
                when (command[0]) {
                    "dumpsys" -> ShellResult(ok = true, stdout = windowDump("ai.grokbuild.fixture"))
                    "cat" -> {
                        cats += 1
                        ShellResult(ok = true, stdout = fixtureXml(if (cats == 1) "po klepnutí" else "druhý"))
                    }
                    else -> ShellResult(ok = true, exitCode = 0)
                }
            },
            clip = { pasted = it },
        )
        assertEquals("typed", result.reason)
        assertEquals("druhý", result.poleText)
        assertEquals("druhý", pasted)
        assertTrue(argv.any { it == listOf("input", "keycombination", "113", "29") })
        assertTrue(argv.any { it == listOf("input", "keyevent", "279") })
    }

    @Test
    fun aFragmentWaitNamesTheWholeTextAndAClosedShadeDoesNotOpenTheTree() {
        val fragment = runOvladani(
            OvladaniRequest(akce = "cekat", binderUp = true, limitSeconds = 10, text = "světe"),
            exec = { command, _ ->
                when (command[0]) {
                    "dumpsys" -> ShellResult(ok = true, stdout = windowDump("ai.grokbuild.fixture"))
                    "cat" -> ShellResult(ok = true, stdout = fixtureXml("Ahoj světe"))
                    else -> ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertEquals("fragment", fragment.reason)
        assertEquals("Ahoj světe", fragment.poleText)
        val argv = mutableListOf<String>()
        val closed = runOvladani(
            OvladaniRequest(akce = "prvky", binderUp = true, limitSeconds = 30, shadeAllowed = true),
            exec = { command, _ ->
                argv += command[0]
                ShellResult(ok = true, stdout = windowDump("ai.grokbuild.fixture"))
            },
        )
        assertEquals("shadeClosed", closed.reason)
        assertFalse(argv.contains("uiautomator"))
        assertFalse(argv.contains("input"))
        val tap = runOvladani(
            OvladaniRequest(akce = "klepnout", binderUp = true, limitSeconds = 30, text = "Hotovo", prvekId = "ai.grokbuild.fixture:id/hotovo_a"),
            exec = { command, _ ->
                when (command[0]) {
                    "dumpsys" -> ShellResult(ok = true, stdout = windowDump("ai.grokbuild.fixture"))
                    "cat" -> ShellResult(ok = true, stdout = fixtureXml())
                    else -> ShellResult(ok = true, exitCode = 0)
                }
            },
        )
        assertEquals("tap", tap.reason)
        assertTrue(tap.unchanged)
    }

    @Test
    fun pastedTextUsesTheClipboardAndNotTheMissingClipboardCommand() {
        var pasted: String? = null
        val argv = mutableListOf<String>()
        val ok = insertText("Ahoj světe", clip = { pasted = it }) { command ->
            argv += command.toList()
            ShellResult(ok = true, exitCode = 0)
        }
        assertTrue(ok)
        assertEquals("Ahoj světe", pasted)
        assertEquals(listOf("input", "keyevent", "279"), argv)
        val fallback = mutableListOf<List<String>>()
        insertText("Ahoj světe", clip = null) { command ->
            fallback += command.toList()
            ShellResult(ok = true, exitCode = 0)
        }
        assertEquals(listOf(listOf("input", "text", "Ahoj%ssvěte")), fallback)
    }

    @Test
    fun aReadTreeIsRememberedForOneMinute() {
        ScreenControl.remember(true, 1_000L)
        assertTrue(ScreenControl.on(61_000L))
        assertFalse(ScreenControl.on(61_001L))
        ScreenControl.remember(false, 2_000L)
        assertFalse(ScreenControl.on(2_000L))
        assertEquals(60_000L, CONTROL_MEMORY_MS)
    }

    private fun assertInside(point: Pt, width: Int, height: Int) {
        assertTrue(point.x >= 96 && point.y >= 96)
        assertTrue(point.x <= width - 96 && point.y <= height - 96)
    }

    private fun windowDump(pkg: String) = """
        mCurrentFocus=Window{abc u0 $pkg/.Main}
        topResumedActivity=ActivityRecord{abc123 u0 $pkg/.Main t1}
        application-label:'Zkušební'
    """.trimIndent()

    private fun fixtureXml(note: String = "") = """
        <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
        <hierarchy rotation="0">
          <node text="Uložit" resource-id="ai.grokbuild.fixture:id/ulozit" class="android.widget.Button" content-desc="" clickable="true" focused="false" scrollable="false" bounds="[40,10][140,50]" />
          <node text="Čeká" resource-id="ai.grokbuild.fixture:id/vysledek" class="android.widget.TextView" content-desc="Výsledek" clickable="false" focused="false" scrollable="false" bounds="[40,60][140,90]" />
          <node text="$note" resource-id="ai.grokbuild.fixture:id/poznamka" class="android.widget.EditText" content-desc="Poznámka" clickable="true" focused="false" scrollable="false" bounds="[40,100][400,160]" />
          <node text="Hotovo" resource-id="ai.grokbuild.fixture:id/hotovo_a" class="android.widget.TextView" content-desc="" clickable="false" focused="false" scrollable="false" bounds="[40,170][140,200]" />
          <node text="Hotovo" resource-id="ai.grokbuild.fixture:id/hotovo_b" class="android.widget.TextView" content-desc="" clickable="false" focused="false" scrollable="false" bounds="[40,210][140,240]" />
          <node text="" resource-id="ai.grokbuild.fixture:id/mimo" class="android.view.View" content-desc="" clickable="false" focused="false" scrollable="false" bounds="[0,300][100,348]" />
          <node text="" resource-id="ai.grokbuild.fixture:id/prazdny" class="android.view.View" content-desc="" clickable="true" focused="false" scrollable="false" bounds="[0,360][40,400]" />
        </hierarchy>
    """.trimIndent()
}
