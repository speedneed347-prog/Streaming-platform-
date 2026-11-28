package com.example.downloader.server

import com.example.downloader.engine.EngineLogBuffer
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

interface LocalDownloaderApiHandler {
    val eventsFlow: SharedFlow<DownloadEventDto>
    suspend fun handleExtract(request: ExtractApiRequest): Result<ExtractedMediaInfo>
    suspend fun handleFormats(url: String): Result<List<ExtractedFormat>>
    suspend fun handleStartDownload(request: UniversalDownloadRequest): ApiStatusResponse
    suspend fun handleGetDownloads(): List<DownloadTaskDto>
    suspend fun handleGetDownloadById(id: String): DownloadTaskDto?
    suspend fun handlePauseDownload(id: String): ApiStatusResponse
    suspend fun handleResumeDownload(id: String): ApiStatusResponse
    suspend fun handleCancelDownload(id: String): ApiStatusResponse
    suspend fun handleRetryDownload(id: String): ApiStatusResponse
    suspend fun handlePlaylist(request: PlaylistApiRequest): Result<ExtractedMediaInfo>
    suspend fun handleGetHistory(): List<DownloadTaskDto>
    suspend fun handleEngineStatus(checkRemoteLatest: Boolean): EngineHealthStatus
    suspend fun handleEngineInit(): EngineHealthStatus = handleEngineStatus(false)
    suspend fun handleEngineUpdate(): EngineUpdateResult
    suspend fun handleRunDiagnostics(): DiagnosticsReport = DiagnosticsReport()
    suspend fun handleStorageInfo(): StorageInfoDto
}

/**
 * Embedded Android local HTTP/1.1 + Server-Sent Events (SSE) server running directly inside the app.
 * - Strictly bound to 127.0.0.1 loopback (never exposed to public networks).
 * - Authenticated with a per-process 256-bit cryptographically random session token.
 * - Exposes REST API endpoints including `GET /api/health`, `POST /api/engine/init`,
 *   `POST /api/diagnostics/run`, plus real-time `/api/events` SSE stream.
 * - Records server lifecycle events and HTTP/auth/internal errors into `EngineLogBuffer`.
 */
class LocalDownloaderHttpServer(
    private val handler: LocalDownloaderApiHandler,
    private val preferredPort: Int = DEFAULT_PORT,
    private val logBuffer: EngineLogBuffer? = null
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val activeSseClients = AtomicInteger(0)

    val sessionToken: String = generateSessionToken()
    @Volatile var boundPort: Int = -1
        private set
    @Volatile var startedAtMs: Long = 0L
        private set

    val isRunning: Boolean
        get() = serverSocket?.isClosed == false && boundPort > 0
    val baseUrl: String
        get() = "http://127.0.0.1:$boundPort"
    val uptimeMs: Long
        get() = if (isRunning && startedAtMs > 0L) (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L) else 0L
    val connectedSseClients: Int
        get() = activeSseClients.get()

    fun start(): Int {
        if (isRunning) return boundPort
        val loopback = InetAddress.getByName("127.0.0.1")
        val socket = try {
            ServerSocket(preferredPort, 50, loopback)
        } catch (_: Exception) {
            ServerSocket(0, 50, loopback)
        }
        serverSocket = socket
        boundPort = socket.localPort
        startedAtMs = System.currentTimeMillis()
        logBuffer?.log("INFO", "HttpServer", "Bound loopback server strictly on 127.0.0.1:$boundPort (auth=Bearer 256-bit).")

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    launch { handleConnection(client) }
                } catch (e: Exception) {
                    if (!socket.isClosed) {
                        logBuffer?.log("ERROR", "HttpServer", "Accept loop error: ${e.message ?: e::class.java.simpleName}")
                    }
                    break
                }
            }
        }
        return boundPort
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        boundPort = -1
        startedAtMs = 0L
        acceptJob?.cancel()
        scope.cancel()
        logBuffer?.log("INFO", "HttpServer", "Local HTTP server stopped.")
    }

    private suspend fun handleConnection(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 180_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val request = readHttpRequest(input) ?: return
            if (!isAuthorized(request)) {
                logBuffer?.log("WARN", "HttpServer", "401 Unauthorized: ${request.method} ${request.path}")
                writeJsonResponse(output, 401, "Unauthorized", json.encodeToString(ApiStatusResponse(false, "Invalid or missing local API token.")))
                return
            }

            // SSE Real-Time Event Stream
            if (request.method == "GET" && request.path == "/api/events") {
                sock.soTimeout = 0
                handleSseStream(output)
                return
            }

            try {
                routeApiRequest(request, output)
            } catch (e: Exception) {
                val msg = e.message ?: "Internal local server error."
                logBuffer?.log("ERROR", "HttpServer", "500 on ${request.method} ${request.path}: $msg")
                writeJsonResponse(
                    output,
                    500,
                    "Internal Server Error",
                    json.encodeToString(ApiStatusResponse(false, msg))
                )
            }
        }
    }

    private suspend fun routeApiRequest(req: ParsedHttpRequest, output: OutputStream) {
        val path = req.path
        val method = req.method

        when {
            method == "GET" && path == "/api/health" -> {
                val engineStatus = handler.handleEngineStatus(checkRemoteLatest = false)
                val health = ServerHealthResponse(
                    ok = isRunning && engineStatus.ytDlpInstalled,
                    serverRunning = isRunning,
                    bindAddress = "127.0.0.1",
                    port = boundPort,
                    uptimeMs = uptimeMs,
                    authenticated = true,
                    sseClientsConnected = activeSseClients.get(),
                    engineStatus = engineStatus
                )
                writeJsonResponse(output, 200, "OK", json.encodeToString(health))
            }

            method == "POST" && path == "/api/engine/init" -> {
                val status = handler.handleEngineInit()
                writeJsonResponse(output, 200, "OK", json.encodeToString(status))
            }

            method == "POST" && path == "/api/diagnostics/run" -> {
                val report = handler.handleRunDiagnostics()
                writeJsonResponse(output, 200, "OK", json.encodeToString(report))
            }

            method == "POST" && path == "/api/extract" -> {
                val payload = runCatching { json.decodeFromString<ExtractApiRequest>(req.body) }.getOrNull()
                    ?: return writeJsonResponse(output, 400, "Bad Request", json.encodeToString(ApiStatusResponse(false, "Invalid JSON body.")))
                val res = handler.handleExtract(payload)
                res.fold(
                    onSuccess = { writeJsonResponse(output, 200, "OK", json.encodeToString(it)) },
                    onFailure = {
                        logBuffer?.log("ERROR", "HttpServer", "422 /api/extract: ${it.message}")
                        writeJsonResponse(output, 422, "Unprocessable Entity", json.encodeToString(ApiStatusResponse(false, it.message ?: "Extraction failed.")))
                    }
                )
            }

            method == "GET" && path == "/api/formats" -> {
                val url = req.queryParams["url"].orEmpty()
                if (url.isBlank()) {
                    return writeJsonResponse(output, 400, "Bad Request", json.encodeToString(ApiStatusResponse(false, "Missing 'url' query parameter.")))
                }
                val res = handler.handleFormats(url)
                res.fold(
                    onSuccess = { writeJsonResponse(output, 200, "OK", json.encodeToString(it)) },
                    onFailure = {
                        logBuffer?.log("ERROR", "HttpServer", "422 /api/formats: ${it.message}")
                        writeJsonResponse(output, 422, "Unprocessable Entity", json.encodeToString(ApiStatusResponse(false, it.message ?: "Format lookup failed.")))
                    }
                )
            }

            method == "POST" && path == "/api/download" -> {
                val payload = runCatching { json.decodeFromString<UniversalDownloadRequest>(req.body) }.getOrNull()
                    ?: return writeJsonResponse(output, 400, "Bad Request", json.encodeToString(ApiStatusResponse(false, "Invalid download request JSON.")))
                val resp = handler.handleStartDownload(payload)
                val code = if (resp.ok) 200 else 409
                writeJsonResponse(output, code, if (resp.ok) "OK" else "Conflict", json.encodeToString(resp))
            }

            method == "GET" && path == "/api/downloads" -> {
                val tasks = handler.handleGetDownloads()
                writeJsonResponse(output, 200, "OK", json.encodeToString(tasks))
            }

            method == "GET" && path.startsWith("/api/downloads/") && path.count { it == '/' } == 3 -> {
                val id = path.substringAfterLast('/')
                val task = handler.handleGetDownloadById(id)
                if (task != null) {
                    writeJsonResponse(output, 200, "OK", json.encodeToString(task))
                } else {
                    writeJsonResponse(output, 404, "Not Found", json.encodeToString(ApiStatusResponse(false, "Download task not found.")))
                }
            }

            method == "POST" && path.startsWith("/api/downloads/") && path.endsWith("/pause") -> {
                val id = path.removePrefix("/api/downloads/").removeSuffix("/pause")
                val resp = handler.handlePauseDownload(id)
                writeJsonResponse(output, 200, "OK", json.encodeToString(resp))
            }

            method == "POST" && path.startsWith("/api/downloads/") && path.endsWith("/resume") -> {
                val id = path.removePrefix("/api/downloads/").removeSuffix("/resume")
                val resp = handler.handleResumeDownload(id)
                writeJsonResponse(output, 200, "OK", json.encodeToString(resp))
            }

            method == "POST" && path.startsWith("/api/downloads/") && path.endsWith("/cancel") -> {
                val id = path.removePrefix("/api/downloads/").removeSuffix("/cancel")
                val resp = handler.handleCancelDownload(id)
                writeJsonResponse(output, 200, "OK", json.encodeToString(resp))
            }

            method == "POST" && path.startsWith("/api/downloads/") && path.endsWith("/retry") -> {
                val id = path.removePrefix("/api/downloads/").removeSuffix("/retry")
                val resp = handler.handleRetryDownload(id)
                writeJsonResponse(output, 200, "OK", json.encodeToString(resp))
            }

            method == "POST" && path == "/api/playlist" -> {
                val payload = runCatching { json.decodeFromString<PlaylistApiRequest>(req.body) }.getOrNull()
                    ?: return writeJsonResponse(output, 400, "Bad Request", json.encodeToString(ApiStatusResponse(false, "Invalid playlist JSON.")))
                val res = handler.handlePlaylist(payload)
                res.fold(
                    onSuccess = { writeJsonResponse(output, 200, "OK", json.encodeToString(it)) },
                    onFailure = {
                        logBuffer?.log("ERROR", "HttpServer", "422 /api/playlist: ${it.message}")
                        writeJsonResponse(output, 422, "Unprocessable Entity", json.encodeToString(ApiStatusResponse(false, it.message ?: "Playlist processing failed.")))
                    }
                )
            }

            method == "GET" && path == "/api/history" -> {
                val history = handler.handleGetHistory()
                writeJsonResponse(output, 200, "OK", json.encodeToString(history))
            }

            method == "GET" && path == "/api/engine/status" -> {
                val checkRemote = req.queryParams["checkUpdates"] == "true"
                val status = handler.handleEngineStatus(checkRemote)
                writeJsonResponse(output, 200, "OK", json.encodeToString(status))
            }

            method == "POST" && path == "/api/engine/update" -> {
                val update = handler.handleEngineUpdate()
                writeJsonResponse(output, 200, "OK", json.encodeToString(update))
            }

            method == "GET" && path == "/api/storage" -> {
                val storage = handler.handleStorageInfo()
                writeJsonResponse(output, 200, "OK", json.encodeToString(storage))
            }

            else -> {
                logBuffer?.log("WARN", "HttpServer", "404 Not Found: $method $path")
                writeJsonResponse(output, 404, "Not Found", json.encodeToString(ApiStatusResponse(false, "Endpoint not found: $method $path")))
            }
        }
    }

    private suspend fun handleSseStream(output: OutputStream) {
        activeSseClients.incrementAndGet()
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: text/event-stream; charset=utf-8\r\n")
            append("Cache-Control: no-cache\r\n")
            append("Connection: keep-alive\r\n\r\n")
            append("event: connected\ndata: {\"ok\":true}\n\n")
        }
        try {
            output.write(header.toByteArray(Charsets.UTF_8))
            output.flush()

            handler.eventsFlow.collect { event ->
                val payload = "event: ${event.eventType}\ndata: ${json.encodeToString(event)}\n\n"
                output.write(payload.toByteArray(Charsets.UTF_8))
                output.flush()
            }
        } catch (_: Exception) {
            // Client disconnected cleanly
        } finally {
            activeSseClients.decrementAndGet()
        }
    }

    private fun isAuthorized(req: ParsedHttpRequest): Boolean {
        val bearer = req.headers["authorization"]
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)
            ?.trim()
        val tokenHeader = req.headers["x-loopcast-token"]?.trim()
        val queryToken = req.queryParams["token"]?.trim()
        val candidate = bearer ?: tokenHeader ?: queryToken ?: return false
        return MessageDigest.isEqual(
            candidate.toByteArray(Charsets.UTF_8),
            sessionToken.toByteArray(Charsets.UTF_8)
        )
    }

    private fun readHttpRequest(input: BufferedInputStream): ParsedHttpRequest? {
        val headerBytes = readUntilHeaderEnd(input) ?: return null
        val headerText = String(headerBytes, Charsets.ISO_8859_1)
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.trim().orEmpty()
        val parts = requestLine.split(" ")
        if (parts.size < 2) return null

        val method = parts[0].uppercase(Locale.US)
        val fullTarget = parts[1]
        val path = fullTarget.substringBefore('?')
        val query = fullTarget.substringAfter('?', "")
        val queryParams = parseQueryParams(query)

        val headers = mutableMapOf<String, String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase(Locale.US)] =
                    line.substring(idx + 1).trim()
            }
        }

        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, MAX_BODY_BYTES) ?: 0
        val body = if (contentLength > 0) {
            val buf = ByteArray(contentLength)
            var offset = 0
            while (offset < contentLength) {
                val read = input.read(buf, offset, contentLength - offset)
                if (read == -1) break
                offset += read
            }
            String(buf, 0, offset, Charsets.UTF_8)
        } else {
            ""
        }

        return ParsedHttpRequest(method, path, queryParams, headers, body)
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        var matched = 0
        while (out.size() < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b == -1) return null
            out.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                else -> 0
            }
            if (matched == 4) return out.toByteArray()
        }
        return null
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        query.split("&").forEach { pair ->
            if (pair.isNotBlank()) {
                val k = URLDecoder.decode(pair.substringBefore('='), "UTF-8")
                val v = URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun writeJsonResponse(output: OutputStream, statusCode: Int, statusText: String, jsonBody: String) {
        val bytes = jsonBody.toByteArray(Charsets.UTF_8)
        val headers = buildString {
            append("HTTP/1.1 $statusCode $statusText\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        output.flush()
    }

    private data class ParsedHttpRequest(
        val method: String,
        val path: String,
        val queryParams: Map<String, String>,
        val headers: Map<String, String>,
        val body: String
    )

    companion object {
        const val DEFAULT_PORT = 17845
        private const val MAX_HEADER_BYTES = 32 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024

        private fun generateSessionToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}
