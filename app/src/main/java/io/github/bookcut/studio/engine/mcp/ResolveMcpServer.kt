package io.github.bookcut.studio.engine.mcp

import android.content.Context
import io.github.bookcut.studio.core.state.McpRuntimeUi
import io.github.bookcut.studio.core.state.ResolveController
import io.github.bookcut.studio.engine.scripting.ResolveScriptingEngine
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Pure-JDK Model Context Protocol (MCP) Streamable HTTP / JSON-RPC 2.0 Server for BookCut Studio
 * (`protocolVersion = "2025-03-26"`).
 *
 * Transport & Protocol Stack:
 * - Binds a local (`127.0.0.1`) or LAN (`0.0.0.0`) TCP `ServerSocket` (default port `11440`, with automatic
 *   fallback port probing) governed by System Preferences scripting security modes (`None`, `Local`, `Network`).
 * - Parses HTTP/1.1 `Content-Length` and `Transfer-Encoding: chunked` payloads, handles CORS preflight
 *   (`OPTIONS`), exposes `GET /health` readiness JSON and `GET /sse` legacy SSE endpoint discovery, and
 *   serves Streamable HTTP JSON-RPC 2.0 single & batch requests on `POST /mcp` and `POST /`.
 * - Implements MCP lifecycle methods (`initialize`, `notifications/initialized`, `ping`, `resources/list`,
 *   `prompts/list`, `tools/list`, `tools/call`) with `Mcp-Session-Id` header propagation and a 28-entry
 *   JSON Schema tool catalog, delegating tool execution to [executeToolCall] in `ResolveMcpToolExecutor.kt`.
 *
 * BookCut Studio 向けの純 JDK 実装 Model Context Protocol (MCP) Streamable HTTP / JSON-RPC 2.0 サーバー
 * (`protocolVersion = "2025-03-26"`)。
 *
 * トランスポートおよびプロトコル構成:
 * - 環境設定のスクリプト権限モード (`None` / `Local` / `Network`) に応じてローカル (`127.0.0.1`) または
 *   LAN (`0.0.0.0`) の TCP `ServerSocket`（既定ポート `11440`、競合時は自動フォールバック）をバインドします。
 * - HTTP/1.1 の `Content-Length` および `Transfer-Encoding: chunked` リクエスト解析、CORS プリフライト応答、
 *   `GET /health` ヘルスチェック、`GET /sse` エンドポイント通知、および `POST /mcp`（単一・バッチ JSON-RPC 2.0）を提供します。
 * - MCP 標準メソッド (`initialize`, `ping`, `tools/list`, `tools/call` 等) と全ツールの JSON Schema カタログを管理し、
 *   各ツールの実処理は `ResolveMcpToolExecutor.kt` の [executeToolCall] へ委譲します。
 */
class ResolveMcpServer(
    internal val controller: ResolveController,
    internal val context: Context? = null
) {

    private val lifecycleLock = Any()
    internal val idGen = AtomicLong(12_000L)

    internal val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var workerScope: CoroutineScope? = null

    @Volatile
    private var acceptJob: Job? = null

    @Volatile
    private var currentBoundPort: Int = 0

    @Volatile
    private var currentDisplayHost: String = "127.0.0.1"

    @Volatile
    private var sessionId: String = UUID.randomUUID().toString()

    val isRunning: Boolean
        get() {
            val sock = serverSocket
            return sock != null && sock.isBound && !sock.isClosed
        }

    val boundPort: Int
        get() = if (isRunning) currentBoundPort else 0

    val endpointUrl: String
        get() = if (isRunning && currentBoundPort > 0) {
            "http://$currentDisplayHost:$currentBoundPort/mcp"
        } else {
            "http://127.0.0.1:11440/mcp"
        }

    /**
     * Starts (or restarts) the MCP HTTP server in `Local` (`127.0.0.1`) or `Network` (`0.0.0.0`) mode.
     * 指定モード (`Local` または `Network`) で MCP HTTP サーバーを起動・再バインドします。
     */
    fun start(mode: String, preferredPort: Int = 11440): Boolean {
        val cleanMode = mode.trim()
        if (cleanMode.isEmpty() || cleanMode.equals("None", ignoreCase = true)) {
            stop()
            return false
        }

        synchronized(lifecycleLock) {
            stopInternalLocked()

            val isNetwork = cleanMode.equals("Network", ignoreCase = true)
            val bindAddr = InetAddress.getByName(if (isNetwork) "0.0.0.0" else "127.0.0.1")

            var boundSock: ServerSocket? = null
            if (preferredPort > 0) {
                val basePort = preferredPort.coerceIn(1024, 65520)
                for (candidate in basePort..(basePort + 10)) {
                    val attempt = runCatching {
                        ServerSocket().apply {
                            reuseAddress = true
                            bind(InetSocketAddress(bindAddr, candidate), 64)
                        }
                    }.getOrNull()
                    if (attempt != null && attempt.isBound) {
                        boundSock = attempt
                        break
                    }
                }
            }

            if (boundSock == null) {
                boundSock = runCatching {
                    ServerSocket(0, 64, bindAddr)
                }.getOrNull()
            }

            if (boundSock == null || !boundSock.isBound) {
                runCatching { boundSock?.close() }
                controller.updateUi { it.copy(mcpRuntimeUi = it.mcpRuntimeUi.copy(running = false)) }
                return false
            }

            serverSocket = boundSock
            currentBoundPort = boundSock.localPort
            currentDisplayHost = if (isNetwork) resolveLanIpv4OrLoopback() else "127.0.0.1"
            sessionId = UUID.randomUUID().toString()

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            workerScope = scope
            acceptJob = scope.launch {
                while (isActive && !boundSock.isClosed) {
                    val client = try {
                        boundSock.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    scope.launch {
                        handleClientConnection(client)
                    }
                }
            }

            val liveUrl = endpointUrl
            controller.updateUi { st ->
                st.copy(
                    mcpRuntimeUi = McpRuntimeUi(
                        running = true,
                        endpoint = liveUrl
                    )
                )
            }
            ResolveScriptingEngine.appendConsoleLog(
                controller = controller,
                domain = "MCP",
                isError = false,
                text = "BookCut Studio MCP Server listening on $liveUrl (mode=$cleanMode)"
            )
            return true
        }
    }

    /**
     * Cleanly closes the listening socket, cancels client coroutines, and updates [McpRuntimeUi].
     * 待受ソケットとワーカーコルーチンを安全に停止し、[McpRuntimeUi] の状態を更新します。
     */
    fun stop() {
        synchronized(lifecycleLock) {
            val wasRunning = isRunning
            stopInternalLocked()
            controller.updateUi { it.copy(mcpRuntimeUi = it.mcpRuntimeUi.copy(running = false)) }
            if (wasRunning) {
                ResolveScriptingEngine.appendConsoleLog(
                    controller = controller,
                    domain = "MCP",
                    isError = false,
                    text = "BookCut Studio MCP Server stopped."
                )
            }
        }
    }

    private fun stopInternalLocked() {
        runCatching { acceptJob?.cancel() }
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { workerScope?.cancel() }
        workerScope = null
        currentBoundPort = 0
    }

    // =========================================================================
    // PURE-JDK HTTP/1.1 REQUEST PARSER & DISPATCHER
    // =========================================================================

    private data class RawHttpRequest(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val bodyUtf8: String
    )

    private fun handleClientConnection(socket: Socket) {
        try {
            socket.soTimeout = 15_000
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val req = readHttpRequest(input) ?: return
            val pathClean = req.path.substringBefore('?').ifBlank { "/" }

            when {
                req.method.equals("OPTIONS", ignoreCase = true) -> {
                    writeHttpResponse(
                        out = output,
                        statusCode = 204,
                        statusText = "No Content",
                        contentType = "text/plain; charset=utf-8",
                        bodyBytes = ByteArray(0)
                    )
                }

                req.method.equals("GET", ignoreCase = true) && pathClean.equals("/health", ignoreCase = true) -> {
                    val healthJson = buildJsonObject {
                        put("status", "ok")
                        put("product", "BookCut Studio")
                        put("version", "1.0.0")
                        put("mcpProtocolVersion", "2025-03-26")
                        put("port", currentBoundPort)
                        put("endpoint", endpointUrl)
                        put("activeProject", controller.uiState.value.activeProject.name)
                    }.toString()
                    writeHttpResponse(
                        out = output,
                        statusCode = 200,
                        statusText = "OK",
                        contentType = "application/json; charset=utf-8",
                        bodyBytes = healthJson.toByteArray(Charsets.UTF_8)
                    )
                }

                req.method.equals("GET", ignoreCase = true) &&
                    (pathClean.equals("/sse", ignoreCase = true) || pathClean.equals("/mcp", ignoreCase = true)) -> {
                    val ssePayload = buildString {
                        append("event: endpoint\n")
                        append("data: /mcp\n\n")
                    }
                    writeHttpResponse(
                        out = output,
                        statusCode = 200,
                        statusText = "OK",
                        contentType = "text/event-stream; charset=utf-8",
                        bodyBytes = ssePayload.toByteArray(Charsets.UTF_8),
                        extraHeaders = mapOf("Cache-Control" to "no-cache")
                    )
                }

                req.method.equals("DELETE", ignoreCase = true) && pathClean.equals("/mcp", ignoreCase = true) -> {
                    writeHttpResponse(
                        out = output,
                        statusCode = 200,
                        statusText = "OK",
                        contentType = "application/json; charset=utf-8",
                        bodyBytes = "{}".toByteArray(Charsets.UTF_8)
                    )
                }

                req.method.equals("POST", ignoreCase = true) &&
                    (pathClean.equals("/mcp", ignoreCase = true) || pathClean == "/") -> {
                    val (status, respBody) = handleJsonRpcBody(req.bodyUtf8)
                    val statusText = if (status == 202) "Accepted" else if (status == 400) "Bad Request" else "OK"
                    writeHttpResponse(
                        out = output,
                        statusCode = status,
                        statusText = statusText,
                        contentType = "application/json; charset=utf-8",
                        bodyBytes = respBody.toByteArray(Charsets.UTF_8)
                    )
                }

                else -> {
                    val notFound = buildJsonObject {
                        put("error", "Not Found: ${req.method} $pathClean")
                    }.toString()
                    writeHttpResponse(
                        out = output,
                        statusCode = 404,
                        statusText = "Not Found",
                        contentType = "application/json; charset=utf-8",
                        bodyBytes = notFound.toByteArray(Charsets.UTF_8)
                    )
                }
            }
        } catch (_: Throwable) {
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun readHttpRequest(input: InputStream): RawHttpRequest? {
        val reqLine = readAsciiHeaderLine(input) ?: return null
        if (reqLine.isBlank()) return null
        val parts = reqLine.split(' ')
        if (parts.size < 2) return null
        val method = parts[0].trim()
        val path = parts[1].trim()

        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readAsciiHeaderLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val k = line.substring(0, colon).trim().lowercase(Locale.US)
                val v = line.substring(colon + 1).trim()
                headers[k] = v
            }
        }

        val transferEnc = headers["transfer-encoding"].orEmpty()
        val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 16 * 1024 * 1024) ?: 0

        val bodyBytes: ByteArray = when {
            transferEnc.contains("chunked", ignoreCase = true) -> readChunkedBody(input)
            contentLength > 0 -> {
                val buf = ByteArray(contentLength)
                var totalRead = 0
                while (totalRead < contentLength) {
                    val r = input.read(buf, totalRead, contentLength - totalRead)
                    if (r < 0) break
                    totalRead += r
                }
                if (totalRead == contentLength) buf else buf.copyOf(totalRead)
            }
            else -> ByteArray(0)
        }

        return RawHttpRequest(
            method = method,
            path = path,
            headers = headers,
            bodyUtf8 = String(bodyBytes, Charsets.UTF_8)
        )
    }

    private fun readAsciiHeaderLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream(128)
        var sawAny = false
        while (baos.size() < 16_384) {
            val b = input.read()
            if (b < 0) {
                return if (sawAny) String(baos.toByteArray(), Charsets.ISO_8859_1) else null
            }
            sawAny = true
            if (b == '\n'.code) break
            if (b != '\r'.code) baos.write(b)
        }
        return String(baos.toByteArray(), Charsets.ISO_8859_1)
    }

    private fun readChunkedBody(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (out.size() < 16 * 1024 * 1024) {
            val sizeLine = readAsciiHeaderLine(input)?.trim() ?: break
            val chunkSize = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (chunkSize <= 0) {
                readAsciiHeaderLine(input)
                break
            }
            val tmp = ByteArray(chunkSize)
            var off = 0
            while (off < chunkSize) {
                val r = input.read(tmp, off, chunkSize - off)
                if (r < 0) break
                off += r
            }
            out.write(tmp, 0, off)
            readAsciiHeaderLine(input) // trailing CRLF
        }
        return out.toByteArray()
    }

    private fun writeHttpResponse(
        out: BufferedOutputStream,
        statusCode: Int,
        statusText: String,
        contentType: String,
        bodyBytes: ByteArray,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val headerBuilder = StringBuilder(256)
        headerBuilder.append("HTTP/1.1 ").append(statusCode).append(' ').append(statusText).append("\r\n")
        headerBuilder.append("Content-Type: ").append(contentType).append("\r\n")
        headerBuilder.append("Content-Length: ").append(bodyBytes.size).append("\r\n")
        headerBuilder.append("Mcp-Session-Id: ").append(sessionId).append("\r\n")
        headerBuilder.append("Access-Control-Allow-Origin: *\r\n")
        headerBuilder.append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
        headerBuilder.append("Access-Control-Allow-Headers: Content-Type, Accept, Mcp-Session-Id\r\n")
        headerBuilder.append("Connection: close\r\n")
        for ((k, v) in extraHeaders) {
            headerBuilder.append(k).append(": ").append(v).append("\r\n")
        }
        headerBuilder.append("\r\n")
        out.write(headerBuilder.toString().toByteArray(Charsets.US_ASCII))
        if (bodyBytes.isNotEmpty()) {
            out.write(bodyBytes)
        }
        out.flush()
    }

    // =========================================================================
    // MCP JSON-RPC 2.0 PROTOCOL DISPATCH
    // =========================================================================

    private fun handleJsonRpcBody(rawBody: String): Pair<Int, String> {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) {
            return 400 to buildRpcError(JsonNull, -32700, "Empty JSON-RPC body").toString()
        }

        val parsed = try {
            json.parseToJsonElement(trimmed)
        } catch (t: Throwable) {
            return 400 to buildRpcError(JsonNull, -32700, "Parse error: ${t.message}").toString()
        }

        return when (parsed) {
            is JsonArray -> {
                val responses = ArrayList<JsonObject>()
                for (elem in parsed) {
                    val obj = elem as? JsonObject ?: continue
                    val (_, respObj) = handleSingleJsonRpcObject(obj)
                    if (respObj != null) responses.add(respObj)
                }
                if (responses.isEmpty()) {
                    202 to "{}"
                } else {
                    200 to JsonArray(responses).toString()
                }
            }
            is JsonObject -> {
                val (status, respObj) = handleSingleJsonRpcObject(parsed)
                status to (respObj?.toString() ?: "{}")
            }
            else -> {
                400 to buildRpcError(JsonNull, -32600, "Invalid Request").toString()
            }
        }
    }

    private fun handleSingleJsonRpcObject(reqObj: JsonObject): Pair<Int, JsonObject?> {
        val idElem = reqObj["id"]
        val method = reqObj["method"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val params = reqObj["params"] as? JsonObject

        // Notification without `id` (e.g. `notifications/initialized`, `notifications/cancelled`)
        if (idElem == null && method.startsWith("notifications/")) {
            return 202 to null
        }
        if (method == "notifications/initialized") {
            return if (idElem == null) 202 to null else 200 to buildRpcResult(idElem, buildJsonObject {})
        }

        val safeId = idElem ?: JsonNull

        return when (method) {
            "initialize" -> {
                val result = buildJsonObject {
                    put("protocolVersion", "2025-03-26")
                    putJsonObject("serverInfo") {
                        put("name", "bookcut-studio-mcp")
                        put("version", "1.0.0")
                    }
                    putJsonObject("capabilities") {
                        putJsonObject("tools") { put("listChanged", false) }
                        putJsonObject("resources") {
                            put("subscribe", false)
                            put("listChanged", false)
                        }
                        putJsonObject("prompts") { put("listChanged", false) }
                    }
                }
                200 to buildRpcResult(safeId, result)
            }

            "ping" -> {
                200 to buildRpcResult(safeId, buildJsonObject {})
            }

            "tools/list" -> {
                val result = buildJsonObject {
                    put("tools", buildToolsCatalogJson())
                }
                200 to buildRpcResult(safeId, result)
            }

            "tools/call" -> {
                val toolName = params?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
                val argsObj = (params?.get("arguments") as? JsonObject) ?: buildJsonObject {}
                if (toolName.isEmpty()) {
                    return 200 to buildRpcError(safeId, -32602, "Missing tool 'name' in tools/call")
                }
                val toolResult = executeToolCall(toolName, argsObj)
                200 to buildRpcResult(safeId, toolResult)
            }

            "resources/list" -> {
                val res = buildJsonObject {
                    putJsonArray("resources") {
                        add(buildJsonObject {
                            put("uri", "bookcut://project/current")
                            put("name", "Active BookCut Studio Project")
                            put("mimeType", "application/json")
                        })
                        add(buildJsonObject {
                            put("uri", "bookcut://timeline/current")
                            put("name", "Active BookCut Studio Timeline")
                            put("mimeType", "application/json")
                        })
                    }
                }
                200 to buildRpcResult(safeId, res)
            }

            "resources/read" -> {
                val uri = params?.get("uri")?.jsonPrimitive?.contentOrNull.orEmpty()
                val proj = controller.uiState.value.activeProject
                val payload = if (uri.contains("timeline")) {
                    buildTimelineItemsJson(proj, proj.activeTimeline).toString()
                } else {
                    buildProjectInfoJson(proj).toString()
                }
                val res = buildJsonObject {
                    putJsonArray("contents") {
                        add(buildJsonObject {
                            put("uri", uri.ifBlank { "bookcut://project/current" })
                            put("mimeType", "application/json")
                            put("text", payload)
                        })
                    }
                }
                200 to buildRpcResult(safeId, res)
            }

            "prompts/list" -> {
                val res = buildJsonObject {
                    putJsonArray("prompts") {
                        add(buildJsonObject {
                            put("name", "studio_rough_cut")
                            put("description", "Safe duplicate timeline + Ripple Delete Silence + Filler removal")
                        })
                        add(buildJsonObject {
                            put("name", "studio_vertical_short")
                            put("description", "9:16 1080x1920 vertical cutdown with SmartReframe & centered captions")
                        })
                        add(buildJsonObject {
                            put("name", "studio_web_master")
                            put("description", "Auto Color + Voice Isolation + Sidechain Ducking + -14 LUFS + Web Video Render Queue")
                        })
                    }
                }
                200 to buildRpcResult(safeId, res)
            }

            else -> {
                200 to buildRpcError(safeId, -32601, "Method not found: $method")
            }
        }
    }

    private fun buildRpcResult(id: JsonElement, result: JsonElement): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }

    private fun buildRpcError(id: JsonElement, code: Int, message: String): JsonObject =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }

    internal fun buildToolContent(text: String, isError: Boolean = false): JsonObject =
        buildJsonObject {
            putJsonArray("content") {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", text)
                })
            }
            put("isError", isError)
        }

    // =========================================================================
    // 25 STRUCTURED MCP TOOLS CATALOG & EXECUTION
    // =========================================================================

    internal fun buildToolsCatalogJson(): JsonArray = buildJsonArray {
        fun addTool(name: String, desc: String, props: JsonObject = buildJsonObject {}, required: List<String> = emptyList()) {
            add(buildJsonObject {
                put("name", name)
                put("description", desc)
                putJsonObject("inputSchema") {
                    put("type", "object")
                    put("properties", props)
                    if (required.isNotEmpty()) {
                        putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
                    }
                }
            })
        }

        fun strProp(desc: String) = buildJsonObject { put("type", "string"); put("description", desc) }
        fun numProp(desc: String) = buildJsonObject { put("type", "number"); put("description", desc) }
        fun intProp(desc: String) = buildJsonObject { put("type", "integer"); put("description", desc) }
        fun boolProp(desc: String) = buildJsonObject { put("type", "boolean"); put("description", desc) }

        addTool("get_project_info", "Get active BookCut Studio project metadata, resolution, FPS, timelines, and media counts.")
        addTool(
            "set_project_settings",
            "Update active project resolution, frame rate, color space, or target loudness LUFS.",
            buildJsonObject {
                put("width", intProp("Timeline resolution width in px (e.g. 1920 or 1080)"))
                put("height", intProp("Timeline resolution height in px (e.g. 1080 or 1920)"))
                put("frameRate", numProp("Timeline frame rate (16..60 fps)"))
                put("targetLoudnessLufs", numProp("Target loudness in LUFS (e.g. -14.0)"))
            }
        )
        addTool(
            "list_media_pool",
            "List bins and Media Pool clips in the active project.",
            buildJsonObject { put("binId", strProp("Optional bin ID filter (default all)")) }
        )
        addTool(
            "import_media",
            "Import media file paths or content:// URIs into the Media Pool with full metadata probing (width, height, FPS, frame count, codecs).",
            buildJsonObject {
                putJsonObject("paths") {
                    put("type", "array")
                    put("description", "Array of file paths or content:// URIs to import")
                    putJsonObject("items") { put("type", "string") }
                }
                put("binId", strProp("Optional target bin ID (defaults to active bin or 'master')"))
            },
            required = listOf("paths")
        )
        addTool(
            "create_bin",
            "Create a new Media Pool bin under Master or a parent bin.",
            buildJsonObject {
                put("name", strProp("Bin name"))
                put("parentBinId", strProp("Parent bin ID (default 'master')"))
            },
            required = listOf("name")
        )
        addTool(
            "create_timeline",
            "Create a new timeline (optionally populated from Media Pool clip IDs).",
            buildJsonObject {
                put("name", strProp("Timeline name"))
                put("width", intProp("Optional custom timeline width"))
                put("height", intProp("Optional custom timeline height"))
            },
            required = listOf("name")
        )
        addTool(
            "duplicate_timeline",
            "Duplicate the active timeline (or specified timelineId) as a safe backup before AI edits.",
            buildJsonObject {
                put("name", strProp("New duplicate timeline name"))
                put("timelineId", strProp("Optional source timeline ID"))
            }
        )
        addTool(
            "get_timeline_items",
            "Inspect tracks, clips, and markers on the active timeline.",
            buildJsonObject {
                put("trackType", strProp("Optional filter: video, audio, or subtitle"))
            }
        )
        addTool("delete_gaps", "Close all full-vertical timeline gaps cleanly across unlocked tracks.")
        addTool(
            "ripple_delete_silence",
            "Analyze and ripple-delete silent audio spans on the active timeline (linked V+A safe).",
            buildJsonObject {
                put("thresholdDb", numProp("Silence threshold in dBFS (-100..+10, default -25.0)"))
                put("preHeadFrames", intProp("Pre-head speech padding in frames"))
                put("postTailFrames", intProp("Post-tail speech padding in frames"))
                put("minimumToStripFrames", intProp("Minimum silent duration in frames to strip"))
                put("crossFadeAudio", boolProp("Apply smooth 2-frame audio crossfades at cuts"))
            }
        )
        addTool(
            "remove_silence",
            "Alias for ripple_delete_silence: analyze and ripple-delete silent audio spans on the active timeline.",
            buildJsonObject {
                put("thresholdDb", numProp("Silence threshold in dBFS (-100..+10, default -25.0)"))
                put("preHeadFrames", intProp("Pre-head speech padding in frames"))
                put("postTailFrames", intProp("Post-tail speech padding in frames"))
                put("minimumToStripFrames", intProp("Minimum silent duration in frames to strip"))
                put("crossFadeAudio", boolProp("Apply smooth 2-frame audio crossfades at cuts"))
            }
        )
        addTool(
            "transcribe_media",
            "Generate word-level speech transcription (including (...) pauses and filler words) for Media Pool clip(s).",
            buildJsonObject {
                put("mediaId", strProp("Target MediaPoolItem ID (or omit for all audible clips)"))
                put("language", strProp("Language code or name (Auto, Japanese, English, etc.)"))
            }
        )
        addTool(
            "get_transcription",
            "Read word-level transcription JSON for a MediaPoolItem.",
            buildJsonObject { put("mediaId", strProp("MediaPoolItem ID")) },
            required = listOf("mediaId")
        )
        addTool(
            "set_transcription",
            "Overwrite or inject custom word/segment transcription on a MediaPoolItem.",
            buildJsonObject {
                put("mediaId", strProp("MediaPoolItem ID"))
                put("language", strProp("Language code (e.g. 'ja' or 'en')"))
                put("text", strProp("Plain text fallback if segments array is omitted"))
            },
            required = listOf("mediaId")
        )
        addTool(
            "create_subtitles_from_audio",
            "Generate non-overlapping caption clips on Subtitle Track ST1 from timeline audio transcriptions.",
            buildJsonObject {
                put("language", strProp("Auto, Japanese, English, Korean, Mandarin Simplified, etc."))
                put("captionPreset", strProp("Subtitle Default, Streaming Cinema, or Teletext"))
                put("charsPerLine", intProp("Maximum characters per line (1..60, e.g. 20 for JP)"))
                put("lineBreak", strProp("Single or Double"))
                put("gapFrames", intProp("Minimum frame gap between captions (0..10)"))
                put("includeSpeakerName", boolProp("Prefix speaker name on captions"))
            }
        )
        addTool(
            "create_subtitles",
            "Alias for create_subtitles_from_audio: generate caption clips on ST1 from timeline audio transcriptions.",
            buildJsonObject {
                put("language", strProp("Auto, Japanese, English, Korean, Mandarin Simplified, etc."))
                put("captionPreset", strProp("Subtitle Default, Streaming Cinema, or Teletext"))
                put("charsPerLine", intProp("Maximum characters per line (1..60, e.g. 20 for JP)"))
                put("lineBreak", strProp("Single or Double"))
                put("gapFrames", intProp("Minimum frame gap between captions (0..10)"))
                put("includeSpeakerName", boolProp("Prefix speaker name on captions"))
            }
        )
        addTool(
            "create_vertical_short",
            "Duplicate active timeline into a 9:16 (1080x1920) Vertical Short with SmartReframe & centered captions.",
            buildJsonObject { put("name", strProp("Optional short timeline name")) }
        )
        addTool(
            "add_marker",
            "Add or update a color-coded marker/chapter on the active timeline.",
            buildJsonObject {
                put("frameId", intProp("0-based timeline frame offset"))
                put("color", strProp("Marker color (Blue, Cyan, Green, Yellow, Red, Pink, Purple...)"))
                put("name", strProp("Marker title"))
                put("note", strProp("Marker note"))
                put("durationFrames", intProp("Marker duration in frames (default 1)"))
                put("customData", strProp("Optional customData string payload"))
            },
            required = listOf("frameId", "name")
        )
        addTool(
            "apply_auto_color",
            "Apply pixel-accurate Auto Color Balance to video clips on the active timeline.",
            buildJsonObject { put("clipId", strProp("Optional single TimelineClip ID (omit for all V1 clips)")) }
        )
        addTool(
            "get_loudness",
            "Analyze timeline or clip ITU-R BS.1770-4 Integrated LUFS, Short-Term LUFS, Loudness Range (LRA), and True Peak (dBTP) synchronously.",
            buildJsonObject {
                put("clipId", strProp("Optional TimelineClip ID to measure (omit to measure active timeline mix)"))
                put("timelineId", strProp("Optional Timeline ID (defaults to active timeline)"))
            }
        )
        addTool(
            "normalize_audio",
            "Normalize timeline audio clips synchronously toward a target ITU-R BS.1770-4 LUFS, Sample Peak (dBFS), or True Peak (dBTP) level.",
            buildJsonObject {
                put("targetLufs", numProp("Target loudness in LUFS or peak dB (default -14.0)"))
                put("mode", strProp("ITU-R BS.1770-4, Sample Peak, or True Peak"))
                put("relativeMode", boolProp("Preserve relative clip offsets across group (default false)"))
                put("clipId", strProp("Optional single TimelineClip ID (omit for all audio clips)"))
            }
        )
        addTool(
            "auto_duck_bgm",
            "Enable Voice Isolation + Dialogue Leveler on A1 and automatic sidechain BGM ducking on A2+.",
            buildJsonObject {
                put("dialogueTrackIndex", intProp("1-based dialogue audio track (default 1)"))
                put("bgmTrackIndex", intProp("1-based BGM audio track (default 2)"))
                put("duckAmountDb", numProp("Ducking attenuation in dB (default 14.0)"))
            }
        )
        addTool(
            "add_render_job",
            "Configure Deliver settings and enqueue a Render Queue job for the active timeline.",
            buildJsonObject {
                put("preset", strProp("YouTube 1080p, TikTok 1080p, H.264 Master, Audio Only, etc."))
                put("customFileName", strProp("Optional output filename stem"))
                put("targetDirectory", strProp("Optional output directory path"))
            }
        )
        addTool("start_rendering", "Start rendering queued jobs in the Deliver Render Queue synchronously.")
        addTool(
            "render_timeline",
            "Configure Deliver preset, path, In/Out range, chapters & subtitles, enqueue a Render Queue job, execute rendering synchronously, and return output path, byte size & status.",
            buildJsonObject {
                put("preset", strProp("Preset name (e.g. YouTube 1080p, H.264 Master, H.265 Master, Apple ProRes 422 HQ, Audio Only)"))
                put("outputPath", strProp("Optional full output file path (or provide targetDirectory + customFileName)"))
                put("targetDirectory", strProp("Optional output directory path"))
                put("customFileName", strProp("Optional output filename stem"))
                put("format", strProp("Optional container override (MP4, QuickTime, MKV, WAV, PNG, SRT, VTT)"))
                put("videoCodec", strProp("Optional video codec override (H.264, H.265, Apple ProRes 422 HQ, DNxHR HQX)"))
                put("markIn", intProp("Optional 0-based Mark In frame"))
                put("markOut", intProp("Optional 0-based inclusive Mark Out frame"))
                put("chaptersFromMarkers", boolProp("Embed/export chapter markers"))
                put("chapterMarkerColor", strProp("Chapter marker color filter (default Blue, or All)"))
                put("exportSubtitle", boolProp("Export timeline subtitles"))
                put("subtitleMode", strProp("Burn into video, As separate SRT file, or As separate VTT file"))
            }
        )
        addTool(
            "export_interchange",
            "Export the active timeline to an interchange or metadata format (FCPXML, EDL, MARKERS_EDL, MARKERS_CSV, EDIT_INDEX_CSV, AAF, SRT, VTT, DRT).",
            buildJsonObject {
                put("format", strProp("FCPXML, EDL, MARKERS_EDL, MARKERS_CSV, EDIT_INDEX_CSV, AAF, SRT, VTT, or DRT"))
                put("outputPath", strProp("Optional destination file path"))
                put("markerColorFilter", strProp("Optional marker color filter for MARKERS_EDL / MARKERS_CSV"))
            },
            required = listOf("format")
        )
        addTool("get_extras_packages", "List BookCut Studio AI Extras packages and installation status.")
        addTool(
            "execute_python",
            "Execute BookCut Studio Python 3 (bookcut / BookCutScript) scripting code.",
            buildJsonObject { put("code", strProp("Python 3 script source code")) },
            required = listOf("code")
        )
        addTool(
            "execute_lua",
            "Execute BookCut Studio Lua scripting code.",
            buildJsonObject { put("code", strProp("Lua script source code")) },
            required = listOf("code")
        )
        addTool(
            "ai_edit_workflow",
            "Execute natural-language Japanese/English AI Copilot editing workflows (bins, silence cut, fillers, captions, 9:16 short, chapters, -14 LUFS finish).",
            buildJsonObject { put("prompt", strProp("Editing instruction or slash skill (e.g. '/cut-silence')")) },
            required = listOf("prompt")
        )
        addTool(
            "export_frame_base64",
            "Render a timeline frame (including grades, VFX, titles & subtitles) and return a Base64-encoded PNG.",
            buildJsonObject {
                put("frame", intProp("Timeline frame index (omit for current playhead)"))
                put("width", intProp("Preview width in px (default 640)"))
                put("height", intProp("Preview height in px (default 360)"))
            }
        )
    }


    internal fun resolveLanIpv4OrLoopback(): String = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching "127.0.0.1"
        while (interfaces.hasMoreElements()) {
            val nif = interfaces.nextElement()
            if (!nif.isUp || nif.isLoopback) continue
            val addrs = nif.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    return@runCatching addr.hostAddress ?: "127.0.0.1"
                }
            }
        }
        "127.0.0.1"
    }.getOrDefault("127.0.0.1")
}
