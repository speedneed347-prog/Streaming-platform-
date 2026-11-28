package com.example.downloader.analyzer

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.example.downloader.model.AnalyzedUrlType
import com.example.downloader.model.CompatibilityStatus
import com.example.downloader.model.MediaFormatOption
import com.example.downloader.model.QualityTier
import com.example.downloader.model.UrlAnalysisResult
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.security.SecurityCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

interface AuthorizedTokenProvider {
    suspend fun getFacebookGraphToken(): String? = null
    suspend fun getCustomBearerToken(): String? = null

    companion object {
        val NONE = object : AuthorizedTokenProvider {}
    }
}

interface ProviderAdapter {
    val providerName: String
    val priority: Int
    fun canHandle(url: String, host: String): Boolean
    suspend fun analyze(url: String, client: OkHttpClient, securityValidator: DownloadSecurityValidator): UrlAnalysisResult
}

/**
 * Safely follows HTTP redirects manually while validating every hop against SSRF and downgrade rules.
 * Strips sensitive Authorization headers if redirecting to a different origin or non-HTTPS endpoint.
 */
internal object SafeHttpHelper {
    private const val MAX_REDIRECTS = 5

    fun executeWithSafeRedirects(
        client: OkHttpClient,
        validator: DownloadSecurityValidator,
        initialUrl: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        allowHttpAuthForTests: Boolean = false
    ): Pair<Response, String> {
        var currentUrl = initialUrl
        val initialOrigin = extractOrigin(initialUrl)

        for (hop in 0..MAX_REDIRECTS) {
            val currentOrigin = extractOrigin(currentUrl)
            val isHttps = currentUrl.startsWith("https://", ignoreCase = true)
            val reqBuilder = Request.Builder().url(currentUrl)
            headers.forEach { (k, v) ->
                val isAuth = k.equals("Authorization", ignoreCase = true)
                if (!isAuth || ((isHttps || allowHttpAuthForTests) && currentOrigin == initialOrigin)) {
                    reqBuilder.header(k, v)
                }
            }
            if (method == "HEAD") reqBuilder.head() else reqBuilder.get()

            val response = client.newCall(reqBuilder.build()).execute()
            if (response.code in listOf(301, 302, 303, 307, 308)) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) {
                    throw IllegalStateException("Server sent redirect HTTP ${response.code} without Location header.")
                }
                when (val check = validator.validateRedirect(currentUrl, location)) {
                    is SecurityCheckResult.Blocked -> throw SecurityException(check.reason)
                    is SecurityCheckResult.Allowed -> currentUrl = check.normalizedUrl
                }
            } else {
                return response to currentUrl
            }
        }
        throw IllegalStateException("Too many HTTP redirects (exceeded $MAX_REDIRECTS).")
    }

    private fun extractOrigin(url: String): String {
        return runCatching {
            val u = URI(url)
            val port = if (u.port == -1) (if (u.scheme.equals("https", true)) 443 else 80) else u.port
            "${u.scheme?.lowercase(Locale.US)}://${u.host?.lowercase(Locale.US)}:$port"
        }.getOrDefault("")
    }
}

/**
 * Official Meta (Facebook) Graph API adapter for videos owned by the user or managed on authorized
 * Facebook Pages. Uses the official Graph API endpoint (`/{video_id}?fields=id,title,length,source`)
 * with the user's Keystore-encrypted Meta OAuth Access Token. Never scrapes Facebook HTML pages.
 */
class FacebookGraphApiAdapter(
    private val tokenProvider: AuthorizedTokenProvider = AuthorizedTokenProvider.NONE,
    private val graphApiBaseUrl: String = "https://graph.facebook.com/v20.0",
    private val enableNativeMediaProbe: Boolean = true,
    private val allowHttpAuthForTests: Boolean = false
) : ProviderAdapter {
    override val providerName: String = "Facebook"
    override val priority: Int = 8

    private val json = Json { ignoreUnknownKeys = true }

    override fun canHandle(url: String, host: String): Boolean {
        val h = host.lowercase(Locale.US)
        val isFacebookHost = h == "facebook.com" || h.endsWith(".facebook.com") || h == "fb.watch"
        if (!isFacebookHost) return false
        val path = runCatching { URI(url).path.orEmpty().lowercase(Locale.US) }.getOrDefault("")
        return !listOf(".mp4", ".webm", ".mkv", ".mov", ".m3u8").any { path.endsWith(it) }
    }

    override suspend fun analyze(
        url: String,
        client: OkHttpClient,
        securityValidator: DownloadSecurityValidator
    ): UrlAnalysisResult = withContext(Dispatchers.IO) {
        val videoId = extractFacebookVideoId(url)
            ?: return@withContext UrlAnalysisResult.Unsupported(
                providerName = "Facebook",
                reason = "Could not identify a numeric Facebook Video ID in this URL.",
                guidance = "Use a full Facebook video link containing the video ID (for example facebook.com/page/videos/123456789 or facebook.com/watch/?v=123456789), and add your official Meta Graph API Access Token in Download Settings for videos you own or manage."
            )

        val token = tokenProvider.getFacebookGraphToken()
        if (token.isNullOrBlank()) {
            return@withContext UrlAnalysisResult.Unsupported(
                providerName = "Facebook",
                reason = "Facebook Graph API Access Token is not configured yet.",
                guidance = "LoopCast Live does not scrape Facebook pages. To download videos you own or manage on your Facebook Page, configure your official Meta Graph API Access Token in Download Settings → Authorized Provider Access."
            )
        }

        val apiUrl = "${graphApiBaseUrl.trimEnd('/')}/$videoId?fields=id,title,description,length,source"
        if (securityValidator.validateUrl(apiUrl) is SecurityCheckResult.Blocked) {
            return@withContext UrlAnalysisResult.Error("Blocked unsafe Graph API endpoint.")
        }

        try {
            val (response, _) = SafeHttpHelper.executeWithSafeRedirects(
                client = client,
                validator = securityValidator,
                initialUrl = apiUrl,
                method = "GET",
                headers = mapOf("Authorization" to "Bearer $token"),
                allowHttpAuthForTests = allowHttpAuthForTests
            )
            response.use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val apiErr = runCatching {
                        json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.content
                    }.getOrNull()
                    return@withContext UrlAnalysisResult.Unsupported(
                        providerName = "Facebook",
                        reason = apiErr ?: "Meta Graph API denied access (HTTP ${resp.code}).",
                        guidance = "Verify your Meta Graph API token is active and has owner/Page admin permissions (pages_read_engagement / user_videos) for video ID $videoId."
                    )
                }

                val obj = json.parseToJsonElement(body).jsonObject
                val sourceUrl = obj["source"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    ?: return@withContext UrlAnalysisResult.Unsupported(
                        providerName = "Facebook",
                        reason = "Meta Graph API did not return a downloadable source stream for video $videoId.",
                        guidance = "Meta only provides the direct 'source' field for videos owned by your authenticated account or a Facebook Page you administer."
                    )

                val title = obj["title"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                    ?: obj["description"]?.jsonPrimitive?.content?.take(60)?.takeIf { it.isNotBlank() }
                    ?: "Facebook_Video_$videoId"
                val lengthSec = obj["length"]?.jsonPrimitive?.doubleOrNull ?: 0.0

                val directResult = DirectMediaProviderAdapter(
                    customProviderName = "Facebook Graph API (Authorized)",
                    urlTypeOverride = AnalyzedUrlType.AUTHORIZED_PROVIDER,
                    enableNativeMediaProbe = enableNativeMediaProbe
                ).analyze(sourceUrl, client, securityValidator)

                if (directResult is UrlAnalysisResult.Success) {
                    directResult.copy(
                        title = title,
                        sourceUrl = url,
                        durationMs = if (directResult.durationMs > 0L) directResult.durationMs else (lengthSec * 1000.0).toLong(),
                        notes = "Authorized via official Meta Graph API (Video ID $videoId). ${directResult.notes.orEmpty()}".trim()
                    )
                } else {
                    directResult
                }
            }
        } catch (se: SecurityException) {
            UrlAnalysisResult.Error(se.message ?: "Blocked unsafe Facebook API redirect.")
        } catch (e: Exception) {
            UrlAnalysisResult.Error("Facebook Graph API request failed: ${e.message ?: "network error"}")
        }
    }

    companion object {
        fun extractFacebookVideoId(url: String): String? {
            val patterns = listOf(
                Regex("""/videos/(?:[^/]+/)?(\d{6,})"""),
                Regex("""/reel/(\d{6,})"""),
                Regex("""[?&]v=(\d{6,})"""),
                Regex("""[?&]video_id=(\d{6,})""")
            )
            for (regex in patterns) {
                val id = regex.find(url)?.groupValues?.getOrNull(1)
                if (!id.isNullOrBlank()) return id
            }
            return null
        }
    }
}

/**
 * Authorized Cloud-Share Link adapter for videos shared directly by owners on Google Drive or Dropbox.
 * Normalizes viewer links into direct authorized download URLs and inspects actual media headers.
 */
class CloudShareMediaAdapter(
    private val enableNativeMediaProbe: Boolean = true
) : ProviderAdapter {
    override val providerName: String = "Authorized Cloud Share"
    override val priority: Int = 15

    override fun canHandle(url: String, host: String): Boolean {
        val h = host.lowercase(Locale.US)
        return h == "drive.google.com" ||
            h == "drive.usercontent.google.com" ||
            h == "dropbox.com" ||
            h.endsWith(".dropbox.com") ||
            h == "dl.dropboxusercontent.com"
    }

    override suspend fun analyze(
        url: String,
        client: OkHttpClient,
        securityValidator: DownloadSecurityValidator
    ): UrlAnalysisResult {
        val (normalizedUrl, label) = normalizeCloudShareUrl(url)
            ?: return UrlAnalysisResult.Error("Could not resolve a direct download link from this cloud share URL.")

        val result = DirectMediaProviderAdapter(
            customProviderName = label,
            urlTypeOverride = AnalyzedUrlType.AUTHORIZED_PROVIDER,
            enableNativeMediaProbe = enableNativeMediaProbe
        ).analyze(normalizedUrl, client, securityValidator)

        return if (result is UrlAnalysisResult.Success) {
            result.copy(sourceUrl = url)
        } else {
            result
        }
    }

    companion object {
        fun normalizeCloudShareUrl(rawUrl: String): Pair<String, String>? {
            val uri = runCatching { URI(rawUrl) }.getOrNull() ?: return null
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            return when {
                host == "drive.google.com" -> {
                    val fileId = Regex("""/file/d/([A-Za-z0-9_\-]+)""").find(rawUrl)?.groupValues?.getOrNull(1)
                        ?: Regex("""[?&]id=([A-Za-z0-9_\-]+)""").find(rawUrl)?.groupValues?.getOrNull(1)
                        ?: return null
                    "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t" to "Google Drive (Authorized Share)"
                }
                host == "drive.usercontent.google.com" -> rawUrl to "Google Drive (Authorized Share)"
                host == "dropbox.com" || host.endsWith(".dropbox.com") -> {
                    val updated = when {
                        rawUrl.contains("dl=0", ignoreCase = true) -> rawUrl.replace(Regex("dl=0", RegexOption.IGNORE_CASE), "dl=1")
                        rawUrl.contains("dl=1", ignoreCase = true) -> rawUrl
                        rawUrl.contains("?") -> "$rawUrl&dl=1"
                        else -> "$rawUrl?dl=1"
                    }
                    updated to "Dropbox (Authorized Share)"
                }
                host == "dl.dropboxusercontent.com" -> rawUrl to "Dropbox (Authorized Share)"
                else -> null
            }
        }
    }
}

/**
 * Guard adapter that transparently explains platform restrictions for DRM/protected social and
 * streaming services rather than attempting unauthorized scraping or bypassing protections.
 */
class RestrictedPlatformGuardAdapter : ProviderAdapter {
    override val providerName: String = "Restricted Platform Guard"
    override val priority: Int = 25

    private val restrictedPlatforms: List<Pair<List<String>, String>> = listOf(
        listOf("youtube.com", "youtu.be", "music.youtube.com") to "YouTube",
        listOf("instagram.com", "instagr.am") to "Instagram",
        listOf("tiktok.com", "vm.tiktok.com") to "TikTok",
        listOf("netflix.com", "disneyplus.com", "hulu.com", "primevideo.com", "max.com") to "DRM Streaming Service",
        listOf("x.com", "twitter.com") to "X (Twitter)"
    )

    override fun canHandle(url: String, host: String): Boolean {
        val h = host.lowercase(Locale.US)
        val path = runCatching { URI(url).path.orEmpty().lowercase(Locale.US) }.getOrDefault("")
        // Do not block direct video file paths even if hosted on a CDN subdomain
        if (DIRECT_EXTENSIONS.any { path.endsWith(it) }) return false
        return restrictedPlatforms.any { (domains, _) ->
            domains.any { d -> h == d || h.endsWith(".$d") }
        }
    }

    override suspend fun analyze(
        url: String,
        client: OkHttpClient,
        securityValidator: DownloadSecurityValidator
    ): UrlAnalysisResult {
        val host = runCatching { URI(url).host.orEmpty().lowercase(Locale.US) }.getOrDefault("")
        val platform = restrictedPlatforms.firstOrNull { (domains, _) ->
            domains.any { d -> host == d || host.endsWith(".$d") }
        }?.second ?: "Protected Platform"

        val guidance = if (platform == "YouTube") {
            "YouTube's Terms of Service and Google Play Policy prohibit scraping watch pages, even for videos you own. Export your video from YouTube Studio or Google Takeout (or ask the owner for a direct/Google Drive/Dropbox link), then tap 'Import Video from Device' to load it directly into Loop Studio."
        } else {
            "This platform does not provide an authorized direct download API for webpage URLs. Ask the video owner for a direct MP4/WebM link, Google Drive/Dropbox share link, or import the exported file directly from your device into Loop Studio."
        }

        return UrlAnalysisResult.Unsupported(
            providerName = platform,
            reason = "$platform webpage links cannot be downloaded directly due to platform API restrictions and Google Play policy.",
            guidance = guidance
        )
    }

    companion object {
        private val DIRECT_EXTENSIONS = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".m3u8")
    }
}

/**
 * Authorized unencrypted HLS (.m3u8) master & media playlist analyzer.
 * Parses actual #EXT-X-STREAM-INF quality variants and separate #EXT-X-MEDIA audio renditions.
 * Rejects DRM-encrypted playlists (SAMPLE-AES / Widevine / FairPlay).
 */
class HlsAuthorizedManifestAdapter : ProviderAdapter {
    override val providerName: String = "Authorized HLS Stream"
    override val priority: Int = 20

    override fun canHandle(url: String, host: String): Boolean {
        val cleanPath = url.substringBefore('?').lowercase(Locale.US)
        return cleanPath.endsWith(".m3u8")
    }

    override suspend fun analyze(
        url: String,
        client: OkHttpClient,
        securityValidator: DownloadSecurityValidator
    ): UrlAnalysisResult = withContext(Dispatchers.IO) {
        try {
            val (response, finalUrl) = SafeHttpHelper.executeWithSafeRedirects(client, securityValidator, url)
            response.use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext UrlAnalysisResult.Error(
                        "Unable to fetch HLS manifest (HTTP ${resp.code} ${resp.message})."
                    )
                }
                val bodyText = resp.body?.string().orEmpty()
                if (!bodyText.trimStart().startsWith("#EXTM3U")) {
                    return@withContext UrlAnalysisResult.Error("URL did not return a valid #EXTM3U HLS playlist.")
                }
                if (bodyText.contains("METHOD=SAMPLE-AES", ignoreCase = true) ||
                    bodyText.contains("com.widevine", ignoreCase = true) ||
                    bodyText.contains("com.apple.streamingkeydelivery", ignoreCase = true) ||
                    bodyText.contains("#EXT-X-SESSION-KEY", ignoreCase = true)
                ) {
                    return@withContext UrlAnalysisResult.Unsupported(
                        providerName = providerName,
                        reason = "This HLS stream uses DRM or content encryption.",
                        guidance = "LoopCast Live never bypasses DRM or encrypted streams. Only unencrypted, authorized media streams can be downloaded."
                    )
                }

                val baseUri = URI(finalUrl)
                val title = deriveTitleFromUrl(finalUrl, "HLS Video")
                val lines = bodyText.lines().map { it.trim() }.filter { it.isNotEmpty() }

                // Parse separate audio groups (#EXT-X-MEDIA:TYPE=AUDIO,...)
                val audioGroupUrls = mutableMapOf<String, String>()
                for (line in lines) {
                    if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO", ignoreCase = true)) {
                        val attrs = parseHlsAttributes(line.substringAfter(':'))
                        val groupId = attrs["GROUP-ID"]
                        val audioUri = attrs["URI"]
                        if (!groupId.isNullOrBlank() && !audioUri.isNullOrBlank()) {
                            val resolved = baseUri.resolve(audioUri).toString()
                            if (securityValidator.validateUrl(resolved) is SecurityCheckResult.Allowed) {
                                audioGroupUrls.putIfAbsent(groupId, resolved)
                            }
                        }
                    }
                }

                val formats = mutableListOf<MediaFormatOption>()
                var i = 0
                while (i < lines.size) {
                    val line = lines[i]
                    if (line.startsWith("#EXT-X-STREAM-INF:")) {
                        val attrs = parseHlsAttributes(line.substringAfter(':'))
                        val nextUrlLine = lines.getOrNull(i + 1)
                        if (!nextUrlLine.isNullOrBlank() && !nextUrlLine.startsWith("#")) {
                            val variantUrl = baseUri.resolve(nextUrlLine).toString()
                            if (securityValidator.validateUrl(variantUrl) is SecurityCheckResult.Allowed) {
                                val res = attrs["RESOLUTION"].orEmpty().split("x", "X")
                                val width = res.getOrNull(0)?.toIntOrNull() ?: 0
                                val height = res.getOrNull(1)?.toIntOrNull() ?: 0
                                val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0L
                                val fps = attrs["FRAME-RATE"]?.toDoubleOrNull()?.toInt()?.coerceIn(1, 120) ?: 30
                                val codecs = attrs["CODECS"].orEmpty()
                                val audioGroup = attrs["AUDIO"]
                                val separateAudioUrl = audioGroup?.let { audioGroupUrls[it] }
                                val tier = QualityTier.fromHeight(height)

                                formats.add(
                                    MediaFormatOption(
                                        qualityTier = tier,
                                        resolutionLabel = if (height > 0) tier.displayLabel else "Auto",
                                        width = width,
                                        height = height,
                                        containerFormat = "HLS/TS",
                                        videoCodec = parseVideoCodecFromRfc(codecs),
                                        audioCodec = parseAudioCodecFromRfc(codecs),
                                        fps = fps,
                                        hasAudio = true,
                                        isSeparateAudioStream = separateAudioUrl != null,
                                        videoUrl = variantUrl,
                                        audioUrl = separateAudioUrl,
                                        mimeType = "video/mp2t",
                                        estimatedSizeBytes = -1L,
                                        bitrateBps = bandwidth,
                                        supportsRangeResume = false,
                                        compatibilityStatus = if (separateAudioUrl != null) {
                                            CompatibilityStatus.NEEDS_MUXING
                                        } else {
                                            CompatibilityStatus.COMPATIBLE
                                        }
                                    )
                                )
                            }
                        }
                        i += 2
                    } else {
                        i++
                    }
                }

                // Single media playlist (no master variants)
                if (formats.isEmpty() && bodyText.contains("#EXTINF:")) {
                    val totalDurationSec = lines
                        .filter { it.startsWith("#EXTINF:") }
                        .sumOf { it.substringAfter(':').substringBefore(',').toDoubleOrNull() ?: 0.0 }
                    formats.add(
                        MediaFormatOption(
                            qualityTier = QualityTier.UNKNOWN,
                            resolutionLabel = "Original",
                            width = 0,
                            height = 0,
                            containerFormat = "HLS/TS",
                            videoCodec = "H.264/AVC",
                            audioCodec = "AAC",
                            fps = 30,
                            hasAudio = true,
                            videoUrl = finalUrl,
                            mimeType = "video/mp2t",
                            estimatedSizeBytes = -1L,
                            supportsRangeResume = false,
                            compatibilityStatus = CompatibilityStatus.COMPATIBLE
                        )
                    )
                    return@withContext UrlAnalysisResult.Success(
                        title = title,
                        sourceUrl = url,
                        finalUrl = finalUrl,
                        providerName = providerName,
                        urlType = AnalyzedUrlType.HLS_STREAM,
                        durationMs = (totalDurationSec * 1000.0).toLong(),
                        thumbnailUrl = null,
                        formats = formats,
                        supportsRangeResume = false,
                        notes = "Unencrypted HLS VOD playlist. Segments will be assembled locally."
                    )
                }

                if (formats.isEmpty()) {
                    return@withContext UrlAnalysisResult.Error("HLS manifest did not contain any downloadable video variants.")
                }

                val sortedFormats = formats.sortedByDescending { it.height * 10_000L + it.bitrateBps }
                UrlAnalysisResult.Success(
                    title = title,
                    sourceUrl = url,
                    finalUrl = finalUrl,
                    providerName = providerName,
                    urlType = AnalyzedUrlType.HLS_STREAM,
                    durationMs = 0L,
                    thumbnailUrl = null,
                    formats = sortedFormats,
                    supportsRangeResume = false,
                    notes = "Found ${sortedFormats.size} available HLS quality variant(s). HTTP Range resume is not used for segmented HLS."
                )
            }
        } catch (se: SecurityException) {
            UrlAnalysisResult.Error(se.message ?: "Blocked unsafe URL.")
        } catch (e: Exception) {
            UrlAnalysisResult.Error("Failed to analyze HLS playlist: ${e.message ?: "network error"}")
        }
    }

    private fun parseHlsAttributes(raw: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val regex = Regex("""([A-Z0-9\-]+)=("([^"]*)"|([^,]*))""")
        regex.findAll(raw).forEach { match ->
            val key = match.groupValues[1].uppercase(Locale.US)
            val value = match.groupValues[3].ifEmpty { match.groupValues[4] }
            result[key] = value
        }
        return result
    }

    private fun parseVideoCodecFromRfc(codecs: String): String {
        val c = codecs.lowercase(Locale.US)
        return when {
            c.contains("avc1") -> "H.264/AVC"
            c.contains("hvc1") || c.contains("hev1") -> "H.265/HEVC"
            c.contains("vp09") || c.contains("vp9") -> "VP9"
            c.contains("av01") -> "AV1"
            else -> "H.264/AVC"
        }
    }

    private fun parseAudioCodecFromRfc(codecs: String): String {
        val c = codecs.lowercase(Locale.US)
        return when {
            c.contains("mp4a") -> "AAC"
            c.contains("opus") -> "Opus"
            c.contains("ac-3") -> "AC-3"
            else -> "AAC"
        }
    }
}

/**
 * Authorized Open Media Provider adapter for Wikimedia Commons, Internet Archive, and user-owned
 * cloud storage signed URLs (S3, GCS, R2, Azure Blob, direct CDN).
 */
class OpenMediaProviderAdapter : ProviderAdapter {
    override val providerName: String = "Authorized Media Host"
    override val priority: Int = 30

    private val openMediaHosts = listOf(
        "upload.wikimedia.org",
        "archive.org",
        "commondatastorage.googleapis.com",
        "storage.googleapis.com",
        "s3.amazonaws.com",
        "cloudfront.net",
        "r2.cloudflarestorage.com",
        "blob.core.windows.net"
    )

    override fun canHandle(url: String, host: String): Boolean {
        val h = host.lowercase(Locale.US)
        return openMediaHosts.any { h == it || h.endsWith(".$it") }
    }

    override suspend fun analyze(
        url: String,
        client: OkHttpClient,
        securityValidator: DownloadSecurityValidator
    ): UrlAnalysisResult {
        val host = runCatching { URI(url).host.orEmpty().lowercase(Locale.US) }.getOrDefault("")
        val label = when {
            host.contains("wikimedia.org") -> "Wikimedia Commons"
            host.contains("archive.org") -> "Internet Archive"
            host.contains("googleapis.com") -> "Cloud Storage (GCS)"
            host.contains("amazonaws.com") || host.contains("cloudfront.net") -> "Cloud Storage (AWS)"
            else -> providerName
        }
        return DirectMediaProviderAdapter(customProviderName = label, urlTypeOverride = AnalyzedUrlType.AUTHORIZED_PROVIDER)
            .analyze(url, client, securityValidator)
    }
}

/**
 * Direct HTTP/HTTPS media file analyzer supporting MP4, WebM, MOV, MKV, M4V, AVI, OGV.
 * Performs HEAD / 1-byte Range probe for real Content-Length, Accept-Ranges, Content-Type,
 * and inspects real video track resolution, codec, FPS, duration, and audio track presence.
 */
class DirectMediaProviderAdapter(
    private val customProviderName: String = "Direct Media URL",
    private val urlTypeOverride: AnalyzedUrlType? = null,
    private val enableNativeMediaProbe: Boolean = true,
    private val tokenProvider: AuthorizedTokenProvider = AuthorizedTokenProvider.NONE
) : ProviderAdapter {
    override val providerName: String = customProviderName
    override val priority: Int = 100

    override fun canHandle(url: String, host: String): Boolean = true

    override suspend fun analyze(
        url: String,
        client: OkHttpClient,
        securityValidator: DownloadSecurityValidator
    ): UrlAnalysisResult = withContext(Dispatchers.IO) {
        try {
            val bearerToken = tokenProvider.getCustomBearerToken()
            val authHeaders = if (!bearerToken.isNullOrBlank() && url.startsWith("https://", ignoreCase = true)) {
                mapOf("Authorization" to "Bearer $bearerToken")
            } else {
                emptyMap()
            }
            val probe = probeRemoteHeaders(url, client, securityValidator, authHeaders)
                ?: return@withContext UrlAnalysisResult.Error("Unable to access remote media headers.")

            if (probe.errorMessage != null) {
                return@withContext UrlAnalysisResult.Error(probe.errorMessage)
            }

            val blockedReason = securityValidator.isBlockedExecutableOrWebMime(probe.mimeType, probe.finalUrl)
            if (blockedReason != null) {
                return@withContext UrlAnalysisResult.Unsupported(
                    providerName = providerName,
                    reason = blockedReason,
                    guidance = "Provide a direct video link (.mp4, .webm, .mkv, .mov) or authorized .m3u8 media playlist instead of a webpage or executable file."
                )
            }

            val mime = probe.mimeType.lowercase(Locale.US)
            val cleanUrlPath = probe.finalUrl.substringBefore('?').lowercase(Locale.US)
            val hasVideoExt = VIDEO_EXTENSIONS.any { cleanUrlPath.endsWith(it) }
            val isDirectVideo = mime.startsWith("video/") ||
                mime == "application/mp4" ||
                (mime == "application/octet-stream" && hasVideoExt) ||
                (mime.isBlank() && hasVideoExt)

            if (!isDirectVideo) {
                if (mime.contains("mpegurl") || cleanUrlPath.endsWith(".m3u8")) {
                    return@withContext HlsAuthorizedManifestAdapter().analyze(probe.finalUrl, client, securityValidator)
                }
                return@withContext UrlAnalysisResult.Unsupported(
                    providerName = providerName,
                    reason = "URL returned unsupported content type '${mime.ifBlank { "unknown" }}'.",
                    guidance = "Only direct video URLs (MP4, WebM, MOV, MKV) or authorized HLS (.m3u8) streams are supported."
                )
            }

            val inspected = if (enableNativeMediaProbe) inspectRemoteVideoTracks(probe.finalUrl) else RemoteTrackInfo()
            val container = detectContainerFormat(mime, probe.finalUrl)
            val tier = QualityTier.fromHeight(inspected.height)
            val resolutionLabel = if (inspected.height > 0) {
                "${tier.displayLabel} (${inspected.width}x${inspected.height})"
            } else {
                "Original ($container)"
            }
            val urlType = urlTypeOverride ?: when (container) {
                "MP4" -> AnalyzedUrlType.DIRECT_MP4
                "WEBM" -> AnalyzedUrlType.DIRECT_WEBM
                else -> AnalyzedUrlType.DIRECT_VIDEO
            }

            val compatibility = when {
                container == "MP4" || container == "MOV" || container == "WEBM" || container == "MKV" -> CompatibilityStatus.COMPATIBLE
                else -> CompatibilityStatus.LIMITED
            }

            val format = MediaFormatOption(
                qualityTier = tier,
                resolutionLabel = resolutionLabel,
                width = inspected.width,
                height = inspected.height,
                containerFormat = container,
                videoCodec = inspected.videoCodec.ifBlank { defaultCodecForContainer(container) },
                audioCodec = if (inspected.hasAudio) inspected.audioCodec.ifBlank { "AAC/Opus" } else "None",
                fps = inspected.fps,
                hasAudio = inspected.hasAudio,
                videoUrl = probe.finalUrl,
                mimeType = mime.ifBlank { defaultMimeForContainer(container) },
                estimatedSizeBytes = probe.contentLength,
                bitrateBps = inspected.bitrateBps,
                supportsRangeResume = probe.supportsRange,
                compatibilityStatus = compatibility
            )

            val title = probe.dispositionFileName
                ?: deriveTitleFromUrl(probe.finalUrl, "Downloaded Video")

            val notes = buildString {
                if (!probe.supportsRange) {
                    append("Server does not advertise HTTP Range resume; paused downloads will restart from 0%.")
                } else {
                    append("Server supports resumable HTTP Range transfers.")
                }
                if (probe.contentLength <= 0L) {
                    append(" Total file size was not reported by server.")
                }
            }

            UrlAnalysisResult.Success(
                title = title,
                sourceUrl = url,
                finalUrl = probe.finalUrl,
                providerName = providerName,
                urlType = urlType,
                durationMs = inspected.durationMs,
                thumbnailUrl = null,
                formats = listOf(format),
                supportsRangeResume = probe.supportsRange,
                notes = notes
            )
        } catch (se: SecurityException) {
            UrlAnalysisResult.Error(se.message ?: "Blocked unsafe URL.")
        } catch (e: Exception) {
            UrlAnalysisResult.Error("Analysis failed: ${e.message ?: "network error"}")
        }
    }

    private fun probeRemoteHeaders(
        url: String,
        client: OkHttpClient,
        validator: DownloadSecurityValidator,
        extraHeaders: Map<String, String> = emptyMap()
    ): HeaderProbeResult? {
        val (headResp, headFinalUrl) = SafeHttpHelper.executeWithSafeRedirects(
            client = client,
            validator = validator,
            initialUrl = url,
            method = "HEAD",
            headers = extraHeaders
        )
        headResp.use { resp ->
            if (resp.isSuccessful) {
                val acceptRanges = resp.header("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)
                val length = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val mime = resp.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
                val dispName = parseContentDispositionFilename(resp.header("Content-Disposition"))
                return HeaderProbeResult(
                    finalUrl = headFinalUrl,
                    mimeType = mime,
                    contentLength = length,
                    supportsRange = acceptRanges,
                    dispositionFileName = dispName
                )
            }
            if (resp.code == 401 || resp.code == 403) {
                // Retry with Range GET in case HEAD is simply forbidden by signed URL (common on S3/GCS)
                val rangeResult = probeWithRangeGet(url, client, validator, extraHeaders)
                if (rangeResult != null && rangeResult.errorMessage == null) return rangeResult
                return HeaderProbeResult(
                    finalUrl = headFinalUrl,
                    errorMessage = "Access denied (HTTP ${resp.code}). The URL may be private, unauthorized, or expired."
                )
            }
            if (resp.code == 405 || resp.code == 501) {
                return probeWithRangeGet(url, client, validator, extraHeaders)
            }
            if (resp.code == 404 || resp.code == 410) {
                return HeaderProbeResult(
                    finalUrl = headFinalUrl,
                    errorMessage = "Media not found or link expired (HTTP ${resp.code})."
                )
            }
            return HeaderProbeResult(
                finalUrl = headFinalUrl,
                errorMessage = "Remote server returned HTTP ${resp.code} ${resp.message}."
            )
        }
    }

    private fun probeWithRangeGet(
        url: String,
        client: OkHttpClient,
        validator: DownloadSecurityValidator,
        extraHeaders: Map<String, String> = emptyMap()
    ): HeaderProbeResult? {
        val reqHeaders = extraHeaders + ("Range" to "bytes=0-1")
        val (resp, finalUrl) = SafeHttpHelper.executeWithSafeRedirects(
            client = client,
            validator = validator,
            initialUrl = url,
            method = "GET",
            headers = reqHeaders
        )
        resp.use { r ->
            if (!r.isSuccessful && r.code != 206) {
                return HeaderProbeResult(
                    finalUrl = finalUrl,
                    errorMessage = "Remote server returned HTTP ${r.code} ${r.message}."
                )
            }
            val isPartial = r.code == 206
            val contentRange = r.header("Content-Range")
            val totalLen = contentRange?.substringAfterLast('/')?.toLongOrNull()
                ?: r.header("Content-Length")?.toLongOrNull()
                ?: -1L
            val acceptRanges = isPartial || r.header("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)
            val mime = r.header("Content-Type")?.substringBefore(';')?.trim().orEmpty()
            val dispName = parseContentDispositionFilename(r.header("Content-Disposition"))
            return HeaderProbeResult(
                finalUrl = finalUrl,
                mimeType = mime,
                contentLength = totalLen,
                supportsRange = acceptRanges,
                dispositionFileName = dispName
            )
        }
    }

    private fun inspectRemoteVideoTracks(url: String): RemoteTrackInfo {
        var width = 0
        var height = 0
        var fps = 0
        var durationMs = 0L
        var bitrateBps = 0L
        var videoCodec = ""
        var audioCodec = ""
        var hasAudio = false

        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(url, emptyMap())
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val trackMime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (trackMime.startsWith("video/") && width == 0) {
                    if (fmt.containsKey(MediaFormat.KEY_WIDTH)) width = fmt.getInteger(MediaFormat.KEY_WIDTH)
                    if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) height = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE) }.getOrDefault(0)
                    }
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    videoCodec = prettyCodec(trackMime)
                } else if (trackMime.startsWith("audio/")) {
                    hasAudio = true
                    audioCodec = prettyCodec(trackMime)
                }
            }
        } catch (_: Exception) {
            // Fall back to MediaMetadataRetriever if MediaExtractor remote probe fails
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(url, emptyMap())
                width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                bitrateBps = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
                hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            } catch (_: Exception) {
                // Keep defaults when remote server disallows byte-seeking during analysis
                hasAudio = true
            } finally {
                runCatching { retriever.release() }
            }
        } finally {
            runCatching { extractor.release() }
        }
        return RemoteTrackInfo(
            width = width,
            height = height,
            fps = fps,
            durationMs = durationMs,
            bitrateBps = bitrateBps,
            videoCodec = videoCodec,
            audioCodec = audioCodec,
            hasAudio = hasAudio
        )
    }

    private fun detectContainerFormat(mime: String, url: String): String {
        val path = url.substringBefore('?').lowercase(Locale.US)
        return when {
            mime.contains("webm") || path.endsWith(".webm") -> "WEBM"
            mime.contains("matroska") || path.endsWith(".mkv") -> "MKV"
            mime.contains("quicktime") || path.endsWith(".mov") -> "MOV"
            mime.contains("mp4") || path.endsWith(".mp4") || path.endsWith(".m4v") -> "MP4"
            mime.contains("mp2t") || path.endsWith(".ts") -> "TS"
            else -> "MP4"
        }
    }

    private fun defaultCodecForContainer(container: String): String = when (container) {
        "WEBM" -> "VP9/AV1"
        "MKV" -> "H.264/HEVC"
        else -> "H.264/AVC"
    }

    private fun defaultMimeForContainer(container: String): String = when (container) {
        "WEBM" -> "video/webm"
        "MKV" -> "video/x-matroska"
        "MOV" -> "video/quicktime"
        "TS" -> "video/mp2t"
        else -> "video/mp4"
    }

    private fun prettyCodec(mime: String): String {
        val m = mime.lowercase(Locale.US)
        return when {
            m.contains("avc") -> "H.264/AVC"
            m.contains("hevc") -> "H.265/HEVC"
            m.contains("vp9") -> "VP9"
            m.contains("vp8") -> "VP8"
            m.contains("av01") -> "AV1"
            m.contains("mp4a") -> "AAC"
            m.contains("opus") -> "Opus"
            m.contains("vorbis") -> "Vorbis"
            else -> mime.substringAfter('/').uppercase(Locale.US)
        }
    }

    private fun parseContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""filename\*?=(?:UTF-8''|")?([^";\r\n]+)""", RegexOption.IGNORE_CASE)
            .find(header)
        return match?.groupValues?.getOrNull(1)?.trim('"')?.takeIf { it.isNotBlank() }
    }

    private data class HeaderProbeResult(
        val finalUrl: String,
        val mimeType: String = "",
        val contentLength: Long = -1L,
        val supportsRange: Boolean = false,
        val dispositionFileName: String? = null,
        val errorMessage: String? = null
    )

    private data class RemoteTrackInfo(
        val width: Int = 0,
        val height: Int = 0,
        val fps: Int = 0,
        val durationMs: Long = 0L,
        val bitrateBps: Long = 0L,
        val videoCodec: String = "",
        val audioCodec: String = "",
        val hasAudio: Boolean = true
    )

    companion object {
        private val VIDEO_EXTENSIONS = listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".ts", ".ogv", ".avi")
    }
}

internal fun deriveTitleFromUrl(url: String, fallback: String): String {
    val segment = runCatching { Uri.parse(url).lastPathSegment }
        .getOrNull()
        ?: url.substringBefore('?').substringAfterLast('/')
    return segment
        .substringBefore('?')
        .takeIf { it.isNotBlank() && it != "/" }
        ?: fallback
}

class ProviderRegistry(
    adapters: List<ProviderAdapter> = defaultAdapters()
) {
    private val orderedAdapters = adapters.sortedBy { it.priority }

    fun resolveAdapter(url: String, host: String): ProviderAdapter {
        return orderedAdapters.first { it.canHandle(url, host) }
    }

    companion object {
        fun defaultAdapters(
            enableNativeMediaProbe: Boolean = true,
            tokenProvider: AuthorizedTokenProvider = AuthorizedTokenProvider.NONE
        ): List<ProviderAdapter> = listOf(
            FacebookGraphApiAdapter(
                tokenProvider = tokenProvider,
                enableNativeMediaProbe = enableNativeMediaProbe
            ),
            CloudShareMediaAdapter(enableNativeMediaProbe = enableNativeMediaProbe),
            HlsAuthorizedManifestAdapter(),
            RestrictedPlatformGuardAdapter(),
            OpenMediaProviderAdapter(),
            DirectMediaProviderAdapter(
                enableNativeMediaProbe = enableNativeMediaProbe,
                tokenProvider = tokenProvider
            )
        )
    }
}

class UrlAnalyzer(
    private val securityValidator: DownloadSecurityValidator = DownloadSecurityValidator(),
    private val providerRegistry: ProviderRegistry = ProviderRegistry(),
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false) // Handled manually via SafeHttpHelper
        .followSslRedirects(false)
        .build()
) {
    suspend fun analyze(rawUrl: String): UrlAnalysisResult {
        return when (val check = securityValidator.validateUrl(rawUrl)) {
            is SecurityCheckResult.Blocked -> UrlAnalysisResult.Error(check.reason)
            is SecurityCheckResult.Allowed -> {
                val adapter = providerRegistry.resolveAdapter(check.normalizedUrl, check.host)
                adapter.analyze(check.normalizedUrl, client, securityValidator)
            }
        }
    }
}
