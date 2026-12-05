package com.vislupus.omnichat.ui.theme

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vislupus.omnichat.data.settings.Accent
import com.vislupus.omnichat.data.settings.AppSettings
import com.vislupus.omnichat.data.settings.ThemeMode
import com.vislupus.omnichat.llm.BuiltInProviders

// =====================================================================================
// Single app-level theme entry point. Tokens: Color.kt (generated), this file
// (typography, shapes, spacing, motion, extra roles). See DESIGN_RULES.md.
// =====================================================================================

@Composable
fun OmniChatTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val dark = isDarkTheme(settings)
    val context = LocalContext.current
    val scheme: ColorScheme = when {
        settings.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        else -> accentScheme(settings.accent, dark)
    }
    val systemReducedMotion = remember(context) { animatorScale(context) == 0f }
    val typography = remember(settings.textScale) { omniTypography(settings.textScale) }
    CompositionLocalProvider(
        LocalExtraColors provides if (dark) DarkExtra else LightExtra,
        LocalReducedMotion provides (settings.reducedMotion || systemReducedMotion),
        LocalIsDark provides dark,
    ) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = OmniShapes, content = content)
    }
}

@Composable
@ReadOnlyComposable
fun isDarkTheme(settings: AppSettings): Boolean = when (settings.themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

fun accentScheme(accent: Accent, dark: Boolean): ColorScheme = when (accent) {
    Accent.LAGOON -> if (dark) LagoonDark else LagoonLight
    Accent.EMBER -> if (dark) EmberDark else EmberLight
    Accent.IRIS -> if (dark) IrisDark else IrisLight
    Accent.MOSS -> if (dark) MossDark else MossLight
    Accent.GRAPHITE -> if (dark) GraphiteDark else GraphiteLight
}

private fun animatorScale(context: Context): Float =
    runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f)

// ------------------------------------- Typography -------------------------------------

/** Platform font, editorial hierarchy; [scale] multiplies on top of the OS font scale. */
fun omniTypography(scale: Float): Typography {
    val b = Typography()
    fun TextStyle.s(): TextStyle = copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)
    return Typography(
        displayLarge = b.displayLarge.s(),
        displayMedium = b.displayMedium.s(),
        displaySmall = b.displaySmall.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp).s(),
        headlineLarge = b.headlineLarge.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.5).sp).s(),
        headlineMedium = b.headlineMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = (-0.25).sp).s(),
        headlineSmall = b.headlineSmall.copy(fontWeight = FontWeight.Medium).s(),
        titleLarge = b.titleLarge.copy(fontWeight = FontWeight.SemiBold).s(),
        titleMedium = b.titleMedium.copy(fontWeight = FontWeight.SemiBold).s(),
        titleSmall = b.titleSmall.copy(fontWeight = FontWeight.SemiBold).s(),
        bodyLarge = b.bodyLarge.copy(lineHeight = 25.sp, letterSpacing = 0.1.sp).s(),
        bodyMedium = b.bodyMedium.copy(lineHeight = 21.sp).s(),
        bodySmall = b.bodySmall.s(),
        labelLarge = b.labelLarge.copy(fontWeight = FontWeight.SemiBold).s(),
        labelMedium = b.labelMedium.copy(fontWeight = FontWeight.Medium).s(),
        labelSmall = b.labelSmall.copy(fontWeight = FontWeight.Medium).s(),
    )
}

object OmniText {
    /** Tabular figures for comparable numbers (token counts, sizes). */
    val numeric = TextStyle(fontFeatureSettings = "tnum")
    val code = TextStyle(fontFamily = FontFamily.Monospace)
}

// --------------------------------------- Shapes ---------------------------------------

val OmniShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

object OmniShape {
    /** User message: soft bubble with a tight "tail" corner toward the sender side. */
    val userBubble = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 6.dp, bottomStart = 22.dp)
    val composer = RoundedCornerShape(28.dp)
    val chip = RoundedCornerShape(10.dp)
    val codeBlock = RoundedCornerShape(14.dp)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
}

// -------------------------------------- Spacing --------------------------------------

/** 4-dp based spacing scale; use semantic names, not raw numbers, in screens. */
object Spacing {
    val xxs = 2.dp
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
    val screenH = 16.dp
    val minTouch = 48.dp
    val readingMax = 720.dp
}

// --------------------------------------- Motion ---------------------------------------

object Motion {
    const val SHORT = 120
    const val MEDIUM = 240
    const val LONG = 320
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

    fun <T> short(reduced: Boolean): FiniteAnimationSpec<T> = tween(if (reduced) 0 else SHORT, easing = Emphasized)
    fun <T> medium(reduced: Boolean): FiniteAnimationSpec<T> = tween(if (reduced) 0 else MEDIUM, easing = EmphasizedDecelerate)
    fun <T> gentleSpring(reduced: Boolean): FiniteAnimationSpec<T> =
        if (reduced) tween(0) else spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessLow)
}

val LocalReducedMotion = staticCompositionLocalOf { false }
val LocalIsDark = staticCompositionLocalOf { false }

// ------------------------------------ Extra roles ------------------------------------

@Immutable
data class ProviderColor(val label: Color, val container: Color, val onContainer: Color)

@Immutable
data class ExtraColors(
    val openAi: ProviderColor,
    val anthropic: ProviderColor,
    val gemini: ProviderColor,
    val custom: ProviderColor,
) {
    fun forProvider(providerId: String?): ProviderColor = when (providerId) {
        BuiltInProviders.OPENAI -> openAi
        BuiltInProviders.ANTHROPIC -> anthropic
        BuiltInProviders.GEMINI -> gemini
        else -> custom
    }
}

private fun ProviderTones.light() = ProviderColor(labelLight, containerLight, onContainerLight)
private fun ProviderTones.dark() = ProviderColor(labelDark, containerDark, onContainerDark)

private val LightExtra = ExtraColors(OpenAiTones.light(), AnthropicTones.light(), GeminiTones.light(), CustomTones.light())
private val DarkExtra = ExtraColors(OpenAiTones.dark(), AnthropicTones.dark(), GeminiTones.dark(), CustomTones.dark())

val LocalExtraColors = staticCompositionLocalOf { LightExtra }

object OmniTheme {
    val extra: ExtraColors
        @Composable @ReadOnlyComposable get() = LocalExtraColors.current
    val reducedMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReducedMotion.current
}
