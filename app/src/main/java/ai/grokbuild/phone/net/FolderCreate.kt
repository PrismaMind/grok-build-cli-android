package ai.grokbuild.phone.net

import org.json.JSONObject

sealed class FolderPlan {
    data class AskName(val parent: String) : FolderPlan()
    data class Make(val path: String) : FolderPlan()
    data class Ready(val path: String) : FolderPlan()
    data class Invalid(val message: String) : FolderPlan()
}

private val folderBadChars = Regex("[<>:\"|?*\\\\/\u0000-\u001F]")
private val folderReserved =
    Regex("^(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?$", RegexOption.IGNORE_CASE)

/** Null means the single segment can be a folder name. */
fun folderNameProblem(name: String): String? {
    if (name.isEmpty() || name == "." || name == "..") return "Invalid folder name"
    if (name.endsWith(' ') || name.endsWith('.')) return "Name cannot end with a space or dot"
    if (folderBadChars.containsMatchIn(name)) return "Name contains an invalid character"
    if (name.length > 255) return "Name is too long"
    if (folderReserved.matches(name)) return "Name is reserved by Windows"
    return null
}

fun missingFolderNote(error: String?): String {
    if (error.isNullOrBlank()) return ""
    if (error.contains("ENOENT", ignoreCase = true)) {
        return "This folder doesn't exist yet. Create it or edit the path."
    }
    return ""
}

fun bridgeFailureText(raw: String?, fallback: String): String {
    val text = raw.orEmpty()
    val start = text.indexOf('{')
    if (start >= 0) {
        val err = runCatching { JSONObject(text.substring(start)).optString("error") }.getOrDefault("")
        if (err == "not found") return "Bridge doesn't support folder creation yet. Try again shortly."
        if (err.isNotBlank()) return err
    }
    return fallback
}

/**
 * Button on the new-session screen.
 * The open directory asks for a child name. Any other text in the path field is the folder to create.
 */
fun planNewFolder(currentDir: String, typedPath: String, currentExists: Boolean): FolderPlan {
    val typed = typedPath.trim()
    if (typed.isEmpty()) return FolderPlan.Invalid("Enter a path")
    if (currentExists && currentDir.isNotBlank() && sameFsPath(typed, currentDir)) {
        return FolderPlan.AskName(trimDir(currentDir))
    }
    return makePlan(currentDir, typed)
}

/** Create here. An open directory is used as-is. A new path is created first. */
fun planSessionFolder(currentDir: String, typedPath: String, currentExists: Boolean): FolderPlan {
    val typed = typedPath.trim()
    if (typed.isEmpty()) return FolderPlan.Invalid("Enter a path")
    if (currentExists && currentDir.isNotBlank() && sameFsPath(typed, currentDir)) {
        return FolderPlan.Ready(trimDir(currentDir))
    }
    return makePlan(currentDir, typed)
}

fun planNamedFolder(parent: String, name: String): FolderPlan {
    val trimmed = name.trim()
    val problem = folderNameProblem(trimmed)
    if (problem != null) return FolderPlan.Invalid(problem)
    return makePlan(parent, trimmed)
}

/** Files. The name becomes a child of the directory that is open. A failed listing has no parent. */
fun filesNewFolder(openPath: String?, listingError: String?, name: String): FolderPlan {
    if (!listingError.isNullOrBlank()) return FolderPlan.Invalid("Could not open this folder")
    val parent = trimDir(openPath.orEmpty())
    if (parent.isEmpty()) return FolderPlan.Invalid("Open a folder first")
    return planNamedFolder(parent, name)
}

private fun makePlan(currentDir: String, typed: String): FolderPlan {
    val resolved = resolveFolderPath(currentDir, typed) ?: return FolderPlan.Invalid("Enter a full path")
    val problem = folderPathProblem(resolved)
    if (problem != null) return FolderPlan.Invalid(problem)
    return FolderPlan.Make(resolved)
}

private fun resolveFolderPath(currentDir: String, typed: String): String? {
    val text = typed.trim().replace('/', '\\')
    if (text.isEmpty()) return null
    if (text.startsWith("\\\\")) return null
    if (isAbsoluteWinPath(text)) {
        val trimmed = text.trimEnd('\\')
        return if (trimmed.length == 2) "$trimmed\\" else trimmed
    }
    val parent = trimDir(currentDir)
    if (!isAbsoluteWinPath(parent)) return null
    val child = text.trim('\\')
    if (child.isEmpty()) return null
    return "$parent\\$child"
}

private fun folderPathProblem(path: String): String? {
    if (path.contains('\u0000')) return "Invalid path"
    if (path.startsWith("\\\\")) return "Path is outside the projects folder"
    val segments = folderSegments(path) ?: return "Invalid path"
    if (segments.isEmpty()) return "Enter a folder inside the projects folder"
    for (part in segments) {
        if (part.isEmpty()) return "Invalid path"
        val problem = folderNameProblem(part) ?: continue
        return problem
    }
    return null
}

private fun folderSegments(path: String): List<String>? {
    val normalized = path.trim().replace('/', '\\').trimEnd('\\')
    if (normalized.isEmpty()) return null
    if (!isAbsoluteWinPath(normalized) && !isAbsoluteWinPath(path)) return null
    val rest = normalized.substring(2).trim('\\')
    if (rest.isEmpty()) return emptyList()
    return rest.split('\\')
}

private fun isAbsoluteWinPath(path: String): Boolean {
    val p = path.trim()
    return p.length >= 3 && p[0].isLetter() && p[1] == ':' && (p[2] == '\\' || p[2] == '/')
}

private fun trimDir(path: String): String = path.trim().trimEnd('\\', '/')
