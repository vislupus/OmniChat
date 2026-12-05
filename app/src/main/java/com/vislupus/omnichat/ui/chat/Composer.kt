package com.vislupus.omnichat.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vislupus.omnichat.R
import com.vislupus.omnichat.container
import com.vislupus.omnichat.data.files.NewAttachment
import com.vislupus.omnichat.data.model.AttachmentKind
import com.vislupus.omnichat.llm.ThinkingLevel
import com.vislupus.omnichat.ui.common.LocalImage
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.Motion
import com.vislupus.omnichat.ui.theme.OmniShape
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing

enum class AttachSource { PHOTOS, CAMERA, FILES }

@Composable
fun Composer(
    text: String,
    onTextChange: (String) -> Unit,
    placeholder: String,
    attachments: List<NewAttachment>,
    importing: Boolean,
    generating: Boolean,
    webSearch: Boolean,
    webSearchSupported: Boolean,
    dictation: DictationState,
    onAttach: (AttachSource) -> Unit,
    onRemoveAttachment: (Int) -> Unit,
    onToggleWeb: () -> Unit,
    onDictate: (() -> Unit)?,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onVoiceMode: (() -> Unit)?,
    modifier: Modifier = Modifier,
    attachSources: Set<AttachSource> = AttachSource.entries.toSet(),
    /** Null hides the thinking control (e.g. in compare mode). */
    thinking: ThinkingLevel? = null,
    onThinkingChange: (ThinkingLevel) -> Unit = {},
) {
    val reduced = OmniTheme.reducedMotion
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = OmniShape.composer,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        modifier = modifier
            .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
            .padding(horizontal = Spacing.m, vertical = Spacing.s)
            .fillMaxWidth(),
    ) {
        Column(Modifier.padding(Spacing.xs)) {
            AnimatedVisibility(visible = attachments.isNotEmpty() || importing) {
                AttachmentRow(attachments, importing, onRemoveAttachment)
            }
            TextField(
                value = if (dictation.active && dictation.partial.isNotEmpty() && text.isEmpty()) dictation.partial else text,
                onValueChange = onTextChange,
                placeholder = {
                    Text(
                        if (dictation.active) stringResource(if (dictation.transcribing) R.string.composer_transcribing else R.string.composer_listening) else placeholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                maxLines = 6,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                AttachMenu(attachSources, onAttach)
                if (webSearchSupported) {
                    val webLabel = stringResource(R.string.composer_web_search)
                    val stateOn = stringResource(R.string.state_on)
                    val stateOff = stringResource(R.string.state_off)
                    IconButton(
                        onClick = onToggleWeb,
                        colors = if (webSearch) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.iconButtonColors(),
                        modifier = Modifier.semantics { stateDescription = if (webSearch) stateOn else stateOff },
                    ) {
                        Icon(Lucide.Globe, contentDescription = webLabel, modifier = Modifier.size(20.dp))
                    }
                }
                if (thinking != null) ThinkingButton(thinking, onThinkingChange)
                Spacer(Modifier.weight(1f))
                if (onDictate != null) MicButton(dictation, onDictate)
                Spacer(Modifier.width(Spacing.xs))
                val canSend = text.isNotBlank() || attachments.isNotEmpty()
                val mode = when {
                    generating -> 0
                    canSend || onVoiceMode == null -> 1
                    else -> 2
                }
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = { fadeIn(Motion.short(reduced)) togetherWith fadeOut(Motion.short(reduced)) },
                    label = "sendButton",
                ) { m ->
                    when (m) {
                        0 -> FilledIconButton(onClick = onStop) {
                            Icon(Lucide.Square, contentDescription = stringResource(R.string.action_stop), modifier = Modifier.size(18.dp))
                        }
                        1 -> FilledIconButton(onClick = onSend, enabled = canSend && !importing) {
                            Icon(Lucide.ArrowUp, contentDescription = stringResource(R.string.action_send), modifier = Modifier.size(20.dp))
                        }
                        else -> FilledIconButton(onClick = { onVoiceMode?.invoke() }) {
                            Icon(Lucide.AudioLines, contentDescription = stringResource(R.string.action_voice_mode), modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingButton(level: ThinkingLevel, onChange: (ThinkingLevel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = thinkingLabel(level)
    val desc = stringResource(R.string.thinking_a11y, label)
    val active = level != ThinkingLevel.AUTO
    Box {
        Surface(
            onClick = { open = true },
            shape = CircleShape,
            color = if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
            contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = desc },
        ) {
            Row(
                Modifier.heightIn(min = 48.dp).padding(horizontal = Spacing.m),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Lucide.Lightbulb, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.xs))
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Text(
                stringResource(R.string.thinking_label),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
            )
            for (option in ThinkingLevel.entries) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(thinkingLabel(option))
                            Text(
                                thinkingDescription(option),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    leadingIcon = {
                        if (option == level) {
                            Icon(Lucide.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        } else {
                            Spacer(Modifier.size(24.dp))
                        }
                    },
                    onClick = { open = false; onChange(option) },
                )
            }
            Text(
                stringResource(R.string.thinking_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.widthIn(max = 280.dp).padding(horizontal = Spacing.l, vertical = Spacing.s),
            )
        }
    }
}

@Composable
private fun thinkingLabel(level: ThinkingLevel): String = stringResource(
    when (level) {
        ThinkingLevel.AUTO -> R.string.thinking_auto
        ThinkingLevel.MINIMAL -> R.string.thinking_minimal
        ThinkingLevel.LOW -> R.string.thinking_low
        ThinkingLevel.MEDIUM -> R.string.thinking_medium
        ThinkingLevel.HIGH -> R.string.thinking_high
        ThinkingLevel.MAX -> R.string.thinking_max
    },
)

@Composable
private fun thinkingDescription(level: ThinkingLevel): String = stringResource(
    when (level) {
        ThinkingLevel.AUTO -> R.string.thinking_auto_desc
        ThinkingLevel.MINIMAL -> R.string.thinking_minimal_desc
        ThinkingLevel.LOW -> R.string.thinking_low_desc
        ThinkingLevel.MEDIUM -> R.string.thinking_medium_desc
        ThinkingLevel.HIGH -> R.string.thinking_high_desc
        ThinkingLevel.MAX -> R.string.thinking_max_desc
    },
)

@Composable
private fun MicButton(dictation: DictationState, onClick: () -> Unit) {
    val scale = 1f + if (dictation.active) dictation.level * 0.25f else 0f
    Box(contentAlignment = Alignment.Center) {
        if (dictation.active) {
            Box(
                Modifier
                    .size(40.dp)
                    .scale(scale)
                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
            )
        }
        IconButton(onClick = onClick) {
            if (dictation.transcribing) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    if (dictation.active) Lucide.MicOff else Lucide.Mic,
                    contentDescription = stringResource(if (dictation.active) R.string.action_stop_dictation else R.string.action_dictate),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AttachMenu(sources: Set<AttachSource>, onAttach: (AttachSource) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Lucide.Plus, contentDescription = stringResource(R.string.action_attach), modifier = Modifier.size(22.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (AttachSource.PHOTOS in sources) DropdownMenuItem(
                text = { Text(stringResource(R.string.attach_photos)) },
                leadingIcon = { Icon(Lucide.Image, contentDescription = null) },
                onClick = { open = false; onAttach(AttachSource.PHOTOS) },
            )
            if (AttachSource.CAMERA in sources) DropdownMenuItem(
                text = { Text(stringResource(R.string.attach_camera)) },
                leadingIcon = { Icon(Lucide.Camera, contentDescription = null) },
                onClick = { open = false; onAttach(AttachSource.CAMERA) },
            )
            if (AttachSource.FILES in sources) DropdownMenuItem(
                text = { Text(stringResource(R.string.attach_files)) },
                leadingIcon = { Icon(Lucide.Paperclip, contentDescription = null) },
                onClick = { open = false; onAttach(AttachSource.FILES) },
            )
        }
    }
}

@Composable
private fun AttachmentRow(attachments: List<NewAttachment>, importing: Boolean, onRemove: (Int) -> Unit) {
    val files = androidx.compose.ui.platform.LocalContext.current.container.files
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        modifier = Modifier.fillMaxWidth().padding(start = Spacing.s, end = Spacing.s, top = Spacing.s),
    ) {
        itemsIndexed(attachments, key = { _, a -> a.relPath }) { index, a ->
            Box {
                if (a.kind == AttachmentKind.IMAGE) {
                    LocalImage(
                        file = runCatching { files.resolve(a.relPath) }.getOrNull(),
                        contentDescription = a.fileName,
                        modifier = Modifier.size(72.dp).clip(MaterialTheme.shapes.small),
                        maxPx = 200,
                    )
                } else {
                    Row(
                        Modifier
                            .heightIn(min = 72.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                            .padding(horizontal = Spacing.m),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Lucide.FileText, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.s))
                        Text(a.fileName, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(110.dp))
                    }
                }
                val removeLabel = stringResource(R.string.action_remove_attachment, a.fileName)
                // 48 dp touch target in the top-end corner; the visible badge is 22 dp.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(48.dp)
                        .clickable(role = Role.Button) { onRemove(index) }
                        .semantics { contentDescription = removeLabel },
                    contentAlignment = Alignment.TopEnd,
                ) {
                    Box(
                        Modifier
                            .padding(4.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.85f))
                            .border(1.dp, MaterialTheme.colorScheme.surface, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Lucide.X, contentDescription = null, tint = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        if (importing) {
            item(key = "importing") {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
            }
        }
    }
}
