package me.rerere.rikkahub.ui.pages.extensions

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.Copy01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.filterPersonalTools
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.assemblePrompts
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.AssistantAffectScope
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.replaceRegexes
import me.rerere.rikkahub.ui.components.ui.cardGroupItemShape
import me.rerere.rikkahub.ui.context.LocalToaster
import org.koin.compose.koinInject

@Composable
internal fun PromptPreview(
    settings: Settings,
    assistant: Assistant,
    conversation: Conversation?,
    draft: String,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val template = koinInject<TemplateTransformer>()
    val clipboard = LocalClipboard.current
    val toaster = LocalToaster.current
    val scope = rememberCoroutineScope()
    // 打开时取一次快照，避免流式回复触发反复拼接。预览只处理文字。
    val preview by produceState<Result<List<UIMessage>>?>(null) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val model = conversation?.let { settings.getChatModelOf(it) }
                    ?: settings.findModelById(assistant.chatModelId ?: settings.chatModelId) ?: Model()
                val history = conversation?.currentMessages ?: assistant.presetMessages
                val messages = if (draft.isBlank()) history else {
                    history + UIMessage.user(draft.replaceRegexes(assistant, AssistantAffectScope.USER))
                }
                settings.assemblePrompts(
                    assistant = assistant,
                    history = messages.filterPersonalTools(assistant),
                    conversationPrompt = conversation?.customSystemPrompt,
                    provider = model.findProvider(settings.providers),
                ).transforms(
                    transformers = listOf(PlaceholderTransformer, template),
                    context = context,
                    model = model,
                    assistant = assistant,
                    settings = settings,
                ).expandNotices().filter { it.toText().isNotBlank() }
            }.onFailure { if (it is CancellationException) throw it }
        }
    }
    val messages = preview?.getOrNull().orEmpty()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.9f).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.code_block_preview),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton(
                    enabled = messages.isNotEmpty(),
                    onClick = {
                        scope.launch {
                            val body = withContext(Dispatchers.Default) {
                                messages.joinToString("\n\n") { "[" + it.role.name + "]\n" + it.toText() }
                            }
                            try {
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Prompt", body)))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                toaster.show(context.getString(R.string.prompt_preset_copy_failed))
                            }
                        }
                    },
                ) { Icon(HugeIcons.Copy01, stringResource(R.string.copy_all)) }
                IconButton(onClick = onDismiss) { Icon(HugeIcons.Cancel01, stringResource(R.string.back)) }
            }
            Text(stringResource(R.string.prompt_preset_preview_scope), color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                preview == null -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
                preview?.isFailure == true -> Text(stringResource(R.string.prompt_preset_preview_failed))
                messages.isEmpty() -> Text(stringResource(R.string.prompt_preset_preview_empty))
                else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    itemsIndexed(messages) { index, message ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceBright,
                            shape = cardGroupItemShape(index, messages.size),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    message.role.promptLabel(),
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                SelectionContainer { Text(message.toText()) }
                            }
                        }
                    }
                }
            }
        }
    }
}
