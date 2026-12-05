package ai.grokbuild.phone.net

import org.junit.Assert.assertEquals
import org.junit.Test

class FileSortTest {
    private fun entry(name: String, dir: Boolean, mtimeMs: Long) =
        FsEntry(name = name, path = name, dir = dir, mtimeMs = mtimeMs)

    @Test
    fun nameAscendingKeepsFoldersFirst() {
        val sorted = sortDirEntries(
            listOf(
                entry("b.txt", false, 20),
                entry("a-dir", true, 5),
                entry("a.txt", false, 30),
                entry("m-dir", true, 90),
            ),
            FileSortKey.Name,
            FileSortOrder.Asc,
        )
        assertEquals(listOf("a-dir", "m-dir", "a.txt", "b.txt"), sorted.map { it.name })
    }

    @Test
    fun nameDescendingFlipsInsideEachGroup() {
        val sorted = sortDirEntries(
            listOf(entry("a.txt", false, 1), entry("c-dir", true, 1), entry("b.txt", false, 1)),
            FileSortKey.Name,
            FileSortOrder.Desc,
        )
        assertEquals(listOf("c-dir", "b.txt", "a.txt"), sorted.map { it.name })
    }

    @Test
    fun timeDescendingIsNewestFirstInsideEachGroup() {
        val sorted = sortDirEntries(
            listOf(
                entry("old.txt", false, 10),
                entry("new-dir", true, 50),
                entry("new.txt", false, 40),
                entry("old-dir", true, 5),
            ),
            FileSortKey.Time,
            FileSortOrder.Desc,
        )
        assertEquals(listOf("new-dir", "old-dir", "new.txt", "old.txt"), sorted.map { it.name })
    }

    @Test
    fun sameTimeFallsBackToName() {
        val sorted = sortDirEntries(
            listOf(entry("b.txt", false, 10), entry("a.txt", false, 10)),
            FileSortKey.Time,
            FileSortOrder.Desc,
        )
        assertEquals(listOf("a.txt", "b.txt"), sorted.map { it.name })
    }

    @Test
    fun fileSizeUsesBinaryUnits() {
        assertEquals("", formatFileSize(-1))
        assertEquals("0 B", formatFileSize(0))
        assertEquals("512 B", formatFileSize(512))
        assertEquals("1.5 KB", formatFileSize(1536))
        assertEquals("128 KB", formatFileSize(128L * 1024L))
        assertEquals("1.5 MB", formatFileSize(1536L * 1024L))
        assertEquals("1 GB", formatFileSize(1024L * 1024L * 1024L))
    }
}
