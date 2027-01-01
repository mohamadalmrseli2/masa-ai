package com.masaai.app.opencode

import android.content.Context
import com.masaai.app.system.CrashAndLogStore
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

enum class OpenCodeState(val labelAr: String) {
    STOPPED("متوقف"),
    STARTING("جاري تشغيل OpenCode..."),
    RUNNING("يعمل وجاهز"),
    ERROR("خطأ"),
}

data class OpenCodeApiKeys(
    val openAiKey: String = "",
    val anthropicKey: String = "",
    val geminiKey: String = "",
    val openRouterKey: String = "",
)

data class OpenCodeSnapshot(
    val state: OpenCodeState = OpenCodeState.STOPPED,
    val port: Int = 0,
    val serverUrl: String? = null,
    val sessionToken: String? = null,
    val serverPassword: String? = null,
    val activeWorkspaceName: String = "masa-project",
    val activeWorkspacePath: String = "",
    val availableWorkspaces: List<String> = listOf("masa-project"),
    val linkedLocalModel: String? = null,
    val recentLogs: List<String> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Runs the native Android Bionic ARM64 OpenCode binary (libmasa_opencode.so) as a local
 * headless server (`opencode serve --hostname 127.0.0.1 --port <port>`) serving its
 * built-in interactive Web UI inside Masa Ai, automatically paired and wired to Masa Ai's
 * local OpenAI-compatible GGUF server plus optional external API providers.
 */
class OpenCodeEngine(
    private val context: Context,
    private val logStore: CrashAndLogStore,
) {
    private val prefs = context.getSharedPreferences("masa_opencode_prefs", Context.MODE_PRIVATE)
    private val homeDir = File(context.filesDir, "opencode_home").apply { mkdirs() }
    private val configDir = File(homeDir, ".config/opencode").apply { mkdirs() }
    private val workspacesRoot = File(context.filesDir, "opencode_workspaces").apply { mkdirs() }
    private val tmpDir = File(context.cacheDir, "opencode_tmp").apply { mkdirs() }

    private val lifecycleMutex = Mutex()
    private var currentProcess: Process? = null
    private val logBuffer = ArrayDeque<String>(120)

    private val _snapshot = MutableStateFlow(OpenCodeSnapshot())
    val snapshot: StateFlow<OpenCodeSnapshot> = _snapshot.asStateFlow()

    init {
        ensureDefaultWorkspace()
        refreshWorkspaces()
    }

    fun isBinaryAvailable(): Boolean =
        File(context.applicationInfo.nativeLibraryDir, BINARY_NAME).exists()

    private fun getOrCreateServerPassword(): String {
        val existing = prefs.getString("server_password", null)
        if (!existing.isNullOrBlank()) return existing
        val bytes = ByteArray(18)
        java.security.SecureRandom().nextBytes(bytes)
        val generated = bytes.joinToString("") { "%02x".format(it) }
        prefs.edit().putString("server_password", generated).apply()
        return generated
    }

    fun loadApiKeys(): OpenCodeApiKeys = OpenCodeApiKeys(
        openAiKey = prefs.getString("openai_key", "").orEmpty(),
        anthropicKey = prefs.getString("anthropic_key", "").orEmpty(),
        geminiKey = prefs.getString("gemini_key", "").orEmpty(),
        openRouterKey = prefs.getString("openrouter_key", "").orEmpty(),
    )

    fun saveApiKeys(keys: OpenCodeApiKeys) {
        prefs.edit()
            .putString("openai_key", keys.openAiKey.trim())
            .putString("anthropic_key", keys.anthropicKey.trim())
            .putString("gemini_key", keys.geminiKey.trim())
            .putString("openrouter_key", keys.openRouterKey.trim())
            .apply()
    }

    private fun ensureDefaultWorkspace(): File {
        val defaultDir = File(workspacesRoot, "masa-project")
        if (!defaultDir.exists()) {
            defaultDir.mkdirs()
            runCatching {
                File(defaultDir, "README.md").writeText(
                    "# Masa Ai OpenCode Workspace\n\nمساحة عمل محلية جاهزة لوكيل البرمجة OpenCode داخل تطبيق Masa Ai.\n",
                )
            }
        }
        return defaultDir
    }

    fun refreshWorkspaces(selectName: String? = null) {
        ensureDefaultWorkspace()
        val dirs = workspacesRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.map { it.name }
            ?.sorted()
            ?.ifEmpty { listOf("masa-project") }
            ?: listOf("masa-project")
        val chosen = selectName?.takeIf { it in dirs }
            ?: _snapshot.value.activeWorkspaceName.takeIf { it in dirs }
            ?: dirs.first()
        _snapshot.value = _snapshot.value.copy(
            activeWorkspaceName = chosen,
            activeWorkspacePath = File(workspacesRoot, chosen).absolutePath,
            availableWorkspaces = dirs,
        )
    }

    fun createWorkspace(rawName: String): String {
        val safe = rawName.trim()
            .replace(Regex("[^a-zA-Z0-9._\\-\\u0600-\\u06FF]"), "_")
            .trim('_')
            .take(36)
            .ifBlank { "project_${System.currentTimeMillis() % 10000}" }
        val dir = File(workspacesRoot, safe).apply { mkdirs() }
        val readme = File(dir, "README.md")
        if (!readme.exists()) {
            runCatching { readme.writeText("# $safe\n\nCreated in Masa Ai OpenCode.\n") }
        }
        refreshWorkspaces(selectName = safe)
        return safe
    }

    fun selectWorkspace(name: String) {
        refreshWorkspaces(selectName = name)
    }

    suspend fun start(
        localApiBaseUrl: String?,
        localApiKey: String?,
        activeLocalModelName: String?,
    ): Result<String> = lifecycleMutex.withLock {
        withContext(Dispatchers.IO) {
            stopProcessLocked()

            val bin = File(context.applicationInfo.nativeLibraryDir, BINARY_NAME)
            if (!bin.exists()) {
                val err = "ثنائي OpenCode الأصلي ($BINARY_NAME) غير مدمج في هذه النسخة (يُدمج تلقائياً في بناء GitHub Actions)."
                _snapshot.value = _snapshot.value.copy(state = OpenCodeState.ERROR, errorMessage = err)
                return@withContext Result.failure(IllegalStateException(err))
            }

            val workspaceDir = File(workspacesRoot, _snapshot.value.activeWorkspaceName).apply { mkdirs() }
            writeOpenCodeConfig(
                localApiBaseUrl = localApiBaseUrl,
                localApiKey = localApiKey,
                activeLocalModelName = activeLocalModelName,
            )

            val serverPassword = getOrCreateServerPassword()
            val port = ServerSocket(0).use { it.localPort }
            val cmd = listOf(
                bin.absolutePath,
                "serve",
                "--hostname", "127.0.0.1",
                "--port", port.toString(),
            )

            synchronized(logBuffer) { logBuffer.clear() }
            _snapshot.value = _snapshot.value.copy(
                state = OpenCodeState.STARTING,
                port = port,
                serverUrl = null,
                sessionToken = null,
                serverPassword = serverPassword,
                activeWorkspacePath = workspaceDir.absolutePath,
                linkedLocalModel = activeLocalModelName,
                recentLogs = emptyList(),
                errorMessage = null,
            )
            logStore.log("OPENCODE", "تشغيل OpenCode على المنفذ $port داخل ${workspaceDir.name}")

            val keys = loadApiKeys()
            val nativeDir = context.applicationInfo.nativeLibraryDir
            val xdgConfig = File(homeDir, ".config").apply { mkdirs() }
            val xdgData = File(homeDir, ".local/share").apply { mkdirs() }
            val xdgState = File(homeDir, ".local/state").apply { mkdirs() }
            val xdgCache = File(homeDir, ".cache").apply { mkdirs() }
            tmpDir.mkdirs()

            val process = try {
                ProcessBuilder(cmd).apply {
                    directory(workspaceDir)
                    redirectErrorStream(true)
                    val env = environment()
                    env["HOME"] = homeDir.absolutePath
                    env["TMPDIR"] = tmpDir.absolutePath
                    env["BUN_TMPDIR"] = tmpDir.absolutePath
                    env["XDG_CONFIG_HOME"] = xdgConfig.absolutePath
                    env["XDG_DATA_HOME"] = xdgData.absolutePath
                    env["XDG_STATE_HOME"] = xdgState.absolutePath
                    env["XDG_CACHE_HOME"] = xdgCache.absolutePath
                    env["OPENCODE_CONFIG_DIR"] = configDir.absolutePath
                    env["OPENCODE_SERVER_USERNAME"] = "opencode"
                    env["OPENCODE_SERVER_PASSWORD"] = serverPassword
                    env["OPENCODE_FILEWATCHER_DISABLE"] = "1"
                    env["OPENCODE_DISABLE_FILEWATCHER"] = "1"
                    env["OPENCODE_DISABLE_AUTOUPDATE"] = "1"
                    env["OPENCODE_ANDROID_SUPERVISED"] = "1"
                    env["TERM"] = "xterm-256color"
                    env["COLORTERM"] = "truecolor"
                    env["LANG"] = "C.UTF-8"
                    env["LC_ALL"] = "C.UTF-8"
                    env.remove("LD_LIBRARY_PATH")
                    env.remove("LD_PRELOAD")
                    env["PATH"] = "$nativeDir:/system/bin:/vendor/bin"
                    if (keys.openAiKey.isNotBlank()) env["OPENAI_API_KEY"] = keys.openAiKey
                    if (keys.anthropicKey.isNotBlank()) env["ANTHROPIC_API_KEY"] = keys.anthropicKey
                    if (keys.geminiKey.isNotBlank()) env["GEMINI_API_KEY"] = keys.geminiKey
                    if (keys.openRouterKey.isNotBlank()) env["OPENROUTER_API_KEY"] = keys.openRouterKey
                }.start()
            } catch (t: Throwable) {
                val err = "فشل إطلاق OpenCode: ${t.message}"
                logStore.recordCrash("OpenCode start failed", t)
                _snapshot.value = _snapshot.value.copy(state = OpenCodeState.ERROR, errorMessage = err)
                return@withContext Result.failure(t)
            }

            currentProcess = process
            Thread({
                runCatching {
                    process.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { raw ->
                            val clean = raw.trim()
                            if (clean.isNotEmpty()) {
                                appendLog(clean)
                                logStore.log("OPENCODE", clean)
                            }
                        }
                    }
                }
            }, "masa-opencode-stdout").apply { isDaemon = true; start() }

            val deadline = System.currentTimeMillis() + 45_000L
            var ready = false
            while (System.currentTimeMillis() < deadline) {
                if (!process.isAlive) {
                    val code = runCatching { process.exitValue() }.getOrDefault(-1)
                    val lastLine = synchronized(logBuffer) { logBuffer.lastOrNull().orEmpty() }
                    val msg = "توقف OpenCode مبكراً (code=$code)${if (lastLine.isNotBlank()) ": $lastLine" else ""}"
                    logStore.log("OPENCODE", msg, level = "ERR")
                    _snapshot.value = _snapshot.value.copy(state = OpenCodeState.ERROR, errorMessage = msg)
                    return@withContext Result.failure(IllegalStateException(msg))
                }
                if (probeHttpReady(port, serverPassword) || isPortListening(port)) {
                    ready = true
                    break
                }
                delay(300L)
            }

            if (!ready) {
                stopProcessLocked()
                val msg = "انتهت مهلة تشغيل خادم OpenCode"
                _snapshot.value = _snapshot.value.copy(state = OpenCodeState.ERROR, errorMessage = msg)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            // Wait briefly for HTTP routes to settle, then auto-pair & warm workspace so WebView opens straight into chat!
            delay(250L)
            val mintedToken = mintSessionToken(port, serverPassword)
            warmDefaultWorkspace(port, serverPassword, workspaceDir)

            val url = "http://127.0.0.1:$port/"
            _snapshot.value = _snapshot.value.copy(
                state = OpenCodeState.RUNNING,
                port = port,
                serverUrl = url,
                sessionToken = mintedToken,
                serverPassword = serverPassword,
                errorMessage = null,
            )
            logStore.log(
                "OPENCODE",
                "OpenCode جاهز على $url (جلسة تلقائية=${if (!mintedToken.isNullOrBlank()) "مفعّلة ✓" else "Basic Auth"})",
            )
            Result.success(url)
        }
    }

    suspend fun stop() {
        lifecycleMutex.withLock {
            withContext(Dispatchers.IO) {
                stopProcessLocked()
                _snapshot.value = _snapshot.value.copy(
                    state = OpenCodeState.STOPPED,
                    port = 0,
                    serverUrl = null,
                    sessionToken = null,
                    errorMessage = null,
                )
                logStore.log("OPENCODE", "تم إيقاف OpenCode.")
            }
        }
    }

    private fun basicAuthHeader(password: String): String {
        val raw = "opencode:$password".toByteArray(Charsets.UTF_8)
        return "Basic " + android.util.Base64.encodeToString(raw, android.util.Base64.NO_WRAP)
    }

    private fun probeHttpReady(port: Int, password: String): Boolean {
        var conn: java.net.HttpURLConnection? = null
        return try {
            conn = (java.net.URL("http://127.0.0.1:$port/api/info").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 400
                readTimeout = 800
                instanceFollowRedirects = false
                setRequestProperty("Authorization", basicAuthHeader(password))
                setRequestProperty("Accept", "application/json")
            }
            conn.responseCode in 200..499
        } catch (_: Throwable) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Exchanges the deterministic Basic-Auth password for an HttpOnly WebView session cookie token
     * via POST /api/pair -> GET /auth/connect/:code so the UI opens directly without any pairing prompt.
     */
    private fun mintSessionToken(port: Int, password: String): String? {
        repeat(3) { attempt ->
            var pairConn: java.net.HttpURLConnection? = null
            var connectConn: java.net.HttpURLConnection? = null
            try {
                pairConn = (java.net.URL("http://127.0.0.1:$port/api/pair").openConnection() as java.net.HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 1500
                    readTimeout = 2500
                    doOutput = true
                    setRequestProperty("Authorization", basicAuthHeader(password))
                    setRequestProperty("Accept", "application/json")
                    setFixedLengthStreamingMode(0)
                }
                if (pairConn.responseCode == 200) {
                    val body = pairConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val code = runCatching { JSONObject(body).optString("code", "") }.getOrDefault("")
                    if (code.isNotBlank()) {
                        connectConn = (java.net.URL("http://127.0.0.1:$port/auth/connect/$code").openConnection() as java.net.HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 1500
                            readTimeout = 2500
                            instanceFollowRedirects = false
                            setRequestProperty("Accept", "application/json")
                        }
                        if (connectConn.responseCode == 200) {
                            val tokenBody = connectConn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                            val token = runCatching { JSONObject(tokenBody).optString("token", "") }.getOrDefault("")
                            if (token.isNotBlank()) return token
                        }
                        extractSessionCookie(connectConn, port)?.let { return it }
                    }
                }
            } catch (_: Throwable) {
                // Retry briefly while server warms up
            } finally {
                pairConn?.disconnect()
                connectConn?.disconnect()
            }
            if (attempt < 2) Thread.sleep(250L)
        }
        return null
    }

    private fun extractSessionCookie(conn: java.net.HttpURLConnection, port: Int): String? {
        val portName = "opencode_session_$port"
        conn.headerFields?.forEach { (key, values) ->
            if (!key.equals("set-cookie", ignoreCase = true)) return@forEach
            values.orEmpty().forEach { header ->
                val pair = header.substringBefore(';')
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val name = pair.substring(0, eq).trim()
                    if (name == "opencode_session" || name == portName || name.startsWith("opencode_session_")) {
                        val value = pair.substring(eq + 1).trim()
                        if (value.isNotEmpty()) return value
                    }
                }
            }
        }
        return null
    }

    private fun warmDefaultWorkspace(port: Int, password: String, workspaceDir: File) {
        var conn: java.net.HttpURLConnection? = null
        try {
            val encoded = java.net.URLEncoder.encode(workspaceDir.absolutePath, "UTF-8")
            conn = (java.net.URL("http://127.0.0.1:$port/api/location?location%5Bdirectory%5D=$encoded").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1500
                readTimeout = 2500
                setRequestProperty("Authorization", basicAuthHeader(password))
                setRequestProperty("Accept", "application/json")
            }
            conn.responseCode
        } catch (_: Throwable) {
        } finally {
            conn?.disconnect()
        }
    }

    private fun stopProcessLocked() {
        val proc = currentProcess
        currentProcess = null
        if (proc != null) {
            runCatching { proc.destroy() }
            if (!runCatching { proc.waitFor(2, TimeUnit.SECONDS) }.getOrDefault(false)) {
                runCatching { proc.destroyForcibly() }
            }
        }
    }

    private fun appendLog(line: String) {
        val snapshotLogs = synchronized(logBuffer) {
            if (logBuffer.size >= 100) logBuffer.removeFirst()
            logBuffer.addLast(line)
            logBuffer.toList()
        }
        _snapshot.value = _snapshot.value.copy(recentLogs = snapshotLogs)
    }

    private fun writeOpenCodeConfig(
        localApiBaseUrl: String?,
        localApiKey: String?,
        activeLocalModelName: String?,
    ) {
        val configFile = File(configDir, "opencode.json")
        val root = JSONObject()
        root.put("\$schema", "https://opencode.ai/config.json")

        if (!localApiBaseUrl.isNullOrBlank()) {
            val modelId = activeLocalModelName?.ifBlank { "local-model" } ?: "local-model"
            val providerObj = JSONObject().apply {
                put("npm", "@ai-sdk/openai-compatible")
                put("name", "Masa Ai (محلي أوفلاين)")
                put(
                    "options",
                    JSONObject().apply {
                        put("baseURL", localApiBaseUrl)
                        if (!localApiKey.isNullOrBlank()) {
                            put("apiKey", localApiKey)
                        } else {
                            put("apiKey", "masa-local")
                        }
                    },
                )
                put(
                    "models",
                    JSONObject().apply {
                        put(
                            modelId,
                            JSONObject().apply {
                                put("name", "$modelId (Masa Local)")
                            },
                        )
                    },
                )
            }
            val providers = JSONObject().apply {
                put("masa-local", providerObj)
            }
            root.put("provider", providers)
            root.put("model", "masa-local/$modelId")
        }

        runCatching {
            configFile.writeText(root.toString(2))
        }
    }

    private fun isPortListening(port: Int): Boolean = runCatching {
        Socket().use { s ->
            s.connect(InetSocketAddress("127.0.0.1", port), 450)
            true
        }
    }.getOrDefault(false)

    companion object {
        const val BINARY_NAME = "libmasa_opencode.so"
    }
}
