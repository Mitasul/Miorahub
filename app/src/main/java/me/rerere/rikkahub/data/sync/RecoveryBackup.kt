package me.rerere.rikkahub.data.sync

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.zip.ZipFile

internal class RecoveryBackup(root: File) {
    val archive = File(root, "before-import.zip")

    fun replace(snapshot: File) {
        try {
            ZipFile(snapshot).use { zip ->
                check(zip.getEntry("settings.json") != null)
                check(zip.getEntry("rikka_hub.db")?.size?.let { it > 0 } == true)
            }
            val parent = requireNotNull(archive.parentFile)
            check(parent.isDirectory || parent.mkdirs()) { "Cannot create recovery backup directory" }
            try {
                Files.move(snapshot.toPath(), archive.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                // cacheDir 与 noBackupFilesDir 跨挂载点时，先在目标同目录落盘同步再原子替换
                val staged = File(parent, "${archive.name}.tmp")
                try {
                    snapshot.inputStream().use { input ->
                        FileOutputStream(staged).use { output ->
                            input.copyTo(output)
                            output.fd.sync()
                        }
                    }
                    Files.move(staged.toPath(), archive.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } finally {
                    staged.delete()
                }
            }
        } finally {
            snapshot.delete()
        }
    }
}
