package com.example.downloader.engine

import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.security.SecurityCheckResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed class DownloadTransferOutcome {
    data class Success(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val finalUrl: String,
        val mimeType: String,
        val supportsRangeResume: Boolean,
        val rangeResumeNotice: String? = null,
        val eTag: String? = null
    ) : DownloadTransferOutcome()

    data class Failed(
        val reason: String,
        val isRetryable: Boolean = true,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val supportsRangeResume: Boolean = false
    ) : DownloadTransferOutcome()
}

data class TransferProgressUpdate(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val supportsRangeResume: Boolean,
    val rangeResumeNotice: String?
)

/**
 * Production HTTP/HTTPS streaming downloader built on OkHttp with:
 * - Manual SSRF- and downgrade-validated redirect handling
 * - Genuine HTTP Range resume (206 Partial Content) + honest fallback when server returns 200
 * - Periodic free storage validation during streaming
 * - Sliding-window transfer speed measurement
 * - Responsive coroutine cancellation for Pause / Cancel
 * - Unencrypted authorized HLS VOD (.m3u8) segment downloader
 */
class DirectHttpDownloader(
    private val securityValidator: DownloadSecurityValidator = DownloadSecurityValidator(),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val minFreeBufferBytes: Long = 50L * 1024L * 1024L
) {

    suspend fun downloadFile(
        url: String,
        targetFile: File,
        allowResume: Boolean,
        knownETag: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        availableStorageBytesProvider: () -> Long,
        onProgress: suspend (TransferProgressUpdate) -> Unit
    ): DownloadTransferOutcome = withContext(Dispatchers.IO) {
        val initialCheck = securityValidator.validateUrl(url)
        if (initialCheck is SecurityCheckResult.Blocked) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = initialCheck.reason,
                isRetryable = false
            )
        }

        val normalizedInitialUrl = (initialCheck as SecurityCheckResult.Allowed).normalizedUrl
        if (normalizedInitialUrl.substringBefore('?').lowercase(Locale.US).endsWith(".m3u8")) {
            return@withContext downloadHlsVod(
                playlistUrl = normalizedInitialUrl,
                targetFile = targetFile,
                availableStorageBytesProvider = availableStorageBytesProvider,
                onProgress = onProgress
            )
        }

        targetFile.parentFile?.mkdirs()
        var existingBytes = if (allowResume && targetFile.exists()) targetFile.length() else 0L
        if (!allowResume && targetFile.exists()) {
            targetFile.delete()
            existingBytes = 0L
        }

        val headers = mutableMapOf<String, String>()
        headers.putAll(extraHeaders)
        if (existingBytes > 0L) {
            headers["Range"] = "bytes=$existingBytes-"
            if (!knownETag.isNullOrBlank()) {
                headers["If-Range"] = knownETag
            }
        }

        val (response, finalUrl) = try {
            executeWithSafeRedirects(normalizedInitialUrl, headers)
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SecurityException) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = se.message ?: "Blocked unsafe redirect or host.",
                isRetryable = false,
                downloadedBytes = existingBytes
            )
        } catch (e: IOException) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = "Network connection error: ${e.message ?: "unable to reach server"}.",
                isRetryable = true,
                downloadedBytes = existingBytes
            )
        } catch (e: Exception) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = "Download request failed: ${e.message ?: "unexpected error"}.",
                isRetryable = true,
                downloadedBytes = existingBytes
            )
        }

        response.use { resp ->
            // Handle HTTP 416 Range Not Satisfiable (either already complete or stale range)
            if (resp.code == 416 && existingBytes > 0L) {
                val contentRange = resp.header("Content-Range")
                val totalFrom416 = contentRange?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                if (totalFrom416 > 0L && existingBytes == totalFrom416) {
                    return@withContext DownloadTransferOutcome.Success(
                        downloadedBytes = existingBytes,
                        totalBytes = totalFrom416,
                        finalUrl = finalUrl,
                        mimeType = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty().ifBlank { "video/mp4" },
                        supportsRangeResume = true,
                        eTag = resp.header("ETag") ?: knownETag
                    )
                }
                // Stale partial file -> restart from 0 cleanly
                targetFile.delete()
                return@withContext downloadFile(
                    url = finalUrl,
                    targetFile = targetFile,
                    allowResume = false,
                    knownETag = null,
                    availableStorageBytesProvider = availableStorageBytesProvider,
                    onProgress = onProgress
                )
            }

            if (resp.code == 401 || resp.code == 403) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Access denied or expired download link (HTTP ${resp.code}).",
                    isRetryable = false,
                    downloadedBytes = existingBytes
                )
            }
            if (resp.code == 404 || resp.code == 410) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Media file not found or link expired (HTTP ${resp.code}).",
                    isRetryable = false,
                    downloadedBytes = existingBytes
                )
            }
            if (resp.code in 500..599) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Server error (HTTP ${resp.code}). Retry when the server recovers.",
                    isRetryable = true,
                    downloadedBytes = existingBytes
                )
            }
            if (!resp.isSuccessful && resp.code != 206) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Unexpected server response (HTTP ${resp.code} ${resp.message}).",
                    isRetryable = resp.code == 408 || resp.code == 429,
                    downloadedBytes = existingBytes
                )
            }

            val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            val blockedReason = securityValidator.isBlockedExecutableOrWebMime(contentType, finalUrl)
            if (blockedReason != null) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = blockedReason,
                    isRetryable = false,
                    downloadedBytes = 0L
                )
            }

            val eTag = resp.header("ETag") ?: knownETag
            val contentLengthHeader = resp.header("Content-Length")?.toLongOrNull() ?: -1L
            val acceptRangesHeader = resp.header("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)

            var appendMode = false
            var startOffset = 0L
            var totalBytes = contentLengthHeader
            var supportsRange = acceptRangesHeader
            var rangeNotice: String? = null

            if (existingBytes > 0L) {
                if (resp.code == 206) {
                    val contentRange = resp.header("Content-Range").orEmpty()
                    val parsedTotal = contentRange.substringAfterLast('/', "").toLongOrNull()
                    val rangeStart = contentRange
                        .substringAfter("bytes ", "")
                        .substringBefore('-', "")
                        .toLongOrNull()
                    if (rangeStart == existingBytes) {
                        appendMode = true
                        startOffset = existingBytes
                        supportsRange = true
                        totalBytes = parsedTotal ?: if (contentLengthHeader > 0L) existingBytes + contentLengthHeader else -1L
                    } else {
                        // Server returned a mismatched range start; restart cleanly from 0
                        appendMode = false
                        startOffset = 0L
                        supportsRange = false
                        rangeNotice = "Server returned a non-matching byte range; restarted from 0%."
                    }
                } else {
                    // Server returned 200 OK instead of 206 Partial Content: honest fallback
                    appendMode = false
                    startOffset = 0L
                    supportsRange = false
                    rangeNotice = "Server does not support HTTP Range resume; restarted from 0%."
                    totalBytes = contentLengthHeader
                }
            }

            // Pre-transfer storage capacity check
            val remainingBytes = if (totalBytes > 0L) (totalBytes - startOffset).coerceAtLeast(0L) else 0L
            val availableBefore = availableStorageBytesProvider()
            if (remainingBytes > 0L && availableBefore < remainingBytes + minFreeBufferBytes) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Insufficient storage space (${formatBytesSimple(availableBefore)} free, need ${formatBytesSimple(remainingBytes)}).",
                    isRetryable = true,
                    downloadedBytes = startOffset,
                    totalBytes = totalBytes,
                    supportsRangeResume = supportsRange
                )
            }
            if (availableBefore <= minFreeBufferBytes && remainingBytes == 0L) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Insufficient storage space (${formatBytesSimple(availableBefore)} free).",
                    isRetryable = true,
                    downloadedBytes = startOffset,
                    totalBytes = totalBytes,
                    supportsRangeResume = supportsRange
                )
            }

            val body = resp.body ?: return@withContext DownloadTransferOutcome.Failed(
                reason = "Server returned an empty response body.",
                isRetryable = true,
                downloadedBytes = startOffset,
                totalBytes = totalBytes,
                supportsRangeResume = supportsRange
            )

            var downloaded = startOffset
            var windowBytes = 0L
            var windowStartMs = System.currentTimeMillis()
            var lastReportMs = 0L
            var lastSpeed = 0L
            var bytesSinceStorageCheck = 0L

            try {
                // Report initial state (including any honest range-fallback notice)
                onProgress(
                    TransferProgressUpdate(
                        downloadedBytes = downloaded,
                        totalBytes = totalBytes,
                        speedBytesPerSec = 0L,
                        supportsRangeResume = supportsRange,
                        rangeResumeNotice = rangeNotice
                    )
                )

                val buffer = ByteArray(BUFFER_SIZE_BYTES)
                body.byteStream().use { input ->
                    FileOutputStream(targetFile, appendMode).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            windowBytes += read
                            bytesSinceStorageCheck += read

                            if (bytesSinceStorageCheck >= STORAGE_CHECK_INTERVAL_BYTES) {
                                bytesSinceStorageCheck = 0L
                                val availNow = availableStorageBytesProvider()
                                if (availNow < minFreeBufferBytes) {
                                    output.flush()
                                    return@withContext DownloadTransferOutcome.Failed(
                                        reason = "Storage space ran low during download (${formatBytesSimple(availNow)} remaining).",
                                        isRetryable = true,
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        supportsRangeResume = supportsRange
                                    )
                                }
                            }

                            val now = System.currentTimeMillis()
                            val windowElapsed = now - windowStartMs
                            if (windowElapsed >= SPEED_WINDOW_MS) {
                                lastSpeed = ((windowBytes * 1000L) / windowElapsed.coerceAtLeast(1L))
                                windowBytes = 0L
                                windowStartMs = now
                            }
                            if (now - lastReportMs >= PROGRESS_REPORT_INTERVAL_MS) {
                                lastReportMs = now
                                onProgress(
                                    TransferProgressUpdate(
                                        downloadedBytes = downloaded,
                                        totalBytes = totalBytes,
                                        speedBytesPerSec = lastSpeed,
                                        supportsRangeResume = supportsRange,
                                        rangeResumeNotice = rangeNotice
                                    )
                                )
                            }
                        }
                        output.flush()
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: IOException) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Network disconnected or I/O interrupted: ${e.message ?: "connection reset"}.",
                    isRetryable = true,
                    downloadedBytes = downloaded,
                    totalBytes = totalBytes,
                    supportsRangeResume = supportsRange
                )
            }

            // Verify completeness if Content-Length was known
            val finalTotal = if (totalBytes > 0L) totalBytes else downloaded
            if (totalBytes > 0L && downloaded < totalBytes) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "Connection closed prematurely ($downloaded of $totalBytes bytes received).",
                    isRetryable = true,
                    downloadedBytes = downloaded,
                    totalBytes = totalBytes,
                    supportsRangeResume = supportsRange
                )
            }

            onProgress(
                TransferProgressUpdate(
                    downloadedBytes = downloaded,
                    totalBytes = finalTotal,
                    speedBytesPerSec = lastSpeed,
                    supportsRangeResume = supportsRange,
                    rangeResumeNotice = rangeNotice
                )
            )

            DownloadTransferOutcome.Success(
                downloadedBytes = downloaded,
                totalBytes = finalTotal,
                finalUrl = finalUrl,
                mimeType = contentType.ifBlank { "video/mp4" },
                supportsRangeResume = supportsRange,
                rangeResumeNotice = rangeNotice,
                eTag = eTag
            )
        }
    }

    /**
     * Downloads an unencrypted authorized HLS VOD (.m3u8) media playlist by fetching each media segment
     * sequentially into a local MPEG-TS staging file. Rejects DRM/encrypted playlists.
     */
    private suspend fun downloadHlsVod(
        playlistUrl: String,
        targetFile: File,
        availableStorageBytesProvider: () -> Long,
        onProgress: suspend (TransferProgressUpdate) -> Unit
    ): DownloadTransferOutcome = withContext(Dispatchers.IO) {
        val (playlistResp, finalPlaylistUrl) = try {
            executeWithSafeRedirects(playlistUrl, emptyMap())
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SecurityException) {
            return@withContext DownloadTransferOutcome.Failed(se.message ?: "Blocked unsafe HLS URL.", isRetryable = false)
        } catch (e: Exception) {
            return@withContext DownloadTransferOutcome.Failed("Failed to load HLS playlist: ${e.message ?: "network error"}.")
        }

        val playlistBody = playlistResp.use { resp ->
            if (!resp.isSuccessful) {
                return@withContext DownloadTransferOutcome.Failed(
                    reason = "HLS playlist unavailable (HTTP ${resp.code}).",
                    isRetryable = resp.code >= 500
                )
            }
            resp.body?.string().orEmpty()
        }

        if (!playlistBody.trimStart().startsWith("#EXTM3U")) {
            return@withContext DownloadTransferOutcome.Failed("Invalid HLS playlist format.", isRetryable = false)
        }
        val lines = playlistBody.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val hasEncryption = lines.any { line ->
            line.startsWith("#EXT-X-KEY:") && !line.contains("METHOD=NONE", ignoreCase = true)
        }
        if (hasEncryption) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = "Encrypted or DRM-protected HLS streams are not supported.",
                isRetryable = false
            )
        }

        val baseUri = URI(finalPlaylistUrl)
        val segmentUrls = mutableListOf<String>()
        for (line in lines) {
            if (!line.startsWith("#")) {
                val resolved = baseUri.resolve(line).toString()
                when (val check = securityValidator.validateUrl(resolved)) {
                    is SecurityCheckResult.Blocked -> {
                        return@withContext DownloadTransferOutcome.Failed(
                            reason = "Blocked unsafe HLS segment URL: ${check.reason}",
                            isRetryable = false
                        )
                    }
                    is SecurityCheckResult.Allowed -> segmentUrls.add(check.normalizedUrl)
                }
            }
        }

        if (segmentUrls.isEmpty()) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = "HLS playlist contains no downloadable media segments.",
                isRetryable = false
            )
        }

        targetFile.parentFile?.mkdirs()
        var downloadedBytes = 0L
        var windowBytes = 0L
        var windowStartMs = System.currentTimeMillis()
        var lastSpeed = 0L

        try {
            FileOutputStream(targetFile, false).use { output ->
                val buffer = ByteArray(BUFFER_SIZE_BYTES)
                segmentUrls.forEachIndexed { idx, segUrl ->
                    coroutineContext.ensureActive()
                    val availNow = availableStorageBytesProvider()
                    if (availNow < minFreeBufferBytes) {
                        return@withContext DownloadTransferOutcome.Failed(
                            reason = "Insufficient storage space while downloading HLS segments.",
                            isRetryable = true,
                            downloadedBytes = downloadedBytes
                        )
                    }

                    val (segResp, _) = executeWithSafeRedirects(segUrl, emptyMap())
                    segResp.use { sr ->
                        if (!sr.isSuccessful) {
                            return@withContext DownloadTransferOutcome.Failed(
                                reason = "Failed downloading HLS segment ${idx + 1}/${segmentUrls.size} (HTTP ${sr.code}).",
                                isRetryable = sr.code >= 500,
                                downloadedBytes = downloadedBytes
                            )
                        }
                        val stream = sr.body?.byteStream() ?: return@withContext DownloadTransferOutcome.Failed(
                            reason = "Empty HLS segment ${idx + 1}.",
                            isRetryable = true,
                            downloadedBytes = downloadedBytes
                        )
                        stream.use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                windowBytes += read
                            }
                        }
                    }

                    val now = System.currentTimeMillis()
                    val elapsed = now - windowStartMs
                    if (elapsed >= SPEED_WINDOW_MS) {
                        lastSpeed = (windowBytes * 1000L) / elapsed.coerceAtLeast(1L)
                        windowBytes = 0L
                        windowStartMs = now
                    }
                    // Estimate total bytes proportionally from completed segments
                    val avgPerSegment = downloadedBytes / (idx + 1)
                    val estimatedTotal = avgPerSegment * segmentUrls.size
                    onProgress(
                        TransferProgressUpdate(
                            downloadedBytes = downloadedBytes,
                            totalBytes = estimatedTotal,
                            speedBytesPerSec = lastSpeed,
                            supportsRangeResume = false,
                            rangeResumeNotice = "HLS segment ${idx + 1} of ${segmentUrls.size}"
                        )
                    )
                }
                output.flush()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            return@withContext DownloadTransferOutcome.Failed(
                reason = "HLS download interrupted: ${e.message ?: "network error"}.",
                isRetryable = true,
                downloadedBytes = downloadedBytes
            )
        }

        DownloadTransferOutcome.Success(
            downloadedBytes = downloadedBytes,
            totalBytes = downloadedBytes,
            finalUrl = finalPlaylistUrl,
            mimeType = "video/mp2t",
            supportsRangeResume = false,
            rangeResumeNotice = null
        )
    }

    private fun executeWithSafeRedirects(
        initialUrl: String,
        headers: Map<String, String>
    ): Pair<Response, String> {
        var currentUrl = initialUrl
        val initialOrigin = extractOrigin(initialUrl)

        for (hop in 0..MAX_REDIRECTS) {
            val currentOrigin = extractOrigin(currentUrl)
            val isHttps = currentUrl.startsWith("https://", ignoreCase = true)
            val builder = Request.Builder().url(currentUrl).get()
            headers.forEach { (k, v) ->
                val isAuth = k.equals("Authorization", ignoreCase = true)
                if (!isAuth || (isHttps && currentOrigin == initialOrigin)) {
                    builder.header(k, v)
                }
            }
            val response = client.newCall(builder.build()).execute()
            if (response.code in REDIRECT_CODES) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect HTTP ${response.code} missing Location header.")
                }
                when (val check = securityValidator.validateRedirect(currentUrl, location)) {
                    is SecurityCheckResult.Blocked -> throw SecurityException(check.reason)
                    is SecurityCheckResult.Allowed -> currentUrl = check.normalizedUrl
                }
            } else {
                return response to currentUrl
            }
        }
        throw IOException("Exceeded maximum redirect count ($MAX_REDIRECTS).")
    }

    private fun extractOrigin(url: String): String {
        return runCatching {
            val u = URI(url)
            val port = if (u.port == -1) (if (u.scheme.equals("https", true)) 443 else 80) else u.port
            "${u.scheme?.lowercase(Locale.US)}://${u.host?.lowercase(Locale.US)}:$port"
        }.getOrDefault("")
    }

    private fun formatBytesSimple(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format(Locale.US, "%.1f GB", mb / 1024.0)
        else String.format(Locale.US, "%.1f MB", mb)
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val BUFFER_SIZE_BYTES = 32 * 1024
        private const val SPEED_WINDOW_MS = 450L
        private const val PROGRESS_REPORT_INTERVAL_MS = 350L
        private const val STORAGE_CHECK_INTERVAL_BYTES = 1024L * 1024L // check free space every 1 MB
    }
}
