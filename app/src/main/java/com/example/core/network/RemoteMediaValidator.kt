package com.example.core.network

import com.example.core.common.UrlValidationResult
import com.example.core.common.UrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

sealed class RemoteMediaCheckResult {
    data class AccessibleVideo(
        val finalUrl: String,
        val contentType: String,
        val contentLengthBytes: Long
    ) : RemoteMediaCheckResult()

    data class Rejected(val reason: String) : RemoteMediaCheckResult()
}

class RemoteMediaValidator {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false) // Prevent HTTPS -> HTTP downgrade redirects
        .build()

    suspend fun validateRemoteVideoUrl(rawUrl: String): RemoteMediaCheckResult = withContext(Dispatchers.IO) {
        val syntax = UrlValidator.validateMediaHttpUrl(rawUrl)
        if (syntax is UrlValidationResult.Invalid) {
            return@withContext RemoteMediaCheckResult.Rejected(syntax.reason)
        }
        val normalizedUrl = (syntax as UrlValidationResult.Valid).normalizedUrl

        try {
            val headRequest = Request.Builder()
                .url(normalizedUrl)
                .head()
                .build()

            client.newCall(headRequest).execute().use { response ->
                if (response.isSuccessful) {
                    return@withContext evaluateResponse(
                        finalUrl = response.request.url.toString(),
                        contentType = response.header("Content-Type").orEmpty(),
                        contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
                    )
                }
                // Some CDNs reject HEAD (405/403); fall back to 1-byte Range GET
                if (response.code == 405 || response.code == 403 || response.code == 501) {
                    return@withContext probeWithRangeGet(normalizedUrl)
                }
                return@withContext RemoteMediaCheckResult.Rejected(
                    "Remote server returned HTTP ${response.code} ${response.message}."
                )
            }
        } catch (e: Exception) {
            RemoteMediaCheckResult.Rejected("Unable to reach media URL: ${e.message ?: "network error"}")
        }
    }

    private fun probeWithRangeGet(url: String): RemoteMediaCheckResult {
        val rangeReq = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-1023")
            .build()
        return client.newCall(rangeReq).execute().use { response ->
            if (!response.isSuccessful && response.code != 206) {
                RemoteMediaCheckResult.Rejected("Remote server returned HTTP ${response.code}.")
            } else {
                val contentRange = response.header("Content-Range")
                val totalLength = contentRange?.substringAfterLast('/')?.toLongOrNull()
                    ?: response.header("Content-Length")?.toLongOrNull()
                    ?: -1L
                evaluateResponse(
                    finalUrl = response.request.url.toString(),
                    contentType = response.header("Content-Type").orEmpty(),
                    contentLength = totalLength
                )
            }
        }
    }

    internal fun evaluateResponse(
        finalUrl: String,
        contentType: String,
        contentLength: Long
    ): RemoteMediaCheckResult {
        val mime = contentType.substringBefore(';').trim().lowercase()
        if (mime.startsWith("text/html") || mime.startsWith("application/xhtml") || mime.startsWith("text/plain")) {
            return RemoteMediaCheckResult.Rejected(
                "URL points to a webpage ($mime), not a direct video file."
            )
        }
        val lowerUrl = finalUrl.lowercase().substringBefore('?')
        val hasVideoExtension = VIDEO_EXTENSIONS.any { lowerUrl.endsWith(it) }
        val isSupportedMime = mime.startsWith("video/") ||
            mime == "application/mp4" ||
            mime == "application/vnd.apple.mpegurl" ||
            mime == "application/x-mpegurl" ||
            mime == "application/dash+xml" ||
            (mime == "application/octet-stream" && hasVideoExtension)

        if (!isSupportedMime && !(mime.isEmpty() && hasVideoExtension)) {
            return RemoteMediaCheckResult.Rejected(
                "Unsupported content type '${mime.ifEmpty { "unknown" }}'. Provide a direct MP4, MKV, WebM, MOV, or HLS stream URL."
            )
        }
        return RemoteMediaCheckResult.AccessibleVideo(
            finalUrl = finalUrl,
            contentType = mime.ifEmpty { "video/mp4" },
            contentLengthBytes = contentLength.coerceAtLeast(0L)
        )
    }

    companion object {
        private val VIDEO_EXTENSIONS = listOf(".mp4", ".m4v", ".mov", ".mkv", ".webm", ".ts", ".m3u8")
    }
}
