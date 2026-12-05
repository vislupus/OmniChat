package com.vislupus.omnichat.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vislupus.omnichat.R
import com.vislupus.omnichat.data.model.Persona
import com.vislupus.omnichat.ui.theme.OmniShape
import com.vislupus.omnichat.ui.theme.Spacing
import java.text.NumberFormat

/** What the UI needs to show who is speaking in a persona chat. */
@Immutable
data class PersonaBadge(val name: String, val emoji: String)

fun Persona.badge() = PersonaBadge(name, emoji)

/** The persona's emoji (or the first letter of its name) in a tinted circle. */
@Composable
fun PersonaAvatar(emoji: String?, name: String, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    val glyph = emoji?.trim().orEmpty().ifEmpty { name.trim().take(1).uppercase() }.ifEmpty { "?" }
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = glyph,
            fontSize = (size.value * 0.5f).sp,
            lineHeight = (size.value * 0.6f).sp,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 1,
        )
    }
}

/** Compact "🎓 Teacher" tag shown under the model name while chatting with a persona. */
@Composable
fun PersonaTag(persona: PersonaBadge, modifier: Modifier = Modifier) {
    val desc = stringResource(R.string.chat_persona_a11y, persona.name)
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = OmniShape.chip,
        modifier = modifier.semantics { contentDescription = desc },
    ) {
        Row(Modifier.padding(start = Spacing.xs, end = Spacing.s, top = Spacing.xxs, bottom = Spacing.xxs), verticalAlignment = Alignment.CenterVertically) {
            PersonaAvatar(persona.emoji, persona.name, size = 20.dp)
            Spacer(Modifier.width(Spacing.xs))
            Text(
                persona.name,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 200.dp),
            )
        }
    }
}

/** "In 1,234 · Out 56 · 2.4 s" with only the parts that are known; null when nothing is known. */
@Composable
fun usageText(inputTokens: Int?, outputTokens: Int?, durationMs: Long?): String? {
    val parts = ArrayList<String>(3)
    val numbers = NumberFormat.getIntegerInstance()
    if (inputTokens != null) parts += stringResource(R.string.usage_in, numbers.format(inputTokens))
    if (outputTokens != null) parts += stringResource(R.string.usage_out, numbers.format(outputTokens))
    if (durationMs != null && durationMs >= 0) parts += formatDuration(durationMs)
    return if (parts.isEmpty()) null else parts.joinToString(" · ")
}

@Composable
fun formatDuration(ms: Long): String =
    if (ms < 60_000) {
        stringResource(R.string.usage_seconds, ms / 1000.0)
    } else {
        val seconds = (ms / 1000).toInt()
        stringResource(R.string.usage_minutes, seconds / 60, seconds % 60)
    }
