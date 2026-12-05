package com.vislupus.omnichat.ui.images

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.R
import com.vislupus.omnichat.container
import com.vislupus.omnichat.data.model.GeneratedImage
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.EmptyState
import com.vislupus.omnichat.ui.common.LocalImage
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.ProviderChip
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniShape
import com.vislupus.omnichat.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImageStudioScreen(onBack: () -> Unit, onOpenProvider: (String) -> Unit) {
    val vm: ImageStudioViewModel = omniViewModel { c, _ -> ImageStudioViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val images by vm.images.collectAsStateWithLifecycle()
    val groups by vm.imagePickerGroups.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var viewing by remember { mutableStateOf<GeneratedImage?>(null) }
    var pendingSave by remember { mutableStateOf<GeneratedImage?>(null) }
    var showPicker by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it.resolve(context)) } }

    val refPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) vm.setReference(uri) }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val img = pendingSave
        pendingSave = null
        if (uri != null && img != null) vm.saveTo(img, uri)
    }

    Scaffold(
        topBar = { BackTopBar(stringResource(R.string.nav_images), onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            PromptPanel(
                state = state,
                prompt = vm.prompt,
                onPromptChange = { vm.prompt = it },
                onProvider = vm::setProvider,
                onSize = vm::setSize,
                onPickModel = { showPicker = true },
                onPickReference = { refPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                onClearReference = { vm.setReference(null) },
                onGenerate = vm::generate,
                onAddKey = { onOpenProvider(state.providerId) },
            )
        },
    ) { padding ->
        if (images.isEmpty() && !state.generating) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(Lucide.WandSparkles, stringResource(R.string.images_empty_title), stringResource(R.string.images_empty_body))
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                contentPadding = PaddingValues(
                    start = Spacing.screenH, end = Spacing.screenH,
                    top = padding.calculateTopPadding() + Spacing.s, bottom = padding.calculateBottomPadding() + Spacing.l,
                ),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.generating) {
                    item(key = "generating") {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium, modifier = Modifier.aspectRatio(1f)) {
                            Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        }
                    }
                }
                items(images, key = { it.id }) { img ->
                    val file = remember(img.relPath) { runCatching { context.container.files.resolve(img.relPath) }.getOrNull() }
                    LocalImage(
                        file = file,
                        contentDescription = img.prompt,
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable(role = Role.Image) { viewing = img },
                        maxPx = 480,
                    )
                }
            }
        }
    }

    viewing?.let { img ->
        ImageViewer(
            image = img,
            onDismiss = { viewing = null },
            onShare = {
                val uri = vm.shareUri(img)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = img.mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(Intent.createChooser(send, null))
                } catch (_: ActivityNotFoundException) {
                }
            },
            onSave = {
                pendingSave = img
                saver.launch("omnichat-" + img.uuid.take(8) + "." + (if (img.mimeType.contains("jpeg")) "jpg" else "png"))
            },
            onReuse = { vm.useAsReference(img); vm.prompt = img.prompt; viewing = null },
            onDelete = { vm.delete(img); viewing = null },
        )
    }

    if (showPicker) {
        ModelPickerSheet(
            groups = groups,
            selected = com.vislupus.omnichat.llm.ModelRef(state.providerId, state.model),
            refreshing = emptySet(),
            onSelect = vm::setModel,
            onRefresh = { vm.refreshModels() },
            onConfigureProvider = { showPicker = false; onOpenProvider(it) },
            onDismiss = { showPicker = false },
            title = stringResource(R.string.images_model),
        )
    }
}

@Composable
private fun PromptPanel(
    state: StudioState,
    prompt: String,
    onPromptChange: (String) -> Unit,
    onProvider: (String) -> Unit,
    onSize: (String) -> Unit,
    onPickModel: () -> Unit,
    onPickReference: () -> Unit,
    onClearReference: () -> Unit,
    onGenerate: () -> Unit,
    onAddKey: () -> Unit,
) {
    val files = LocalContext.current.container.files
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = OmniShape.sheet,
        modifier = Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars)),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                for (p in state.providers) {
                    FilterChip(
                        selected = p.id == state.providerId,
                        onClick = { onProvider(p.id) },
                        label = { Text(if (p.id == BuiltInProviders.OPENAI) "OpenAI" else "Gemini") },
                    )
                }
                Spacer(Modifier.weight(1f))
                ProviderChip(state.providerId, shortModelName(state.model), onClick = onPickModel)
            }
            val hasKey = state.providers.firstOrNull { it.id == state.providerId }?.hasKey == true
            if (!hasKey) {
                TextButton(onClick = onAddKey) { Text(stringResource(R.string.action_add_api_key)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                SizeMenu(state, onSize)
                val ref = state.reference
                if (ref == null) {
                    AssistChip(
                        onClick = onPickReference,
                        label = { Text(stringResource(R.string.images_reference)) },
                        leadingIcon = { Icon(Lucide.ImagePlus, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    )
                } else {
                    LocalImage(
                        file = runCatching { files.resolve(ref.relPath) }.getOrNull(),
                        contentDescription = stringResource(R.string.images_reference),
                        modifier = Modifier.size(40.dp).clip(MaterialTheme.shapes.small),
                        maxPx = 160,
                    )
                    IconButton(onClick = onClearReference) { Icon(Lucide.X, contentDescription = stringResource(R.string.images_remove_reference)) }
                }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = onPromptChange,
                placeholder = { Text(stringResource(R.string.images_prompt_hint)) },
                minLines = 2,
                maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = onGenerate, enabled = prompt.isNotBlank() && !state.generating && hasKey, modifier = Modifier.fillMaxWidth()) {
                if (state.generating) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(Lucide.Sparkles, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(Spacing.s))
                Text(stringResource(if (state.generating) R.string.images_generating else R.string.images_generate))
            }
        }
    }
}

@Composable
private fun SizeMenu(state: StudioState, onSize: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val options = if (state.providerId == BuiltInProviders.OPENAI) ImageStudioViewModel.OPENAI_SIZES else ImageStudioViewModel.GEMINI_ASPECTS
    val autoLabel = stringResource(R.string.images_size_auto)
    Box {
        AssistChip(
            onClick = { open = true },
            label = { Text(if (state.size == "auto") autoLabel else state.size) },
            trailingIcon = { Icon(Lucide.ChevronDown, contentDescription = null, modifier = Modifier.size(16.dp)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                DropdownMenuItem(text = { Text(if (o == "auto") autoLabel else o) }, onClick = { open = false; onSize(o) })
            }
        }
    }
}

@Composable
private fun ImageViewer(
    image: GeneratedImage,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onReuse: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val file = remember(image.relPath) { runCatching { context.container.files.resolve(image.relPath) }.getOrNull() }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                LocalImage(
                    file = file,
                    contentDescription = image.prompt,
                    modifier = Modifier.fillMaxWidth().aspectRatio(aspectOf(image)).clip(MaterialTheme.shapes.medium),
                    maxPx = 1600,
                    contentScale = ContentScale.Fit,
                )
                Text(image.prompt, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis)
                Text(image.model.modelId, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    IconButton(onClick = onShare) { Icon(Lucide.Share2, contentDescription = stringResource(R.string.action_share)) }
                    IconButton(onClick = onSave) { Icon(Lucide.Download, contentDescription = stringResource(R.string.action_save_copy)) }
                    IconButton(onClick = { clipboard.setText(AnnotatedString(image.prompt)) }) { Icon(Lucide.Copy, contentDescription = stringResource(R.string.images_copy_prompt)) }
                    IconButton(onClick = onReuse) { Icon(Lucide.RefreshCw, contentDescription = stringResource(R.string.images_reuse)) }
                    IconButton(onClick = onDelete) { Icon(Lucide.Trash, contentDescription = stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.error) }
                }
            }
        },
    )
}

private fun aspectOf(image: GeneratedImage): Float {
    val w = image.width ?: 0
    val h = image.height ?: 0
    return if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.4f, 2.5f) else 1f
}
