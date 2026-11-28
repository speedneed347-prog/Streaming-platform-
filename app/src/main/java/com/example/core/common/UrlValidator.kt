package com.example.core.common

import java.net.InetAddress
import java.net.URI

sealed class UrlValidationResult {
    data class Valid(val normalizedUrl: String, val isTls: Boolean, val host: String, val port: Int) : UrlValidationResult()
    data class Invalid(val reason: String) : UrlValidationResult()
}

object UrlValidator {

    fun validateRtmpUrl(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Server URL cannot be empty.")
        }
        val lower = trimmed.lowercase()
        if (!lower.startsWith("rtmp://") && !lower.startsWith("rtmps://")) {
            return UrlValidationResult.Invalid("Server URL must start with rtmp:// or rtmps://")
        }
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
                ?: return UrlValidationResult.Invalid("Missing URL scheme.")
            val host = uri.host?.takeIf { it.isNotBlank() }
                ?: return UrlValidationResult.Invalid("Invalid server hostname.")
            if (uri.userInfo != null) {
                return UrlValidationResult.Invalid("Embedded credentials in URL are not allowed.")
            }
            val isTls = scheme == "rtmps"
            val port = if (uri.port > 0) uri.port else if (isTls) 443 else 1935
            val path = uri.rawPath.orEmpty()
            if (path.isBlank() || path == "/") {
                return UrlValidationResult.Invalid("RTMP application path (e.g. /live2 or /rtmp/) is required.")
            }
            val normalized = trimmed.trimEnd('/')
            UrlValidationResult.Valid(
                normalizedUrl = normalized,
                isTls = isTls,
                host = host,
                port = port
            )
        } catch (e: Exception) {
            UrlValidationResult.Invalid("Malformed RTMP URL: ${e.message ?: "invalid syntax"}")
        }
    }

    fun validateMediaHttpUrl(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Media URL cannot be empty.")
        }
        val lower = trimmed.lowercase()
        if (!lower.startsWith("https://") && !lower.startsWith("http://")) {
            return UrlValidationResult.Invalid("Media URL must start with https:// or http://")
        }
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase()
                ?: return UrlValidationResult.Invalid("Missing URL scheme.")
            val host = uri.host?.takeIf { it.isNotBlank() }
                ?: return UrlValidationResult.Invalid("Invalid hostname.")
            if (isBlockedHostLiteral(host)) {
                return UrlValidationResult.Invalid("Local or link-local metadata hosts are not allowed for remote URLs.")
            }
            val isTls = scheme == "https"
            val port = if (uri.port > 0) uri.port else if (isTls) 443 else 80
            UrlValidationResult.Valid(
                normalizedUrl = trimmed,
                isTls = isTls,
                host = host,
                port = port
            )
        } catch (e: Exception) {
            UrlValidationResult.Invalid("Malformed media URL: ${e.message ?: "invalid syntax"}")
        }
    }

    private fun isBlockedHostLiteral(host: String): Boolean {
        val normalized = host.lowercase().trim('[', ']')
        if (normalized == "localhost" || normalized == "169.254.169.254" || normalized.endsWith(".local")) {
            return true
        }
        val isIpLiteral = normalized.all { it.isDigit() || it == '.' } || normalized.contains(':')
        if (!isIpLiteral) return false
        return try {
            val addr = InetAddress.getByName(normalized)
            addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress
        } catch (_: Exception) {
            false
        }
    }
}
