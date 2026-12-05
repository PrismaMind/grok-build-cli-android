package ai.grokbuild.phone.net

/** Newest sessions kept on a collapsed project. A live one past this stays visible. */
const val PROJECT_PREVIEW = 5

data class ProjectSection(
    val key: String,
    val title: String,
    val count: Int,
    val lastActionAt: String,
    val working: Boolean,
    val compacting: Boolean,
    val shown: List<SessionInfo>,
    val hiddenCount: Int,
    val expanded: Boolean,
)

/**
 * Groups a newest-first session list by cwd.
 * Group order is the first time each cwd appears. Order inside a group stays as given.
 * A collapsed group keeps [limit] newest rows, plus any later row that is still working or compacting.
 */
fun projectSections(
    sessions: List<SessionInfo>,
    expanded: Set<String>,
    limit: Int = PROJECT_PREVIEW,
): List<ProjectSection> {
    if (sessions.isEmpty()) return emptyList()
    val groups = LinkedHashMap<String, MutableList<SessionInfo>>()
    for (session in sessions) {
        groups.getOrPut(normalizeFsPath(session.cwd)) { mutableListOf() }.add(session)
    }
    val drafts = groups.map { (key, rows) -> ProjectDraft(key, rows) }
    val titles = projectTitles(drafts)
    return drafts.mapIndexed { index, draft ->
        val open = draft.key in expanded && draft.rows.size > limit
        val shown = if (open) draft.rows else previewRows(draft.rows, limit)
        val newest = draft.rows.first()
        ProjectSection(
            key = draft.key,
            title = titles[index],
            count = draft.rows.size,
            lastActionAt = newest.lastActionAt.ifBlank { newest.updatedAt },
            working = draft.rows.any { it.working },
            compacting = draft.rows.any { it.compacting },
            shown = shown,
            hiddenCount = draft.rows.size - shown.size,
            expanded = open,
        )
    }
}

private data class ProjectDraft(val key: String, val rows: List<SessionInfo>)

private fun previewRows(rows: List<SessionInfo>, limit: Int): List<SessionInfo> {
    if (rows.size <= limit) return rows
    val head = rows.take(limit)
    val seen = head.mapTo(HashSet()) { it.id }
    val pinned = rows.drop(limit).filter { (it.working || it.compacting) && it.id !in seen }
    return if (pinned.isEmpty()) head else head + pinned
}

private fun projectTitles(drafts: List<ProjectDraft>): List<String> {
    val bases = drafts.map { projectBase(it.rows.first()) }
    val baseCount = HashMap<String, Int>()
    for (base in bases) {
        val fold = base.lowercase()
        baseCount[fold] = (baseCount[fold] ?: 0) + 1
    }
    val titled = drafts.mapIndexed { index, draft ->
        val base = bases[index]
        if ((baseCount[base.lowercase()] ?: 0) <= 1) base
        else {
            val parent = projectParent(draft.rows.first().cwd)
            if (parent.isEmpty()) base else "$base · $parent"
        }
    }
    val titleCount = HashMap<String, Int>()
    for (title in titled) {
        val fold = title.lowercase()
        titleCount[fold] = (titleCount[fold] ?: 0) + 1
    }
    return titled.mapIndexed { index, title ->
        if ((titleCount[title.lowercase()] ?: 0) <= 1) title
        else drafts[index].rows.first().cwd.trim().ifBlank { title }
    }
}

private fun projectBase(session: SessionInfo): String {
    val named = session.folder.trim()
    if (named.isNotEmpty()) return named
    return pathParts(session.cwd).lastOrNull().orEmpty().ifBlank { "No folder" }
}

private fun projectParent(cwd: String): String {
    val parts = pathParts(cwd)
    if (parts.size < 2) return ""
    return parts[parts.size - 2]
}

private fun pathParts(cwd: String): List<String> =
    cwd.replace('/', '\\').trim().trim('\\').split('\\').filter { it.isNotEmpty() }
