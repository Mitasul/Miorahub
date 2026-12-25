package me.rerere.rikkahub.ui.components.message.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowDataTransferVertical
import me.rerere.hugeicons.stroke.ArrowTurnBackward
import me.rerere.hugeicons.stroke.Clean
import me.rerere.hugeicons.stroke.Delete01
import me.rerere.hugeicons.stroke.Delete02
import me.rerere.hugeicons.stroke.Files02
import me.rerere.hugeicons.stroke.Folder01
import me.rerere.hugeicons.stroke.FolderAdd
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.local.PHONE_DELETE_FILES_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_EMPTY_TRASH_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_LIST_FILES_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_LIST_TRASH_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_MKDIR_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_MOVE_FILES_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_READ_FILE_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_RESTORE_TRASH_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_SCAN_STORAGE_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PHONE_SEARCH_FILES_TOOL
import me.rerere.rikkahub.data.ai.tools.local.PhoneFilesEngine
import me.rerere.rikkahub.data.ai.tools.local.formatPhoneFileSize
import me.rerere.rikkahub.utils.jsonPrimitiveOrNull

private val previewEngine by lazy { PhoneFilesEngine() }

object PhoneFilesToolUIs {
    val all: List<ToolUIRenderer> = listOf(
        PhoneScanStorageUI,
        PhoneListFilesUI,
        PhoneSearchFilesUI,
        PhoneReadFileUI,
        PhoneListTrashUI,
        PhoneMkdirUI,
        PhoneMoveFilesUI,
        PhoneDeleteFilesUI,
        PhoneRestoreTrashUI,
        PhoneEmptyTrashUI,
    )
}

private object PhoneScanStorageUI : ToolUIRenderer {
    override val toolName: String = PHONE_SCAN_STORAGE_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Clean

    @Composable
    override fun title(context: ToolUIContext): String {
        val mode = context.arguments.getStringContent("mode").orEmpty()
        return when (mode) {
            "junk" -> stringResource(R.string.phone_files_tool_scan_junk)
            "large_files" -> stringResource(R.string.phone_files_tool_scan_large)
            "duplicates" -> stringResource(R.string.phone_files_tool_scan_duplicates)
            else -> stringResource(R.string.phone_files_tool_scan_overview)
        }
    }
}

private object PhoneListFilesUI : ToolUIRenderer {
    override val toolName: String = PHONE_LIST_FILES_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Folder01

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path")?.takeIf { it.isNotBlank() } ?: "/sdcard"
        return stringResource(R.string.phone_files_tool_list, path)
    }
}

private object PhoneSearchFilesUI : ToolUIRenderer {
    override val toolName: String = PHONE_SEARCH_FILES_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Search01

    @Composable
    override fun title(context: ToolUIContext): String {
        val q = context.arguments.getStringContent("query")?.takeIf { it.isNotBlank() } ?: "*"
        return stringResource(R.string.phone_files_tool_search, q)
    }
}

private object PhoneReadFileUI : ToolUIRenderer {
    override val toolName: String = PHONE_READ_FILE_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Files02

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path").orEmpty()
        return stringResource(R.string.phone_files_tool_read, path.substringAfterLast('/').ifEmpty { path })
    }
}

private object PhoneListTrashUI : ToolUIRenderer {
    override val toolName: String = PHONE_LIST_TRASH_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Delete01

    @Composable
    override fun title(context: ToolUIContext): String =
        stringResource(R.string.phone_files_tool_list_trash)
}

private object PhoneMkdirUI : ToolUIRenderer {
    override val toolName: String = PHONE_MKDIR_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.FolderAdd

    @Composable
    override fun title(context: ToolUIContext): String {
        val path = context.arguments.getStringContent("path").orEmpty()
        return stringResource(R.string.phone_files_tool_mkdir, path)
    }
}

private object PhoneMoveFilesUI : ToolUIRenderer {
    override val toolName: String = PHONE_MOVE_FILES_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.ArrowDataTransferVertical

    private fun parseMoves(context: ToolUIContext): List<Pair<String, String>> {
        val arr = context.arguments.jsonObjectOrNull?.get("moves") as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val obj = item.jsonObjectOrNull ?: return@mapNotNull null
            val src = obj["source"]?.jsonPrimitiveOrNull?.contentOrNull ?: return@mapNotNull null
            val dst = obj["target"]?.jsonPrimitiveOrNull?.contentOrNull ?: return@mapNotNull null
            src to dst
        }
    }

    @Composable
    override fun title(context: ToolUIContext): String {
        val count = parseMoves(context).size
        return stringResource(R.string.phone_files_tool_move_title, count)
    }

    override fun hasSummary(context: ToolUIContext): Boolean = parseMoves(context).isNotEmpty()

    @Composable
    override fun Summary(context: ToolUIContext) {
        val moves = parseMoves(context)
        val previews by produceState<List<Triple<String, String, Long?>>>(
            initialValue = moves.map { (s, t) -> Triple(s, t, null) },
            key1 = moves,
        ) {
            value = withContext(Dispatchers.IO) {
                moves.map { (s, t) ->
                    val (normSrc, sz) = previewEngine.previewPathSize(s)
                    val (normDst, _) = previewEngine.previewPathSize(t)
                    Triple(normSrc, normDst, sz)
                }
            }
        }
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                previews.take(8).forEach { (src, dst, sz) ->
                    val sizeSuffix = sz?.let { " (${formatPhoneFileSize(it)})" }.orEmpty()
                    Text(
                        text = "$src → $dst$sizeSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (previews.size > 8) {
                    Text(
                        text = stringResource(R.string.phone_files_tool_more_items, previews.size - 8),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private object PhoneDeleteFilesUI : ToolUIRenderer {
    override val toolName: String = PHONE_DELETE_FILES_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Delete01

    private fun parsePaths(context: ToolUIContext): List<String> {
        val arr = context.arguments.jsonObjectOrNull?.get("paths") as? JsonArray ?: return emptyList()
        return arr.mapNotNull { it.jsonPrimitiveOrNull?.contentOrNull }
    }

    @Composable
    override fun title(context: ToolUIContext): String {
        val count = parsePaths(context).size
        return stringResource(R.string.phone_files_tool_delete_title, count)
    }

    override fun hasSummary(context: ToolUIContext): Boolean = parsePaths(context).isNotEmpty()

    @Composable
    override fun Summary(context: ToolUIContext) {
        val paths = parsePaths(context)
        val previews by produceState<List<Pair<String, Long?>>>(
            initialValue = paths.map { it to null },
            key1 = paths,
        ) {
            value = withContext(Dispatchers.IO) {
                paths.map { previewEngine.previewPathSize(it) }
            }
        }
        val knownTotal = previews.mapNotNull { it.second }.sum()
        val executedTotal = context.content.getStringContent("totalSize")
        val totalLabel = executedTotal ?: if (knownTotal > 0L) formatPhoneFileSize(knownTotal) else null

        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = if (totalLabel != null) {
                        stringResource(R.string.phone_files_tool_delete_summary_with_size, paths.size, totalLabel)
                    } else {
                        stringResource(R.string.phone_files_tool_delete_summary, paths.size)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                previews.take(8).forEach { (displayPath, sz) ->
                    val sizeText = sz?.let { " · ${formatPhoneFileSize(it)}" }.orEmpty()
                    Text(
                        text = "• $displayPath$sizeText",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (previews.size > 8) {
                    Text(
                        text = stringResource(R.string.phone_files_tool_more_items, previews.size - 8),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private object PhoneRestoreTrashUI : ToolUIRenderer {
    override val toolName: String = PHONE_RESTORE_TRASH_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.ArrowTurnBackward

    @Composable
    override fun title(context: ToolUIContext): String =
        stringResource(R.string.phone_files_tool_restore_trash)
}

private object PhoneEmptyTrashUI : ToolUIRenderer {
    override val toolName: String = PHONE_EMPTY_TRASH_TOOL
    override fun icon(context: ToolUIContext): ImageVector = HugeIcons.Delete02

    @Composable
    override fun title(context: ToolUIContext): String =
        stringResource(R.string.phone_files_tool_empty_trash)

    override fun hasSummary(context: ToolUIContext): Boolean = true

    @Composable
    override fun Summary(context: ToolUIContext) {
        val emptyAll = context.arguments.jsonObjectOrNull?.get("empty_all")?.jsonPrimitiveOrNull?.booleanOrNull == true
        val ids = (context.arguments.jsonObjectOrNull?.get("ids") as? JsonArray)
            ?.mapNotNull { it.jsonPrimitiveOrNull?.contentOrNull }
            .orEmpty()
        val stats by produceState<Pair<Int, Long>?>(null, emptyAll, ids) {
            value = withContext(Dispatchers.IO) {
                val all = previewEngine.listTrash()
                val matched = if (emptyAll || ids.isEmpty()) all else all.filter { it.id in ids.toSet() }
                matched.size to matched.sumOf { it.sizeBytes }
            }
        }
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stats?.let { (cnt, bytes) ->
                    stringResource(R.string.phone_files_tool_empty_trash_warning_stats, cnt, formatPhoneFileSize(bytes))
                } ?: stringResource(R.string.phone_files_tool_empty_trash_warning),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(10.dp),
            )
        }
    }
}
