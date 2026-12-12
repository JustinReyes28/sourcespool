package com.sourcespool.android.engine

import java.net.URI
import java.net.URISyntaxException

sealed interface UrlValidationResult {
    data class Valid(val normalizedUrl: String) : UrlValidationResult
    data class Invalid(val reason: String) : UrlValidationResult
}

object UrlValidator {
    fun validate(raw: String): UrlValidationResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Enter a public HTTP or HTTPS media URL.")
        }
        if (trimmed.startsWith("-")) {
            return UrlValidationResult.Invalid("URL cannot start with '-'.")
        }
        for (ch in trimmed) {
            if (ch.isWhitespace() || ch.code < 0x20 || ch.code == 0x7f) {
                return UrlValidationResult.Invalid("URL cannot contain whitespace or control characters.")
            }
        }

        val uri = try {
            URI(trimmed)
        } catch (e: URISyntaxException) {
            return UrlValidationResult.Invalid("Invalid URL syntax: ${e.reason ?: e.message.orEmpty()}")
        }

        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            return UrlValidationResult.Invalid("Only http:// and https:// URLs are supported.")
        }
        if (uri.rawUserInfo != null) {
            return UrlValidationResult.Invalid("URLs with embedded credentials (user:pass@) are rejected.")
        }
        val host = uri.host
        if (host.isNullOrBlank()) {
            return UrlValidationResult.Invalid("URL must include a valid host name.")
        }
        if (uri.port < -1 || uri.port == 0 || uri.port > 65535) {
            return UrlValidationResult.Invalid("URL contains an invalid port.")
        }

        val schemePrefixEnd = trimmed.indexOf("://")
        val normalized = if (schemePrefixEnd > 0) {
            scheme + trimmed.substring(schemePrefixEnd)
        } else {
            trimmed
        }
        return UrlValidationResult.Valid(normalized)
    }
}
