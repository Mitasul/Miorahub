package me.rerere.rikkahub.data.ai.tools.local

import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.sharedStorageRoot
import me.rerere.rikkahub.utils.hasAllFilesAccessPermission
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

const val PHONE_SCAN_STORAGE_TOOL = "phone_scan_storage"
const val PHONE_LIST_FILES_TOOL = "phone_list_files"
const val PHONE_SEARCH_FILES_TOOL = "phone_search_files"
const val PHONE_READ_FILE_TOOL = "phone_read_file"
const val PHONE_LIST_TRASH_TOOL = "phone_list_trash"
const val PHONE_MKDIR_TOOL = "phone_mkdir"
const val PHONE_MOVE_FILES_TOOL = "phone_move_files"
const val PHONE_DELETE_FILES_TOOL = "phone_delete_files"
const val PHONE_RESTORE_TRASH_TOOL = "phone_restore_trash"
const val PHONE_EMPTY_TRASH_TOOL = "phone_empty_trash"

internal const val PHONE_TRASH_DIR_NAME = ".MiorahubTrash"
private const val PHONE_TRASH_INDEX_FILE = "index.json"
private const val MAX_BATCH_MUTATION_ITEMS = 50
private const val MAX_NON_EMPTY_DIR_DELETE_FILES = 30
private const val MAX_NON_EMPTY_DIR_DELETE_BYTES = 500L * 1024 * 1024
private const val MAX_READ_TEXT_BYTES = 64 * 1024
private const val MAX_SCAN_VISITED_FILES = 40_000

private val SHARED_ALIASES = listOf("/sdcard", "/mnt/sdcard", "/storage/self/primary")

/** 禁止删除或整体移走的系统/用户一级核心目录（允许在其内部操作普通文件，Android 目录除外） */
private val PROTECTED_DIRECTORIES = setOf(
    "android",
    "dcim",
    "dcim/camera",
    "dcim/screenshots",
    "pictures",
    "pictures/screenshots",
    "movies",
    "music",
    "download",
    "downloads",
    "documents",
    "alarms",
    "audiobooks",
    "notifications",
    "podcasts",
    "recordings",
    "ringtones",
    "tencent",
)

private val JUNK_INSTALLER_EXTS = setOf("apk", "apks", "xapk")
private val JUNK_TEMP_EXTS = setOf("tmp", "temp", "log", "bak", "old", "crdownload", "part", "download")

@Serializable
data class PhoneTrashEntry(
    val id: String,
    val originalPath: String,
    val storedName: String,
    val sizeBytes: Long,
    val isDirectory: Boolean,
    val deletedAt: Long,
)

fun formatPhoneFileSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f GB", gb)
}

/**
 * 手机共享存储安全文件引擎：
 * - 严格限制在共享存储根目录内，拒绝软链接越界；
 * - 完全隔离 `/Android`（应用私有 data/obb/media）与 `.MiorahubTrash`；
 * - 禁止删除或整体移走相册、下载、文档等一级核心根目录及相机目录整删；
 * - 删除操作一律移入 `.MiorahubTrash` 回收站并记录原路径，支持随时恢复或确认后永久清空。
 */
class PhoneFilesEngine(
    private val rootProvider: () -> File = { File(sharedStorageRoot()) },
    private val hasPermission: () -> Boolean = ::hasAllFilesAccessPermission,
) {
    private val trashMutex = Mutex()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    fun requireAccess(): File {
        check(hasPermission()) {
            "未授予「所有文件访问权限」。请在工作模式「＋ → 允许访问全部手机文件」中点击授权后再试。"
        }
        val root = rootProvider().canonicalFile
        check(root.exists() && root.isDirectory) { "手机共享存储目录不可用: ${root.path}" }
        return root
    }

    /** 将用户输入或模型传入的路径规范化为相对于共享存储根目录的相对路径（根目录自身返回 ""） */
    fun normalizeRelativePath(root: File, rawInput: String): String {
        val trimmed = rawInput.trim().replace('\\', '/')
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "/") return ""

        val rootAbs = root.absolutePath.replace('\\', '/').trimEnd('/')
        val rootCanon = root.canonicalPath.replace('\\', '/').trimEnd('/')

        val stripped = when {
            trimmed == rootCanon -> ""
            trimmed.startsWith("$rootCanon/") -> trimmed.removePrefix("$rootCanon/")
            trimmed == rootAbs -> ""
            trimmed.startsWith("$rootAbs/") -> trimmed.removePrefix("$rootAbs/")
            else -> {
                val aliasHit = SHARED_ALIASES.firstNotNullOfOrNull { alias ->
                    when {
                        trimmed == alias -> ""
                        trimmed.startsWith("$alias/") -> trimmed.removePrefix("$alias/")
                        else -> null
                    }
                }
                aliasHit ?: trimmed.trimStart('/')
            }
        }

        val segments = mutableListOf<String>()
        for (part in stripped.split('/')) {
            if (part.isEmpty() || part == ".") continue
            require(part != "..") { "路径不允许包含 '..': $rawInput" }
            segments.add(part)
        }
        return segments.joinToString("/")
    }

    fun resolveInsideRoot(root: File, rawInput: String): Pair<String, File> {
        val rel = normalizeRelativePath(root, rawInput)
        val target = if (rel.isEmpty()) root else File(root, rel)
        // 检查已存在祖先及目标不通过软链接跳出 root
        var cursor: File? = target
        while (cursor != null && !cursor.exists()) {
            cursor = cursor.parentFile
        }
        if (cursor != null) {
            val canon = cursor.canonicalFile
            val rootPath = root.canonicalPath
            val canonPath = canon.path
            require(canonPath == rootPath || canonPath.startsWith("$rootPath${File.separator}")) {
                "路径超出手机共享存储范围: $rawInput"
            }
        }
        if (target.exists()) {
            require(!Files.isSymbolicLink(target.toPath())) { "拒绝操作软链接路径: $rawInput" }
            val canonPath = target.canonicalPath
            val rootPath = root.canonicalPath
            require(canonPath == rootPath || canonPath.startsWith("$rootPath${File.separator}")) {
                "路径超出手机共享存储范围: $rawInput"
            }
        }
        return rel to target
    }

    fun isRestrictedSubtree(relPath: String): Boolean {
        val lower = relPath.lowercase(Locale.ROOT)
        return lower == "android" ||
            lower.startsWith("android/") ||
            lower == PHONE_TRASH_DIR_NAME.lowercase(Locale.ROOT) ||
            lower.startsWith("${PHONE_TRASH_DIR_NAME.lowercase(Locale.ROOT)}/")
    }

    fun isProtectedDirectory(relPath: String): Boolean {
        if (relPath.isEmpty()) return true
        return relPath.lowercase(Locale.ROOT) in PROTECTED_DIRECTORIES
    }

    private fun requireMutableTarget(relPath: String, allowDirectorySelf: Boolean) {
        require(relPath.isNotEmpty()) { "禁止直接修改或删除手机存储根目录" }
        require(!isRestrictedSubtree(relPath)) {
            "安全限制：禁止访问或修改系统应用数据目录 (/Android) 与回收站内部目录 ($relPath)"
        }
        if (!allowDirectorySelf) {
            require(!isProtectedDirectory(relPath)) {
                "安全限制：禁止删除或整体移动系统核心/相册根目录 ($relPath)，请仅操作目录内的具体文件"
            }
        }
    }

    private fun ensureTrashDir(root: File): File {
        val dir = File(root, PHONE_TRASH_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val nomedia = File(dir, ".nomedia")
        if (!nomedia.exists()) runCatching { nomedia.createNewFile() }
        return dir
    }

    private fun readTrashIndexUnlocked(trashDir: File): List<PhoneTrashEntry> {
        val indexFile = File(trashDir, PHONE_TRASH_INDEX_FILE)
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<List<PhoneTrashEntry>>(indexFile.readText(StandardCharsets.UTF_8))
        }.getOrDefault(emptyList())
            .filter { File(trashDir, it.storedName).exists() }
    }

    private fun writeTrashIndexUnlocked(trashDir: File, entries: List<PhoneTrashEntry>) {
        val indexFile = File(trashDir, PHONE_TRASH_INDEX_FILE)
        val tmp = File(trashDir, "$PHONE_TRASH_INDEX_FILE.tmp")
        tmp.writeText(json.encodeToString(entries), StandardCharsets.UTF_8)
        if (!tmp.renameTo(indexFile)) {
            indexFile.writeText(json.encodeToString(entries), StandardCharsets.UTF_8)
            tmp.delete()
        }
    }

    suspend fun listTrash(): List<PhoneTrashEntry> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()
        val root = runCatching { rootProvider().canonicalFile }.getOrNull() ?: return@withContext emptyList()
        val trashDir = File(root, PHONE_TRASH_DIR_NAME)
        if (!trashDir.isDirectory) return@withContext emptyList()
        trashMutex.withLock {
            readTrashIndexUnlocked(trashDir).sortedByDescending { it.deletedAt }
        }
    }

    /** 供 UI 审批卡片在执行前预览真实文件大小与合法性 */
    fun previewPathSize(rawInput: String): Pair<String, Long?> {
        if (!hasPermission()) return rawInput to null
        return runCatching {
            val root = rootProvider().canonicalFile
            val (rel, file) = resolveInsideRoot(root, rawInput)
            val display = if (rel.isEmpty()) "/" else "/sdcard/$rel"
            if (!file.exists()) display to null else display to computeSizeBounded(file, maxFiles = 2_000).first
        }.getOrElse { rawInput to null }
    }

    suspend fun deleteToTrash(rawPaths: List<String>): List<PhoneTrashEntry> = withContext(Dispatchers.IO) {
        val root = requireAccess()
        require(rawPaths.isNotEmpty()) { "paths 不能为空" }
        require(rawPaths.size <= MAX_BATCH_MUTATION_ITEMS) {
            "单次最多清理 $MAX_BATCH_MUTATION_ITEMS 项，请分批操作以便核对确认"
        }

        val resolvedTargets = rawPaths.distinct().map { raw ->
            val (rel, file) = resolveInsideRoot(root, raw)
            requireMutableTarget(rel, allowDirectorySelf = false)
            require(file.exists()) { "文件或目录不存在: /sdcard/$rel" }
            if (file.isDirectory) {
                val lower = rel.lowercase(Locale.ROOT)
                require(!lower.startsWith("dcim/camera/")) {
                    "安全限制：禁止整目录删除相机相册子目录 (/sdcard/$rel)，请仅指定具体文件"
                }
                val (bytes, count) = computeSizeBounded(file, maxFiles = MAX_NON_EMPTY_DIR_DELETE_FILES + 5)
                require(count <= MAX_NON_EMPTY_DIR_DELETE_FILES && bytes <= MAX_NON_EMPTY_DIR_DELETE_BYTES) {
                    "安全限制：文件夹 /sdcard/$rel 内含较多文件（>${MAX_NON_EMPTY_DIR_DELETE_FILES} 个或超 500MB），禁止直接整目录删除，请先列出并指定具体待删文件"
                }
            }
            rel to file
        }

        trashMutex.withLock {
            val trashDir = ensureTrashDir(root)
            val current = readTrashIndexUnlocked(trashDir).toMutableList()
            val moved = mutableListOf<PhoneTrashEntry>()
            val stampFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

            for ((rel, file) in resolvedTargets) {
                if (!file.exists()) continue
                val isDir = file.isDirectory
                val (sizeBytes, _) = computeSizeBounded(file, maxFiles = 2_000)
                val now = System.currentTimeMillis()
                val shortId = "${stampFormat.format(Date(now))}_${UUID.randomUUID().toString().take(6)}"
                val safeBaseName = file.name.replace(Regex("[^a-zA-Z0-9._\\-\\u4e00-\\u9fa5]"), "_").take(60)
                val storedName = "${shortId}_$safeBaseName"
                val dest = File(trashDir, storedName)
                check(moveAcrossOrRename(file, dest)) { "无法移入回收站: /sdcard/$rel" }
                val entry = PhoneTrashEntry(
                    id = shortId,
                    originalPath = rel,
                    storedName = storedName,
                    sizeBytes = sizeBytes,
                    isDirectory = isDir,
                    deletedAt = now,
                )
                current.add(entry)
                moved.add(entry)
            }
            writeTrashIndexUnlocked(trashDir, current)
            moved
        }
    }

    suspend fun restoreFromTrash(ids: List<String>, restoreAll: Boolean = false): List<PhoneTrashEntry> =
        withContext(Dispatchers.IO) {
            val root = requireAccess()
            trashMutex.withLock {
                val trashDir = ensureTrashDir(root)
                val current = readTrashIndexUnlocked(trashDir).toMutableList()
                val targets = if (restoreAll) current.toList() else current.filter { it.id in ids.toSet() }
                val restored = mutableListOf<PhoneTrashEntry>()

                for (entry in targets) {
                    val src = File(trashDir, entry.storedName)
                    if (!src.exists()) {
                        current.removeAll { it.id == entry.id }
                        continue
                    }
                    val (_, originalFile) = resolveInsideRoot(root, entry.originalPath)
                    originalFile.parentFile?.mkdirs()
                    val finalDest = if (!originalFile.exists()) {
                        originalFile
                    } else {
                        numberedFallbackFile(originalFile)
                    }
                    if (moveAcrossOrRename(src, finalDest)) {
                        current.removeAll { it.id == entry.id }
                        restored.add(entry.copy(originalPath = normalizeRelativePath(root, finalDest.absolutePath)))
                    }
                }
                writeTrashIndexUnlocked(trashDir, current)
                restored
            }
        }

    suspend fun emptyTrash(ids: List<String> = emptyList(), emptyAll: Boolean = false): Pair<Int, Long> =
        withContext(Dispatchers.IO) {
            val root = requireAccess()
            trashMutex.withLock {
                val trashDir = ensureTrashDir(root)
                val current = readTrashIndexUnlocked(trashDir).toMutableList()
                val targets = if (emptyAll || ids.isEmpty()) {
                    if (!emptyAll && ids.isEmpty()) emptyList() else current.toList()
                } else {
                    val idSet = ids.toSet()
                    current.filter { it.id in idSet }
                }
                var deletedCount = 0
                var freedBytes = 0L
                for (entry in targets) {
                    val stored = File(trashDir, entry.storedName)
                    val ok = if (!stored.exists()) {
                        true
                    } else if (stored.isDirectory) {
                        stored.deleteRecursively()
                    } else {
                        stored.delete()
                    }
                    if (ok) {
                        deletedCount++
                        freedBytes += entry.sizeBytes
                        current.removeAll { it.id == entry.id }
                    }
                }
                writeTrashIndexUnlocked(trashDir, current)
                deletedCount to freedBytes
            }
        }

    suspend fun createDirectory(rawPath: String): String = withContext(Dispatchers.IO) {
        val root = requireAccess()
        val (rel, dir) = resolveInsideRoot(root, rawPath)
        requireMutableTarget(rel, allowDirectorySelf = true)
        check(dir.isDirectory || dir.mkdirs()) { "创建文件夹失败: /sdcard/$rel" }
        "/sdcard/$rel"
    }

    data class MoveRequest(val source: String, val target: String)
    data class MoveOutcome(val source: String, val target: String, val sizeBytes: Long)

    suspend fun moveFiles(moves: List<MoveRequest>, overwrite: Boolean = false): List<MoveOutcome> =
        withContext(Dispatchers.IO) {
            val root = requireAccess()
            require(moves.isNotEmpty()) { "moves 不能为空" }
            require(moves.size <= MAX_BATCH_MUTATION_ITEMS) {
                "单次最多移动 $MAX_BATCH_MUTATION_ITEMS 项，请分批操作以便核对确认"
            }

            val validated = moves.map { req ->
                val (srcRel, srcFile) = resolveInsideRoot(root, req.source)
                val (dstRel, dstFile) = resolveInsideRoot(root, req.target)
                requireMutableTarget(srcRel, allowDirectorySelf = false)
                requireMutableTarget(dstRel, allowDirectorySelf = true)
                require(srcFile.exists()) { "源文件不存在: /sdcard/$srcRel" }
                require(srcRel != dstRel) { "源路径与目标路径相同: /sdcard/$srcRel" }
                if (srcFile.isDirectory) {
                    require(!dstRel.startsWith("$srcRel/")) { "不能将文件夹移动到其自身子目录中: /sdcard/$srcRel" }
                }
                if (dstFile.exists() && !overwrite) {
                    error("目标文件已存在（未开启 overwrite）: /sdcard/$dstRel")
                }
                Triple(srcRel to srcFile, dstRel to dstFile, computeSizeBounded(srcFile, maxFiles = 2_000).first)
            }

            validated.map { (srcPair, dstPair, sizeBytes) ->
                val (srcRel, srcFile) = srcPair
                val (dstRel, dstFile) = dstPair
                if (dstFile.exists() && overwrite) {
                    require(!dstFile.isDirectory) { "目标已存在且为文件夹，拒绝覆盖: /sdcard/$dstRel" }
                    // 被覆盖文件同样先保护性移入回收站，避免误覆盖丢数据
                    deleteToTrash(listOf(dstRel))
                }
                dstFile.parentFile?.mkdirs()
                check(moveAcrossOrRename(srcFile, dstFile)) {
                    "移动失败: /sdcard/$srcRel -> /sdcard/$dstRel"
                }
                MoveOutcome("/sdcard/$srcRel", "/sdcard/$dstRel", sizeBytes)
            }
        }

    suspend fun listDirectory(
        rawPath: String,
        sortBy: String = "name",
        includeHidden: Boolean = false,
        limit: Int = 100,
    ): JsonObject = withContext(Dispatchers.IO) {
        val root = requireAccess()
        val (rel, dir) = resolveInsideRoot(root, rawPath)
        if (rel.isNotEmpty()) {
            require(!isRestrictedSubtree(rel)) { "安全限制：禁止访问 /Android 或回收站内部原始目录" }
        }
        require(dir.exists()) { "目录不存在: /sdcard/$rel" }
        require(dir.isDirectory) { "路径不是文件夹: /sdcard/$rel" }

        val allChildren = dir.listFiles().orEmpty().filter { child ->
            val childRel = if (rel.isEmpty()) child.name else "$rel/${child.name}"
            !isRestrictedSubtree(childRel) &&
                !Files.isSymbolicLink(child.toPath()) &&
                (includeHidden || !child.name.startsWith("."))
        }

        val sorted = when (sortBy.lowercase(Locale.ROOT)) {
            "size" -> allChildren.sortedWith(compareByDescending<File> { if (it.isFile) it.length() else -1L }.thenBy { it.name.lowercase() })
            "time" -> allChildren.sortedByDescending { it.lastModified() }
            else -> allChildren.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
        }

        val cappedLimit = limit.coerceIn(1, 300)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        buildJsonObject {
            put("directory", if (rel.isEmpty()) "/sdcard" else "/sdcard/$rel")
            put("totalEntries", allChildren.size)
            put("truncated", allChildren.size > cappedLimit)
            put("entries", buildJsonArray {
                sorted.take(cappedLimit).forEach { f ->
                    val fRel = if (rel.isEmpty()) f.name else "$rel/${f.name}"
                    val size = if (f.isFile) f.length() else 0L
                    add(buildJsonObject {
                        put("path", "/sdcard/$fRel")
                        put("name", f.name)
                        put("isDirectory", f.isDirectory)
                        if (f.isFile) {
                            put("sizeBytes", size)
                            put("size", formatPhoneFileSize(size))
                        }
                        put("modifiedAt", fmt.format(Date(f.lastModified())))
                    })
                }
            })
        }
    }

    suspend fun searchFiles(
        query: String,
        rawPath: String = "",
        extensions: Set<String> = emptySet(),
        limit: Int = 50,
    ): JsonArray = withContext(Dispatchers.IO) {
        val root = requireAccess()
        val (baseRel, baseDir) = resolveInsideRoot(root, rawPath)
        if (baseRel.isNotEmpty()) require(!isRestrictedSubtree(baseRel)) { "禁止搜索系统受限目录" }
        if (!baseDir.isDirectory) return@withContext buildJsonArray {}

        val needle = query.trim().lowercase(Locale.ROOT)
        val normExts = extensions.map { it.trim().trimStart('.').lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        val maxHits = limit.coerceIn(1, 200)
        val hits = mutableListOf<File>()
        var visited = 0

        fun walkDir(dir: File) {
            if (hits.size >= maxHits || visited >= MAX_SCAN_VISITED_FILES) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (hits.size >= maxHits || visited >= MAX_SCAN_VISITED_FILES) return
                if (Files.isSymbolicLink(child.toPath())) continue
                val rel = normalizeRelativePath(root, child.absolutePath)
                if (isRestrictedSubtree(rel)) continue
                visited++
                val nameLower = child.name.lowercase(Locale.ROOT)
                val extOk = normExts.isEmpty() || (!child.isDirectory && child.extension.lowercase(Locale.ROOT) in normExts)
                val queryOk = needle.isEmpty() || nameLower.contains(needle)
                if (extOk && queryOk) {
                    hits.add(child)
                }
                if (child.isDirectory && !child.name.startsWith(".")) {
                    walkDir(child)
                }
            }
        }

        walkDir(baseDir)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        buildJsonArray {
            hits.forEach { f ->
                val rel = normalizeRelativePath(root, f.absolutePath)
                val len = if (f.isFile) f.length() else 0L
                add(buildJsonObject {
                    put("path", "/sdcard/$rel")
                    put("isDirectory", f.isDirectory)
                    if (f.isFile) {
                        put("sizeBytes", len)
                        put("size", formatPhoneFileSize(len))
                    }
                    put("modifiedAt", fmt.format(Date(f.lastModified())))
                })
            }
        }
    }

    suspend fun readTextFile(rawPath: String): JsonObject = withContext(Dispatchers.IO) {
        val root = requireAccess()
        val (rel, file) = resolveInsideRoot(root, rawPath)
        require(rel.isNotEmpty() && !isRestrictedSubtree(rel)) { "禁止读取该路径: $rawPath" }
        require(file.isFile) { "文件不存在或不是普通文件: /sdcard/$rel" }
        val totalLen = file.length()
        val toRead = minOf(totalLen, MAX_READ_TEXT_BYTES.toLong()).toInt()
        val buf = ByteArray(toRead)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < toRead) {
                val n = input.read(buf, offset, toRead - offset)
                if (n <= 0) break
                offset += n
            }
        }
        // 简单二进制检测：前 4KB 出现 NUL 字节视为二进制文件
        val sampleEnd = minOf(buf.size, 4096)
        for (i in 0 until sampleEnd) {
            require(buf[i] != 0.toByte()) { "文件为二进制格式，不支持按文本读取: /sdcard/$rel (${formatPhoneFileSize(totalLen)})" }
        }
        val text = String(buf, StandardCharsets.UTF_8)
        buildJsonObject {
            put("path", "/sdcard/$rel")
            put("sizeBytes", totalLen)
            put("truncated", totalLen > MAX_READ_TEXT_BYTES)
            put("text", text)
        }
    }

    suspend fun scanStorage(
        mode: String,
        rawPath: String = "",
        minSizeMb: Double = 50.0,
        limit: Int = 30,
    ): JsonObject = withContext(Dispatchers.IO) {
        val root = requireAccess()
        val (baseRel, baseDir) = resolveInsideRoot(root, rawPath)
        if (baseRel.isNotEmpty()) require(!isRestrictedSubtree(baseRel)) { "禁止扫描系统受限目录" }
        require(baseDir.isDirectory) { "扫描目录不存在: /sdcard/$baseRel" }
        val cappedLimit = limit.coerceIn(5, 150)
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        when (mode.lowercase(Locale.ROOT)) {
            "overview" -> {
                val (totalBytes, availBytes) = runCatching {
                    val stat = StatFs(root.absolutePath)
                    stat.totalBytes to stat.availableBytes
                }.getOrDefault(0L to 0L)
                val trashItems = listTrash()
                val trashBytes = trashItems.sumOf { it.sizeBytes }

                val children = baseDir.listFiles().orEmpty().filter { child ->
                    val rel = normalizeRelativePath(root, child.absolutePath)
                    !isRestrictedSubtree(rel) && !Files.isSymbolicLink(child.toPath())
                }
                var budget = MAX_SCAN_VISITED_FILES
                val folderStats = children.map { child ->
                    val rel = normalizeRelativePath(root, child.absolutePath)
                    if (child.isFile) {
                        Triple("/sdcard/$rel", false, child.length() to 1)
                    } else {
                        val slice = (budget / children.size.coerceAtLeast(1)).coerceAtLeast(1_500)
                        val stats = computeSizeBounded(child, maxFiles = slice)
                        budget = (budget - stats.second).coerceAtLeast(1_000)
                        Triple("/sdcard/$rel", true, stats)
                    }
                }.sortedByDescending { it.third.first }

                buildJsonObject {
                    put("mode", "overview")
                    if (totalBytes > 0L) {
                        put("totalStorage", formatPhoneFileSize(totalBytes))
                        put("usedStorage", formatPhoneFileSize((totalBytes - availBytes).coerceAtLeast(0L)))
                        put("freeStorage", formatPhoneFileSize(availBytes))
                    }
                    put("recycleBinCount", trashItems.size)
                    put("recycleBinSize", formatPhoneFileSize(trashBytes))
                    put("items", buildJsonArray {
                        folderStats.take(cappedLimit).forEach { (path, isDir, stats) ->
                            add(buildJsonObject {
                                put("path", path)
                                put("isDirectory", isDir)
                                put("sizeBytes", stats.first)
                                put("size", formatPhoneFileSize(stats.first))
                                put("fileCount", stats.second)
                            })
                        }
                    })
                }
            }

            "junk" -> {
                data class JunkHit(val rel: String, val category: String, val sizeBytes: Long, val modifiedAt: Long, val isDir: Boolean)
                val installers = mutableListOf<JunkHit>()
                val tempFiles = mutableListOf<JunkHit>()
                val thumbCaches = mutableListOf<JunkHit>()
                val emptyDirs = mutableListOf<JunkHit>()
                var visited = 0

                fun scanJunk(dir: File): Boolean {
                    if (visited >= MAX_SCAN_VISITED_FILES) return true
                    val children = dir.listFiles() ?: return true
                    if (children.isEmpty()) return false
                    var hasAnyContent = false
                    for (child in children) {
                        if (visited >= MAX_SCAN_VISITED_FILES) {
                            hasAnyContent = true
                            break
                        }
                        if (Files.isSymbolicLink(child.toPath())) continue
                        val rel = normalizeRelativePath(root, child.absolutePath)
                        if (isRestrictedSubtree(rel)) {
                            hasAnyContent = true
                            continue
                        }
                        visited++
                        if (child.isDirectory) {
                            if (child.name.equals(".thumbnails", ignoreCase = true)) {
                                val (sz, _) = computeSizeBounded(child, maxFiles = 2_000)
                                if (sz > 0L) thumbCaches.add(JunkHit(rel, "thumbnails_cache", sz, child.lastModified(), true))
                                hasAnyContent = true
                                continue
                            }
                            val nonEmpty = scanJunk(child)
                            if (!nonEmpty && !isProtectedDirectory(rel) && !child.name.startsWith(".")) {
                                emptyDirs.add(JunkHit(rel, "empty_folder", 0L, child.lastModified(), true))
                            } else {
                                hasAnyContent = true
                            }
                        } else {
                            hasAnyContent = true
                            val ext = child.extension.lowercase(Locale.ROOT)
                            val len = child.length()
                            when {
                                ext in JUNK_INSTALLER_EXTS ->
                                    installers.add(JunkHit(rel, "apk_installer", len, child.lastModified(), false))
                                ext in JUNK_TEMP_EXTS || child.name.endsWith("~") ->
                                    tempFiles.add(JunkHit(rel, "temp_or_log", len, child.lastModified(), false))
                            }
                        }
                    }
                    return hasAnyContent
                }

                scanJunk(baseDir)
                val totalReclaimable =
                    installers.sumOf { it.sizeBytes } + tempFiles.sumOf { it.sizeBytes } + thumbCaches.sumOf { it.sizeBytes }
                val combined = (
                    installers.sortedByDescending { it.sizeBytes }.take(cappedLimit) +
                        tempFiles.sortedByDescending { it.sizeBytes }.take(cappedLimit) +
                        thumbCaches.sortedByDescending { it.sizeBytes }.take(10) +
                        emptyDirs.take(cappedLimit)
                    )

                buildJsonObject {
                    put("mode", "junk")
                    put("reclaimableBytes", totalReclaimable)
                    put("reclaimableSize", formatPhoneFileSize(totalReclaimable))
                    put("apkInstallerCount", installers.size)
                    put("apkInstallerSize", formatPhoneFileSize(installers.sumOf { it.sizeBytes }))
                    put("tempOrLogCount", tempFiles.size)
                    put("tempOrLogSize", formatPhoneFileSize(tempFiles.sumOf { it.sizeBytes }))
                    put("emptyFolderCount", emptyDirs.size)
                    put("candidates", buildJsonArray {
                        combined.forEach { hit ->
                            add(buildJsonObject {
                                put("path", "/sdcard/${hit.rel}")
                                put("category", hit.category)
                                put("isDirectory", hit.isDir)
                                put("sizeBytes", hit.sizeBytes)
                                put("size", formatPhoneFileSize(hit.sizeBytes))
                                put("modifiedAt", fmt.format(Date(hit.modifiedAt)))
                            })
                        }
                    })
                }
            }

            "large_files" -> {
                val thresholdBytes = (minSizeMb.coerceAtLeast(1.0) * 1024.0 * 1024.0).toLong()
                val large = mutableListOf<Pair<String, File>>()
                var visited = 0

                fun walkLarge(dir: File) {
                    if (visited >= MAX_SCAN_VISITED_FILES) return
                    val children = dir.listFiles() ?: return
                    for (child in children) {
                        if (visited >= MAX_SCAN_VISITED_FILES) return
                        if (Files.isSymbolicLink(child.toPath())) continue
                        val rel = normalizeRelativePath(root, child.absolutePath)
                        if (isRestrictedSubtree(rel)) continue
                        visited++
                        if (child.isDirectory) {
                            if (!child.name.startsWith(".")) walkLarge(child)
                        } else if (child.length() >= thresholdBytes) {
                            large.add(rel to child)
                        }
                    }
                }

                walkLarge(baseDir)
                val top = large.sortedByDescending { it.second.length() }.take(cappedLimit)
                buildJsonObject {
                    put("mode", "large_files")
                    put("minSizeMb", minSizeMb)
                    put("totalMatched", large.size)
                    put("files", buildJsonArray {
                        top.forEach { (rel, f) ->
                            val sz = f.length()
                            add(buildJsonObject {
                                put("path", "/sdcard/$rel")
                                put("sizeBytes", sz)
                                put("size", formatPhoneFileSize(sz))
                                put("modifiedAt", fmt.format(Date(f.lastModified())))
                            })
                        }
                    })
                }
            }

            "duplicates" -> {
                val minBytes = (minSizeMb.coerceAtLeast(0.1) * 1024.0 * 1024.0).toLong()
                val bySize = HashMap<Long, MutableList<Pair<String, File>>>()
                var visited = 0

                fun walkDup(dir: File) {
                    if (visited >= MAX_SCAN_VISITED_FILES) return
                    val children = dir.listFiles() ?: return
                    for (child in children) {
                        if (visited >= MAX_SCAN_VISITED_FILES) return
                        if (Files.isSymbolicLink(child.toPath())) continue
                        val rel = normalizeRelativePath(root, child.absolutePath)
                        if (isRestrictedSubtree(rel)) continue
                        visited++
                        if (child.isDirectory) {
                            if (!child.name.startsWith(".")) walkDup(child)
                        } else {
                            val sz = child.length()
                            if (sz >= minBytes) {
                                bySize.getOrPut(sz) { mutableListOf() }.add(rel to child)
                            }
                        }
                    }
                }

                walkDup(baseDir)
                val sameSizeGroups = bySize.values
                    .filter { it.size > 1 }
                    .sortedByDescending { it.first().second.length() * (it.size - 1) }
                    .take(120)

                data class DupGroup(val sizeBytes: Long, val files: List<Pair<String, File>>)
                val confirmedGroups = mutableListOf<DupGroup>()
                for (group in sameSizeGroups) {
                    val byQuickSig = group.groupBy { quickEdgeDigest(it.second) }
                    for ((sig, sub) in byQuickSig) {
                        if (sig == null || sub.size < 2) continue
                        val byFullHash = sub.groupBy { fullSha256(it.second) }
                        for ((full, exact) in byFullHash) {
                            if (full != null && exact.size >= 2) {
                                confirmedGroups.add(DupGroup(exact.first().second.length(), exact))
                            }
                        }
                    }
                    if (confirmedGroups.size >= cappedLimit) break
                }

                val sortedGroups = confirmedGroups.sortedByDescending { it.sizeBytes * (it.files.size - 1) }.take(cappedLimit)
                val wastedBytes = sortedGroups.sumOf { it.sizeBytes * (it.files.size - 1) }
                buildJsonObject {
                    put("mode", "duplicates")
                    put("wastedBytes", wastedBytes)
                    put("wastedSize", formatPhoneFileSize(wastedBytes))
                    put("groups", buildJsonArray {
                        sortedGroups.forEach { grp ->
                            add(buildJsonObject {
                                put("eachSizeBytes", grp.sizeBytes)
                                put("eachSize", formatPhoneFileSize(grp.sizeBytes))
                                put("count", grp.files.size)
                                put("files", buildJsonArray {
                                    grp.files.sortedBy { it.second.lastModified() }.forEach { (rel, f) ->
                                        add(buildJsonObject {
                                            put("path", "/sdcard/$rel")
                                            put("modifiedAt", fmt.format(Date(f.lastModified())))
                                        })
                                    }
                                })
                            })
                        }
                    })
                }
            }

            else -> error("不支持的扫描模式: $mode（可选 overview、junk、large_files、duplicates）")
        }
    }

    private fun computeSizeBounded(file: File, maxFiles: Int): Pair<Long, Int> {
        if (!file.exists() || Files.isSymbolicLink(file.toPath())) return 0L to 0
        if (file.isFile) return file.length() to 1
        var bytes = 0L
        var count = 0
        val stack = ArrayDeque<File>()
        stack.addLast(file)
        while (stack.isNotEmpty() && count < maxFiles) {
            val current = stack.removeLast()
            val list = current.listFiles() ?: continue
            for (child in list) {
                if (Files.isSymbolicLink(child.toPath())) continue
                if (child.isFile) {
                    bytes += child.length()
                    count++
                    if (count >= maxFiles) break
                } else if (child.isDirectory) {
                    stack.addLast(child)
                }
            }
        }
        return bytes to count
    }

    private fun moveAcrossOrRename(src: File, dst: File): Boolean {
        if (src.renameTo(dst)) return true
        return runCatching {
            if (src.isDirectory) {
                src.copyRecursively(dst, overwrite = false) && src.deleteRecursively()
            } else {
                src.copyTo(dst, overwrite = false)
                src.delete()
            }
        }.getOrDefault(false)
    }

    private fun numberedFallbackFile(target: File): File {
        val parent = target.parentFile
        val base = target.nameWithoutExtension
        val ext = target.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty()
        var index = 1
        while (true) {
            val candidate = File(parent, "$base (restored $index)$ext")
            if (!candidate.exists()) return candidate
            index++
        }
    }

    private fun quickEdgeDigest(file: File): String? = runCatching {
        val len = file.length()
        val md = MessageDigest.getInstance("SHA-256")
        val chunk = 32 * 1024
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(minOf(len, chunk.toLong()).toInt())
            raf.readFully(buf)
            md.update(buf)
            if (len > chunk * 2) {
                raf.seek(len - buf.size)
                raf.readFully(buf)
                md.update(buf)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    private fun fullSha256(file: File): String? = runCatching {
        // 超过 256MB 的超大文件做头中尾三段采样哈希，防止扫描卡顿
        val len = file.length()
        val md = MessageDigest.getInstance("SHA-256")
        if (len > 256L * 1024 * 1024) {
            val sampleSize = 1024 * 1024
            val buf = ByteArray(sampleSize)
            RandomAccessFile(file, "r").use { raf ->
                for (pos in listOf(0L, len / 2, len - sampleSize)) {
                    raf.seek(pos.coerceAtLeast(0L))
                    val n = raf.read(buf)
                    if (n > 0) md.update(buf, 0, n)
                }
            }
        } else {
            file.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    md.update(buf, 0, n)
                }
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()
}

fun buildPhoneFilesTools(engine: PhoneFilesEngine = PhoneFilesEngine()): List<Tool> = listOf(
    Tool(
        name = PHONE_SCAN_STORAGE_TOOL,
        description = "Scan Android phone shared storage (/sdcard). Modes: " +
            "'overview' (free/total space + folder sizes), " +
            "'junk' (residual .apk installers, temp/log/cache files, empty folders), " +
            "'large_files' (largest files >= min_size_mb), " +
            "'duplicates' (exact duplicate files >= min_size_mb by SHA-256). Read-only.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("mode", buildJsonObject {
                        put("type", "string")
                        put("description", "One of: overview, junk, large_files, duplicates")
                    })
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional subfolder under /sdcard (e.g. 'Download'). Empty scans entire /sdcard.")
                    })
                    put("min_size_mb", buildJsonObject {
                        put("type", "number")
                        put("description", "Minimum file size in MB for large_files (default 50) or duplicates (default 1)")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Maximum results to return (default 30, max 150)")
                    })
                },
                required = listOf("mode"),
            )
        },
        needsApproval = { false },
        execute = { arguments ->
            val args = arguments.jsonObject
            val mode = args.getValue("mode").jsonPrimitive.content
            val path = args["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val defaultMinMb = if (mode.equals("duplicates", ignoreCase = true)) 1.0 else 50.0
            val minSizeMb = args["min_size_mb"]?.jsonPrimitive?.doubleOrNull ?: defaultMinMb
            val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 30
            val res = engine.scanStorage(mode = mode, rawPath = path, minSizeMb = minSizeMb, limit = limit)
            listOf(UIMessagePart.Text(res.toString()))
        },
    ),
    Tool(
        name = PHONE_LIST_FILES_TOOL,
        description = "List files and subfolders in a phone shared storage directory (/sdcard/...). Read-only.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Directory path under /sdcard (default: root '/sdcard')")
                    })
                    put("sort_by", buildJsonObject {
                        put("type", "string")
                        put("description", "Sort order: 'name' (default), 'size', or 'time'")
                    })
                    put("include_hidden", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Include dotfiles (default: false)")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Max entries to return (default 100, max 300)")
                    })
                },
            )
        },
        needsApproval = { false },
        execute = { arguments ->
            val args = arguments.jsonObject
            val res = engine.listDirectory(
                rawPath = args["path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                sortBy = args["sort_by"]?.jsonPrimitive?.contentOrNull ?: "name",
                includeHidden = args["include_hidden"]?.jsonPrimitive?.booleanOrNull ?: false,
                limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 100,
            )
            listOf(UIMessagePart.Text(res.toString()))
        },
    ),
    Tool(
        name = PHONE_SEARCH_FILES_TOOL,
        description = "Search files or folders on phone shared storage (/sdcard) by name keyword and/or file extensions. Read-only.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "Filename keyword (leave empty to filter solely by extensions)")
                    })
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional subfolder under /sdcard to narrow search")
                    })
                    put("extensions", buildJsonObject {
                        put("type", "array")
                        put("description", "Optional file extensions without dot, e.g. ['apk', 'pdf', 'zip']")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("description", "Max matches (default 50, max 200)")
                    })
                },
            )
        },
        needsApproval = { false },
        execute = { arguments ->
            val args = arguments.jsonObject
            val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val path = args["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val exts = args["extensions"]?.let { elem ->
                runCatching { elem.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }.toSet() }.getOrDefault(emptySet())
            }.orEmpty()
            val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 50
            val res = engine.searchFiles(query = query, rawPath = path, extensions = exts, limit = limit)
            listOf(UIMessagePart.Text(res.toString()))
        },
    ),
    Tool(
        name = PHONE_READ_FILE_TOOL,
        description = "Read a UTF-8 text file on phone shared storage (/sdcard/..., up to 64 KB). Read-only.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "File path under /sdcard")
                    })
                },
                required = listOf("path"),
            )
        },
        needsApproval = { false },
        execute = { arguments ->
            val path = arguments.jsonObject.getValue("path").jsonPrimitive.content
            listOf(UIMessagePart.Text(engine.readTextFile(path).toString()))
        },
    ),
    Tool(
        name = PHONE_LIST_TRASH_TOOL,
        description = "List items currently inside the Miorahub phone Recycle Bin (.MiorahubTrash) that can be restored or permanently emptied.",
        parameters = { InputSchema.Obj(buildJsonObject {}) },
        needsApproval = { false },
        execute = {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            val entries = engine.listTrash()
            val res = buildJsonObject {
                put("count", entries.size)
                put("totalSize", formatPhoneFileSize(entries.sumOf { it.sizeBytes }))
                put("items", buildJsonArray {
                    entries.forEach { e ->
                        add(buildJsonObject {
                            put("id", e.id)
                            put("originalPath", "/sdcard/${e.originalPath}")
                            put("isDirectory", e.isDirectory)
                            put("sizeBytes", e.sizeBytes)
                            put("size", formatPhoneFileSize(e.sizeBytes))
                            put("deletedAt", fmt.format(Date(e.deletedAt)))
                        })
                    }
                })
            }
            listOf(UIMessagePart.Text(res.toString()))
        },
    ),
    Tool(
        name = PHONE_MKDIR_TOOL,
        description = "Create a new folder on phone shared storage (/sdcard/...) for organizing files. Requires user confirmation.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Folder path to create under /sdcard (e.g. '/sdcard/Download/Archives')")
                    })
                },
                required = listOf("path"),
            )
        },
        needsApproval = { true },
        execute = { arguments ->
            val created = engine.createDirectory(arguments.jsonObject.getValue("path").jsonPrimitive.content)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("created", created)
            }.toString()))
        },
    ),
    Tool(
        name = PHONE_MOVE_FILES_TOOL,
        description = "Move or rename up to 50 files/subfolders on phone shared storage (/sdcard/...) to organize files. " +
            "Protected system/album root folders (DCIM, Pictures, Download, Documents, Android) cannot be moved as a whole. Requires user confirmation.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("moves", buildJsonObject {
                        put("type", "array")
                        put("description", "List of {source, target} paths under /sdcard (max 50)")
                        put("items", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("source", buildJsonObject { put("type", "string") })
                                put("target", buildJsonObject { put("type", "string") })
                            })
                            put("required", buildJsonArray {
                                add(kotlinx.serialization.json.JsonPrimitive("source"))
                                add(kotlinx.serialization.json.JsonPrimitive("target"))
                            })
                        })
                    })
                    put("overwrite", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Allow replacing an existing target file (existing file is backed up to Recycle Bin first). Default: false.")
                    })
                },
                required = listOf("moves"),
            )
        },
        needsApproval = { true },
        execute = { arguments ->
            val args = arguments.jsonObject
            val moves = args.getValue("moves").jsonArray.map { item ->
                val obj = item.jsonObject
                PhoneFilesEngine.MoveRequest(
                    source = obj.getValue("source").jsonPrimitive.content,
                    target = obj.getValue("target").jsonPrimitive.content,
                )
            }
            val overwrite = args["overwrite"]?.jsonPrimitive?.booleanOrNull ?: false
            val outcomes = engine.moveFiles(moves, overwrite)
            val res = buildJsonObject {
                put("movedCount", outcomes.size)
                put("items", buildJsonArray {
                    outcomes.forEach { o ->
                        add(buildJsonObject {
                            put("source", o.source)
                            put("target", o.target)
                            put("size", formatPhoneFileSize(o.sizeBytes))
                        })
                    }
                })
            }
            listOf(UIMessagePart.Text(res.toString()))
        },
    ),
    Tool(
        name = PHONE_DELETE_FILES_TOOL,
        description = "Safely delete junk or unwanted phone files by moving them into the Miorahub Recycle Bin (/sdcard/.MiorahubTrash) " +
            "where the user can restore them anytime or empty the Recycle Bin later. Protected root folders (DCIM, Pictures, Download, Documents, Android) " +
            "and large non-empty folders cannot be bulk-wiped. Max 50 items per call. Requires user confirmation.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("paths", buildJsonObject {
                        put("type", "array")
                        put("description", "List of file or empty-folder paths under /sdcard to move to Recycle Bin (max 50)")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                },
                required = listOf("paths"),
            )
        },
        needsApproval = { true },
        execute = { arguments ->
            val paths = arguments.jsonObject.getValue("paths").jsonArray.map { it.jsonPrimitive.content }
            val trashed = engine.deleteToTrash(paths)
            val totalBytes = trashed.sumOf { it.sizeBytes }
            val res = buildJsonObject {
                put("movedToRecycleBinCount", trashed.size)
                put("totalSize", formatPhoneFileSize(totalBytes))
                put("note", "Items were safely moved to /sdcard/.MiorahubTrash and can be restored anytime or permanently removed via phone_empty_trash.")
                put("items", buildJsonArray {
                    trashed.forEach { t ->
                        add(buildJsonObject {
                            put("id", t.id)
                            put("originalPath", "/sdcard/${t.originalPath}")
                            put("size", formatPhoneFileSize(t.sizeBytes))
                        })
                    }
                })
            }
            listOf(UIMessagePart.Text(res.toString()))
        },
    ),
    Tool(
        name = PHONE_RESTORE_TRASH_TOOL,
        description = "Restore items from the Miorahub Recycle Bin back to their original phone paths. Requires user confirmation.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("ids", buildJsonObject {
                        put("type", "array")
                        put("description", "List of Recycle Bin entry IDs from phone_list_trash")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                    put("restore_all", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Set true to restore every item currently in the Recycle Bin")
                    })
                },
            )
        },
        needsApproval = { true },
        execute = { arguments ->
            val args = arguments.jsonObject
            val ids = args["ids"]?.let { elem ->
                runCatching { elem.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrDefault(emptyList())
            }.orEmpty()
            val restoreAll = args["restore_all"]?.jsonPrimitive?.booleanOrNull ?: false
            val restored = engine.restoreFromTrash(ids, restoreAll)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("restoredCount", restored.size)
                put("restoredPaths", buildJsonArray {
                    restored.forEach { add(kotlinx.serialization.json.JsonPrimitive("/sdcard/${it.originalPath}")) }
                })
            }.toString()))
        },
    ),
    Tool(
        name = PHONE_EMPTY_TRASH_TOOL,
        description = "Permanently delete items from the Miorahub Recycle Bin (.MiorahubTrash) to reclaim disk space. Cannot be undone. Requires user confirmation.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("ids", buildJsonObject {
                        put("type", "array")
                        put("description", "Specific Recycle Bin entry IDs to permanently remove")
                        put("items", buildJsonObject { put("type", "string") })
                    })
                    put("empty_all", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Set true to permanently empty the entire Recycle Bin")
                    })
                },
            )
        },
        needsApproval = { true },
        execute = { arguments ->
            val args = arguments.jsonObject
            val ids = args["ids"]?.let { elem ->
                runCatching { elem.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrDefault(emptyList())
            }.orEmpty()
            val emptyAll = args["empty_all"]?.jsonPrimitive?.booleanOrNull ?: false
            val (count, freed) = engine.emptyTrash(ids, emptyAll)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("permanentlyDeletedCount", count)
                put("freedBytes", freed)
                put("freedSize", formatPhoneFileSize(freed))
            }.toString()))
        },
    ),
)
