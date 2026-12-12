package com.sourcespool.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorTest {
    @Test
    fun acceptsValidHttpAndHttpsUrlsAndNormalizesSchemeCase() {
        val https = UrlValidator.validate("  HTTPS://Example.com/watch?v=abc123  ")
        assertTrue(https is UrlValidationResult.Valid)
        assertEquals("https://Example.com/watch?v=abc123", (https as UrlValidationResult.Valid).normalizedUrl)

        val loopback = UrlValidator.validate("http://127.0.0.1:8080/sample.mp4")
        assertTrue(loopback is UrlValidationResult.Valid)
        assertEquals("http://127.0.0.1:8080/sample.mp4", (loopback as UrlValidationResult.Valid).normalizedUrl)
    }

    @Test
    fun rejectsBlankUnsupportedSchemeAndOptionPrefix() {
        assertTrue(UrlValidator.validate("   ") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("--exec=touch") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("file:///etc/passwd") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("ftp://example.com/clip.mp4") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("javascript:alert(1)") is UrlValidationResult.Invalid)
    }

    @Test
    fun rejectsEmbeddedCredentialsWhitespaceAndMissingHost() {
        assertTrue(UrlValidator.validate("https://user:secret@example.com/video") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("https://example.com/with space") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("https://example.com/line\nbreak") is UrlValidationResult.Invalid)
        assertTrue(UrlValidator.validate("https:///missing-host") is UrlValidationResult.Invalid)
    }
}
