package ai.grokbuild.phone.device

import ai.grokbuild.phone.update.ShellResult
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** How long a read tree keeps screen control on, in this process only. */
const val CONTROL_MEMORY_MS = 60_000L

const val UI_DUMP_PATH = "/data/local/tmp/grokbuild-ui.xml"

private const val EDGE_PX = 96

data class UiNode(
    val text: String,
    val popis: String,
    val id: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val focused: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class Pt(val x: Int, val y: Int)

data class ForegroundDump(val text: String, val timedOut: Boolean, val leftMs: Long)

data class UiRead(val xml: String?, val timedOut: Boolean)

data class OvladaniRequest(
    val akce: String,
    val binderUp: Boolean,
    val limitSeconds: Int,
    val waitSeconds: Int = 0,
    val text: String = "",
    val prvekId: String = "",
    val poradi: String = "",
    val misto: String = "",
    val cil: String = "",
    val pole: String = "",
    val klavesa: String = "",
    val gesto: String = "",
    val wholeTree: Boolean = false,
    val onlyPackage: String = "",
    val shadeAllowed: Boolean = false,
    val nahradit: Boolean = false,
)

data class OvladaniResult(
    val binderUp: Boolean = true,
    val timedOut: Boolean = false,
    val locked: Boolean = false,
    val shade: Boolean = false,
    val wrongApp: Boolean = false,
    val xmlRead: Boolean = false,
    val reason: String = "",
    val lines: List<String> = emptyList(),
    val poleText: String = "",
    val unchanged: Boolean = false,
    val name: String = "",
    val pkg: String = "",
)

sealed class TapAim {
    data class One(val node: UiNode) : TapAim()
    data class Point(val x: Int, val y: Int) : TapAim()
    data class Many(val nodes: List<UiNode>) : TapAim()
    data class Partial(val whole: String) : TapAim()
    data object Missing : TapAim()
    data object OffScreen : TapAim()
    data object BadPlace : TapAim()
}

sealed class WriteAim {
    data class Field(val node: UiNode) : WriteAim()
    data class Many(val nodes: List<UiNode>) : WriteAim()
    data object Missing : WriteAim()
    data object Nowhere : WriteAim()
}

/** A successful read is remembered here. A failed read clears it. Nothing is written to disk. */
object ScreenControl {
    @Volatile
    private var untilMs: Long = 0L

    fun remember(ok: Boolean, now: Long) {
        untilMs = if (ok) now + CONTROL_MEMORY_MS else 0L
    }

    fun on(now: Long): Boolean = untilMs != 0L && now <= untilMs

    fun clear() {
        untilMs = 0L
    }
}

fun screenControlOn(now: Long): Boolean = ScreenControl.on(now)

fun screenControlRemember(ok: Boolean, now: Long) {
    ScreenControl.remember(ok, now)
}

fun screenLocked(dumpsys: String): Boolean =
    dumpsys.contains("mDreamingLockscreen=true") || dumpsys.contains("isStatusBarKeyguard=true")

/** The notification shade is the focused window, not the activity still resumed under it. */
fun notificationShade(dumpsys: String): Boolean {
    for (line in dumpsys.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("mCurrentFocus=") || trimmed.startsWith("mFocusedWindow=")) {
            if (trimmed.contains("NotificationShade")) return true
        }
    }
    return false
}

fun prvekLine(index: Int, node: UiNode): String {
    val klik = if (node.clickable) "ano" else "ne"
    val pole = if (node.editable) "ano" else "ne"
    return "$index. text=${node.text} | popis=${node.popis} | id=${node.id} | misto=${node.left},${node.top}-${node.right},${node.bottom} | klik=$klik | pole=$pole"
}

fun screenBoundsLine(width: Int, height: Int): String = "obrazovka=0,0-$width,$height"

fun inListing(node: UiNode, whole: Boolean): Boolean {
    if (whole) return true
    return node.text.isNotEmpty() || node.popis.isNotEmpty()
}

fun listedNodes(nodes: List<UiNode>, whole: Boolean): List<UiNode> = nodes.filter { inListing(it, whole) }

fun prvekLines(nodes: List<UiNode>, whole: Boolean, width: Int, height: Int): List<String> {
    val rows = listedNodes(nodes, whole).mapIndexed { index, node -> prvekLine(index + 1, node) }
    return listOf(screenBoundsLine(width, height)) + rows
}

fun nodeLabels(nodes: List<UiNode>): List<Pair<String, String>> = nodes.map { it.text to it.popis }

/** The shortest whole text or description that contains [query] and is not itself [query]. */
fun nearestWholeText(nodes: List<UiNode>, query: String): String? {
    if (query.isEmpty()) return null
    val wholes = nodes.mapNotNull { node ->
        when {
            node.text.contains(query) && node.text != query -> node.text
            node.popis.contains(query) && node.popis != query -> node.popis
            else -> null
        }
    }
    return wholes.minWithOrNull(compareBy({ it.length }, { it }))
}

sealed class FieldWrite {
    data class Leave(val actual: String) : FieldWrite()
    data class Keep(val actual: String) : FieldWrite()
    data object Insert : FieldWrite()
    data class Replace(val actual: String) : FieldWrite()
}

/** A non-empty field stays as it is unless replace was asked. An equal field is already written. */
fun fieldWrite(actual: String, sent: String, replace: Boolean): FieldWrite {
    if (actual == sent) return FieldWrite.Keep(actual)
    if (actual.isNotEmpty() && !replace) return FieldWrite.Leave(actual)
    if (actual.isNotEmpty()) return FieldWrite.Replace(actual)
    return FieldWrite.Insert
}

fun parseWmSize(text: String): Pair<Int, Int>? {
    val override = Regex("""Override size:\s*(\d+)x(\d+)""").find(text)
    val physical = Regex("""Physical size:\s*(\d+)x(\d+)""").find(text)
    val match = override ?: physical ?: return null
    return match.groupValues[1].toInt() to match.groupValues[2].toInt()
}

fun onScreen(x: Int, y: Int, width: Int, height: Int): Boolean =
    width > 0 && height > 0 && x >= 0 && y >= 0 && x < width && y < height

/** A point, or the center of a `misto=` token. Anything else cannot be read. */
fun parsePlace(raw: String): Pt? {
    val text = raw.trim().removePrefix("misto=")
    val point = Regex("""^(-?\d+),(-?\d+)$""").matchEntire(text)
    if (point != null) return Pt(point.groupValues[1].toInt(), point.groupValues[2].toInt())
    val rect = Regex("""^(-?\d+),(-?\d+)-(-?\d+),(-?\d+)$""").matchEntire(text)
    if (rect != null) {
        val left = rect.groupValues[1].toInt()
        val top = rect.groupValues[2].toInt()
        val right = rect.groupValues[3].toInt()
        val bottom = rect.groupValues[4].toInt()
        return Pt((left + right) / 2, (top + bottom) / 2)
    }
    return null
}

fun centerOf(node: UiNode): Pt = Pt((node.left + node.right) / 2, (node.top + node.bottom) / 2)

fun gestureInset(width: Int, height: Int): Int = maxOf(EDGE_PX, minOf(width, height) / 5)

/** Both ends stay at least 96 px from every edge, so the swipe does not leave the app. */
fun directionSwipe(name: String, width: Int, height: Int): Pair<Pt, Pt>? {
    val canonical = when (name.trim().lowercase(Locale.ROOT)) {
        "nahoru" -> "nahoru"
        "dolů", "dolu" -> "dolu"
        "doleva" -> "doleva"
        "doprava" -> "doprava"
        else -> return null
    }
    val inset = gestureInset(width, height)
    if (width <= inset * 2 || height <= inset * 2) return null
    val cx = width / 2
    val cy = height / 2
    return when (canonical) {
        "nahoru" -> Pt(cx, height - inset) to Pt(cx, inset)
        "dolu" -> Pt(cx, inset) to Pt(cx, height - inset)
        "doleva" -> Pt(width - inset, cy) to Pt(inset, cy)
        else -> Pt(inset, cy) to Pt(width - inset, cy)
    }
}

fun keyCode(name: String): Int? = when (name.trim().lowercase(Locale.ROOT)) {
    "zpět", "zpet" -> 4
    "domů", "domu" -> 3
    "přehled", "prehled" -> 187
    "enter" -> 66
    else -> null
}

fun tapAim(
    nodes: List<UiNode>,
    whole: Boolean,
    text: String,
    id: String,
    poradi: String,
    misto: String,
    width: Int,
    height: Int,
): TapAim {
    val listed = listedNodes(nodes, whole)
    if (misto.isNotEmpty()) {
        val place = parsePlace(misto) ?: return TapAim.BadPlace
        if (width <= 0 || height <= 0) return TapAim.BadPlace
        if (!onScreen(place.x, place.y, width, height)) return TapAim.OffScreen
        return TapAim.Point(place.x, place.y)
    }
    if (poradi.isNotEmpty()) {
        val index = poradi.toIntOrNull()
        if (index == null || index < 1 || index > listed.size) return TapAim.Missing
        return TapAim.One(listed[index - 1])
    }
    if (id.isNotEmpty()) return oneOrMany(listed.filter { it.id == id })
    val exact = oneOrMany(listed.filter { it.text == text || it.popis == text })
    if (exact !is TapAim.Missing) return exact
    val near = nearestWholeText(listed, text) ?: return TapAim.Missing
    return TapAim.Partial(near)
}

private fun oneOrMany(found: List<UiNode>): TapAim = when (found.size) {
    0 -> TapAim.Missing
    1 -> TapAim.One(found[0])
    else -> TapAim.Many(found)
}

fun matchLines(listed: List<UiNode>, matched: List<UiNode>): List<String> =
    matched.map { node -> prvekLine(listed.indexOf(node) + 1, node) }

/** A named field, or the focused field. No focused field is nowhere to type. */
fun writeAim(nodes: List<UiNode>, pole: String): WriteAim {
    if (pole.isNotEmpty()) {
        val fields = nodes.filter { (it.text == pole || it.popis == pole) && it.editable }
        if (fields.isEmpty()) {
            val named = nodes.any { it.text == pole || it.popis == pole }
            return if (named) WriteAim.Nowhere else WriteAim.Missing
        }
        if (fields.size > 1) return WriteAim.Many(fields)
        return WriteAim.Field(fields[0])
    }
    val focused = nodes.filter { it.focused && it.editable }
    if (focused.isEmpty()) return WriteAim.Nowhere
    if (focused.size > 1) return WriteAim.Many(focused)
    return WriteAim.Field(focused[0])
}

fun textLanded(nodes: List<UiNode>, field: UiNode, expected: String): Boolean {
    val same = nodes.firstOrNull { field.id.isNotEmpty() && it.id == field.id }
        ?: nodes.firstOrNull {
            it.left == field.left && it.top == field.top && it.right == field.right && it.bottom == field.bottom
        }
        ?: return false
    return same.text == expected
}

fun treeHas(nodes: List<UiNode>, text: String): Boolean = nodes.any { it.text == text || it.popis == text }

/**
 * `cmd clipboard` is not implemented on this phone, and `input text` drops a character
 * that has no key. The app puts the text on the clipboard and the shell pastes it.
 * A space in the fallback is `%s`, which is what `input text` requires.
 */
/**
 * Selects the field and deletes it before a paste. A failed key combination
 * deletes one character for each character already in the field.
 */
internal fun clearField(
    existing: String,
    run: (Array<String>) -> ShellResult,
): Boolean {
    val selected = run(arrayOf("input", "keycombination", "113", "29"))
    if (selected.timedOut) return false
    val selectedOk = selected.exitCode == 0 && !selected.stderr.contains("Unknown command")
    if (selectedOk) return !run(arrayOf("input", "keyevent", "67")).timedOut
    if (run(arrayOf("input", "keyevent", "123")).timedOut) return false
    for (ignored in existing.indices) {
        if (run(arrayOf("input", "keyevent", "67")).timedOut) return false
    }
    return true
}

internal fun insertText(
    text: String,
    clip: ((String) -> Unit)?,
    run: (Array<String>) -> ShellResult,
): Boolean {
    if (clip != null) {
        clip(text)
        return !run(arrayOf("input", "keyevent", "279")).timedOut
    }
    val encoded = text.replace(" ", "%s")
    return !run(arrayOf("input", "text", encoded)).timedOut
}

fun parseNodes(xml: String): List<UiNode>? {
    if (!xml.contains("<hierarchy")) return null
    val nodes = mutableListOf<UiNode>()
    var from = 0
    while (true) {
        val start = xml.indexOf("<node", from)
        if (start < 0) break
        val end = xml.indexOf('>', start)
        if (end < 0) break
        nodes += nodeFromTag(xml.substring(start, end))
        from = end + 1
    }
    return nodes
}

private fun nodeFromTag(tag: String): UiNode {
    val attrs = linkedMapOf<String, String>()
    for (match in Regex("""([\w:-]+)="([^"]*)"""").findAll(tag)) {
        attrs[match.groupValues[1]] = xmlText(match.groupValues[2])
    }
    val bounds = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""").find(attrs["bounds"].orEmpty())
    val clazz = attrs["class"].orEmpty()
    return UiNode(
        text = attrs["text"].orEmpty(),
        popis = attrs["content-desc"].orEmpty(),
        id = attrs["resource-id"].orEmpty(),
        clickable = attrs["clickable"] == "true",
        editable = attrs["editable"] == "true" || clazz.contains("EditText"),
        scrollable = attrs["scrollable"] == "true",
        focused = attrs["focused"] == "true",
        left = bounds?.groupValues?.get(1)?.toInt() ?: 0,
        top = bounds?.groupValues?.get(2)?.toInt() ?: 0,
        right = bounds?.groupValues?.get(3)?.toInt() ?: 0,
        bottom = bounds?.groupValues?.get(4)?.toInt() ?: 0,
    )
}

private fun xmlText(value: String): String =
    value.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")

fun readForegroundDump(
    limitMs: Long,
    exec: (Array<String>, Long) -> ShellResult,
): ForegroundDump {
    val budget = limitMs.coerceAtLeast(1L)
    val deadline = System.nanoTime() + budget * 1_000_000L
    val read = StringBuilder()
    var timedOut = false
    fun left(): Long = (deadline - System.nanoTime()) / 1_000_000L
    fun run(argv: Array<String>) {
        if (timedOut) return
        val remain = left()
        if (remain <= 0L) {
            timedOut = true
            return
        }
        val result = exec(argv, remain)
        if (result.stdout.isNotEmpty()) read.append(result.stdout).append('\n')
        if (result.stderr.isNotEmpty()) read.append(result.stderr).append('\n')
        if (result.timedOut) timedOut = true
    }
    run(arrayOf("dumpsys", "window"))
    if (!timedOut && foregroundPackage(read.toString()) == null) {
        run(arrayOf("dumpsys", "activity", "activities"))
    }
    val pkg = foregroundPackage(read.toString())
    if (!timedOut && pkg != null) run(arrayOf("dumpsys", "package", pkg))
    return ForegroundDump(read.toString(), timedOut, left().coerceAtLeast(0L))
}

/** XML from uiautomator, or null. The dump file is removed even when the read fails. */
fun readUiXml(timeoutMs: Long, exec: (Array<String>, Long) -> ShellResult): UiRead {
    if (timeoutMs <= 0L) return UiRead(xml = null, timedOut = true)
    try {
        val dumped = exec(arrayOf("uiautomator", "dump", UI_DUMP_PATH), timeoutMs)
        if (dumped.timedOut) return UiRead(xml = null, timedOut = true)
        val file = exec(arrayOf("cat", UI_DUMP_PATH), timeoutMs)
        if (file.timedOut) return UiRead(xml = null, timedOut = true)
        val xml = when {
            file.stdout.contains("<hierarchy") -> file.stdout
            dumped.stdout.contains("<hierarchy") -> dumped.stdout
            else -> null
        }
        return UiRead(xml = xml, timedOut = false)
    } finally {
        exec(arrayOf("rm", "-f", UI_DUMP_PATH), 2_000L)
    }
}

fun uiDumpReadable(timeoutMs: Long, exec: (Array<String>, Long) -> ShellResult): Boolean =
    readUiXml(timeoutMs, exec).xml != null

/**
 * One screen action. The result is flags and rows. Czech sentences are composed on the bridge.
 * [waitSeconds] is only the limit exam: sleep uses the action ceiling and does not dump or touch.
 */
fun runOvladani(
    request: OvladaniRequest,
    exec: (Array<String>, Long) -> ShellResult,
    resolve: (String) -> String? = { null },
    now: Long = System.currentTimeMillis(),
    clip: ((String) -> Unit)? = null,
): OvladaniResult {
    if (!request.binderUp) return OvladaniResult(binderUp = false)
    val limitMs = request.limitSeconds.coerceAtLeast(1) * 1000L
    try {
        if (request.waitSeconds > 0) {
            exec(arrayOf("/system/bin/sleep", request.waitSeconds.toString()), limitMs)
            return OvladaniResult(binderUp = true, timedOut = true)
        }
        val fore = readForegroundDump(limitMs, exec)
        val app = foregroundFromDumpsys(fore.text, resolve(foregroundPackage(fore.text).orEmpty()))
        if (screenLocked(fore.text)) {
            return OvladaniResult(locked = true, name = app?.name.orEmpty(), pkg = app?.pkg.orEmpty())
        }
        if (fore.timedOut) return OvladaniResult(timedOut = true)
        val shade = notificationShade(fore.text)
        if (shade && !request.shadeAllowed) {
            return OvladaniResult(
                shade = true,
                reason = "shade",
                name = app?.name.orEmpty(),
                pkg = app?.pkg.orEmpty(),
            )
        }
        if (request.shadeAllowed && !shade) {
            return OvladaniResult(
                xmlRead = true,
                reason = "shadeClosed",
                name = app?.name.orEmpty(),
                pkg = app?.pkg.orEmpty(),
            )
        }
        if (request.onlyPackage.isNotEmpty() && app?.pkg != request.onlyPackage) {
            return OvladaniResult(wrongApp = true, name = app?.name.orEmpty(), pkg = app?.pkg.orEmpty())
        }
        val read = readUiXml(fore.leftMs, exec)
        if (read.timedOut) {
            ScreenControl.remember(false, now)
            return OvladaniResult(timedOut = true, name = app?.name.orEmpty(), pkg = app?.pkg.orEmpty())
        }
        val xml = read.xml
        if (xml == null) {
            ScreenControl.remember(false, now)
            return OvladaniResult(xmlRead = false, name = app?.name.orEmpty(), pkg = app?.pkg.orEmpty())
        }
        ScreenControl.remember(true, now)
        val nodes = parseNodes(xml).orEmpty()
        return act(request, nodes, shade, exec, resolve, fore.leftMs, app, clip)
    } finally {
        if (request.binderUp) exec(arrayOf("rm", "-f", UI_DUMP_PATH), 2_000L)
    }
}

private fun act(
    request: OvladaniRequest,
    nodes: List<UiNode>,
    shade: Boolean,
    exec: (Array<String>, Long) -> ShellResult,
    resolve: (String) -> String?,
    leftMs: Long,
    before: ForegroundApp?,
    clip: ((String) -> Unit)?,
): OvladaniResult {
    val deadline = System.nanoTime() + leftMs.coerceAtLeast(1L) * 1_000_000L
    fun left(): Long = ((deadline - System.nanoTime()) / 1_000_000L).coerceAtLeast(0L)
    fun run(argv: Array<String>): ShellResult {
        val remain = left()
        if (remain <= 0L) return ShellResult(ok = false, timedOut = true)
        return exec(argv, remain)
    }
    fun afterApp(): ForegroundApp? {
        val again = readForegroundDump(left(), exec)
        val pkg = foregroundPackage(again.text)
        return foregroundFromDumpsys(again.text, if (pkg == null) null else resolve(pkg)) ?: before
    }
    fun sized(): Pair<Int, Int>? {
        val wm = run(arrayOf("wm", "size"))
        if (wm.timedOut) return null
        return parseWmSize(wm.stdout + "\n" + wm.stderr)
    }
    val showShade = shade && request.shadeAllowed
    when (request.akce) {
        "prvky" -> {
            val listed = listedNodes(nodes, request.wholeTree)
            if (listed.isEmpty()) {
                return OvladaniResult(
                    xmlRead = true,
                    reason = "empty",
                    shade = showShade,
                    name = before?.name.orEmpty(),
                    pkg = before?.pkg.orEmpty(),
                )
            }
            val size = sized()
            val width = size?.first ?: nodes.maxOf { it.right }
            val height = size?.second ?: nodes.maxOf { it.bottom }
            return OvladaniResult(
                xmlRead = true,
                reason = "list",
                lines = prvekLines(nodes, request.wholeTree, width, height),
                shade = showShade,
            )
        }
        "klepnout" -> {
            val size = sized()
            val aim = tapAim(
                nodes,
                request.wholeTree,
                request.text,
                request.prvekId,
                request.poradi,
                request.misto,
                size?.first ?: 0,
                size?.second ?: 0,
            )
            when (aim) {
                TapAim.BadPlace -> return OvladaniResult(xmlRead = true, reason = "badPlace")
                TapAim.OffScreen -> return OvladaniResult(xmlRead = true, reason = "offscreen")
                TapAim.Missing -> {
                    return OvladaniResult(
                        xmlRead = true,
                        reason = "missing",
                        name = before?.name.orEmpty(),
                        pkg = before?.pkg.orEmpty(),
                    )
                }
                is TapAim.Partial -> {
                    return OvladaniResult(
                        xmlRead = true,
                        reason = "partial",
                        poleText = aim.whole,
                        name = before?.name.orEmpty(),
                        pkg = before?.pkg.orEmpty(),
                    )
                }
                is TapAim.Many -> {
                    return OvladaniResult(
                        xmlRead = true,
                        reason = "ambiguous",
                        lines = matchLines(listedNodes(nodes, request.wholeTree), aim.nodes),
                    )
                }
                is TapAim.One -> return finishTap(aim.node.let { centerOf(it) }, nodes, showShade, ::run, ::afterApp, ::left, exec)
                is TapAim.Point -> return finishTap(Pt(aim.x, aim.y), nodes, showShade, ::run, ::afterApp, ::left, exec)
            }
        }
        "psat" -> {
            when (val aim = writeAim(nodes, request.pole)) {
                WriteAim.Nowhere -> return OvladaniResult(xmlRead = true, reason = "nowhere")
                WriteAim.Missing -> {
                    return OvladaniResult(
                        xmlRead = true,
                        reason = "missing",
                        name = before?.name.orEmpty(),
                        pkg = before?.pkg.orEmpty(),
                    )
                }
                is WriteAim.Many -> {
                    return OvladaniResult(
                        xmlRead = true,
                        reason = "ambiguous",
                        lines = matchLines(listedNodes(nodes, true), aim.nodes),
                    )
                }
                is WriteAim.Field -> {
                    val here = before?.name.orEmpty()
                    val pkg = before?.pkg.orEmpty()
                    when (val plan = fieldWrite(aim.node.text, request.text, request.nahradit)) {
                        is FieldWrite.Leave -> {
                            return OvladaniResult(
                                xmlRead = true,
                                reason = "occupied",
                                poleText = plan.actual,
                                name = here,
                                pkg = pkg,
                            )
                        }
                        is FieldWrite.Keep -> {
                            val after = afterApp()
                            return OvladaniResult(
                                xmlRead = true,
                                reason = "typed",
                                poleText = plan.actual,
                                shade = showShade,
                                name = after?.name.orEmpty(),
                                pkg = after?.pkg.orEmpty(),
                            )
                        }
                        FieldWrite.Insert, is FieldWrite.Replace -> {
                            val point = centerOf(aim.node)
                            if (run(arrayOf("input", "tap", point.x.toString(), point.y.toString())).timedOut) {
                                return OvladaniResult(timedOut = true, xmlRead = true)
                            }
                            if (plan is FieldWrite.Replace && !clearField(plan.actual, ::run)) {
                                return OvladaniResult(timedOut = true, xmlRead = true)
                            }
                            if (!insertText(request.text, clip, ::run)) {
                                return OvladaniResult(timedOut = true, xmlRead = true)
                            }
                            run(arrayOf("/system/bin/sleep", "0.3"))
                            val again = readUiXml(left(), exec)
                            val landed = again.xml?.let { parseNodes(it) }?.let { textLanded(it, aim.node, request.text) } == true
                            if (!landed) return OvladaniResult(xmlRead = true, reason = "mismatch")
                            val after = afterApp()
                            return OvladaniResult(
                                xmlRead = true,
                                reason = "typed",
                                poleText = request.text,
                                shade = showShade,
                                name = after?.name.orEmpty(),
                                pkg = after?.pkg.orEmpty(),
                            )
                        }
                    }
                }
            }
        }
        "klavesa" -> {
            val code = keyCode(request.klavesa) ?: return OvladaniResult(xmlRead = true, reason = "missing")
            if (run(arrayOf("input", "keyevent", code.toString())).timedOut) {
                return OvladaniResult(timedOut = true, xmlRead = true)
            }
            val after = afterApp()
            return OvladaniResult(
                xmlRead = true,
                reason = "key",
                shade = showShade,
                name = after?.name.orEmpty(),
                pkg = after?.pkg.orEmpty(),
            )
        }
        "gesto" -> {
            val size = sized() ?: return OvladaniResult(xmlRead = true, reason = "badPlace")
            if (request.gesto == "misto") {
                val from = parsePlace(request.misto) ?: return OvladaniResult(xmlRead = true, reason = "badPlace")
                val to = parsePlace(request.cil) ?: return OvladaniResult(xmlRead = true, reason = "badPlace")
                if (!onScreen(from.x, from.y, size.first, size.second) || !onScreen(to.x, to.y, size.first, size.second)) {
                    return OvladaniResult(xmlRead = true, reason = "offscreen")
                }
                val swipe = run(
                    arrayOf(
                        "input", "swipe",
                        from.x.toString(), from.y.toString(),
                        to.x.toString(), to.y.toString(),
                        "300",
                    ),
                )
                if (swipe.timedOut) return OvladaniResult(timedOut = true, xmlRead = true)
            } else {
                val ends = directionSwipe(request.gesto, size.first, size.second)
                    ?: return OvladaniResult(xmlRead = true, reason = "offscreen")
                val swipe = run(
                    arrayOf(
                        "input", "swipe",
                        ends.first.x.toString(), ends.first.y.toString(),
                        ends.second.x.toString(), ends.second.y.toString(),
                        "300",
                    ),
                )
                if (swipe.timedOut) return OvladaniResult(timedOut = true, xmlRead = true)
            }
            val after = afterApp()
            return OvladaniResult(
                xmlRead = true,
                reason = "gesture",
                shade = showShade,
                name = after?.name.orEmpty(),
                pkg = after?.pkg.orEmpty(),
            )
        }
        "cekat" -> {
            fun seen(parsed: List<UiNode>): OvladaniResult? {
                if (treeHas(parsed, request.text)) return OvladaniResult(xmlRead = true, reason = "found")
                val part = nearestWholeText(parsed, request.text) ?: return null
                return OvladaniResult(xmlRead = true, reason = "fragment", poleText = part)
            }
            seen(nodes)?.let { return it }
            while (left() > 200L) {
                val slept = run(arrayOf("/system/bin/sleep", "0.4"))
                if (slept.timedOut || left() <= 0L) break
                val again = readUiXml(left(), exec)
                if (again.timedOut) break
                val parsed = again.xml?.let { parseNodes(it) } ?: continue
                seen(parsed)?.let { return it }
            }
            return OvladaniResult(xmlRead = true, reason = "absent")
        }
    }
    return OvladaniResult(xmlRead = true, name = before?.name.orEmpty(), pkg = before?.pkg.orEmpty())
}

fun ovladaniWire(id: String, result: OvladaniResult): JSONObject {
    val lines = JSONArray()
    for (line in result.lines) lines.put(line)
    return JSONObject()
        .put("type", "device_result")
        .put("id", id)
        .put("binderUp", result.binderUp)
        .put("timedOut", result.timedOut)
        .put("locked", result.locked)
        .put("shade", result.shade)
        .put("wrongApp", result.wrongApp)
        .put("xmlRead", result.xmlRead)
        .put("reason", result.reason)
        .put("lines", lines)
        .put("poleText", result.poleText)
        .put("unchanged", result.unchanged)
        .put("name", result.name)
        .put("pkg", result.pkg)
}

private fun finishTap(
    point: Pt,
    beforeNodes: List<UiNode>,
    showShade: Boolean,
    run: (Array<String>) -> ShellResult,
    afterApp: () -> ForegroundApp?,
    left: () -> Long,
    exec: (Array<String>, Long) -> ShellResult,
): OvladaniResult {
    val tap = run(arrayOf("input", "tap", point.x.toString(), point.y.toString()))
    if (tap.timedOut) return OvladaniResult(timedOut = true, xmlRead = true)
    val again = if (left() > 200L) readUiXml(left(), exec) else UiRead(xml = null, timedOut = true)
    val afterNodes = again.xml?.let { parseNodes(it) }
    val unchanged = afterNodes != null && nodeLabels(beforeNodes) == nodeLabels(afterNodes)
    val after = afterApp()
    return OvladaniResult(
        xmlRead = true,
        reason = "tap",
        unchanged = unchanged,
        shade = showShade,
        name = after?.name.orEmpty(),
        pkg = after?.pkg.orEmpty(),
    )
}
