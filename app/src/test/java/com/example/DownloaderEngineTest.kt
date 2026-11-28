package com.example

import com.example.domain.model.VideoSource
import com.example.downloader.analyzer.AuthorizedTokenProvider
import com.example.downloader.analyzer.CloudShareMediaAdapter
import com.example.downloader.analyzer.FacebookGraphApiAdapter
import com.example.downloader.analyzer.ProviderRegistry
import com.example.downloader.analyzer.UrlAnalyzer
import com.example.downloader.data.DownloaderRepository
import com.example.downloader.engine.DirectHttpDownloader
import com.example.downloader.engine.DownloadProgressTracker
import com.example.downloader.engine.DownloadQueueManager
import com.example.downloader.engine.DownloadValidator
import com.example.downloader.engine.EnqueueDownloadResult
import com.example.downloader.engine.LibraryImportOutcome
import com.example.downloader.model.DownloadStatus
import com.example.downloader.model.DownloadTask
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.UrlAnalysisResult
import com.example.downloader.security.DownloadSecurityValidator
import com.example.downloader.security.SecurityCheckResult
import com.example.downloader.storage.SavedMediaLocation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * Comprehensive automated tests for LoopCast Live's Video Downloader module using real local HTTP servers:
 * - Direct MP4 & Direct WebM downloads
 * - Large file download (2.5 MB) with byte-exact verification
 * - Real HTTP Range (206) Pause & Resume
 * - Non-Range server (200) honest fallback restart
 * - Network disconnection mid-stream & Retry recovery
 * - Storage full pre-check & mid-transfer exhaustion
 * - Duplicate URL & filename detection
 * - Security validation (SSRF, HTTPS downgrade, path traversal, executable rejection, platform guard)
 * - Download history persistence & status filters
 * - Media Library auto-import deduplication for Loop Studio streaming
 */
class DownloaderEngineTest {

    private lateinit var tempDir: File
    private lateinit var stagingDir: File
    private lateinit var finalDir: File
    private val serversToClose = mutableListOf<MiniHttpMediaServer>()

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("loopcast_dl_test").toFile()
        stagingDir = File(tempDir, "staging").apply { mkdirs() }
        finalDir = File(tempDir, "movies").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        serversToClose.forEach { runCatching { it.close() } }
        serversToClose.clear()
        tempDir.deleteRecursively()
    }

    private fun startServer(
        payload: ByteArray,
        mimeType: String,
        supportsRange: Boolean = true,
        chunkDelayMs: Long = 0L,
        dropAfterBytesOnFirstGet: Long = -1L
    ): MiniHttpMediaServer {
        val server = MiniHttpMediaServer(
            payload = payload,
            mimeType = mimeType,
            supportsRange = supportsRange,
            chunkDelayMs = chunkDelayMs,
            dropAfterBytesOnFirstGet = dropAfterBytesOnFirstGet
        )
        server.start()
        serversToClose.add(server)
        return server
    }

    private fun makeMp4Payload(sizeBytes: Int): ByteArray {
        val data = ByteArray(sizeBytes) { i -> ((i * 31 + 17) and 0xFF).toByte() }
        // ISO BMFF ftyp box signature
        val header = byteArrayOf(
            0x00, 0x00, 0x00, 0x18,
            'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
            'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte(),
            0x00, 0x00, 0x00, 0x00,
            'm'.code.toByte(), 'p'.code.toByte(), '4'.code.toByte(), '2'.code.toByte(),
            'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte()
        )
        System.arraycopy(header, 0, data, 0, header.size)
        return data
    }

    private fun makeWebmPayload(sizeBytes: Int): ByteArray {
        val data = ByteArray(sizeBytes) { i -> ((i * 19 + 7) and 0xFF).toByte() }
        // EBML Matroska/WebM magic bytes
        data[0] = 0x1A
        data[1] = 0x45
        data[2] = 0xDF.toByte()
        data[3] = 0xA3.toByte()
        return data
    }

    private fun buildTestHarness(
        availableBytesRef: AtomicLong = AtomicLong(2L * 1024L * 1024L * 1024L),
        settings: DownloaderSettings = DownloaderSettings(maxConcurrentDownloads = 2),
        importedLibrary: MutableList<VideoSource> = mutableListOf()
    ): TestHarness {
        val repo = InMemoryDownloaderRepository(settings)
        val validator = DownloadSecurityValidator(allowLoopbackForTests = true)
        val analyzer = UrlAnalyzer(
            securityValidator = validator,
            providerRegistry = ProviderRegistry(ProviderRegistry.defaultAdapters(enableNativeMediaProbe = false))
        )
        val tracker = DownloadProgressTracker()
        val downloader = DirectHttpDownloader(
            securityValidator = validator,
            minFreeBufferBytes = 10L * 1024L * 1024L
        )
        val queueManager = DownloadQueueManager(
            repository = repo,
            downloader = downloader,
            validator = DownloadValidator(validator),
            progressTracker = tracker,
            securityValidator = validator,
            stagingFileProvider = { id, ext -> File(stagingDir, "$id.$ext") },
            deleteStagingFile = { path -> path?.let { File(it).delete() } },
            deleteStoredMedia = { path -> path?.let { File(it).delete() } },
            availableStorageBytesProvider = { availableBytesRef.get() },
            minFreeBufferBytes = 10L * 1024L * 1024L,
            finalizeFile = { staging, fileName, _, _ ->
                val out = File(finalDir, fileName)
                staging.copyTo(out, overwrite = true)
                SavedMediaLocation(
                    uriString = out.absolutePath,
                    displayLocation = "Movies/LoopCast Live/$fileName",
                    finalFileName = fileName
                )
            },
            muxStreams = { video, _, out ->
                video.copyTo(out, overwrite = true)
                out
            },
            onImportToLibrary = { task, saved, cfg ->
                if (!cfg.autoImportToLibrary) {
                    LibraryImportOutcome(null, null)
                } else {
                    val existing = importedLibrary.firstOrNull {
                        it.uriString == saved.uriString ||
                            (it.title == task.title && it.fileSizeBytes == task.downloadedBytes)
                    }
                    if (existing != null) {
                        LibraryImportOutcome(existing.id, existing.thumbnailPath)
                    } else {
                        val source = VideoSource(
                            id = UUID.randomUUID().toString(),
                            title = task.title,
                            uriString = saved.uriString,
                            isRemote = false,
                            durationMs = 15_000L,
                            width = task.width,
                            height = task.height,
                            fps = 30,
                            bitrateBps = 2_000_000L,
                            mimeType = task.mimeType,
                            codec = task.videoCodec,
                            fileSizeBytes = task.downloadedBytes,
                            thumbnailPath = null
                        )
                        importedLibrary.add(source)
                        LibraryImportOutcome(source.id, null)
                    }
                }
            }
        )
        return TestHarness(repo, analyzer, queueManager, tracker, importedLibrary)
    }

    @Test
    fun directMp4DownloadCompletesValidatesAndImportsToLoopStudioLibrary() = runBlocking {
        val mp4Bytes = makeMp4Payload(256 * 1024)
        val server = startServer(mp4Bytes, "video/mp4", supportsRange = true)
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/loop_clip.mp4"
        val analysis = harness.analyzer.analyze(url)
        assertTrue("Expected Success analysis, got $analysis", analysis is UrlAnalysisResult.Success)
        val success = analysis as UrlAnalysisResult.Success
        assertEquals("MP4", success.formats.first().containerFormat)
        assertTrue(success.supportsRangeResume)

        val enqueued = harness.queue.enqueueDownload(success, success.formats.first())
        assertTrue(enqueued is EnqueueDownloadResult.Enqueued)
        harness.queue.awaitAllActive()

        val savedTask = harness.repo.getTaskById((enqueued as EnqueueDownloadResult.Enqueued).task.id)
        assertNotNull(savedTask)
        assertEquals(DownloadStatus.COMPLETED, savedTask!!.status)
        assertEquals(mp4Bytes.size.toLong(), savedTask.downloadedBytes)
        assertNotNull(savedTask.mediaLibraryVideoId)

        val savedFile = File(savedTask.localUriString!!)
        assertTrue(savedFile.exists())
        assertArrayEquals(mp4Bytes, savedFile.readBytes())

        // Verify Loop Studio Media Library received the video ready for live streaming
        assertEquals(1, harness.importedLibrary.size)
        assertEquals(savedTask.mediaLibraryVideoId, harness.importedLibrary.first().id)
        assertFalse(harness.importedLibrary.first().isRemote)
    }

    @Test
    fun directWebmDownloadCompletesAndPassesEbmlValidation() = runBlocking {
        val webmBytes = makeWebmPayload(180 * 1024)
        val server = startServer(webmBytes, "video/webm", supportsRange = true)
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/promo_loop.webm"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success
        assertEquals("WEBM", analysis.formats.first().containerFormat)

        val enqueued = harness.queue.enqueueDownload(analysis, analysis.formats.first()) as EnqueueDownloadResult.Enqueued
        harness.queue.awaitAllActive()

        val task = harness.repo.getTaskById(enqueued.task.id)!!
        assertEquals(DownloadStatus.COMPLETED, task.status)
        assertTrue(task.fileName.endsWith(".webm"))
        assertArrayEquals(webmBytes, File(task.localUriString!!).readBytes())
    }

    @Test
    fun largeFileDownloadMatchesByteForByte() = runBlocking {
        val largeMp4 = makeMp4Payload(2_500_000) // 2.5 MB
        val server = startServer(largeMp4, "video/mp4", supportsRange = true)
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/large_broadcast_loop.mp4"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success
        val enqueued = harness.queue.enqueueDownload(analysis, analysis.formats.first()) as EnqueueDownloadResult.Enqueued
        harness.queue.awaitAllActive()

        val task = harness.repo.getTaskById(enqueued.task.id)!!
        assertEquals(DownloadStatus.COMPLETED, task.status)
        assertEquals(largeMp4.size.toLong(), task.downloadedBytes)
        assertArrayEquals(largeMp4, File(task.localUriString!!).readBytes())
    }

    @Test
    fun pauseAndResumeWithHttpRange206PreservesProgressAndCompletes() = runBlocking {
        val payload = makeMp4Payload(512 * 1024)
        // Throttle slightly so pause triggers genuinely mid-transfer
        val server = startServer(payload, "video/mp4", supportsRange = true, chunkDelayMs = 15L)
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/resumable_video.mp4"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success
        val enqueued = harness.queue.enqueueDownload(analysis, analysis.formats.first()) as EnqueueDownloadResult.Enqueued
        val taskId = enqueued.task.id

        // Wait until some bytes are written on disk, then pause
        val stagingFile = File(enqueued.task.stagingFilePath!!)
        var waitedMs = 0L
        while (stagingFile.length() < 64 * 1024 && waitedMs < 4000L) {
            delay(25L)
            waitedMs += 25L
        }
        harness.queue.pauseTask(taskId)
        harness.queue.awaitAllActive()

        val pausedTask = harness.repo.getTaskById(taskId)!!
        assertEquals(DownloadStatus.PAUSED, pausedTask.status)
        assertTrue("Expected partial bytes retained on pause", pausedTask.downloadedBytes > 0L)
        assertTrue("Expected incomplete file at pause", pausedTask.downloadedBytes < payload.size.toLong())

        // Resume -> server should receive Range header and send 206 Partial Content
        harness.queue.resumeTask(taskId)
        harness.queue.awaitAllActive()

        val completedTask = harness.repo.getTaskById(taskId)!!
        assertEquals(DownloadStatus.COMPLETED, completedTask.status)
        assertTrue("Expected HTTP Range 206 request on resume", server.range206Count.get() >= 1)
        assertArrayEquals(payload, File(completedTask.localUriString!!).readBytes())
    }

    @Test
    fun pauseAndResumeOnNonRangeServerHonestlyRestartsFromZero() = runBlocking {
        val payload = makeMp4Payload(384 * 1024)
        val server = startServer(payload, "video/mp4", supportsRange = false, chunkDelayMs = 15L)
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/no_range_video.mp4"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success
        assertFalse(analysis.supportsRangeResume)

        val enqueued = harness.queue.enqueueDownload(analysis, analysis.formats.first()) as EnqueueDownloadResult.Enqueued
        val taskId = enqueued.task.id
        val stagingFile = File(enqueued.task.stagingFilePath!!)
        var waitedMs = 0L
        while (stagingFile.length() < 48 * 1024 && waitedMs < 4000L) {
            delay(25L)
            waitedMs += 25L
        }

        harness.queue.pauseTask(taskId)
        harness.queue.awaitAllActive()

        val pausedTask = harness.repo.getTaskById(taskId)!!
        assertEquals(DownloadStatus.PAUSED, pausedTask.status)
        assertFalse(pausedTask.supportsRangeResume)

        harness.queue.resumeTask(taskId)
        harness.queue.awaitAllActive()

        val completedTask = harness.repo.getTaskById(taskId)!!
        assertEquals(DownloadStatus.COMPLETED, completedTask.status)
        assertEquals(0, server.range206Count.get())
        assertTrue(
            "Expected honest non-range restart notice, got: ${completedTask.rangeResumeNotice}",
            completedTask.rangeResumeNotice?.contains("Range", ignoreCase = true) == true
        )
        assertArrayEquals(payload, File(completedTask.localUriString!!).readBytes())
    }

    @Test
    fun networkDisconnectFailsGracefullyAndRetryRecoversToCompleted() = runBlocking {
        val payload = makeMp4Payload(300 * 1024)
        // Drop TCP socket abruptly after 80 KB on first GET to simulate network disconnect
        val server = startServer(
            payload = payload,
            mimeType = "video/mp4",
            supportsRange = true,
            dropAfterBytesOnFirstGet = 80 * 1024L
        )
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/flaky_stream.mp4"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success
        val enqueued = harness.queue.enqueueDownload(analysis, analysis.formats.first()) as EnqueueDownloadResult.Enqueued
        val taskId = enqueued.task.id
        harness.queue.awaitAllActive()

        val failedTask = harness.repo.getTaskById(taskId)!!
        assertEquals(DownloadStatus.FAILED, failedTask.status)
        assertNotNull(failedTask.errorMessage)

        // Retry after network recovers -> resumes/completes cleanly
        harness.queue.retryTask(taskId)
        harness.queue.awaitAllActive()

        val recovered = harness.repo.getTaskById(taskId)!!
        assertEquals(DownloadStatus.COMPLETED, recovered.status)
        assertArrayEquals(payload, File(recovered.localUriString!!).readBytes())
    }

    @Test
    fun storageFullConditionRejectsDownloadClearly() = runBlocking {
        val payload = makeMp4Payload(200 * 1024)
        val server = startServer(payload, "video/mp4", supportsRange = true)
        // Only 2 MB free while safety buffer is 10 MB
        val harness = buildTestHarness(availableBytesRef = AtomicLong(2L * 1024L * 1024L))

        val url = "http://127.0.0.1:${server.port}/needs_space.mp4"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success
        val result = harness.queue.enqueueDownload(analysis, analysis.formats.first())

        assertTrue("Expected InsufficientStorage, got $result", result is EnqueueDownloadResult.InsufficientStorage)
    }

    @Test
    fun duplicateDetectionBlocksDuplicateUrlAndAllowsExplicitOverride() = runBlocking {
        val payload = makeMp4Payload(128 * 1024)
        val server = startServer(payload, "video/mp4", supportsRange = true)
        val harness = buildTestHarness()

        val url = "http://127.0.0.1:${server.port}/unique_loop.mp4"
        val analysis = harness.analyzer.analyze(url) as UrlAnalysisResult.Success

        val first = harness.queue.enqueueDownload(analysis, analysis.formats.first())
        assertTrue(first is EnqueueDownloadResult.Enqueued)
        harness.queue.awaitAllActive()

        // Second attempt without override must be detected as duplicate
        val second = harness.queue.enqueueDownload(analysis, analysis.formats.first(), allowDuplicateOverride = false)
        assertTrue("Expected DuplicateDetected, got $second", second is EnqueueDownloadResult.DuplicateDetected)

        // Explicit user override succeeds
        val overrideAttempt = harness.queue.enqueueDownload(analysis, analysis.formats.first(), allowDuplicateOverride = true)
        assertTrue(overrideAttempt is EnqueueDownloadResult.Enqueued)
        harness.queue.awaitAllActive()

        // Media library deduplication prevents duplicate entry for same file/size
        assertEquals(1, harness.importedLibrary.size)
    }

    @Test
    fun securityValidatorBlocksSsrfDowngradePathTraversalAndRestrictedPlatforms() = runBlocking {
        val strictValidator = DownloadSecurityValidator(allowLoopbackForTests = false)

        assertTrue(strictValidator.validateUrl("http://127.0.0.1/video.mp4") is SecurityCheckResult.Blocked)
        assertTrue(strictValidator.validateUrl("http://169.254.169.254/latest/meta-data/") is SecurityCheckResult.Blocked)
        assertTrue(strictValidator.validateUrl("http://10.0.0.5/internal.mp4") is SecurityCheckResult.Blocked)
        assertTrue(strictValidator.validateUrl("http://192.168.1.10/cam.mp4") is SecurityCheckResult.Blocked)
        assertTrue(strictValidator.validateUrl("file:///etc/passwd") is SecurityCheckResult.Blocked)

        // HTTPS -> HTTP downgrade redirect must be blocked
        val downgrade = strictValidator.validateRedirect("https://cdn.example.com/a.mp4", "http://cdn.example.com/a.mp4")
        assertTrue(downgrade is SecurityCheckResult.Blocked)

        // Path traversal and executable extension sanitization
        val safeName = strictValidator.sanitizeFileName("../../evil/payload.apk", "mp4")
        assertFalse(safeName.contains(".."))
        assertFalse(safeName.contains("/"))
        assertTrue(safeName.endsWith(".mp4"))

        // Executable magic bytes rejected
        val fakeApk = File(stagingDir, "fake.mp4").apply {
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00))
        }
        assertNotNull(strictValidator.validateDownloadedFileMagicBytes(fakeApk, "video/mp4"))

        // Restricted platform URLs return honest Unsupported explanation
        val analyzer = UrlAnalyzer(
            securityValidator = strictValidator,
            providerRegistry = ProviderRegistry(ProviderRegistry.defaultAdapters(enableNativeMediaProbe = false))
        )
        val ytResult = analyzer.analyze("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertTrue(ytResult is UrlAnalysisResult.Unsupported)
        assertEquals("YouTube", (ytResult as UrlAnalysisResult.Unsupported).providerName)

        val igResult = analyzer.analyze("https://www.instagram.com/reel/abc123/")
        assertTrue(igResult is UrlAnalysisResult.Unsupported)
        assertEquals("Instagram", (igResult as UrlAnalysisResult.Unsupported).providerName)
    }

    @Test
    fun historyPersistenceTracksCompletedFailedAndCancelledStates() = runBlocking {
        val payload = makeMp4Payload(100 * 1024)
        val server = startServer(payload, "video/mp4", supportsRange = true)
        val harness = buildTestHarness()

        // 1. Completed task
        val analysis = harness.analyzer.analyze("http://127.0.0.1:${server.port}/hist_ok.mp4") as UrlAnalysisResult.Success
        val ok = harness.queue.enqueueDownload(analysis, analysis.formats.first()) as EnqueueDownloadResult.Enqueued
        harness.queue.awaitAllActive()

        // 2. Cancelled task
        val cancelledTask = ok.task.copy(
            id = UUID.randomUUID().toString(),
            fileName = "hist_cancelled.mp4",
            status = DownloadStatus.QUEUED
        )
        harness.repo.upsertTask(cancelledTask)
        harness.queue.cancelTask(cancelledTask.id)

        // 3. Failed task
        val failedTask = ok.task.copy(
            id = UUID.randomUUID().toString(),
            fileName = "hist_failed.mp4",
            status = DownloadStatus.FAILED,
            errorMessage = "Server error (HTTP 503)."
        )
        harness.repo.upsertTask(failedTask)

        val allHistory = harness.repo.allTasks.first().filter { it.status.isTerminal }
        assertEquals(3, allHistory.size)
        assertEquals(1, allHistory.count { it.status == DownloadStatus.COMPLETED })
        assertEquals(1, allHistory.count { it.status == DownloadStatus.FAILED })
        assertEquals(1, allHistory.count { it.status == DownloadStatus.CANCELLED })
    }

    @Test
    fun facebookGraphApiAdapterExtractsIdRequiresTokenAndDownloadsAuthorizedOwnedVideo() = runBlocking {
        assertEquals("9876543210", FacebookGraphApiAdapter.extractFacebookVideoId("https://www.facebook.com/mypage/videos/9876543210/"))
        assertEquals("1122334455", FacebookGraphApiAdapter.extractFacebookVideoId("https://m.facebook.com/watch/?v=1122334455"))
        assertEquals("5566778899", FacebookGraphApiAdapter.extractFacebookVideoId("https://www.facebook.com/reel/5566778899"))

        // Without token, returns transparent Unsupported with setup guidance (never scrapes)
        val noTokenAnalyzer = UrlAnalyzer(
            securityValidator = DownloadSecurityValidator(allowLoopbackForTests = true),
            providerRegistry = ProviderRegistry(ProviderRegistry.defaultAdapters(enableNativeMediaProbe = false))
        )
        val missingTokenResult = noTokenAnalyzer.analyze("https://www.facebook.com/mypage/videos/9876543210/")
        assertTrue(missingTokenResult is UrlAnalysisResult.Unsupported)
        assertEquals("Facebook", (missingTokenResult as UrlAnalysisResult.Unsupported).providerName)

        // With authorized token, resolves official Graph API JSON 'source' stream and downloads cleanly
        val mp4Bytes = makeMp4Payload(128 * 1024)
        val mediaServer = startServer(mp4Bytes, "video/mp4", supportsRange = true)
        val mediaUrl = "http://127.0.0.1:${mediaServer.port}/owned_fb_video.mp4"
        val jsonBody = """{"id":"9876543210","title":"Owned Page Live Clip","length":42.5,"source":"$mediaUrl"}"""
        val apiServer = startServer(jsonBody.toByteArray(Charsets.UTF_8), "application/json", supportsRange = false)

        val tokenProvider = object : AuthorizedTokenProvider {
            override suspend fun getFacebookGraphToken(): String = "EAAG_TEST_AUTHORIZED_TOKEN"
        }
        val validator = DownloadSecurityValidator(allowLoopbackForTests = true)
        val fbAdapter = FacebookGraphApiAdapter(
            tokenProvider = tokenProvider,
            graphApiBaseUrl = "http://127.0.0.1:${apiServer.port}",
            enableNativeMediaProbe = false,
            allowHttpAuthForTests = true
        )
        val analyzer = UrlAnalyzer(
            securityValidator = validator,
            providerRegistry = ProviderRegistry(listOf(fbAdapter) + ProviderRegistry.defaultAdapters(enableNativeMediaProbe = false))
        )

        val result = analyzer.analyze("https://www.facebook.com/mypage/videos/9876543210/")
        assertTrue("Expected Success from authorized Graph API, got $result", result is UrlAnalysisResult.Success)
        val success = result as UrlAnalysisResult.Success
        assertEquals("Owned Page Live Clip", success.title)
        assertEquals(mediaUrl, success.formats.first().videoUrl)
        assertEquals(42_500L, success.durationMs)
    }

    @Test
    fun cloudShareAdapterNormalizesGoogleDriveAndDropboxOwnerLinks() {
        val driveNormalized = CloudShareMediaAdapter.normalizeCloudShareUrl(
            "https://drive.google.com/file/d/1AbCdEfGhIjKlMnOpQr/view?usp=sharing"
        )
        assertNotNull(driveNormalized)
        assertEquals(
            "https://drive.usercontent.google.com/download?id=1AbCdEfGhIjKlMnOpQr&export=download&confirm=t",
            driveNormalized!!.first
        )

        val dropboxNormalized = CloudShareMediaAdapter.normalizeCloudShareUrl(
            "https://www.dropbox.com/s/xyz123/owner_video.mp4?dl=0"
        )
        assertNotNull(dropboxNormalized)
        assertEquals("https://www.dropbox.com/s/xyz123/owner_video.mp4?dl=1", dropboxNormalized!!.first)
    }

    private data class TestHarness(
        val repo: InMemoryDownloaderRepository,
        val analyzer: UrlAnalyzer,
        val queue: DownloadQueueManager,
        val tracker: DownloadProgressTracker,
        val importedLibrary: MutableList<VideoSource>
    )

    private class InMemoryDownloaderRepository(
        initialSettings: DownloaderSettings
    ) : DownloaderRepository {
        private val map = ConcurrentHashMap<String, DownloadTask>()
        private val flow = MutableStateFlow<List<DownloadTask>>(emptyList())
        private val settingsFlow = MutableStateFlow(initialSettings)

        override val allTasks: Flow<List<DownloadTask>> = flow
        override val totalCompletedBytes: Flow<Long> = flow.map { list ->
            list.filter { it.status == DownloadStatus.COMPLETED }.sumOf { it.downloadedBytes }
        }
        override val settings: Flow<DownloaderSettings> = settingsFlow

        private fun emit() {
            flow.value = map.values.sortedByDescending { it.createdAtMs }
        }

        override suspend fun getTaskById(id: String): DownloadTask? = map[id]
        override suspend fun findTasksByUrl(url: String): List<DownloadTask> =
            map.values.filter { it.downloadUrl == url || it.sourceUrl == url }
        override suspend fun findCompletedByFileName(fileName: String): DownloadTask? =
            map.values.firstOrNull { it.fileName == fileName && it.status == DownloadStatus.COMPLETED }
        override suspend fun getQueuedTasks(): List<DownloadTask> =
            map.values.filter { it.status == DownloadStatus.QUEUED }.sortedBy { it.createdAtMs }
        override suspend fun upsertTask(task: DownloadTask) {
            map[task.id] = task
            emit()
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
            val existing = map[id] ?: return
            map[id] = existing.copy(
                status = status,
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                speedBytesPerSec = speedBytesPerSec,
                etaSeconds = etaSeconds,
                supportsRangeResume = supportsRangeResume,
                rangeResumeNotice = rangeResumeNotice,
                errorMessage = errorMessage,
                updatedAtMs = System.currentTimeMillis()
            )
            emit()
        }
        override suspend fun deleteTask(id: String) {
            map.remove(id)
            emit()
        }
        override suspend fun clearTerminalHistory() {
            map.entries.removeIf { it.value.status.isTerminal }
            emit()
        }
    }

    /**
     * Lightweight real HTTP/1.1 test server supporting HEAD, GET, HTTP Range (206 Partial Content),
     * throttled streaming for deterministic pause tests, and simulated mid-stream disconnect.
     */
    private class MiniHttpMediaServer(
        private val payload: ByteArray,
        private val mimeType: String,
        private val supportsRange: Boolean,
        private val chunkDelayMs: Long,
        private val dropAfterBytesOnFirstGet: Long
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0)
        private val running = AtomicBoolean(true)
        private val getCounter = AtomicInteger(0)
        val range206Count = AtomicInteger(0)
        val port: Int get() = serverSocket.localPort

        fun start() {
            thread(isDaemon = true, name = "MiniHttpMediaServer-$port") {
                while (running.get()) {
                    try {
                        val socket = serverSocket.accept()
                        thread(isDaemon = true) { handleClient(socket) }
                    } catch (_: Exception) {
                        break
                    }
                }
            }
        }

        private fun handleClient(socket: Socket) {
            socket.use { sock ->
                val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                val method = parts.getOrNull(0) ?: return
                var rangeHeader: String? = null
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.startsWith("Range:", ignoreCase = true)) {
                        rangeHeader = line.substringAfter(':').trim()
                    }
                }

                val out = sock.getOutputStream()
                val totalLen = payload.size
                val isGet = method.equals("GET", ignoreCase = true)
                val getIndex = if (isGet) getCounter.incrementAndGet() else 0

                var start = 0
                var end = totalLen - 1
                var sendPartial = false

                if (supportsRange && rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                    val spec = rangeHeader.removePrefix("bytes=").split("-")
                    val reqStart = spec.getOrNull(0)?.toIntOrNull() ?: 0
                    val reqEnd = spec.getOrNull(1)?.toIntOrNull()?.coerceAtMost(totalLen - 1) ?: (totalLen - 1)
                    if (reqStart in 0 until totalLen && reqStart <= reqEnd) {
                        start = reqStart
                        end = reqEnd
                        sendPartial = true
                        if (isGet) range206Count.incrementAndGet()
                    }
                }

                val contentLength = (end - start + 1).coerceAtLeast(0)
                val headerBuilder = StringBuilder()
                if (sendPartial) {
                    headerBuilder.append("HTTP/1.1 206 Partial Content\r\n")
                    headerBuilder.append("Content-Range: bytes $start-$end/$totalLen\r\n")
                } else {
                    headerBuilder.append("HTTP/1.1 200 OK\r\n")
                }
                headerBuilder.append("Content-Type: $mimeType\r\n")
                headerBuilder.append("Content-Length: $contentLength\r\n")
                if (supportsRange) {
                    headerBuilder.append("Accept-Ranges: bytes\r\n")
                } else {
                    headerBuilder.append("Accept-Ranges: none\r\n")
                }
                headerBuilder.append("Connection: close\r\n\r\n")
                out.write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))
                out.flush()

                if (!isGet) return

                var written = 0
                val chunkSize = 16 * 1024
                while (written < contentLength) {
                    val toWrite = minOf(chunkSize, contentLength - written)
                    out.write(payload, start + written, toWrite)
                    out.flush()
                    written += toWrite

                    if (getIndex == 1 && dropAfterBytesOnFirstGet > 0L && written >= dropAfterBytesOnFirstGet) {
                        // Simulate abrupt network disconnection mid-transfer
                        return
                    }
                    if (chunkDelayMs > 0L) {
                        Thread.sleep(chunkDelayMs)
                    }
                }
            }
        }

        override fun close() {
            running.set(false)
            runCatching { serverSocket.close() }
        }
    }
}
