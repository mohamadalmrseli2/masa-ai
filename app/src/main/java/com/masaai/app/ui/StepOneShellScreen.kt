package com.masaai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masaai.app.BuildConfig
import com.masaai.app.R
import com.masaai.app.engine.EngineId
import com.masaai.app.engine.EngineProbeOutput
import com.masaai.app.engine.NativeEngineProbe
import com.masaai.app.ui.theme.MasaColors
import kotlinx.coroutines.launch

@Composable
fun StepOneShellScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val inventory = remember { NativeEngineProbe.inspectInventory(context) }

    var isProbing by remember { mutableStateOf(false) }
    var probeResults by remember { mutableStateOf<List<EngineProbeOutput>>(emptyList()) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MasaColors.Background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            HeaderBanner()

            SectionCard(title = "الجهاز والذاكرة") {
                InfoRow("الجهاز", inventory.device.deviceName)
                InfoRow("المعالج (SoC)", inventory.device.socModel)
                InfoRow("النظام", inventory.device.androidVersion)
                InfoRow("المعمارية", inventory.device.primaryAbi)
                InfoRow(
                    "الذاكرة (RAM)",
                    "المتاح ${inventory.device.availableRamMb} MB / الإجمالي ${inventory.device.totalRamMb} MB",
                )
            }

            SectionCard(title = "المحركات المضمّنة (المرحلة 1 — الخطوة 1)") {
                inventory.engines.forEachIndexed { index, status ->
                    if (index > 0) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 8.dp),
                            color = MasaColors.Border,
                        )
                    }
                    val ok = status.exists && status.canExecute
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = status.engineId.displayNameAr,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.TextPrimary,
                            )
                            Text(
                                text = "${status.engineId.descriptionAr} • ${status.engineId.binaryName}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MasaColors.TextSecondary,
                            )
                        }
                        StatusBadge(
                            text = if (ok) NativeEngineProbe.formatSize(status.sizeBytes) else "غير مدمج",
                            color = if (ok) MasaColors.Success else MasaColors.Warning,
                        )
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 10.dp),
                    color = MasaColors.Border,
                )

                Text(
                    text = "مكتبات الخلفيات المكتشفة (${inventory.backendLibraries.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MasaColors.GoldSecondary,
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (inventory.backendLibraries.isEmpty()) {
                    Text(
                        text = "لا توجد مكتبات .so إضافية (قد يكون البناء محلياً بدون تشغيل workflow المحركات).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MasaColors.TextSecondary,
                    )
                } else {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = inventory.backendLibraries.joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                            ),
                            color = MasaColors.TextSecondary,
                        )
                    }
                }
            }

            SectionCard(title = "معلومات البناء") {
                InfoRow("إصدار التطبيق", BuildConfig.VERSION_NAME)
                InfoRow("Official SHA", BuildConfig.LLAMA_OFFICIAL_SHA.take(12))
                InfoRow("Dory SHA", "${BuildConfig.LLAMA_DORY_SHA.take(12)} (${BuildConfig.LLAMA_DORY_MODE})")
            }

            Button(
                onClick = {
                    if (!isProbing) {
                        isProbing = true
                        probeResults = emptyList()
                        scope.launch {
                            val results = listOf(
                                NativeEngineProbe.runEngineCheck(context, EngineId.OFFICIAL, listOf("--version")),
                                NativeEngineProbe.runEngineCheck(context, EngineId.OFFICIAL, listOf("--list-devices")),
                                NativeEngineProbe.runEngineCheck(context, EngineId.DORY, listOf("--version")),
                            )
                            probeResults = results
                            isProbing = false
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                enabled = !isProbing,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MasaColors.CyanPrimary,
                    contentColor = Color(0xFF041724),
                ),
            ) {
                if (isProbing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color(0xFF041724),
                    )
                    Spacer(modifier = Modifier.size(10.dp))
                    Text("جاري فحص المحركات في عمليات منفصلة...", fontWeight = FontWeight.Bold)
                } else {
                    Text("فحص تشغيل المحركات والأجهزة (CPU / OpenCL / Hexagon)", fontWeight = FontWeight.Bold)
                }
            }

            if (probeResults.isNotEmpty()) {
                SectionCard(title = "نتائج الفحص المباشر") {
                    probeResults.forEachIndexed { idx, res ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 10.dp),
                                color = MasaColors.Border,
                            )
                        }
                        val success = res.error == null && res.exitCode == 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = res.engineId.displayNameAr,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.TextPrimary,
                            )
                            StatusBadge(
                                text = if (success) "نجح (${res.durationMs}ms)" else "خطأ (${res.exitCode ?: "N/A"})",
                                color = if (success) MasaColors.Success else MasaColors.Error,
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MasaColors.Background)
                                    .padding(10.dp),
                            ) {
                                Text(
                                    text = "$ ${res.command}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MasaColors.CyanPrimary,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = buildString {
                                        if (res.error != null) appendLine("ERROR: ${res.error}")
                                        if (res.output.isNotBlank()) append(res.output)
                                        else if (res.error == null) append("(no output)")
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 16.sp,
                                    ),
                                    color = MasaColors.TextPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderBanner() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
        border = BorderStroke(1.dp, MasaColors.Border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Image(
                painter = painterResource(id = R.drawable.masa_ai_logo),
                contentDescription = "Masa Ai",
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(14.dp)),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Masa Ai",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.TextPrimary,
                )
                Text(
                    text = "نواة تشغيل النماذج المحلية • المرحلة 1 (خطوة 1)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MasaColors.GoldSecondary,
                )
                Text(
                    text = "تحقق من تضمين وتشغيل محركي llama-server داخل التطبيق.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MasaColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
        border = BorderStroke(1.dp, MasaColors.Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MasaColors.CyanPrimary,
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MasaColors.TextSecondary,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MasaColors.TextPrimary,
        )
    }
}

@Composable
private fun StatusBadge(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = color,
        )
    }
}
