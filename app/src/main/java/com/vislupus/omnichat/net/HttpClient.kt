package com.vislupus.omnichat.net

import com.vislupus.omnichat.config.AppConfig
import com.vislupus.omnichat.llm.ErrorKind
import com.vislupus.omnichat.llm.LlmException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.util.UUID
import javax.net.ssl.SSLException

class HttpResponse(val status: Int, val body: ByteArray, val contentType: String?) {
    fun text(): String = String(body, StandardCharsets.UTF_8)
    fun json(): JSONObject = JSONObject(text())
}

sealed interface MultipartPart {
    data class Field(val name: String, val value: String) : MultipartPart
    data class FilePart(val name: String, val fileName: String, val mimeType: String, val file: File) : MultipartPart
    data class BytesPart(val name: String, val fileName: String, val mimeType: String, val bytes: ByteArray) : MultipartPart
}

/**
 * Minimal HTTPS client on top of the platform HttpURLConnection (no extra dependency).
 * - All calls run on [Dispatchers.IO].
 * - Coroutine cancellation disconnects the socket, which unblocks pending reads.
 * - Non-2xx responses become [LlmException] with the provider's own error message.
 * - Request bodies and headers are never logged (they contain API keys and private content).
 */
class HttpClient {

    suspend fun get(url: String, headers: Map<String, String>): HttpResponse = withContext(Dispatchers.IO) {
        execute(url, "GET", headers, null, AppConfig.REQUEST_READ_TIMEOUT_MS) { }
    }

    suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse =
        withContext(Dispatchers.IO) {
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            execute(url, "POST", headers + ("Content-Type" to "application/json; charset=utf-8"), bytes.size.toLong(), AppConfig.REQUEST_READ_TIMEOUT_MS) {
                it.write(bytes)
            }
        }

    suspend fun postMultipart(url: String, headers: Map<String, String>, parts: List<MultipartPart>): HttpResponse =
        withContext(Dispatchers.IO) {
            val boundary = "----OmniChat" + UUID.randomUUID().toString().replace("-", "")
            val payload = buildMultipart(boundary, parts)
            execute(url, "POST", headers + ("Content-Type" to "multipart/form-data; boundary=$boundary"), payload.size.toLong(), AppConfig.REQUEST_READ_TIMEOUT_MS) {
                it.write(payload)
            }
        }

    /** POSTs JSON and streams the Server-Sent Events of the response. */
    fun streamSse(url: String, headers: Map<String, String>, body: String): Flow<SseEvent> = flow {
        checkUrl(url)
        val conn = open(url, "POST", headers + mapOf("Content-Type" to "application/json; charset=utf-8", "Accept" to "text/event-stream"), AppConfig.STREAM_READ_TIMEOUT_MS)
        val handle = currentCoroutineContext().job.invokeOnCompletion { runCatching { conn.disconnect() } }
        try {
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            mapIo { conn.outputStream.use { it.write(bytes) } }
            val status = mapIo { conn.responseCode }
            if (status !in 200..299) throw errorFor(status, readLimited(conn.errorStream, AppConfig.MAX_ERROR_BODY_BYTES))
            val parser = SseParser()
            val reader = BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8))
            reader.use {
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = mapIo { it.readLine() } ?: break
                    parser.feed(line)?.let { ev -> emit(ev) }
                }
                parser.finish()?.let { ev -> emit(ev) }
            }
        } finally {
            handle.dispose()
            runCatching { conn.disconnect() }
        }
    }.flowOn(Dispatchers.IO)

    // ------------------------------------------------------------------------------------

    private fun execute(
        url: String,
        method: String,
        headers: Map<String, String>,
        contentLength: Long?,
        readTimeoutMs: Int,
        writeBody: (OutputStream) -> Unit,
    ): HttpResponse {
        checkUrl(url)
        val conn = open(url, method, headers, readTimeoutMs)
        try {
            if (contentLength != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(contentLength)
                mapIo { conn.outputStream.use(writeBody) }
            }
            val status = mapIo { conn.responseCode }
            if (status !in 200..299) throw errorFor(status, readLimited(conn.errorStream, AppConfig.MAX_ERROR_BODY_BYTES))
            val body = mapIo { readLimited(conn.inputStream, AppConfig.MAX_JSON_RESPONSE_BYTES) }
            return HttpResponse(status, body, conn.contentType)
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun checkUrl(url: String) {
        if (!EndpointPolicy.isAllowedRequestUrl(url)) {
            throw LlmException(ErrorKind.BLOCKED_ENDPOINT, "Blocked insecure endpoint")
        }
    }

    private fun open(url: String, method: String, headers: Map<String, String>, readTimeoutMs: Int): HttpURLConnection {
        val conn = mapIo { java.net.URI(url).toURL().openConnection() as HttpURLConnection }
        conn.requestMethod = method
        conn.connectTimeout = AppConfig.CONNECT_TIMEOUT_MS
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.setRequestProperty("User-Agent", "OmniChat-Android")
        for ((k, v) in headers) conn.setRequestProperty(k, v)
        return conn
    }

    private inline fun <T> mapIo(block: () -> T): T = try {
        block()
    } catch (e: LlmException) {
        throw e
    } catch (e: UnknownHostException) {
        throw LlmException(ErrorKind.NETWORK, "No connection (${e.message ?: "unknown host"})", cause = e)
    } catch (e: SocketTimeoutException) {
        throw LlmException(ErrorKind.NETWORK, "The server did not respond in time", cause = e)
    } catch (e: SSLException) {
        throw LlmException(ErrorKind.NETWORK, "Secure connection failed (${e.message})", cause = e)
    } catch (e: IOException) {
        throw LlmException(ErrorKind.NETWORK, e.message ?: "Network error", cause = e)
    }

    private fun buildMultipart(boundary: String, parts: List<MultipartPart>): ByteArray {
        val out = ByteArrayOutputStream()
        fun w(s: String) = out.write(s.toByteArray(StandardCharsets.UTF_8))
        for (p in parts) {
            w("--$boundary\r\n")
            when (p) {
                is MultipartPart.Field -> {
                    w("Content-Disposition: form-data; name=\"${p.name}\"\r\n\r\n")
                    w(p.value)
                }
                is MultipartPart.FilePart -> {
                    w("Content-Disposition: form-data; name=\"${p.name}\"; filename=\"${sanitize(p.fileName)}\"\r\n")
                    w("Content-Type: ${p.mimeType}\r\n\r\n")
                    p.file.inputStream().use { it.copyTo(out) }
                }
                is MultipartPart.BytesPart -> {
                    w("Content-Disposition: form-data; name=\"${p.name}\"; filename=\"${sanitize(p.fileName)}\"\r\n")
                    w("Content-Type: ${p.mimeType}\r\n\r\n")
                    out.write(p.bytes)
                }
            }
            w("\r\n")
        }
        w("--$boundary--\r\n")
        return out.toByteArray()
    }

    private fun sanitize(name: String) = name.replace(Regex("[\"\\r\\n]"), "_")

    companion object {
        fun readLimited(stream: InputStream?, limit: Int): ByteArray {
            if (stream == null) return ByteArray(0)
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw LlmException(ErrorKind.SERVER, "Response too large")
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        }

        /** Extracts a human-readable message from OpenAI / Anthropic / Gemini style error bodies. */
        fun extractErrorMessage(body: String): String? {
            val trimmed = body.trim()
            if (trimmed.isEmpty()) return null
            return try {
                val obj: JSONObject = when {
                    trimmed.startsWith("[") -> JSONArray(trimmed).optJSONObject(0) ?: return null
                    trimmed.startsWith("{") -> JSONObject(trimmed)
                    else -> return trimmed.take(300)
                }
                val err = obj.opt("error")
                when {
                    err is JSONObject -> err.optString("message").ifBlank { null }
                        ?: err.optString("type").ifBlank { null }
                    err is String && err.isNotBlank() -> err
                    else -> obj.optString("message").ifBlank { null } ?: obj.optString("detail").ifBlank { null }
                }
            } catch (_: Exception) {
                trimmed.take(300)
            }
        }

        fun errorFor(status: Int, body: ByteArray): LlmException {
            val message = extractErrorMessage(String(body, StandardCharsets.UTF_8)) ?: "HTTP $status"
            val kind = when (status) {
                401, 403 -> ErrorKind.AUTH
                404 -> ErrorKind.NOT_FOUND
                408, 425, 429 -> ErrorKind.RATE_LIMIT
                400, 409, 413, 415, 422 -> ErrorKind.BAD_REQUEST
                in 500..599 -> ErrorKind.SERVER
                else -> ErrorKind.UNKNOWN
            }
            return LlmException(kind, message, status)
        }
    }
}
