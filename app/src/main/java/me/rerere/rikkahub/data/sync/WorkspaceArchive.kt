package me.rerere.rikkahub.data.sync

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.uuid.Uuid

internal object WorkspaceArchive {
    fun accepts(name: String): Boolean {
        if (!name.startsWith("workspaces/")) return false
        val parts = name.removeSuffix("/").split('/')
        if (parts.size < 3 || parts[2] != "files" || (parts.size == 3 && !name.endsWith('/'))) return false
        if (Uuid.parseOrNull(parts[1])?.toString() != parts[1]) return false
        return parts.none { it.isEmpty() || it == "." || it == ".." || '\\' in it || '\u0000' in it }
    }

    fun add(zip: ZipOutputStream, filesDir: File, root: String, checkActive: () -> Unit) {
        val prefix = "workspaces/$root/files/"
        require(accepts(prefix))
        val files = PendingRestore.resolveInside(filesDir, prefix.dropLast(1))
        if (!files.isDirectory) return
        val tree = files.walkTopDown()
            .onEnter { !Files.isSymbolicLink(it.toPath()) }
            .onFail { _, error -> throw error }
        for (file in tree) {
            checkActive()
            if (Files.isSymbolicLink(file.toPath())) continue
            val name = prefix + file.relativeTo(files).invariantSeparatorsPath
            when {
                file.isDirectory -> zip.putNextEntry(ZipEntry(name.trimEnd('/') + "/"))
                file.isFile -> {
                    require(accepts(name))
                    zip.putNextEntry(ZipEntry(name))
                    file.inputStream().use { it.copyTo(zip) }
                }
                else -> continue
            }
            zip.closeEntry()
        }
    }
}
