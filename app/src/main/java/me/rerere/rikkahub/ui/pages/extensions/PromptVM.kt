package me.rerere.rikkahub.ui.pages.extensions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.PromptPreset
import me.rerere.rikkahub.data.model.savePromptPreset
import me.rerere.rikkahub.data.model.selectPromptPreset
import kotlin.uuid.Uuid

class PromptVM(
    private val settingsStore: SettingsStore
) : ViewModel() {
    val settings = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, Settings.dummy())

    fun updateSettings(fn: (Settings) -> Settings) {
        viewModelScope.launch {
            settingsStore.update(fn)
        }
    }

    fun editPreset(id: Uuid, edit: (PromptPreset) -> PromptPreset) {
        updateSettings { latest ->
            val existing = latest.promptPresets.firstOrNull { it.id == id } ?: return@updateSettings latest
            latest.savePromptPreset(edit(existing))
        }
    }

    fun addPreset(preset: PromptPreset, assistantId: Uuid, onSelectInChat: ((Uuid?) -> Unit)?) {
        viewModelScope.launch {
            settingsStore.update { latest ->
                val saved = latest.savePromptPreset(preset)
                if (onSelectInChat == null) saved.selectPromptPreset(assistantId, preset.id) else saved
            }
            onSelectInChat?.invoke(preset.id)
        }
    }
}
