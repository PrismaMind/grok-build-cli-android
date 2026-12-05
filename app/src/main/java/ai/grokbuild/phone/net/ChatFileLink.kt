package ai.grokbuild.phone.net

data class ChatFileLink(
    val start: Int,
    val endExclusive: Int,
    val absolutePath: String,
)

private val FILE_TOKEN = Regex(
    """(?<![A-Za-z0-9_./\\])(?:[A-Za-z]:[\\/])?(?:[^\s\\/:*?"<>|`'()\[\]{},;]+[\\/])*[^\s\\/:*?"<>|`'()\[\]{},;]+\.(?i:html?|md|txt|jpe?g|png|gif|webp|svg)""",
)

/** Inclusive ranges of previewable file tokens. Used so `_` inside a name is not markdown italic. */
fun fileTokenRanges(text: String): List<IntRange> =
    FILE_TOKEN.findAll(text).map { it.range }.toList()

fun chatFileLinks(text: String, projectRoot: String): List<ChatFileLink> {
    if (projectRoot.isBlank() || text.isEmpty()) return emptyList()
    return FILE_TOKEN.findAll(text).mapNotNull { match ->
        val abs = resolveProjectFile(match.value, projectRoot) ?: return@mapNotNull null
        ChatFileLink(match.range.first, match.range.last + 1, abs)
    }.toList()
}

/**
 * A path the agent wrote, if it names a previewable file inside [projectRoot].
 * Relative paths are joined to the project. `proj/docs/a.md` also matches when
 * the project folder itself is named `proj`.
 */
fun resolveProjectFile(token: String, projectRoot: String): String? {
    val raw = token.trim().trim('"', '\'')
    if (raw.isEmpty() || projectRoot.isBlank()) return null
    if (raw.contains("://")) return null
    if (raw.endsWith('/') || raw.endsWith('\\')) return null
    val absolute = if (isAbsoluteFsPath(raw)) {
        raw.replace('/', '\\')
    } else {
        if (climbsOut(raw)) return null
        val rel = raw.trimStart('\\', '/').replace('/', '\\')
        val direct = joinFs(projectRoot, rel)
        val folder = projectFolderName(projectRoot)
        val lifted = if (
            folder.isNotEmpty() &&
            (rel.equals(folder, ignoreCase = true) || rel.startsWith(folder + "\\", ignoreCase = true))
        ) {
            val parent = projectRoot.trim().trimEnd('\\', '/').substringBeforeLast('\\')
            if (parent.isNotBlank() && !sameFsPath(parent, projectRoot)) joinFs(parent, rel) else null
        } else {
            null
        }
        when {
            lifted != null && isInsideFsPath(lifted, projectRoot) -> lifted
            else -> direct
        }
    }
    if (!isInsideFsPath(absolute, projectRoot)) return null
    if (!canPreviewInWebView(absolute)) return null
    return absolute
}

private fun isAbsoluteFsPath(path: String): Boolean =
    path.length >= 3 && path[0].isLetter() && path[1] == ':' && (path[2] == '\\' || path[2] == '/')

private fun climbsOut(relative: String): Boolean =
    relative.split('\\', '/').any { it == ".." }

private fun projectFolderName(projectRoot: String): String =
    projectRoot.trim().trimEnd('\\', '/').substringAfterLast('\\').substringAfterLast('/')

private fun joinFs(root: String, relative: String): String =
    root.trim().trimEnd('\\', '/') + "\\" + relative.trimStart('\\', '/')
