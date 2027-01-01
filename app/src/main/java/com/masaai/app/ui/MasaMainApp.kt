package com.masaai.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.masaai.app.R
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.ui.chat.ChatScreen
import com.masaai.app.ui.imagegen.LocalDreamScreen
import com.masaai.app.ui.models.ModelsScreen
import com.masaai.app.ui.npuforge.NpuForgeScreen
import com.masaai.app.ui.opencode.OpenCodeScreen
import com.masaai.app.ui.server.LocalServerScreen
import com.masaai.app.ui.system.SystemScreen
import com.masaai.app.ui.theme.MasaAiTheme
import com.masaai.app.ui.theme.MasaColors
import com.masaai.app.ui.theme.MasaThemePreset

@OptIn(ExperimentalMaterial3Api::class)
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
    var systemSubTab by remember { mutableIntStateOf(0) } // 0 = System/Themes, 1 = Local OpenAI Server
    var showThemeSheet by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val isImeVisible = WindowInsets.ime.getBottom(density) > 0

    MasaAiTheme(themeId = uiState.appSettings.themeId) {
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
                    // Compact brand + live telemetry + quick dual-color theme switcher header
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MasaColors.Surface.copy(alpha = 0.85f),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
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
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.2.dp, MasaColors.dualAccentBrush()),
                                        color = MasaColors.Background,
                                    ) {
                                        Image(
                                            painter = painterResource(id = R.drawable.masa_ai_logo),
                                            contentDescription = "Masa Ai",
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(RoundedCornerShape(10.dp)),
                                        )
                                    }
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
                                    Surface(
                                        shape = CircleShape,
                                        color = MasaColors.SurfaceVariant,
                                        border = BorderStroke(1.dp, MasaColors.dualAccentBrush()),
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .clickable { showThemeSheet = true },
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Outlined.Palette,
                                                contentDescription = "تغيير ألوان الواجهة",
                                                tint = MasaColors.GoldSecondary,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                            // Harmonious dual-color signature accent strip
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(MasaColors.dualAccentBrush()),
                            )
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
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = accent.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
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
                // Hide bottom bar while soft keyboard is open so input box + Send button stay right above the keyboard
                if (!isImeVisible) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(color = MasaColors.Border.copy(alpha = 0.7f), thickness = 1.dp)
                        NavigationBar(
                            modifier = Modifier.navigationBarsPadding(),
                            containerColor = MasaColors.Surface,
                            contentColor = MasaColors.TextPrimary,
                            tonalElevation = 0.dp,
                        ) {
                            val navColors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MasaColors.CyanPrimary,
                                selectedTextColor = MasaColors.GoldSecondary,
                                unselectedIconColor = MasaColors.TextSecondary,
                                unselectedTextColor = MasaColors.TextSecondary,
                                indicatorColor = MasaColors.CyanPrimary.copy(alpha = 0.16f),
                            )
                            NavigationBarItem(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                icon = { Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = "الشات") },
                                label = { Text("الشات", fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal) },
                                colors = navColors,
                            )
                            NavigationBarItem(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                icon = { Icon(Icons.Outlined.Memory, contentDescription = "النماذج") },
                                label = { Text("النماذج", fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal) },
                                colors = navColors,
                            )
                            NavigationBarItem(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                icon = { Icon(Icons.Outlined.Code, contentDescription = "الكود") },
                                label = { Text("الكود", fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Normal) },
                                colors = navColors,
                            )
                            NavigationBarItem(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                icon = { Icon(Icons.Outlined.Image, contentDescription = "الصور") },
                                label = { Text("الصور", fontWeight = if (selectedTab == 3) FontWeight.Bold else FontWeight.Normal) },
                                colors = navColors,
                            )
                            NavigationBarItem(
                                selected = selectedTab == 4,
                                onClick = { selectedTab = 4 },
                                icon = { Icon(Icons.Outlined.MonitorHeart, contentDescription = "النظام") },
                                label = { Text("النظام", fontWeight = if (selectedTab == 4) FontWeight.Bold else FontWeight.Normal) },
                                colors = navColors,
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            val subTabChipColors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = MasaColors.CyanPrimary.copy(alpha = 0.2f),
                selectedLabelColor = MasaColors.CyanPrimary,
                containerColor = MasaColors.Surface,
                labelColor = MasaColors.TextSecondary,
            )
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
                    2 -> OpenCodeScreen(viewModel = viewModel)
                    3 -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChip(
                                selected = imageSubTab == 0,
                                onClick = { imageSubTab = 0 },
                                label = {
                                    Text(
                                        "صور (Local Dream)",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = subTabChipColors,
                                modifier = Modifier.weight(1f),
                            )
                            FilterChip(
                                selected = imageSubTab == 1,
                                onClick = { imageSubTab = 1 },
                                label = {
                                    Text(
                                        "فيديو (AI Video)",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = subTabChipColors,
                                modifier = Modifier.weight(1f),
                            )
                            FilterChip(
                                selected = imageSubTab == 2,
                                onClick = { imageSubTab = 2 },
                                label = {
                                    Text(
                                        "NPU Forge",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = subTabChipColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            when (imageSubTab) {
                                0 -> LocalDreamScreen(viewModel = viewModel)
                                1 -> com.masaai.app.ui.videogen.VideoGenScreen(viewModel = viewModel)
                                else -> NpuForgeScreen(
                                    viewModel = viewModel,
                                    onSwitchToLocalDream = { imageSubTab = 0 },
                                )
                            }
                        }
                    }
                    4 -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = systemSubTab == 0,
                                onClick = { systemSubTab = 0 },
                                label = {
                                    Text(
                                        "النظام والألوان",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = subTabChipColors,
                                modifier = Modifier.weight(1f),
                            )
                            FilterChip(
                                selected = systemSubTab == 1,
                                onClick = { systemSubTab = 1 },
                                label = {
                                    Text(
                                        if (serverStatus.running) "السيرفر المحلي (يعمل ✓)" else "السيرفر المحلي (API)",
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = subTabChipColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            if (systemSubTab == 0) {
                                SystemScreen(
                                    uiState = uiState,
                                    telemetry = telemetry,
                                    engineLogs = engineLogs,
                                    crashLogText = crashLogText,
                                    viewModel = viewModel,
                                )
                            } else {
                                LocalServerScreen(
                                    uiState = uiState,
                                    serverStatus = serverStatus,
                                    engineSnapshot = engineSnapshot,
                                    viewModel = viewModel,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Quick 12-Theme Picker Bottom Sheet (Dark, Pure AMOLED, Light)
        if (showThemeSheet) {
            ModalBottomSheet(
                onDismissRequest = { showThemeSheet = false },
                containerColor = MasaColors.Surface,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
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
                            modifier = Modifier.size(22.dp),
                        )
                        Column {
                            Text(
                                text = "ثيمات وألوان الواجهة (12 خياراً)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.TextPrimary,
                            )
                            Text(
                                text = "ثيمات داكنة ثنائية اللون، أسود AMOLED نقي، وثيمات فاتحة مريحة للعين",
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.TextSecondary,
                            )
                        }
                    }

                    MasaThemePreset.entries.forEach { preset ->
                        val p = preset.palette
                        val selected = uiState.appSettings.themeId == p.id
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.updateAppSettings { it.copy(themeId = p.id) }
                                    showThemeSheet = false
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
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Brush.linearGradient(listOf(p.primary, p.secondary))),
                                    )
                                    Column {
                                        Text(
                                            text = p.nameAr,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = p.textPrimary,
                                        )
                                        Text(
                                            text = p.subtitleAr,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = p.textSecondary,
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(p.primary),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(p.secondary),
                                    )
                                    if (selected) {
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = "مفعّل",
                                            tint = p.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(18.dp))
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
                        colors = ButtonDefaults.buttonColors(containerColor = MasaColors.Warning, contentColor = MasaColors.OnSecondary),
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
}

@Composable
private fun MiniPill(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MasaColors.Background.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
        )
    }
}
