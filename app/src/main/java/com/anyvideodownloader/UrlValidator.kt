package com.anyvideodownloader

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

object UrlValidator {

    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""")

    private val DIRECT_MEDIA_EXTENSIONS = setOf(
        "mp4", "m4v", "webm", "mkv", "mov", "mp3", "m4a", "aac", "ogg", "wav", "flac"
    )

    /**
     * Extracts the first valid HTTP/HTTPS URL from user-supplied text (e.g., clipboard or share sheet).
     * Rejects non-HTTP(S) schemes, flag-like inputs starting with '-', and localhost/private IPs.
     */
    fun extractAndValidateUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null

        val candidate = URL_REGEX.find(rawText)?.value?.trim()
            ?.trimEnd('.', ',', ';', '!', ')', ']')
            ?: return null

        if (candidate.startsWith("-")) return null

        val parsed = candidate.toHttpUrlOrNull() ?: return null
        if (parsed.scheme != "http" && parsed.scheme != "https") return null
        if (parsed.host.isBlank()) return null
        if (isDisallowedHost(parsed.host)) return null

        return parsed.toString()
    }

    /**
     * Returns true only when the URL path clearly ends with a direct media file extension.
     */
    fun isDirectMediaUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val lastSegment = parsed.pathSegments.lastOrNull()?.lowercase() ?: return false
        val ext = lastSegment.substringAfterLast('.', missingDelimiterValue = "")
        return ext in DIRECT_MEDIA_EXTENSIONS
    }

    /**
     * Produces a filesystem-safe filename stem without path separators or traversal segments.
     */
    fun sanitizeFilename(rawName: String, fallback: String = "Media"): String {
        val cleaned = rawName
            .replace("..", "_")
            .replace(Regex("[^a-zA-Z0-9._ -]"), "_")
            .trim()
            .trim('.')
            .take(80)
        return if (cleaned.length >= 2) cleaned else fallback
    }

    fun extractTitleFromUrl(url: String): String {
        val parsed = url.toHttpUrlOrNull()
        val lastSegment = parsed?.pathSegments
            ?.lastOrNull { it.isNotBlank() }
            ?.substringBeforeLast('.')
            ?: ""
        val sanitized = sanitizeFilename(lastSegment, fallback = "")
        return if (sanitized.length in 3..50 && !sanitized.equals("watch", ignoreCase = true)) {
            sanitized
        } else {
            "Media_${System.currentTimeMillis() % 10000}"
        }
    }

    private fun isDisallowedHost(host: String): Boolean {
        val lower = host.lowercase()
        if (lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local")) {
            return true
        }
        // Only block literal private/loopback IP literals synchronously (avoid blocking DNS on UI thread).
        val isIpLiteral = lower.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' } &&
            (lower.contains('.') || lower.contains(':'))
        if (isIpLiteral) {
            return try {
                val addr = InetAddress.getByName(lower)
                addr.isAnyLocalAddress ||
                    addr.isLoopbackAddress ||
                    addr.isLinkLocalAddress ||
                    addr.isSiteLocalAddress ||
                    addr.isMulticastAddress
            } catch (_: Exception) {
                false
            }
        }
        return false
    }
}
