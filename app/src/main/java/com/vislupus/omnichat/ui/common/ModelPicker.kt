package com.vislupus.omnichat.ui.common

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.model.CachedModel
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing

data class PickerModel(val ref: ModelRef, val label: String, val favorite: Boolean)
data class PickerGroup(val provider: ProviderInfo, val models: List<PickerModel>)

/** Groups cached chat models by provider: favorites first, then newest. */
fun buildPickerGroups(providers: List<ProviderInfo>, models: List<CachedModel>, kind: ModelKind = ModelKind.CHAT): List<PickerGroup> {
    val byProvider = models.filter { it.kind == kind || (kind == ModelKind.CHAT && it.manual) }.groupBy { it.providerId }
    return providers.map { p ->
        val list = byProvider[p.id].orEmpty()
        val favs = list.filter { it.favorite }.sortedBy { it.displayName.lowercase() }
        val rest = list.filter { !it.favorite }.sortedWith(
            compareByDescending<CachedModel> { it.created ?: 0L }
                .thenComparator { a, b -> com.vislupus.omnichat.llm.ModelClassifier.compareVersionAware(b.modelId, a.modelId) },
        )
        PickerGroup(p, (favs + rest).map { PickerModel(it.ref, it.displayName, it.favorite) })
    }
}

/** First usable model when the user has not chosen one (favorite, else newest of the first keyed provider). */
fun fallbackModel(groups: List<PickerGroup>): ModelRef? =
    groups.firstOrNull { it.provider.usable() && it.models.isNotEmpty() }?.models?.first()?.ref

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelPickerSheet(
    groups: List<PickerGroup>,
    selected: ModelRef?,
    refreshing: Set<String>,
    onSelect: (ModelRef) -> Unit,
    onRefresh: (String) -> Unit,
    onConfigureProvider: (String) -> Unit,
    onDismiss: () -> Unit,
    title: String = stringResource(R.string.picker_title),
    /** Null hides the stars (pickers that only choose a model). */
    onToggleFavorite: ((ModelRef, Boolean) -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    val q = query.trim().lowercase()
    val favorites = remember(groups) {
        groups.filter { it.provider.usable() }.flatMap { g -> g.models.filter { it.favorite }.map { g.provider to it } }
    }
    // Favorites first when there are any: they are the short list the user chose.
    var showAll by rememberSaveable { mutableStateOf(favorites.isEmpty()) }
    val limit = AppConfig.MAX_FAVORITE_MODELS
    val limitMessage = stringResource(R.string.picker_favorites_limit, limit)
    val toggle: ((PickerModel) -> Unit)? = onToggleFavorite?.let { cb ->
        { m: PickerModel ->
            if (!m.favorite && favorites.size >= limit) {
                Toast.makeText(context, limitMessage, Toast.LENGTH_SHORT).show()
            } else {
                cb(m.ref, !m.favorite)
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Spacing.screenH))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Lucide.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.picker_search)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.screenH, vertical = Spacing.s),
            )
            if (q.isEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = CircleShape,
                    modifier = Modifier.padding(horizontal = Spacing.screenH).fillMaxWidth(),
                ) {
                    Row(Modifier.padding(Spacing.xs)) {
                        PickerTab(stringResource(R.string.picker_tab_favorites), selected = !showAll, onClick = { showAll = false }, modifier = Modifier.weight(1f))
                        PickerTab(stringResource(R.string.picker_tab_all), selected = showAll, onClick = { showAll = true }, modifier = Modifier.weight(1f))
                    }
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                if (q.isEmpty() && !showAll) {
                    if (favorites.isEmpty()) {
                        item(key = "fav-empty") {
                            Text(
                                stringResource(R.string.picker_favorites_empty, limit),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.l),
                            )
                        }
                    } else {
                        item(key = "fav-gap") { Spacer(Modifier.height(Spacing.s)) }
                        items(favorites, key = { "fav/" + it.second.ref.key() }) { (provider, m) ->
                            ModelRow(
                                model = m,
                                isSelected = m.ref == selected,
                                onClick = { onSelect(m.ref); onDismiss() },
                                onToggleFavorite = toggle?.let { t -> { t(m) } },
                                provider = provider,
                            )
                        }
                    }
                    item(key = "fav-count") {
                        Row(
                            Modifier.fillMaxWidth().padding(start = Spacing.screenH, end = Spacing.s, top = Spacing.s),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                stringResource(R.string.picker_favorites_count, favorites.size, limit),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { showAll = true }) { Text(stringResource(R.string.picker_tab_all)) }
                        }
                    }
                } else {
                    for (group in groups) {
                        val visible = if (q.isEmpty()) group.models else group.models.filter {
                            it.label.lowercase().contains(q) || it.ref.modelId.lowercase().contains(q)
                        }
                        item(key = "h-" + group.provider.id) {
                            GroupHeader(group.provider, refreshing = group.provider.id in refreshing, onRefresh = { onRefresh(group.provider.id) })
                        }
                        when {
                            !group.provider.usable() -> item(key = "k-" + group.provider.id) {
                                TextButton(
                                    onClick = { onConfigureProvider(group.provider.id) },
                                    modifier = Modifier.padding(horizontal = Spacing.s),
                                ) {
                                    Icon(Lucide.KeyRound, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(Spacing.s))
                                    Text(stringResource(R.string.picker_add_key))
                                }
                            }
                            group.models.isEmpty() -> item(key = "e-" + group.provider.id) {
                                Text(
                                    text = stringResource(if (group.provider.id in refreshing) R.string.picker_loading else R.string.picker_no_models),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.s),
                                )
                            }
                            else -> items(visible, key = { group.provider.id + "/" + it.ref.modelId }) { m ->
                                ModelRow(
                                    model = m,
                                    isSelected = m.ref == selected,
                                    onClick = { onSelect(m.ref); onDismiss() },
                                    onToggleFavorite = toggle?.let { t -> { t(m) } },
                                )
                            }
                        }
                        if (q.isNotEmpty() && group.provider.usable() && visible.none { it.ref.modelId.equals(query.trim(), ignoreCase = true) }) {
                            item(key = "c-" + group.provider.id) {
                                TextButton(
                                    onClick = { onSelect(ModelRef(group.provider.id, query.trim())); onDismiss() },
                                    modifier = Modifier.padding(horizontal = Spacing.s),
                                ) {
                                    Text(stringResource(R.string.picker_use_custom, query.trim()), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.navigationBarsPadding().padding(bottom = Spacing.l)) }
            }
        }
    }
}

@Composable
private fun PickerTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        shape = CircleShape,
        modifier = modifier
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
    ) {
        Box(Modifier.heightIn(min = 40.dp).padding(horizontal = Spacing.m), contentAlignment = Alignment.Center) {
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun GroupHeader(provider: ProviderInfo, refreshing: Boolean, onRefresh: () -> Unit) {
    val c = OmniTheme.extra.forProvider(provider.id)
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.screenH, end = Spacing.xs, top = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(provider.name, style = MaterialTheme.typography.labelLarge, color = c.label, modifier = Modifier.weight(1f))
        if (provider.usable()) {
            if (refreshing) {
                CircularProgressIndicator(Modifier.size(20.dp).padding(2.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(Spacing.m))
            } else {
                IconButton(onClick = onRefresh) {
                    Icon(Lucide.RefreshCw, contentDescription = stringResource(R.string.picker_refresh, provider.name), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ModelRow(
    model: PickerModel,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: (() -> Unit)?,
    provider: ProviderInfo? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(start = if (onToggleFavorite != null) Spacing.xs else Spacing.screenH, end = Spacing.screenH),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onToggleFavorite != null) {
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    Lucide.Star,
                    contentDescription = stringResource(if (model.favorite) R.string.picker_unfavorite else R.string.picker_favorite),
                    tint = if (model.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Text(model.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (provider != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).background(OmniTheme.extra.forProvider(provider.id).label, CircleShape))
                    Spacer(Modifier.width(Spacing.xs + Spacing.xxs))
                    Text(provider.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else if (model.label != model.ref.modelId) {
                Text(model.ref.modelId, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (isSelected) Icon(Lucide.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun rememberPickerOpen() = remember { mutableStateOf(false) }

@Composable
fun AddKeyButton(onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick) {
        Icon(Lucide.KeyRound, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(Spacing.s))
        Text(stringResource(R.string.action_add_api_key))
    }
}
