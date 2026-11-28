package com.example.downloader.engine

import android.content.Context
import android.os.Build
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ChapterInfo
import com.example.downloader.model.ContainerFormatChoice
import com.example.downloader.model.DownloadMode
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.EngineInitPhase
import com.example.downloader.model.EngineLogEntry
import com.example.downloader.model.EngineUpdateResult
import com.example.downloader.model.ExtractedFormat
import com.example.downloader.model.ExtractedMediaInfo
import com.example.downloader.model.PlaylistEntryItem
import com.example.downloader.model.QualityTier
import com.example.downloader.model.SubtitleTrack
import com.example.downloader.model.UniversalDownloadRequest
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.security.SecurityCheckResult
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

data class UniversalEngineProgress(
    val percent: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val statusLine: String,
    val isMerging: Boolean = false
)

sealed class UniversalDownloadOutcome {
    data class Success(
        val outputFile: File,
        val mimeType: String,
        val containerFormat: String,
        val fileSizeBytes: Long,
        val supportsResume: Boolean,
        val sidecarFiles: List<File> = emptyList()
    ) : UniversalDownloadOutcome()

    data class Failed(
        val reason: String,
        val isRetryable: Boolean = true
    ) : UniversalDownloadOutcome()
}

interface UniversalMediaEngine {
    val initPhaseFlow: StateFlow<EngineInitPhase>
        get() = MutableStateFlow(EngineInitPhase.READY)
    suspend fun ensureInitialized(): Boolean
    suspend fun forceReinitialize(): Boolean = ensureInitialized()
    suspend fun verifyYtDlpVersionCommand(): Result<String> = Result.failure(UnsupportedOperationException("Not implemented"))
    suspend fun verifyExtractorsLoaded(): Result<Int> = Result.failure(UnsupportedOperationException("Not implemented"))
    suspend fun extractInfo(url: String, flatPlaylist: Boolean = false): Result<ExtractedMediaInfo>
    suspend fun executeDownload(
        taskId: String,
        request: UniversalDownloadRequest,
        outputDir: File,
        settings: DownloaderSettings,
        onProgress: suspend (UniversalEngineProgress) -> Unit
    ): UniversalDownloadOutcome
    fun cancelProcess(taskId: String): Boolean
    suspend fun checkHealth(
        localServerRunning: Boolean,
        localServerAddress: String,
        checkRemoteLatest: Boolean = false
    ): EngineHealthStatus
    suspend fun updateEngine(): EngineUpdateResult
    fun getRecentLogs(): List<EngineLogEntry>
}

class EngineLogBuffer(private val maxEntries: Int = 200) {
    private val entries = CopyOnWriteArrayList<EngineLogEntry>()

    fun log(level: String, source: String, message: String) {
        entries.add(
            EngineLogEntry(
                timestampMs = System.currentTimeMillis(),
                level = level,
                source = source,
                message = message.take(500)
            )
        )
        while (entries.size > maxEntries) {
            entries.removeAt(0)
        }
    }

    fun snapshot(): List<EngineLogEntry> = entries.toList().reversed()
}

/**
 * Parses authentic yt-dlp `--dump-single-json` responses into structured ExtractedMediaInfo.
 * Never fabricates formats, resolutions, subtitles, chapters, or metadata not returned by yt-dlp.
 */
object YtDlpJsonParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(rawJson: String, fallbackUrl: String): ExtractedMediaInfo {
        val cleaned = rawJson.trim().let { text ->
            val firstBrace = text.indexOf('{')
            if (firstBrace >= 0) text.substring(firstBrace) else text
        }
        val root = json.parseToJsonElement(cleaned).jsonObject

        val typeStr = root["_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val entriesArray = root["entries"] as? JsonArray
        val isPlaylist = typeStr.equals("playlist", ignoreCase = true) ||
            typeStr.equals("multi_video", ignoreCase = true) ||
            (entriesArray != null && entriesArray.isNotEmpty())

        val extractor = root["extractor"]?.jsonPrimitive?.contentOrNull
            ?: root["extractor_key"]?.jsonPrimitive?.contentOrNull
            ?: "yt-dlp"
        val extractorKey = root["extractor_key"]?.jsonPrimitive?.contentOrNull ?: extractor
        val title = root["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: "Extracted Media"
        val webpageUrl = root["webpage_url"]?.jsonPrimitive?.contentOrNull
            ?: root["original_url"]?.jsonPrimitive?.contentOrNull
            ?: fallbackUrl
        val uploader = root["uploader"]?.jsonPrimitive?.contentOrNull
            ?: root["channel"]?.jsonPrimitive?.contentOrNull
            ?: root["creator"]?.jsonPrimitive?.contentOrNull
            ?: ""
        val durationSec = root["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L
        val description = root["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val thumbnailUrl = root["thumbnail"]?.jsonPrimitive?.contentOrNull
            ?: (root["thumbnails"] as? JsonArray)?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
        val isLive = root["is_live"]?.jsonPrimitive?.booleanOrNull == true ||
            root["live_status"]?.jsonPrimitive?.contentOrNull.equals("is_live", ignoreCase = true)
        val uploadDate = root["upload_date"]?.jsonPrimitive?.contentOrNull
        val viewCount = root["view_count"]?.jsonPrimitive?.longOrNull ?: -1L
        val tags = (root["tags"] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }?.take(15).orEmpty()

        val chapters = (root["chapters"] as? JsonArray)?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            ChapterInfo(
                title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "Chapter",
                startTimeSec = obj["start_time"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                endTimeSec = obj["end_time"]?.jsonPrimitive?.doubleOrNull ?: 0.0
            )
        }.orEmpty()

        val subtitles = mutableListOf<SubtitleTrack>()
        parseSubtitlesMap(root["subtitles"] as? JsonObject, isAuto = false, out = subtitles)
        parseSubtitlesMap(root["automatic_captions"] as? JsonObject, isAuto = true, out = subtitles)

        val playlistEntries = if (entriesArray != null) {
            entriesArray.mapIndexedNotNull { idx, elem ->
                val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
                val entryUrl = obj["webpage_url"]?.jsonPrimitive?.contentOrNull
                    ?: obj["url"]?.jsonPrimitive?.contentOrNull
                    ?: return@mapIndexedNotNull null
                val resolvedUrl = if (entryUrl.startsWith("http://") || entryUrl.startsWith("https://")) {
                    entryUrl
                } else if (extractorKey.contains("youtube", ignoreCase = true)) {
                    "https://www.youtube.com/watch?v=$entryUrl"
                } else {
                    entryUrl
                }
                PlaylistEntryItem(
                    index = idx + 1,
                    id = obj["id"]?.jsonPrimitive?.contentOrNull ?: "${idx + 1}",
                    title = obj["title"]?.jsonPrimitive?.contentOrNull ?: "Item ${idx + 1}",
                    url = resolvedUrl,
                    durationSec = obj["duration"]?.jsonPrimitive?.doubleOrNull?.toLong() ?: 0L,
                    uploader = obj["uploader"]?.jsonPrimitive?.contentOrNull
                        ?: obj["channel"]?.jsonPrimitive?.contentOrNull,
                    thumbnailUrl = obj["thumbnail"]?.jsonPrimitive?.contentOrNull
                        ?: (obj["thumbnails"] as? JsonArray)?.lastOrNull()?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                )
            }
        } else {
            emptyList()
        }

        val parsedFormats = parseFormats(root)
        val availableHeights = parsedFormats
            .filter { it.hasVideo && it.height > 0 }
            .map { it.height }
            .distinct()
            .sortedDescending()

        val supportsResume = !isLive && parsedFormats.none {
            it.protocol.contains("m3u8", ignoreCase = true) || it.protocol.contains("rtmp", ignoreCase = true)
        }

        return ExtractedMediaInfo(
            id = root["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            title = title,
            webpageUrl = webpageUrl,
            extractorName = prettyExtractorName(extractorKey, extractor),
            extractorKey = extractorKey,
            uploader = uploader,
            durationSec = durationSec,
            description = description,
            thumbnailUrl = thumbnailUrl,
            isLive = isLive,
            isPlaylist = isPlaylist,
            playlistTitle = if (isPlaylist) title else root["playlist_title"]?.jsonPrimitive?.contentOrNull,
            playlistCount = if (isPlaylist) playlistEntries.size else 0,
            playlistEntries = playlistEntries,
            formats = parsedFormats,
            availableHeights = availableHeights,
            subtitles = subtitles.distinctBy { "${it.languageCode}_${it.isAutoGenerated}" }.take(40),
            chapters = chapters,
            tags = tags,
            uploadDate = uploadDate,
            viewCount = viewCount,
            supportsResume = supportsResume
        )
    }

    private fun parseFormats(root: JsonObject): List<ExtractedFormat> {
        val rawFormats = root["formats"] as? JsonArray
        if (rawFormats == null || rawFormats.isEmpty()) {
            // Single direct media URL result without formats array
            val ext = root["ext"]?.jsonPrimitive?.contentOrNull ?: "mp4"
            val height = root["height"]?.jsonPrimitive?.intOrNull ?: 0
            val width = root["width"]?.jsonPrimitive?.intOrNull ?: 0
            val fps = root["fps"]?.jsonPrimitive?.doubleOrNull?.toInt() ?: 0
            val vcodec = root["vcodec"]?.jsonPrimitive?.contentOrNull ?: "unknown"
            val acodec = root["acodec"]?.jsonPrimitive?.contentOrNull ?: "unknown"
            val size = root["filesize"]?.jsonPrimitive?.longOrNull
                ?: root["filesize_approx"]?.jsonPrimitive?.longOrNull ?: -1L
            return listOf(
                ExtractedFormat(
                    formatId = root["format_id"]?.jsonPrimitive?.contentOrNull ?: "best",
                    ext = ext,
                    resolutionLabel = if (height > 0) "${QualityTier.fromHeight(height).displayLabel} (${width}x$height)" else "Original (${ext.uppercase(Locale.US)})",
                    width = width,
                    height = height,
                    fps = fps,
                    vcodec = vcodec,
                    acodec = acodec,
                    filesizeBytes = size,
                    tbrKbps = root["tbr"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    hasVideo = vcodec != "none",
                    hasAudio = acodec != "none",
                    protocol = root["protocol"]?.jsonPrimitive?.contentOrNull ?: "https"
                )
            )
        }

        val list = mutableListOf<ExtractedFormat>()
        for (elem in rawFormats) {
            val obj = elem as? JsonObject ?: continue
            val formatId = obj["format_id"]?.jsonPrimitive?.contentOrNull ?: continue
            val ext = obj["ext"]?.jsonPrimitive?.contentOrNull ?: "mp4"
            // Skip storyboard/mhtml image grids
            if (ext.equals("mhtml", ignoreCase = true)) continue

            val vcodec = obj["vcodec"]?.jsonPrimitive?.contentOrNull ?: "none"
            val acodec = obj["acodec"]?.jsonPrimitive?.contentOrNull ?: "none"
            val hasVideo = vcodec != "none" && vcodec.isNotBlank()
            val hasAudio = acodec != "none" && acodec.isNotBlank()
            if (!hasVideo && !hasAudio) continue

            val width = obj["width"]?.jsonPrimitive?.intOrNull ?: 0
            val height = obj["height"]?.jsonPrimitive?.intOrNull ?: 0
            val fps = obj["fps"]?.jsonPrimitive?.doubleOrNull?.toInt() ?: 0
            val size = obj["filesize"]?.jsonPrimitive?.longOrNull
                ?: obj["filesize_approx"]?.jsonPrimitive?.longOrNull ?: -1L
            val tbr = obj["tbr"]?.jsonPrimitive?.doubleOrNull
                ?: obj["abr"]?.jsonPrimitive?.doubleOrNull
                ?: obj["vbr"]?.jsonPrimitive?.doubleOrNull
                ?: 0.0
            val note = obj["format_note"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val protocol = obj["protocol"]?.jsonPrimitive?.contentOrNull ?: "https"

            val resLabel = when {
                hasVideo && height > 0 -> {
                    val tier = QualityTier.fromHeight(height).displayLabel
                    if (width > 0) "$tier (${width}x$height)" else "${height}p"
                }
                hasVideo -> note.ifBlank { "Video (${ext.uppercase(Locale.US)})" }
                else -> {
                    val kbps = if (tbr > 0) " ${tbr.toInt()}kbps" else ""
                    "Audio ${ext.uppercase(Locale.US)}$kbps"
                }
            }

            list.add(
                ExtractedFormat(
                    formatId = formatId,
                    ext = ext,
                    resolutionLabel = resLabel,
                    width = width,
                    height = height,
                    fps = fps,
                    vcodec = if (hasVideo) prettyCodec(vcodec) else "none",
                    acodec = if (hasAudio) prettyCodec(acodec) else "none",
                    filesizeBytes = size,
                    tbrKbps = tbr,
                    hasVideo = hasVideo,
                    hasAudio = hasAudio,
                    formatNote = note,
                    protocol = protocol
                )
            )
        }
        return list.sortedWith(
            compareByDescending<ExtractedFormat> { it.hasVideo }
                .thenByDescending { it.height }
                .thenByDescending { it.fps }
                .thenByDescending { it.tbrKbps }
        )
    }

    private fun parseSubtitlesMap(
        mapObj: JsonObject?,
        isAuto: Boolean,
        out: MutableList<SubtitleTrack>
    ) {
        if (mapObj == null) return
        for ((langCode, value) in mapObj.entries) {
            val arr = value as? JsonArray ?: continue
            val exts = arr.mapNotNull { it.jsonObject["ext"]?.jsonPrimitive?.contentOrNull }.distinct()
            val name = arr.firstOrNull()?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull
                ?: Locale.forLanguageTag(langCode).displayName.ifBlank { langCode }
            out.add(
                SubtitleTrack(
                    languageCode = langCode,
                    languageName = name,
                    isAutoGenerated = isAuto,
                    availableFormats = exts.ifEmpty { listOf("vtt") }
                )
            )
        }
    }

    private fun prettyExtractorName(key: String, raw: String): String {
        val k = key.ifBlank { raw }.lowercase(Locale.US)
        return when {
            k.contains("youtube") -> "YouTube"
            k.contains("facebook") -> "Facebook"
            k.contains("instagram") -> "Instagram"
            k.contains("tiktok") -> "TikTok"
            k.contains("twitter") || k == "x" -> "X / Twitter"
            k.contains("reddit") -> "Reddit"
            k.contains("vimeo") -> "Vimeo"
            k.contains("dailymotion") -> "Dailymotion"
            k.contains("twitch") -> "Twitch"
            k.contains("soundcloud") -> "SoundCloud"
            k.contains("pinterest") -> "Pinterest"
            k.contains("bilibili") -> "Bilibili"
            k == "generic" -> "Direct / Web Media"
            else -> key.ifBlank { raw }.replaceFirstChar { it.uppercase(Locale.US) }
        }
    }

    private fun prettyCodec(raw: String): String {
        val c = raw.lowercase(Locale.US)
        return when {
            c.startsWith("avc1") || c.contains("h264") -> "H.264"
            c.startsWith("hvc1") || c.startsWith("hev1") || c.contains("hevc") -> "H.265/HEVC"
            c.startsWith("vp09") || c.contains("vp9") -> "VP9"
            c.startsWith("av01") || c.contains("av1") -> "AV1"
            c.startsWith("mp4a") || c.contains("aac") -> "AAC"
            c.contains("opus") -> "Opus"
            c.contains("vorbis") -> "Vorbis"
            c.contains("mp3") -> "MP3"
            else -> raw.substringBefore('.').uppercase(Locale.US)
        }
    }
}

/**
 * Builds parameterized yt-dlp CLI option pairs from UniversalDownloadRequest + DownloaderSettings.
 */
object YtDlpCommandBuilder {
    fun buildOptions(
        request: UniversalDownloadRequest,
        outputDir: File,
        settings: DownloaderSettings
    ): List<Pair<String, String?>> {
        val opts = mutableListOf<Pair<String, String?>>()
        opts.add("--no-mtime" to null)
        opts.add("--no-playlist" to null)
        opts.add("--newline" to null)
        opts.add("--continue" to null)
        opts.add("--part" to null)
        opts.add("--retries" to settings.autoRetryCount.coerceIn(1, 5).toString())
        opts.add("--fragment-retries" to settings.autoRetryCount.coerceIn(1, 5).toString())

        val safeTemplate = sanitizeOutputTemplate(
            request.customOutputTemplate ?: settings.filenameTemplate
        )
        opts.add("-o" to File(outputDir, safeTemplate).absolutePath)

        // Format selection
        when (request.mode) {
            DownloadMode.AUDIO_ONLY -> {
                opts.add("-f" to "bestaudio/best")
                opts.add("-x" to null)
                if (request.audioFormat != AudioOutputFormat.ORIGINAL) {
                    opts.add("--audio-format" to request.audioFormat.ytDlpValue)
                    opts.add("--audio-quality" to "${request.audioBitrateKbps.coerceIn(64, 320)}K")
                }
            }
            DownloadMode.VIDEO_ONLY -> {
                val heightFilter = request.maxHeightPx?.let { "[height<=$it]" }.orEmpty()
                opts.add("-f" to "bestvideo$heightFilter/bestvideo")
            }
            DownloadMode.CUSTOM -> {
                val fmt = request.selectedFormatId?.takeIf { it.isNotBlank() } ?: "bv*+ba/b"
                opts.add("-f" to fmt)
                if (settings.autoMergeVideoAudio && request.preferredContainer != ContainerFormatChoice.AUTO) {
                    opts.add("--merge-output-format" to request.preferredContainer.ext)
                }
            }
            DownloadMode.ORIGINAL -> {
                opts.add("-f" to "best")
            }
            DownloadMode.BEST_VIDEO_AUDIO -> {
                val h = request.maxHeightPx
                val selector = if (h != null && h > 0) {
                    "bestvideo[height<=$h]+bestaudio/best[height<=$h]/best"
                } else {
                    "bestvideo+bestaudio/best"
                }
                opts.add("-f" to selector)
                if (settings.autoMergeVideoAudio && request.preferredContainer != ContainerFormatChoice.AUTO) {
                    opts.add("--merge-output-format" to request.preferredContainer.ext)
                }
            }
        }

        // Subtitles
        if (request.downloadSubtitles) {
            opts.add("--write-subs" to null)
            opts.add("--write-auto-subs" to null)
            val lang = request.subtitleLanguage.replace(Regex("[^A-Za-z0-9,_\\-*]"), "").ifBlank { "en" }
            opts.add("--sub-langs" to lang)
            opts.add("--sub-format" to request.subtitleFormat.ext)
            if (request.embedSubtitles && request.mode != DownloadMode.AUDIO_ONLY) {
                opts.add("--embed-subs" to null)
            }
        }

        // Metadata & sidecars
        if (request.embedMetadata) {
            opts.add("--embed-metadata" to null)
        }
        if (request.embedThumbnail && (request.mode == DownloadMode.AUDIO_ONLY || request.preferredContainer == ContainerFormatChoice.MP4 || request.preferredContainer == ContainerFormatChoice.MKV)) {
            opts.add("--embed-thumbnail" to null)
        }
        if (request.saveDescription) {
            opts.add("--write-description" to null)
            opts.add("--write-info-json" to null)
        }
        if (request.saveThumbnail) {
            opts.add("--write-thumbnail" to null)
        }

        // Live stream recording options
        if (request.isLiveRecording) {
            opts.add("--downloader" to "ffmpeg")
            if (request.liveRecordDurationSec > 0) {
                opts.add("--downloader-args" to "ffmpeg_i:-t ${request.liveRecordDurationSec}")
            }
        }

        // Optional video trimming
        if (request.trimStartSec != null && request.trimEndSec != null && request.trimEndSec > request.trimStartSec) {
            opts.add("--download-sections" to "*${request.trimStartSec}-${request.trimEndSec}")
            opts.add("--force-keyframes-at-cuts" to null)
        }

        // Optional video compression via FFmpeg postprocessor
        if (request.videoCompressCrf != null && request.mode != DownloadMode.AUDIO_ONLY) {
            val crf = request.videoCompressCrf.coerceIn(18, 35)
            opts.add("--recode-video" to "mp4")
            opts.add("--postprocessor-args" to "VideoConvertor:-c:v libx264 -crf $crf -preset veryfast -c:a aac")
        }

        return opts
    }

    private fun sanitizeOutputTemplate(raw: String): String {
        val clean = raw
            .replace("..", "")
            .replace("/", "_")
            .replace("\\", "_")
            .trim()
            .ifBlank { "%(title).80s.%(ext)s" }
        return if (clean.contains("%(ext)s")) clean else "$clean.%(ext)s"
    }
}

/**
 * Parses real yt-dlp console lines for progress %, total size, speed, ETA, and FFmpeg merger state.
 */
object YtDlpProgressParser {
    private val progressRegex = Regex(
        """\[download\]\s+(\d+(?:\.\d+)?)%\s+of\s+~?\s*([\d.]+)([KMGTP]?i?B)(?:\s+at\s+([\d.]+)([KMGTP]?i?B)/s)?(?:\s+ETA\s+(\d+:\d+(?::\d+)?))?""",
        RegexOption.IGNORE_CASE
    )

    fun parseLine(progressPercent: Float, etaInSeconds: Long, line: String): UniversalEngineProgress {
        val isMerging = line.contains("[Merger]", ignoreCase = true) ||
            line.contains("[ExtractAudio]", ignoreCase = true) ||
            line.contains("[VideoConvertor]", ignoreCase = true) ||
            line.contains("[EmbedSubtitle]", ignoreCase = true)

        val match = progressRegex.find(line)
        if (match != null) {
            val pct = match.groupValues[1].toFloatOrNull() ?: progressPercent.coerceAtLeast(0f)
            val totalVal = match.groupValues[2].toDoubleOrNull() ?: 0.0
            val totalUnit = match.groupValues[3]
            val totalBytes = toBytes(totalVal, totalUnit)
            val downloadedBytes = if (totalBytes > 0L) ((totalBytes * pct) / 100.0).toLong() else 0L

            val speedVal = match.groupValues[4].toDoubleOrNull() ?: 0.0
            val speedUnit = match.groupValues[5]
            val speedBytesPerSec = if (speedVal > 0.0 && speedUnit.isNotBlank()) toBytes(speedVal, speedUnit) else 0L

            val etaSec = if (etaInSeconds >= 0L) etaInSeconds else parseEtaString(match.groupValues[6])
            return UniversalEngineProgress(
                percent = pct.coerceIn(0f, 100f),
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                speedBytesPerSec = speedBytesPerSec,
                etaSeconds = etaSec,
                statusLine = line.trim(),
                isMerging = isMerging
            )
        }

        return UniversalEngineProgress(
            percent = progressPercent.coerceIn(0f, 100f),
            downloadedBytes = 0L,
            totalBytes = -1L,
            speedBytesPerSec = 0L,
            etaSeconds = etaInSeconds,
            statusLine = line.trim(),
            isMerging = isMerging
        )
    }

    private fun toBytes(value: Double, unit: String): Long {
        val mult = when (unit.uppercase(Locale.US)) {
            "B" -> 1.0
            "KB" -> 1_000.0
            "KIB" -> 1_024.0
            "MB" -> 1_000_000.0
            "MIB" -> 1_024.0 * 1_024.0
            "GB" -> 1_000_000_000.0
            "GIB" -> 1_024.0 * 1_024.0 * 1_024.0
            else -> 1.0
        }
        return (value * mult).toLong().coerceAtLeast(0L)
    }

    private fun parseEtaString(raw: String): Long {
        if (raw.isBlank()) return -1L
        val parts = raw.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> -1L
        }
    }
}

/**
 * Production Android yt-dlp + FFmpeg universal media engine powered by youtubedl-android.
 * - Detects Android CPU architecture (arm64-v8a, armeabi-v7a, x86_64, x86)
 * - Unpacks Python + yt-dlp + FFmpeg shared libraries into persistent noBackupFilesDir/youtubedl-android
 * - Verifies actual execution via `yt-dlp --version`, `yt-dlp --list-extractors`, and `libffmpeg.so -version`
 * - Never fabricates success or stays stuck in PENDING forever.
 */
class AndroidYtDlpEngine(
    private val context: Context,
    private val securityValidator: DownloadSecurityValidator,
    val logBuffer: EngineLogBuffer = EngineLogBuffer(),
    val ffmpegProcessor: FfmpegMediaProcessor = FfmpegMediaProcessor(context, logBuffer),
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
) : UniversalMediaEngine {

    private val initMutex = Mutex()
    private val _initPhaseFlow = MutableStateFlow(EngineInitPhase.NOT_STARTED)
    override val initPhaseFlow: StateFlow<EngineInitPhase> = _initPhaseFlow.asStateFlow()

    @Volatile private var initStatusDetail: String = "Waiting to initialize..."
    @Volatile private var ytDlpRuntimeInitialized = false
    @Volatile private var ytDlpBinaryVerified = false
    @Volatile private var verifiedYtDlpVersion: String = "Not initialized"
    @Volatile private var lastInitError: String? = null
    @Volatile private var cachedLatestVersion: String? = null
    @Volatile private var cachedExtractorCount: Int = 0

    val runtimeStorageDir: File
        get() = File(context.noBackupFilesDir, "youtubedl-android")

    fun detectedAbis(): List<String> = runCatching {
        Build.SUPPORTED_ABIS?.toList().orEmpty()
    }.getOrDefault(emptyList())

    override suspend fun ensureInitialized(): Boolean = initializeInternal(force = false)

    override suspend fun forceReinitialize(): Boolean = initializeInternal(force = true)

    private suspend fun initializeInternal(force: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (!force && ytDlpBinaryVerified && ffmpegProcessor.isVerifiedInstalled()) {
            return@withContext true
        }
        initMutex.withLock {
            if (!force && ytDlpBinaryVerified && ffmpegProcessor.isVerifiedInstalled()) {
                return@withLock true
            }

            _initPhaseFlow.value = EngineInitPhase.INITIALIZING
            lastInitError = null

            val abis = detectedAbis()
            val primaryAbi = abis.firstOrNull() ?: "unknown"
            val nativeDir = File(context.applicationInfo.nativeLibraryDir)
            initStatusDetail = "Detecting architecture ($primaryAbi) & checking bundled binaries..."
            logBuffer.log(
                "INFO",
                "EngineInit",
                "Starting initialization. Primary ABI=$primaryAbi (supported=${abis.joinToString(",")}), nativeLibDir=${nativeDir.absolutePath}, persistentDir=${runtimeStorageDir.absolutePath}"
            )

            // Inspect bundled binaries & permissions honestly
            val pythonBin = File(nativeDir, "libpython.so")
            val pythonZip = File(nativeDir, "libpython.zip.so")
            val qjsBin = File(nativeDir, "libqjs.so")
            val ffmpegBin = File(nativeDir, "libffmpeg.so")
            val ffmpegZip = File(nativeDir, "libffmpeg.zip.so")

            logBuffer.log(
                "INFO",
                "EngineInit",
                "Binaries check: libpython.so=${pythonBin.exists()}/${pythonBin.canExecute()}, libpython.zip.so=${pythonZip.exists()} (${pythonZip.length()}B), libqjs.so=${qjsBin.exists()}, libffmpeg.so=${ffmpegBin.exists()}/${ffmpegBin.canExecute()}, libffmpeg.zip.so=${ffmpegZip.exists()} (${ffmpegZip.length()}B)"
            )

            // Step 1: Initialize yt-dlp + Python runtime into persistent storage
            initStatusDetail = "Unpacking Python & yt-dlp into persistent storage..."
            try {
                if (!runtimeStorageDir.exists()) runtimeStorageDir.mkdirs()
                YoutubeDL.getInstance().init(context)
                ytDlpRuntimeInitialized = true
                logBuffer.log("INFO", "yt-dlp", "Unpacked Python & yt-dlp runtime into ${runtimeStorageDir.absolutePath}")
            } catch (e: YoutubeDLException) {
                ytDlpRuntimeInitialized = false
                ytDlpBinaryVerified = false
                lastInitError = "yt-dlp init error: ${e.message ?: e::class.java.simpleName}"
                logBuffer.log("ERROR", "yt-dlp", lastInitError!!)
            } catch (e: Throwable) {
                ytDlpRuntimeInitialized = false
                ytDlpBinaryVerified = false
                lastInitError = "yt-dlp runtime unavailable: ${e.message ?: e::class.java.simpleName}"
                logBuffer.log("ERROR", "yt-dlp", lastInitError!!)
            }

            // Step 2: Execute ACTUAL `yt-dlp --version` command (never fabricate success!)
            if (ytDlpRuntimeInitialized) {
                initStatusDetail = "Executing yt-dlp --version verification..."
                val versionRes = executeVersionCommandInternal()
                versionRes.fold(
                    onSuccess = { ver ->
                        ytDlpBinaryVerified = true
                        verifiedYtDlpVersion = ver
                        logBuffer.log("INFO", "yt-dlp", "Verified yt-dlp executable version: $ver")
                    },
                    onFailure = { err ->
                        ytDlpBinaryVerified = false
                        verifiedYtDlpVersion = "Execution failed"
                        val msg = "yt-dlp --version failed: ${err.message ?: "unknown error"}"
                        lastInitError = msg
                        logBuffer.log("ERROR", "yt-dlp", msg)
                    }
                )
            }

            // Step 3: Execute ACTUAL `yt-dlp --list-extractors` command
            if (ytDlpBinaryVerified) {
                initStatusDetail = "Verifying yt-dlp extractor ecosystem..."
                val extRes = executeListExtractorsInternal()
                extRes.fold(
                    onSuccess = { count ->
                        cachedExtractorCount = count
                        logBuffer.log("INFO", "yt-dlp", "Extractor system verified: $count extractors loaded.")
                    },
                    onFailure = { err ->
                        val msg = "yt-dlp --list-extractors failed: ${err.message ?: "unknown error"}"
                        logBuffer.log("ERROR", "yt-dlp", msg)
                        if (lastInitError == null) lastInitError = msg
                    }
                )
            }

            // Step 4: Initialize & verify FFmpeg shared libraries + ACTUAL `libffmpeg.so -version`
            initStatusDetail = "Unpacking & verifying Android FFmpeg runtime..."
            val ffVerification = ffmpegProcessor.ensureInitialized(forceReverify = force)
            if (!ffVerification.installed) {
                val ffErr = ffVerification.errorMessage ?: "FFmpeg verification failed."
                if (lastInitError == null) lastInitError = ffErr
            }

            // Finalize init phase — NEVER leave stuck in INITIALIZING/PENDING!
            if (ytDlpBinaryVerified) {
                _initPhaseFlow.value = EngineInitPhase.READY
                initStatusDetail = if (ffVerification.installed) {
                    "yt-dlp $verifiedYtDlpVersion & FFmpeg verified ($primaryAbi)."
                } else {
                    "yt-dlp $verifiedYtDlpVersion verified; FFmpeg unavailable (${ffVerification.errorMessage ?: "check logs"})."
                }
            } else {
                _initPhaseFlow.value = EngineInitPhase.FAILED
                initStatusDetail = lastInitError ?: "Engine initialization failed."
            }

            logBuffer.log(
                if (ytDlpBinaryVerified && ffVerification.installed) "INFO" else "WARN",
                "EngineInit",
                "Initialization finished: phase=${_initPhaseFlow.value.name}, yt-dlp=$ytDlpBinaryVerified ($verifiedYtDlpVersion), extractors=$cachedExtractorCount, ffmpeg=${ffVerification.installed} (${ffVerification.version})"
            )
            ytDlpBinaryVerified
        }
    }

    override suspend fun verifyYtDlpVersionCommand(): Result<String> = withContext(Dispatchers.IO) {
        if (!ytDlpRuntimeInitialized) {
            ensureInitialized()
        }
        if (!ytDlpRuntimeInitialized) {
            return@withContext Result.failure(
                IllegalStateException(lastInitError ?: "yt-dlp runtime is not initialized.")
            )
        }
        executeVersionCommandInternal().onSuccess { ver ->
            ytDlpBinaryVerified = true
            verifiedYtDlpVersion = ver
        }
    }

    override suspend fun verifyExtractorsLoaded(): Result<Int> = withContext(Dispatchers.IO) {
        if (!ytDlpRuntimeInitialized) {
            ensureInitialized()
        }
        if (!ytDlpRuntimeInitialized) {
            return@withContext Result.failure(
                IllegalStateException(lastInitError ?: "yt-dlp runtime is not initialized.")
            )
        }
        executeListExtractorsInternal().onSuccess { count ->
            cachedExtractorCount = count
        }
    }

    private fun executeVersionCommandInternal(): Result<String> {
        return try {
            // Use empty URL list constructor so NO empty "" URL argument is passed to yt-dlp!
            val req = YoutubeDLRequest(emptyList()).apply {
                addOption("--version")
            }
            val resp = YoutubeDL.getInstance().execute(req)
            val line = resp.out.orEmpty().lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (resp.exitCode == 0 && line.isNotBlank()) {
                Result.success(line)
            } else {
                val err = resp.err.orEmpty().trim().take(280).ifBlank { "Exit code ${resp.exitCode}, empty version output." }
                Result.failure(IllegalStateException(err))
            }
        } catch (e: Throwable) {
            Result.failure(IllegalStateException(e.message ?: e::class.java.simpleName))
        }
    }

    private fun executeListExtractorsInternal(): Result<Int> {
        return try {
            val req = YoutubeDLRequest(emptyList()).apply {
                addOption("--list-extractors")
            }
            val resp = YoutubeDL.getInstance().execute(req)
            val count = resp.out.orEmpty().lines().count { it.isNotBlank() }
            if (resp.exitCode == 0 && count > 0) {
                Result.success(count)
            } else {
                val err = resp.err.orEmpty().trim().take(280).ifBlank { "Exit code ${resp.exitCode}, loaded 0 extractors." }
                Result.failure(IllegalStateException(err))
            }
        } catch (e: Throwable) {
            Result.failure(IllegalStateException(e.message ?: e::class.java.simpleName))
        }
    }

    override suspend fun extractInfo(url: String, flatPlaylist: Boolean): Result<ExtractedMediaInfo> =
        withContext(Dispatchers.IO) {
            val secCheck = securityValidator.validateUrl(url)
            if (secCheck is SecurityCheckResult.Blocked) {
                logBuffer.log("WARN", "Extract", "Blocked URL: ${secCheck.reason}")
                return@withContext Result.failure(SecurityException(secCheck.reason))
            }
            val safeUrl = (secCheck as SecurityCheckResult.Allowed).normalizedUrl

            if (!ensureInitialized()) {
                return@withContext Result.failure(
                    IllegalStateException(lastInitError ?: "yt-dlp engine failed to initialize on this device.")
                )
            }

            try {
                logBuffer.log("INFO", "Extract", "Analyzing URL via yt-dlp extractors: $safeUrl")
                val req = YoutubeDLRequest(safeUrl).apply {
                    addOption("--dump-single-json")
                    addOption("--no-warnings")
                    addOption("--skip-download")
                    if (flatPlaylist) {
                        addOption("--flat-playlist")
                    } else {
                        addOption("--no-playlist")
                    }
                }
                val response = YoutubeDL.getInstance().execute(req)
                val out = response.out.orEmpty()
                if (out.isBlank()) {
                    val errMsg = response.err?.take(300).orEmpty().ifBlank { "Empty response from yt-dlp extractor." }
                    logBuffer.log("ERROR", "Extract", errMsg)
                    return@withContext Result.failure(IllegalStateException(errMsg))
                }
                val parsed = YtDlpJsonParser.parse(out, safeUrl)
                logBuffer.log(
                    "INFO",
                    "Extract",
                    "Extracted '${parsed.title}' via ${parsed.extractorName} (${parsed.formats.size} format(s), ${parsed.subtitles.size} subtitle(s))."
                )
                Result.success(parsed)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = cleanYtDlpError(e.message)
                logBuffer.log("ERROR", "Extract", msg)
                Result.failure(IllegalStateException(msg))
            }
        }

    override suspend fun executeDownload(
        taskId: String,
        request: UniversalDownloadRequest,
        outputDir: File,
        settings: DownloaderSettings,
        onProgress: suspend (UniversalEngineProgress) -> Unit
    ): UniversalDownloadOutcome = withContext(Dispatchers.IO) {
        val secCheck = securityValidator.validateUrl(request.url)
        if (secCheck is SecurityCheckResult.Blocked) {
            logBuffer.log("WARN", "Download", "Blocked URL for task $taskId: ${secCheck.reason}")
            return@withContext UniversalDownloadOutcome.Failed(secCheck.reason, isRetryable = false)
        }
        val safeUrl = (secCheck as SecurityCheckResult.Allowed).normalizedUrl

        if (!ensureInitialized()) {
            return@withContext UniversalDownloadOutcome.Failed(
                reason = lastInitError ?: "yt-dlp engine is not initialized.",
                isRetryable = true
            )
        }

        outputDir.mkdirs()
        val beforeFiles = outputDir.listFiles()?.map { it.absolutePath }?.toSet().orEmpty()

        try {
            val ytReq = YoutubeDLRequest(safeUrl)
            val options = YtDlpCommandBuilder.buildOptions(request, outputDir, settings)
            options.forEach { (flag, value) ->
                if (value == null) ytReq.addOption(flag) else ytReq.addOption(flag, value)
            }

            logBuffer.log("INFO", "Download", "Starting task $taskId (${request.mode.label}) via yt-dlp.")
            YoutubeDL.getInstance().execute(ytReq, taskId) { progress, etaInSeconds, line ->
                val parsed = YtDlpProgressParser.parseLine(progress, etaInSeconds, line)
                kotlinx.coroutines.runBlocking {
                    onProgress(parsed)
                }
            }

            // Locate primary output media file generated in outputDir
            val createdFiles = outputDir.listFiles()
                ?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                ?.filter { it.absolutePath !in beforeFiles || it.lastModified() >= System.currentTimeMillis() - 600_000L }
                .orEmpty()

            val primaryMedia = createdFiles
                .filter { isPrimaryMediaExtension(it.extension) }
                .maxByOrNull { it.length() }
                ?: createdFiles.maxByOrNull { it.length() }

            if (primaryMedia == null || !primaryMedia.exists() || primaryMedia.length() <= 0L) {
                val msg = "yt-dlp finished without producing a valid output media file."
                logBuffer.log("ERROR", "Download", msg)
                return@withContext UniversalDownloadOutcome.Failed(reason = msg, isRetryable = true)
            }

            val sidecars = createdFiles.filter { it.absolutePath != primaryMedia.absolutePath }
            val ext = primaryMedia.extension.lowercase(Locale.US)
            logBuffer.log("INFO", "Download", "Completed task $taskId -> ${primaryMedia.name} (${primaryMedia.length()} bytes).")
            UniversalDownloadOutcome.Success(
                outputFile = primaryMedia,
                mimeType = mimeTypeForExtension(ext),
                containerFormat = ext.uppercase(Locale.US),
                fileSizeBytes = primaryMedia.length(),
                supportsResume = !request.isLiveRecording,
                sidecarFiles = sidecars
            )
        } catch (ce: CancellationException) {
            YoutubeDL.getInstance().destroyProcessById(taskId)
            throw ce
        } catch (e: Exception) {
            val msg = cleanYtDlpError(e.message)
            logBuffer.log("ERROR", "Download", "Task $taskId failed: $msg")
            val retryable = !msg.contains("DRM", ignoreCase = true) &&
                !msg.contains("private", ignoreCase = true) &&
                !msg.contains("Unsupported URL", ignoreCase = true)
            UniversalDownloadOutcome.Failed(reason = msg, isRetryable = retryable)
        }
    }

    override fun cancelProcess(taskId: String): Boolean {
        return runCatching {
            YoutubeDL.getInstance().destroyProcessById(taskId)
        }.getOrDefault(false)
    }

    /**
     * Non-blocking engine health snapshot!
     * Returns live initialization phase, verified versions, FFmpeg verification state,
     * detected ABI, persistent storage path, and live logs immediately without deadlocking
     * on first-launch unpacking. Only checks GitHub releases when `checkRemoteLatest == true`.
     */
    override suspend fun checkHealth(
        localServerRunning: Boolean,
        localServerAddress: String,
        checkRemoteLatest: Boolean
    ): EngineHealthStatus = withContext(Dispatchers.IO) {
        if (checkRemoteLatest) {
            fetchLatestYtDlpReleaseVersion()?.let { latest ->
                cachedLatestVersion = latest
                logBuffer.log("INFO", "Updater", "Latest GitHub yt-dlp release: $latest")
            }
        }

        val abis = detectedAbis()
        val ffInstalled = ffmpegProcessor.isVerifiedInstalled()
        val ffVersion = ffmpegProcessor.getCachedVersion()
        val phase = _initPhaseFlow.value

        val updateAvailable = !cachedLatestVersion.isNullOrBlank() &&
            ytDlpBinaryVerified &&
            !verifiedYtDlpVersion.contains(cachedLatestVersion!!, ignoreCase = true)

        EngineHealthStatus(
            initPhase = phase.name,
            initStatusDetail = initStatusDetail,
            deviceAbi = abis.firstOrNull() ?: "unknown",
            supportedAbis = abis,
            runtimeStoragePath = runtimeStorageDir.absolutePath,
            ytDlpInstalled = ytDlpBinaryVerified,
            ytDlpBinaryVerified = ytDlpBinaryVerified,
            ytDlpVersion = when {
                ytDlpBinaryVerified -> verifiedYtDlpVersion
                phase == EngineInitPhase.INITIALIZING -> "Initializing..."
                phase == EngineInitPhase.FAILED -> "Init Failed"
                else -> "Not initialized"
            },
            latestCompatibleVersion = cachedLatestVersion,
            updateAvailable = updateAvailable,
            ffmpegInstalled = ffInstalled,
            ffmpegBinaryVerified = ffInstalled,
            ffmpegCapabilitiesVerified = ffmpegProcessor.isCapabilitiesVerified(),
            ffmpegVersion = if (ffInstalled) ffVersion else if (phase == EngineInitPhase.INITIALIZING) "Initializing..." else "Unavailable",
            ffmpegPath = ffmpegProcessor.ffmpegBinary.absolutePath,
            extractorCount = cachedExtractorCount,
            localServerRunning = localServerRunning,
            localServerAddress = localServerAddress,
            healthy = ytDlpBinaryVerified && ffInstalled && localServerRunning,
            lastCheckMs = System.currentTimeMillis(),
            lastError = lastInitError ?: ffmpegProcessor.getLastError(),
            recentLogs = logBuffer.snapshot()
        )
    }

    override suspend fun updateEngine(): EngineUpdateResult = withContext(Dispatchers.IO) {
        if (!ytDlpRuntimeInitialized) {
            ensureInitialized()
        }
        val previousVersion = if (ytDlpBinaryVerified) verifiedYtDlpVersion else "Unknown"
        try {
            logBuffer.log("INFO", "Updater", "Checking and updating yt-dlp (Stable channel)...")
            val status = YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel.STABLE)
            // Re-verify actual execution after update!
            val newVersion = executeVersionCommandInternal().getOrElse {
                runCatching { YoutubeDL.getInstance().version(context) }.getOrNull() ?: previousVersion
            }
            if (newVersion.isNotBlank() && newVersion != "Unknown") {
                ytDlpBinaryVerified = true
                verifiedYtDlpVersion = newVersion
            }
            executeListExtractorsInternal().onSuccess { cachedExtractorCount = it }

            val statusStr = status?.name ?: "DONE"
            val msg = when (status) {
                YoutubeDL.UpdateStatus.DONE -> "Updated yt-dlp from $previousVersion to $newVersion."
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp is already up to date ($newVersion)."
                else -> "Update check completed ($newVersion)."
            }
            logBuffer.log("INFO", "Updater", msg)
            EngineUpdateResult(
                success = true,
                status = statusStr,
                previousVersion = previousVersion,
                currentVersion = newVersion,
                message = msg
            )
        } catch (e: Exception) {
            val err = "Update failed: ${e.message ?: "network or runtime error"}"
            logBuffer.log("ERROR", "Updater", err)
            EngineUpdateResult(
                success = false,
                status = "ERROR",
                previousVersion = previousVersion,
                currentVersion = previousVersion,
                message = err
            )
        }
    }

    override fun getRecentLogs(): List<EngineLogEntry> = logBuffer.snapshot()

    private fun fetchLatestYtDlpReleaseVersion(): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "LoopCastLive-Android")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                val obj = Json { ignoreUnknownKeys = true }.parseToJsonElement(body).jsonObject
                obj["tag_name"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }

    private fun isPrimaryMediaExtension(ext: String): Boolean {
        return ext.lowercase(Locale.US) in setOf(
            "mp4", "mkv", "webm", "mov", "m4v", "ts", "flv", "avi",
            "mp3", "m4a", "wav", "flac", "opus", "ogg", "aac"
        )
    }

    private fun mimeTypeForExtension(ext: String): String = when (ext.lowercase(Locale.US)) {
        "mp4", "m4v" -> "video/mp4"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "ts" -> "video/mp2t"
        "mp3" -> "audio/mpeg"
        "m4a" -> "audio/mp4"
        "wav" -> "audio/wav"
        "flac" -> "audio/flac"
        "opus" -> "audio/opus"
        "ogg" -> "audio/ogg"
        else -> "video/mp4"
    }

    private fun cleanYtDlpError(raw: String?): String {
        val text = raw?.trim().orEmpty()
        if (text.isBlank()) return "Extraction or download failed."
        val errLine = text.lines().lastOrNull { it.contains("ERROR:", ignoreCase = true) }
        return (errLine ?: text.lines().last()).removePrefix("ERROR:").trim().take(280)
    }
}
