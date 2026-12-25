package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Add01
import me.rerere.hugeicons.stroke.Remove01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.AUTO_COMPRESS_K_RANGE
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.components.ui.switchItem
import me.rerere.rikkahub.utils.formatNumber

@Composable
internal fun CompressContextDialog(
    autoEnabled: Boolean,
    autoAtK: Int,
    contextLength: Int?,
    onUpdateAutoCompress: (Boolean, Int) -> Unit,
    onDismiss: () -> Unit,
    onStop: (() -> Unit)? = null,
    onConfirm: ((additionalPrompt: String, keepRecentMessages: Int) -> Unit)? = null,
) {
    var enabled by rememberSaveable { mutableStateOf(autoEnabled) }
    var amount by rememberSaveable { mutableStateOf(autoAtK.toString()) }
    val atK = amount.toIntOrNull()?.takeIf { it in AUTO_COMPRESS_K_RANGE }
    val valid = !enabled || atK != null
    var additionalPrompt by rememberSaveable { mutableStateOf("") }
    var keepRecentText by rememberSaveable { mutableStateOf("0") }
    val keepRecentMessages = keepRecentText.toIntOrNull() ?: 0

    fun save() {
        val value = atK ?: autoAtK
        if (enabled != autoEnabled || value != autoAtK) onUpdateAutoCompress(enabled, value)
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(R.string.chat_page_compress_context_title))
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CardGroup {
                    switchItem(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        headlineContent = { Text(stringResource(R.string.setting_display_page_auto_compress_title)) },
                    )
                    if (enabled) {
                        formItem {
                            OutlinedTextField(
                                value = amount,
                                onValueChange = { input ->
                                    val digits = input.trim().removeSuffix("K").removeSuffix("k")
                                    if (digits.all { it.isDigit() }) amount = digits
                                },
                                label = { Text(stringResource(R.string.setting_display_page_auto_compress_at)) },
                                suffix = { Text("K tokens") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                isError = atK == null,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (atK != null && contextLength != null && contextLength > 0 && atK * 1_000 >= contextLength) {
                                Text(
                                    stringResource(R.string.chat_page_compress_window_warning, contextLength.formatNumber()),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }

                if (onConfirm != null && onStop == null) {
                    ManualCompressionFields(
                        additionalPrompt = additionalPrompt,
                        onPromptChange = { additionalPrompt = it },
                        keepRecentText = keepRecentText,
                        onKeepRecentChange = { keepRecentText = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = ::save) {
                Text(stringResource(R.string.chat_page_save))
            }
        },
        dismissButton = {
            if (onStop != null) {
                TextButton(onClick = {
                    onStop()
                    onDismiss()
                }) { Text(stringResource(R.string.chat_page_compress_stop)) }
            } else if (onConfirm != null) {
                TextButton(
                    enabled = valid,
                    onClick = {
                        save()
                        onConfirm(additionalPrompt, keepRecentMessages)
                    },
                ) {
                    Text(stringResource(R.string.chat_page_compress_now))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun ManualCompressionFields(
    additionalPrompt: String,
    onPromptChange: (String) -> Unit,
    keepRecentText: String,
    onKeepRecentChange: (String) -> Unit,
) {
    val keepRecentMessages = keepRecentText.toIntOrNull() ?: 0
    OutlinedTextField(
        value = additionalPrompt,
        onValueChange = onPromptChange,
        label = {
            Text(stringResource(R.string.chat_page_compress_additional_prompt))
        },
        placeholder = {
            Text(stringResource(R.string.chat_page_compress_additional_prompt_hint))
        },
        modifier = Modifier.fillMaxWidth(),
        maxLines = 4,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.chat_page_compress_keep_recent),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        FilledTonalIconButton(
            onClick = { onKeepRecentChange((keepRecentMessages - 1).toString()) },
            enabled = keepRecentMessages > 0,
        ) {
            Icon(HugeIcons.Remove01, contentDescription = stringResource(R.string.compress_context_decrease))
        }
        BasicTextField(
            value = keepRecentText,
            onValueChange = { input ->
                val digits = input.filter { it.isDigit() }.take(4)
                onKeepRecentChange(digits.trimStart('0').ifEmpty { digits.take(1) })
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.titleMediumEmphasized.copy(
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            modifier = Modifier
                .padding(horizontal = 4.dp)
                .width(56.dp)
                .background(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(12.dp),
                )
                .padding(vertical = 8.dp),
        )
        FilledTonalIconButton(
            onClick = { onKeepRecentChange((keepRecentMessages + 1).toString()) },
            enabled = keepRecentMessages < 9999,
        ) {
            Icon(HugeIcons.Add01, contentDescription = stringResource(R.string.compress_context_increase))
        }
    }
}
