package com.vislupus.omnichat.ui.chat

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.R
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.llm.Role
import com.vislupus.omnichat.ui.common.AddKeyButton
import com.vislupus.omnichat.ui.common.ChoiceDialog
import com.vislupus.omnichat.ui.common.ConfirmDialog
import com.vislupus.omnichat.ui.common.EmptyState
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.PersonaTag
import com.vislupus.omnichat.ui.common.TextFieldDialog
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing
import kotlinx.coroutines.launch
import java.io.File

data class ChatNav(
    val onOpenVoice: (Long?) -> Unit,
    val onOpenCompare: (Long?) -> Unit,
    val onOpenImages: () -> Unit,
    val onOpenPersonas: () -> Unit,
    val onOpenMemory: () -> Unit,
    val onOpenSettings: () -> Unit,
    val onOpenProviders: () -> Unit,
    val onOpenProvider: (String) -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    nav: ChatNav,
    openConversationId: Long?,
    onOpenConsumed: () -> Unit,
    startPersonaId: Long?,
    onPersonaConsumed: () -> Unit,
) {
    val vm: ChatViewModel = omniViewModel { c, _ -> ChatViewModel(c) }
    val state by vm.uiState.collectAsStateWithLifecycle()
    val conversations by vm.conversations.collectAsStateWithLifecycle()
    val groups by vm.pickerGroups.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val dictation by vm.dictation.collectAsStateWithLifecycle()
    val speakingId by vm.speakingId.collectAsStateWithLifecycle()
    val searchQuery by vm.search.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val clipboard = rememberClipboard()

    var showPicker by rememberSaveable { mutableStateOf(false) }
    var regenerateTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingVoiceMode by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(openConversationId) {
        if (openConversationId != null) {
            vm.open(openConversationId)
            onOpenConsumed()
        }
    }
    LaunchedEffect(startPersonaId) {
        if (startPersonaId != null) {
            vm.startWithPersona(startPersonaId)
            onPersonaConsumed()
        }
    }
    LaunchedEffect(Unit) {
        vm.events.collect { e ->
            when (e) {
                is ChatEvent.Show -> snackbar.showSnackbar(e.text.resolve(context))
                is ChatEvent.OpenProvider -> {
                    nav.onOpenProvider(e.providerId)
                }
            }
        }
    }
    LaunchedEffect(Unit) {
        vm.memoryLearned.collect { n ->
            val r = snackbar.showSnackbar(
                context.resources.getQuantityString(R.plurals.memory_learned, n, n),
                actionLabel = context.getString(R.string.action_view),
            )
            if (r == SnackbarResult.ActionPerformed) nav.onOpenMemory()
        }
    }

    // ---------------- Launchers ----------------
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris -> vm.attachImages(uris) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> vm.attachFiles(uris) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val p = cameraPath
        cameraPath = null
        if (p != null) {
            if (ok) vm.attachCameraFile(File(p)) else File(p).delete()
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (pendingVoiceMode) nav.onOpenVoice(state.conversationId) else vm.toggleDictation()
        } else {
            scope.launch { snackbar.showSnackbar(context.getString(R.string.voice_permission_needed)) }
        }
        pendingVoiceMode = false
    }
    fun hasMic() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                ConversationDrawer(
                    conversations = conversations,
                    selectedId = state.conversationId,
                    query = searchQuery,
                    onQueryChange = { vm.search.value = it },
                    onSelect = { summary ->
                        scope.launch { drawerState.close() }
                        if (summary.mode == com.vislupus.omnichat.data.model.ConversationMode.COMPARE) nav.onOpenCompare(summary.id) else vm.open(summary.id)
                    },
                    onNewChat = { scope.launch { drawerState.close() }; vm.newChat() },
                    onTogglePin = vm::togglePinOf,
                    onDelete = vm::deleteConversation,
                    onPersonas = { scope.launch { drawerState.close() }; nav.onOpenPersonas() },
                    onCompare = { scope.launch { drawerState.close() }; nav.onOpenCompare(null) },
                    onImages = { scope.launch { drawerState.close() }; nav.onOpenImages() },
                    onMemory = { scope.launch { drawerState.close() }; nav.onOpenMemory() },
                    onSettings = { scope.launch { drawerState.close() }; nav.onOpenSettings() },
                )
            }
        },
    ) {
        Scaffold(
            topBar = {
                ChatTopBar(
                    state = state,
                    onMenu = { scope.launch { drawerState.open() } },
                    onPickModel = { showPicker = true },
                    onNewChat = vm::newChat,
                    vm = vm,
                    onCompare = { nav.onOpenCompare(null) },
                )
            },
            bottomBar = {
                Composer(
                    text = vm.input,
                    onTextChange = { vm.input = it },
                    placeholder = stringResource(R.string.composer_placeholder, state.modelLabel?.let(::shortModelName) ?: "…"),
                    attachments = state.attachments,
                    importing = state.importing,
                    generating = state.generating,
                    webSearch = state.webSearch,
                    webSearchSupported = state.webSearchSupported,
                    dictation = dictation,
                    onAttach = { src ->
                        when (src) {
                            AttachSource.PHOTOS -> photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            AttachSource.FILES -> filePicker.launch(arrayOf("application/pdf", "text/*", "image/*", "application/json", "application/xml"))
                            AttachSource.CAMERA -> {
                                val (file, uri) = vm.newCameraTarget()
                                cameraPath = file.path
                                try {
                                    camera.launch(uri)
                                } catch (_: ActivityNotFoundException) {
                                    cameraPath = null
                                    scope.launch { snackbar.showSnackbar(context.getString(R.string.attach_no_camera)) }
                                }
                            }
                        }
                    },
                    onRemoveAttachment = vm::removeAttachment,
                    onToggleWeb = vm::toggleWebSearch,
                    onDictate = { if (hasMic() || dictation.active) vm.toggleDictation() else micPermission.launch(Manifest.permission.RECORD_AUDIO) },
                    onSend = { vm.send(context.getString(R.string.chat_new_title)) },
                    onStop = vm::stop,
                    onVoiceMode = {
                        if (hasMic()) nav.onOpenVoice(state.conversationId) else {
                            pendingVoiceMode = true
                            micPermission.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    thinking = state.thinking,
                    onThinkingChange = vm::setThinking,
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                if (state.messages.isEmpty()) {
                    ChatWelcome(
                        state = state,
                        modifier = Modifier.padding(padding),
                        onAddKey = nav.onOpenProviders,
                        onVoice = {
                            if (hasMic()) nav.onOpenVoice(null) else {
                                pendingVoiceMode = true
                                micPermission.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onCompare = { nav.onOpenCompare(null) },
                        onImages = nav.onOpenImages,
                        onPersonas = nav.onOpenPersonas,
                    )
                } else {
                    MessageList(
                        state = state,
                        padding = padding,
                        speakingId = speakingId,
                        actions = MessageActions(
                            onCopy = { copyText(clipboard, it) },
                            onSpeak = vm::toggleSpeak,
                            onRegenerate = { vm.regenerate(it) },
                            onRegenerateWith = { regenerateTarget = it },
                            onEdit = vm::editAndResend,
                            onDelete = vm::deleteMessage,
                            onRemember = vm::remember,
                        ),
                    )
                }
            }
        }
    }

    if (showPicker || regenerateTarget != null) {
        ModelPickerSheet(
            groups = groups,
            selected = state.model,
            refreshing = refreshing,
            onSelect = { ref: ModelRef ->
                val target = regenerateTarget
                if (target != null) vm.regenerate(target, ref) else vm.selectModel(ref)
            },
            onToggleFavorite = vm::toggleFavorite,
            onRefresh = { vm.refreshModels(it) },
            onConfigureProvider = { showPicker = false; regenerateTarget = null; nav.onOpenProvider(it) },
            onDismiss = { showPicker = false; regenerateTarget = null },
            title = stringResource(if (regenerateTarget != null) R.string.picker_title_regenerate else R.string.picker_title),
        )
    }
}

@Composable
private fun MessageList(state: ChatUiState, padding: PaddingValues, speakingId: Long?, actions: MessageActions) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val newestFirst = remember(state.messages) { state.messages.asReversed() }
    val atBottom by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 60 } }
    val lastUserId = state.messages.lastOrNull { it.message.role == Role.USER }?.message?.id
    LaunchedEffect(lastUserId) {
        if (lastUserId != null) listState.animateScrollToItem(0)
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(
                start = Spacing.screenH,
                end = Spacing.screenH,
                top = padding.calculateTopPadding() + Spacing.s,
                bottom = padding.calculateBottomPadding() + Spacing.l,
            ),
            verticalArrangement = Arrangement.spacedBy(Spacing.l),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(newestFirst, key = { it.message.id }, contentType = { it.message.role }) { item ->
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = Spacing.readingMax).fillMaxWidth()) {
                        if (item.message.role == Role.USER) {
                            UserMessage(item, actions)
                        } else {
                            AssistantMessage(
                                item = item,
                                actions = actions,
                                showTokens = state.showTokens,
                                isSpeaking = speakingId == item.message.id,
                                modelLabel = item.message.model?.let { ref ->
                                    if (ref == state.model) state.modelLabel else null
                                },
                                persona = state.persona,
                            )
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = !atBottom,
            enter = fadeIn() + scaleIn(),
            exit = fadeOut() + scaleOut(),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = Spacing.l, bottom = padding.calculateBottomPadding() + Spacing.l),
        ) {
            SmallFloatingActionButton(onClick = { scope.launch { listState.animateScrollToItem(0) } }) {
                Icon(Lucide.ChevronDown, contentDescription = stringResource(R.string.action_scroll_bottom))
            }
        }
    }
}

@Composable
private fun ChatTopBar(
    state: ChatUiState,
    onMenu: () -> Unit,
    onPickModel: () -> Unit,
    onNewChat: () -> Unit,
    vm: ChatViewModel,
    onCompare: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    val conv = state.conversation
    // Custom bar (not TopAppBar): the title has two lines (model + persona/title) and must never
    // overflow into the message list.
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 64.dp)
                .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onMenu) { Icon(Lucide.Menu, contentDescription = stringResource(R.string.action_open_drawer)) }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                ModelTitleButton(state, onPickModel)
                val persona = state.persona
                if (persona != null) {
                    Spacer(Modifier.height(Spacing.xs))
                    PersonaTag(persona)
                } else if (conv != null) {
                    Text(
                        conv.title,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = Spacing.xxs, start = Spacing.s, end = Spacing.s),
                    )
                }
            }
            IconButton(onClick = onNewChat) { Icon(Lucide.MessageSquarePlus, contentDescription = stringResource(R.string.action_new_chat)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Lucide.EllipsisVertical, contentDescription = stringResource(R.string.action_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (conv != null) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_rename)) }, leadingIcon = { Icon(Lucide.Pencil, null) }, onClick = { menu = false; dialog = "rename" })
                        DropdownMenuItem(
                            text = { Text(stringResource(if (conv.pinned) R.string.chat_unpin else R.string.chat_pin)) },
                            leadingIcon = { Icon(if (conv.pinned) Lucide.PinOff else Lucide.Pin, null) },
                            onClick = { menu = false; vm.togglePin() },
                        )
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_system_prompt)) }, leadingIcon = { Icon(Lucide.Drama, null) }, onClick = { menu = false; dialog = "system" })
                        DropdownMenuItem(text = { Text(stringResource(R.string.chat_temperature)) }, leadingIcon = { Icon(Lucide.ThermometerSun, null) }, onClick = { menu = false; dialog = "temperature" })
                        if (state.memoryActive || !conv.useMemory) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (conv.useMemory) R.string.chat_memory_off else R.string.chat_memory_on)) },
                                leadingIcon = { Icon(Lucide.Brain, null) },
                                onClick = { menu = false; vm.toggleMemory() },
                            )
                        }
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.nav_compare)) }, leadingIcon = { Icon(Lucide.Columns2, null) }, onClick = { menu = false; onCompare() })
                    if (conv != null) {
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Lucide.Trash, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; dialog = "delete" },
                        )
                    }
                }
            }
        }
    }
    when (dialog) {
        "rename" -> if (conv != null) TextFieldDialog(
            title = stringResource(R.string.chat_rename),
            initial = conv.title,
            label = null,
            onConfirm = vm::rename,
            onDismiss = { dialog = null },
        )
        "system" -> if (conv != null) TextFieldDialog(
            title = stringResource(R.string.chat_system_prompt),
            initial = conv.systemPrompt.orEmpty(),
            label = stringResource(R.string.chat_system_prompt_hint),
            singleLine = false,
            allowEmpty = true,
            onConfirm = vm::setSystemPrompt,
            onDismiss = { dialog = null },
        )
        "temperature" -> if (conv != null) ChoiceDialog(
            title = stringResource(R.string.chat_temperature),
            options = listOf<Pair<Double?, String>>(null to stringResource(R.string.temperature_default)) +
                listOf(0.0, 0.3, 0.7, 1.0, 1.3).map { it to stringResource(R.string.temperature_value, it) },
            selected = conv.temperature,
            onSelect = vm::setTemperature,
            onDismiss = { dialog = null },
        )
        "delete" -> if (conv != null) ConfirmDialog(
            title = stringResource(R.string.chat_delete_confirm_title),
            text = stringResource(R.string.chat_delete_confirm_body),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = { vm.deleteConversation(conv.id) },
            onDismiss = { dialog = null },
        )
    }
}

@Composable
private fun ModelTitleButton(state: ChatUiState, onClick: () -> Unit) {
    val c = OmniTheme.extra.forProvider(state.model?.providerId)
    Surface(onClick = onClick, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = Spacing.m, end = Spacing.s, top = Spacing.xs + Spacing.xxs, bottom = Spacing.xs + Spacing.xxs), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(c.label, CircleShape))
            Spacer(Modifier.width(Spacing.s))
            Text(
                text = state.modelLabel?.let(::shortModelName) ?: stringResource(R.string.picker_choose_model),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
            Icon(Lucide.ChevronDown, contentDescription = stringResource(R.string.picker_title), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun ChatWelcome(
    state: ChatUiState,
    modifier: Modifier,
    onAddKey: () -> Unit,
    onVoice: () -> Unit,
    onCompare: () -> Unit,
    onImages: () -> Unit,
    onPersonas: () -> Unit,
) {
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (!state.anyProviderUsable) {
            EmptyState(
                icon = Lucide.KeyRound,
                title = stringResource(R.string.welcome_no_key_title),
                body = stringResource(R.string.welcome_no_key_body),
                action = { AddKeyButton(onAddKey) },
            )
            return@Column
        }
        Spacer(Modifier.height(Spacing.xxl))
        val persona = state.pendingPersona
        Text(
            text = if (persona != null) (persona.emoji + " " + persona.name).trim() else stringResource(R.string.welcome_title),
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(Spacing.s))
        Text(
            text = if (persona != null) stringResource(R.string.welcome_persona_body) else stringResource(R.string.welcome_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(Spacing.xl))
        Column(Modifier.widthIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            WelcomeTile(Lucide.AudioLines, stringResource(R.string.welcome_tile_voice), stringResource(R.string.welcome_tile_voice_body), onVoice)
            WelcomeTile(Lucide.Columns2, stringResource(R.string.welcome_tile_compare), stringResource(R.string.welcome_tile_compare_body), onCompare)
            WelcomeTile(Lucide.WandSparkles, stringResource(R.string.welcome_tile_image), stringResource(R.string.welcome_tile_image_body), onImages)
            WelcomeTile(Lucide.Drama, stringResource(R.string.welcome_tile_personas), stringResource(R.string.welcome_tile_personas_body), onPersonas)
        }
        Spacer(Modifier.height(Spacing.xxl))
    }
}

@Composable
private fun WelcomeTile(icon: ImageVector, title: String, body: String, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(Spacing.l), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Spacing.l))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
