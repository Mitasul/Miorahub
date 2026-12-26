package me.rerere.rikkahub.data.repository

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.tools.WORKSPACE_YOLO_KEY
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.WorkspaceDAO
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.ProjectPaths
import me.rerere.rikkahub.data.model.SshJumpHostDraft
import me.rerere.rikkahub.data.model.SshJumpHostSettings
import me.rerere.rikkahub.data.model.SshWorkspaceDraft
import me.rerere.rikkahub.data.model.SshWorkspaceSettings
import me.rerere.rikkahub.data.model.WorkspaceStorageMount
import me.rerere.rikkahub.data.model.normalizeStorageMountPath
import me.rerere.rikkahub.data.model.relativeHtmlFilePath
import me.rerere.rikkahub.data.model.relativeProjectFolder
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.utils.SecretCipher
import me.rerere.workspace.RootfsInstallProgress
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceBackend
import me.rerere.workspace.WorkspaceBackgroundCommand
import me.rerere.workspace.WorkspaceCommandResult
import me.rerere.workspace.WorkspaceConfig
import me.rerere.workspace.WorkspaceFileEntry
import me.rerere.workspace.WorkspaceFileSystem
import me.rerere.workspace.WorkspaceLayout
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.WorkspaceStorageArea
import me.rerere.workspace.WorkspaceType
import me.rerere.workspace.ssh.SshAuthType
import me.rerere.workspace.ssh.SshConnectionConfig
import me.rerere.workspace.ssh.SshConnectionPool
import me.rerere.workspace.ssh.SshJumpHostConfig
import me.rerere.workspace.ssh.SshProbeResult
import me.rerere.workspace.ssh.SshShell
import me.rerere.workspace.ssh.SshWorkspaceBackend
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.ConcurrentModificationException
import kotlin.uuid.Uuid

class WorkspaceRepository(
    private val dao: WorkspaceDAO,
    private val manager: WorkspaceManager,
    private val rootfsInstaller: RootfsInstaller,
    private val settingsStore: SettingsStore,
    private val sshPool: SshConnectionPool,
) {
    private val projectLock = Mutex()

    suspend fun createLocalProject(name: String): WorkspaceEntity = withContext(Dispatchers.IO) {
        projectLock.withLock {
            var candidate = name
            var number = 2
            while (isNameTaken(candidate, null)) candidate = "$name ${number++}"
            create(candidate)
        }
    }

    private suspend fun nativeProject(id: String): File {
        val workspace = requireNotNull(dao.getById(id))
        check(!workspace.isSsh() && workspace.shellStatus != WorkspaceShellStatus.FILES_MISSING.name)
        return manager.filesDir(workspace.root)
    }

    suspend fun projectFiles(id: String, path: String): List<WorkspaceFileEntry> = withContext(Dispatchers.IO) {
        val root = nativeProject(id)
        if (path.isNotEmpty()) ProjectPaths.check(root, path)
        listFiles(id, WorkspaceStorageArea.FILES, path).filter { entry ->
            ProjectPaths.allowed(entry.name) && !Files.isSymbolicLink(File(root, entry.path).toPath())
        }
    }

    suspend fun projectText(id: String, path: String): String = withContext(Dispatchers.IO) {
        ProjectPaths.check(nativeProject(id), path)
        readText(id, path)
    }

    suspend fun createProjectFile(id: String, path: String, text: String): WorkspaceFileEntry =
        writeProjectFile(id, path, text, overwrite = false)

    suspend fun writeProjectFile(
        id: String,
        path: String,
        text: String,
        overwrite: Boolean = true,
        expectedText: String? = null,
    ): WorkspaceFileEntry = withContext(Dispatchers.IO) {
        projectLock.withLock {
            val root = nativeProject(id)
            ProjectPaths.check(root, path)
            val bytes = text.toByteArray()
            require(bytes.size <= WorkspaceConfig().maxWriteBytes) { "File exceeds the write limit" }
            if (!overwrite) {
                return@withLock importFile(
                    id, WorkspaceStorageArea.FILES, path.substringBeforeLast('/', ""),
                    path.substringAfterLast('/'), bytes.inputStream(),
                )
            }
            withBackend(id) { backend ->
                val file = File(root, path)
                if (expectedText != null && (!file.isFile || backend.readText(path) != expectedText)) {
                    throw ConcurrentModificationException()
                }
                if (file.isFile && path.substringAfterLast('.', "").lowercase() in setOf("htm", "html")) {
                    backend.keepPrevious(path, file.inputStream())
                }
                backend.writeText(path, text, overwrite = true)
            }
        }
    }

    suspend fun createProjectDirectory(id: String, path: String): WorkspaceFileEntry = withContext(Dispatchers.IO) {
        projectLock.withLock {
            val root = nativeProject(id)
            ProjectPaths.check(root, path)
            val dir = File(root, path)
            check(dir.isDirectory || dir.mkdirs()) { "Failed to create directory: $path" }
            WorkspaceFileEntry(
                path = path,
                name = dir.name,
                isDirectory = true,
                sizeBytes = 0L,
                updatedAt = dir.lastModified(),
            )
        }
    }

    suspend fun moveProjectFile(
        id: String,
        source: String,
        target: String,
        overwrite: Boolean = true,
    ): WorkspaceFileEntry = withContext(Dispatchers.IO) {
        projectLock.withLock {
            val root = nativeProject(id)
            ProjectPaths.check(root, source)
            ProjectPaths.check(root, target)
            WorkspaceFileSystem().move(root, source, target, overwrite)
        }
    }

    suspend fun deleteProjectFile(
        id: String,
        path: String,
        recursive: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        projectLock.withLock {
            val root = nativeProject(id)
            ProjectPaths.check(root, path)
            deleteFile(id, WorkspaceStorageArea.FILES, path, recursive)
        }
    }

    data class ProjectSearchMatch(
        val path: String,
        val line: Int,
        val text: String,
    )

    suspend fun searchProjectFiles(
        id: String,
        folder: String,
        query: String,
        useRegex: Boolean = false,
        caseSensitive: Boolean = false,
        limit: Int = 50,
        includeHidden: Boolean = true,
    ): List<ProjectSearchMatch> = withContext(Dispatchers.IO) {
        require(query.isNotBlank()) { "query must not be blank" }
        val root = nativeProject(id)
        if (folder.isNotEmpty()) ProjectPaths.check(root, folder)
        val baseDir = if (folder.isEmpty()) root else File(root, folder)
        if (!baseDir.exists()) return@withContext emptyList()
        val maxResults = limit.coerceIn(1, 200)
        val regex = if (useRegex) {
            Regex(query, if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
        } else null
        val matches = mutableListOf<ProjectSearchMatch>()
        val tree = baseDir.walkTopDown()
            .onEnter { dir ->
                dir == root || ((includeHidden || !dir.name.startsWith('.')) &&
                    ProjectPaths.allowed(dir.name) && !Files.isSymbolicLink(dir.toPath()))
            }
        for (file in tree) {
            currentCoroutineContext().ensureActive()
            if (!includeHidden && file.name.startsWith('.')) continue
            if (matches.size >= maxResults) break
            if (!file.isFile || Files.isSymbolicLink(file.toPath())) continue
            if (!ProjectPaths.allowed(file.name) || file.length() > 1024 * 1024) continue
            val relative = file.relativeTo(root).invariantSeparatorsPath
            val content = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
            if ('\u0000' in content) continue
            content.lineSequence().forEachIndexed { index, line ->
                if (matches.size >= maxResults) return@forEachIndexed
                val hit = if (regex != null) {
                    regex.containsMatchIn(line)
                } else {
                    line.contains(query, ignoreCase = !caseSensitive)
                }
                if (hit) {
                    matches += ProjectSearchMatch(
                        path = relative,
                        line = index + 1,
                        text = line.trim().take(240),
                    )
                }
            }
        }
        matches
    }

    suspend fun saveEditorText(
        id: String,
        path: String,
        original: String,
        text: String,
    ): String? = projectLock.withLock {
        withBackend(id) { backend ->
            require(text.toByteArray().size <= WorkspaceConfig().maxReadBytes) { "File exceeds the preview limit" }
            if (backend.readText(path) != original) throw ConcurrentModificationException()
            if (text == original) return@withBackend null
            val previous = if (path.substringAfterLast('.').lowercase() in setOf("htm", "html")) {
                backend.keepPrevious(path, original.byteInputStream())
            } else {
                null
            }
            backend.writeText(path, text, overwrite = true)
            previous?.name
        }
    }

    private fun WorkspaceBackend.keepPrevious(path: String, previous: InputStream) = previous.use {
        importFile(WorkspaceStorageArea.FILES, path.substringBeforeLast('/', ""), path.substringAfterLast('/'), it)
    }

    suspend fun saveHtml(id: String, cwd: String?, html: String): WorkspaceFileEntry = projectLock.withLock {
        withBackend(id) { backend ->
            val folder = requireNotNull(relativeProjectFolder(backend.layout.workspaceDir, cwd))
            val bytes = html.toByteArray()
            require(bytes.size <= WorkspaceConfig().maxReadBytes) { "HTML exceeds the preview limit" }
            backend.importFile(WorkspaceStorageArea.FILES, folder, "index.html", bytes.inputStream())
        }
    }

    fun listFlow(): Flow<List<WorkspaceEntity>> = dao.listFlow()

    suspend fun checkIntegrity() = withContext(Dispatchers.IO) {
        val workspaces = dao.getAll()
        for (workspace in workspaces) {
            // 文件不在本机的工作区 (如远程) 没有本地目录和 Rootfs
            if (!workspace.capabilities().localFiles) continue
            if (!manager.filesDir(workspace.root).isDirectory) {
                if (workspace.shellStatus != WorkspaceShellStatus.FILES_MISSING.name) {
                    updateShellState(workspace.id, WorkspaceShellStatus.FILES_MISSING.name)
                }
                continue
            }
            val statusName = workspace.shellStatus
            if (statusName == WorkspaceShellStatus.FILES_MISSING.name) {
                updateShellState(workspace.id, WorkspaceShellStatus.DISABLED.name)
            }
            if ((statusName == WorkspaceShellStatus.READY.name || statusName == WorkspaceShellStatus.INSTALLING.name) &&
                !manager.hasRootfs(workspace.root)
            ) {
                Log.w(TAG, "Rootfs missing, resetting shell status: id=${workspace.id}")
                updateShellState(workspace.id, WorkspaceShellStatus.DISABLED.name)
            }
        }
    }

    suspend fun getById(id: String): WorkspaceEntity? = dao.getById(id)

    suspend fun create(name: String): WorkspaceEntity {
        val id = Uuid.random().toString()
        val now = System.currentTimeMillis()
        val finalName = name.trim().ifBlank { "Workspace" }
        require(!isNameTaken(finalName, excludeId = null)) {
            "Workspace name already exists: $finalName"
        }
        val workspace = WorkspaceEntity(
            id = id,
            name = finalName,
            root = id,
            createdAt = now,
            updatedAt = now,
            lastAccessAt = null,
        )
        manager.ensureWorkspace(workspace.root)
        check(manager.filesDir(workspace.root).isDirectory)
        dao.upsert(workspace)
        return workspace
    }

    /** 用一条临时连接测试 SSH 配置; [id] 不为空时, 表单里留空的凭据沿用该工作区已保存的值 */
    suspend fun probeSsh(id: String?, draft: SshWorkspaceDraft): SshProbeResult {
        val previous = id?.let { dao.getById(it)?.sshSettings() }
        return runInterruptible(Dispatchers.IO) {
            sshPool.probe(draft.toSettings(previous).toConnectionConfig())
        }
    }

    /** 新建 ([id] 为 null) 或更新 SSH 工作区 */
    suspend fun saveSsh(id: String?, draft: SshWorkspaceDraft): WorkspaceEntity {
        val existing = id?.let { dao.getById(it) ?: error("Workspace not found: $it") }
        require(existing == null || existing.isSsh()) { "Not an SSH workspace: $id" }
        val finalName = draft.name.trim().ifBlank { "Workspace" }
        require(!isNameTaken(finalName, excludeId = id)) {
            "Workspace name already exists: $finalName"
        }
        val settings = withContext(Dispatchers.IO) { draft.toSettings(existing?.sshSettings()) }
        val now = System.currentTimeMillis()
        val workspace = existing?.copy(
            name = finalName,
            sshConfig = JsonInstant.encodeToString(settings),
            updatedAt = now,
        ) ?: Uuid.random().toString().let { newId ->
            WorkspaceEntity(
                id = newId,
                name = finalName,
                root = newId,
                // 远程工作区不需要安装 Rootfs, 视为 shell 已就绪
                shellStatus = WorkspaceShellStatus.READY.name,
                createdAt = now,
                updatedAt = now,
                type = WorkspaceType.SSH.name,
                sshConfig = JsonInstant.encodeToString(settings),
            )
        }
        dao.upsert(workspace)
        withContext(Dispatchers.IO) { sshPool.close(workspace.id) }
        return workspace
    }

    suspend fun rename(id: String, name: String): Boolean {
        val workspace = dao.getById(id) ?: return false
        val finalName = name.trim().ifBlank { workspace.name }
        require(!isNameTaken(finalName, excludeId = id)) {
            "Workspace name already exists: $finalName"
        }
        dao.upsert(
            workspace.copy(
                name = finalName,
                updatedAt = System.currentTimeMillis(),
            )
        )
        return true
    }

    /** 名字是否已被其他 workspace 占用（trim 后精确匹配，排除 [excludeId] 自身） */
    suspend fun isNameTaken(name: String, excludeId: String?): Boolean {
        val target = name.trim()
        return dao.getAll().any { it.id != excludeId && it.name.trim() == target }
    }

    suspend fun setShellCompatibilityMode(id: String, enabled: Boolean) {
        dao.setShellCompatibilityMode(id, enabled, System.currentTimeMillis())
    }

    /**
     * 保存共享存储挂载列表, 路径规范化后按路径去重; 只对下次执行的命令和新开的终端生效。
     * 新加入的路径必须是可访问的目录, 已保存的路径不再校验, 这样 SD 卡拔出后仍能删除或修改其他条目。
     */
    suspend fun setStorageMounts(id: String, mounts: List<WorkspaceStorageMount>) {
        val workspace = dao.getById(id) ?: error("Workspace not found: $id")
        require(workspace.capabilities().rootfs) { "Storage mounts are only available for local workspaces" }
        val savedPaths = workspace.storageMountList().mapTo(HashSet()) { it.path }
        val normalized = mounts
            .map { it.copy(path = normalizeStorageMountPath(it.path)) }
            .distinctBy { it.path }
        withContext(Dispatchers.IO) {
            normalized.filterNot { it.path in savedPaths }.forEach { mount ->
                require(File(mount.path).isDirectory) {
                    "Folder does not exist, or all files access is not granted: ${mount.path}"
                }
            }
        }
        dao.upsert(
            workspace.copy(
                storageMounts = JsonInstant.encodeToString(normalized),
                updatedAt = System.currentTimeMillis(),
            )
        )
    }

    suspend fun setWorkspaceYolo(id: String, enabled: Boolean): Boolean =
        setToolApproval(id, WORKSPACE_YOLO_KEY, enabled)

    suspend fun setToolApproval(id: String, toolName: String, needsApproval: Boolean): Boolean {
        val workspace = dao.getById(id) ?: return false
        val overrides = workspace.toolApprovalOverrides() + (toolName to needsApproval)
        dao.upsert(
            workspace.copy(
                toolApprovals = JsonInstant.encodeToString(overrides),
                updatedAt = System.currentTimeMillis(),
            )
        )
        return true
    }

    suspend fun reconnectFiles(id: String, copy: suspend (File) -> Unit) = withContext(Dispatchers.IO) {
        projectLock.withLock {
            val workspace = requireNotNull(dao.getById(id))
            require(!workspace.isSsh())
            val target = manager.filesDir(workspace.root)
            val parent = requireNotNull(target.parentFile)
            check(!target.exists() && (parent.isDirectory || parent.mkdirs()))
            val staged = Files.createTempDirectory(parent.toPath(), ".import-").toFile()
            try {
                copy(staged)
                currentCoroutineContext().ensureActive()
                require(staged.walkTopDown().any { it.isFile }) { "No project files found" }
                check(!target.exists() && staged.renameTo(target))
                updateShellState(workspace.id, WorkspaceShellStatus.DISABLED.name)
            } finally {
                if (staged.isDirectory) staged.deleteRecursively()
            }
        }
    }

    suspend fun installRootfs(
        id: String,
        url: String,
        onProgress: (RootfsInstallProgress) -> Unit = {},
    ): Boolean {
        val workspace = dao.getById(id) ?: return false
        require(workspace.capabilities().rootfs) { "Rootfs is not available for ${workspace.type} workspaces" }
        check(manager.filesDir(workspace.root).isDirectory) { "Workspace files are missing" }
        updateShellState(workspace, WorkspaceShellStatus.INSTALLING.name)
        try {
            // runInterruptible 让协程取消转成线程中断, 打断 install 内阻塞的下载/解压循环
            runInterruptible(Dispatchers.IO) {
                rootfsInstaller.install(workspace.root, url, onProgress)
            }
            updateShellState(workspace, WorkspaceShellStatus.READY.name)
            return true
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                restoreShellState(workspace)
            }
            throw e
        } catch (e: InterruptedException) {
            withContext(NonCancellable) {
                restoreShellState(workspace)
            }
            throw CancellationException("Rootfs install cancelled").also { it.initCause(e) }
        } catch (e: Throwable) {
            Log.e(TAG, "installRootfs failed: workspace=${workspace.id}, root=${workspace.root}, url=$url", e)
            updateShellState(workspace, WorkspaceShellStatus.BROKEN.name)
            throw e
        }
    }

    /** 工作区在执行环境内的目录约定, 工作区不存在时返回 null */
    suspend fun layout(id: String): WorkspaceLayout? = dao.getById(id)?.let { workspace ->
        // 只需要目录约定, 不解密凭据也不建立连接
        if (workspace.isSsh()) {
            workspace.sshSettings()?.let { SshWorkspaceBackend.layoutOf(it.remoteDir) }
        } else {
            manager.layout(workspace.extraBindMounts())
        }
    }

    suspend fun listFiles(
        id: String,
        area: WorkspaceStorageArea,
        path: String,
    ): List<WorkspaceFileEntry> {
        val workspace = dao.getById(id) ?: return emptyList()
        return runInterruptible(Dispatchers.IO) { backendOf(workspace).listFiles(area, path) }
    }

    suspend fun readText(
        id: String,
        path: String,
    ): String = readFromBackend(id) { it.readText(path) }

    suspend fun writeText(
        id: String,
        path: String,
        text: String,
        overwrite: Boolean,
    ): WorkspaceFileEntry = withBackend(id) { it.writeText(path, text, overwrite) }

    /**
     * 读取文本用于应用内预览/编辑, 支持两个存储区.
     * FILES 区走 [WorkspaceBackend.readText] (自带大小保护); LINUX 区通过 exportFile 读入内存,
     * 因此这里对 LINUX 区显式做大小限制, 避免大文件撑爆内存.
     */
    suspend fun readTextForPreview(
        id: String,
        area: WorkspaceStorageArea,
        path: String,
    ): String = readFromBackend(id) { backend ->
        when (area) {
            WorkspaceStorageArea.FILES -> backend.readText(path)
            WorkspaceStorageArea.LINUX -> {
                val size = backend.fileSize(area, path)
                require(size <= MAX_PREVIEW_BYTES) {
                    "文件过大, 无法预览 ($size bytes)"
                }
                ByteArrayOutputStream().use { out ->
                    backend.exportFile(area, path, out)
                    out.toString(Charsets.UTF_8.name())
                }
            }
        }
    }

    suspend fun importFile(
        id: String,
        area: WorkspaceStorageArea,
        destinationPath: String,
        fileName: String,
        inputStream: InputStream,
    ): WorkspaceFileEntry = withBackend(id) { it.importFile(area, destinationPath, fileName, inputStream) }

    suspend fun createDirectory(
        id: String,
        area: WorkspaceStorageArea,
        path: String,
    ): WorkspaceFileEntry = withBackend(id) { it.createDirectory(area, path) }

    /** 宿主机上可直接访问的文件; 没有本地落点的工作区返回 null */
    suspend fun resolveFile(
        id: String,
        area: WorkspaceStorageArea,
        path: String,
    ): File? = withBackend(id) { it.localFile(area, path) }

    suspend fun exportFile(
        id: String,
        area: WorkspaceStorageArea,
        path: String,
        outputStream: OutputStream,
    ) = readFromBackend(id) { it.exportFile(area, path, outputStream) }

    /** 按环境内绝对路径读取文件大小, 本地工作区支持 /workspace、bind mount 与 Rootfs 内部路径 */
    suspend fun absoluteFileSize(
        id: String,
        path: String,
    ): Long = readFromBackend(id) { it.absoluteFileSize(path) }

    /** 按环境内绝对路径解析宿主机上的文件, 不存在、不是文件或没有本地落点时返回 null */
    suspend fun resolveAbsoluteFile(
        id: String,
        path: String,
    ): File? = withContext(Dispatchers.IO) {
        val workspace = dao.getById(id) ?: return@withContext null
        runCatching { backendOf(workspace).localAbsoluteFile(path) }
            .getOrNull()
            ?.takeIf { it.isFile }
    }

    /** 执行命令实际使用的 shell 路径 */
    suspend fun shell(id: String): String = readFromBackend(id) { it.shell() }

    /** 按环境内绝对路径写入文本; 本地工作区在 Rootfs 内执行 shell 写入, 因此和命令一样支持取消 */
    suspend fun writeAbsoluteText(
        id: String,
        path: String,
        text: String,
        overwrite: Boolean,
        expectedText: String? = null,
    ): WorkspaceFileEntry {
        val workspace = dao.getById(id) ?: error("Workspace not found: $id")
        val relative = relativeHtmlFilePath(workspace.workspaceDir(), path)
        if (!workspace.isSsh() && relative != null) {
            return projectLock.withLock {
                withContext(Dispatchers.IO) {
                    val root = manager.filesDir(workspace.root)
                    ProjectPaths.check(root, relative)
                    val backend = backendOf(workspace)
                    val file = File(root, relative)
                    if (expectedText != null && (!file.isFile || backend.readText(relative) != expectedText)) {
                        throw ConcurrentModificationException()
                    }
                    if (overwrite && file.isFile) backend.keepPrevious(relative, file.inputStream())
                    backend.writeText(relative, text, overwrite).copy(path = path)
                }
            }
        }
        return runInterruptible(Dispatchers.IO) {
            backendOf(workspace).writeAbsoluteText(path, text, overwrite)
        }
    }

    /** 按环境内绝对路径导出文件内容, 本地工作区支持 /workspace、bind mount 与 Rootfs 内部路径 */
    suspend fun exportAbsoluteFile(
        id: String,
        path: String,
        outputStream: OutputStream,
    ) = readFromBackend(id) { it.exportAbsoluteFile(path, outputStream) }

    suspend fun deleteFile(
        id: String,
        area: WorkspaceStorageArea,
        path: String,
        recursive: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val workspace = dao.getById(id) ?: return@withContext false
        backendOf(workspace).deleteFile(area, path, recursive)
    }

    suspend fun executeCommand(
        id: String,
        command: String,
        cwd: String = "",
        timeoutMillis: Long = WorkspaceManager.DEFAULT_COMMAND_TIMEOUT_MS,
        stdin: ByteArray? = null,
    ): WorkspaceCommandResult {
        val workspace = dao.getById(id) ?: error("Workspace not found: $id")
        // runInterruptible 让协程取消转化为线程中断，从而打断阻塞的 Process.waitFor 并杀掉进程
        return runInterruptible(Dispatchers.IO) {
            backendOf(workspace).executeCommand(command, cwd, timeoutMillis, stdin)
        }
    }

    /** 在后台启动命令并立即返回, 进程的生命周期由调用方管理 */
    suspend fun startBackgroundCommand(
        id: String,
        command: String,
        cwd: String,
        taskId: String,
    ): WorkspaceBackgroundCommand = withBackend(id) { it.startBackgroundCommand(command, cwd, taskId) }

    suspend fun delete(id: String): Boolean {
        val workspace = dao.getById(id) ?: return false
        dao.deleteById(id)
        withContext(Dispatchers.IO) {
            sshPool.close(id)
            manager.deleteWorkspace(workspace.root)
        }
        cleanupAssistantReferences(id)
        return true
    }

    private suspend fun cleanupAssistantReferences(workspaceId: String) {
        settingsStore.update { settings ->
            settings.copy(
                assistants = settings.assistants.map { assistant ->
                    if (assistant.workspaceId?.toString() == workspaceId) {
                        assistant.copy(workspaceId = null)
                    } else {
                        assistant
                    }
                }
            )
        }
    }

    /** 打开 SSH 工作区的交互式 shell, 阻塞到连接和 shell 都建立好, 不能在主线程调用 */
    fun openSshShell(workspace: WorkspaceEntity, columns: Int, rows: Int): SshShell {
        val backend = backendOf(workspace) as? SshWorkspaceBackend
            ?: error("Not an SSH workspace: ${workspace.id}")
        return backend.openShell(columns, rows)
    }

    private fun backendOf(workspace: WorkspaceEntity): WorkspaceBackend =
        if (workspace.isSsh()) {
            val settings = workspace.sshSettings() ?: error("SSH workspace config is missing: ${workspace.id}")
            SshWorkspaceBackend(sshPool, workspace.id, settings.toConnectionConfig())
        } else {
            check(manager.filesDir(workspace.root).isDirectory) { "Workspace files are missing" }
            manager.backend(workspace.root, workspace.shellCompatibilityMode, workspace.extraBindMounts())
        }

    private fun SshWorkspaceSettings.toConnectionConfig() = SshConnectionConfig(
        host = host,
        port = port,
        username = username,
        authType = authType,
        password = encryptedPassword?.let(::decryptSecret),
        privateKey = encryptedPrivateKey?.let(::decryptSecret),
        passphrase = encryptedPassphrase?.let(::decryptSecret),
        remoteDir = remoteDir,
        hostKey = hostKey,
        jumpHost = jumpHost?.let { jump ->
            SshJumpHostConfig(
                host = jump.host,
                port = jump.port,
                username = jump.username,
                authType = jump.authType,
                password = jump.encryptedPassword?.let(::decryptSecret),
                privateKey = jump.encryptedPrivateKey?.let(::decryptSecret),
                passphrase = jump.encryptedPassphrase?.let(::decryptSecret),
                hostKey = jump.hostKey,
            )
        },
    )

    /** 表单转成持久化配置并加密凭据。编辑时留空的凭据沿用 [previous] 的密文, 规则见 [encryptCredentials] */
    private fun SshWorkspaceDraft.toSettings(previous: SshWorkspaceSettings?): SshWorkspaceSettings {
        val remoteDir = remoteDir.trim().trimEnd('/').ifEmpty { "/" }
        require(remoteDir.startsWith("/")) { "Remote directory must be an absolute path" }
        require(host.isNotBlank()) { "Host is required" }
        require(username.isNotBlank()) { "Username is required" }
        require(port in 1..65535) { "Invalid port: $port" }
        val credentials = encryptCredentials(
            authType = authType,
            password = password,
            privateKey = privateKey,
            passphrase = passphrase,
            previous = previous?.let {
                EncryptedCredentials(it.encryptedPassword, it.encryptedPrivateKey, it.encryptedPassphrase)
            },
        )
        return SshWorkspaceSettings(
            host = host.trim(),
            port = port,
            username = username.trim(),
            authType = authType,
            remoteDir = remoteDir,
            hostKey = hostKey,
            encryptedPassword = credentials.password,
            encryptedPrivateKey = credentials.privateKey,
            encryptedPassphrase = credentials.passphrase,
            jumpHost = jumpHost?.toSettings(previous?.jumpHost),
        )
    }

    private fun SshJumpHostDraft.toSettings(previous: SshJumpHostSettings?): SshJumpHostSettings {
        require(host.isNotBlank()) { "Jump host is required" }
        require(username.isNotBlank()) { "Jump host username is required" }
        require(port in 1..65535) { "Invalid jump host port: $port" }
        val credentials = encryptCredentials(
            authType = authType,
            password = password,
            privateKey = privateKey,
            passphrase = passphrase,
            previous = previous?.let {
                EncryptedCredentials(it.encryptedPassword, it.encryptedPrivateKey, it.encryptedPassphrase)
            },
        )
        return SshJumpHostSettings(
            host = host.trim(),
            port = port,
            username = username.trim(),
            authType = authType,
            hostKey = hostKey,
            encryptedPassword = credentials.password,
            encryptedPrivateKey = credentials.privateKey,
            encryptedPassphrase = credentials.passphrase,
        )
    }

    private class EncryptedCredentials(val password: String?, val privateKey: String?, val passphrase: String?)

    /**
     * 只保留当前认证方式需要的凭据并加密, 留空的沿用 [previous] 的密文;
     * 私钥口令跟随私钥: 换了新私钥就以表单为准, 沿用旧私钥时口令留空也沿用。
     */
    private fun encryptCredentials(
        authType: SshAuthType,
        password: String,
        privateKey: String,
        passphrase: String,
        previous: EncryptedCredentials?,
    ): EncryptedCredentials {
        val keepPrivateKey = privateKey.isBlank()
        return EncryptedCredentials(
            password = if (authType == SshAuthType.PASSWORD) {
                password.takeIf { it.isNotEmpty() }?.let(SecretCipher::encrypt) ?: previous?.password
            } else {
                null
            },
            privateKey = if (authType == SshAuthType.PRIVATE_KEY) {
                privateKey.takeIf { it.isNotBlank() }?.let { SecretCipher.encrypt(it.trim()) } ?: previous?.privateKey
            } else {
                null
            },
            passphrase = when {
                authType != SshAuthType.PRIVATE_KEY -> null
                passphrase.isNotEmpty() -> SecretCipher.encrypt(passphrase)
                keepPrivateKey -> previous?.passphrase
                else -> null
            },
        )
    }

    private fun decryptSecret(value: String): String = try {
        SecretCipher.decrypt(value)
    } catch (e: Exception) {
        throw IOException(
            "Saved SSH credentials cannot be decrypted (for example after restoring a backup on another device). " +
                "Re-enter them in the workspace settings.",
            e,
        )
    }

    /**
     * 读操作: 取消时中断线程, 远程读取卡在网络上时也能及时返回。
     * 中途放弃没有副作用; 写操作被打断会留下写了一半的文件, 走 [withBackend] 照常执行完。
     */
    private suspend fun <T> readFromBackend(id: String, block: (WorkspaceBackend) -> T): T {
        val workspace = dao.getById(id) ?: error("Workspace not found: $id")
        return try {
            runInterruptible(Dispatchers.IO) { block(backendOf(workspace)) }
        } catch (e: Exception) {
            // 被中断的读取会抛出 JSch 包装过的 IO 异常, 已取消时统一按取消处理, 免得被当成连接失败
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    private suspend fun <T> withBackend(id: String, block: (WorkspaceBackend) -> T): T =
        withContext(Dispatchers.IO) {
            val workspace = dao.getById(id) ?: error("Workspace not found: $id")
            block(backendOf(workspace))
        }

    private suspend fun restoreShellState(workspace: WorkspaceEntity) {
        updateShellState(workspace.id, workspace.shellStatus)
    }

    private suspend fun updateShellState(
        workspace: WorkspaceEntity,
        shellStatus: String,
    ) = updateShellState(workspace.id, shellStatus)

    private suspend fun updateShellState(
        workspaceId: String,
        shellStatus: String,
    ) {
        dao.updateShellStatus(
            id = workspaceId,
            shellStatus = shellStatus,
            updatedAt = System.currentTimeMillis(),
        )
    }

    companion object {
        private const val TAG = "WorkspaceRepository"
        private const val MAX_PREVIEW_BYTES = 512L * 1024
    }
}
