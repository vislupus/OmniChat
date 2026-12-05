package com.vislupus.omnichat.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.data.files.FileStore
import com.vislupus.omnichat.data.repo.ProviderDirectory
import com.vislupus.omnichat.data.settings.SettingsRepository
import com.vislupus.omnichat.data.settings.SttEngine
import com.vislupus.omnichat.llm.BuiltInProviders
import com.vislupus.omnichat.llm.CloudSpeechService
import com.vislupus.omnichat.llm.ErrorKind
import com.vislupus.omnichat.llm.LlmException
import com.vislupus.omnichat.llm.WavCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

enum class SpeechError { PERMISSION, UNAVAILABLE, NETWORK, BUSY, NO_KEY, PROVIDER, AUDIO }

sealed interface SpeechResult {
    data class Text(val text: String) : SpeechResult
    data object NoSpeech : SpeechResult
    data class Error(val error: SpeechError, val detail: String? = null) : SpeechResult
}

/** Listens for one utterance. Cancel the calling coroutine to abort. */
interface SpeechInput {
    /** 0..1 input level for visual feedback. */
    val level: StateFlow<Float>
    /** Live partial transcript (device engine only). */
    val partial: StateFlow<String>
    /** True while audio is being transcribed in the cloud. */
    val transcribing: StateFlow<Boolean>
    suspend fun listen(languageTag: String?): SpeechResult
}

fun hasMicPermission(context: Context) =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

/** Android's on-device / Google speech recognizer. Must run on the main thread. */
class DeviceSpeechInput(private val context: Context) : SpeechInput {
    private val _level = MutableStateFlow(0f)
    private val _partial = MutableStateFlow("")
    override val level: StateFlow<Float> = _level.asStateFlow()
    override val partial: StateFlow<String> = _partial.asStateFlow()
    override val transcribing: StateFlow<Boolean> = MutableStateFlow(false)

    override suspend fun listen(languageTag: String?): SpeechResult = withContext(Dispatchers.Main) {
        if (!hasMicPermission(context)) return@withContext SpeechResult.Error(SpeechError.PERMISSION)
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return@withContext SpeechResult.Error(SpeechError.UNAVAILABLE)
        _partial.value = ""
        val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
        try {
            suspendCancellableCoroutine<SpeechResult> { cont ->
                fun finish(r: SpeechResult) {
                    if (cont.isActive) cont.resume(r)
                }
                recognizer.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) = Unit
                    override fun onBeginningOfSpeech() = Unit
                    override fun onRmsChanged(rmsdB: Float) {
                        _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    }
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        _level.value = 0f
                    }
                    override fun onError(error: Int) {
                        _level.value = 0f
                        finish(
                            when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechResult.NoSpeech
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechResult.Error(SpeechError.PERMISSION)
                                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                                    SpeechResult.Error(SpeechError.NETWORK)
                                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> SpeechResult.Error(SpeechError.BUSY)
                                SpeechRecognizer.ERROR_AUDIO -> SpeechResult.Error(SpeechError.AUDIO)
                                else -> SpeechResult.Error(SpeechError.UNAVAILABLE, "code $error")
                            },
                        )
                    }
                    override fun onResults(results: Bundle?) {
                        val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                        finish(if (text.isEmpty()) SpeechResult.NoSpeech else SpeechResult.Text(text))
                    }
                    override fun onPartialResults(partialResults: Bundle?) {
                        partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { _partial.value = it }
                    }
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                    if (languageTag != null) {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                    }
                }
                cont.invokeOnCancellation { runCatching { recognizer.cancel() } }
                recognizer.startListening(intent)
            }
        } finally {
            _level.value = 0f
            runCatching { recognizer.destroy() }
        }
    }
}

/** Records with AudioRecord (16 kHz mono WAV, silence detection) and transcribes in the cloud. */
class CloudSpeechInput(
    private val context: Context,
    private val engine: SttEngine,
    private val settings: SettingsRepository,
    private val directory: ProviderDirectory,
    private val speech: CloudSpeechService,
    private val files: FileStore,
) : SpeechInput {
    private val _level = MutableStateFlow(0f)
    private val _transcribing = MutableStateFlow(false)
    override val level: StateFlow<Float> = _level.asStateFlow()
    override val partial: StateFlow<String> = MutableStateFlow("")
    override val transcribing: StateFlow<Boolean> = _transcribing.asStateFlow()

    override suspend fun listen(languageTag: String?): SpeechResult {
        if (!hasMicPermission(context)) return SpeechResult.Error(SpeechError.PERMISSION)
        val providerId = if (engine == SttEngine.OPENAI) BuiltInProviders.OPENAI else BuiltInProviders.GEMINI
        if (!directory.hasKey(providerId)) return SpeechResult.Error(SpeechError.NO_KEY)
        val pcm = try {
            record() ?: return SpeechResult.NoSpeech
        } catch (e: IllegalStateException) {
            return SpeechResult.Error(SpeechError.AUDIO, e.message)
        } catch (e: SecurityException) {
            return SpeechResult.Error(SpeechError.PERMISSION)
        }
        val wav = files.newVoiceFile()
        _transcribing.value = true
        return try {
            wav.writeBytes(WavCodec.encode(pcm, AppConfig.RECORD_SAMPLE_RATE))
            val cfg = directory.config(providerId)
            val s = settings.current
            val text = if (engine == SttEngine.OPENAI) {
                speech.transcribeOpenAi(cfg, s.openAiSttModel, wav)
            } else {
                speech.transcribeGemini(cfg, s.geminiSttModel, wav)
            }
            if (text.isBlank()) SpeechResult.NoSpeech else SpeechResult.Text(text)
        } catch (e: LlmException) {
            when (e.kind) {
                ErrorKind.NETWORK -> SpeechResult.Error(SpeechError.NETWORK, e.message)
                ErrorKind.NO_KEY, ErrorKind.AUTH -> SpeechResult.Error(SpeechError.NO_KEY, e.message)
                else -> SpeechResult.Error(SpeechError.PROVIDER, e.message)
            }
        } finally {
            _transcribing.value = false
            wav.delete()
        }
    }

    /** Returns PCM of one utterance (with ~0.3 s pre-roll), or null when nobody spoke. */
    @SuppressLint("MissingPermission") // checked in listen() via hasMicPermission
    private suspend fun record(): ByteArray? = withContext(Dispatchers.IO) {
        val rate = AppConfig.RECORD_SAMPLE_RATE
        val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) throw IllegalStateException("AudioRecord unsupported")
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IllegalStateException("Microphone unavailable")
        }
        val frameMs = 20
        val frame = ShortArray(rate * frameMs / 1000)
        val vad = VoiceActivityDetector(frameMs, settings.current.silenceTimeoutMs, AppConfig.RECORD_START_TIMEOUT_MS, AppConfig.RECORD_MAX_SECONDS * 1000)
        val preRoll = ArrayDeque<ShortArray>()
        val out = ByteArrayOutputStream()
        try {
            recorder.startRecording()
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = recorder.read(frame, 0, frame.size)
                if (n < 0) throw IllegalStateException("Microphone read error $n")
                if (n == 0) continue
                val state = vad.accept(frame, n)
                _level.value = vad.lastLevel
                val copy = frame.copyOf(n)
                if (state == VoiceActivityDetector.State.SPEAKING || state == VoiceActivityDetector.State.DONE_SPEECH) {
                    while (preRoll.isNotEmpty()) writeShorts(out, preRoll.removeFirst())
                    writeShorts(out, copy)
                } else {
                    preRoll.addLast(copy)
                    if (preRoll.size > 15) preRoll.removeFirst()
                }
                if (state == VoiceActivityDetector.State.DONE_SPEECH) return@withContext out.toByteArray()
                if (state == VoiceActivityDetector.State.DONE_NO_SPEECH) return@withContext null
            }
            @Suppress("UNREACHABLE_CODE")
            null
        } finally {
            _level.value = 0f
            runCatching { recorder.stop() }
            recorder.release()
        }
    }

    private fun writeShorts(out: ByteArrayOutputStream, s: ShortArray) {
        val b = ByteArray(s.size * 2)
        for (i in s.indices) {
            val v = s[i].toInt()
            b[i * 2] = (v and 0xFF).toByte()
            b[i * 2 + 1] = ((v shr 8) and 0xFF).toByte()
        }
        out.write(b)
    }
}
