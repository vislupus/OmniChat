package com.vislupus.omnichat.data.repo

import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.data.security.KeyVault
import com.vislupus.omnichat.data.settings.SettingsRepository
import com.vislupus.omnichat.llm.AnthropicProvider
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ErrorKind
import com.vislupus.omnichat.llm.GeminiProvider
import com.vislupus.omnichat.llm.LlmException
import com.vislupus.omnichat.llm.LlmProvider
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.llm.OpenAiCompatProvider
import com.vislupus.omnichat.llm.OpenAiProvider
import com.vislupus.omnichat.llm.ProviderConfig
import com.vislupus.omnichat.llm.ProviderKind
import com.vislupus.omnichat.net.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn

/** Resolves provider ids to configurations (built-in + user-defined) and live provider clients. */
class ProviderDirectory(
    private val catalog: ModelCatalogRepository,
    private val vault: KeyVault,
    private val http: HttpClient,
    private val settings: SettingsRepository,
) {

    fun observeProviders(): Flow<List<ProviderInfo>> =
        combine(catalog.observeCustomProviders(), vault.version) { customs, _ ->
            BuiltInProviders.ids.map { id ->
                ProviderInfo(id, BuiltInProviders.kindOf(id), builtInName(id), builtInUrl(id), vault.has(id), isCustom = false)
            } + customs.map { c ->
                ProviderInfo(c.id, ProviderKind.OPENAI_COMPAT, c.name, c.baseUrl, vault.has(c.id), isCustom = true)
            }
        }.flowOn(Dispatchers.IO) // Keystore decryption stays off the main thread

    suspend fun config(providerId: String): ProviderConfig {
        val kind = BuiltInProviders.kindOf(providerId)
        if (kind != ProviderKind.OPENAI_COMPAT) {
            return ProviderConfig(providerId, kind, builtInName(providerId), builtInUrl(providerId), vault.get(providerId))
        }
        val custom = catalog.customProviders().firstOrNull { it.id == providerId }
            ?: throw LlmException(ErrorKind.NOT_FOUND, "Provider not found")
        return ProviderConfig(custom.id, kind, custom.name, custom.baseUrl, vault.get(custom.id))
    }

    suspend fun provider(providerId: String): LlmProvider = create(config(providerId))

    fun create(cfg: ProviderConfig): LlmProvider = when (cfg.kind) {
        ProviderKind.OPENAI -> OpenAiProvider(cfg, http)
        ProviderKind.ANTHROPIC -> AnthropicProvider(cfg, http) { settings.current.anthropicMaxTokens }
        ProviderKind.GEMINI -> GeminiProvider(cfg, http)
        ProviderKind.OPENAI_COMPAT -> OpenAiCompatProvider(cfg, http)
    }

    /** Fetches the provider's model list and caches it. Returns the number of chat models. */
    suspend fun refreshModels(providerId: String): Int {
        val models = provider(providerId).listModels()
        catalog.replaceFetched(providerId, models)
        return models.count { it.kind == ModelKind.CHAT }
    }

    fun hasKey(providerId: String) = vault.has(providerId)

    fun setKey(providerId: String, key: String?) = vault.put(providerId, key)

    companion object {
        fun builtInName(id: String) = when (id) {
            BuiltInProviders.OPENAI -> "OpenAI"
            BuiltInProviders.ANTHROPIC -> "Anthropic"
            BuiltInProviders.GEMINI -> "Google Gemini"
            else -> id
        }

        fun builtInUrl(id: String) = when (id) {
            BuiltInProviders.OPENAI -> AppConfig.OPENAI_BASE_URL
            BuiltInProviders.ANTHROPIC -> AppConfig.ANTHROPIC_BASE_URL
            BuiltInProviders.GEMINI -> AppConfig.GEMINI_BASE_URL
            else -> ""
        }
    }
}
