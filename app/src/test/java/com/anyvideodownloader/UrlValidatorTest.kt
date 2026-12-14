package com.anyvideodownloader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorTest {

    @Test
    fun acceptsStandardVideoLinksAndPreservesQueryParams() {
        val ytShort = "https://youtu.be/dQw4w9WgXcQ?si=abcdef123"
        assertEquals(ytShort, UrlValidator.extractAndValidateUrl(ytShort))

        val sharedText = "Check out this video https://www.youtube.com/shorts/abc123XYZ! Amazing"
        assertEquals(
            "https://www.youtube.com/shorts/abc123XYZ",
            UrlValidator.extractAndValidateUrl(sharedText)
        )
    }

    @Test
    fun rejectsCliFlagInjectionAndNonHttpSchemes() {
        assertNull(UrlValidator.extractAndValidateUrl("--exec 'rm -rf /'"))
        assertNull(UrlValidator.extractAndValidateUrl("-o /tmp/evil"))
        assertNull(UrlValidator.extractAndValidateUrl("file:///etc/passwd"))
        assertNull(UrlValidator.extractAndValidateUrl("javascript:alert(1)"))
        assertNull(UrlValidator.extractAndValidateUrl("ftp://example.com/video.mp4"))
        assertNull(UrlValidator.extractAndValidateUrl("   "))
    }

    @Test
    fun rejectsLoopbackAndPrivateHosts() {
        assertNull(UrlValidator.extractAndValidateUrl("http://localhost:8080/video.mp4"))
        assertNull(UrlValidator.extractAndValidateUrl("http://127.0.0.1/secret"))
        assertNull(UrlValidator.extractAndValidateUrl("http://192.168.1.1/admin"))
        assertNull(UrlValidator.extractAndValidateUrl("http://10.0.0.5/internal"))
    }

    @Test
    fun detectsDirectMediaUrlsAccurately() {
        assertTrue(UrlValidator.isDirectMediaUrl("https://cdn.example.com/clips/demo.mp4?token=123"))
        assertTrue(UrlValidator.isDirectMediaUrl("https://cdn.example.com/audio/track.MP3"))
        assertFalse(UrlValidator.isDirectMediaUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(UrlValidator.isDirectMediaUrl("https://example.com/page.html?ref=file.mp4"))
    }

    @Test
    fun sanitizesPathTraversalInFilenames() {
        val sanitized = UrlValidator.sanitizeFilename("../../etc/passwd:video*name?.mp4")
        assertFalse(sanitized.contains(".."))
        assertFalse(sanitized.contains("/"))
        assertFalse(sanitized.contains("\\"))
        assertFalse(sanitized.contains(":"))
        assertFalse(sanitized.contains("*"))
        assertFalse(sanitized.contains("?"))
    }
}
