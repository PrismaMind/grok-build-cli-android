package ai.grokbuild.phone.net

import org.json.JSONObject

/** Long-press selection is files only. Folders stay a navigation tap. */
fun fileSelectionAfterToggle(selected: Set<String>, entry: FsEntry): Set<String> {
    if (entry.dir) return selected
    val name = copyFileName(entry.path) ?: return selected
    if (name != entry.name) return selected
    return if (entry.path in selected) selected - entry.path else selected + entry.path
}

fun copyFileName(remotePath: String): String? {
    val name = remotePath.replace('\\', '/').substringAfterLast('/').trim()
    if (name.isEmpty() || name == "." || name == "..") return null
    if (name.contains('/') || name.contains('\\')) return null
    return name
}

fun copyMime(name: String): String {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "svg" -> "image/svg+xml"
        "pdf" -> "application/pdf"
        "json" -> "application/json"
        "html", "htm" -> "text/html"
        "txt", "md", "kt", "kts", "xml", "css", "js", "mjs" -> "text/plain"
        else -> "application/octet-stream"
    }
}

fun copyResultNotice(copied: Int, failed: List<String>): String {
    if (copied == 0 && failed.isEmpty()) return "Nothing to copy."
    if (failed.isEmpty()) {
        return if (copied == 1) "1 file saved to the selected folder." else "$copied files saved to the selected folder."
    }
    val tail = failed.take(3).joinToString(", ")
    return "Copied $copied, failed ${failed.size}: $tail"
}

/** Last segment of a phone display name. Rejects names Windows or the bridge would refuse. */
fun uploadBaseName(raw: String): String? {
    val name = raw.replace('\\', '/').split('/').map { it.trim() }.lastOrNull { it.isNotEmpty() }.orEmpty()
    if (folderNameProblem(name) != null) return null
    return name
}

fun uploadResultNotice(saved: Int, failed: List<String>): String {
    if (saved == 0 && failed.isEmpty()) return "Nothing to upload."
    if (failed.isEmpty()) {
        return if (saved == 1) "1 file uploaded to PC." else "$saved files uploaded to PC."
    }
    val tail = failed.take(3).joinToString(", ")
    return "Uploaded $saved, failed ${failed.size}: $tail"
}

fun uploadFailureText(raw: String?): String {
    val text = raw.orEmpty()
    val start = text.indexOf('{')
    if (start >= 0) {
        val err = runCatching { JSONObject(text.substring(start)).optString("error") }.getOrNull()
        if (!err.isNullOrBlank()) return err
    }
    return "upload failed"
}
