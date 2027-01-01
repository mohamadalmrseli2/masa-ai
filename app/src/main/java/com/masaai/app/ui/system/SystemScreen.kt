package com.masaai.app.ui.system

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masaai.app.BuildConfig
import com.masaai.app.engine.NativeEngineProbe
import com.masaai.app.system.GuardAlertLevel
import com.masaai.app.system.LogEntry
import com.masaai.app.system.SystemTelemetry
import com.masaai.app.ui.MasaUiState
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors
import com.masaai.app.ui.theme.MasaThemePreset

@Composable
fun SystemScreen(
    uiState: MasaUiState,
    telemetry: SystemTelemetry,
    engineLogs: List<LogEntry>,
    crashLogText: String,
    viewModel: MasaViewModel,
) {
    val clipboard = LocalClipboardManager.current
    var selectedLogTab by remember { mutableIntStateOf(0) } // 0=Engine, 1=Crashes, 2=Hardware Probe

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) viewModel.exportBackupZip(uri)
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.restoreBackupZip(uri)
    }

    val importKeystoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importSigningKeystore(uri)
    }

    val settings = uiState.appSettings

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live Telemetry Dashboard
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
            border = BorderStroke(
                1.dp,
                when (telemetry.guardLevel) {
                    GuardAlertLevel.AUTO_PAUSE -> MasaColors.Error
                    GuardAlertLevel.WARNING -> MasaColors.Warning
                    GuardAlertLevel.NORMAL -> MasaColors.Border
                },
            ),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "مراقبة النظام والأداء",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.CyanPrimary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelemetryTile(
                        title = "الذاكرة المتاحة",
                        value = "${telemetry.availableRamMb} MB",
                        sub = "من ${telemetry.totalRamMb} MB",
                        accent = MasaColors.CyanPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryTile(
                        title = "استهلاك المحرك",
                        value = if (telemetry.engineRssMb > 0) "${telemetry.engineRssMb} MB" else "متوقف",
                        sub = "عملية منفصلة",
                        accent = MasaColors.GoldSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TelemetryTile(
                        title = "الحرارة",
                        value = if (telemetry.temperatureCelsius > 0f) String.format("%.1f°C", telemetry.temperatureCelsius) else "--",
                        sub = "حد الإيقاف ${settings.thermalPauseCelsius.toInt()}°C",
                        accent = if (telemetry.temperatureCelsius >= settings.thermalWarnCelsius) MasaColors.Warning else MasaColors.Success,
                        modifier = Modifier.weight(1f),
                    )
                    TelemetryTile(
                        title = "البطارية / السرعة",
                        value = "${telemetry.batteryPercent}%${if (telemetry.isCharging) " ⚡" else ""}",
                        sub = String.format("%.1f tok/s", telemetry.liveTokPerSec),
                        accent = if (telemetry.batteryPercent <= settings.batteryWarnPercent && !telemetry.isCharging) MasaColors.Warning else MasaColors.Success,
                        modifier = Modifier.weight(1f),
                    )
                }

                telemetry.guardMessage?.let { msg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = (if (telemetry.guardLevel == GuardAlertLevel.AUTO_PAUSE) MasaColors.Error else MasaColors.Warning).copy(alpha = 0.16f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = msg,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (telemetry.guardLevel == GuardAlertLevel.AUTO_PAUSE) MasaColors.Error else MasaColors.Warning,
                        )
                    }
                }
            }
        }

        // Dual-color harmonious UI Theme selector
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Palette,
                        contentDescription = null,
                        tint = MasaColors.GoldSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "مظهر وألوان الواجهة (ثنائي اللون)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.CyanPrimary,
                        )
                        Text(
                            text = "12 ثيماً متنوعاً (ثنائي داكن، AMOLED نقي، وفاتح) — يمكنك أيضاً التبديل السريع بالأعلى",
                            style = MaterialTheme.typography.labelSmall,
                            color = MasaColors.TextSecondary,
                        )
                    }
                }

                MasaThemePreset.entries.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { preset ->
                            val p = preset.palette
                            val selected = settings.themeId == p.id
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        viewModel.updateAppSettings { it.copy(themeId = p.id) }
                                    },
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) p.surfaceVariant else p.background,
                                border = BorderStroke(
                                    width = if (selected) 1.8.dp else 1.dp,
                                    brush = if (selected) {
                                        Brush.horizontalGradient(listOf(p.primary, p.secondary))
                                    } else {
                                        Brush.horizontalGradient(listOf(p.border, p.border))
                                    },
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(44.dp)
                                                .height(14.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(Brush.horizontalGradient(listOf(p.primary, p.secondary))),
                                        )
                                        if (selected) {
                                            Icon(
                                                imageVector = Icons.Outlined.CheckCircle,
                                                contentDescription = "مفعّل",
                                                tint = p.primary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        } else {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Box(Modifier.size(8.dp).clip(CircleShape).background(p.primary))
                                                Box(Modifier.size(8.dp).clip(CircleShape).background(p.secondary))
                                            }
                                        }
                                    }
                                    Text(
                                        text = p.nameAr,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = p.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = p.subtitleAr,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = p.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Chat Resume, Context Summary, Thermal & Battery Guard Settings
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "الاستكمال والحارس الذكي",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.GoldSecondary,
                )

                SwitchRow(
                    title = "استكمال تلقائي بعد الانقطاع",
                    subtitle = "الافتراضي: زر (أكمل) يدوياً. عند التفعيل يكمل تلقائياً فور جاهزية المحرك.",
                    checked = settings.autoResumeOnInterrupt,
                    onCheckedChange = { v -> viewModel.updateAppSettings { it.copy(autoResumeOnInterrupt = v) } },
                )

                SwitchRow(
                    title = "تلخيص السياق تلقائياً قبل الامتلاء",
                    subtitle = "يضغط الرسائل القديمة عند بلوغ ${settings.autoSummarizeThresholdPercent}% من طول السياق.",
                    checked = settings.autoSummarizeEnabled,
                    onCheckedChange = { v -> viewModel.updateAppSettings { it.copy(autoSummarizeEnabled = v) } },
                )

                HorizontalDivider(color = MasaColors.Border)

                SwitchRow(
                    title = "حارس الحرارة",
                    subtitle = "تحذير عند ${settings.thermalWarnCelsius.toInt()}°C وإيقاف مؤقت عند ${settings.thermalPauseCelsius.toInt()}°C.",
                    checked = settings.thermalGuardEnabled,
                    onCheckedChange = { v -> viewModel.updateAppSettings { it.copy(thermalGuardEnabled = v) } },
                )
                if (settings.thermalGuardEnabled) {
                    Text(
                        text = "حد الإيقاف المؤقت للحرارة: ${settings.thermalPauseCelsius.toInt()}°C",
                        style = MaterialTheme.typography.labelSmall,
                        color = MasaColors.TextSecondary,
                    )
                    Slider(
                        value = settings.thermalPauseCelsius,
                        onValueChange = { c ->
                            viewModel.updateAppSettings {
                                it.copy(
                                    thermalPauseCelsius = c,
                                    thermalWarnCelsius = (c - 3f).coerceAtLeast(35f),
                                )
                            }
                        },
                        valueRange = 40f..55f,
                        steps = 14,
                    )
                }

                SwitchRow(
                    title = "حارس البطارية",
                    subtitle = "تحذير عند ${settings.batteryWarnPercent}% وإيقاف مؤقت عند ${settings.batteryPausePercent}% (بدون شحن).",
                    checked = settings.batteryGuardEnabled,
                    onCheckedChange = { v -> viewModel.updateAppSettings { it.copy(batteryGuardEnabled = v) } },
                )
                if (settings.batteryGuardEnabled) {
                    Text(
                        text = "حد الإيقاف المؤقت للبطارية: ${settings.batteryPausePercent}%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MasaColors.TextSecondary,
                    )
                    Slider(
                        value = settings.batteryPausePercent.toFloat(),
                        onValueChange = { pct ->
                            val p = pct.toInt()
                            viewModel.updateAppSettings {
                                it.copy(
                                    batteryPausePercent = p,
                                    batteryWarnPercent = (p + 5).coerceAtMost(35),
                                )
                            }
                        },
                        valueRange = 5f..25f,
                        steps = 19,
                    )
                }
            }
        }

        // Backup & Restore + APK Signing Keystore
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "النسخ الاحتياطي ومفتاح توقيع APK",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.CyanPrimary,
                )
                Text(
                    text = "يشمل أرشيف ZIP: جميع المحادثات، إعدادات التطبيق والنماذج، المفتاح المحلي للسيرفر، نتائج Benchmark، ومفتاح توقيع APK.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MasaColors.TextSecondary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        onClick = { exportBackupLauncher.launch("masa-ai-backup.zip") },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MasaColors.CyanPrimary,
                            contentColor = MasaColors.OnPrimary,
                        ),
                    ) {
                        Icon(Icons.Outlined.Backup, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("نسخ احتياطي", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { restoreBackupLauncher.launch(arrayOf("application/zip", "*/*")) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("استعادة ZIP")
                    }
                }

                HorizontalDivider(color = MasaColors.Border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "مفتاح توقيع APK (Keystore)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MasaColors.TextPrimary,
                        )
                        Text(
                            text = if (uiState.keystoreInfo.exists) {
                                "محفوظ: ${uiState.keystoreInfo.fileName} (${NativeEngineProbe.formatSize(uiState.keystoreInfo.sizeBytes)})"
                            } else {
                                "لم يُستورد مفتاح بعد (اختياري الآن ومضمّن في النسخ الاحتياطي)."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = if (uiState.keystoreInfo.exists) MasaColors.Success else MasaColors.TextSecondary,
                        )
                    }
                    OutlinedButton(onClick = { importKeystoreLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Outlined.Key, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("استيراد")
                    }
                }
            }
        }

        // Logs & Crash Viewer + Native Hardware Probe
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "السجلات والأعطال وتشخيص العتاد",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.GoldSecondary,
                    )
                    Text(
                        text = BuildConfig.VERSION_NAME,
                        style = MaterialTheme.typography.labelSmall,
                        color = MasaColors.TextSecondary,
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = selectedLogTab == 0,
                        onClick = { selectedLogTab = 0 },
                        label = { Text("المحرك (${engineLogs.size})", style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = selectedLogTab == 1,
                        onClick = { selectedLogTab = 1 },
                        label = { Text("الأعطال", style = MaterialTheme.typography.labelSmall) },
                    )
                    FilterChip(
                        selected = selectedLogTab == 2,
                        onClick = { selectedLogTab = 2 },
                        label = { Text("فحص العتاد", style = MaterialTheme.typography.labelSmall) },
                    )
                }

                when (selectedLogTab) {
                    0 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(viewModel.logStore.exportAllLogsText()))
                                    viewModel.showBanner("تم نسخ جميع السجلات.")
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("نسخ السجل", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = { viewModel.logStore.clearEngineLogs() }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("مسح", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        LogBox(
                            text = if (engineLogs.isEmpty()) {
                                "(لا توجد سجلات بعد)"
                            } else {
                                engineLogs.takeLast(80).joinToString("\n") { "[${it.timestamp}][${it.level}][${it.tag}] ${it.message}" }
                            },
                        )
                    }
                    1 -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(crashLogText.ifBlank { "لا توجد أعطال" }))
                                    viewModel.showBanner("تم نسخ سجل الأعطال.")
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("نسخ", style = MaterialTheme.typography.labelSmall)
                            }
                            OutlinedButton(onClick = { viewModel.logStore.clearCrashLogs() }) {
                                Text("مسح", style = MaterialTheme.typography.labelSmall, color = MasaColors.Error)
                            }
                        }
                        LogBox(text = crashLogText.ifBlank { "لا توجد أعطال مسجلة." })
                    }
                    2 -> {
                        Button(
                            onClick = { viewModel.runHardwareProbe() },
                            enabled = !uiState.isProbingHardware,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MasaColors.CyanPrimary,
                                contentColor = MasaColors.OnPrimary,
                            ),
                        ) {
                            if (uiState.isProbingHardware) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MasaColors.OnPrimary)
                                Spacer(Modifier.width(6.dp))
                                Text("جاري الفحص...")
                            } else {
                                Icon(Icons.Outlined.Memory, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("فحص المحركين والأجهزة (--list-devices)", fontWeight = FontWeight.Bold)
                            }
                        }
                        if (uiState.probeResults.isNotEmpty()) {
                            val combined = uiState.probeResults.joinToString("\n\n") { res ->
                                "=== ${res.engineId.displayNameAr} (${res.command}) [exit=${res.exitCode ?: "ERR"}, ${res.durationMs}ms] ===\n" +
                                    (res.error?.let { "ERROR: $it\n" } ?: "") +
                                    res.output
                            }
                            LogBox(text = combined)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryTile(
    title: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MasaColors.Background,
        border = BorderStroke(1.dp, MasaColors.Border),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(text = title, style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
            Spacer(Modifier.height(2.dp))
            Text(text = value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = accent)
            Text(text = sub, style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MasaColors.TextPrimary)
            Text(text = subtitle, style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun LogBox(text: String) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(MasaColors.Background)
                .padding(10.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                ),
                color = MasaColors.TextSecondary,
            )
        }
    }
}
