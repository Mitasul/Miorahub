package me.rerere.rikkahub.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.localProjectTools
import me.rerere.rikkahub.data.ai.tools.projectDocument
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.WorkspaceDAO
import me.rerere.rikkahub.data.db.entity.WorkspaceEntity
import me.rerere.rikkahub.data.model.WorkTarget
import me.rerere.rikkahub.data.model.htmlOutputs
import me.rerere.workspace.RootfsInstaller
import me.rerere.workspace.WorkspaceManager
import me.rerere.workspace.WorkspaceShellStatus
import me.rerere.workspace.WorkspaceStorageArea
import me.rerere.workspace.ssh.SshConnectionPool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.ConcurrentModificationException
import kotlin.uuid.Uuid

class LocalProjectTest {
    @get:Rule val temporary = TemporaryFolder()
    private val files = WorkspaceStorageArea.FILES

    private fun withProject(block: suspend (WorkspaceRepository, WorkspaceManager, WorkspaceEntity) -> Unit) = runBlocking {
        val root = temporary.root
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val preferences = PreferenceDataStoreFactory.create(scope = scope) { root.resolve("test.preferences_pb") }
            val manager = WorkspaceManager(root.resolve("workspaces"))
            SshConnectionPool().use { pool ->
                val repository = WorkspaceRepository(
                    InMemoryWorkspaces(), manager, RootfsInstaller(manager), SettingsStore(preferences, scope), pool,
                )
                block(repository, manager, repository.createLocalProject("本机"))
            }
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test fun htmlRoundTripPreservesHistoryAndDetectsConflictsWithoutLinux() = withProject { repo, manager, project ->
        val id = project.id
        assertEquals("本机 2", repo.createLocalProject("本机").name)
        repo.createDirectory(id, files, "报告")
        val source = htmlOutputs("~~~html\n<p>初稿</p>\n~~~").single()
        val initial = repo.saveHtml(id, "/workspace/报告", source)
        assertEquals("报告/index.html", initial.path)
        val changed = "<p>二稿</p>"
        assertEquals("index (1).html", repo.saveEditorText(id, initial.path, source, changed))
        assertEquals(source, repo.readText(id, "报告/index (1).html"))
        assertEquals(changed, repo.readTextForPreview(id, files, initial.path))
        val conflict = runCatching { repo.saveEditorText(id, initial.path, source, "<p>冲突</p>") }.exceptionOrNull()
        assertTrue(conflict is ConcurrentModificationException)
        val copy = repo.saveHtml(id, "/workspace/报告", "副本")
        assertEquals("报告/index (2).html", copy.path)
        val exported = ByteArrayOutputStream()
        repo.exportFile(id, files, initial.path, exported)
        assertEquals(changed, exported.toByteArray().decodeToString())
        assertFalse(manager.hasRootfs(project.root))
    }

    @Test fun toolsWriteAndEditFluidlyByDefaultKeepHtmlVersionsAndRespectWorkspaceBoundary() = withProject { repo, _, project ->
        val id = project.id
        repo.createDirectory(id, files, "docs")
        val cwd = "/workspace/docs"
        val tools = localProjectTools(project, repo, cwd)
        val write = tools.single { it.name == "workspace_write_file" }
        val edit = tools.single { it.name == "workspace_edit_file" }
        val args = buildJsonObject {
            put("path", "index.html")
            put("text", "<p>next</p>")
        }
        assertFalse(write.needsApproval(args))
        assertFalse(edit.needsApproval(args))
        assertFalse(tools.any { it.name == "workspace_shell" })
        repo.saveHtml(id, cwd, "<p>original</p>")
        val output = write.execute(args)
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Tool("1", write.name, args.toString(), output)),
        )
        val card = checkNotNull(message.projectDocument(WorkTarget(Uuid.parse(id), cwd)))
        assertEquals("docs/index.html", card.path)
        assertEquals(message.id, card.messageId)
        assertEquals("<p>original</p>", repo.projectText(id, "docs/index (1).html"))
        assertEquals("<p>next</p>", repo.projectText(id, "docs/index.html"))

        val editArgs = buildJsonObject {
            put("path", "index.html")
            put("old_text", "next")
            put("new_text", "edited")
        }
        edit.execute(editArgs)
        assertEquals("<p>edited</p>", repo.projectText(id, "docs/index.html"))

        // Sibling files and dotfiles inside /workspace are allowed, escaping /workspace is rejected
        write.execute(buildJsonObject { put("path", "/workspace/.env"); put("text", "PORT=3000") })
        assertEquals("PORT=3000", repo.projectText(id, ".env"))
        val outside = buildJsonObject { put("path", "../../etc/passwd"); put("text", "bad") }
        assertTrue(runCatching { write.execute(outside) }.isFailure)

        // mkdir, search, move, delete + YOLO mode auto-approval
        val mkdir = tools.single { it.name == "workspace_mkdir" }
        val search = tools.single { it.name == "workspace_search_files" }
        val move = tools.single { it.name == "workspace_move_file" }
        val delete = tools.single { it.name == "workspace_delete_file" }
        assertTrue(delete.needsApproval(buildJsonObject { put("path", "index.html") }))

        mkdir.execute(buildJsonObject { put("path", "/workspace/assets/css") })
        write.execute(buildJsonObject { put("path", "/workspace/assets/css/main.css"); put("text", "body { color: #123456; }") })
        val searchOut = (search.execute(buildJsonObject {
            put("query", "#123456")
            put("path", "/workspace")
        }).single() as UIMessagePart.Text).text
        assertTrue(searchOut.contains("/workspace/assets/css/main.css"))

        move.execute(buildJsonObject {
            put("source", "/workspace/assets/css/main.css")
            put("target", "/workspace/assets/css/app.css")
        })
        assertEquals("body { color: #123456; }", repo.projectText(id, "assets/css/app.css"))

        repo.setWorkspaceYolo(id, true)
        val yoloProject = checkNotNull(repo.getById(id))
        assertTrue(yoloProject.isYoloEnabled())
        val yoloDelete = localProjectTools(yoloProject, repo, cwd).single { it.name == "workspace_delete_file" }
        assertFalse(yoloDelete.needsApproval(buildJsonObject { put("path", "/workspace/assets/css/app.css") }))
        yoloDelete.execute(buildJsonObject { put("path", "/workspace/assets/css/app.css") })
        assertTrue(runCatching { repo.projectText(id, "assets/css/app.css") }.isFailure)
    }

    @Test fun projectHtmlEditedByAbsolutePathKeepsThePriorCopy() = withProject { repo, _, project ->
        val id = project.id
        val path = "/workspace/index.html"
        repo.writeAbsoluteText(id, path, "v1", overwrite = false)
        repo.writeAbsoluteText(id, path, "v2", overwrite = true, expectedText = "v1")
        val stale = runCatching { repo.writeAbsoluteText(id, path, "bad", overwrite = true, expectedText = "v1") }
        assertTrue(stale.exceptionOrNull() is ConcurrentModificationException)
        assertEquals("v1", repo.readText(id, "index (1).html"))
        assertEquals("v2", repo.readText(id, "index.html"))
    }

    @Test fun missingProjectRemainsMissingAfterFailedReconnection() = withProject { repo, manager, project ->
        val directory = manager.filesDir(project.root)
        assertTrue(directory.delete())
        repo.checkIntegrity()
        assertEquals(WorkspaceShellStatus.FILES_MISSING.name, repo.getById(project.id)?.shellStatus)
        assertTrue(runCatching { repo.saveHtml(project.id, null, "lost") }.isFailure)
        assertTrue(runCatching {
            repo.reconnectFiles(project.id) { staged ->
                staged.resolve("partial").writeText("partial")
                error("cancelled")
            }
        }.isFailure)
        assertTrue(runCatching { repo.reconnectFiles(project.id) {} }.isFailure)
        assertFalse(directory.exists())
        repo.reconnectFiles(project.id) { it.resolve("index.html").writeText("restored") }
        assertEquals("restored", repo.readText(project.id, "index.html"))
        assertEquals(WorkspaceShellStatus.DISABLED.name, repo.getById(project.id)?.shellStatus)
    }
}

private class InMemoryWorkspaces : WorkspaceDAO {
    private val records = MutableStateFlow(emptyList<WorkspaceEntity>())
    override fun listFlow() = records
    override suspend fun getById(id: String) = records.value.singleOrNull { it.id == id }
    override suspend fun getAll() = records.value
    override suspend fun upsert(workspace: WorkspaceEntity) {
        records.value = records.value.filterNot { it.id == workspace.id } + workspace
    }

    override suspend fun updateShellStatus(id: String, shellStatus: String, updatedAt: Long): Int {
        val old = getById(id) ?: return 0
        upsert(old.copy(shellStatus = shellStatus, updatedAt = updatedAt))
        return 1
    }

    override suspend fun setShellCompatibilityMode(id: String, enabled: Boolean, updatedAt: Long) = error("Unused")
    override suspend fun deleteById(id: String) = error("Unused")
}
