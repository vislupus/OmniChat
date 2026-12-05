package com.vislupus.omnichat.ui.voice

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vislupus.omnichat.R
import com.vislupus.omnichat.ui.chat.ThinkingDots
import com.vislupus.omnichat.ui.common.ModelPickerSheet
import com.vislupus.omnichat.ui.common.OrbMode
import com.vislupus.omnichat.ui.common.PersonaAvatar
import com.vislupus.omnichat.ui.common.PersonaBadge
import com.vislupus.omnichat.ui.common.PersonaTag
import com.vislupus.omnichat.ui.common.ProviderChip
import com.vislupus.omnichat.ui.common.VoiceOrb
import com.vislupus.omnichat.ui.common.asString
import com.vislupus.omnichat.ui.common.decodeMessageError
import com.vislupus.omnichat.ui.common.omniViewModel
import com.vislupus.omnichat.ui.common.shortModelName
import com.vislupus.omnichat.ui.common.usageText
import com.vislupus.omnichat.ui.icons.Lucide
import com.vislupus.omnichat.ui.theme.Motion
import com.vislupus.omnichat.ui.theme.OmniShape
import com.vislupus.omnichat.ui.theme.OmniText
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.theme.Spacing
import com.vislupus.omnichat.voice.SpeechText

@Composable
fun VoiceScreen(
    onClose: (conversationId: Long?) -> Unit,
    onOpenVoiceSettings: () -> Unit,
    onOpenProvider: (String) -> Unit,
) {
    val vm: VoiceViewModel = omniViewModel { c, h -> VoiceViewModel(c, h) }
    val state by vm.state.collectAsStateWithLifecycle()
    val model by vm.model.collectAsStateWithLifecycle()
    val groups by vm.pickerGroups.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val handsFree by vm.handsFree.collectAsStateWithLifecycle()
    val transcript by vm.transcript.collectAsStateWithLifecycle()
    val persona by vm.persona.collectAsStateWithLifecycle()
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val reduced = OmniTheme.reducedMotion

    // Keep the screen awake during a conversation; stop listening when the app leaves the screen.
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.pause() }
    LaunchedEffect(Unit) { vm.start() }

    Surface(color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.end(); onClose(state.conversationId) }) {
                    Icon(Lucide.X, contentDescription = stringResource(R.string.action_close))
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    val (ref, label) = model
                    ProviderChip(
                        providerId = ref?.providerId,
                        label = label?.let(::shortModelName) ?: stringResource(R.string.picker_choose_model),
                        onClick = { showPicker = true },
                    )
                    persona?.let { p ->
                        Spacer(Modifier.height(Spacing.xs))
                        PersonaTag(p)
                    }
                }
                IconButton(onClick = onOpenVoiceSettings) {
                    Icon(Lucide.Settings, contentDescription = stringResource(R.string.settings_voice))
                }
            }

            Spacer(Modifier.height(Spacing.l))

            val mode = when (state.phase) {
                VoicePhase.LISTENING -> OrbMode.LISTENING
                VoicePhase.TRANSCRIBING, VoicePhase.THINKING -> OrbMode.THINKING
                VoicePhase.SPEAKING -> OrbMode.SPEAKING
                VoicePhase.ERROR -> OrbMode.ERROR
                VoicePhase.IDLE -> OrbMode.IDLE
            }
            val phaseText = phaseLabel(state.phase)
            val tapLabel = stringResource(
                when (state.phase) {
                    VoicePhase.SPEAKING -> R.string.voice_tap_interrupt
                    VoicePhase.LISTENING -> R.string.voice_tap_pause
                    else -> R.string.voice_tap_talk
                },
            )
            VoiceOrb(
                mode = mode,
                level = state.level,
                modifier = Modifier
                    .size(200.dp)
                    .clickable(role = Role.Button, onClickLabel = tapLabel, onClick = vm::onOrbTap)
                    .semantics { stateDescription = phaseText },
            )
            Spacer(Modifier.height(Spacing.l))
            AnimatedContent(
                targetState = phaseText,
                transitionSpec = { fadeIn(Motion.short(reduced)) togetherWith fadeOut(Motion.short(reduced)) },
                label = "phase",
            ) { t ->
                Text(
                    t,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Text(tapLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)

            Spacer(Modifier.height(Spacing.m))
            state.error?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = Spacing.xl),
                ) {
                    Column(Modifier.padding(Spacing.m)) {
                        Text(err.asString(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
                        Row {
                            TextButton(onClick = vm::start) { Text(stringResource(R.string.action_retry)) }
                            if (err == com.vislupus.omnichat.ui.common.UiText.Res(R.string.error_no_key)) {
                                TextButton(onClick = { model.first?.let { onOpenProvider(it.providerId) } }) { Text(stringResource(R.string.action_add_api_key)) }
                            }
                        }
                    }
                }
            }
            // Transcript: newest at the bottom, every line says who is speaking.
            val liveHeard = state.heard.takeIf {
                it.isNotBlank() && (state.phase == VoicePhase.LISTENING || state.phase == VoicePhase.TRANSCRIBING)
            }
            LazyColumn(
                modifier = Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth(),
                reverseLayout = true,
                contentPadding = PaddingValues(horizontal = Spacing.xl, vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                if (liveHeard != null) {
                    item(key = "live-heard") { VoiceUserLine(liveHeard, live = true) }
                }
                items(transcript.asReversed(), key = { it.id }) { turn ->
                    if (turn.fromUser) VoiceUserLine(turn.text, live = false) else VoiceAssistantLine(turn, persona)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.l),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val handsFreeLabel = stringResource(R.string.voice_hands_free)
                val onText = stringResource(R.string.state_on)
                val offText = stringResource(R.string.state_off)
                FilledTonalIconButton(
                    onClick = vm::toggleHandsFree,
                    colors = if (handsFree) IconButtonDefaults.filledTonalIconButtonColors() else IconButtonDefaults.outlinedIconButtonColors(),
                    modifier = Modifier.size(56.dp).semantics { stateDescription = if (handsFree) onText else offText },
                ) {
                    Icon(Lucide.AudioLines, contentDescription = handsFreeLabel)
                }
                FilledIconButton(
                    onClick = { vm.end(); onClose(state.conversationId) },
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier.size(72.dp),
                ) {
                    Icon(Lucide.PhoneOff, contentDescription = stringResource(R.string.voice_end), modifier = Modifier.size(28.dp))
                }
                FilledTonalIconButton(onClick = vm::onOrbTap, modifier = Modifier.size(56.dp)) {
                    Icon(
                        if (state.phase == VoicePhase.LISTENING) Lucide.MicOff else Lucide.Mic,
                        contentDescription = tapLabel,
                    )
                }
            }
        }
    }

    if (showPicker) {
        ModelPickerSheet(
            groups = groups,
            selected = model.first,
            refreshing = refreshing,
            onSelect = vm::selectModel,
            onToggleFavorite = vm::toggleFavorite,
            onRefresh = vm::refreshModels,
            onConfigureProvider = { showPicker = false; onOpenProvider(it) },
            onDismiss = { showPicker = false },
        )
    }
}

@Composable
private fun VoiceUserLine(text: String, live: Boolean) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        Text(stringResource(R.string.voice_you), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(Spacing.xs))
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            shape = OmniShape.userBubble,
            modifier = Modifier.widthIn(max = 440.dp).alpha(if (live) 0.7f else 1f),
        ) {
            Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m))
        }
    }
}

@Composable
private fun VoiceAssistantLine(turn: VoiceTurn, persona: PersonaBadge?) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (persona != null) {
                PersonaAvatar(persona.emoji, persona.name, size = 24.dp)
                Spacer(Modifier.width(Spacing.s))
                Text(
                    persona.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(Spacing.s))
            }
            val ref = turn.model
            if (ref != null) ProviderChip(ref.providerId, shortModelName(ref.modelId))
        }
        Spacer(Modifier.height(Spacing.xs))
        val shown = remember(turn.text) { SpeechText.clean(turn.text) }
        if (shown.isNotBlank()) {
            Text(shown, style = MaterialTheme.typography.bodyLarge)
        } else if (turn.live) {
            ThinkingDots(Modifier.padding(vertical = Spacing.s))
        }
        val error = decodeMessageError(turn.error)
        if (error != null) {
            Text(stringResource(error.first), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        val usage = if (turn.live) null else usageText(turn.inputTokens, turn.outputTokens, turn.durationMs)
        if (usage != null) {
            Text(
                usage,
                style = MaterialTheme.typography.labelSmall.merge(OmniText.numeric),
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = Spacing.xs),
            )
        }
    }
}

@Composable
private fun phaseLabel(phase: VoicePhase): String = stringResource(
    when (phase) {
        VoicePhase.IDLE -> R.string.voice_idle
        VoicePhase.LISTENING -> R.string.voice_listening
        VoicePhase.TRANSCRIBING -> R.string.voice_transcribing
        VoicePhase.THINKING -> R.string.voice_thinking
        VoicePhase.SPEAKING -> R.string.voice_speaking
        VoicePhase.ERROR -> R.string.voice_error
    },
)
