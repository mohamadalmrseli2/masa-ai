package com.masaai.app.ui.models

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masaai.app.data.BackendChoice
import com.masaai.app.data.EngineChoice
import com.masaai.app.data.ImportedModel
import com.masaai.app.data.ModelSettings
import com.masaai.app.data.ProfilePreset
import com.masaai.app.data.ThinkingMode
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.engine.EngineSnapshot
import com.masaai.app.engine.NativeEngineProbe
import com.masaai.app.ui.MasaUiState
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelsScreen(
    uiState: MasaUiState,
    engineSnapshot: EngineSnapshot,
    viewModel: MasaViewModel,
) {
    var editingSettingsModel by remember { mutableStateOf<ImportedModel?>(null) }
    var pendingMmprojTarget by remember { mutableStateOf<ImportedModel?>(null) }
    var benchmarkPickerModel by remember { mutableStateOf<ImportedModel?>(null) }
    var deleteConfirmModel by remember { mutableStateOf<ImportedModel?>(null) }

    val importGgufLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importGgufModel(uri)
    }

    val importMmprojLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val target = pendingMmprojTarget
        pendingMmprojTarget = null
        if (uri != null && target != null) {
            viewModel.importMmprojForModel(target, uri)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header + Import GGUF button
        item {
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
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "إدارة نماذج GGUF",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.CyanPrimary,
                            )
                            Text(
                                text = "محرك ثقيل واحد ونموذج واحد في الذاكرة • دعم الرسمي وDory",
                                style = MaterialTheme.typography.bodySmall,
                                color = MasaColors.TextSecondary,
                            )
                        }
                    }

                    Button(
                        onClick = { importGgufLauncher.launch(arrayOf("*/*")) },
                        enabled = uiState.importProgress == null,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MasaColors.CyanPrimary,
                            contentColor = MasaColors.OnPrimary,
                        ),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("استيراد ملف نموذج (.gguf)", fontWeight = FontWeight.Bold)
                    }

                    uiState.importProgress?.let { prog ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "جاري نسخ ${prog.fileName} (${NativeEngineProbe.formatSize(prog.bytesCopied)} / ${NativeEngineProbe.formatSize(prog.totalBytes)})",
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.GoldSecondary,
                            )
                            LinearProgressIndicator(
                                progress = { prog.fraction },
                                modifier = Modifier.fillMaxWidth(),
                                color = MasaColors.CyanPrimary,
                                trackColor = MasaColors.Background,
                            )
                        }
                    }

                    if (uiState.isBenchmarking) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MasaColors.GoldSecondary)
                            Text(
                                text = uiState.benchmarkStatusText ?: "جاري قياس الأداء...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MasaColors.GoldSecondary,
                            )
                        }
                    }
                }
            }
        }

        // Empty state
        if (uiState.models.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MasaColors.Surface,
                    border = BorderStroke(1.dp, MasaColors.Border),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("لا توجد نماذج مستوردة بعد", fontWeight = FontWeight.Bold, color = MasaColors.TextPrimary)
                        Text(
                            text = "اضغط (استيراد ملف نموذج) لاختيار أي ملف .gguf من جهازك؛ سيقرأ التطبيق قالب المحادثة والقدرات تلقائياً.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.TextSecondary,
                        )
                    }
                }
            }
        }

        // Imported models list
        items(uiState.models, key = { it.id }) { model ->
            val isLoaded = engineSnapshot.activeModel?.id == model.id && engineSnapshot.state == EngineRuntimeState.READY
            val isStarting = engineSnapshot.activeModel?.id == model.id && engineSnapshot.state == EngineRuntimeState.STARTING

            ModelItemCard(
                model = model,
                isLoaded = isLoaded,
                isStarting = isStarting,
                activeBackendLabel = if (isLoaded) engineSnapshot.activeBackend.labelAr else null,
                busy = uiState.isBenchmarking || engineSnapshot.state == EngineRuntimeState.STARTING,
                onLoadOrUnload = {
                    if (isLoaded) viewModel.unloadCurrentModel() else viewModel.requestLoadModel(model)
                },
                onEditSettings = { editingSettingsModel = model },
                onImportMmproj = {
                    pendingMmprojTarget = model
                    importMmprojLauncher.launch(arrayOf("*/*"))
                },
                onApplyProfile = { preset -> viewModel.applyProfileToModel(model, preset) },
                onAutoTune = { viewModel.autoTuneFastestBackend(model) },
                onBenchmark = { benchmarkPickerModel = model },
                onDelete = { deleteConfirmModel = model },
            )
        }

        // Benchmark Comparison Table
        if (uiState.benchmarks.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.dp, MasaColors.Border),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "مقارنة نتائج Benchmark (${uiState.benchmarks.size})",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.GoldSecondary,
                            )
                            TextButton(onClick = { viewModel.clearBenchmarks() }) {
                                Text("مسح", color = MasaColors.Error)
                            }
                        }

                        uiState.benchmarks.take(12).forEachIndexed { idx, b ->
                            if (idx > 0) HorizontalDivider(color = MasaColors.Border)
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = "${b.modelName} • ${b.backend.labelAr}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MasaColors.TextPrimary,
                                )
                                Text(
                                    text = "توليد: ${String.format("%.1f", b.genTokPerSec)} tok/s • معالجة: ${String.format("%.1f", b.promptTokPerSec)} tok/s • TTFT: ${b.ttftMs}ms • RAM: ${b.peakRamMb} MB",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MasaColors.CyanPrimary,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Per-Model Settings Dialog
    editingSettingsModel?.let { model ->
        ModelSettingsDialog(
            model = model,
            onDismiss = { editingSettingsModel = null },
            onSave = { updatedSettings ->
                viewModel.updateModelSettings(model, updatedSettings)
                editingSettingsModel = null
            },
        )
    }

    // Benchmark Backend Picker Dialog
    benchmarkPickerModel?.let { model ->
        AlertDialog(
            onDismissRequest = { benchmarkPickerModel = null },
            containerColor = MasaColors.Surface,
            title = { Text("تشغيل Benchmark لـ ${model.name}", color = MasaColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "اختر الخلفية المراد قياس سرعتها (توليد ومعالجة وTTFT وRAM):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MasaColors.TextSecondary,
                    )
                    val choices = if (model.capabilities.isDory) {
                        listOf(BackendChoice.CPU)
                    } else {
                        listOf(BackendChoice.HEXAGON, BackendChoice.VULKAN, BackendChoice.OPENCL, BackendChoice.CPU)
                    }
                    choices.forEach { backend ->
                        OutlinedButton(
                            onClick = {
                                benchmarkPickerModel = null
                                viewModel.runSingleBenchmark(model, backend)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(backend.labelAr, color = MasaColors.CyanPrimary)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { benchmarkPickerModel = null }) { Text("إلغاء") }
            },
        )
    }

    // Delete Model Confirmation
    deleteConfirmModel?.let { model ->
        AlertDialog(
            onDismissRequest = { deleteConfirmModel = null },
            containerColor = MasaColors.Surface,
            title = { Text("حذف النموذج؟", color = MasaColors.Error) },
            text = { Text("سيتم حذف ملف ${model.fileName} نهائياً من تخزين التطبيق.", color = MasaColors.TextPrimary) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteModel(model)
                        deleteConfirmModel = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MasaColors.Error),
                ) { Text("حذف", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmModel = null }) { Text("إلغاء") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelItemCard(
    model: ImportedModel,
    isLoaded: Boolean,
    isStarting: Boolean,
    activeBackendLabel: String?,
    busy: Boolean,
    onLoadOrUnload: () -> Unit,
    onEditSettings: () -> Unit,
    onImportMmproj: () -> Unit,
    onApplyProfile: (ProfilePreset) -> Unit,
    onAutoTune: () -> Unit,
    onBenchmark: () -> Unit,
    onDelete: () -> Unit,
) {
    val caps = model.effectiveCapabilities
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
        border = BorderStroke(
            width = if (isLoaded) 1.5.dp else 1.dp,
            color = if (isLoaded) MasaColors.Success else MasaColors.Border,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${model.architecture} • ${model.quantization} • ${NativeEngineProbe.formatSize(model.fileSizeBytes)}" +
                            if (model.layerCount > 0) " • ${model.layerCount} طبقة" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MasaColors.TextSecondary,
                    )
                }
                if (isLoaded) {
                    CapabilityChip("محمّل (${activeBackendLabel ?: ""})", MasaColors.Success)
                }
            }

            // Capabilities & mmproj chips
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (caps.isMoe) {
                    val moeLabel = if (caps.expertCount > 0 && caps.expertUsedCount > 0) {
                        "MoE (${caps.expertCount}×${caps.expertUsedCount})"
                    } else {
                        "MoE"
                    }
                    CapabilityChip(moeLabel, MasaColors.GoldSecondary)
                }
                if (caps.isDory) CapabilityChip("Dory2 (Loops=${model.settings.doryLoops})", MasaColors.GoldSecondary)
                if (model.settings.moeCpuOffload || model.settings.moeCpuLayers > 0) {
                    CapabilityChip(
                        if (model.settings.moeCpuLayers > 0) "CPU-MoE (${model.settings.moeCpuLayers})" else "CPU-MoE",
                        MasaColors.CyanPrimary,
                    )
                }
                if (model.settings.kvCacheQuant != "F16") {
                    CapabilityChip("KV ${model.settings.kvCacheQuant}", MasaColors.Success)
                }
                if (caps.supportsThinking) CapabilityChip("تفكير: ${model.settings.thinkingMode.labelAr}", MasaColors.CyanPrimary)
                if (caps.supportsTools) CapabilityChip("أدوات", MasaColors.CyanPrimary)
                if (model.hasLinkedMmproj) {
                    CapabilityChip("رؤية (mmproj جاهز)", MasaColors.Success)
                } else if (caps.supportsVision) {
                    CapabilityChip("رؤية (يتطلب mmproj)", MasaColors.Warning)
                }
                if (caps.hasChatTemplate) CapabilityChip("قالب GGUF", MasaColors.TextSecondary)
                CapabilityChip("Ctx ${model.settings.contextSize}", MasaColors.TextSecondary)
                CapabilityChip(model.settings.backendChoice.labelAr, MasaColors.TextSecondary)
            }

            if (!model.mmprojFileName.isNullOrBlank()) {
                Text(
                    text = "ملف الرؤية المرتبط: ${model.mmprojFileName}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MasaColors.Success,
                )
            }

            // Profiles (برمجة / شات / سريع)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("الملف الشخصي:", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
                listOf(ProfilePreset.CODING, ProfilePreset.CHAT, ProfilePreset.FAST).forEach { preset ->
                    FilterChip(
                        selected = model.settings.activeProfile == preset,
                        onClick = { onApplyProfile(preset) },
                        label = { Text(preset.labelAr, style = MaterialTheme.typography.labelSmall) },
                    )
                }
            }

            // Primary actions
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onLoadOrUnload,
                    enabled = !busy || isLoaded,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isLoaded) MasaColors.Error else MasaColors.CyanPrimary,
                        contentColor = if (isLoaded) Color.White else MasaColors.OnPrimary,
                    ),
                ) {
                    if (isStarting) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MasaColors.OnPrimary)
                        Spacer(Modifier.width(6.dp))
                        Text("جاري التحميل...")
                    } else if (isLoaded) {
                        Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تفريغ", fontWeight = FontWeight.Bold)
                    } else {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تحميل", fontWeight = FontWeight.Bold)
                    }
                }

                OutlinedButton(
                    onClick = onEditSettings,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("إعدادات")
                }
            }

            // Secondary actions row
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(onClick = onImportMmproj) {
                    Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("ربط mmproj", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onAutoTune, enabled = !busy) {
                    Icon(Icons.Outlined.AutoFixHigh, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("أسرع Backend", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onBenchmark, enabled = !busy) {
                    Icon(Icons.Outlined.Speed, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Benchmark", style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onDelete, enabled = !isStarting) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(15.dp), tint = MasaColors.Error)
                    Spacer(Modifier.width(4.dp))
                    Text("حذف", style = MaterialTheme.typography.labelSmall, color = MasaColors.Error)
                }
            }
        }
    }
}

@Composable
private fun CapabilityChip(text: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = color.copy(alpha = 0.14f),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelSettingsDialog(
    model: ImportedModel,
    onDismiss: () -> Unit,
    onSave: (ModelSettings) -> Unit,
) {
    val init = model.settings
    var engineChoice by remember { mutableStateOf(init.engineChoice) }
    var backendChoice by remember { mutableStateOf(init.backendChoice) }
    var threads by remember { mutableIntStateOf(init.threads) }
    var gpuLayers by remember { mutableIntStateOf(init.gpuLayers) }
    var contextSize by remember { mutableIntStateOf(init.contextSize) }
    var temperature by remember { mutableFloatStateOf(init.temperature) }
    var topP by remember { mutableFloatStateOf(init.topP) }
    var doryLoops by remember { mutableIntStateOf(init.doryLoops) }
    var thinkingMode by remember { mutableStateOf(init.thinkingMode) }
    var systemPrompt by remember { mutableStateOf(init.systemPrompt) }
    var moeCpuOffload by remember { mutableStateOf(init.moeCpuOffload) }
    var moeCpuLayers by remember { mutableIntStateOf(init.moeCpuLayers) }
    var flashAttention by remember { mutableStateOf(init.flashAttention) }
    var kvCacheQuant by remember { mutableStateOf(init.kvCacheQuant) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MasaColors.Surface,
        title = { Text("إعدادات ${model.name}", color = MasaColors.CyanPrimary, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("المحرك", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    EngineChoice.entries.forEach { choice ->
                        FilterChip(
                            selected = engineChoice == choice,
                            onClick = { engineChoice = choice },
                            label = { Text(choice.labelAr, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                Text("الخلفية (Backend)", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BackendChoice.entries.forEach { choice ->
                        FilterChip(
                            selected = backendChoice == choice,
                            onClick = { backendChoice = choice },
                            label = { Text(choice.labelAr, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                if (model.capabilities.isDory || engineChoice == EngineChoice.DORY) {
                    Text("حلقات Dory (Loops): $doryLoops (الافتراضي 2)", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..4).forEach { n ->
                            FilterChip(
                                selected = doryLoops == n,
                                onClick = { doryLoops = n },
                                label = { Text("$n") },
                            )
                        }
                    }
                }

                if (model.capabilities.supportsThinking) {
                    Text("مستوى التفكير", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThinkingMode.entries.forEach { mode ->
                            FilterChip(
                                selected = thinkingMode == mode,
                                onClick = { thinkingMode = mode },
                                label = { Text(mode.labelAr, style = MaterialTheme.typography.labelSmall) },
                            )
                        }
                    }
                }

                HorizontalDivider(color = MasaColors.Border)

                // MoE & Memory Engine Controls
                Text(
                    text = if (model.capabilities.isMoe) "محرك نماذج MoE وإدارة الذاكرة (تم اكتشاف MoE ✓)" else "محرك MoE وإدارة الذاكرة",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.GoldSecondary,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("تفريغ خبراء MoE إلى المعالج (--cpu-moe)", style = MaterialTheme.typography.labelMedium, color = MasaColors.TextPrimary)
                        Text("يبقي طبقات الانتباه على GPU/NPU وخبراء MoE على CPU لتشغيل نماذج ضخمة داخل 12 GB RAM.", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
                    }
                    Switch(checked = moeCpuOffload, onCheckedChange = { moeCpuOffload = it })
                }

                Text(
                    text = if (moeCpuLayers == 0) "طبقات خبراء MoE على CPU (--n-cpu-moe): تلقائي" else "طبقات خبراء MoE على CPU (--n-cpu-moe): $moeCpuLayers",
                    style = MaterialTheme.typography.labelSmall,
                    color = MasaColors.TextPrimary,
                )
                Slider(
                    value = moeCpuLayers.toFloat(),
                    onValueChange = { moeCpuLayers = it.toInt() },
                    valueRange = 0f..64f,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Flash Attention (-fa on)", style = MaterialTheme.typography.labelMedium, color = MasaColors.TextPrimary)
                        Text("يسرّع السياق الطويل ويقلّل استهلاك الذاكرة.", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
                    }
                    Switch(checked = flashAttention, onCheckedChange = { flashAttention = it })
                }

                Text("ضغط ذاكرة السياق (KV Cache): $kvCacheQuant", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("F16" to "F16 (دقة كاملة)", "Q8_0" to "Q8_0 (متوازن)", "Q4_0" to "Q4_0 (توفير عالٍ)").forEach { (key, label) ->
                        FilterChip(
                            selected = kvCacheQuant == key,
                            onClick = { kvCacheQuant = key },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                HorizontalDivider(color = MasaColors.Border)

                Text("عدد المسارات (Threads): $threads", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                Slider(value = threads.toFloat(), onValueChange = { threads = it.toInt() }, valueRange = 1f..10f, steps = 8)

                Text("طبقات GPU/NPU (ngl): $gpuLayers", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                Slider(value = gpuLayers.toFloat(), onValueChange = { gpuLayers = it.toInt() }, valueRange = 0f..99f)

                Text("طول السياق (Context): $contextSize", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(2048, 4096, 8192, 16384, 32768).forEach { c ->
                        FilterChip(
                            selected = contextSize == c,
                            onClick = { contextSize = c },
                            label = { Text("$c", style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }

                Text("Temperature: ${String.format("%.2f", temperature)}", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..1.5f)

                Text("Top-P: ${String.format("%.2f", topP)}", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                Slider(value = topP, onValueChange = { topP = it }, valueRange = 0.1f..1.0f)

                OutlinedTextField(
                    value = systemPrompt,
                    onValueChange = { systemPrompt = it },
                    label = { Text("System Prompt") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                )

                if (model.capabilities.chatTemplatePreview.isNotBlank()) {
                    Text("معاينة قالب المحادثة من GGUF", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MasaColors.Background,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = model.capabilities.chatTemplatePreview,
                                modifier = Modifier.padding(8.dp),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                                color = MasaColors.TextSecondary,
                                maxLines = 6,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        init.copy(
                            engineChoice = engineChoice,
                            backendChoice = backendChoice,
                            threads = threads,
                            gpuLayers = gpuLayers,
                            contextSize = contextSize,
                            temperature = temperature,
                            topP = topP,
                            doryLoops = doryLoops,
                            thinkingMode = thinkingMode,
                            systemPrompt = systemPrompt,
                            moeCpuOffload = moeCpuOffload,
                            moeCpuLayers = moeCpuLayers,
                            flashAttention = flashAttention,
                            kvCacheQuant = kvCacheQuant,
                            activeProfile = ProfilePreset.CUSTOM,
                        ),
                    )
                },
            ) { Text("حفظ") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
    )
}
