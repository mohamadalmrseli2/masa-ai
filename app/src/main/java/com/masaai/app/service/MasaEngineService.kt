package com.masaai.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.masaai.app.MainActivity
import com.masaai.app.MasaApplication
import com.masaai.app.R
import com.masaai.app.engine.EngineRuntimeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MasaEngineService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_ENGINE) {
            val container = (application as MasaApplication).container
            scope.launch(Dispatchers.IO) {
                container.localServer.stop()
                container.engine.unloadModel()
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val notification = buildNotification(
            title = "Masa Ai — المحرك المحلي نشط",
            body = "جاري تشغيل خدمة الذكاء المحلي في الخلفية...",
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        startObservingState()
        return START_STICKY
    }

    private fun startObservingState() {
        if (observerJob?.isActive == true) return
        val container = (application as MasaApplication).container
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        observerJob = scope.launch {
            combine(
                container.engine.snapshot,
                container.localServer.status,
                container.systemMonitor.telemetry,
            ) { eng, srv, tel ->
                Triple(eng, srv, tel)
            }.collect { (eng, srv, tel) ->
                if (eng.state == EngineRuntimeState.STOPPED && !srv.running) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                val modelLabel = eng.activeModel?.name ?: "بدون نموذج"
                val title = when (eng.state) {
                    EngineRuntimeState.STARTING -> "Masa Ai — جاري تحميل $modelLabel"
                    EngineRuntimeState.READY -> "Masa Ai — $modelLabel (${eng.activeBackend.labelAr})"
                    EngineRuntimeState.ERROR -> "Masa Ai — توقف المحرك"
                    EngineRuntimeState.STOPPED -> "Masa Ai — السيرفر المحلي نشط"
                }
                val parts = mutableListOf<String>()
                if (tel.liveTokPerSec > 0.1) {
                    parts += String.format("%.1f tok/s", tel.liveTokPerSec)
                }
                if (tel.engineRssMb > 0) {
                    parts += "RAM: ${tel.engineRssMb} MB"
                }
                if (tel.temperatureCelsius > 0f) {
                    parts += String.format("%.1f°C", tel.temperatureCelsius)
                }
                if (srv.running) {
                    parts += "API :${srv.port}"
                }
                val body = parts.joinToString(" • ").ifBlank { "يعمل محلياً بلا إنترنت" }
                nm.notify(NOTIFICATION_ID, buildNotification(title, body))
            }
        }
    }

    private fun buildNotification(title: String, body: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, MasaEngineService::class.java).apply {
            action = ACTION_STOP_ENGINE
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "إيقاف المحرك", stopPending)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "خدمة محرك Masa Ai المحلي",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "إبقاء محرك llama-server والسيرفر المحلي يعملان في الخلفية."
            }
            nm.createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "masa_engine_fg"
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_ENGINE = "com.masaai.app.ACTION_STOP_ENGINE"

        fun start(context: Context) {
            val intent = Intent(context, MasaEngineService::class.java)
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MasaEngineService::class.java)
            runCatching { context.stopService(intent) }
        }
    }
}
