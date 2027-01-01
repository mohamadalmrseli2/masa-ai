package com.masaai.app

import android.app.Application
import com.masaai.app.data.MasaDatabase
import com.masaai.app.data.ModelRepository
import com.masaai.app.engine.LlamaServerEngine
import com.masaai.app.engine.LlmEngine
import com.masaai.app.imagegen.LocalDreamEngine
import com.masaai.app.opencode.OpenCodeEngine
import com.masaai.app.server.LocalOpenAiProxyServer
import com.masaai.app.system.BackupManager
import com.masaai.app.system.CrashAndLogStore
import com.masaai.app.system.SystemMonitor
import com.masaai.app.videogen.VideoGenEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed class SystemEvent {
    data class GuardAutoPause(val reason: String) : SystemEvent()
    data class EngineUnexpectedExit(val reason: String) : SystemEvent()
}

class MasaAppContainer(application: Application) {
    val logStore = CrashAndLogStore(application)
    val db = MasaDatabase(application)
    val modelRepository = ModelRepository(application, db)
    val backupManager = BackupManager(application, db)

    private val _systemEvents = MutableSharedFlow<SystemEvent>(extraBufferCapacity = 8)
    val systemEvents: SharedFlow<SystemEvent> = _systemEvents.asSharedFlow()

    lateinit var systemMonitor: SystemMonitor
        private set

    val engine: LlmEngine = LlamaServerEngine(
        context = application,
        logStore = logStore,
        promptCacheDir = modelRepository.promptCacheDir,
        onEngineUnexpectedExit = { reason ->
            _systemEvents.tryEmit(SystemEvent.EngineUnexpectedExit(reason))
        },
        systemMonitorProvider = { if (::systemMonitor.isInitialized) systemMonitor else null },
    )

    lateinit var videoGenEngine: VideoGenEngine
        private set

    val localDreamEngine = LocalDreamEngine(
        context = application,
        logStore = logStore,
        onBeforeStartHeavyEngine = {
            // Strictly enforce one heavy engine in memory: unload LLM & Video before starting Local Dream
            engine.unloadModel()
            if (::videoGenEngine.isInitialized) videoGenEngine.abortAndStop()
        },
    )

    val openCodeEngine = OpenCodeEngine(
        context = application,
        logStore = logStore,
    )

    val localServer = LocalOpenAiProxyServer(
        engine = engine,
        logStore = logStore,
        apiKeyProvider = { db.getAppSettings().localServerApiKey },
    )

    init {
        videoGenEngine = VideoGenEngine(
            context = application,
            logStore = logStore,
            localDreamEngine = localDreamEngine,
            onBeforeStartHeavyEngine = {
                engine.unloadModel()
                localDreamEngine.stopBackend()
            },
        )
        logStore.installUncaughtExceptionHandler()
        // Any message left in GENERATING from a crash/kill becomes INTERRUPTED ready for Resume!
        val recovered = db.markStaleGeneratingAsInterrupted()
        if (recovered > 0) {
            logStore.log("RESUME", "تم اكتشاف $recovered رد مقطوع من جلسة سابقة وجاهز للاستكمال.")
        }

        systemMonitor = SystemMonitor(
            context = application,
            settingsProvider = { db.getAppSettings() },
            enginePidProvider = { engine.snapshot.value.processPid },
            onAutoPauseTriggered = { reason ->
                logStore.log("GUARD", reason, level = "WARN")
                engine.abortCurrentGeneration()
                _systemEvents.tryEmit(SystemEvent.GuardAutoPause(reason))
            },
        )
        systemMonitor.start()
    }
}

class MasaApplication : Application() {
    lateinit var container: MasaAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = MasaAppContainer(this)
    }
}
