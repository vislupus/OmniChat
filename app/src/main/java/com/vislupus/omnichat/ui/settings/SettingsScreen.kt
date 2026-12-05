package com.vislupus.omnichat.ui.settings

import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.BuildConfig
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.settings.Accent
import com.vislupus.omnichat.data.settings.AppLanguage
import com.vislupus.omnichat.data.settings.ThemeMode
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.ChoiceDialog
import com.vislupus.omnichat.ui.common.ConfirmDialog
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.SectionHeader
import com.vislupus.omnichat.ui.common.SettingNavRow
import com.vislupus.omnichat.ui.common.SettingSliderRow
import com.vislupus.omnichat.ui.common.SettingSwitchRow
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.AccentSwatches
import com.vislupus.omnichat.ui.theme.Spacing
import com.vislupus.omnichat.util.LocaleHelper
import kotlin.math.roundToInt

data class SettingsNav(
    val onBack: () -> Unit,
    val onProviders: () -> Unit,
    val onVoice: () -> Unit,
    val onMemory: () -> Unit,
    val onPersonas: () -> Unit,
)

@Composable
fun SettingsScreen(nav: SettingsNav) {
    val vm: SettingsViewModel = omniViewModel { c, _ -> SettingsViewModel(c) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val providers by vm.providers.collectAsStateWithLifecycle()
    val groups by vm.pickerGroups.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it.resolve(context)) } }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) vm.export(uri) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.import(uri) }

    Scaffold(topBar = { BackTopBar(stringResource(R.string.nav_settings), nav.onBack) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionHeader(stringResource(R.string.settings_section_models))
            val connected = providers.count { it.hasKey }
            SettingNavRow(
                title = stringResource(R.string.settings_providers),
                subtitle = context.resources.getQuantityString(R.plurals.settings_providers_connected, connected, connected),
                icon = Lucide.KeyRound,
                onClick = nav.onProviders,
            )
            SettingNavRow(
                title = stringResource(R.string.settings_default_model),
                subtitle = s.defaultModel?.let { shortModelName(it.modelId) } ?: stringResource(R.string.settings_default_model_none),
                icon = Lucide.Bot,
                onClick = { picker = true },
            )
            SettingNavRow(
                title = stringResource(R.string.settings_anthropic_tokens),
                subtitle = s.anthropicMaxTokens.toString(),
                icon = Lucide.Type,
                onClick = { dialog = "tokens" },
            )
            SettingSwitchRow(stringResource(R.string.settings_show_tokens), null, s.showTokenUsage, { v -> vm.update { it.copy(showTokenUsage = v) } })

            SectionHeader(stringResource(R.string.settings_section_conversation))
            SettingNavRow(stringResource(R.string.settings_voice), stringResource(R.string.settings_voice_sub), Lucide.AudioLines, nav.onVoice)
            SettingNavRow(
                stringResource(R.string.nav_memory),
                stringResource(if (s.memoryEnabled) R.string.state_on else R.string.state_off),
                Lucide.Brain,
                nav.onMemory,
            )
            SettingNavRow(stringResource(R.string.nav_personas), null, Lucide.Drama, nav.onPersonas)

            SectionHeader(stringResource(R.string.settings_section_appearance))
            SettingNavRow(
                title = stringResource(R.string.settings_theme),
                subtitle = stringResource(themeLabel(s.themeMode)),
                icon = Lucide.Palette,
                onClick = { dialog = "theme" },
            )
            AccentPicker(selected = s.accent, enabled = !s.dynamicColor, onSelect = { a -> vm.update { it.copy(accent = a) } })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                SettingSwitchRow(stringResource(R.string.settings_dynamic_color), stringResource(R.string.settings_dynamic_color_sub), s.dynamicColor, { v -> vm.update { it.copy(dynamicColor = v) } })
            }
            var scale by remember(s.textScale) { mutableFloatStateOf(s.textScale) }
            SettingSliderRow(
                title = stringResource(R.string.settings_text_size),
                valueLabel = "${(scale * 100).roundToInt()}%",
                value = scale,
                range = AppConfig.MIN_TEXT_SCALE..AppConfig.MAX_TEXT_SCALE,
                steps = 8,
                onValueChange = { scale = it },
                onValueChangeFinished = { vm.update { it.copy(textScale = scale) } },
            )
            SettingSwitchRow(stringResource(R.string.settings_reduce_motion), stringResource(R.string.settings_reduce_motion_sub), s.reducedMotion, { v -> vm.update { it.copy(reducedMotion = v) } })
            SettingNavRow(
                title = stringResource(R.string.settings_language),
                subtitle = stringResource(languageLabel(LocaleHelper.current(context))),
                icon = Lucide.Languages,
                onClick = { dialog = "language" },
            )

            SectionHeader(stringResource(R.string.settings_section_data))
            SettingNavRow(stringResource(R.string.settings_export), stringResource(R.string.settings_export_sub), Lucide.Download, { exporter.launch("omnichat-backup.json") })
            SettingNavRow(stringResource(R.string.settings_import), stringResource(R.string.settings_import_sub), Lucide.Upload, { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) })
            SettingNavRow(stringResource(R.string.settings_delete_all), null, Lucide.Trash, { dialog = "deleteAll" })

            SectionHeader(stringResource(R.string.settings_section_about))
            SettingNavRow(stringResource(R.string.settings_version), BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")", Lucide.Info, {}, trailing = {})
            SettingNavRow(stringResource(R.string.settings_licenses), "Lucide (ISC)", Lucide.FileText, { dialog = "licenses" })
            SettingNavRow(stringResource(R.string.settings_reset), stringResource(R.string.settings_reset_sub), Lucide.RotateCcw, { dialog = "reset" })
            Spacer(Modifier.height(Spacing.xxl))
        }
    }

    when (dialog) {
        "theme" -> ChoiceDialog(
            title = stringResource(R.string.settings_theme),
            options = ThemeMode.entries.map { it to stringResource(themeLabel(it)) },
            selected = s.themeMode,
            onSelect = { m -> vm.update { it.copy(themeMode = m) } },
            onDismiss = { dialog = null },
        )
        "language" -> ChoiceDialog(
            title = stringResource(R.string.settings_language),
            options = AppLanguage.entries.map { it to stringResource(languageLabel(it)) },
            selected = LocaleHelper.current(context),
            onSelect = { lang -> (context as? Activity)?.let { LocaleHelper.apply(it, lang, vm.settingsRepo) } },
            onDismiss = { dialog = null },
        )
        "tokens" -> ChoiceDialog(
            title = stringResource(R.string.settings_anthropic_tokens),
            options = listOf(2048, 4096, 8192, 16384, 32000, 64000).map { it to it.toString() },
            selected = s.anthropicMaxTokens,
            onSelect = { t -> vm.update { it.copy(anthropicMaxTokens = t) } },
            onDismiss = { dialog = null },
        )
        "deleteAll" -> ConfirmDialog(
            title = stringResource(R.string.settings_delete_all),
            text = stringResource(R.string.settings_delete_all_body),
            confirmLabel = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = vm::deleteAllChats,
            onDismiss = { dialog = null },
        )
        "reset" -> ConfirmDialog(
            title = stringResource(R.string.settings_reset),
            text = stringResource(R.string.settings_reset_body),
            confirmLabel = stringResource(R.string.action_reset),
            onConfirm = vm::resetSettings,
            onDismiss = { dialog = null },
        )
        "licenses" -> {
            val text = remember {
                runCatching { context.resources.openRawResource(R.raw.lucide_license).bufferedReader().use { it.readText() } }.getOrDefault("")
            }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text(stringResource(R.string.settings_licenses)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Text("Lucide Icons — https://lucide.dev", style = MaterialTheme.typography.titleSmall)
                        Spacer(Modifier.height(Spacing.s))
                        Text(text, style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.action_close)) } },
            )
        }
    }

    if (picker) {
        ModelPickerSheet(
            groups = groups,
            selected = s.defaultModel,
            refreshing = emptySet(),
            onSelect = { ref -> vm.update { it.copy(defaultModel = ref) } },
            onRefresh = {},
            onConfigureProvider = { picker = false; nav.onProviders() },
            onDismiss = { picker = false },
            title = stringResource(R.string.settings_default_model),
        )
    }
}

@Composable
private fun AccentPicker(selected: Accent, enabled: Boolean, onSelect: (Accent) -> Unit) {
    Column(Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.s)) {
        Text(
            stringResource(R.string.settings_accent),
            style = MaterialTheme.typography.bodyLarge,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
        Spacer(Modifier.height(Spacing.s))
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Accent.entries.forEachIndexed { i, a ->
                val label = stringResource(accentLabel(a))
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .selectable(selected = a == selected, enabled = enabled, role = Role.RadioButton) { onSelect(a) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(AccentSwatches[i].copy(alpha = if (enabled) 1f else 0.38f), CircleShape)
                            .then(if (a == selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (a == selected) Icon(Lucide.Check, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

fun themeLabel(m: ThemeMode) = when (m) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}

fun languageLabel(l: AppLanguage) = when (l) {
    AppLanguage.SYSTEM -> R.string.language_system
    AppLanguage.ENGLISH -> R.string.language_english
    AppLanguage.BULGARIAN -> R.string.language_bulgarian
}

fun accentLabel(a: Accent) = when (a) {
    Accent.LAGOON -> R.string.accent_lagoon
    Accent.EMBER -> R.string.accent_ember
    Accent.IRIS -> R.string.accent_iris
    Accent.MOSS -> R.string.accent_moss
    Accent.GRAPHITE -> R.string.accent_graphite
}
