package ai.grokbuild.phone.net

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class FileSortKey { Name, Time }

enum class FileSortOrder { Asc, Desc }

/** Folders stay above files. Inside each group, name or time, then name. */
fun sortDirEntries(
    entries: List<FsEntry>,
    key: FileSortKey,
    order: FileSortOrder,
): List<FsEntry> {
    return entries.sortedWith { a, b ->
        if (a.dir != b.dir) {
            if (a.dir) -1 else 1
        } else {
            val raw = when (key) {
                FileSortKey.Name -> a.name.compareTo(b.name, ignoreCase = true)
                FileSortKey.Time -> a.mtimeMs.compareTo(b.mtimeMs)
            }
            val directed = if (order == FileSortOrder.Asc) raw else -raw
            if (directed != 0) directed else a.name.compareTo(b.name, ignoreCase = true)
        }
    }
}

fun formatFileStamp(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    if (ms <= 0L) return ""
    return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(zone).format(Instant.ofEpochMilli(ms))
}

/** Binary units. A missing size stays blank. Zero is a real file. */
fun formatFileSize(bytes: Long): String {
    if (bytes < 0L) return ""
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return sizeUnit(kb, "KB")
    val mb = kb / 1024.0
    if (mb < 1024.0) return sizeUnit(mb, "MB")
    return sizeUnit(mb / 1024.0, "GB")
}

private fun sizeUnit(value: Double, unit: String): String {
    val raw = String.format(Locale.US, "%.1f", value)
    val shown = raw.trimEnd('0').trimEnd('.')
    return "$shown $unit"
}
