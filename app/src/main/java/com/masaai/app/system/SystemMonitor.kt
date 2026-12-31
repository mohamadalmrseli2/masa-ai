package com.masaai.app.system

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.masaai.app.data.AppSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class GuardAlertLevel {
    NORMAL,
    WARNING,
    AUTO_PAUSE,
}

data class SystemTelemetry(
    val totalRamMb: Long = 0L,
    val availableRamMb: Long = 0L,
    val usedRamMb: Long = 0L,
    val engineRssMb: Long = 0L,
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val temperatureCelsius: Float = 0f,
    val liveTokPerSec: Double = 0.0,
    val guardLevel: GuardAlertLevel = GuardAlertLevel.NORMAL,
    val guardMessage: String? = null,
)

class SystemMonitor(
    private val context: Context,
    private val settingsProvider: () -> AppSettings,
    private val enginePidProvider: () -> Long?,
    private val onAutoPauseTriggered: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null

    private val _telemetry = MutableStateFlow(SystemTelemetry())
    val telemetry: StateFlow<SystemTelemetry> = _telemetry.asStateFlow()

    @Volatile
    private var liveTokPerSec: Double = 0.0

    @Volatile
    private var lastAutoPauseMs: Long = 0L

    fun updateLiveTokPerSec(tokPerSec: Double) {
        liveTokPerSec = tokPerSec
        _telemetry.value = _telemetry.value.copy(liveTokPerSec = tokPerSec)
    }

    fun start() {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            while (isActive) {
                val snapshot = readSnapshot()
                _telemetry.value = snapshot
                if (snapshot.guardLevel == GuardAlertLevel.AUTO_PAUSE && snapshot.guardMessage != null) {
                    val now = System.currentTimeMillis()
                    if (now - lastAutoPauseMs > 15_000L) {
                        lastAutoPauseMs = now
                        onAutoPauseTriggered(snapshot.guardMessage)
                    }
                }
                delay(2_000L)
            }
        }
    }

    fun stop() {
        monitorJob?.cancel()
        monitorJob = null
    }

    fun readSnapshot(): SystemTelemetry {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)
        val usedRamMb = (totalRamMb - availRamMb).coerceAtLeast(0L)

        val engineRssMb = enginePidProvider()?.let { readProcessRssMb(it) } ?: 0L

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val tempC = if (rawTemp > 0) rawTemp / 10.0f else readThermalZoneCelsius()

        val cfg = settingsProvider()
        var guardLevel = GuardAlertLevel.NORMAL
        var guardMessage: String? = null

        if (cfg.thermalGuardEnabled && tempC > 0f) {
            if (tempC >= cfg.thermalPauseCelsius) {
                guardLevel = GuardAlertLevel.AUTO_PAUSE
                guardMessage = "حارس الحرارة: وصلت الحرارة إلى ${String.format("%.1f", tempC)}°C (الحد ${cfg.thermalPauseCelsius}°C) — تم إيقاف التوليد مؤقتاً لحماية الجهاز."
            } else if (tempC >= cfg.thermalWarnCelsius) {
                guardLevel = GuardAlertLevel.WARNING
                guardMessage = "تنبيه حرارة: ${String.format("%.1f", tempC)}°C (يُفضّل تخفيف الضغط)."
            }
        }

        if (cfg.batteryGuardEnabled && !isCharging) {
            if (batteryPct <= cfg.batteryPausePercent) {
                guardLevel = GuardAlertLevel.AUTO_PAUSE
                guardMessage = "حارس البطارية: الشحن ${batteryPct}% (الحد ${cfg.batteryPausePercent}%) — تم إيقاف التوليد مؤقتاً."
            } else if (batteryPct <= cfg.batteryWarnPercent && guardLevel == GuardAlertLevel.NORMAL) {
                guardLevel = GuardAlertLevel.WARNING
                guardMessage = "تنبيه بطارية منخفضة: ${batteryPct}%."
            }
        }

        return SystemTelemetry(
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            usedRamMb = usedRamMb,
            engineRssMb = engineRssMb,
            batteryPercent = batteryPct,
            isCharging = isCharging,
            temperatureCelsius = tempC,
            liveTokPerSec = liveTokPerSec,
            guardLevel = guardLevel,
            guardMessage = guardMessage,
        )
    }

    private fun readProcessRssMb(pid: Long): Long {
        return runCatching {
            val statusFile = File("/proc/$pid/status")
            if (!statusFile.exists()) return@runCatching 0L
            statusFile.useLines { lines ->
                val rssLine = lines.firstOrNull { it.startsWith("VmRSS:") } ?: return@useLines 0L
                val kb = rssLine.removePrefix("VmRSS:").trim().split(Regex("\\s+")).firstOrNull()?.toLongOrNull() ?: 0L
                kb / 1024L
            }
        }.getOrDefault(0L)
    }

    private fun readThermalZoneCelsius(): Float {
        return runCatching {
            val dir = File("/sys/class/thermal")
            val zones = dir.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return@runCatching 0f
            var maxC = 0f
            for (z in zones.take(12)) {
                val raw = runCatching { File(z, "temp").readText().trim().toFloatOrNull() }.getOrNull() ?: continue
                val c = if (raw > 1000f) raw / 1000f else raw
                if (c in 15f..110f && c > maxC) {
                    maxC = c
                }
            }
            maxC
        }.getOrDefault(0f)
    }
}
