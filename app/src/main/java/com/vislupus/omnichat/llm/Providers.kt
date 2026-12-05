package com.vislupus.omnichat.llm

import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.net.HttpClient
import com.vislupus.omnichat.net.str
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.json.JSONObject

/** A chat-capable model provider. Implementations are stateless and cheap to create. */
interface LlmProvider {
    val config: ProviderConfig
    fun streamChat(request: ChatRequest): Flow<StreamEvent>
    suspend fun listModels(): List<RemoteModel>
}

internal fun ProviderConfig.requireKey(): String =
    apiKey?.trim()?.takeIf { it.isNotEmpty() } ?: throw LlmException(ErrorKind.NO_KEY, "No API key for $displayName")

class OpenAiProvider(override val config: ProviderConfig, private val http: HttpClient) : LlmProvider {
    private fun headers() = mapOf("Authorization" to "Bearer ${config.requireKey()}")

    override fun streamChat(request: ChatRequest): Flow<StreamEvent> = flow {
        val body = OpenAiCodec.buildResponsesRequest(request).toString()
        http.streamSse("${config.baseUrl}/responses", headers(), body).collect { ev ->
            for (e in OpenAiCodec.parseResponsesEvent(ev.data)) emit(e)
        }
    }

    override suspend fun listModels(): List<RemoteModel> =
        OpenAiCodec.parseModels(http.get("${config.baseUrl}/models", headers()).json())
}

class AnthropicProvider(
    override val config: ProviderConfig,
    private val http: HttpClient,
    private val defaultMaxTokens: () -> Int,
) : LlmProvider {
    private fun headers() = mapOf(
        "x-api-key" to config.requireKey(),
        "anthropic-version" to AppConfig.ANTHROPIC_VERSION,
    )

    override fun streamChat(request: ChatRequest): Flow<StreamEvent> = flow {
        val body = AnthropicCodec.buildRequest(request, defaultMaxTokens()).toString()
        http.streamSse("${config.baseUrl}/messages", headers(), body).collect { ev ->
            for (e in AnthropicCodec.parseEvent(ev.data)) emit(e)
        }
    }

    override suspend fun listModels(): List<RemoteModel> =
        AnthropicCodec.parseModels(http.get("${config.baseUrl}/models?limit=1000", headers()).json())
}

class GeminiProvider(override val config: ProviderConfig, private val http: HttpClient) : LlmProvider {
    private fun headers() = mapOf("x-goog-api-key" to config.requireKey())

    override fun streamChat(request: ChatRequest): Flow<StreamEvent> = flow {
        val body = GeminiCodec.buildRequest(request).toString()
        val url = "${config.baseUrl}/${GeminiCodec.modelPath(request.model)}:streamGenerateContent?alt=sse"
        http.streamSse(url, headers(), body).collect { ev ->
            for (e in GeminiCodec.parseStreamChunk(ev.data)) emit(e)
        }
    }

    override suspend fun listModels(): List<RemoteModel> {
        val pages = ArrayList<JSONObject>()
        var token: String? = null
        var guard = 0
        do {
            val url = "${config.baseUrl}/models?pageSize=1000" + (token?.let { "&pageToken=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
            val page = http.get(url, headers()).json()
            pages += page
            token = page.str("nextPageToken")
            guard++
        } while (token != null && guard < 10)
        return GeminiCodec.parseModels(pages)
    }
}

class OpenAiCompatProvider(override val config: ProviderConfig, private val http: HttpClient) : LlmProvider {
    private fun headers(): Map<String, String> {
        val key = config.apiKey?.trim().orEmpty()
        return if (key.isEmpty()) emptyMap() else mapOf("Authorization" to "Bearer $key")
    }

    override fun streamChat(request: ChatRequest): Flow<StreamEvent> = flow {
        val body = CompatCodec.buildRequest(request.copy(webSearch = false)).toString()
        http.streamSse("${config.baseUrl}/chat/completions", headers(), body).collect { ev ->
            for (e in CompatCodec.parseChunk(ev.data)) emit(e)
        }
    }

    override suspend fun listModels(): List<RemoteModel> =
        CompatCodec.parseModels(http.get("${config.baseUrl}/models", headers()).json())
}

/** Capability flags used by the UI to enable/disable controls per provider kind. */
object ProviderCapabilities {
    fun webSearch(kind: ProviderKind) = kind != ProviderKind.OPENAI_COMPAT
    fun pdf(kind: ProviderKind) = kind != ProviderKind.OPENAI_COMPAT
    fun images(@Suppress("UNUSED_PARAMETER") kind: ProviderKind) = true
}
