package me.rerere.rikkahub.ui.pages.extensions.workspace

import android.webkit.MimeTypeMap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.ui.toast.ToastType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.ProjectPaths
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.ui.theme.JetbrainsMono
import me.rerere.ui.webview.WebView
import me.rerere.ui.webview.rememberWebViewState
import me.rerere.workspace.WorkspaceStorageArea
import org.koin.compose.koinInject

/**
 * 工作区文本文件编辑/预览页.
 *
 * FILES 区文件可编辑并保存; LINUX (rootfs) 区文件仅只读预览 (readOnly), 避免误改系统文件.
 */
@Composable
fun WorkspaceFileEditorPage(
    id: String,
    area: WorkspaceStorageArea,
    path: String,
) {
    val repository = koinInject<WorkspaceRepository>()
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val editable = area == WorkspaceStorageArea.FILES
    val fileName = path.substringAfterLast('/').ifBlank { path }
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val supportsPreview = extension in setOf("html", "htm", "svg")
    var showPreview by rememberSaveable(id, area, path) { mutableStateOf(supportsPreview) }

    // 不能用 rememberTextFieldState: 它会把全文存进 saved state Bundle, 大文件切后台时触发 TransactionTooLargeException (#1953).
    // 内容本就由下方 LaunchedEffect 从磁盘加载, 无需 saveable.
    val textState = remember(id, area, path) { TextFieldState() }
    var original by remember(id, area, path) { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(id, area, path) {
        loading = true
        loadError = null
        runCatching {
            repository.readTextForPreview(id, area, path)
        }.onSuccess { content ->
            original = content
            textState.setTextAndPlaceCursorAtEnd(content)
            loading = false
        }.onFailure {
            loadError = it.message ?: "读取文件失败"
            loading = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = fileName,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = { BackButton() },
                actions = {
                    if (supportsPreview && !loading && loadError == null) {
                        TextButton(onClick = { showPreview = !showPreview }) {
                            Text(stringResource(if (showPreview) R.string.workspace_editor_source else R.string.workspace_editor_preview))
                        }
                    }
                    if (editable && !loading && loadError == null) {
                        TextButton(
                            onClick = {
                                if (saving) return@TextButton
                                saving = true
                                val edited = textState.text.toString()
                                scope.launch {
                                    try {
                                        val previous = repository.saveEditorText(id, path, original, edited)
                                        original = edited
                                        val message = if (previous == null) {
                                            context.getString(R.string.workspace_editor_saved)
                                        } else {
                                            context.getString(R.string.workspace_editor_saved_version, previous)
                                        }
                                        toaster.show(message, type = ToastType.Success)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: ConcurrentModificationException) {
                                        toaster.show(context.getString(R.string.workspace_editor_changed), type = ToastType.Error)
                                    } catch (e: Exception) {
                                        toaster.show(e.message ?: context.getString(R.string.error_title_operation), type = ToastType.Error)
                                    } finally {
                                        saving = false
                                    }
                                }
                            },
                            enabled = !saving && textState.text.toString() != original,
                        ) {
                            Text(stringResource(R.string.common_save))
                        }
                    }
                },
                colors = CustomColors.topBarColors,
            )
        },
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        when {
            loading -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }

            loadError != null -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
            ) {
                Text(
                    text = loadError ?: "",
                    color = MaterialTheme.colorScheme.error,
                )
            }

            showPreview -> WorkspaceWebPreview(
                workspaceId = id,
                area = area,
                path = path,
                repository = repository,
                content = textState.text.toString(),
                isSvg = extension == "svg",
                modifier = Modifier.fillMaxSize().padding(innerPadding),
            )

            else -> TextField(
                state = textState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding(),
                readOnly = !editable,
                lineLimits = TextFieldLineLimits.MultiLine(),
                textStyle = LocalTextStyle.current.copy(
                    fontFamily = JetbrainsMono,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                ),
            )
        }
    }
}

private const val WORKSPACE_PREVIEW_HOST = "workspace.miorahub.local"

@Composable
private fun WorkspaceWebPreview(
    workspaceId: String,
    area: WorkspaceStorageArea,
    path: String,
    repository: WorkspaceRepository,
    content: String,
    isSvg: Boolean,
    modifier: Modifier = Modifier,
) {
    val latestContent by rememberUpdatedState(content)
    val normalizedCurrent = remember(path) { path.trimStart('/') }
    val parentPrefix = remember(normalizedCurrent) {
        normalizedCurrent.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
    }
    val baseUrl = "https://$WORKSPACE_PREVIEW_HOST/$parentPrefix"
    val state = rememberWebViewState(
        data = content,
        baseUrl = baseUrl,
        mimeType = if (isSvg) "image/svg+xml" else "text/html",
        settings = {
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        },
    )
    val interceptor = remember(workspaceId, area, normalizedCurrent, repository) {
        interceptor@{ request: WebResourceRequest ->
            val url = request.url ?: return@interceptor null
            if (!url.host.equals(WORKSPACE_PREVIEW_HOST, ignoreCase = true)) return@interceptor null
            val rawPath = runCatching {
                URLDecoder.decode((url.path ?: "").replace("+", "%2B"), "UTF-8")
            }.getOrNull()?.trimStart('/') ?: return@interceptor emptyNotFoundResponse()
            val resolved = runCatching {
                if (area == WorkspaceStorageArea.FILES) {
                    ProjectPaths.relative("/workspace/$rawPath")
                } else {
                    rawPath.takeIf {
                        it.isNotBlank() && '\\' !in it && it.split('/').none { part -> part == ".." || part == "." || part.isEmpty() }
                    } ?: error("Invalid path")
                }
            }.getOrNull() ?: return@interceptor emptyNotFoundResponse()

            val bytes = if (resolved == normalizedCurrent) {
                latestContent.toByteArray(Charsets.UTF_8)
            } else {
                runCatching {
                    runBlocking(Dispatchers.IO) {
                        ByteArrayOutputStream().also { out ->
                            repository.exportFile(workspaceId, area, resolved, out)
                        }.toByteArray()
                    }
                }.getOrNull() ?: return@interceptor emptyNotFoundResponse()
            }
            val mime = previewMimeType(resolved)
            val charset = if (mime.startsWith("text/") || mime == "application/javascript" || mime == "application/json") "UTF-8" else null
            WebResourceResponse(mime, charset, ByteArrayInputStream(bytes)).apply {
                responseHeaders = mapOf(
                    "Access-Control-Allow-Origin" to "*",
                    "Cache-Control" to "no-store",
                )
            }
        }
    }
    SideEffect {
        state.requestInterceptor = interceptor
    }
    WebView(state = state, modifier = modifier)
}

private fun emptyNotFoundResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", mapOf("Access-Control-Allow-Origin" to "*"), ByteArrayInputStream(ByteArray(0)))

private fun previewMimeType(path: String): String {
    val ext = path.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs", "cjs" -> "application/javascript"
        "json", "map" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "woff" -> "font/woff"
        "woff2" -> "font/woff2"
        "ttf" -> "font/ttf"
        "wasm" -> "application/wasm"
        "md", "txt" -> "text/plain"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }
}
