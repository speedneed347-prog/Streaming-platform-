package com.example.downloader.server

import com.example.downloader.model.ApiStatusResponse
import com.example.downloader.model.DiagnosticsReport
import com.example.downloader.model.DownloadEventDto
import com.example.downloader.model.DownloadTaskDto
import com.example.downloader.model.EngineHealthStatus
import com.example.downloader.model.EngineUpdateResult
import com.example.downloader.model.ExtractApiRequest
import com.example.downloader.model.ExtractedFormat
import com.example.downloader.model.ExtractedMediaInfo
import com.example.downloader.model.PlaylistApiRequest
import com.example.downloader.model.ServerHealthResponse
import com.example.downloader.model.StorageInfoDto
import com.example.downloader.model.UniversalDownloadRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Authenticated HTTP + SSE client used by LoopCast Live's UI layer to communicate with the
 * embedded local downloader server at http://127.0.0.1:<port>.
 */
class LocalDownloaderApiClient(
    private val server: LocalDownloaderHttpServer,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private fun ensureBaseUrl(): String {
        if (!server.isRunning) server.start()
        return server.baseUrl
    }

    private fun authBuilder(url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${server.sessionToken}")

    private fun parseError(text: String, code: Int, fallback: String): String {
        val parsed = runCatching { json.decodeFromString<ApiStatusResponse>(text).message }.getOrNull()
        return parsed?.takeIf { it.isNotBlank() } ?: "$fallback (HTTP $code)."
    }

    suspend fun getHealth(): ServerHealthResponse = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/health").get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseError(text, resp.code, "Health check failed"))
            }
            json.decodeFromString(text)
        }
    }

    suspend fun initializeEngine(): EngineHealthStatus = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/engine/init")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseError(text, resp.code, "Engine init request failed"))
            }
            json.decodeFromString(text)
        }
    }

    suspend fun runDiagnostics(): DiagnosticsReport = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/diagnostics/run")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseError(text, resp.code, "Diagnostics failed"))
            }
            json.decodeFromString(text)
        }
    }

    suspend fun extract(url: String, flatPlaylist: Boolean = false): Result<ExtractedMediaInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val body = json.encodeToString(ExtractApiRequest(url, flatPlaylist)).toRequestBody(jsonMediaType)
                val req = authBuilder("${ensureBaseUrl()}/api/extract").post(body).build()
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException(parseError(text, resp.code, "Extraction failed"))
                    }
                    json.decodeFromString<ExtractedMediaInfo>(text)
                }
            }
        }

    suspend fun getFormats(url: String): Result<List<ExtractedFormat>> = withContext(Dispatchers.IO) {
        runCatching {
            val encoded = URLEncoder.encode(url, "UTF-8")
            val req = authBuilder("${ensureBaseUrl()}/api/formats?url=$encoded").get().build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseError(text, resp.code, "Formats request failed"))
                }
                json.decodeFromString<List<ExtractedFormat>>(text)
            }
        }
    }

    suspend fun startDownload(request: UniversalDownloadRequest): ApiStatusResponse = withContext(Dispatchers.IO) {
        val body = json.encodeToString(request).toRequestBody(jsonMediaType)
        val req = authBuilder("${ensureBaseUrl()}/api/download").post(body).build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            runCatching { json.decodeFromString<ApiStatusResponse>(text) }
                .getOrElse { ApiStatusResponse(false, "Local API error (HTTP ${resp.code}).") }
        }
    }

    suspend fun getDownloads(): List<DownloadTaskDto> = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/downloads").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            json.decodeFromString(resp.body?.string().orEmpty())
        }
    }

    suspend fun getDownloadById(id: String): DownloadTaskDto? = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/downloads/$id").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext null
            json.decodeFromString(resp.body?.string().orEmpty())
        }
    }

    suspend fun pauseDownload(id: String): ApiStatusResponse = postAction("/api/downloads/$id/pause")
    suspend fun resumeDownload(id: String): ApiStatusResponse = postAction("/api/downloads/$id/resume")
    suspend fun cancelDownload(id: String): ApiStatusResponse = postAction("/api/downloads/$id/cancel")
    suspend fun retryDownload(id: String): ApiStatusResponse = postAction("/api/downloads/$id/retry")

    suspend fun processPlaylist(request: PlaylistApiRequest): Result<ExtractedMediaInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val body = json.encodeToString(request).toRequestBody(jsonMediaType)
            val req = authBuilder("${ensureBaseUrl()}/api/playlist").post(body).build()
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException(parseError(text, resp.code, "Playlist processing failed"))
                }
                json.decodeFromString<ExtractedMediaInfo>(text)
            }
        }
    }

    suspend fun getHistory(): List<DownloadTaskDto> = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/history").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@withContext emptyList()
            json.decodeFromString(resp.body?.string().orEmpty())
        }
    }

    suspend fun getEngineStatus(checkUpdates: Boolean = false): EngineHealthStatus = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/engine/status?checkUpdates=$checkUpdates").get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseError(text, resp.code, "Engine status check failed"))
            }
            json.decodeFromString(text)
        }
    }

    suspend fun updateEngine(): EngineUpdateResult = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/engine/update")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseError(text, resp.code, "Engine update failed"))
            }
            json.decodeFromString(text)
        }
    }

    suspend fun getStorage(): StorageInfoDto = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}/api/storage").get().build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException(parseError(text, resp.code, "Storage query failed"))
            }
            json.decodeFromString(text)
        }
    }

    /**
     * Subscribes to Server-Sent Events at GET /api/events for live real-time transfer progress.
     */
    fun observeEvents(): Flow<DownloadEventDto> = flow {
        val sseClient = client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val req = authBuilder("${ensureBaseUrl()}/api/events")
            .header("Accept", "text/event-stream")
            .get()
            .build()
        sseClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use
            val reader = resp.body?.charStream()?.buffered() ?: return@use
            while (currentCoroutineContext().isActive) {
                val line = reader.readLine() ?: break
                if (line.startsWith("data: ")) {
                    val dataJson = line.removePrefix("data: ").trim()
                    val event = runCatching { json.decodeFromString<DownloadEventDto>(dataJson) }.getOrNull()
                    if (event != null) emit(event)
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun postAction(path: String): ApiStatusResponse = withContext(Dispatchers.IO) {
        val req = authBuilder("${ensureBaseUrl()}$path")
            .post("{}".toRequestBody(jsonMediaType))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            runCatching { json.decodeFromString<ApiStatusResponse>(text) }
                .getOrElse { ApiStatusResponse(false, "Action failed (HTTP ${resp.code}).") }
        }
    }
}
