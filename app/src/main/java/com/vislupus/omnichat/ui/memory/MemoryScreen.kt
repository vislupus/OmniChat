package com.vislupus.omnichat.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.data.model.MemoryItem
import com.vislupus.omnichat.data.model.MemorySource
import com.vislupus.omnichat.data.settings.AppSettings
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.ConfirmDialog
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.SettingNavRow
import com.vislupus.omnichat.ui.common.SettingSwitchRow
import com.vislupus.omnichat.ui.common.TextFieldDialog
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.Spacing
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MemoryViewModel(private val c: AppContainer) : ViewModel() {
    val items: StateFlow<List<MemoryItem>> = c.memory.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val settings: StateFlow<AppSettings> = c.settings.settings
    val pickerGroups: StateFlow<List<PickerGroup>> = combine(c.directory.observeProviders(), c.catalog.observeModels()) { p, m -> buildPickerGroups(p, m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setEnabled(on: Boolean) = c.settings.update { it.copy(memoryEnabled = on) }
    fun setAutoLearn(on: Boolean) = c.settings.update { it.copy(memoryAutoLearn = on) }
    fun setModel(ref: ModelRef?) = c.settings.update { it.copy(memoryModel = ref) }
    fun add(text: String) { viewModelScope.launch { c.memory.add(text, MemorySource.MANUAL, null) } }
    fun edit(id: Long, text: String) { viewModelScope.launch { c.memory.update(id, text) } }
    fun delete(id: Long) { viewModelScope.launch { c.memory.delete(id) } }
    fun clear() { viewModelScope.launch { c.memory.clear() } }
}

@Composable
fun MemoryScreen(onBack: () -> Unit) {
    val vm: MemoryViewModel = omniViewModel { c, _ -> MemoryViewModel(c) }
    val items by vm.items.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val groups by vm.pickerGroups.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BackTopBar(stringResource(R.string.nav_memory), onBack, actions = {
                if (items.isNotEmpty()) IconButton(onClick = { confirmClear = true }) { Icon(Lucide.Trash, contentDescription = stringResource(R.string.memory_clear)) }
            })
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { adding = true }, icon = { Icon(Lucide.Plus, null) }, text = { Text(stringResource(R.string.memory_add)) })
        },
    ) { padding ->
        LazyColumn(contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 96.dp)) {
            item {
                Text(
                    stringResource(R.string.memory_explainer),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.s),
                )
                SettingSwitchRow(stringResource(R.string.memory_enable), stringResource(R.string.memory_enable_help), s.memoryEnabled, vm::setEnabled)
                SettingSwitchRow(stringResource(R.string.memory_auto), stringResource(R.string.memory_auto_help), s.memoryAutoLearn, vm::setAutoLearn, enabled = s.memoryEnabled)
                SettingNavRow(
                    title = stringResource(R.string.memory_model),
                    subtitle = s.memoryModel?.let { shortModelName(it.modelId) } ?: stringResource(R.string.memory_model_same),
                    icon = Lucide.Bot,
                    onClick = { picker = true },
                )
                HorizontalDivider(Modifier.padding(vertical = Spacing.s))
                if (items.isEmpty()) {
                    Text(
                        stringResource(R.string.memory_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(Spacing.screenH),
                    )
                }
            }
            items(items, key = { it.id }) { m ->
                OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.screenH, vertical = Spacing.xs)) {
                    Row(Modifier.padding(start = Spacing.l, top = Spacing.xs, bottom = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(m.content, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(if (m.source == MemorySource.AUTO) R.string.memory_source_auto else R.string.memory_source_manual),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { editingId = m.id }) { Icon(Lucide.Pencil, contentDescription = stringResource(R.string.action_edit), modifier = Modifier.size(18.dp)) }
                        IconButton(onClick = { vm.delete(m.id) }) { Icon(Lucide.Trash, contentDescription = stringResource(R.string.action_delete), modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }

    if (adding) {
        TextFieldDialog(stringResource(R.string.memory_add), "", stringResource(R.string.memory_add_hint), onConfirm = vm::add, onDismiss = { adding = false }, singleLine = false)
    }
    editingId?.let { id ->
        val item = items.firstOrNull { it.id == id }
        if (item != null) {
            TextFieldDialog(stringResource(R.string.action_edit), item.content, null, onConfirm = { vm.edit(id, it) }, onDismiss = { editingId = null }, singleLine = false)
        }
    }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.memory_clear),
            text = stringResource(R.string.memory_clear_body),
            confirmLabel = stringResource(R.string.memory_clear_confirm),
            destructive = true,
            onConfirm = vm::clear,
            onDismiss = { confirmClear = false },
        )
    }
    if (picker) {
        ModelPickerSheet(
            groups = groups,
            selected = s.memoryModel,
            refreshing = emptySet(),
            onSelect = { vm.setModel(it) },
            onRefresh = {},
            onConfigureProvider = { picker = false },
            onDismiss = { picker = false },
            title = stringResource(R.string.memory_model),
        )
    }
}
