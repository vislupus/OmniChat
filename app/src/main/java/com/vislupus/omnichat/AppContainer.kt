package com.vislupus.omnichat

import android.content.Context
import com.vislupus.omnichat.data.backup.BackupManager
import com.vislupus.omnichat.data.db.OmniDatabase
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.repo.ChatRepository
import com.vislupus.omnichat.data.repo.ImageRepository
import com.vislupus.omnichat.data.repo.MemoryRepository
import com.vislupus.omnichat.data.repo.ModelCatalogRepository
import com.vislupus.omnichat.data.repo.PersonaRepository
import com.vislupus.omnichat.data.repo.ProviderDirectory
import com.vislupus.omnichat.data.security.KeyVault
import com.vislupus.omnichat.data.settings.SettingsRepository
import com.vislupus.omnichat.domain.ChatService
import com.vislupus.omnichat.domain.GenerationManager
import com.vislupus.omnichat.llm.CloudSpeechService
import com.vislupus.omnichat.llm.ImageGenerationService
import com.vislupus.omnichat.net.HttpClient
import com.vislupus.omnichat.voice.VoiceEngines
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency container (no DI framework needed at this size). */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    /** Process-wide scope for work that must outlive a screen (streaming replies, memory learning). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http = HttpClient()
    val database = OmniDatabase(app)
    val files = FileStore(app)
    val settings = SettingsRepository(app)
    val vault = KeyVault(app)

    val chats = ChatRepository(database, files)
    val personas = PersonaRepository(database)
    val memory = MemoryRepository(database)
    val catalog = ModelCatalogRepository(database)
    val images = ImageRepository(database, files)
    val directory = ProviderDirectory(catalog, vault, http, settings)

    val generation = GenerationManager(appScope, chats, directory, files)
    val chatService = ChatService(appScope, chats, memory, settings, directory, generation, files)

    val cloudSpeech = CloudSpeechService(http)
    val imageGeneration = ImageGenerationService(http)
    val voice = VoiceEngines(app, settings, directory, cloudSpeech, files)
    val backup = BackupManager(app, database)
}
