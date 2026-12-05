package com.vislupus.omnichat.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.vislupus.omnichat.ui.chat.ChatNav
import com.vislupus.omnichat.ui.chat.ChatScreen
import com.vislupus.omnichat.ui.compare.CompareScreen
import com.vislupus.omnichat.ui.images.ImageStudioScreen
import com.vislupus.omnichat.ui.memory.MemoryScreen
import com.vislupus.omnichat.ui.personas.PersonaEditScreen
import com.vislupus.omnichat.ui.personas.PersonasScreen
import com.vislupus.omnichat.ui.settings.ProviderEditScreen
import com.vislupus.omnichat.ui.settings.ProvidersScreen
import com.vislupus.omnichat.ui.settings.SettingsNav
import com.vislupus.omnichat.ui.settings.SettingsScreen
import com.vislupus.omnichat.ui.settings.VoiceSettingsScreen
import com.vislupus.omnichat.ui.theme.Motion
import com.vislupus.omnichat.ui.theme.OmniTheme
import com.vislupus.omnichat.ui.voice.VoiceScreen

object Routes {
    const val CHAT = "chat"
    const val VOICE = "voice/{conversationId}"
    const val COMPARE = "compare?conversationId={conversationId}"
    const val IMAGES = "images"
    const val PERSONAS = "personas"
    const val PERSONA_EDIT = "persona/{personaId}"
    const val MEMORY = "memory"
    const val SETTINGS = "settings"
    const val PROVIDERS = "providers"
    const val PROVIDER_EDIT = "provider/{providerId}"
    const val VOICE_SETTINGS = "voice-settings"

    fun voice(id: Long?) = "voice/${id ?: -1}"
    fun compare(id: Long?) = "compare?conversationId=${id ?: -1}"
    fun personaEdit(id: Long?) = "persona/${id ?: -1}"
    fun providerEdit(id: String?) = "provider/${id ?: "new"}"

    /** Results handed back to the chat screen through its SavedStateHandle. */
    const val RESULT_OPEN_CONVERSATION = "open_conversation"
    const val RESULT_START_PERSONA = "start_persona"
}

@Composable
fun OmniNavHost(nav: NavHostController = rememberNavController()) {
    val reduced = OmniTheme.reducedMotion
    val duration = if (reduced) 0 else Motion.MEDIUM
    val enter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        if (reduced) fadeIn(tween(0)) else slideIntoContainer(AnimatedContentTransitionScope.SlideDirection.Start, tween(duration, easing = Motion.EmphasizedDecelerate), initialOffset = { it / 6 }) + fadeIn(tween(duration))
    }
    val exit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = { fadeOut(tween(if (reduced) 0 else Motion.SHORT)) }
    val popEnter: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = { fadeIn(tween(if (reduced) 0 else Motion.SHORT)) }
    val popExit: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        if (reduced) fadeOut(tween(0)) else slideOutOfContainer(AnimatedContentTransitionScope.SlideDirection.End, tween(duration, easing = Motion.EmphasizedAccelerate), targetOffset = { it / 6 }) + fadeOut(tween(duration))
    }

    // Hands a result to the chat screen and returns to it (only ever called from click handlers).
    val backToChat: (String, Long) -> Unit = remember(nav) {
        { key, value ->
            nav.getBackStackEntry(Routes.CHAT).savedStateHandle[key] = value
            nav.popBackStack(Routes.CHAT, inclusive = false)
        }
    }

    NavHost(
        navController = nav,
        startDestination = Routes.CHAT,
        enterTransition = enter,
        exitTransition = exit,
        popEnterTransition = popEnter,
        popExitTransition = popExit,
    ) {
        composable(Routes.CHAT) { entry ->
            val openId by entry.savedStateHandle.getStateFlow<Long?>(Routes.RESULT_OPEN_CONVERSATION, null).collectAsStateWithLifecycle()
            val personaId by entry.savedStateHandle.getStateFlow<Long?>(Routes.RESULT_START_PERSONA, null).collectAsStateWithLifecycle()
            ChatScreen(
                nav = ChatNav(
                    onOpenVoice = { nav.navigate(Routes.voice(it)) },
                    onOpenCompare = { nav.navigate(Routes.compare(it)) },
                    onOpenImages = { nav.navigate(Routes.IMAGES) },
                    onOpenPersonas = { nav.navigate(Routes.PERSONAS) },
                    onOpenMemory = { nav.navigate(Routes.MEMORY) },
                    onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                    onOpenProviders = { nav.navigate(Routes.PROVIDERS) },
                    onOpenProvider = { nav.navigate(Routes.providerEdit(it)) },
                ),
                openConversationId = openId,
                onOpenConsumed = { entry.savedStateHandle[Routes.RESULT_OPEN_CONVERSATION] = null },
                startPersonaId = personaId,
                onPersonaConsumed = { entry.savedStateHandle[Routes.RESULT_START_PERSONA] = null },
            )
        }
        composable(
            Routes.VOICE,
            arguments = listOf(navArgument("conversationId") { type = NavType.LongType; defaultValue = -1L }),
        ) {
            VoiceScreen(
                onClose = { id -> if (id != null) backToChat(Routes.RESULT_OPEN_CONVERSATION, id) else nav.popBackStack() },
                onOpenVoiceSettings = { nav.navigate(Routes.VOICE_SETTINGS) },
                onOpenProvider = { nav.navigate(Routes.providerEdit(it)) },
            )
        }
        composable(
            Routes.COMPARE,
            arguments = listOf(navArgument("conversationId") { type = NavType.LongType; defaultValue = -1L }),
        ) {
            CompareScreen(onBack = { nav.popBackStack() }, onOpenProvider = { nav.navigate(Routes.providerEdit(it)) })
        }
        composable(Routes.IMAGES) {
            ImageStudioScreen(onBack = { nav.popBackStack() }, onOpenProvider = { nav.navigate(Routes.providerEdit(it)) })
        }
        composable(Routes.PERSONAS) {
            PersonasScreen(
                onBack = { nav.popBackStack() },
                onStartChat = { id -> backToChat(Routes.RESULT_START_PERSONA, id) },
                onEdit = { nav.navigate(Routes.personaEdit(it)) },
            )
        }
        composable(
            Routes.PERSONA_EDIT,
            arguments = listOf(navArgument("personaId") { type = NavType.LongType; defaultValue = -1L }),
        ) {
            PersonaEditScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.MEMORY) { MemoryScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                SettingsNav(
                    onBack = { nav.popBackStack() },
                    onProviders = { nav.navigate(Routes.PROVIDERS) },
                    onVoice = { nav.navigate(Routes.VOICE_SETTINGS) },
                    onMemory = { nav.navigate(Routes.MEMORY) },
                    onPersonas = { nav.navigate(Routes.PERSONAS) },
                ),
            )
        }
        composable(Routes.PROVIDERS) {
            ProvidersScreen(onBack = { nav.popBackStack() }, onEdit = { nav.navigate(Routes.providerEdit(it)) })
        }
        composable(
            Routes.PROVIDER_EDIT,
            arguments = listOf(navArgument("providerId") { type = NavType.StringType; defaultValue = "new" }),
        ) {
            ProviderEditScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.VOICE_SETTINGS) { VoiceSettingsScreen(onBack = { nav.popBackStack() }) }
    }
}
