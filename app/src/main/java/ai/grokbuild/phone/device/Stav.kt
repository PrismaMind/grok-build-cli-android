package ai.grokbuild.phone.device

import android.content.Context
import android.content.pm.PackageManager
import ai.grokbuild.phone.update.ShellResult
import org.json.JSONObject

/** How long the phone may reopen its socket once after a device reply. */
const val DEVICE_HOLD_MS = 15 * 60 * 1000L

data class StavSentences(
    val noShizuku: String,
    val controlOff: String,
    val controlOn: String,
    val timeout: String,
    val locked: String = "",
)

data class ForegroundApp(val name: String, val pkg: String)

fun stavSentences(raw: JSONObject?): StavSentences? {
    if (raw == null) return null
    val noShizuku = raw.optString("noShizuku")
    val controlOff = raw.optString("controlOff")
    val controlOn = raw.optString("controlOn")
    val timeout = raw.optString("timeout")
    val locked = raw.optString("locked")
    if (noShizuku.isBlank() || controlOff.isBlank() || controlOn.isBlank() || timeout.isBlank()) return null
    return StavSentences(noShizuku, controlOff, controlOn, timeout, locked)
}

private const val PACKAGE = """[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+"""

private val PACKAGE_ONLY = Regex("^$PACKAGE$")

private val FOCUS_KEYS = listOf(
    "topResumedActivity",
    "mResumedActivity",
    "ResumedActivity",
    "mFocusedApp",
    "mCurrentFocus",
)

private fun packageAfterKey(dumpsys: String, key: String): String? {
    val pattern = Regex("""${Regex.escape(key)}\s*[:=][^\n]*?\bu\d+\s+($PACKAGE)""")
    return pattern.find(dumpsys)?.groupValues?.getOrNull(1)?.substringBefore('/')
}

private fun labelValue(raw: String): String? {
    val text = raw.trim().removeSurrounding("'").trim()
    return text.takeIf { it.isNotEmpty() }
}

private fun labelFromDumpsys(dumpsys: String): String? {
    var localized: String? = null
    var plain: String? = null
    for (line in dumpsys.lineSequence()) {
        val trimmed = line.trim()
        if (localized == null && trimmed.startsWith("application-label-cs:")) {
            localized = labelValue(trimmed.removePrefix("application-label-cs:"))
        } else if (plain == null && trimmed.startsWith("application-label:")) {
            plain = labelValue(trimmed.removePrefix("application-label:"))
        }
    }
    return localized ?: plain
}

/**
 * Title PackageManager returned for [packageName].
 * A blank label, or the package name itself, is not the localized title.
 */
fun applicationLabel(packageName: String, packageManagerLabel: String?): String? {
    val label = packageManagerLabel?.trim().orEmpty()
    if (label.isEmpty() || label == packageName) return null
    return label
}

fun interface AppTitles {
    fun label(packageName: String): String?
}

fun applicationLabel(titles: AppTitles, packageName: String): String? =
    applicationLabel(packageName, titles.label(packageName))

/** Title shown for [packageName] in the phone's locale. */
fun applicationLabel(context: Context, packageName: String): String? {
    val pm = context.packageManager
    val info = try {
        pm.getApplicationInfo(packageName, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        return null
    }
    return applicationLabel(packageName, pm.getApplicationLabel(info).toString())
}

fun foregroundPackage(dumpsys: String): String? {
    val pkg = FOCUS_KEYS.firstNotNullOfOrNull { packageAfterKey(dumpsys, it) } ?: return null
    return pkg.takeIf { PACKAGE_ONLY.matches(it) }
}

/** Name and package of the app in front. The package comes from dumpsys. The title is the dumpsys label, or [resolvedLabel]. */
fun foregroundFromDumpsys(dumpsys: String, resolvedLabel: String? = null): ForegroundApp? {
    val pkg = foregroundPackage(dumpsys) ?: return null
    val resolved = resolvedLabel?.trim()?.takeIf { it.isNotEmpty() }
    val name = labelFromDumpsys(dumpsys) ?: resolved ?: return null
    return ForegroundApp(name = name, pkg = pkg)
}

fun stavReply(
    sentences: StavSentences,
    binderUp: Boolean,
    dumpsys: String,
    timedOut: Boolean,
    limitLabel: String,
    controlOn: Boolean = false,
    resolvedLabel: String? = null,
): String {
    if (!binderUp) return sentences.noShizuku
    if (sentences.locked.isNotEmpty() && screenLocked(dumpsys)) return sentences.locked
    if (timedOut) return sentences.timeout.replace("{limit}", limitLabel)
    val app = foregroundFromDumpsys(dumpsys, resolvedLabel) ?: return sentences.timeout.replace("{limit}", limitLabel)
    val template = if (controlOn) sentences.controlOn else sentences.controlOff
    return template.replace("{name}", app.name).replace("{package}", app.pkg)
}

/**
 * A timed-out dumpsys still supplies the text it already read. Stav answers with the limit sentence.
 * [controlOn] is the remembered read. [readControl] reads the tree only when that memory is cold.
 * A tree that does not come back leaves control off. It is not the Stav time sentence when dumpsys finished.
 */
fun runStav(
    sentences: StavSentences,
    limitSeconds: Int,
    limitLabel: String,
    binderUp: Boolean,
    exec: (argv: Array<String>, timeoutMs: Long) -> ShellResult,
    controlOn: Boolean = false,
    context: Context? = null,
    titles: AppTitles? = null,
    labelOf: ((String) -> String?)? = null,
    readControl: ((Long) -> Boolean)? = null,
): String {
    val resolve = labelOf
        ?: titles?.let { source -> { pkg: String -> applicationLabel(source, pkg) } }
        ?: context?.let { ctx -> { pkg: String -> applicationLabel(ctx, pkg) } }
        ?: { _: String -> null }
    if (!binderUp) {
        return stavReply(sentences, binderUp = false, dumpsys = "", timedOut = false, limitLabel = limitLabel)
    }
    val dump = readForegroundDump(limitSeconds.coerceAtLeast(1) * 1000L, exec)
    if (sentences.locked.isNotEmpty() && screenLocked(dump.text)) {
        return sentences.locked
    }
    val pkg = foregroundPackage(dump.text)
    val resolved = if (pkg != null && labelFromDumpsys(dump.text) == null) resolve(pkg) else null
    val on = when {
        controlOn -> true
        dump.timedOut -> false
        readControl == null -> false
        dump.leftMs <= 0L -> false
        else -> readControl(dump.leftMs)
    }
    return stavReply(
        sentences,
        binderUp = true,
        dumpsys = dump.text,
        timedOut = dump.timedOut,
        limitLabel = limitLabel,
        controlOn = on,
        resolvedLabel = resolved,
    )
}
