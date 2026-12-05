package com.vislupus.omnichat.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import com.vislupus.omnichat.ui.theme.OmniTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

enum class OrbMode { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/**
 * The voice conversation focal point: a soft sphere whose outline reacts to real audio level
 * (microphone while listening, playback while speaking) and slowly orbits while thinking.
 * With reduced motion it is a static, state-colored circle.
 */
@Composable
fun VoiceOrb(mode: OrbMode, level: Float, modifier: Modifier = Modifier) {
    val reduced = OmniTheme.reducedMotion
    val scheme = MaterialTheme.colorScheme
    val core = when (mode) {
        OrbMode.LISTENING -> scheme.primary
        OrbMode.THINKING -> scheme.tertiary
        OrbMode.SPEAKING -> scheme.secondary
        OrbMode.ERROR -> scheme.error
        OrbMode.IDLE -> scheme.outline
    }
    val glow = when (mode) {
        OrbMode.LISTENING -> scheme.primaryContainer
        OrbMode.THINKING -> scheme.tertiaryContainer
        OrbMode.SPEAKING -> scheme.secondaryContainer
        OrbMode.ERROR -> scheme.errorContainer
        OrbMode.IDLE -> scheme.surfaceContainerHighest
    }
    val smoothLevel by animateFloatAsState(
        targetValue = if (reduced) 0f else level.coerceIn(0f, 1f),
        animationSpec = spring(stiffness = 300f),
        label = "orbLevel",
    )
    val phase: State<Float> = if (reduced || mode == OrbMode.IDLE || mode == OrbMode.ERROR) {
        remember { mutableFloatStateOf(0f) }
    } else {
        val t = rememberInfiniteTransition(label = "orb")
        t.animateFloat(
            initialValue = 0f,
            targetValue = (2 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(if (mode == OrbMode.THINKING) 2200 else 3600, easing = LinearEasing), RepeatMode.Restart),
            label = "orbPhase",
        )
    }
    val path = remember { androidx.compose.ui.graphics.Path() }
    Canvas(modifier) {
        val r0 = min(size.width, size.height) * 0.30f
        val c = center
        val p = phase.value
        // Outer halo
        drawCircle(
            brush = Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), glow.copy(alpha = 0f)), center = c, radius = r0 * 1.9f),
            radius = r0 * 1.9f,
            center = c,
        )
        // Wobbly membrane driven by the audio level
        path.reset()
        val points = 96
        val amp = r0 * (0.04f + 0.22f * smoothLevel)
        for (i in 0..points) {
            val a = (i.toFloat() / points) * 2f * PI.toFloat()
            val wobble = if (reduced) 0f else (sin(3 * a + p) * 0.6f + sin(5 * a - 2 * p) * 0.4f) * amp
            val r = r0 + wobble + r0 * 0.12f * smoothLevel
            val x = c.x + cos(a) * r
            val y = c.y + sin(a) * r
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        drawPath(path, brush = Brush.radialGradient(listOf(glow, core), center = Offset(c.x - r0 * 0.3f, c.y - r0 * 0.35f), radius = r0 * 1.5f))
        if (mode == OrbMode.THINKING && !reduced) {
            drawArc(
                color = core.copy(alpha = 0.7f),
                startAngle = (p * 180f / PI.toFloat()),
                sweepAngle = 70f,
                useCenter = false,
                topLeft = Offset(c.x - r0 * 1.35f, c.y - r0 * 1.35f),
                size = androidx.compose.ui.geometry.Size(r0 * 2.7f, r0 * 2.7f),
                style = Stroke(width = r0 * 0.06f, cap = androidx.compose.ui.graphics.StrokeCap.Round),
            )
        }
    }
}
