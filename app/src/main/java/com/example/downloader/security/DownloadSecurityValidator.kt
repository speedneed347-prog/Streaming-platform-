package com.example.downloader.security

import java.io.File
import java.io.FileInputStream
import java.net.InetAddress
import java.net.URI
import java.util.Locale

sealed class SecurityCheckResult {
    data class Allowed(val normalizedUrl: String, val isHttps: Boolean, val host: String) : SecurityCheckResult()
    data class Blocked(val reason: String) : SecurityCheckResult()
}

/**
 * Security validator for all Downloader URLs, redirects, filenames, MIME types, and file magic bytes.
 * Blocks SSRF targets (loopback, link-local, private RFC1918/ULA networks), HTTPS->HTTP downgrades,
 * path-traversal filenames, and executable/non-media payloads.
 */
class DownloadSecurityValidator(
    private val allowLoopbackForTests: Boolean = false
) {
    fun validateUrl(rawUrl: String): SecurityCheckResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return SecurityCheckResult.Blocked("URL cannot be empty.")
        }
        val lower = trimmed.lowercase(Locale.US)
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return SecurityCheckResult.Blocked("Only valid HTTP or HTTPS URLs are accepted.")
        }
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.US)
                ?: return SecurityCheckResult.Blocked("Missing URL scheme.")
            if (scheme != "http" && scheme != "https") {
                return SecurityCheckResult.Blocked("Unsupported URL scheme: $scheme")
            }
            if (!uri.userInfo.isNullOrEmpty()) {
                return SecurityCheckResult.Blocked("Embedded credentials in URLs are not allowed.")
            }
            val host = uri.host?.takeIf { it.isNotBlank() }
                ?: return SecurityCheckResult.Blocked("URL does not contain a valid hostname.")

            val hostBlockReason = checkHostSafety(host)
            if (hostBlockReason != null) {
                return SecurityCheckResult.Blocked(hostBlockReason)
            }
            SecurityCheckResult.Allowed(
                normalizedUrl = trimmed,
                isHttps = scheme == "https",
                host = host
            )
        } catch (e: Exception) {
            SecurityCheckResult.Blocked("Malformed URL: ${e.message ?: "invalid syntax"}")
        }
    }

    fun validateRedirect(previousUrl: String, redirectLocation: String): SecurityCheckResult {
        return try {
            val base = URI(previousUrl)
            val resolved = base.resolve(redirectLocation.trim()).toString()
            val prevHttps = base.scheme.equals("https", ignoreCase = true)
            val check = validateUrl(resolved)
            if (check is SecurityCheckResult.Blocked) return check
            val allowed = check as SecurityCheckResult.Allowed
            if (prevHttps && !allowed.isHttps) {
                return SecurityCheckResult.Blocked("Blocked insecure HTTPS-to-HTTP redirect.")
            }
            allowed
        } catch (e: Exception) {
            SecurityCheckResult.Blocked("Invalid redirect URL.")
        }
    }

    fun sanitizeFileName(rawName: String, fallbackExt: String = "mp4"): String {
        val baseOnly = rawName
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace("..", "_")
            .replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
            .trim()
            .trim('.')

        val safeExt = sanitizeExtension(
            baseOnly.substringAfterLast('.', missingDelimiterValue = fallbackExt)
        )
        val stem = if (baseOnly.contains('.')) {
            baseOnly.substringBeforeLast('.').trim()
        } else {
            baseOnly
        }.ifBlank { "loopcast_video" }.take(80)

        return "${stem}.${safeExt}"
    }

    fun isBlockedExecutableOrWebMime(mimeType: String?, urlOrFileName: String): String? {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        val lowerName = urlOrFileName.substringBefore('?').lowercase(Locale.US)

        if (BLOCKED_EXTENSIONS.any { lowerName.endsWith(it) }) {
            return "Blocked executable or archive file extension."
        }
        if (mime in BLOCKED_MIMES || mime.startsWith("text/html") || mime.startsWith("application/xhtml")) {
            return "Response is not a downloadable media file (${mime.ifEmpty { "blocked type" }})."
        }
        return null
    }

    fun validateDownloadedFileMagicBytes(file: File, expectedMime: String): String? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) {
            return "Downloaded file is missing or empty."
        }
        val header = ByteArray(64)
        val read = FileInputStream(file).use { it.read(header) }
        if (read < 4) {
            return "Downloaded file is too small to be valid media."
        }

        // Reject executables & archives unconditionally
        if (matchesPrefix(header, read, byteArrayOf(0x7F, 0x45, 0x4C, 0x46))) {
            return "Rejected ELF executable payload."
        }
        if (matchesPrefix(header, read, byteArrayOf(0x4D, 0x5A))) {
            return "Rejected PE/Windows executable payload."
        }
        if (matchesPrefix(header, read, byteArrayOf(0x64, 0x65, 0x78, 0x0A))) {
            return "Rejected Android DEX executable payload."
        }
        if (matchesPrefix(header, read, byteArrayOf(0x50, 0x4B, 0x03, 0x04))) {
            return "Rejected ZIP/APK archive payload."
        }
        if (matchesPrefix(header, read, byteArrayOf(0x23, 0x21))) {
            return "Rejected executable script payload."
        }

        // Reject HTML/XML error pages saved with video URLs
        val asciiHead = String(header, 0, read, Charsets.ISO_8859_1).trimStart().lowercase(Locale.US)
        if (asciiHead.startsWith("<!doctype html") || asciiHead.startsWith("<html") || asciiHead.startsWith("<?xml")) {
            return "Server returned an HTML/XML page instead of video data."
        }

        // Verify recognized video/container signatures
        val isIsoBmff = read >= 12 &&
            header[4] == 'f'.code.toByte() &&
            header[5] == 't'.code.toByte() &&
            header[6] == 'y'.code.toByte() &&
            header[7] == 'p'.code.toByte()
        val isEbml = matchesPrefix(header, read, byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()))
        val isRiff = matchesPrefix(header, read, byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()))
        val isFlv = matchesPrefix(header, read, byteArrayOf('F'.code.toByte(), 'L'.code.toByte(), 'V'.code.toByte()))
        val isOgg = matchesPrefix(header, read, byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte()))
        val isMpegTs = header[0] == 0x47.toByte()
        val isHls = asciiHead.startsWith("#extm3u")
        val isId3Mp3 = matchesPrefix(header, read, byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte()))
        val isMp3FrameSync = read >= 2 && (header[0].toInt() and 0xFF) == 0xFF && ((header[1].toInt() and 0xE0) == 0xE0)
        val isFlac = matchesPrefix(header, read, byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))

        val isKnownMedia = isIsoBmff || isEbml || isRiff || isFlv || isOgg || isMpegTs || isHls || isId3Mp3 || isMp3FrameSync || isFlac
        if (!isKnownMedia) {
            return "File content failed media signature verification (expected $expectedMime)."
        }
        return null
    }

    private fun checkHostSafety(host: String): String? {
        val normalized = host.lowercase(Locale.US).trim('[', ']')
        if (allowLoopbackForTests && (normalized == "127.0.0.1" || normalized == "localhost" || normalized == "::1")) {
            return null
        }
        if (normalized == "localhost" ||
            normalized.endsWith(".local") ||
            normalized.endsWith(".internal") ||
            normalized.endsWith(".localhost") ||
            normalized == "metadata.google.internal" ||
            normalized == "169.254.169.254"
        ) {
            return "Blocked local or internal network host ($host)."
        }

        return try {
            val addresses = InetAddress.getAllByName(normalized)
            for (addr in addresses) {
                if (isUnsafeAddress(addr)) {
                    return "Blocked private, loopback, or link-local IP address for host ($host)."
                }
            }
            null
        } catch (_: Exception) {
            // If DNS fails during offline syntax check, allow network layer to report unreachable host,
            // unless it's already an IP literal we can parse directly.
            null
        }
    }

    private fun isUnsafeAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val bytes = addr.address
        // IPv4 carrier-grade NAT 100.64.0.0/10
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 100 && (b1 in 64..127)) return true
            if (b0 == 0) return true
        }
        // IPv6 Unique Local Address fc00::/7
        if (bytes.size == 16) {
            val b0 = bytes[0].toInt() and 0xFE
            if (b0 == 0xFC) return true
        }
        return false
    }

    private fun sanitizeExtension(ext: String): String {
        val clean = ext.lowercase(Locale.US).replace(Regex("[^a-z0-9]"), "")
        return if (clean in ALLOWED_MEDIA_EXTENSIONS) clean else "mp4"
    }

    private fun matchesPrefix(buf: ByteArray, length: Int, prefix: ByteArray): Boolean {
        if (length < prefix.size) return false
        for (i in prefix.indices) {
            if (buf[i] != prefix[i]) return false
        }
        return true
    }

    companion object {
        private val ALLOWED_MEDIA_EXTENSIONS = setOf(
            "mp4", "m4v", "webm", "mkv", "mov", "ts", "ogv", "avi",
            "mp3", "m4a", "wav", "flac", "opus", "ogg", "aac"
        )
        private val BLOCKED_EXTENSIONS = listOf(
            ".apk", ".dex", ".so", ".exe", ".msi", ".bat", ".cmd", ".sh", ".elf", ".jar", ".dmg", ".bin", ".php", ".html", ".htm", ".js"
        )
        private val BLOCKED_MIMES = setOf(
            "application/vnd.android.package-archive",
            "application/x-executable",
            "application/x-msdownload",
            "application/x-sh",
            "application/x-dosexec",
            "application/java-archive",
            "application/javascript",
            "text/javascript",
            "text/plain",
            "application/json"
        )
    }
}
