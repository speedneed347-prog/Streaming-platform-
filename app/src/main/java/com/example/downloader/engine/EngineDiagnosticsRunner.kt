package com.example.downloader.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import com.example.downloader.model.DiagnosticCheckResult
import com.example.downloader.model.DiagnosticStatus
import com.example.downloader.model.DiagnosticsReport
import com.example.downloader.model.DownloaderSettings
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.server.LocalDownloaderHttpServer
import com.example.downloader.storage.DownloadStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Runs 8 genuine, non-fabricated runtime diagnostic tests for LoopCast Live's Universal Downloader:
 * 1. yt-dlp version verification (executes actual `yt-dlp --version`)
 * 2. Extractor initialization verification (executes actual `yt-dlp --list-extractors`)
 * 3. FFmpeg execution verification (executes `libffmpeg.so -version`, A/V merge, and audio conversion)
 * 4. Local API connectivity verification (real HTTP GET /api/health, 401 auth test, and SSE /api/events probe)
 * 5. Storage permission & scoped storage readiness verification
 * 6. Temporary file creation, read-back, and cleanup verification
 * 7. Download directory write, read-back, and cleanup verification
 * 8. Network connectivity verification (ConnectivityManager + live HTTPS reachability check)
 */
class EngineDiagnosticsRunner(
    private val context: Context,
    private val engine: UniversalMediaEngine,
    private val ffmpegProcessor: FfmpegMediaProcessor,
    private val localServer: LocalDownloaderHttpServer,
    private val storageManager: DownloadStorageManager,
    private val logBuffer: EngineLogBuffer,
    private val settingsProvider: suspend () -> DownloaderSettings,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()
) {
    @Volatile
    private var lastReport: DiagnosticsReport = defaultPendingReport()

    fun getLastReport(): DiagnosticsReport = lastReport

    fun defaultPendingChecks(): List<DiagnosticCheckResult> = listOf(
        DiagnosticCheckResult(ID_YTDLP_VERSION, "yt-dlp Version Verification", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_EXTRACTORS, "Extractor Initialization", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_FFMPEG_EXEC, "FFmpeg Execution & Merge/Convert", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_LOCAL_API, "Local HTTP Server & SSE API", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_STORAGE_PERM, "Storage Access & Permissions", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_TEMP_FILE, "Temporary File Creation Test", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_DOWNLOAD_DIR, "Download Directory Write Test", DiagnosticStatus.PENDING, "Not run yet"),
        DiagnosticCheckResult(ID_NETWORK, "Network Connectivity Test", DiagnosticStatus.PENDING, "Not run yet")
    )

    private fun defaultPendingReport(): DiagnosticsReport {
        val abis = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())
        return DiagnosticsReport(
            generatedAtMs = 0L,
            deviceAbi = abis.firstOrNull() ?: "unknown",
            supportedAbis = abis,
            androidApiLevel = Build.VERSION.SDK_INT,
            runtimeStoragePath = File(context.noBackupFilesDir, "youtubedl-android").absolutePath,
            checks = defaultPendingChecks(),
            passedCount = 0,
            failedCount = 0,
            pendingCount = 8
        )
    }

    suspend fun runAllDiagnostics(): DiagnosticsReport = withContext(Dispatchers.IO) {
        logBuffer.log("INFO", "Diagnostics", "Starting full 8-check engine diagnostics suite...")
        val results = mutableListOf<DiagnosticCheckResult>()

        results += runCheck(ID_YTDLP_VERSION, "yt-dlp Version Verification") { checkYtDlpVersion() }
        results += runCheck(ID_EXTRACTORS, "Extractor Initialization") { checkExtractors() }
        results += runCheck(ID_FFMPEG_EXEC, "FFmpeg Execution & Merge/Convert") { checkFfmpegExecution() }
        results += runCheck(ID_LOCAL_API, "Local HTTP Server & SSE API") { checkLocalApiAndSse() }
        results += runCheck(ID_STORAGE_PERM, "Storage Access & Permissions") { checkStoragePermissions() }
        results += runCheck(ID_TEMP_FILE, "Temporary File Creation Test") { checkTempFileCreation() }
        results += runCheck(ID_DOWNLOAD_DIR, "Download Directory Write Test") { checkDownloadDirectoryWrite() }
        results += runCheck(ID_NETWORK, "Network Connectivity Test") { checkNetworkConnectivity() }

        val abis = runCatching { Build.SUPPORTED_ABIS?.toList().orEmpty() }.getOrDefault(emptyList())
        val passed = results.count { it.status == DiagnosticStatus.PASS }
        val failed = results.count { it.status == DiagnosticStatus.FAIL }
        val pending = results.count { it.status == DiagnosticStatus.PENDING || it.status == DiagnosticStatus.RUNNING }

        val report = DiagnosticsReport(
            generatedAtMs = System.currentTimeMillis(),
            deviceAbi = abis.firstOrNull() ?: "unknown",
            supportedAbis = abis,
            androidApiLevel = Build.VERSION.SDK_INT,
            runtimeStoragePath = File(context.noBackupFilesDir, "youtubedl-android").absolutePath,
            checks = results,
            passedCount = passed,
            failedCount = failed,
            pendingCount = pending
        )
        lastReport = report
        logBuffer.log(
            if (failed == 0) "INFO" else "WARN",
            "Diagnostics",
            "Diagnostics finished: $passed PASS, $failed FAIL, $pending PENDING."
        )
        report
    }

    private suspend fun runCheck(
        id: String,
        name: String,
        block: suspend () -> Triple<DiagnosticStatus, String, String>
    ): DiagnosticCheckResult {
        val start = System.currentTimeMillis()
        return try {
            val (status, summary, detail) = block()
            val duration = (System.currentTimeMillis() - start).coerceAtLeast(0L)
            logBuffer.log(
                if (status == DiagnosticStatus.PASS) "INFO" else "ERROR",
                "Diagnostics",
                "[$status] $name: $summary (${duration}ms)"
            )
            DiagnosticCheckResult(
                id = id,
                name = name,
                status = status,
                summary = summary,
                detail = detail,
                durationMs = duration,
                checkedAtMs = System.currentTimeMillis()
            )
        } catch (t: Throwable) {
            val duration = (System.currentTimeMillis() - start).coerceAtLeast(0L)
            val err = t.message ?: t::class.java.simpleName
            logBuffer.log("ERROR", "Diagnostics", "[FAIL] $name: $err")
            DiagnosticCheckResult(
                id = id,
                name = name,
                status = DiagnosticStatus.FAIL,
                summary = err.take(120),
                detail = t.stackTraceToString().take(500),
                durationMs = duration,
                checkedAtMs = System.currentTimeMillis()
            )
        }
    }

    // 1. Real yt-dlp --version check
    private suspend fun checkYtDlpVersion(): Triple<DiagnosticStatus, String, String> {
        val verRes = engine.verifyYtDlpVersionCommand()
        return verRes.fold(
            onSuccess = { version ->
                Triple(
                    DiagnosticStatus.PASS,
                    "yt-dlp $version executed successfully",
                    "Executed `yt-dlp --version` -> $version in ${File(context.noBackupFilesDir, "youtubedl-android").absolutePath}"
                )
            },
            onFailure = { err ->
                Triple(
                    DiagnosticStatus.FAIL,
                    "yt-dlp --version execution failed",
                    err.message ?: "Unknown yt-dlp error"
                )
            }
        )
    }

    // 2. Real yt-dlp --list-extractors check
    private suspend fun checkExtractors(): Triple<DiagnosticStatus, String, String> {
        val extRes = engine.verifyExtractorsLoaded()
        return extRes.fold(
            onSuccess = { count ->
                if (count > 0) {
                    Triple(
                        DiagnosticStatus.PASS,
                        "$count extractors loaded",
                        "Executed `yt-dlp --list-extractors`: $count active website extractors registered."
                    )
                } else {
                    Triple(
                        DiagnosticStatus.FAIL,
                        "0 extractors loaded",
                        "yt-dlp ran but returned an empty extractor list."
                    )
                }
            },
            onFailure = { err ->
                Triple(
                    DiagnosticStatus.FAIL,
                    "Extractor list verification failed",
                    err.message ?: "Unable to query yt-dlp extractors."
                )
            }
        )
    }

    // 3. Real FFmpeg execution + A/V merge + audio conversion self-test
    private suspend fun checkFfmpegExecution(): Triple<DiagnosticStatus, String, String> {
        val testDir = storageManager.getTaskWorkspaceDirectory("diag_ffmpeg")
        val selfTest = ffmpegProcessor.runFunctionalSelfTest(testDir)
        return if (selfTest.success) {
            Triple(DiagnosticStatus.PASS, selfTest.summary, selfTest.detail)
        } else {
            Triple(DiagnosticStatus.FAIL, selfTest.summary, selfTest.detail)
        }
    }

    // 4. Real Local HTTP Server GET /api/health, 401 auth test, and SSE /api/events probe
    private suspend fun checkLocalApiAndSse(): Triple<DiagnosticStatus, String, String> {
        if (!localServer.isRunning) {
            return Triple(
                DiagnosticStatus.FAIL,
                "Local HTTP server is not running",
                "ServerSocket on 127.0.0.1 is closed."
            )
        }
        val baseUrl = localServer.baseUrl

        // 4a. Unauthenticated probe MUST return 401
        val unauthCode = httpClient.newCall(
            Request.Builder().url("$baseUrl/api/health").get().build()
        ).execute().use { it.code }
        if (unauthCode != 401) {
            return Triple(
                DiagnosticStatus.FAIL,
                "Auth check failed (expected 401, got $unauthCode)",
                "Unauthenticated GET $baseUrl/api/health returned HTTP $unauthCode instead of 401."
            )
        }

        // 4b. Authenticated GET /api/health MUST return 200 with valid JSON
        val healthReq = Request.Builder()
            .url("$baseUrl/api/health")
            .header("Authorization", "Bearer ${localServer.sessionToken}")
            .get()
            .build()
        val (healthCode, healthBody) = httpClient.newCall(healthReq).execute().use { resp ->
            resp.code to resp.body?.string().orEmpty()
        }
        if (healthCode != 200 || !healthBody.contains("\"serverRunning\":true")) {
            return Triple(
                DiagnosticStatus.FAIL,
                "GET /api/health returned HTTP $healthCode",
                healthBody.take(300)
            )
        }

        // 4c. Authenticated SSE GET /api/events MUST stream `event: connected`
        val sseReq = Request.Builder()
            .url("$baseUrl/api/events")
            .header("Authorization", "Bearer ${localServer.sessionToken}")
            .header("Accept", "text/event-stream")
            .get()
            .build()
        val sseConnected = httpClient.newCall(sseReq).execute().use { resp ->
            if (!resp.isSuccessful) return@use false
            val reader = resp.body?.charStream()?.buffered() ?: return@use false
            val line1 = reader.readLine().orEmpty()
            val line2 = reader.readLine().orEmpty()
            line1.contains("event: connected") || line2.contains("\"ok\":true")
        }
        if (!sseConnected) {
            return Triple(
                DiagnosticStatus.FAIL,
                "SSE /api/events handshake failed",
                "GET $baseUrl/api/events did not emit initial connected event."
            )
        }

        return Triple(
            DiagnosticStatus.PASS,
            "127.0.0.1:${localServer.boundPort} • Auth(401/200) & SSE OK",
            "Verified GET $baseUrl/api/health (HTTP 200), unauthenticated rejection (HTTP 401), and live SSE stream on /api/events."
        )
    }

    // 5. Real Storage Permission & Scoped Storage Readiness
    private suspend fun checkStoragePermissions(): Triple<DiagnosticStatus, String, String> {
        val currentSettings = settingsProvider()
        val availableBytes = storageManager.getAvailableBytes()
        val customUriStr = currentSettings.customFolderUri
        val api = Build.VERSION.SDK_INT

        if (!customUriStr.isNullOrBlank()) {
            val uri = Uri.parse(customUriStr)
            val persisted = context.contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isWritePermission
            }
            val doc = runCatching { DocumentFile.fromTreeUri(context, uri) }.getOrNull()
            val writable = persisted && doc != null && doc.exists() && doc.canWrite()
            return if (writable) {
                Triple(
                    DiagnosticStatus.PASS,
                    "SAF folder writable (${currentSettings.storageFolderDisplay})",
                    "Persistable SAF write permission granted. Available free space: ${formatMb(availableBytes)} MB."
                )
            } else {
                Triple(
                    DiagnosticStatus.FAIL,
                    "Custom SAF folder permission lost or read-only",
                    "URI=$customUriStr, persisted=$persisted, canWrite=${doc?.canWrite()}. Re-select folder in Settings."
                )
            }
        }

        val mediaStoreScoped = api >= Build.VERSION_CODES.Q
        val appExternalState = Environment.getExternalStorageState()
        val hasEnoughSpace = availableBytes >= DownloadStorageManager.MIN_FREE_SPACE_BUFFER_BYTES
        return if (hasEnoughSpace) {
            val mode = if (mediaStoreScoped) {
                "Android $api Scoped MediaStore (no broad storage permission required)"
            } else {
                "Android $api App-Scoped External Storage (state=$appExternalState)"
            }
            Triple(
                DiagnosticStatus.PASS,
                "Storage ready (${formatMb(availableBytes)} MB free)",
                "$mode. Output target: ${currentSettings.storageFolderDisplay}."
            )
        } else {
            Triple(
                DiagnosticStatus.FAIL,
                "Low storage (${formatMb(availableBytes)} MB free)",
                "Less than 50 MB available for safe media downloads and FFmpeg merging."
            )
        }
    }

    // 6. Real Temporary File Creation, Read-Back & Cleanup Test
    private fun checkTempFileCreation(): Triple<DiagnosticStatus, String, String> {
        val probeFile = storageManager.getStagingFile("diag_temp_${System.currentTimeMillis()}", "tmp")
        val payload = "LoopCast-Temp-Probe-${System.currentTimeMillis()}"
        return try {
            probeFile.writeText(payload)
            val readBack = probeFile.readText()
            val deleted = probeFile.delete()
            if (readBack == payload && deleted) {
                Triple(
                    DiagnosticStatus.PASS,
                    "Temp staging read/write/delete OK",
                    "Verified ${probeFile.parentFile?.absolutePath} (${payload.length} bytes written, read back, and deleted)."
                )
            } else {
                Triple(
                    DiagnosticStatus.FAIL,
                    "Temp staging verification mismatch",
                    "readMatch=${readBack == payload}, deleted=$deleted, path=${probeFile.absolutePath}"
                )
            }
        } catch (e: Exception) {
            Triple(
                DiagnosticStatus.FAIL,
                "Temp file creation failed",
                "${e.message ?: e::class.java.simpleName} at ${probeFile.absolutePath}"
            )
        }
    }

    // 7. Real Download Directory Write, Read-Back & Cleanup Test
    private suspend fun checkDownloadDirectoryWrite(): Triple<DiagnosticStatus, String, String> {
        val workspaceDir = storageManager.getTaskWorkspaceDirectory("diag_write_${System.currentTimeMillis()}")
        val persistentRuntimeDir = File(context.noBackupFilesDir, "youtubedl-android").apply { mkdirs() }
        val payload = "LoopCast-Write-Probe-${System.currentTimeMillis()}"
        return try {
            val wsFile = File(workspaceDir, "probe.txt")
            wsFile.writeText(payload)
            val wsMatch = wsFile.readText() == payload
            wsFile.delete()
            workspaceDir.deleteRecursively()

            val rtFile = File(persistentRuntimeDir, ".write_probe")
            rtFile.writeText(payload)
            val rtMatch = rtFile.readText() == payload
            rtFile.delete()

            val currentSettings = settingsProvider()
            var safNote = "MediaStore / App storage active"
            if (!currentSettings.customFolderUri.isNullOrBlank()) {
                val tree = DocumentFile.fromTreeUri(context, Uri.parse(currentSettings.customFolderUri))
                val created = tree?.createFile("text/plain", ".loopcast_probe_${System.currentTimeMillis()}.txt")
                if (created != null) {
                    context.contentResolver.openOutputStream(created.uri)?.use { it.write(payload.toByteArray()) }
                    created.delete()
                    safNote = "Custom SAF folder write/delete OK"
                } else {
                    return Triple(
                        DiagnosticStatus.FAIL,
                        "Custom SAF folder write failed",
                        "Could not create probe file in ${currentSettings.storageFolderDisplay}"
                    )
                }
            }

            if (wsMatch && rtMatch) {
                Triple(
                    DiagnosticStatus.PASS,
                    "Workspace & persistent engine dir writable",
                    "Verified task workspace, persistent runtime dir (${persistentRuntimeDir.absolutePath}), and $safNote."
                )
            } else {
                Triple(
                    DiagnosticStatus.FAIL,
                    "Download directory read-back mismatch",
                    "workspaceMatch=$wsMatch, persistentRuntimeMatch=$rtMatch"
                )
            }
        } catch (e: Exception) {
            Triple(
                DiagnosticStatus.FAIL,
                "Download directory write failed",
                e.message ?: e::class.java.simpleName
            )
        }
    }

    // 8. Real Network Connectivity Check (ConnectivityManager + Live HTTPS Probe)
    private fun checkNetworkConnectivity(): Triple<DiagnosticStatus, String, String> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val hasInternetCap = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val transport = when {
            caps == null -> "None"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Other"
        }

        if (!hasInternetCap) {
            return Triple(
                DiagnosticStatus.FAIL,
                "No active internet network",
                "ConnectivityManager reports no active network with NET_CAPABILITY_INTERNET."
            )
        }

        return try {
            val req = Request.Builder()
                .url("https://clients3.google.com/generate_204")
                .head()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (resp.code in 200..399) {
                    Triple(
                        DiagnosticStatus.PASS,
                        "Online via $transport (HTTPS ${resp.code})",
                        "Verified active $transport transport and HTTPS reachability (HTTP ${resp.code})."
                    )
                } else {
                    Triple(
                        DiagnosticStatus.FAIL,
                        "HTTPS probe returned HTTP ${resp.code}",
                        "Transport=$transport, response code=${resp.code}"
                    )
                }
            }
        } catch (e: Exception) {
            Triple(
                DiagnosticStatus.FAIL,
                "Network probe failed ($transport)",
                e.message ?: e::class.java.simpleName
            )
        }
    }

    private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f", bytes / (1024.0 * 1024.0))

    companion object {
        const val ID_YTDLP_VERSION = "yt_dlp_version"
        const val ID_EXTRACTORS = "yt_dlp_extractors"
        const val ID_FFMPEG_EXEC = "ffmpeg_execution"
        const val ID_LOCAL_API = "local_api"
        const val ID_STORAGE_PERM = "storage_permission"
        const val ID_TEMP_FILE = "temp_file_creation"
        const val ID_DOWNLOAD_DIR = "download_dir_write"
        const val ID_NETWORK = "network_connectivity"

        const val SAMPLE_AUTHORIZED_TEST_URL =
            "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/ForBiggerBlazes.mp4"

        fun formatCopyableDiagnosticsReport(
            health: EngineHealthStatus,
            report: DiagnosticsReport?
        ): String = buildString {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            appendLine("=== LOOPCAST LIVE — UNIVERSAL ENGINE DIAGNOSTICS ===")
            appendLine("Timestamp: ${fmt.format(Date(System.currentTimeMillis()))}")
            appendLine("Device ABI: ${health.deviceAbi} (Supported: ${health.supportedAbis.joinToString(", ")})")
            appendLine("Android API: ${report?.androidApiLevel ?: Build.VERSION.SDK_INT}")
            appendLine("Persistent Runtime Path: ${health.runtimeStoragePath}")
            appendLine()
            appendLine("--- ENGINE STATUS ---")
            appendLine("Init Phase: ${health.initPhase} (${health.initStatusDetail})")
            appendLine("yt-dlp Installed & Verified: ${health.ytDlpInstalled} | Version: ${health.ytDlpVersion}")
            appendLine("Loaded Extractors: ${health.extractorCount}")
            appendLine("FFmpeg Installed & Verified: ${health.ffmpegInstalled} | Version: ${health.ffmpegVersion}")
            appendLine("FFmpeg Binary Path: ${health.ffmpegPath}")
            appendLine("FFmpeg Merge/Convert Verified: ${health.ffmpegCapabilitiesVerified}")
            appendLine("Local HTTP Server: ${if (health.localServerRunning) "RUNNING" else "STOPPED"} @ ${health.localServerAddress}")
            if (!health.lastError.isNullOrBlank()) {
                appendLine("Last Error: ${health.lastError}")
            }
            appendLine()
            appendLine("--- DIAGNOSTIC TESTS ---")
            val checks = report?.checks?.ifEmpty { health.diagnostics } ?: health.diagnostics
            if (checks.isEmpty()) {
                appendLine("(No diagnostic tests run yet)")
            } else {
                checks.forEach { c ->
                    appendLine("[${c.status.label}] ${c.name} (${c.durationMs}ms): ${c.summary}")
                    if (c.detail.isNotBlank()) {
                        appendLine("    ${c.detail.replace("\n", "\n    ")}")
                    }
                }
            }
            appendLine()
            appendLine("--- RECENT ENGINE LOGS (${health.recentLogs.size}) ---")
            health.recentLogs.take(60).forEach { entry ->
                appendLine("${fmt.format(Date(entry.timestampMs))} [${entry.level}] [${entry.source}] ${entry.message}")
            }
        }
    }
}
