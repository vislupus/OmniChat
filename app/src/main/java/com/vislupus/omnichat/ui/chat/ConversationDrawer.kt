package com.vislupus.omnichat.ui.chat

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vislupus.omnichat.R
import com.vislupus.omnichat.data.model.ConversationMode
import com.vislupus.omnichat.data.model.ConversationSummary
import com.vislupus.omnichat.ui.common.ConfirmDialog
import com.vislupus.omnichat.ui.common.PersonaAvatar
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing

@Composable
fun ConversationDrawer(
    conversations: List<ConversationSummary>,
    selectedId: Long?,
    query: String,
    onQueryChange: (String) -> Unit,
    onSelect: (ConversationSummary) -> Unit,
    onNewChat: () -> Unit,
    onTogglePin: (ConversationSummary) -> Unit,
    onDelete: (Long) -> Unit,
    onPersonas: () -> Unit,
    onCompare: () -> Unit,
    onImages: () -> Unit,
    onMemory: () -> Unit,
    onSettings: () -> Unit,
) {
    var confirmDelete by rememberSaveable { mutableStateOf<Long?>(null) }
    Column(Modifier.fillMaxHeight().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = Spacing.xl, end = Spacing.s, top = Spacing.l), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
            IconButton(onClick = onSettings) { Icon(Lucide.Settings, contentDescription = stringResource(R.string.nav_settings)) }
        }
        FilledTonalButton(
            onClick = onNewChat,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s),
        ) {
            Icon(Lucide.MessageSquarePlus, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(Spacing.s))
            Text(stringResource(R.string.action_new_chat))
        }
        DrawerLink(Lucide.Drama, stringResource(R.string.nav_personas), onPersonas)
        DrawerLink(Lucide.Columns2, stringResource(R.string.nav_compare), onCompare)
        DrawerLink(Lucide.WandSparkles, stringResource(R.string.nav_images), onImages)
        DrawerLink(Lucide.Brain, stringResource(R.string.nav_memory), onMemory)
        HorizontalDivider(Modifier.padding(horizontal = Spacing.xl, vertical = Spacing.s))
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            leadingIcon = { Icon(Lucide.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                { IconButton(onClick = { onQueryChange("") }) { Icon(Lucide.X, contentDescription = stringResource(R.string.action_clear)) } }
            } else {
                null
            },
            placeholder = { Text(stringResource(R.string.drawer_search)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs),
        )
        if (conversations.isEmpty()) {
            Text(
                text = stringResource(if (query.isBlank()) R.string.drawer_empty else R.string.drawer_no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.xl),
            )
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(conversations, key = { it.id }) { conv ->
                ConversationRow(
                    conv = conv,
                    selected = conv.id == selectedId,
                    onClick = { onSelect(conv) },
                    onTogglePin = { onTogglePin(conv) },
                    onDelete = { confirmDelete = conv.id },
                )
            }
            item { Spacer(Modifier.height(Spacing.l)) }
        }
    }
    confirmDelete?.let { id ->
        ConfirmDialog(
            title = stringResource(R.string.chat_delete_confirm_title),
            text = stringResource(R.string.chat_delete_confirm_body),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = { onDelete(id) },
            onDismiss = { confirmDelete = null },
        )
    }
}

@Composable
private fun DrawerLink(icon: ImageVector, label: String, onClick: () -> Unit) {
    NavigationDrawerItem(
        label = { Text(label) },
        icon = { Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
        selected = false,
        onClick = onClick,
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}

@Composable
private fun ConversationRow(
    conv: ConversationSummary,
    selected: Boolean,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    NavigationDrawerItem(
        label = {
            Column {
                Text(conv.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (conv.pinned) {
                        Icon(Lucide.Pin, contentDescription = stringResource(R.string.a11y_pinned), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(Spacing.xs))
                    }
                    val time = DateUtils.getRelativeTimeSpanString(conv.updatedAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()
                    Text(
                        text = conv.personaName?.let { "$it · $time" } ?: time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        icon = {
            val personaName = conv.personaName
            when {
                personaName != null -> PersonaAvatar(conv.personaEmoji, personaName, size = 24.dp)
                conv.mode == ConversationMode.COMPARE -> Icon(Lucide.Columns2, contentDescription = stringResource(R.string.nav_compare), modifier = Modifier.size(18.dp))
                else -> Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(8.dp).background(OmniTheme.extra.forProvider(conv.model?.providerId).label, CircleShape))
                }
            }
        },
        badge = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Lucide.EllipsisVertical, contentDescription = stringResource(R.string.drawer_more_for, conv.title), modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (conv.pinned) R.string.chat_unpin else R.string.chat_pin)) },
                        leadingIcon = { Icon(if (conv.pinned) Lucide.PinOff else Lucide.Pin, null) },
                        onClick = { menu = false; onTogglePin() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                        leadingIcon = { Icon(Lucide.Trash, null, tint = MaterialTheme.colorScheme.error) },
                        onClick = { menu = false; onDelete() },
                    )
                }
            }
        },
        selected = selected,
        onClick = onClick,
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}
