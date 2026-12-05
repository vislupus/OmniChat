package com.vislupus.omnichat.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vislupus.omnichat.R
import com.vislupus.omnichat.container
import com.vislupus.omnichat.data.model.Attachment
import com.vislupus.omnichat.data.model.AttachmentKind
import com.vislupus.omnichat.data.model.MessageStatus
import com.vislupus.omnichat.ui.common.LocalImage
import com.vislupus.omnichat.ui.common.PersonaAvatar
import com.vislupus.omnichat.ui.common.PersonaBadge
import com.vislupus.omnichat.ui.common.ProviderChip
import com.vislupus.omnichat.ui.common.decodeMessageError
import com.vislupus.omnichat.ui.common.isTruncationNote
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.common.usageText
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.markdown.MarkdownText
import com.vislupus.omnichat.ui.theme.OmniShape
import com.vislupus.omnichat.ui.theme.OmniText
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing
import java.net.URI

/** Callbacks shared by chat and compare message lists. */
data class MessageActions(
    val onCopy: (String) -> Unit,
    val onSpeak: ((MessageUi) -> Unit)?,
    val onRegenerate: (Long) -> Unit,
    val onRegenerateWith: ((Long) -> Unit)?,
    val onEdit: ((Long, String) -> Unit)?,
    val onDelete: (Long) -> Unit,
    val onRemember: (String) -> Unit,
)

@Composable
fun UserMessage(item: MessageUi, actions: MessageActions, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(item.message.id) { mutableStateOf(false) }
    val m = item.message
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (m.attachments.isNotEmpty()) {
            AttachmentStrip(m.attachments, alignEnd = true)
            Spacer(Modifier.height(Spacing.xs))
        }
        if (m.content.isNotBlank()) {
            val desc = stringResource(R.string.a11y_your_message)
            val showActions = stringResource(R.string.a11y_show_actions)
            Box(Modifier.fillMaxWidth(0.86f), contentAlignment = Alignment.CenterEnd) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    shape = OmniShape.userBubble,
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .clip(OmniShape.userBubble)
                        .clickable(onClickLabel = showActions) { expanded = !expanded }
                        .semantics { contentDescription = desc + ": " + m.content.take(200) },
                ) {
                    Text(m.content, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m))
                }
            }
        }
        AnimatedVisibility(visible = expanded || m.content.isBlank(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Row(horizontalArrangement = Arrangement.End) {
                SmallAction(Lucide.Copy, stringResource(R.string.action_copy)) { actions.onCopy(m.content) }
                actions.onEdit?.let { edit ->
                    var editing by remember { mutableStateOf(false) }
                    SmallAction(Lucide.Pencil, stringResource(R.string.action_edit)) { editing = true }
                    if (editing) {
                        com.vislupus.omnichat.ui.common.TextFieldDialog(
                            title = stringResource(R.string.chat_edit_message),
                            initial = m.content,
                            label = null,
                            singleLine = false,
                            confirmLabel = stringResource(R.string.action_send),
                            onConfirm = { edit(m.id, it) },
                            onDismiss = { editing = false },
                        )
                    }
                }
                SmallAction(Lucide.Brain, stringResource(R.string.action_remember)) { actions.onRemember(m.content) }
                SmallAction(Lucide.Trash, stringResource(R.string.action_delete)) { actions.onDelete(m.id) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantMessage(
    item: MessageUi,
    actions: MessageActions,
    showTokens: Boolean,
    isSpeaking: Boolean,
    modelLabel: String?,
    modifier: Modifier = Modifier,
    showHeader: Boolean = true,
    persona: PersonaBadge? = null,
) {
    val m = item.message
    val uri = LocalUriHandler.current
    Column(modifier.fillMaxWidth().animateContentSize()) {
        if (showHeader && m.model != null) {
            val label = modelLabel ?: shortModelName(m.model.modelId)
            if (persona != null) {
                // Persona chats: the persona is the speaker, the model is secondary.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PersonaAvatar(persona.emoji, persona.name, size = 28.dp)
                    Spacer(Modifier.width(Spacing.s))
                    Text(
                        persona.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(Spacing.s))
                    ProviderChip(m.model.providerId, label)
                }
            } else {
                ProviderChip(m.model.providerId, label)
            }
            Spacer(Modifier.height(Spacing.s))
        }
        val text = item.text
        if (text.isNotEmpty()) {
            SelectionContainer {
                MarkdownText(text, modifier = Modifier.fillMaxWidth())
            }
        }
        if (item.waiting || (item.streaming && text.isEmpty() && m.status != MessageStatus.ERROR)) {
            ThinkingDots(Modifier.padding(vertical = Spacing.s))
        }
        val images = m.attachments.filter { it.kind == AttachmentKind.IMAGE }
        if (images.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.s))
            AttachmentStrip(images, alignEnd = false, large = true)
        }
        if (item.citations.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.s))
            Text(stringResource(R.string.chat_sources), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(Spacing.xs))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                item.citations.take(12).forEachIndexed { i, c ->
                    val host = remember(c.url) { runCatching { URI(c.url).host?.removePrefix("www.") }.getOrNull() }
                    AssistChip(
                        onClick = { runCatching { uri.openUri(c.url) } },
                        label = { Text("${i + 1}. " + (c.title ?: host ?: c.url).take(40), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Lucide.ExternalLink, contentDescription = null, modifier = Modifier.size(AssistChipDefaults.IconSize)) },
                    )
                }
            }
        }
        val error = decodeMessageError(m.error)
        if (!item.streaming && m.status == MessageStatus.ERROR && error != null) {
            Spacer(Modifier.height(Spacing.s))
            ErrorCard(stringResource(error.first), error.second, onRetry = { actions.onRegenerate(m.id) })
        }
        if (!item.streaming && m.status == MessageStatus.STOPPED) {
            Text(stringResource(R.string.chat_stopped), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.xs))
        }
        if (!item.streaming && isTruncationNote(m.error)) {
            Text(stringResource(R.string.chat_truncated), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = Spacing.xs))
        }
        if (!item.streaming) {
            val usage = if (showTokens) usageText(m.inputTokens, m.outputTokens, m.durationMs) else null
            if (usage != null) {
                Text(
                    text = usage,
                    style = MaterialTheme.typography.labelSmall.merge(OmniText.numeric),
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = Spacing.s),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (text.isNotEmpty()) {
                    SmallAction(Lucide.Copy, stringResource(R.string.action_copy)) { actions.onCopy(text) }
                    actions.onSpeak?.let { speak ->
                        SmallAction(if (isSpeaking) Lucide.Square else Lucide.Volume2, stringResource(if (isSpeaking) R.string.action_stop_reading else R.string.action_read_aloud)) {
                            speak(item)
                        }
                    }
                }
                SmallAction(Lucide.RefreshCw, stringResource(R.string.action_regenerate)) { actions.onRegenerate(m.id) }
                MoreMenu(item, actions)
            }
        }
    }
}

@Composable
private fun MoreMenu(item: MessageUi, actions: MessageActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        SmallAction(Lucide.EllipsisVertical, stringResource(R.string.action_more)) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            actions.onRegenerateWith?.let { regen ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_regenerate_with)) },
                    leadingIcon = { Icon(Lucide.Bot, contentDescription = null) },
                    onClick = { open = false; regen(item.message.id) },
                )
            }
            if (item.text.isNotBlank()) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_remember)) },
                    leadingIcon = { Icon(Lucide.Brain, contentDescription = null) },
                    onClick = { open = false; actions.onRemember(item.text.take(600)) },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete)) },
                leadingIcon = { Icon(Lucide.Trash, contentDescription = null) },
                onClick = { open = false; actions.onDelete(item.message.id) },
            )
        }
    }
}

@Composable
fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(icon, contentDescription = label, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun ErrorCard(title: String, detail: String, onRetry: (() -> Unit)?) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer, shape = MaterialTheme.shapes.medium) {
        Row(Modifier.padding(Spacing.m), verticalAlignment = Alignment.Top) {
            Icon(Lucide.OctagonX, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(Spacing.m))
            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
            if (onRetry != null) {
                TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            }
        }
    }
}

@Composable
fun ThinkingDots(modifier: Modifier = Modifier) {
    val reduced = OmniTheme.reducedMotion
    val desc = stringResource(R.string.a11y_thinking)
    Row(modifier.semantics { contentDescription = desc; liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (reduced) {
            repeat(3) { Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), CircleShape)) }
        } else {
            val t = rememberInfiniteTransition(label = "dots")
            repeat(3) { i ->
                val a by t.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(520, delayMillis = i * 160), RepeatMode.Reverse),
                    label = "dot$i",
                )
                Box(Modifier.size(8.dp).alpha(a).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
        }
    }
}

@Composable
fun AttachmentStrip(attachments: List<Attachment>, alignEnd: Boolean, large: Boolean = false) {
    val files = LocalContext.current.container.files
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s, if (alignEnd) Alignment.End else Alignment.Start), modifier = Modifier.fillMaxWidth()) {
        for (a in attachments.take(6)) {
            when (a.kind) {
                AttachmentKind.IMAGE -> LocalImage(
                    file = runCatching { files.resolve(a.relPath) }.getOrNull(),
                    contentDescription = a.fileName,
                    modifier = Modifier.size(if (large) 220.dp else 96.dp).clip(MaterialTheme.shapes.medium),
                    maxPx = if (large) 900 else 320,
                )
                else -> Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.small) {
                    Row(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Lucide.FileText, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.s))
                        Text(a.fileName, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp))
                    }
                }
            }
        }
    }
}

fun copyText(clipboard: androidx.compose.ui.platform.ClipboardManager, text: String) = clipboard.setText(AnnotatedString(text))

@Composable
fun rememberClipboard() = LocalClipboardManager.current
