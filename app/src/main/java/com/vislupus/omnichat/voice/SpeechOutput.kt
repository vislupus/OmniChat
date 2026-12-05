package com.vislupus.omnichat.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.vislupus.omnichat.data.repo.ProviderDirectory
import com.vislupus.omnichat.data.settings.SettingsRepository
import com.vislupus.omnichat.data.settings.TtsEngine
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.CloudSpeechService
import com.vislupus.omnichat.llm.PcmAudio
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/** Speaks text. [speak] suspends until done; cancelling the caller stops playback. */
interface SpeechOutput {
    val level: StateFlow<Float>
    /** Speaks chunks as they arrive (first chunk starts while later ones are still being produced). */
    suspend fun speak(chunks: Flow<String>, languageTag: String?): SpeechOutcome
    fun release()
}

sealed interface SpeechOutcome {
    data object Done : SpeechOutcome
    data class Failed(val reason: String?, val languageMissing: Boolean = false) : SpeechOutcome
}

/** Platform TextToSpeech (e.g. Google Speech Services; Bulgarian voices depend on the device). */
class DeviceSpeechOutput(context: Context, private val settings: SettingsRepository) : SpeechOutput {
    private val app = context.applicationContext
    private val _level = MutableStateFlow(0f)
    override val level: StateFlow<Float> = _level.asStateFlow()
    private var tts: TextToSpeech? = null
    private var ready: CompletableDeferred<Boolean>? = null
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    private suspend fun engine(): TextToSpeech? = withContext(Dispatchers.Main) {
        val existing = ready
        if (existing != null) return@withContext if (existing.await()) tts else null
        val d = CompletableDeferred<Boolean>()
        ready = d
        tts = TextToSpeech(app) { status -> d.complete(status == TextToSpeech.SUCCESS) }.also { t ->
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _level.value = 0.6f
                }
                override fun onDone(utteranceId: String?) {
                    utteranceId?.let { waiters.remove(it)?.complete(true) }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    utteranceId?.let { waiters.remove(it)?.complete(false) }
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    utteranceId?.let { waiters.remove(it)?.complete(false) }
                }
                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    utteranceId?.let { waiters.remove(it)?.complete(false) }
                }
            })
        }
        if (d.await()) tts else null
    }

    override suspend fun speak(chunks: Flow<String>, languageTag: String?): SpeechOutcome {
        val t = engine() ?: return SpeechOutcome.Failed("TTS unavailable")
        var languageMissing = false
        withContext(Dispatchers.Main) {
            val locale = languageTag?.let { Locale.forLanguageTag(it) } ?: Locale.getDefault()
            val r = t.setLanguage(locale)
            languageMissing = r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED
            t.setSpeechRate(settings.current.deviceSpeechRate)
        }
        val audio = AudioFocus(app)
        audio.request()
        var last: CompletableDeferred<Boolean>? = null
        try {
            chunks.collect { chunk ->
                val id = UUID.randomUUID().toString()
                val done = CompletableDeferred<Boolean>()
                waiters[id] = done
                last = done
                withContext(Dispatchers.Main) { t.speak(chunk, TextToSpeech.QUEUE_ADD, null, id) }
            }
            last?.await()
            return if (languageMissing) SpeechOutcome.Failed(null, languageMissing = true) else SpeechOutcome.Done
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.Main) { runCatching { t.stop() } }
            waiters.values.forEach { it.complete(false) }
            waiters.clear()
            _level.value = 0f
            audio.abandon()
        }
    }

    override fun release() {
        runCatching { tts?.shutdown() }
        tts = null
        ready = null
    }
}

/** OpenAI or Gemini cloud voices. Fetches the next chunk while the current one plays. */
class CloudSpeechOutput(
    private val context: Context,
    private val engine: TtsEngine,
    private val settings: SettingsRepository,
    private val directory: ProviderDirectory,
    private val speech: CloudSpeechService,
) : SpeechOutput {
    private val _level = MutableStateFlow(0f)
    override val level: StateFlow<Float> = _level.asStateFlow()

    override suspend fun speak(chunks: Flow<String>, languageTag: String?): SpeechOutcome = coroutineScope {
        val providerId = if (engine == TtsEngine.OPENAI) BuiltInProviders.OPENAI else BuiltInProviders.GEMINI
        val cfg = directory.config(providerId)
        if (cfg.apiKey.isNullOrBlank()) return@coroutineScope SpeechOutcome.Failed("No API key")
        val audioQueue = Channel<Result<PcmAudio>>(capacity = 2)
        val producer = launch(Dispatchers.IO) {
            try {
                chunks.collect { text ->
                    val s = settings.current
                    val r = runCatching {
                        if (engine == TtsEngine.OPENAI) speech.speakOpenAi(cfg, s.openAiTtsModel, s.openAiVoice, text, null)
                        else speech.speakGemini(cfg, s.geminiTtsModel, s.geminiVoice, text)
                    }
                    audioQueue.send(r)
                    if (r.isFailure) return@collect
                }
            } finally {
                audioQueue.close()
            }
        }
        val focus = AudioFocus(context)
        focus.request()
        try {
            for (item in audioQueue) {
                val audio = item.getOrElse { e ->
                    producer.cancel()
                    return@coroutineScope SpeechOutcome.Failed(e.message)
                }
                play(audio)
            }
            SpeechOutcome.Done
        } finally {
            _level.value = 0f
            focus.abandon()
        }
    }

    private suspend fun play(audio: PcmAudio) = withContext(Dispatchers.IO) {
        if (audio.pcm.isEmpty()) return@withContext
        val minBuf = AudioTrack.getMinBufferSize(audio.sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(audio.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minBuf, audio.sampleRate / 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            val step = audio.sampleRate / 10 * 2 // 100 ms of 16-bit samples
            var offset = 0
            while (offset < audio.pcm.size) {
                currentCoroutineContext().ensureActive()
                val n = minOf(step, audio.pcm.size - offset)
                _level.value = levelOf(audio.pcm, offset, n)
                val written = track.write(audio.pcm, offset, n)
                if (written < 0) break
                offset += written
            }
            // Wait for the buffered tail to play out.
            val totalFrames = audio.pcm.size / 2
            var guard = 0
            while (track.playbackHeadPosition < totalFrames && guard < 100) {
                currentCoroutineContext().ensureActive()
                kotlinx.coroutines.delay(30)
                guard++
            }
        } finally {
            runCatching { track.pause(); track.flush(); track.stop() }
            track.release()
        }
    }

    private fun levelOf(pcm: ByteArray, offset: Int, len: Int): Float {
        var sum = 0.0
        var count = 0
        var i = offset
        while (i + 1 < offset + len) {
            val v = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toDouble()
            sum += v * v
            count++
            i += 8 // sample every 4th frame; plenty for a level meter
        }
        if (count == 0) return 0f
        return (sqrt(sum / count) / 6000.0).coerceIn(0.0, 1.0).toFloat()
    }

    override fun release() = Unit
}

/** Transient audio focus so other media ducks while the assistant speaks. */
private class AudioFocus(context: Context) {
    private val am = context.getSystemService(AudioManager::class.java)
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .build()

    fun request() {
        runCatching { am?.requestAudioFocus(request) }
    }

    fun abandon() {
        runCatching { am?.abandonAudioFocusRequest(request) }
    }
}

/** Creates the engines selected in Settings. */
class VoiceEngines(
    private val context: Context,
    private val settings: SettingsRepository,
    private val directory: ProviderDirectory,
    private val speech: CloudSpeechService,
    private val files: com.vislupus.omnichat.data.files.FileStore,
) {
    fun input(): SpeechInput = when (val e = settings.current.sttEngine) {
        com.vislupus.omnichat.data.settings.SttEngine.DEVICE -> DeviceSpeechInput(context)
        else -> CloudSpeechInput(context, e, settings, directory, speech, files)
    }

    fun output(): SpeechOutput = when (val e = settings.current.ttsEngine) {
        TtsEngine.DEVICE -> DeviceSpeechOutput(context, settings)
        else -> CloudSpeechOutput(context, e, settings, directory, speech)
    }

    /** BCP-47 tag for speech: explicit setting, otherwise the app's current language. */
    fun languageTag(): String {
        settings.current.speechLanguage.tag?.let { return it }
        val lang = context.resources.configuration.locales[0]?.language ?: "en"
        return if (lang == "bg") "bg-BG" else "en-US"
    }
}

/** Convenience for one-shot "read aloud" from the chat. */
suspend fun SpeechOutput.speakText(text: String, languageTag: String?, chunker: SentenceChunker): SpeechOutcome {
    val chunks = chunker.update(text) + chunker.finish()
    return speak(kotlinx.coroutines.flow.flowOf(*chunks.toTypedArray()), languageTag)
}
