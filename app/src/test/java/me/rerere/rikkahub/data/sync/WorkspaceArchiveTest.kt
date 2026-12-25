package me.rerere.rikkahub.data.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class WorkspaceArchiveTest {
    @get:Rule val temporary = TemporaryFolder()
    private val id = "5f224516-b78f-4b3c-a99b-bc8256ac78d5"
    private val root = "workspaces/$id"

    @Test fun archivesOnlyProjectFilesAndEmptyFolders() {
        val files = temporary.newFolder("files")
        File(files, "$root/files/empty").mkdirs()
        File(files, "$root/files/index.html").writeText("offline")
        File(files, "$root/linux/root").mkdirs()
        File(files, "$root/linux/root/config").writeText("should stay local")
        File(files, "$root/tmp").mkdirs()
        File(files, "$root/tmp/install").writeText("temporary")
        val archive = temporary.newFile("backup.zip")
        ZipOutputStream(archive.outputStream()).use { WorkspaceArchive.add(it, files, id) {} }
        ZipFile(archive).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(setOf("$root/files/", "$root/files/empty/", "$root/files/index.html"), names)
            assertTrue(names.all(WorkspaceArchive::accepts))
        }
    }

    @Test fun rejectsTraversalAndOtherStorageAreas() {
        listOf(
            "$root/files/../private", "$root/files/a\\b", "$root/files//file", "$root/linux/root/.ssh/key",
            "workspaces/../files/index.html", "workspaces/unknown/files/index.html", "workspaces/$id/files",
        ).forEach { assertFalse(it, WorkspaceArchive.accepts(it)) }
    }

    @Test fun restoresEmptyProjectsAndNestedFiles() = runBlocking {
        val files = temporary.newFolder("files")
        val pending = PendingRestore(temporary.newFolder("stage"), temporary.newFile("db"), files)
        val stage = pending.createStagingDirectory()
        val project = File(stage, "payload/files/$root/files")
        File(project, "empty").mkdirs()
        File(project, "nested").mkdirs()
        File(project, "nested/index.html").writeText("ok")
        pending.publish(stage)
        assertTrue(pending.apply {})
        assertEquals("ok", File(files, "$root/files/nested/index.html").readText())
        assertTrue(File(files, "$root/files/empty").isDirectory)
    }

    @Test fun rollbackRemovesOnlyNewFoldersAndRestoresExistingFiles() {
        val files = temporary.newFolder("files")
        File(files, "$root/files").mkdirs()
        File(files, "$root/files/index.html").writeText("original")
        val pending = PendingRestore(temporary.newFolder("stage"), temporary.newFile("db"), files)
        val stage = pending.createStagingDirectory()
        File(stage, "settings.json").writeText("{}")
        val project = File(stage, "payload/files/$root/files")
        File(project, "empty").mkdirs()
        File(project, "index.html").writeText("new")
        pending.publish(stage)
        assertThrows(RestoreFailedException::class.java) {
            runBlocking { pending.apply { throw IOException("interrupted") } }
        }
        assertFalse(File(files, "$root/files/empty").exists())
        assertEquals("original", File(files, "$root/files/index.html").readText())
    }
}
