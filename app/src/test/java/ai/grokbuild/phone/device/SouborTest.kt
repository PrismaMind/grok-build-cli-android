package ai.grokbuild.phone.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SouborTest {
    @Test
    fun kindsAndCapArriveAsArguments() {
        val source = souborSource()
        for (ext in listOf(".mp4", ".mkv", ".webm", ".avi", ".mov", ".zip", ".7z", ".exe", ".dll", ".apk")) {
            assertFalse(source.contains(ext))
        }
        assertFalse(source.contains("67108864"))
        assertFalse(source.contains("mkdir -p"))
        assertFalse(source.contains("\"-p\""))
        val allowed = transfer(
            sample(download = true, fileName = "app.apk", blocked = emptySet(), maxBytes = 100),
            recording(info = PathInfo(directory = false, size = 4), bytes = byteArrayOf(1, 2, 3, 4)),
        )
        assertTrue(allowed.ok)
        val blocked = transfer(
            sample(download = true, fileName = "app.apk", blocked = setOf(".apk"), maxBytes = 100),
            recording(info = PathInfo(directory = false, size = 4), bytes = byteArrayOf(1, 2, 3, 4)),
        )
        assertTrue(blocked.blocked)
        assertFalse(blocked.ok)
        val over = transfer(
            sample(download = true, fileName = "note.txt", blocked = emptySet(), maxBytes = 3),
            recording(info = PathInfo(directory = false, size = 4), bytes = byteArrayOf(1, 2, 3, 4)),
        )
        assertTrue(over.tooBig)
    }

    @Test
    fun aMissingFolderIsNotCreatedAndADirectoryTargetStays() {
        val root = tempRoot()
        val box = File(root, "box")
        box.mkdirs()
        val inner = File(box, "inner.txt")
        val before = "stay".encodeToByteArray()
        inner.writeBytes(before)
        var writes = 0
        val downloadIo = object : TransferIo by disk(root) {
            override fun write(path: String, bytes: ByteArray, limitMs: Long): WriteResult {
                writes += 1
                return WriteResult(ok = true)
            }
        }
        val downloaded = transfer(
            sample(download = true, phonePath = box.path, fileName = "box"),
            downloadIo,
        )
        assertTrue(downloaded.folderTarget)
        assertFalse(downloaded.missing)
        assertEquals(0, writes)
        assertTrue(box.isDirectory)
        assertTrue(inner.readBytes().contentEquals(before))

        val parent = File(root, "soubor-opravy")
        parent.mkdirs()
        val nova = File(parent, "nova")
        var made = 0
        val base = disk(root)
        val createIo = object : TransferIo by base {
            override fun mkdir(path: String): Boolean {
                made += 1
                return base.mkdir(path)
            }
        }
        val created = transfer(
            sample(download = false, folder = nova.path, fileName = "pozdrav.txt"),
            createIo,
        )
        assertTrue(created.ok)
        assertTrue(nova.isDirectory)
        assertEquals(1, made)
        assertTrue(File(nova, "pozdrav.txt").isFile)

        val deep = File(root, "soubor-opravy-neni/hloub")
        var deepMade = 0
        val deepIo = object : TransferIo by base {
            override fun mkdir(path: String): Boolean {
                deepMade += 1
                return false
            }
        }
        val missingParent = transfer(
            sample(download = false, folder = deep.path, fileName = "pozdrav.txt"),
            deepIo,
        )
        assertTrue(missingParent.missingFolder)
        assertFalse(missingParent.ok)
        assertFalse(deep.exists())
        assertFalse(File(root, "soubor-opravy-neni").exists())
        assertEquals(0, deepMade)

        val folder = File(root, "held")
        folder.mkdirs()
        val target = File(folder, "cil")
        target.mkdirs()
        val held = File(target, "inner.txt")
        held.writeBytes(before)
        val run = transfer(
            sample(download = false, folder = folder.path, fileName = "cil"),
            disk(root),
        )
        assertTrue(run.folderTarget)
        assertTrue(target.isDirectory)
        assertTrue(held.readBytes().contentEquals(before))
        assertFalse(File(target, "cil.part").exists())
    }

    @Test
    fun theLimitSleepDoesNotStartTheTransfer() {
        val root = tempRoot()
        val folder = File(root, "box")
        folder.mkdirs()
        val kept = File(folder, "kept.txt")
        val before = "kept".encodeToByteArray()
        kept.writeBytes(before)
        var reads = 0
        var writes = 0
        var receives = 0
        var sends = 0
        val io = object : TransferIo by disk(root) {
            override fun sleep(seconds: Int, limitMs: Long) = true
            override fun read(path: String, limitMs: Long): IoBytes {
                reads += 1
                return IoBytes()
            }
            override fun receive(maxBytes: Long): IoBytes {
                receives += 1
                return IoBytes()
            }
            override fun write(path: String, bytes: ByteArray, limitMs: Long): WriteResult {
                writes += 1
                return WriteResult(ok = true)
            }
            override fun send(bytes: ByteArray): Boolean {
                sends += 1
                return true
            }
        }
        val run = transfer(sample(download = false, folder = folder.path, fileName = "kept.txt", waitSeconds = 8), io)
        assertTrue(run.timedOut)
        assertEquals(0, reads)
        assertEquals(0, writes)
        assertEquals(0, receives)
        assertEquals(0, sends)
        assertTrue(kept.readBytes().contentEquals(before))
    }

    @Test
    fun aTimedOutWriteDeletesThePartialFile() {
        val root = tempRoot()
        val folder = File(root, "box")
        folder.mkdirs()
        val part = File(folder, "a.txt.part")
        val dest = File(folder, "a.txt")
        val io = object : TransferIo by disk(root) {
            override fun receive(maxBytes: Long) = IoBytes(bytes = byteArrayOf(1, 2, 3))
            override fun write(path: String, bytes: ByteArray, limitMs: Long): WriteResult {
                part.writeBytes(bytes)
                dest.writeBytes(byteArrayOf(9))
                return WriteResult(ok = false, timedOut = true, startedDest = true)
            }
        }
        val run = transfer(sample(download = false, folder = folder.path, fileName = "a.txt"), io)
        assertTrue(run.timedOut)
        assertFalse(part.exists())
        assertFalse(dest.exists())
    }

    @Test
    fun thePhoneResultCarriesFlagsAndNoSentence() {
        val json = souborWire("7", SouborRun(ok = true, remotePath = "/data/local/tmp/a.txt", length = 4))
        val text = json.toString()
        assertFalse(text.contains("Soubor je"))
        assertEquals(true, json.getBoolean("ok"))
        assertEquals("/data/local/tmp/a.txt", json.getString("remotePath"))
        assertEquals(4, json.getLong("length"))
    }

    private fun sample(
        download: Boolean,
        fileName: String = "note.txt",
        folder: String = "/data/local/tmp/box",
        blocked: Collection<String> = emptySet(),
        maxBytes: Long = 100,
        waitSeconds: Int = 0,
        phonePath: String? = null,
    ) = SouborRequest(
        download = download,
        binderUp = true,
        limitSeconds = 300,
        waitSeconds = waitSeconds,
        maxBytes = maxBytes,
        blockedExt = blocked,
        phonePath = phonePath ?: "/data/local/tmp/$fileName",
        fileName = fileName,
        folderPath = folder,
    )

    private fun recording(info: PathInfo?, bytes: ByteArray) = object : TransferIo {
        override fun sleep(seconds: Int, limitMs: Long) = false
        override fun inspect(path: String) = info
        override fun read(path: String, limitMs: Long) = IoBytes(bytes = bytes)
        override fun receive(maxBytes: Long) = IoBytes(bytes = bytes)
        override fun write(path: String, bytes: ByteArray, limitMs: Long) = WriteResult(ok = true)
        override fun rename(from: String, to: String, limitMs: Long) = true
        override fun remove(path: String) = Unit
        override fun send(bytes: ByteArray) = true
        override fun mkdir(path: String) = false
    }

    private fun disk(root: File) = object : TransferIo {
        override fun sleep(seconds: Int, limitMs: Long) = false
        override fun inspect(path: String): PathInfo? {
            val file = File(path)
            if (!file.exists()) return null
            return PathInfo(directory = file.isDirectory, size = file.length())
        }
        override fun read(path: String, limitMs: Long): IoBytes {
            val file = File(path)
            if (!file.isFile) return IoBytes()
            return IoBytes(bytes = file.readBytes())
        }
        override fun receive(maxBytes: Long) = IoBytes(bytes = byteArrayOf(1))
        override fun write(path: String, bytes: ByteArray, limitMs: Long): WriteResult {
            val file = File(path)
            val parent = file.parentFile
            if (parent == null || !parent.isDirectory) return WriteResult(ok = false)
            file.writeBytes(bytes)
            return WriteResult(ok = true)
        }
        override fun rename(from: String, to: String, limitMs: Long): Boolean {
            val dest = File(to)
            if (dest.exists() && dest.isDirectory) return false
            if (dest.exists()) dest.delete()
            return File(from).renameTo(dest)
        }
        override fun remove(path: String) {
            File(path).delete()
        }
        override fun send(bytes: ByteArray) = true
        override fun mkdir(path: String): Boolean {
            val file = File(path)
            val parent = file.parentFile
            if (parent == null || !parent.isDirectory) return false
            return file.mkdir()
        }
    }

    private fun tempRoot(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "soubor-" + System.nanoTime())
        dir.mkdirs()
        return dir
    }

    private fun souborSource(): String {
        val candidates = listOf(
            File("src/main/java/ai/grokbuild/phone/device/Soubor.kt"),
            File("app/src/main/java/ai/grokbuild/phone/device/Soubor.kt"),
        )
        return candidates.first { it.isFile }.readText()
    }
}
