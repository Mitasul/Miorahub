package me.rerere.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class WorkspaceOutputTest {
    @get:Rule val folder = TemporaryFolder()
    private val fs = WorkspaceFileSystem()

    @Test
    fun savingAnotherCopyPreservesEarlierFiles() {
        val root = folder.root
        val first = fs.importBytes(root, "index.html", "初稿".byteInputStream())
        val second = fs.importBytes(root, "index.html", "改稿".byteInputStream())
        assertEquals("index.html", first.path)
        assertEquals("index (1).html", second.path)
        fs.writeText(root, second.path, "终稿", overwrite = true)
        assertEquals("初稿", fs.readText(root, first.path))
        assertEquals("终稿", fs.readText(root, second.path))
        assertThrows(IllegalArgumentException::class.java) { fs.writeText(root, first.path, "", overwrite = false) }
        assertEquals("初稿", fs.readText(root, first.path))
    }

    @Test
    fun interruptedImportLeavesNoPartialFileOrOverwrittenOriginal() {
        val root = folder.root
        fs.importBytes(root, "index.html", "original".byteInputStream())
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("interrupted")
        }
        assertThrows(IOException::class.java) { fs.importBytes(root, "index.html", broken) }
        assertFalse(root.resolve("index (1).html").exists())
        assertEquals("original", fs.readText(root, "index.html"))
    }

    @Test
    fun overwritePreservesExecutableAndPrivateBits() {
        val root = folder.root
        if (Files.getFileAttributeView(root.toPath(), PosixFileAttributeView::class.java) == null) return
        val file = root.resolve("script.sh").toPath()
        val mode = PosixFilePermissions.fromString("rwx------")
        fs.writeText(root, "script.sh", "v1")
        Files.setPosixFilePermissions(file, mode)
        fs.writeText(root, "script.sh", "v2")
        assertEquals(mode, Files.getPosixFilePermissions(file))
        assertEquals("v2", fs.readText(root, "script.sh"))
    }

    @Test
    fun rootAliasesAndSourceParentsCannotBeReplaced() {
        val root = folder.root
        fs.writeText(root, "folder/note.txt", "original")
        listOf("/", "folder/..", "./").forEach { alias ->
            assertThrows(IllegalArgumentException::class.java) { fs.delete(root, alias, recursive = true) }
            assertThrows(IllegalArgumentException::class.java) { fs.move(root, "folder/note.txt", alias, true) }
        }
        listOf("folder", "folder/note.txt").forEach { target ->
            assertThrows(IllegalArgumentException::class.java) { fs.move(root, "folder/note.txt", target, true) }
        }
        assertEquals("original", fs.readText(root, "folder/note.txt"))
    }

    @Test
    fun concurrentImportsReserveSeparateFiles() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val tasks = (1..12).map { value ->
                Callable { fs.importBytes(folder.root, "index.html", "$value".byteInputStream()) }
            }
            val entries = pool.invokeAll(tasks).map { it.get() }
            assertEquals(12, entries.map { it.path }.distinct().size)
            assertEquals((1..12).toList(), entries.map { fs.readText(folder.root, it.path).toInt() })
        } finally {
            pool.shutdownNow()
        }
    }
}
