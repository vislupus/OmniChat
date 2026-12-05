package com.vislupus.omnichat.ui.images

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.vislupus.omnichat.AppContainer
import com.vislupus.omnichat.R
import com.vislupus.omnichat.data.files.NewAttachment
import com.vislupus.omnichat.data.model.GeneratedImage
import com.vislupus.omnichat.data.model.ProviderInfo
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.ModelKind
import com.vislupus.omnichat.llm.ModelRef
import com.vislupus.omnichat.ui.common.PickerGroup
import com.vislupus.omnichat.ui.common.UiText
import com.vislupus.omnichat.ui.common.buildPickerGroups
import com.vislupus.omnichat.ui.common.toUiText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StudioState(
    val providerId: String = BuiltInProviders.OPENAI,
    val model: String = "",
    val size: String = "auto",
    val generating: Boolean = false,
    val reference: NewAttachment? = null,
    val providers: List<ProviderInfo> = emptyList(),
)

/** Image Studio: OpenAI Images API and Gemini image models, results kept in app-private storage. */
class ImageStudioViewModel(private val c: AppContainer) : ViewModel() {
    var prompt by mutableStateOf("")

    private val providerId = MutableStateFlow(BuiltInProviders.OPENAI)
    private val size = MutableStateFlow("auto")
    private val generating = MutableStateFlow(false)
    private val reference = MutableStateFlow<NewAttachment?>(null)
    private val _events = Channel<UiText>(Channel.BUFFERED)
    val events: Flow<UiText> = _events.receiveAsFlow()

    val images: StateFlow<List<GeneratedImage>> = c.images.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Image-capable models fetched from the providers (for the model picker). */
    val imagePickerGroups: StateFlow<List<PickerGroup>> = combine(c.directory.observeProviders(), c.catalog.observeModels()) { p, m ->
        buildPickerGroups(p.filter { it.id == BuiltInProviders.OPENAI || it.id == BuiltInProviders.GEMINI }, m, ModelKind.IMAGE)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val state: StateFlow<StudioState> = combine(
        combine(providerId, size, generating, reference) { p, s, g, r -> listOf<Any?>(p, s, g, r) },
        c.settings.settings,
        c.directory.observeProviders(),
    ) { bits, settings, providers ->
        val p = bits[0] as String
        StudioState(
            providerId = p,
            model = if (p == BuiltInProviders.OPENAI) settings.openAiImageModel else settings.geminiImageModel,
            size = bits[1] as String,
            generating = bits[2] as Boolean,
            reference = bits[3] as NewAttachment?,
            providers = providers.filter { it.id == BuiltInProviders.OPENAI || it.id == BuiltInProviders.GEMINI },
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StudioState())

    init {
        viewModelScope.launch {
            // Prefer a provider that already has a key.
            if (!c.directory.hasKey(BuiltInProviders.OPENAI) && c.directory.hasKey(BuiltInProviders.GEMINI)) {
                providerId.value = BuiltInProviders.GEMINI
            }
        }
    }

    fun setProvider(id: String) {
        providerId.value = id
        size.value = "auto"
    }

    fun setSize(s: String) {
        size.value = s
    }

    fun setModel(ref: ModelRef) {
        c.settings.update {
            if (ref.providerId == BuiltInProviders.OPENAI) it.copy(openAiImageModel = ref.modelId) else it.copy(geminiImageModel = ref.modelId)
        }
        providerId.value = ref.providerId
    }

    fun refreshModels() {
        val id = providerId.value
        viewModelScope.launch { runCatching { c.directory.refreshModels(id) }.onFailure { _events.trySend(it.toUiText()) } }
    }

    fun setReference(uri: Uri?) {
        val old = reference.value
        reference.value = null
        viewModelScope.launch {
            old?.let { c.files.delete(listOf(it.relPath)) }
            if (uri != null) {
                runCatching { c.files.importImage(uri) }
                    .onSuccess { reference.value = it }
                    .onFailure { _events.trySend(it.toUiText()) }
            }
        }
    }

    fun useAsReference(image: GeneratedImage) {
        viewModelScope.launch {
            runCatching {
                val src = c.files.resolve(image.relPath)
                c.files.importImage(Uri.fromFile(src))
            }.onSuccess {
                reference.value?.let { old -> c.files.delete(listOf(old.relPath)) }
                reference.value = it
            }.onFailure { _events.trySend(it.toUiText()) }
        }
    }

    fun generate() {
        val text = prompt.trim()
        if (text.isEmpty() || generating.value) return
        val st = state.value
        if (!c.directory.hasKey(st.providerId)) {
            _events.trySend(UiText.Res(R.string.error_no_key))
            return
        }
        generating.value = true
        viewModelScope.launch {
            try {
                val cfg = c.directory.config(st.providerId)
                val refFile = st.reference?.let { c.files.resolve(it.relPath) }
                val results = if (st.providerId == BuiltInProviders.OPENAI) {
                    c.imageGeneration.generateOpenAi(cfg, st.model, text, st.size, refFile, st.reference?.mimeType)
                } else {
                    c.imageGeneration.generateGemini(cfg, st.model, text, st.size, refFile, st.reference?.mimeType)
                }
                for (img in results) {
                    val (rel, w, h) = c.files.saveStudioImage(img.bytes, img.mimeType)
                    c.images.insert(ModelRef(st.providerId, st.model), text, rel, img.mimeType, w, h)
                }
                _events.trySend(UiText.Res(R.string.images_done))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _events.trySend(e.toUiText())
            } finally {
                generating.value = false
            }
        }
    }

    fun delete(image: GeneratedImage) {
        viewModelScope.launch { c.images.delete(image.id) }
    }

    fun shareUri(image: GeneratedImage): Uri = c.files.shareUri(image.relPath)

    fun saveTo(image: GeneratedImage, target: Uri) {
        viewModelScope.launch {
            runCatching { c.files.copyTo(image.relPath, target) }
                .onSuccess { _events.trySend(UiText.Res(R.string.images_saved)) }
                .onFailure { _events.trySend(it.toUiText()) }
        }
    }

    companion object {
        val OPENAI_SIZES = listOf("auto", "1024x1024", "1536x1024", "1024x1536")
        val GEMINI_ASPECTS = listOf("auto", "1:1", "16:9", "9:16", "4:3", "3:4")
    }
}
