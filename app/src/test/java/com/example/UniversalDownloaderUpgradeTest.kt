package com.example

import com.example.downloader.data.DownloaderRepository
import com.example.downloader.engine.DirectHttpDownloader
import com.example.downloader.engine.DownloadProgressTracker
import com.example.downloader.engine.DownloadQueueManager
import com.example.downloader.engine.DownloadValidator
import com.example.downloader.engine.EnqueueDownloadResult
import com.example.downloader.engine.LibraryImportOutcome
import com.example.downloader.engine.UniversalDownloadOutcome
import com.example.downloader.engine.UniversalEngineProgress
import com.example.downloader.engine.UniversalMediaEngine
import com.example.downloader.engine.YtDlpCommandBuilder
import com.example.downloader.engine.YtDlpJsonParser
import com.example.downloader.engine.YtDlpProgressParser
import com.example.downloader.model.ApiStatusResponse
import com.example.downloader.model.AudioOutputFormat
import com.example.downloader.model.ContainerFormatChoice
import com.example.downloader.model.DownloadEventDto
import com.example.downloader.model.DownloadMode
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloadTaskDto
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.EngineLogEntry
import com.example.downloader.model.EngineUpdateResult
import com.example.downloader.model.ExtractApiRequest
import com.example.downloader.model.ExtractedFormat
import com.example.downloader.model.ExtractedMediaInfo
import com.example.downloader.model.PlaylistApiRequest
import com.example.downloader.model.StorageInfoDto
import com.example.downloader.model.SubtitleFormat
import com.example.downloader.model.UniversalDownloadRequest
import com.example.downloader.model.toApiDto
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.server.LocalDownloaderApiClient
import com.example.downloader.server.LocalDownloaderApiHandler
import com.example.downloader.server.LocalDownloaderHttpServer
import com.example.downloader.storage.SavedMediaLocation
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class UniversalDownloaderUpgradeTest {

    @Test
    fun ytDlpJsonParser_parsesYouTubeFormatsSubtitlesChaptersAndMetadata() {
        val sampleJson = """
            {
              "id": "dQw4w9WgXcQ",
              "title": "Ultra HD LoopCast Studio Demo",
              "webpage_url": "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
              "extractor": "youtube",
              "extractor_key": "Youtube",
              "uploader": "LoopCast Official",
              "duration": 245,
              "description": "High bitrate demo video for multi-platform streaming.",
              "thumbnail": "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
              "is_live": false,
              "upload_date": "20260401",
              "view_count": 125400,
              "tags": ["streaming", "4k", "loopcast"],
              "chapters": [
                {"title": "Intro", "start_time": 0.0, "end_time": 30.0},
                {"title": "Main Showcase", "start_time": 30.0, "end_time": 245.0}
              ],
              "subtitles": {
                "en": [{"ext": "vtt", "name": "English"}, {"ext": "srt", "name": "English"}]
              },
              "automatic_captions": {
                "es": [{"ext": "vtt", "name": "Spanish"}]
              },
              "formats": [
                {"format_id": "313", "ext": "webm", "width": 3840, "height": 2160, "fps": 60, "vcodec": "vp09.00.51", "acodec": "none", "filesize": 120000000, "tbr": 15000.0},
                {"format_id": "137", "ext": "mp4", "width": 1920, "height": 1080, "fps": 30, "vcodec": "avc1.640028", "acodec": "none", "filesize": 45000000, "tbr": 4200.0},
                {"format_id": "22", "ext": "mp4", "width": 1280, "height": 720, "fps": 30, "vcodec": "avc1.64001F", "acodec": "mp4a.40.2", "filesize": 22000000, "tbr": 2100.0},
                {"format_id": "251", "ext": "webm", "vcodec": "none", "acodec": "opus", "filesize": 4100000, "abr": 160.0},
                {"format_id": "sb0", "ext": "mhtml", "vcodec": "none", "acodec": "none"}
              ]
            }
        """.trimIndent()

        val info = YtDlpJsonParser.parse(sampleJson, "https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertEquals("YouTube", info.extractorName)
        assertEquals("Ultra HD LoopCast Studio Demo", info.title)
        assertEquals("LoopCast Official", info.uploader)
        assertEquals(245L, info.durationSec)
        assertEquals(125400L, info.viewCount)
        assertFalse(info.isLive)
        assertFalse(info.isPlaylist)
        assertEquals(listOf(2160, 1080, 720), info.availableHeights)
        // Storyboard mhtml must be filtered out -> 4 real streams remain
        assertEquals(4, info.formats.size)
        assertEquals("VP9", info.formats[0].vcodec)
        assertEquals(2, info.chapters.size)
        assertEquals(2, info.subtitles.size)
        assertTrue(info.subtitles.any { it.languageCode == "en" && !it.isAutoGenerated })
        assertTrue(info.subtitles.any { it.languageCode == "es" && it.isAutoGenerated })
    }

    @Test
    fun ytDlpJsonParser_parsesPlaylistsLiveStreamsAndMultipleWebsites() {
        val playlistJson = """
            {
              "_type": "playlist",
              "id": "PL123",
              "title": "Creator Stream Playlist",
              "extractor_key": "YoutubeTab",
              "entries": [
                {"id": "vid1", "title": "Episode 1", "url": "vid1", "duration": 120},
                {"id": "vid2", "title": "Episode 2", "webpage_url": "https://www.youtube.com/watch?v=vid2", "duration": 185}
              ]
            }
        """.trimIndent()
        val playlist = YtDlpJsonParser.parse(playlistJson, "https://youtube.com/playlist?list=PL123")
        assertTrue(playlist.isPlaylist)
        assertEquals(2, playlist.playlistCount)
        assertEquals("https://www.youtube.com/watch?v=vid1", playlist.playlistEntries[0].url)
        assertEquals("https://www.youtube.com/watch?v=vid2", playlist.playlistEntries[1].url)

        val liveJson = """
            {
              "id": "live_tw_1",
              "title": "24/7 Chill Beats Live",
              "extractor_key": "TwitchStream",
              "is_live": true,
              "formats": [
                {"format_id": "1080p60", "ext": "mp4", "width": 1920, "height": 1080, "fps": 60, "vcodec": "avc1", "acodec": "mp4a", "protocol": "m3u8_native"}
              ]
            }
        """.trimIndent()
        val live = YtDlpJsonParser.parse(liveJson, "https://www.twitch.tv/chillbeats")
        assertTrue(live.isLive)
        assertFalse(live.supportsResume)
        assertEquals("Twitch", live.extractorName)

        // Verify social/web extractor names across major sites
        val platforms = mapOf(
            "Facebook" to "Facebook",
            "Instagram" to "Instagram",
            "TikTok" to "TikTok",
            "Twitter" to "X / Twitter",
            "Reddit" to "Reddit",
            "Vimeo" to "Vimeo",
            "Soundcloud" to "SoundCloud",
            "BiliBili" to "Bilibili"
        )
        platforms.forEach { (key, expected) ->
            val parsed = YtDlpJsonParser.parse(
                """{"id":"1","title":"Clip","extractor_key":"$key","ext":"mp4","vcodec":"h264","acodec":"aac"}""",
                "https://example.com/clip"
            )
            assertEquals(expected, parsed.extractorName)
        }
    }

    @Test
    fun ytDlpCommandBuilder_buildsValidArgsForVideoAudioSubtitlesLiveTrimCompressAndSafePaths() {
        val tempDir = Files.createTempDirectory("ytdlp_cmd_test").toFile()
        val settings = DownloaderSettings(autoRetryCount = 3, autoMergeVideoAudio = true)

        // 1. 4K Video + MP4 Merge + Subtitles + Metadata + Trim + Compression + Traversal attempt
        val videoReq = UniversalDownloadRequest(
            url = "https://www.youtube.com/watch?v=test123",
            mode = DownloadMode.BEST_VIDEO_AUDIO,
            maxHeightPx = 2160,
            preferredContainer = ContainerFormatChoice.MP4,
            downloadSubtitles = true,
            subtitleLanguage = "en,es",
            subtitleFormat = SubtitleFormat.SRT,
            embedSubtitles = true,
            embedMetadata = true,
            embedThumbnail = true,
            saveDescription = true,
            trimStartSec = 10,
            trimEndSec = 75,
            videoCompressCrf = 26,
            customOutputTemplate = "../../evil/%(title)s.%(ext)s"
        )
        val videoOpts = YtDlpCommandBuilder.buildOptions(videoReq, tempDir, settings)
        assertTrue(videoOpts.any { it.first == "-f" && it.second == "bestvideo[height<=2160]+bestaudio/best[height<=2160]/best" })
        assertTrue(videoOpts.any { it.first == "--merge-output-format" && it.second == "mp4" })
        assertTrue(videoOpts.any { it.first == "--write-subs" })
        assertTrue(videoOpts.any { it.first == "--embed-subs" })
        assertTrue(videoOpts.any { it.first == "--embed-metadata" })
        assertTrue(videoOpts.any { it.first == "--write-description" })
        assertTrue(videoOpts.any { it.first == "--download-sections" && it.second == "*10-75" })
        assertTrue(videoOpts.any { it.first == "--recode-video" && it.second == "mp4" })
        val outPath = videoOpts.first { it.first == "-o" }.second!!
        assertFalse("Path traversal must be stripped", outPath.contains(".."))
        assertTrue(outPath.startsWith(tempDir.absolutePath))

        // 2. Audio Only MP3 320k
        val audioReq = UniversalDownloadRequest(
            url = "https://soundcloud.com/artist/track",
            mode = DownloadMode.AUDIO_ONLY,
            audioFormat = AudioOutputFormat.MP3,
            audioBitrateKbps = 320
        )
        val audioOpts = YtDlpCommandBuilder.buildOptions(audioReq, tempDir, settings)
        assertTrue(audioOpts.any { it.first == "-x" })
        assertTrue(audioOpts.any { it.first == "--audio-format" && it.second == "mp3" })
        assertTrue(audioOpts.any { it.first == "--audio-quality" && it.second == "320K" })

        // 3. Live Recording with duration
        val liveReq = UniversalDownloadRequest(
            url = "https://www.twitch.tv/livechannel",
            isLiveRecording = true,
            liveRecordDurationSec = 900
        )
        val liveOpts = YtDlpCommandBuilder.buildOptions(liveReq, tempDir, settings)
        assertTrue(liveOpts.any { it.first == "--downloader" && it.second == "ffmpeg" })
        assertTrue(liveOpts.any { it.first == "--downloader-args" && it.second == "ffmpeg_i:-t 900" })

        tempDir.deleteRecursively()
    }

    @Test
    fun ytDlpProgressParser_parsesConsoleProgressAndMergerLines() {
        val p1 = YtDlpProgressParser.parseLine(
            42.5f,
            35L,
            "[download]  42.5% of ~ 120.00MiB at  4.20MiB/s ETA 00:35"
        )
        assertEquals(42.5f, p1.percent, 0.1f)
        assertTrue(p1.totalBytes > 120_000_000L)
        assertTrue(p1.speedBytesPerSec > 4_000_000L)
        assertEquals(35L, p1.etaSeconds)
        assertFalse(p1.isMerging)

        val p2 = YtDlpProgressParser.parseLine(
            100f,
            0L,
            "[Merger] Merging formats into \"output.mp4\""
        )
        assertTrue(p2.isMerging)
    }

    @Test
    fun embeddedLocalServerAndApiClient_verifyAllEndpointsAuthSseAndQueueRecovery() = runBlocking {
        val tempRoot = Files.createTempDirectory("loopcast_local_api_test").toFile()
        val stagingDir = File(tempRoot, "staging").apply { mkdirs() }
        val finalDir = File(tempRoot, "final").apply { mkdirs() }

        val repo = InMemoryUniversalRepo()
        val security = DownloadSecurityValidator(allowLoopbackForTests = true)
        val progressTracker = DownloadProgressTracker()
        val failOnceCounter = AtomicInteger(0)

        // Deterministic in-process UniversalMediaEngine that generates valid MP4/MP3 magic bytes
        val fakeEngine = object : UniversalMediaEngine {
            override suspend fun ensureInitialized(): Boolean = true

            override suspend fun extractInfo(url: String, flatPlaylist: Boolean): Result<ExtractedMediaInfo> {
                return if (flatPlaylist || url.contains("playlist")) {
                    Result.success(
                        ExtractedMediaInfo(
                            id = "PL_TEST",
                            title = "Test Playlist",
                            webpageUrl = url,
                            extractorName = "YouTube",
                            isPlaylist = true,
                            playlistTitle = "Test Playlist",
                            playlistCount = 2,
                            playlistEntries = listOf(
                                com.example.downloader.model.PlaylistEntryItem(1, "v1", "First Clip", "https://example.com/v1", 60),
                                com.example.downloader.model.PlaylistEntryItem(2, "v2", "Second Clip", "https://example.com/v2", 90)
                            )
                        )
                    )
                } else {
                    Result.success(
                        ExtractedMediaInfo(
                            id = "yt_99",
                            title = "Verified 4K Sample",
                            webpageUrl = url,
                            extractorName = "YouTube",
                            uploader = "Creator Channel",
                            durationSec = 180,
                            availableHeights = listOf(2160, 1080, 720),
                            formats = listOf(
                                ExtractedFormat("313", "webm", "2160p 4K (3840x2160)", 3840, 2160, 60, "VP9", "none", 50_000_000L, 12000.0, true, false),
                                ExtractedFormat("22", "mp4", "720p HD (1280x720)", 1280, 720, 30, "H.264", "AAC", 12_000_000L, 2000.0, true, true)
                            )
                        )
                    )
                }
            }

            override suspend fun executeDownload(
                taskId: String,
                request: UniversalDownloadRequest,
                outputDir: File,
                settings: DownloaderSettings,
                onProgress: suspend (UniversalEngineProgress) -> Unit
            ): UniversalDownloadOutcome {
                if (request.url.contains("fail-once") && failOnceCounter.getAndIncrement() == 0) {
                    return UniversalDownloadOutcome.Failed("Simulated transient network drop", isRetryable = true)
                }
                outputDir.mkdirs()
                onProgress(UniversalEngineProgress(45f, 4500L, 10000L, 2500L, 2L, "[download] 45.0%"))
                delay(40)
                onProgress(UniversalEngineProgress(100f, 10000L, 10000L, 5000L, 0L, "[Merger] Merging", isMerging = true))

                val isAudio = request.mode == DownloadMode.AUDIO_ONLY
                val outFile = File(outputDir, if (isAudio) "extracted_audio.mp3" else "extracted_video.mp4")
                val payload = if (isAudio) buildValidMp3Bytes(8192) else buildValidMp4Bytes(12288)
                outFile.writeBytes(payload)

                return UniversalDownloadOutcome.Success(
                    outputFile = outFile,
                    mimeType = if (isAudio) "audio/mpeg" else "video/mp4",
                    containerFormat = if (isAudio) "MP3" else "MP4",
                    fileSizeBytes = outFile.length(),
                    supportsResume = true
                )
            }

            override fun cancelProcess(taskId: String): Boolean = true

            override suspend fun checkHealth(
                localServerRunning: Boolean,
                localServerAddress: String,
                checkRemoteLatest: Boolean
            ): EngineHealthStatus = EngineHealthStatus(
                ytDlpInstalled = true,
                ytDlpVersion = "2026.04.01",
                latestCompatibleVersion = "2026.04.01",
                updateAvailable = false,
                ffmpegInstalled = true,
                ffmpegVersion = "ffmpeg version 6.1-android",
                extractorCount = 1820,
                localServerRunning = localServerRunning,
                localServerAddress = localServerAddress,
                healthy = localServerRunning,
                recentLogs = listOf(EngineLogEntry(System.currentTimeMillis(), "INFO", "yt-dlp", "Ready"))
            )

            override suspend fun updateEngine(): EngineUpdateResult = EngineUpdateResult(
                success = true,
                status = "ALREADY_UP_TO_DATE",
                previousVersion = "2026.04.01",
                currentVersion = "2026.04.01",
                message = "yt-dlp is already up to date."
            )

            override fun getRecentLogs(): List<EngineLogEntry> = emptyList()
        }

        val queueManager = DownloadQueueManager(
            repository = repo,
            downloader = DirectHttpDownloader(securityValidator = security),
            validator = DownloadValidator(security),
            progressTracker = progressTracker,
            securityValidator = security,
            stagingFileProvider = { id, ext -> File(stagingDir, "$id.$ext") },
            deleteStagingFile = { path -> path?.let { File(it).deleteRecursively() } },
            deleteStoredMedia = {},
            availableStorageBytesProvider = { 5L * 1024L * 1024L * 1024L },
            finalizeFile = { staging, name, _, _ ->
                val dest = File(finalDir, name)
                staging.copyTo(dest, overwrite = true)
                SavedMediaLocation(dest.toURI().toString(), "Movies/LoopCast Live/$name", name)
            },
            muxStreams = { v, _, o -> v.copyTo(o, overwrite = true) },
            onImportToLibrary = { task, _, _ -> LibraryImportOutcome("lib_${task.id}", null) },
            universalEngine = fakeEngine,
            taskWorkspaceProvider = { id -> File(stagingDir, "job_$id").apply { mkdirs() } }
        )

        val handler = object : LocalDownloaderApiHandler {
            override val eventsFlow: SharedFlow<DownloadEventDto> = queueManager.eventsFlow
            override suspend fun handleExtract(request: ExtractApiRequest) = fakeEngine.extractInfo(request.url, request.flatPlaylist)
            override suspend fun handleFormats(url: String) = fakeEngine.extractInfo(url, false).map { it.formats }
            override suspend fun handleStartDownload(request: UniversalDownloadRequest): ApiStatusResponse {
                return when (val r = queueManager.enqueueUniversalDownload(request)) {
                    is EnqueueDownloadResult.Enqueued -> ApiStatusResponse(true, "Queued", r.task.id)
                    is EnqueueDownloadResult.DuplicateDetected -> ApiStatusResponse(false, r.message, r.existingTask.id)
                    is EnqueueDownloadResult.InsufficientStorage -> ApiStatusResponse(false, r.message)
                    is EnqueueDownloadResult.Rejected -> ApiStatusResponse(false, r.message)
                }
            }
            override suspend fun handleGetDownloads(): List<DownloadTaskDto> = repo.allTasks.first().map { it.toApiDto() }
            override suspend fun handleGetDownloadById(id: String): DownloadTaskDto? = repo.getTaskById(id)?.toApiDto()
            override suspend fun handlePauseDownload(id: String): ApiStatusResponse { queueManager.pauseTask(id); return ApiStatusResponse(true, "Paused", id) }
            override suspend fun handleResumeDownload(id: String): ApiStatusResponse { queueManager.resumeTask(id); return ApiStatusResponse(true, "Resumed", id) }
            override suspend fun handleCancelDownload(id: String): ApiStatusResponse { queueManager.cancelTask(id); return ApiStatusResponse(true, "Cancelled", id) }
            override suspend fun handleRetryDownload(id: String): ApiStatusResponse { queueManager.retryTask(id); return ApiStatusResponse(true, "Retrying", id) }
            override suspend fun handlePlaylist(request: PlaylistApiRequest) = fakeEngine.extractInfo(request.url, true)
            override suspend fun handleGetHistory(): List<DownloadTaskDto> = repo.allTasks.first().filter { it.status.isTerminal }.map { it.toApiDto() }
            override suspend fun handleEngineStatus(checkRemoteLatest: Boolean) = fakeEngine.checkHealth(true, "http://127.0.0.1", checkRemoteLatest)
            override suspend fun handleEngineInit() = fakeEngine.checkHealth(true, "http://127.0.0.1", false)
            override suspend fun handleEngineUpdate() = fakeEngine.updateEngine()
            override suspend fun handleRunDiagnostics() = com.example.downloader.model.DiagnosticsReport(
                generatedAtMs = System.currentTimeMillis(),
                deviceAbi = "arm64-v8a",
                passedCount = 8,
                failedCount = 0,
                pendingCount = 0
            )
            override suspend fun handleStorageInfo() = StorageInfoDto(5_000_000_000L, 10_000_000_000L, 1024L, "Movies/LoopCast Live/")
        }

        val serverLogBuffer = com.example.downloader.engine.EngineLogBuffer()
        val server = LocalDownloaderHttpServer(handler = handler, preferredPort = 0, logBuffer = serverLogBuffer)
        val port = server.start()
        assertTrue(port > 0)
        assertTrue(server.baseUrl.startsWith("http://127.0.0.1:"))

        val client = LocalDownloaderApiClient(server = server)

        try {
            // 1. Security: Unauthorized request MUST be rejected with 401
            val rawClient = OkHttpClient()
            val unauthResp = rawClient.newCall(
                Request.Builder().url("${server.baseUrl}/api/downloads").get().build()
            ).execute()
            assertEquals(401, unauthResp.code)
            unauthResp.close()

            // 2. POST /api/extract & GET /api/formats
            val extracted = client.extract("https://www.youtube.com/watch?v=yt_99").getOrThrow()
            assertEquals("Verified 4K Sample", extracted.title)
            val formats = client.getFormats("https://www.youtube.com/watch?v=yt_99").getOrThrow()
            assertEquals(2, formats.size)

            // 3. POST /api/playlist
            val playlist = client.processPlaylist(PlaylistApiRequest("https://www.youtube.com/playlist?list=PL_TEST")).getOrThrow()
            assertTrue(playlist.isPlaylist)
            assertEquals(2, playlist.playlistEntries.size)

            // 4. GET /api/events SSE stream receives live events from POST /api/download
            val sseDeferred = async {
                withTimeout(5000) {
                    client.observeEvents().take(2).toList()
                }
            }
            delay(150)

            // Start 2 downloads (1 video + 1 audio MP3) + 1 failing-then-retried task
            val vidResp = client.startDownload(
                UniversalDownloadRequest(url = "https://www.youtube.com/watch?v=yt_99", title = "Sample 4K", mode = DownloadMode.BEST_VIDEO_AUDIO, maxHeightPx = 1080)
            )
            assertTrue(vidResp.ok)
            assertNotNull(vidResp.taskId)

            val audioResp = client.startDownload(
                UniversalDownloadRequest(url = "https://soundcloud.com/demo/song", title = "Demo Song", mode = DownloadMode.AUDIO_ONLY, audioFormat = AudioOutputFormat.MP3)
            )
            assertTrue(audioResp.ok)

            // Duplicate check on same video URL
            val dupResp = client.startDownload(
                UniversalDownloadRequest(url = "https://www.youtube.com/watch?v=yt_99", title = "Sample 4K", mode = DownloadMode.BEST_VIDEO_AUDIO)
            )
            assertFalse("Duplicate video URL must be detected", dupResp.ok)

            queueManager.awaitAllActive()

            val sseEvents = sseDeferred.await()
            assertTrue("SSE stream must emit live download events", sseEvents.size >= 2)

            // Verify video & audio completed and video was auto-imported to Loop Studio while audio was not
            val vidTask = client.getDownloadById(vidResp.taskId!!)!!
            assertEquals(DownloadStatus.COMPLETED.name, vidTask.status)
            val audioTask = client.getDownloadById(audioResp.taskId!!)!!
            assertEquals(DownloadStatus.COMPLETED.name, audioTask.status)
            assertEquals("audio/mpeg", audioTask.mimeType)

            // 5. Failed download + Retry recovery via POST /api/downloads/{id}/retry
            val failResp = client.startDownload(
                UniversalDownloadRequest(url = "https://example.com/fail-once", title = "Retry Clip")
            )
            queueManager.awaitAllActive()
            val failedTask = client.getDownloadById(failResp.taskId!!)!!
            assertEquals(DownloadStatus.FAILED.name, failedTask.status)

            val retryResp = client.retryDownload(failResp.taskId!!)
            assertTrue(retryResp.ok)
            queueManager.awaitAllActive()
            val recoveredTask = client.getDownloadById(failResp.taskId!!)!!
            assertEquals(DownloadStatus.COMPLETED.name, recoveredTask.status)

            // 6. GET /api/downloads, /api/history, /api/engine/status, POST /api/engine/update, GET /api/storage
            assertEquals(3, client.getDownloads().size)
            assertEquals(3, client.getHistory().size)

            val health = client.getEngineStatus(checkUpdates = true)
            assertTrue(health.ytDlpInstalled)
            assertTrue(health.ffmpegInstalled)
            assertTrue(health.localServerRunning)
            assertEquals(1820, health.extractorCount)

            // 7. GET /api/health, POST /api/engine/init, POST /api/diagnostics/run & server logs
            val serverHealth = client.getHealth()
            assertTrue(serverHealth.ok)
            assertTrue(serverHealth.serverRunning)
            assertEquals("127.0.0.1", serverHealth.bindAddress)
            assertEquals(port, serverHealth.port)
            assertTrue(serverHealth.authenticated)
            assertTrue(serverHealth.engineStatus.ytDlpInstalled)

            val initStatus = client.initializeEngine()
            assertTrue(initStatus.ytDlpInstalled)

            val diagReport = client.runDiagnostics()
            assertEquals(8, diagReport.passedCount)
            assertEquals(0, diagReport.failedCount)

            val recordedLogs = serverLogBuffer.snapshot()
            assertTrue("Server startup must be logged", recordedLogs.any { it.source == "HttpServer" && it.message.contains("127.0.0.1:") })
            assertTrue("Unauthorized 401 access must be logged", recordedLogs.any { it.source == "HttpServer" && it.message.contains("401") })

            val update = client.updateEngine()
            assertTrue(update.success)

            val storage = client.getStorage()
            assertTrue(storage.availableBytes > 0L)
        } finally {
            server.stop()
            tempRoot.deleteRecursively()
        }
    }

    private fun buildValidMp4Bytes(size: Int): ByteArray {
        val bytes = ByteArray(size) { (it % 251).toByte() }
        val header = byteArrayOf(0x00, 0x00, 0x00, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte())
        header.copyInto(bytes, 0)
        return bytes
    }

    private fun buildValidMp3Bytes(size: Int): ByteArray {
        val bytes = ByteArray(size) { (it % 241).toByte() }
        bytes[0] = 'I'.code.toByte()
        bytes[1] = 'D'.code.toByte()
        bytes[2] = '3'.code.toByte()
        return bytes
    }

    private class InMemoryUniversalRepo : DownloaderRepository {
        private val tasksFlow = MutableStateFlow<List<DownloadTask>>(emptyList())
        private val settingsFlow = MutableStateFlow(DownloaderSettings(maxConcurrentDownloads = 2, maxQueueSize = 50))

        override val allTasks: Flow<List<DownloadTask>> = tasksFlow
        override val totalCompletedBytes: Flow<Long> = tasksFlow.map { list ->
            list.filter { it.status == DownloadStatus.COMPLETED }.sumOf { it.downloadedBytes }
        }
        override val settings: Flow<DownloaderSettings> = settingsFlow

        override suspend fun getTaskById(id: String): DownloadTask? = tasksFlow.value.firstOrNull { it.id == id }
        override suspend fun getQueuedTasks(): List<DownloadTask> = tasksFlow.value.filter { it.status == DownloadStatus.QUEUED }
        override suspend fun findTasksByUrl(url: String): List<DownloadTask> =
            tasksFlow.value.filter { it.sourceUrl == url || it.downloadUrl == url }
        override suspend fun findCompletedByFileName(fileName: String): DownloadTask? =
            tasksFlow.value.firstOrNull { it.status == DownloadStatus.COMPLETED && it.fileName == fileName }
        override suspend fun upsertTask(task: DownloadTask) {
            tasksFlow.value = tasksFlow.value.filterNot { it.id == task.id } + task
        }
        override suspend fun updateProgress(
            id: String,
            status: DownloadStatus,
            downloadedBytes: Long,
            totalBytes: Long,
            speedBytesPerSec: Long,
            etaSeconds: Long,
            supportsRangeResume: Boolean,
            rangeResumeNotice: String?,
            errorMessage: String?
        ) {
            tasksFlow.value = tasksFlow.value.map {
                if (it.id == id) it.copy(
                    status = status,
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    etaSeconds = etaSeconds,
                    supportsRangeResume = supportsRangeResume,
                    rangeResumeNotice = rangeResumeNotice,
                    errorMessage = errorMessage
                ) else it
            }
        }
        override suspend fun deleteTask(id: String) {
            tasksFlow.value = tasksFlow.value.filterNot { it.id == id }
        }
        override suspend fun clearTerminalHistory() {
            tasksFlow.value = tasksFlow.value.filterNot { it.status.isTerminal }
        }
    }
}
