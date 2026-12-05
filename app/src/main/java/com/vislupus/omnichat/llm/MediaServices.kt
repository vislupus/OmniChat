package com.vislupus.omnichat.llm

import com.vislupus.omnichat.net.HttpClient
import com.vislupus.omnichat.net.MultipartPart
import com.vislupus.omnichat.net.str
import java.io.File
import java.util.Base64

/** Decoded speech audio: 16-bit little-endian mono PCM at [sampleRate]. */
class PcmAudio(val sampleRate: Int, val pcm: ByteArray)

object WavCodec {
    /** Parses a RIFF/WAVE container (PCM 16-bit) into raw PCM. Returns null if not a WAV file. */
    fun parse(bytes: ByteArray): PcmAudio? {
        if (bytes.size < 44) return null
        if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF" || String(bytes, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        var pos = 12
        var sampleRate = 24_000
        var channels = 1
        var bits = 16
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val size = le32(bytes, pos + 4)
            val body = pos + 8
            if (id == "fmt " && body + 16 <= bytes.size) {
                channels = le16(bytes, body + 2)
                sampleRate = le32(bytes, body + 4)
                bits = le16(bytes, body + 14)
            } else if (id == "data") {
                val end = if (size <= 0 || body + size > bytes.size) bytes.size else body + size
                if (bits != 16) return null
                val pcm = bytes.copyOfRange(body, end)
                return PcmAudio(sampleRate, if (channels == 2) downmix(pcm) else pcm)
            }
            pos = body + size + (size and 1)
            if (size < 0) return null
        }
        return null
    }

    /** Builds a 16-bit mono WAV header + data. */
    fun encode(pcm: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArray(44 + pcm.size)
        fun ascii(at: Int, s: String) = s.toByteArray(Charsets.US_ASCII).copyInto(out, at)
        ascii(0, "RIFF"); put32(out, 4, 36 + pcm.size); ascii(8, "WAVE")
        ascii(12, "fmt "); put32(out, 16, 16); put16(out, 20, 1); put16(out, 22, 1)
        put32(out, 24, sampleRate); put32(out, 28, sampleRate * 2); put16(out, 32, 2); put16(out, 34, 16)
        ascii(36, "data"); put32(out, 40, pcm.size)
        pcm.copyInto(out, 44)
        return out
    }

    private fun downmix(stereo: ByteArray): ByteArray {
        val frames = stereo.size / 4
        val out = ByteArray(frames * 2)
        for (i in 0 until frames) {
            val l = (stereo[i * 4].toInt() and 0xFF) or (stereo[i * 4 + 1].toInt() shl 8)
            val r = (stereo[i * 4 + 2].toInt() and 0xFF) or (stereo[i * 4 + 3].toInt() shl 8)
            val m = ((l.toShort() + r.toShort()) / 2)
            out[i * 2] = (m and 0xFF).toByte()
            out[i * 2 + 1] = ((m shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun le16(b: ByteArray, i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun le32(b: ByteArray, i: Int) = le16(b, i) or (le16(b, i + 2) shl 16)
    private fun put16(b: ByteArray, i: Int, v: Int) { b[i] = (v and 0xFF).toByte(); b[i + 1] = ((v shr 8) and 0xFF).toByte() }
    private fun put32(b: ByteArray, i: Int, v: Int) { put16(b, i, v and 0xFFFF); put16(b, i + 2, (v ushr 16) and 0xFFFF) }

    /** Sample rate from a mime type like "audio/L16;codec=pcm;rate=24000". */
    fun rateFromMime(mime: String?): Int? =
        mime?.split(';')?.map { it.trim() }?.firstOrNull { it.startsWith("rate=") }?.removePrefix("rate=")?.toIntOrNull()
}

/** Cloud speech-to-text and text-to-speech over the providers' HTTP APIs. */
class CloudSpeechService(private val http: HttpClient) {

    suspend fun transcribeOpenAi(config: ProviderConfig, model: String, wav: File): String {
        val parts = listOf(
            MultipartPart.FilePart("file", "speech.wav", "audio/wav", wav),
            MultipartPart.Field("model", model),
            MultipartPart.Field("response_format", "json"),
        )
        val json = http.postMultipart("${config.baseUrl}/audio/transcriptions", mapOf("Authorization" to "Bearer ${config.requireKey()}"), parts).json()
        return json.str("text")?.trim().orEmpty()
    }

    suspend fun transcribeGemini(config: ProviderConfig, model: String, wav: File): String {
        val b64 = Base64.getEncoder().encodeToString(wav.readBytes())
        val body = GeminiCodec.buildTranscribeRequest(b64, "audio/wav").toString()
        val url = "${config.baseUrl}/${GeminiCodec.modelPath(model)}:generateContent"
        val json = http.postJson(url, mapOf("x-goog-api-key" to config.requireKey()), body).json()
        return GeminiCodec.parseText(json)
    }

    suspend fun speakOpenAi(config: ProviderConfig, model: String, voice: String, text: String, instructions: String?): PcmAudio {
        val body = OpenAiCodec.buildSpeechRequest(model, voice, text, instructions).toString()
        val resp = http.postJson("${config.baseUrl}/audio/speech", mapOf("Authorization" to "Bearer ${config.requireKey()}"), body)
        return WavCodec.parse(resp.body) ?: PcmAudio(24_000, resp.body)
    }

    suspend fun speakGemini(config: ProviderConfig, model: String, voice: String, text: String): PcmAudio {
        val headers = mapOf("x-goog-api-key" to config.requireKey())
        val json = try {
            http.postJson("${config.baseUrl}/interactions", headers, GeminiCodec.buildTtsInteraction(model, text, voice).toString()).json()
        } catch (first: LlmException) {
            if (first.kind != ErrorKind.NOT_FOUND && first.kind != ErrorKind.BAD_REQUEST) throw first
            try {
                val url = "${config.baseUrl}/${GeminiCodec.modelPath(model)}:generateContent"
                http.postJson(url, headers, GeminiCodec.buildTtsGenerateContent(text, voice).toString()).json()
            } catch (_: LlmException) {
                throw first
            }
        }
        val media = GeminiCodec.findMedia(json, "audio").firstOrNull()
            ?: throw LlmException(ErrorKind.SERVER, GeminiCodec.findText(json).ifBlank { "No audio in the response" })
        val bytes = Base64.getDecoder().decode(media.base64)
        return WavCodec.parse(bytes) ?: PcmAudio(WavCodec.rateFromMime(media.mimeType) ?: 24_000, bytes)
    }
}

data class GeneratedImageData(val mimeType: String, val bytes: ByteArray, val note: String?)

/** Image generation and editing (OpenAI Images API, Gemini image models). */
class ImageGenerationService(private val http: HttpClient) {

    suspend fun generateOpenAi(config: ProviderConfig, model: String, prompt: String, size: String?, reference: File?, referenceMime: String?): List<GeneratedImageData> {
        val headers = mapOf("Authorization" to "Bearer ${config.requireKey()}")
        val json = if (reference == null) {
            http.postJson("${config.baseUrl}/images/generations", headers, OpenAiCodec.buildImageRequest(model, prompt, size).toString()).json()
        } else {
            val parts = mutableListOf<MultipartPart>(
                MultipartPart.Field("model", model),
                MultipartPart.Field("prompt", prompt),
                MultipartPart.FilePart("image[]", reference.name, referenceMime ?: "image/png", reference),
            )
            if (!size.isNullOrBlank() && size != "auto") parts += MultipartPart.Field("size", size)
            http.postMultipart("${config.baseUrl}/images/edits", headers, parts).json()
        }
        val images = OpenAiCodec.parseImageResponse(json)
        if (images.isEmpty()) throw LlmException(ErrorKind.SERVER, "No image in the response")
        return images.map { GeneratedImageData(sniffImageMime(Base64.getDecoder().decode(it)), Base64.getDecoder().decode(it), null) }
    }

    suspend fun generateGemini(config: ProviderConfig, model: String, prompt: String, aspectRatio: String?, reference: File?, referenceMime: String?): List<GeneratedImageData> {
        val headers = mapOf("x-goog-api-key" to config.requireKey())
        val refB64 = reference?.let { Base64.getEncoder().encodeToString(it.readBytes()) }
        val json = try {
            http.postJson("${config.baseUrl}/interactions", headers, GeminiCodec.buildImageInteraction(model, prompt, refB64, referenceMime, aspectRatio).toString()).json()
        } catch (first: LlmException) {
            if (first.kind != ErrorKind.NOT_FOUND && first.kind != ErrorKind.BAD_REQUEST) throw first
            try {
                val url = "${config.baseUrl}/${GeminiCodec.modelPath(model)}:generateContent"
                http.postJson(url, headers, GeminiCodec.buildImageGenerateContent(prompt, refB64, referenceMime, aspectRatio).toString()).json()
            } catch (_: LlmException) {
                throw first
            }
        }
        val note = GeminiCodec.findText(json).ifBlank { null }
        val media = GeminiCodec.findMedia(json, "image")
        if (media.isEmpty()) throw LlmException(ErrorKind.SERVER, note ?: "No image in the response")
        return media.map {
            val bytes = Base64.getDecoder().decode(it.base64)
            GeneratedImageData(it.mimeType ?: sniffImageMime(bytes), bytes, note)
        }
    }

    companion object {
        fun sniffImageMime(b: ByteArray): String = when {
            b.size > 3 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
            b.size > 2 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
            b.size > 11 && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
            else -> "image/png"
        }
    }
}
