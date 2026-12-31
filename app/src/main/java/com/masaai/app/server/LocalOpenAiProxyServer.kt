package com.masaai.app.server

import com.masaai.app.engine.LlmEngine
import com.masaai.app.system.CrashAndLogStore
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class LocalServerStatus(
    val running: Boolean = false,
    val host: String = "127.0.0.1",
    val port: Int = 8080,
    val totalRequests: Int = 0,
    val errorMessage: String? = null,
) {
    val baseUrl: String get() = "http://$host:$port/v1"
}

/**
 * Loopback-only (127.0.0.1) OpenAI-compatible HTTP proxy backed by the active embedded llama-server.
 * Enforces the device-generated Bearer API key without needing to restart the loaded GGUF model
 * when toggling the server or rotating the key.
 */
class LocalOpenAiProxyServer(
    private val engine: LlmEngine,
    private val logStore: CrashAndLogStore,
    private val apiKeyProvider: () -> String,
) {
    private val _status = MutableStateFlow(LocalServerStatus())
    val status: StateFlow<LocalServerStatus> = _status.asStateFlow()

    private val requestCounter = AtomicInteger(0)
    private val workerPool = Executors.newCachedThreadPool()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var acceptThread: Thread? = null

    private val forwardClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    @Synchronized
    fun start(port: Int): Result<LocalServerStatus> {
        stop()
        return try {
            val safePort = port.coerceIn(1024, 65535)
            val ss = ServerSocket(safePort, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            val started = LocalServerStatus(
                running = true,
                host = "127.0.0.1",
                port = safePort,
                totalRequests = requestCounter.get(),
                errorMessage = null,
            )
            _status.value = started
            logStore.log("SERVER", "تم تشغيل السيرفر المحلي على http://127.0.0.1:$safePort/v1")

            acceptThread = Thread({
                while (!ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    workerPool.execute { handleClient(client) }
                }
            }, "masa-openai-accept").apply {
                isDaemon = true
                start()
            }
            Result.success(started)
        } catch (t: Throwable) {
            val msg = "تعذّر تشغيل السيرفر المحلي على المنفذ $port: ${t.message}"
            logStore.log("SERVER", msg, level = "ERR")
            _status.value = _status.value.copy(running = false, errorMessage = msg)
            Result.failure(t)
        }
    }

    @Synchronized
    fun stop() {
        val ss = serverSocket
        serverSocket = null
        if (ss != null) {
            runCatching { ss.close() }
            logStore.log("SERVER", "تم إيقاف السيرفر المحلي.")
        }
        acceptThread = null
        _status.value = _status.value.copy(running = false, errorMessage = null)
    }

    private fun handleClient(socket: Socket) {
        socket.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val output = sock.getOutputStream()

            val requestLine = readLineCrlf(input) ?: return
            val parts = requestLine.trim().split(" ")
            if (parts.size < 2) {
                writeJsonResponse(output, 400, "Bad Request", """{"error":{"message":"Malformed HTTP request"}}""")
                return
            }
            val method = parts[0].uppercase()
            val path = parts[1]

            val headers = LinkedHashMap<String, String>()
            while (true) {
                val hLine = readLineCrlf(input) ?: break
                if (hLine.isEmpty()) break
                val colon = hLine.indexOf(':')
                if (colon > 0) {
                    val k = hLine.substring(0, colon).trim().lowercase()
                    val v = hLine.substring(colon + 1).trim()
                    headers[k] = v
                }
            }

            // CORS preflight
            if (method == "OPTIONS") {
                val resp = buildString {
                    append("HTTP/1.1 204 No Content\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Allow-Headers: Authorization, Content-Type\r\n")
                    append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(resp.toByteArray(Charsets.UTF_8))
                output.flush()
                return
            }

            val count = requestCounter.incrementAndGet()
            _status.value = _status.value.copy(totalRequests = count)

            // Public health check
            if (path == "/health" && method == "GET") {
                val ready = engine.internalBaseUrl != null
                val modelName = engine.snapshot.value.activeModel?.name.orEmpty()
                val json = """{"status":"${if (ready) "ok" else "no_model_loaded"}","model":"${escapeJson(modelName)}"}"""
                writeJsonResponse(output, 200, "OK", json)
                return
            }

            // Enforce Bearer API Key on all other endpoints
            val expectedKey = apiKeyProvider()
            val authHeader = headers["authorization"].orEmpty()
            val providedKey = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
                authHeader.substring(7).trim()
            } else {
                ""
            }
            if (expectedKey.isBlank() || providedKey != expectedKey) {
                writeJsonResponse(
                    output,
                    401,
                    "Unauthorized",
                    """{"error":{"message":"Invalid or missing API key","type":"authentication_error"}}""",
                )
                return
            }

            val contentLength = headers["content-length"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val bodyBytes = if (contentLength > 0 && contentLength <= 20 * 1024 * 1024) {
                readExactBytes(input, contentLength)
            } else {
                ByteArray(0)
            }

            val internalBase = engine.internalBaseUrl
            if (internalBase == null) {
                writeJsonResponse(
                    output,
                    503,
                    "Service Unavailable",
                    """{"error":{"message":"No model is currently loaded in Masa Ai.","type":"server_error"}}""",
                )
                return
            }

            // Forward request to internal llama-server
            val targetUrl = "$internalBase$path"
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .header("Authorization", "Bearer ${engine.internalApiKey}")

            val contentType = headers["content-type"] ?: "application/json"
            if (method == "POST" || method == "PUT" || method == "PATCH") {
                reqBuilder.method(method, bodyBytes.toRequestBody(contentType.toMediaTypeOrNull()))
            } else {
                reqBuilder.method(method, null)
            }

            try {
                sock.soTimeout = 0 // allow long SSE stream
                forwardClient.newCall(reqBuilder.build()).execute().use { upstream ->
                    val statusLine = "HTTP/1.1 ${upstream.code} ${upstream.message.ifBlank { "OK" }}\r\n"
                    val upstreamContentType = upstream.header("Content-Type") ?: "application/json; charset=utf-8"
                    val isSse = upstreamContentType.contains("text/event-stream", ignoreCase = true)

                    val head = buildString {
                        append(statusLine)
                        append("Content-Type: $upstreamContentType\r\n")
                        append("Access-Control-Allow-Origin: *\r\n")
                        if (isSse) {
                            append("Cache-Control: no-cache\r\n")
                        }
                        append("Connection: close\r\n\r\n")
                    }
                    output.write(head.toByteArray(Charsets.UTF_8))
                    output.flush()

                    val upstreamStream = upstream.body?.byteStream()
                    if (upstreamStream != null) {
                        val buf = ByteArray(4096)
                        while (true) {
                            val n = upstreamStream.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            output.flush()
                        }
                    }
                }
            } catch (t: Throwable) {
                logStore.log("SERVER", "خطأ أثناء تمرير الطلب $method $path: ${t.message}", level = "WARN")
                runCatching {
                    writeJsonResponse(
                        output,
                        502,
                        "Bad Gateway",
                        """{"error":{"message":"Upstream engine error: ${escapeJson(t.message.orEmpty())}"}}""",
                    )
                }
            }
        }
    }

    private fun writeJsonResponse(output: OutputStream, code: Int, reason: String, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun readLineCrlf(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            out.write(b)
            prev = b
        }
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(buf, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) buf else buf.copyOf(offset)
    }

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}
