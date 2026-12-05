package com.vislupus.omnichat.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.R
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.ConfirmDialog
import com.vislupus.omnichat.ui.common.SectionHeader
import com.vislupus.omnichat.ui.common.TextFieldDialog
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing

@Composable
fun ProvidersScreen(onBack: () -> Unit, onEdit: (String?) -> Unit) {
    val vm: SettingsViewModel = omniViewModel { c, _ -> SettingsViewModel(c) }
    val providers by vm.providers.collectAsStateWithLifecycle()
    Scaffold(topBar = { BackTopBar(stringResource(R.string.settings_providers), onBack) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.providers_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.s),
            )
            SectionHeader(stringResource(R.string.providers_builtin))
            providers.filter { !it.isCustom }.forEach { p -> ProviderRow(p) { onEdit(p.id) } }
            SectionHeader(stringResource(R.string.providers_custom))
            providers.filter { it.isCustom }.forEach { p -> ProviderRow(p) { onEdit(p.id) } }
            Text(
                stringResource(R.string.providers_custom_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.s),
            )
            OutlinedButton(onClick = { onEdit(null) }, modifier = Modifier.padding(horizontal = Spacing.screenH)) {
                Icon(Lucide.Plus, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.s))
                Text(stringResource(R.string.providers_add_custom))
            }
            Spacer(Modifier.height(Spacing.xxl))
        }
    }
}

@Composable
private fun ProviderRow(p: ProviderInfo, onClick: () -> Unit) {
    val c = OmniTheme.extra.forProvider(p.id)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.screenH, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(12.dp).background(c.label, CircleShape))
        Spacer(Modifier.width(Spacing.l))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (p.isCustom) p.baseUrl else stringResource(if (p.hasKey) R.string.providers_key_saved else R.string.providers_key_missing),
                style = MaterialTheme.typography.bodyMedium,
                color = if (p.hasKey || p.isCustom) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(Lucide.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ProviderEditScreen(onBack: () -> Unit) {
    val vm: ProviderEditViewModel = omniViewModel { c, h -> ProviderEditViewModel(c, h) }
    val state by vm.state.collectAsStateWithLifecycle()
    val closed by vm.closed.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val snackbar = remember { SnackbarHostState() }
    var name by rememberSaveable(state.id) { mutableStateOf(state.name) }
    var url by rememberSaveable(state.id) { mutableStateOf(state.baseUrl) }
    var key by rememberSaveable { mutableStateOf("") }
    var showKey by rememberSaveable { mutableStateOf(false) }
    var addModel by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(state.name, state.baseUrl) {
        if (name.isEmpty()) name = state.name
        if (url.isEmpty()) url = state.baseUrl
    }
    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it.resolve(context)) } }
    LaunchedEffect(closed) { if (closed) onBack() }

    val title = if (state.isNew) stringResource(R.string.providers_add_custom) else state.name
    Scaffold(
        topBar = {
            BackTopBar(title, onBack, actions = {
                if (state.isCustom && !state.isNew) {
                    IconButton(onClick = { confirmDelete = true }) { Icon(Lucide.Trash, contentDescription = stringResource(R.string.providers_delete)) }
                }
            })
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.screenH),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            if (state.isCustom) {
                Text(stringResource(R.string.providers_presets), style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    ProviderPresets.forEach { preset ->
                        AssistChip(onClick = { name = preset.name; url = preset.url }, label = { Text(preset.name) })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text(stringResource(R.string.providers_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    label = { Text(stringResource(R.string.providers_base_url)) },
                    supportingText = { Text(stringResource(R.string.providers_base_url_help)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            OutlinedTextField(
                value = key,
                onValueChange = { key = it.trim() },
                label = { Text(stringResource(R.string.providers_api_key)) },
                placeholder = { Text(stringResource(if (state.hasKey) R.string.providers_key_placeholder_saved else R.string.providers_key_placeholder)) },
                supportingText = { Text(stringResource(if (state.isCustom) R.string.providers_key_optional else R.string.providers_key_help)) },
                singleLine = true,
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(if (showKey) Lucide.EyeOff else Lucide.Eye, contentDescription = stringResource(if (showKey) R.string.providers_hide_key else R.string.providers_show_key))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            keyPageFor(state.id)?.let { page ->
                TextButton(onClick = { runCatching { uri.openUri(page) } }) {
                    Icon(Lucide.ExternalLink, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(Spacing.s))
                    Text(stringResource(R.string.providers_get_key))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = {
                        vm.saveAndTest(name, url, key.takeIf { it.isNotBlank() })
                        key = ""
                    },
                    enabled = !state.busy,
                ) {
                    if (state.busy) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                        Spacer(Modifier.width(Spacing.s))
                    }
                    Text(stringResource(R.string.providers_save_test))
                }
                if (state.hasKey) {
                    TextButton(onClick = vm::removeKey) { Text(stringResource(R.string.providers_remove_key), color = MaterialTheme.colorScheme.error) }
                }
            }
            Text(stringResource(R.string.providers_key_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            if (!state.isNew) {
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.providers_models), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    TextButton(onClick = { addModel = true }) { Text(stringResource(R.string.providers_add_model)) }
                }
                if (state.chatModels.isEmpty()) {
                    Text(stringResource(R.string.providers_models_empty), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.chatModels.forEach { m ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { vm.toggleFavorite(m) }) {
                            Icon(
                                Lucide.Star,
                                contentDescription = stringResource(if (m.favorite) R.string.picker_unfavorite else R.string.picker_favorite),
                                tint = if (m.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(m.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (m.displayName != m.modelId) Text(m.modelId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { vm.makeDefault(m) }) { Text(stringResource(R.string.providers_make_default)) }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.xxl))
        }
    }
    if (addModel) {
        TextFieldDialog(
            title = stringResource(R.string.providers_add_model),
            initial = "",
            label = stringResource(R.string.providers_model_id),
            onConfirm = vm::addManualModel,
            onDismiss = { addModel = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = stringResource(R.string.providers_delete),
            text = stringResource(R.string.providers_delete_body),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = vm::deleteProvider,
            onDismiss = { confirmDelete = false },
        )
    }
}
