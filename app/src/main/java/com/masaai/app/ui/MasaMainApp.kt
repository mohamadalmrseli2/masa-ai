package com.masaai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.masaai.app.R
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.ui.chat.ChatScreen
import com.masaai.app.ui.imagegen.LocalDreamScreen
import com.masaai.app.ui.models.ModelsScreen
import com.masaai.app.ui.npuforge.NpuForgeScreen
import com.masaai.app.ui.server.LocalServerScreen
import com.masaai.app.ui.system.SystemScreen
import com.masaai.app.ui.theme.MasaColors

@Composable
fun MasaMainApp(
    viewModel: MasaViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val engineSnapshot by viewModel.engine.snapshot.collectAsState()
    val serverStatus by viewModel.localServer.status.collectAsState()
    val telemetry by viewModel.systemMonitor.telemetry.collectAsState()
    val engineLogs by viewModel.logStore.engineLogs.collectAsState()
    val crashLogText by viewModel.logStore.crashLogText.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var imageSubTab by remember { mutableIntStateOf(0) } // 0 = Local Dream, 1 = NPU Forge

    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MasaColors.Background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding(),
            ) {
                // Compact brand + live telemetry header
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = MasaColors.Background,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.masa_ai_logo),
                                contentDescription = "Masa Ai",
                                modifier = Modifier
                                    .size(30.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                            )
                            Text(
                                text = "Masa Ai",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.TextPrimary,
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (telemetry.liveTokPerSec > 0.1) {
                                MiniPill(
                                    text = String.format("%.1f t/s", telemetry.liveTokPerSec),
                                    color = MasaColors.CyanPrimary,
                                )
                            }
                            if (telemetry.temperatureCelsius > 0f) {
                                MiniPill(
                                    text = String.format("%.0f°C", telemetry.temperatureCelsius),
                                    color = if (telemetry.temperatureCelsius >= uiState.appSettings.thermalWarnCelsius) {
                                        MasaColors.Warning
                                    } else {
                                        MasaColors.TextSecondary
                                    },
                                )
                            }
                            MiniPill(
                                text = String.format("%.1fG متاح", telemetry.availableRamMb / 1024.0),
                                color = if (engineSnapshot.state == EngineRuntimeState.READY) MasaColors.Success else MasaColors.TextSecondary,
                            )
                        }
                    }
                }

                // Dismissible status / error / fallback notice banner
                val activeNotice = uiState.bannerMessage ?: engineSnapshot.fallbackNotice
                if (activeNotice != null) {
                    val isErr = uiState.isErrorBanner || engineSnapshot.fallbackNotice != null
                    val accent = if (isErr) MasaColors.Warning else MasaColors.CyanPrimary
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = accent.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = activeNotice,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MasaColors.TextPrimary,
                            )
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "إغلاق",
                                tint = MasaColors.TextSecondary,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable {
                                        viewModel.clearBanner()
                                        viewModel.engine.clearFallbackNotice()
                                    },
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            // Hide bottom bar while soft keyboard is open so the chat text box + Send button stay right above the keyboard
            if (!isImeVisible) {
                NavigationBar(
                    modifier = Modifier.navigationBarsPadding(),
                    containerColor = MasaColors.Surface,
                    contentColor = MasaColors.TextPrimary,
                ) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MasaColors.CyanPrimary,
                        selectedTextColor = MasaColors.CyanPrimary,
                        unselectedIconColor = MasaColors.TextSecondary,
                        unselectedTextColor = MasaColors.TextSecondary,
                        indicatorColor = MasaColors.SurfaceVariant,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "الشات") },
                        label = { Text("الشات") },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Outlined.Memory, contentDescription = "النماذج") },
                        label = { Text("النماذج") },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Outlined.Image, contentDescription = "الصور") },
                        label = { Text("الصور") },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 3,
                        onClick = { selectedTab = 3 },
                        icon = { Icon(Icons.Outlined.Dns, contentDescription = "السيرفر") },
                        label = { Text("السيرفر") },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 4,
                        onClick = { selectedTab = 4 },
                        icon = { Icon(Icons.Outlined.MonitorHeart, contentDescription = "النظام") },
                        label = { Text("النظام") },
                        colors = navColors,
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
        ) {
            when (selectedTab) {
                0 -> ChatScreen(
                    uiState = uiState,
                    engineSnapshot = engineSnapshot,
                    viewModel = viewModel,
                    onNavigateToModels = { selectedTab = 1 },
                )
                1 -> ModelsScreen(
                    uiState = uiState,
                    engineSnapshot = engineSnapshot,
                    viewModel = viewModel,
                )
                2 -> Column(modifier = Modifier.fillMaxSize()) {
                    // Clean 2-tab switcher between Local Dream and NPU Forge
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = imageSubTab == 0,
                            onClick = { imageSubTab = 0 },
                            label = { Text("Local Dream (توليد الصور)", fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.weight(1f),
                        )
                        FilterChip(
                            selected = imageSubTab == 1,
                            onClick = { imageSubTab = 1 },
                            label = { Text("NPU Forge (تحويل QNN)", fontWeight = FontWeight.SemiBold) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        if (imageSubTab == 0) {
                            LocalDreamScreen(viewModel = viewModel)
                        } else {
                            NpuForgeScreen(
                                viewModel = viewModel,
                                onSwitchToLocalDream = { imageSubTab = 0 },
                            )
                        }
                    }
                }
                3 -> LocalServerScreen(
                    uiState = uiState,
                    serverStatus = serverStatus,
                    engineSnapshot = engineSnapshot,
                    viewModel = viewModel,
                )
                4 -> SystemScreen(
                    uiState = uiState,
                    telemetry = telemetry,
                    engineLogs = engineLogs,
                    crashLogText = crashLogText,
                    viewModel = viewModel,
                )
            }
        }
    }

    // RAM Warning Dialog before loading a model larger than available memory (per SPEC)
    uiState.pendingRamWarning?.let { warning ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissRamWarning() },
            containerColor = MasaColors.Surface,
            title = { Text("تحذير: حجم النموذج أكبر من الذاكرة المتاحة", color = MasaColors.Warning) },
            text = {
                Text(
                    text = "النموذج (${warning.model.name}) يحتاج تقديرياً إلى ~${warning.check.estimatedRequiredMb} MB من الذاكرة، بينما المتاح حالياً ${warning.check.availableRamMb} MB (من إجمالي ${warning.check.totalRamMb} MB).\n\nقد يغلق النظام عملية المحرك أو يبطئ الجهاز. هل تريد المتابعة على أي حال؟",
                    style = MaterialTheme.typography.bodySmall,
                    color = MasaColors.TextPrimary,
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.requestLoadModel(warning.model, forceSkipRamWarning = true) },
                    colors = ButtonDefaults.buttonColors(containerColor = MasaColors.Warning, contentColor = Color(0xFF1F1604)),
                ) {
                    Text("تحميل على أي حال", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissRamWarning() }) {
                    Text("إلغاء")
                }
            },
        )
    }
}

@Composable
private fun MiniPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MasaColors.Surface,
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}
