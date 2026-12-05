package com.vislupus.omnichat.ui.personas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.data.model.Persona
import com.vislupus.omnichat.data.repo.PersonaDraft
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.ChoiceDialog
import com.vislupus.omnichat.ui.common.ConfirmDialog
import com.vislupus.omnichat.ui.common.EmptyState
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.ProviderChip
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.Spacing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PersonasViewModel(private val c: AppContainer, handle: SavedStateHandle) : ViewModel() {
    val personas: StateFlow<List<Persona>> = c.personas.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val pickerGroups: StateFlow<List<PickerGroup>> = combine(c.directory.observeProviders(), c.catalog.observeModels()) { p, m -> buildPickerGroups(p, m) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val editId: Long? = handle.get<Long>("personaId")?.takeIf { it > 0 }
    val editing = MutableStateFlow<PersonaDraft?>(null)
    val saved = MutableStateFlow(false)

    init {
        viewModelScope.launch {
            editing.value = editId?.let { id -> c.personas.get(id) }?.let {
                PersonaDraft(it.name, it.emoji, it.systemPrompt, it.model, it.temperature, it.webSearch)
            } ?: PersonaDraft("", "", "", null, null, false)
        }
    }

    fun update(transform: (PersonaDraft) -> PersonaDraft) {
        editing.value = editing.value?.let(transform)
    }

    fun save() {
        val d = editing.value ?: return
        if (d.name.isBlank() || d.systemPrompt.isBlank()) return
        viewModelScope.launch {
            c.personas.save(editId, d)
            saved.value = true
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch { c.personas.delete(id) }
    }
}

@Composable
fun PersonasScreen(onBack: () -> Unit, onStartChat: (Long) -> Unit, onEdit: (Long?) -> Unit) {
    val vm: PersonasViewModel = omniViewModel { c, h -> PersonasViewModel(c, h) }
    val personas by vm.personas.collectAsStateWithLifecycle()
    var confirmDelete by rememberSaveable { mutableStateOf<Long?>(null) }
    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.nav_personas), onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(null) },
                icon = { Icon(Lucide.Plus, contentDescription = null) },
                text = { Text(stringResource(R.string.personas_new)) },
            )
        },
    ) { padding ->
        if (personas.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(Lucide.Drama, stringResource(R.string.personas_empty_title), stringResource(R.string.personas_empty_body))
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = Spacing.screenH, end = Spacing.screenH, top = padding.calculateTopPadding() + Spacing.s, bottom = padding.calculateBottomPadding() + 96.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                items(personas, key = { it.id }) { p ->
                    ElevatedCard(onClick = { onStartChat(p.id) }, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(Spacing.l)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = CircleShape, modifier = Modifier.size(40.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(p.emoji.ifBlank { p.name.take(1).uppercase() }, style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                                Spacer(Modifier.width(Spacing.m))
                                Text(p.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                IconButton(onClick = { onEdit(p.id) }) { Icon(Lucide.Pencil, contentDescription = stringResource(R.string.action_edit)) }
                                IconButton(onClick = { confirmDelete = p.id }) { Icon(Lucide.Trash, contentDescription = stringResource(R.string.action_delete)) }
                            }
                            Spacer(Modifier.height(Spacing.s))
                            Text(p.systemPrompt, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            if (p.model != null || p.webSearch) {
                                Spacer(Modifier.height(Spacing.s))
                                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                    p.model?.let { ProviderChip(it.providerId, shortModelName(it.modelId)) }
                                    if (p.webSearch) ProviderChip(null, stringResource(R.string.composer_web_search))
                                }
                            }
                            Spacer(Modifier.height(Spacing.s))
                            Text(stringResource(R.string.personas_tap_to_chat), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
    }
    confirmDelete?.let { id ->
        ConfirmDialog(
            title = stringResource(R.string.personas_delete_title),
            text = null,
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = { vm.delete(id) },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
fun PersonaEditScreen(onBack: () -> Unit) {
    val vm: PersonasViewModel = omniViewModel { c, h -> PersonasViewModel(c, h) }
    val draft by vm.editing.collectAsStateWithLifecycle()
    val saved by vm.saved.collectAsStateWithLifecycle()
    val groups by vm.pickerGroups.collectAsStateWithLifecycle()
    var picker by rememberSaveable { mutableStateOf(false) }
    var tempDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(saved) { if (saved) onBack() }
    val d = draft ?: return
    Scaffold(topBar = { BackTopBar(stringResource(if (d.name.isEmpty()) R.string.personas_new else R.string.personas_edit), onBack) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.screenH),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                OutlinedTextField(
                    value = d.emoji,
                    onValueChange = { v -> vm.update { it.copy(emoji = v.take(4)) } },
                    label = { Text(stringResource(R.string.personas_icon)) },
                    singleLine = true,
                    modifier = Modifier.width(96.dp),
                )
                OutlinedTextField(
                    value = d.name,
                    onValueChange = { v -> vm.update { it.copy(name = v.take(60)) } },
                    label = { Text(stringResource(R.string.personas_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = d.systemPrompt,
                onValueChange = { v -> vm.update { it.copy(systemPrompt = v) } },
                label = { Text(stringResource(R.string.personas_prompt)) },
                supportingText = { Text(stringResource(R.string.personas_prompt_help)) },
                minLines = 6,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.personas_model), style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                OutlinedButton(onClick = { picker = true }) {
                    Text(d.model?.let { shortModelName(it.modelId) } ?: stringResource(R.string.personas_model_default), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (d.model != null) TextButton(onClick = { vm.update { it.copy(model = null) } }) { Text(stringResource(R.string.action_clear)) }
            }
            OutlinedButton(onClick = { tempDialog = true }) {
                Text(stringResource(R.string.chat_temperature) + ": " + (d.temperature?.toString() ?: stringResource(R.string.temperature_default)))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.composer_web_search), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.personas_web_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = d.webSearch, onCheckedChange = { v -> vm.update { it.copy(webSearch = v) } })
            }
            Button(onClick = vm::save, enabled = d.name.isNotBlank() && d.systemPrompt.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
    if (picker) {
        ModelPickerSheet(
            groups = groups,
            selected = d.model,
            refreshing = emptySet(),
            onSelect = { ref: ModelRef -> vm.update { it.copy(model = ref) } },
            onRefresh = {},
            onConfigureProvider = { picker = false },
            onDismiss = { picker = false },
        )
    }
    if (tempDialog) {
        ChoiceDialog(
            title = stringResource(R.string.chat_temperature),
            options = listOf<Pair<Double?, String>>(null to stringResource(R.string.temperature_default)) +
                listOf(0.0, 0.3, 0.7, 1.0, 1.3).map { it to stringResource(R.string.temperature_value, it) },
            selected = d.temperature,
            onSelect = { t -> vm.update { it.copy(temperature = t) } },
            onDismiss = { tempDialog = false },
        )
    }
}
