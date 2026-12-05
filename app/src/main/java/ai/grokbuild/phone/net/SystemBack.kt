package ai.grokbuild.phone.net

enum class AppPlace {
    Sessions,
    NewSession,
    Settings,
    Diagnostics,
    Files,
    Chat,
    Preview,
}

sealed class SystemBack {
    data object Stay : SystemBack()
    data object Sessions : SystemBack()
    data object Settings : SystemBack()
    data object LeaveFiles : SystemBack()
    data object ClosePreview : SystemBack()
    data object CloseArchive : SystemBack()
    data class Folder(val path: String) : SystemBack()
}

fun normalizeFsPath(path: String): String =
    path.replace('/', '\\').trim().trimEnd('\\').lowercase()

fun sameFsPath(a: String, b: String): Boolean = normalizeFsPath(a) == normalizeFsPath(b)

/** Strictly below [root]. A sibling with a longer prefix does not count. */
fun isInsideFsPath(path: String, root: String): Boolean {
    val child = normalizeFsPath(path)
    val base = normalizeFsPath(root)
    if (child.isEmpty() || base.isEmpty() || child == base) return false
    return child.startsWith(base + "\\")
}

/**
 * System back never finishes the activity.
 * In the session file manager it walks up to [projectRoot], then leaves for that session's chat.
 * Without a project root it still walks up, then leaves for the previous screen.
 */
fun systemBack(
    place: AppPlace,
    currentPath: String = "",
    parentPath: String? = null,
    projectRoot: String? = null,
    archiveOpen: Boolean = false,
): SystemBack = when (place) {
    AppPlace.Sessions -> if (archiveOpen) SystemBack.CloseArchive else SystemBack.Stay
    AppPlace.NewSession, AppPlace.Chat, AppPlace.Settings -> SystemBack.Sessions
    AppPlace.Diagnostics -> SystemBack.Settings
    AppPlace.Preview -> SystemBack.ClosePreview
    AppPlace.Files -> fileManagerBack(currentPath, parentPath, projectRoot)
}

fun fileManagerBack(currentPath: String, parentPath: String?, projectRoot: String?): SystemBack {
    val up = parentPath?.takeIf { it.isNotBlank() && !sameFsPath(it, currentPath) }
    if (projectRoot.isNullOrBlank()) {
        return if (up != null) SystemBack.Folder(up) else SystemBack.LeaveFiles
    }
    if (!isInsideFsPath(currentPath, projectRoot)) return SystemBack.LeaveFiles
    if (up != null && (sameFsPath(up, projectRoot) || isInsideFsPath(up, projectRoot))) {
        return SystemBack.Folder(up)
    }
    return SystemBack.Folder(projectRoot)
}
