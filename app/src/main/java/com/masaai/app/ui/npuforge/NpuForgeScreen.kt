package com.masaai.app.ui.npuforge

import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masaai.app.npuforge.CheckpointInfo
import com.masaai.app.npuforge.ConvertService
import com.masaai.app.npuforge.Converter
import com.masaai.app.npuforge.SdxlVae
import com.masaai.app.npuforge.socModelCompat
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class SelectedLora(
    val uri: Uri,
    val name: String,
    val strength: Float = 1.0f,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NpuForgeScreen(
    viewModel: MasaViewModel,
    onSwitchToLocalDream: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val convertState by ConvertService.state.collectAsState()

    var checkpointUri by remember { mutableStateOf<Uri?>(null) }
    var checkpointFileName by remember { mutableStateOf("") }
    var inspectionReport by remember { mutableStateOf<CheckpointInfo.Report?>(null) }
    var isInspecting by remember { mutableStateOf(false) }

    var outputName by remember { mutableStateOf("") }
    var selectedLoras by remember { mutableStateOf<List<SelectedLora>>(emptyList()) }
    var targetModelMode by remember { mutableStateOf(CheckpointInfo.Model.SD15) }
    var clipSkip by remember { mutableIntStateOf(2) }
    var predictionOverride by remember { mutableStateOf<CheckpointInfo.PredictionType?>(null) }
    var addExtra512x768 by remember { mutableStateOf(false) }
    var addExtra768x512 by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableLongStateOf(0L) }

    val hasCompilerBinary = remember {
        File(context.applicationInfo.nativeLibraryDir, "libqnncontextgen.so").exists()
    }
    var storageRefreshTick by remember { mutableIntStateOf(0) }
    val sdxlVaeReady = remember(convertState, storageRefreshTick) { SdxlVae.isReady(context) }
    val freeStorageGb = remember(convertState, storageRefreshTick) {
        context.noBackupFilesDir.usableSpace / 1_000_000_000.0
    }

    val importVaeZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            SdxlVae.importZip(context, input)
                        } ?: false
                    }.getOrDefault(false)
                }
                storageRefreshTick++
                if (ok) {
                    viewModel.showBanner("تم استيراد حزمة SDXL VAE بنجاح وجاهزة للاستخدام ✓")
                } else {
                    viewModel.showBanner("ملف ZIP المختار لا يحتوي على vae_encoder.bin و vae_decoder.bin.", isError = true)
                }
            }
        }
    }

    LaunchedEffect(convertState) {
        val running = convertState as? ConvertService.State.Running ?: return@LaunchedEffect
        while (true) {
            elapsedSeconds = ((SystemClock.elapsedRealtime() - running.startedAt) / 1000L).coerceAtLeast(0L)
            delay(1000L)
        }
    }

    val pickCheckpointLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            checkpointUri = uri
            val name = queryFileName(context, uri)
            checkpointFileName = name
            outputName = name.removeSuffix(".safetensors").replace(Regex("[^a-zA-Z0-9._\\-]"), "_").take(42)
            isInspecting = true
            inspectionReport = null
            scope.launch {
                val report = withContext(Dispatchers.IO) {
                    runCatching { CheckpointInfo.inspect(context, uri) }.getOrNull()
                }
                inspectionReport = report
                if (report != null) {
                    targetModelMode = report.model
                    predictionOverride = report.predictionType
                }
                isInspecting = false
            }
        }
    }

    val pickLoraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val name = queryFileName(context, uri)
            selectedLoras = selectedLoras + SelectedLora(uri = uri, name = name, strength = 1.0f)
        }
    }

    val isRunning = convertState is ConvertService.State.Running

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header Card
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
                Text(
                    text = "NPU Forge — تحويل Safetensors إلى QNN على الهاتف",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.CyanPrimary,
                )
                Text(
                    text = "يحوّل نماذج Stable Diffusion 1.5 وSDXL (.safetensors) مع دمج LoRA مباشرة إلى حزم QNN ZIP جاهزة لـLocal Dream بلا حاسوب.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MasaColors.TextSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "الشريحة: ${socModelCompat()} • أدوات QAIRT: ${if (hasCompilerBinary) "مدمجة ✓" else "تُدمج في CI"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasCompilerBinary) MasaColors.Success else MasaColors.Warning,
                        )
                        Text(
                            text = String.format("التخزين الحر: %.1f GB (SD1.5 يحتاج ~5 GB • SDXL يحتاج ~14 GB)", freeStorageGb),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (freeStorageGb < 8.0) MasaColors.Warning else MasaColors.TextSecondary,
                        )
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    File(context.noBackupFilesDir, "work").deleteRecursively()
                                    context.noBackupFilesDir.listFiles()?.forEach { f ->
                                        if (f.isDirectory && f.name.startsWith("work")) f.deleteRecursively()
                                    }
                                    context.cacheDir.listFiles()?.forEach { f ->
                                        if (f.name != "opencl-cache") f.deleteRecursively()
                                    }
                                }
                                storageRefreshTick++
                                viewModel.showBanner("تم تنظيف ملفات التحويل المؤقتة وتحديث المساحة.")
                            }
                        },
                        enabled = !isRunning,
                    ) {
                        Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("مسح الكاش", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        // Running / Done / Failed Status Card
        when (val st = convertState) {
            is ConvertService.State.Running -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.5.dp, MasaColors.GoldSecondary),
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
                                text = "جاري التحويل • ${elapsedSeconds / 60}m ${elapsedSeconds % 60}s",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.GoldSecondary,
                            )
                            Button(
                                onClick = { ConvertService.stop(context) },
                                colors = ButtonDefaults.buttonColors(containerColor = MasaColors.Error),
                            ) {
                                Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("إيقاف", color = Color.White)
                            }
                        }
                        if (st.config.isNotBlank()) {
                            Text(st.config, style = MaterialTheme.typography.labelSmall, color = MasaColors.CyanPrimary)
                        }
                        Text(
                            text = st.stage + if (st.detail.isNotBlank()) " — ${st.detail}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.TextPrimary,
                        )
                        if (st.steps > 0) {
                            LinearProgressIndicator(
                                progress = { (st.step.toFloat() / st.steps.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                                color = MasaColors.CyanPrimary,
                                trackColor = MasaColors.Background,
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = MasaColors.CyanPrimary,
                                trackColor = MasaColors.Background,
                            )
                        }
                        if (st.log.isNotEmpty()) {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MasaColors.Background)
                                        .padding(8.dp),
                                ) {
                                    Text(
                                        text = st.log.takeLast(20).joinToString("\n"),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            lineHeight = 14.sp,
                                        ),
                                        color = MasaColors.TextSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            is ConvertService.State.Done -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.5.dp, MasaColors.Success),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = MasaColors.Success)
                            Text(
                                text = "تم التحويل بنجاح خلال ${st.seconds / 60} دقيقة و${st.seconds % 60} ثانية!",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.Success,
                            )
                        }
                        Text(
                            text = "حُفظت الحزمة في: ${st.dir}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.TextPrimary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    val candidateZip = resolveExportedZipFile(st.dir)
                                    if (candidateZip != null && candidateZip.exists()) {
                                        viewModel.importLocalDreamZipFromPath(
                                            file = candidateZip,
                                            displayName = candidateZip.nameWithoutExtension,
                                            onImported = onSwitchToLocalDream,
                                        )
                                    } else {
                                        viewModel.showBanner("افتح تبويب Local Dream واضغط (إضافة نموذج QNN .zip) لاختيار الملف من Download/npuforge.")
                                        onSwitchToLocalDream()
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MasaColors.CyanPrimary,
                                    contentColor = MasaColors.OnPrimary,
                                ),
                            ) {
                                Text("إضافة لـLocal Dream", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(onClick = { ConvertService.reset() }) {
                                Text("تحويل جديد")
                            }
                        }
                    }
                }
            }
            is ConvertService.State.Failed -> {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.5.dp, MasaColors.Error),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("فشل التحويل", fontWeight = FontWeight.Bold, color = MasaColors.Error)
                        Text(st.message, style = MaterialTheme.typography.bodySmall, color = MasaColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(st.log.ifBlank { st.message }))
                                    viewModel.showBanner("تم نسخ سجل التحويل.")
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("نسخ السجل")
                            }
                            OutlinedButton(onClick = { ConvertService.reset() }) {
                                Text("إغلاق")
                            }
                        }
                    }
                }
            }
            ConvertService.State.Idle -> {}
        }

        // Step 1: Select Checkpoint (.safetensors)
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
                    text = "1) اختيار ملف النموذج (.safetensors)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.GoldSecondary,
                )
                Button(
                    onClick = { pickCheckpointLauncher.launch(arrayOf("*/*")) },
                    enabled = !isRunning,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MasaColors.CyanPrimary,
                        contentColor = MasaColors.OnPrimary,
                    ),
                ) {
                    Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (checkpointFileName.isBlank()) "اختر ملف .safetensors (SD 1.5 أو SDXL)" else checkpointFileName,
                        fontWeight = FontWeight.Bold,
                    )
                }

                if (isInspecting) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("جاري فحص ترويسة safetensors...", style = MaterialTheme.typography.bodySmall, color = MasaColors.TextSecondary)
                    }
                }

                inspectionReport?.let { rep ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MasaColors.Background,
                        border = BorderStroke(1.dp, if (rep.convertible) MasaColors.Success.copy(alpha = 0.5f) else MasaColors.Error),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "النوع المكتشف: ${rep.architecture} (${rep.model.name}) • ${rep.totalTensors} tensor",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (rep.convertible) MasaColors.Success else MasaColors.Error,
                            )
                            Text(
                                text = "UNet: ${if (rep.unet.present) "✓" else "✗"} • VAE: ${if (rep.vae.present) "✓" else "✗"} • CLIP: ${if (rep.clip.present) "✓" else "✗"} • Prediction: ${rep.predictionType?.name ?: "EPSILON"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.TextSecondary,
                            )
                            if (rep.fatal != null) {
                                Text(rep.fatal, style = MaterialTheme.typography.bodySmall, color = MasaColors.Error)
                            } else if (rep.missing.isNotEmpty()) {
                                Text(
                                    "تنقص بعض الأوزان المطلوبة (${rep.missing.size}): ${rep.missing.take(3).joinToString()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MasaColors.Error,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Step 2: Optional LoRAs + Conversion Configuration
        val rep = inspectionReport
        if (rep != null && rep.convertible) {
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
                        text = "2) خيارات التحويل ودمج LoRA",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.GoldSecondary,
                    )

                    OutlinedTextField(
                        value = outputName,
                        onValueChange = { outputName = it },
                        label = { Text("اسم النموذج الناتج") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isRunning,
                    )

                    if (!rep.model.isSdxl) {
                        Text("وضع التحويل", style = MaterialTheme.typography.labelMedium, color = MasaColors.TextSecondary)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                CheckpointInfo.Model.SD15 to "SD 1.5 قياسي",
                                CheckpointInfo.Model.SD15_SWAP to "SD 1.5 Swap",
                            ).forEach { (m, label) ->
                                FilterChip(
                                    selected = targetModelMode == m,
                                    onClick = { targetModelMode = m },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    enabled = !isRunning,
                                )
                            }
                        }

                        Text("Clip Skip: $clipSkip", style = MaterialTheme.typography.labelMedium, color = MasaColors.TextSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2).forEach { cs ->
                                FilterChip(
                                    selected = clipSkip == cs,
                                    onClick = { clipSkip = cs },
                                    label = { Text("Clip Skip $cs") },
                                    enabled = !isRunning,
                                )
                            }
                        }

                        if (targetModelMode == CheckpointInfo.Model.SD15) {
                            Text("مقاسات إضافية (Resolution Patches)", style = MaterialTheme.typography.labelMedium, color = MasaColors.TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = addExtra512x768,
                                    onClick = { addExtra512x768 = !addExtra512x768 },
                                    label = { Text("512×768") },
                                    enabled = !isRunning,
                                )
                                FilterChip(
                                    selected = addExtra768x512,
                                    onClick = { addExtra768x512 = !addExtra768x512 },
                                    label = { Text("768×512") },
                                    enabled = !isRunning,
                                )
                            }
                        }
                    } else {
                        // SDXL VAE status check (built automatically BEFORE copying checkpoint, or importable via ZIP)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MasaColors.Background,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = if (sdxlVaeReady) {
                                        "SDXL VAE جاهز ومبني لشريحتك ✓"
                                    } else {
                                        "SDXL يتطلب تحضير VAE مرة واحدة (يُبنى الآن قبل نسخ ملف 6.5 GB لتوفير المساحة، أو يمكنك استيراده جاهزاً)"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (sdxlVaeReady) MasaColors.Success else MasaColors.Warning,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (!sdxlVaeReady) {
                                        OutlinedButton(
                                            onClick = {
                                                viewModel.unloadAllHeavyEnginesForNpuForge {
                                                    ConvertService.downloadVae(context)
                                                }
                                            },
                                            enabled = !isRunning,
                                            modifier = Modifier.weight(1f),
                                        ) {
                                            Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("تحضير VAE", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { importVaeZipLauncher.launch(arrayOf("application/zip", "*/*")) },
                                        enabled = !isRunning,
                                        modifier = Modifier.weight(1f),
                                    ) {
                                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("استيراد VAE (.zip)", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = MasaColors.Border)

                    // LoRAs list
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("دمج LoRA اختيارياً (${selectedLoras.size})", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                        OutlinedButton(
                            onClick = { pickLoraLauncher.launch(arrayOf("*/*")) },
                            enabled = !isRunning,
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("إضافة LoRA", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    selectedLoras.forEachIndexed { idx, lora ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MasaColors.Background,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${lora.name} (${String.format("%.2f", lora.strength)})",
                                        modifier = Modifier.weight(1f),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MasaColors.TextPrimary,
                                    )
                                    IconButton(
                                        onClick = { selectedLoras = selectedLoras.filterIndexed { i, _ -> i != idx } },
                                        enabled = !isRunning,
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = "إزالة", tint = MasaColors.Error, modifier = Modifier.size(16.dp))
                                    }
                                }
                                Slider(
                                    value = lora.strength,
                                    onValueChange = { v ->
                                        selectedLoras = selectedLoras.toMutableList().also {
                                            it[idx] = lora.copy(strength = v)
                                        }
                                    },
                                    valueRange = 0.1f..2.0f,
                                    enabled = !isRunning,
                                )
                            }
                        }
                    }

                    Button(
                        onClick = {
                            val uri = checkpointUri ?: return@Button
                            val sizes = buildList {
                                if (addExtra512x768) add("512x768")
                                if (addExtra768x512) add("768x512")
                            }
                            viewModel.unloadAllHeavyEnginesForNpuForge {
                                ConvertService.start(
                                    context = context,
                                    uri = uri,
                                    name = outputName.ifBlank { "masa_qnn_model" },
                                    loras = selectedLoras.map { it.uri to it.strength },
                                    model = targetModelMode,
                                    clipSkip = clipSkip,
                                    predictionType = predictionOverride,
                                    sizes = sizes,
                                    exportFormat = Converter.ExportFormat.ZIP,
                                )
                            }
                        },
                        enabled = !isRunning && hasCompilerBinary,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MasaColors.GoldSecondary,
                            contentColor = MasaColors.OnSecondary,
                        ),
                    ) {
                        Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("بدء التحويل إلى حزمة QNN (.zip)", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

private fun queryFileName(context: android.content.Context, uri: Uri): String {
    var name = ""
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0) name = c.getString(idx) ?: ""
        }
    }
    return name.ifBlank { "model.safetensors" }
}

private fun resolveExportedZipFile(where: String): File? {
    val direct = File(where)
    if (direct.isFile && direct.name.endsWith(".zip", true)) return direct
    val downloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    val rel = where.removePrefix("Download/").removePrefix("Downloads/")
    val inDownloads = File(downloads, rel)
    return if (inDownloads.isFile) inDownloads else null
}
