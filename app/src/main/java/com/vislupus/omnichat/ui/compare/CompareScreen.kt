package com.vislupus.omnichat.ui.compare

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.R
import com.vislupus.omnichat.ui.chat.AssistantMessage
import com.vislupus.omnichat.ui.chat.AttachSource
import com.vislupus.omnichat.ui.chat.Composer
import com.vislupus.omnichat.ui.chat.DictationState
import com.vislupus.omnichat.ui.chat.MessageActions
import com.vislupus.omnichat.ui.chat.UserMessage
import com.vislupus.omnichat.ui.chat.copyText
import com.vislupus.omnichat.ui.chat.rememberClipboard
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.EmptyState
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CompareScreen(onBack: () -> Unit, onOpenProvider: (String) -> Unit) {
    val vm: CompareViewModel = omniViewModel { c, h -> CompareViewModel(c, h) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val groups by vm.pickerGroups.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val clipboard = rememberClipboard()
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { vm.attachImages(it) }

    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it.resolve(context)) } }

    val actions = MessageActions(
        onCopy = { copyText(clipboard, it) },
        onSpeak = null,
        onRegenerate = vm::regenerate,
        onRegenerateWith = null,
        onEdit = null,
        onDelete = vm::deleteMessage,
        onRemember = vm::remember,
    )

    Scaffold(
        topBar = { BackTopBar(title = stringResource(R.string.nav_compare), onBack = onBack) },
        bottomBar = {
            Composer(
                text = vm.input,
                onTextChange = { vm.input = it },
                placeholder = stringResource(R.string.compare_placeholder),
                attachments = state.attachments,
                importing = state.importing,
                generating = state.generating,
                webSearch = false,
                webSearchSupported = false,
                dictation = DictationState(),
                onAttach = { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                attachSources = setOf(AttachSource.PHOTOS),
                onRemoveAttachment = vm::removeAttachment,
                onToggleWeb = {},
                onDictate = null,
                onSend = { vm.send(context.getString(R.string.compare_new_title)) },
                onStop = vm::stop,
                onVoiceMode = null,
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = Spacing.screenH,
                end = Spacing.screenH,
                top = padding.calculateTopPadding(),
                bottom = padding.calculateBottomPadding() + Spacing.l,
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.l),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "models") {
                Column {
                    Text(stringResource(R.string.compare_models_label), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        items(state.models, key = { it.key() }) { ref ->
                            val c = OmniTheme.extra.forProvider(ref.providerId)
                            InputChip(
                                selected = true,
                                onClick = { vm.removeModel(ref) },
                                label = { Text(shortModelName(state.labels[ref] ?: ref.modelId), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                trailingIcon = {
                                    Icon(Lucide.X, contentDescription = stringResource(R.string.compare_remove_model), modifier = Modifier.size(InputChipDefaults.IconSize))
                                },
                                colors = InputChipDefaults.inputChipColors(selectedContainerColor = c.container, selectedLabelColor = c.onContainer, selectedTrailingIconColor = c.onContainer),
                            )
                        }
                        if (state.models.size < CompareViewModel.MAX_MODELS) {
                            item(key = "add") {
                                AssistChip(
                                    onClick = { showPicker = true },
                                    label = { Text(stringResource(R.string.compare_add_model)) },
                                    leadingIcon = { Icon(Lucide.Plus, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                )
                            }
                        }
                    }
                }
            }
            if (state.turns.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        icon = Lucide.Columns2,
                        title = stringResource(R.string.compare_empty_title),
                        body = stringResource(R.string.compare_empty_body),
                    )
                }
            }
            items(state.turns, key = { it.user.message.id }) { turn ->
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.m), modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = Spacing.readingMax)) { UserMessage(turn.user, actions) }
                    }
                    for (reply in turn.replies) {
                        OutlinedCard(Modifier.fillMaxWidth()) {
                            AssistantMessage(
                                item = reply,
                                actions = actions,
                                showTokens = true,
                                isSpeaking = false,
                                modelLabel = reply.message.model?.let { state.labels[it] },
                                modifier = Modifier.padding(Spacing.m),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showPicker) {
        ModelPickerSheet(
            groups = groups,
            selected = null,
            refreshing = refreshing,
            onSelect = vm::addModel,
            onToggleFavorite = vm::toggleFavorite,
            onRefresh = vm::refreshModels,
            onConfigureProvider = { showPicker = false; onOpenProvider(it) },
            onDismiss = { showPicker = false },
            title = stringResource(R.string.compare_add_model),
        )
    }
}
