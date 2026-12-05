package com.vislupus.omnichat.net

import java.net.URI

/**
 * Validates user-entered base URLs for OpenAI-compatible servers.
 * HTTPS is required everywhere except for private / local-network hosts
 * (self-hosted Ollama or LM Studio), where plain HTTP is allowed.
 */
object EndpointPolicy {

    sealed interface Result {
        data class Ok(val normalized: String) : Result
        data class Invalid(val reason: Reason) : Result
    }

    enum class Reason { EMPTY, MALFORMED, SCHEME, CLEARTEXT_PUBLIC_HOST }

    fun validate(input: String): Result {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return Result.Invalid(Reason.EMPTY)
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return Result.Invalid(Reason.MALFORMED)
        }
        val scheme = uri.scheme?.lowercase() ?: return Result.Invalid(Reason.MALFORMED)
        val host = uri.host ?: return Result.Invalid(Reason.MALFORMED)
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) return Result.Invalid(Reason.MALFORMED)
        return when (scheme) {
            "https" -> Result.Ok(trimmed)
            "http" -> if (isPrivateHost(host)) Result.Ok(trimmed) else Result.Invalid(Reason.CLEARTEXT_PUBLIC_HOST)
            else -> Result.Invalid(Reason.SCHEME)
        }
    }

    /** True for loopback, RFC 1918, link-local, CGNAT, emulator host and *.local / *.lan names. */
    fun isPrivateHost(rawHost: String): Boolean {
        val host = rawHost.lowercase().trim('[', ']')
        if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".home.arpa")) return true
        if (host == "::1" || host.startsWith("fe80:") || host.startsWith("fd") || host.startsWith("fc")) {
            return host.contains(':')
        }
        val octets = host.split('.')
        if (octets.size != 4) return false
        val n = octets.map { it.toIntOrNull() ?: return false }
        if (n.any { it !in 0..255 }) return false
        return when {
            n[0] == 10 -> true
            n[0] == 127 -> true
            n[0] == 192 && n[1] == 168 -> true
            n[0] == 172 && n[1] in 16..31 -> true
            n[0] == 169 && n[1] == 254 -> true
            n[0] == 100 && n[1] in 64..127 -> true
            else -> false
        }
    }

    /** Defense in depth: every request URL is checked again right before connecting. */
    fun isAllowedRequestUrl(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            return false
        }
        val host = uri.host ?: return false
        return when (uri.scheme?.lowercase()) {
            "https" -> true
            "http" -> isPrivateHost(host)
            else -> false
        }
    }
}
