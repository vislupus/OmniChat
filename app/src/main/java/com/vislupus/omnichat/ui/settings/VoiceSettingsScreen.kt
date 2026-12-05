package com.vislupus.omnichat.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.R
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.settings.SpeechLanguage
import com.vislupus.omnichat.data.settings.SttEngine
import com.vislupus.omnichat.data.settings.TtsEngine
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.ui.common.BackTopBar
import com.vislupus.omnichat.ui.common.ChoiceDialog
import com.vislupus.omnichat.ui.common.SectionHeader
import com.vislupus.omnichat.ui.common.SettingNavRow
import com.vislupus.omnichat.ui.common.SettingSliderRow
import com.vislupus.omnichat.ui.common.SettingSwitchRow
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.Spacing
import kotlin.math.roundToInt

@Composable
fun VoiceSettingsScreen(onBack: () -> Unit) {
    val vm: SettingsViewModel = omniViewModel { c, _ -> SettingsViewModel(c) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var dialog by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { vm.events.collect { snackbar.showSnackbar(it.resolve(context)) } }

    val openAiStt by remember { vm.modelIds(BuiltInProviders.OPENAI, ModelKind.STT) }.collectAsStateWithLifecycle()
    val geminiTts by remember { vm.modelIds(BuiltInProviders.GEMINI, ModelKind.TTS) }.collectAsStateWithLifecycle()
    val openAiTts by remember { vm.modelIds(BuiltInProviders.OPENAI, ModelKind.TTS) }.collectAsStateWithLifecycle()

    Scaffold(topBar = { BackTopBar(stringResource(R.string.settings_voice), onBack) }, snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState())) {
            SectionHeader(stringResource(R.string.voice_section_input))
            Column(Modifier.selectableGroup()) {
                EngineRow(stringResource(R.string.voice_engine_device), stringResource(R.string.voice_stt_device_sub), s.sttEngine == SttEngine.DEVICE) { vm.update { it.copy(sttEngine = SttEngine.DEVICE) } }
                EngineRow("OpenAI", stringResource(R.string.voice_stt_openai_sub), s.sttEngine == SttEngine.OPENAI) { vm.update { it.copy(sttEngine = SttEngine.OPENAI) } }
                EngineRow("Google Gemini", stringResource(R.string.voice_stt_gemini_sub), s.sttEngine == SttEngine.GEMINI) { vm.update { it.copy(sttEngine = SttEngine.GEMINI) } }
            }
            when (s.sttEngine) {
                SttEngine.OPENAI -> ModelField(stringResource(R.string.voice_model), s.openAiSttModel, openAiStt) { v -> vm.update { it.copy(openAiSttModel = v) } }
                SttEngine.GEMINI -> ModelField(stringResource(R.string.voice_model), s.geminiSttModel, emptyList()) { v -> vm.update { it.copy(geminiSttModel = v) } }
                SttEngine.DEVICE -> Unit
            }
            if (s.sttEngine != SttEngine.DEVICE) {
                var silence by remember(s.silenceTimeoutMs) { mutableFloatStateOf(s.silenceTimeoutMs.toFloat()) }
                SettingSliderRow(
                    title = stringResource(R.string.voice_silence),
                    valueLabel = stringResource(R.string.voice_seconds, silence / 1000f),
                    value = silence,
                    range = AppConfig.MIN_SILENCE_TIMEOUT_MS.toFloat()..AppConfig.MAX_SILENCE_TIMEOUT_MS.toFloat(),
                    steps = 0,
                    onValueChange = { silence = it },
                    onValueChangeFinished = { vm.update { it.copy(silenceTimeoutMs = silence.roundToInt()) } },
                )
            }

            SectionHeader(stringResource(R.string.voice_section_output))
            Column(Modifier.selectableGroup()) {
                EngineRow(stringResource(R.string.voice_engine_device), stringResource(R.string.voice_tts_device_sub), s.ttsEngine == TtsEngine.DEVICE) { vm.update { it.copy(ttsEngine = TtsEngine.DEVICE) } }
                EngineRow("Google Gemini", stringResource(R.string.voice_tts_gemini_sub), s.ttsEngine == TtsEngine.GEMINI) { vm.update { it.copy(ttsEngine = TtsEngine.GEMINI) } }
                EngineRow("OpenAI", stringResource(R.string.voice_tts_openai_sub), s.ttsEngine == TtsEngine.OPENAI) { vm.update { it.copy(ttsEngine = TtsEngine.OPENAI) } }
            }
            when (s.ttsEngine) {
                TtsEngine.DEVICE -> {
                    var rate by remember(s.deviceSpeechRate) { mutableFloatStateOf(s.deviceSpeechRate) }
                    SettingSliderRow(
                        title = stringResource(R.string.voice_rate),
                        valueLabel = "×" + String.format(java.util.Locale.ROOT, "%.1f", rate),
                        value = rate,
                        range = AppConfig.MIN_SPEECH_RATE..AppConfig.MAX_SPEECH_RATE,
                        steps = 14,
                        onValueChange = { rate = it },
                        onValueChangeFinished = { vm.update { it.copy(deviceSpeechRate = rate) } },
                    )
                }
                TtsEngine.GEMINI -> {
                    ModelField(stringResource(R.string.voice_model), s.geminiTtsModel, geminiTts) { v -> vm.update { it.copy(geminiTtsModel = v) } }
                    SettingNavRow(stringResource(R.string.voice_voice), s.geminiVoice, Lucide.Volume2, { dialog = "geminiVoice" })
                }
                TtsEngine.OPENAI -> {
                    ModelField(stringResource(R.string.voice_model), s.openAiTtsModel, openAiTts) { v -> vm.update { it.copy(openAiTtsModel = v) } }
                    SettingNavRow(stringResource(R.string.voice_voice), s.openAiVoice, Lucide.Volume2, { dialog = "openAiVoice" })
                    Text(
                        stringResource(R.string.voice_openai_tts_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = Spacing.screenH),
                    )
                }
            }
            FilledTonalButton(
                onClick = { vm.testVoice(context.getString(R.string.voice_test_sample)) },
                modifier = Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.s),
            ) {
                Icon(Lucide.Volume2, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.s))
                Text(stringResource(R.string.voice_test))
            }

            SectionHeader(stringResource(R.string.voice_section_conversation))
            SettingNavRow(
                stringResource(R.string.voice_language),
                stringResource(speechLanguageLabel(s.speechLanguage)),
                Lucide.Languages,
                { dialog = "language" },
            )
            SettingSwitchRow(stringResource(R.string.voice_hands_free), stringResource(R.string.voice_hands_free_sub), s.handsFree, { v -> vm.update { it.copy(handsFree = v) } })
            Text(
                stringResource(R.string.voice_privacy_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.screenH),
            )
            Spacer(Modifier.height(Spacing.xxl))
        }
    }

    when (dialog) {
        "geminiVoice" -> ChoiceDialog(stringResource(R.string.voice_voice), AppConfig.GEMINI_VOICES.map { it to it }, s.geminiVoice, { v -> vm.update { it.copy(geminiVoice = v) } }, { dialog = null })
        "openAiVoice" -> ChoiceDialog(stringResource(R.string.voice_voice), AppConfig.OPENAI_VOICES.map { it to it }, s.openAiVoice, { v -> vm.update { it.copy(openAiVoice = v) } }, { dialog = null })
        "language" -> ChoiceDialog(
            stringResource(R.string.voice_language),
            SpeechLanguage.entries.map { it to stringResource(speechLanguageLabel(it)) },
            s.speechLanguage,
            { v -> vm.update { it.copy(speechLanguage = v) } },
            { dialog = null },
        )
    }
}

@Composable
private fun EngineRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.screenH, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(Spacing.l))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Free-text model id with suggestions from the provider's fetched list. */
@Composable
private fun ModelField(label: String, value: String, suggestions: List<String>, onCommit: (String) -> Unit) {
    var text by rememberSaveable(value) { mutableStateOf(value) }
    Column(Modifier.padding(horizontal = Spacing.screenH, vertical = Spacing.xs)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it.trim() },
            label = { Text(label) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = if (text != value && text.isNotBlank()) {
                { androidx.compose.material3.IconButton(onClick = { onCommit(text) }) { Icon(Lucide.Check, contentDescription = stringResource(R.string.action_save)) } }
            } else {
                null
            },
        )
        if (suggestions.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = Spacing.xs), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                suggestions.take(8).forEach { id -> SuggestionChip(onClick = { text = id; onCommit(id) }, label = { Text(id) }) }
            }
        }
    }
}

fun speechLanguageLabel(l: SpeechLanguage) = when (l) {
    SpeechLanguage.AUTO -> R.string.voice_language_auto
    SpeechLanguage.BULGARIAN -> R.string.language_bulgarian
    SpeechLanguage.ENGLISH -> R.string.language_english
}
