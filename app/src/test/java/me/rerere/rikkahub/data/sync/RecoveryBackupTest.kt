package me.rerere.rikkahub.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class RecoveryBackupTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun snapshot(database: String?) = temporary.newFile().also { out ->
        ZipOutputStream(out.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("settings.json"))
            zip.write("{}".toByteArray())
            if (database != null) {
                zip.putNextEntry(ZipEntry("rikka_hub.db"))
                zip.write(database.toByteArray())
            }
        }
    }

    @Test fun incompleteSnapshotCannotReplaceTheRecoveryCopy() {
        val recovery = RecoveryBackup(temporary.root)
        recovery.replace(snapshot("old"))
        val broken = snapshot(null)
        assertThrows(IllegalStateException::class.java) { recovery.replace(broken) }
        assertFalse(broken.exists())
        ZipFile(recovery.archive).use { zip ->
            assertEquals("old", zip.getInputStream(zip.getEntry("rikka_hub.db")).reader().readText())
        }
    }
}
