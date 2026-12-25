package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PhoneFilesToolsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createEngine(root: File): PhoneFilesEngine =
        PhoneFilesEngine(rootProvider = { root }, hasPermission = { true })

    @Test
    fun protectedRootAndSystemDirectoriesCannotBeDeletedOrMoved() = runTest {
        val root = tempFolder.newFolder("sdcard")
        File(root, "DCIM/Camera").mkdirs()
        File(root, "DCIM/Camera/IMG_001.jpg").writeText("photo")
        File(root, "Download").mkdirs()
        File(root, "Android/data/com.example").mkdirs()
        val engine = createEngine(root)

        assertTrue(runCatching { engine.deleteToTrash(listOf("/sdcard")) }.isFailure)
        assertTrue(runCatching { engine.deleteToTrash(listOf("/sdcard/DCIM")) }.isFailure)
        assertTrue(runCatching { engine.deleteToTrash(listOf("/sdcard/DCIM/Camera")) }.isFailure)
        assertTrue(runCatching { engine.deleteToTrash(listOf("/sdcard/Download")) }.isFailure)
        assertTrue(runCatching { engine.deleteToTrash(listOf("/sdcard/Android/data/com.example")) }.isFailure)
        assertTrue(
            runCatching {
                engine.moveFiles(listOf(PhoneFilesEngine.MoveRequest("/sdcard/DCIM", "/sdcard/BackupDCIM")))
            }.isFailure
        )
        assertTrue(File(root, "DCIM/Camera/IMG_001.jpg").exists())
    }

    @Test
    fun deleteMovesToRecycleBinAndSupportsRestoreAndPermanentEmpty() = runTest {
        val root = tempFolder.newFolder("sdcard")
        val downloadDir = File(root, "Download").apply { mkdirs() }
        val apkFile = File(downloadDir, "old_installer.apk").apply { writeText("apk-payload-12345") }
        val engine = createEngine(root)

        val trashed = engine.deleteToTrash(listOf("/sdcard/Download/old_installer.apk"))
        assertEquals(1, trashed.size)
        assertFalse(apkFile.exists())
        assertTrue(File(root, ".MiorahubTrash/.nomedia").exists())

        val listed = engine.listTrash()
        assertEquals(1, listed.size)
        assertEquals("Download/old_installer.apk", listed.single().originalPath)

        val restored = engine.restoreFromTrash(listOf(listed.single().id))
        assertEquals(1, restored.size)
        assertTrue(apkFile.exists())
        assertEquals("apk-payload-12345", apkFile.readText())
        assertTrue(engine.listTrash().isEmpty())

        val trashedAgain = engine.deleteToTrash(listOf("Download/old_installer.apk"))
        val (deletedCount, freedBytes) = engine.emptyTrash(emptyAll = true)
        assertEquals(1, deletedCount)
        assertEquals(trashedAgain.single().sizeBytes, freedBytes)
        assertTrue(engine.listTrash().isEmpty())
    }

    @Test
    fun junkAndDuplicateScannersIdentifyInstallersTempFilesEmptyFoldersAndDuplicates() = runTest {
        val root = tempFolder.newFolder("sdcard")
        File(root, "Download").mkdirs()
        File(root, "Download/setup.apk").writeBytes(ByteArray(2048) { 7 })
        File(root, "Download/cache.tmp").writeBytes(ByteArray(1024) { 3 })
        File(root, "Download/EmptySubfolder").mkdirs()

        val dupPayload = ByteArray(150 * 1024) { (it % 97).toByte() }
        File(root, "Download/doc.pdf").writeBytes(dupPayload)
        File(root, "Download/doc_copy.pdf").writeBytes(dupPayload)

        val engine = createEngine(root)
        val junk = engine.scanStorage(mode = "junk")
        assertEquals(1, junk.getValue("apkInstallerCount").jsonPrimitive.int)
        assertEquals(1, junk.getValue("tempOrLogCount").jsonPrimitive.int)
        assertEquals(1, junk.getValue("emptyFolderCount").jsonPrimitive.int)

        val dups = engine.scanStorage(mode = "duplicates", minSizeMb = 0.1)
        val groups = dups.getValue("groups").jsonArray
        assertEquals(1, groups.size)
        assertEquals(2, groups.single().jsonObject.getValue("count").jsonPrimitive.int)
    }
}
