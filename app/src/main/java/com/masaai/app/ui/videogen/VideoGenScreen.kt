package com.masaai.app.ui.videogen

import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.masaai.app.engine.NativeEngineProbe
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors
import com.masaai.app.videogen.GeneratedVideoRecord
import com.masaai.app.videogen.VideoEngineBackend
import com.masaai.app.videogen.VideoGenParams
import com.masaai.app.videogen.VideoGenState
import com.masaai.app.videogen.VideoModelEntry
import com.masaai.app.videogen.VideoPresets
import com.masaai.app.videogen.VideoResolution
import java.io.File
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VideoGenScreen(
    viewModel: MasaViewModel,
) {
    val engine = viewModel.videoGenEngine
    val snapshot by engine.snapshot.collectAsState()
    val models by engine.models.collectAsState()
    val gallery by engine.gallery.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()

    val hasNpuDit = remember { engine.isNpuDitVideoAvailable() }
    val hasSdCpp = remember { engine.isSdCppVideoAvailable() }

    var selectedModelId by remember { mutableStateOf<String?>(null) }
    val selectedModel = models.firstOrNull { it.id == selectedModelId } ?: models.firstOrNull()

    var showSeparateImportDialog by remember { mutableStateOf(false) }

    var prompt by remember { mutableStateOf("") }
    var negativePrompt by remember { mutableStateOf("low quality, blurry, jittery, distorted, watermark, text, static") }
    var durationSeconds by remember { mutableIntStateOf(2) }
    var steps by remember { mutableIntStateOf(12) }
    var cfg by remember { mutableFloatStateOf(5.0f) }
    var flowShift by remember { mutableFloatStateOf(5.0f) }
    var scheduler by remember { mutableStateOf("euler") }
    var seedText by remember { mutableStateOf("") }
    var useVulkan by remember { mutableStateOf(true) }
    var lowRam by remember { mutableStateOf(true) }
    var initImagePath by remember { mutableStateOf<String?>(null) }
    var selectedRes by remember { mutableStateOf(VideoPresets.RESOLUTIONS_GGUF[3]) }
    var viewingRecord by remember { mutableStateOf<GeneratedVideoRecord?>(null) }

    LaunchedEffect(selectedModel?.id) {
        selectedModel?.let { m ->
            steps = m.backend.defaultSteps
            cfg = m.backend.defaultCfg
            scheduler = m.backend.defaultScheduler
            flowShift = m.backend.defaultFlowShift
            selectedRes = if (m.backend.isNpuDit) {
                VideoPresets.RESOLUTIONS_FASTWAN_NPU[2]
            } else if (m.backend == VideoEngineBackend.LTX_VIDEO_GGUF) {
                VideoPresets.RESOLUTIONS_GGUF[5]
            } else {
                VideoPresets.RESOLUTIONS_GGUF[3]
            }
        }
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importVideoZip(uri)
    }

    val pickInitImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                engine.stageInitImage(uri)
                    .onSuccess { path ->
                        initImagePath = path
                        viewModel.showBanner("تم تحديد صورة البداية (Image-to-Video).")
                    }
                    .onFailure { err ->
                        viewModel.showBanner("تعذّر تحميل صورة البداية: ${err.message}", isError = true)
                    }
            }
        }
    }

    val isBusy = snapshot.state == VideoGenState.STARTING ||
        snapshot.state == VideoGenState.GENERATING ||
        snapshot.state == VideoGenState.ENCODING

    val initImageThumb = remember(initImagePath) {
        initImagePath?.let { BitmapFactory.decodeFile(it) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header & Multi-Engine Status Card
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
                    Text(
                        text = "استوديو الفيديو المحلي (متعدد النماذج)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.CyanPrimary,
                    )
                    Text(
                        text = "يدعم محركين معاً لتشغيل أكثر من نموذج فيديو على جهازك بدون إنترنت:",
                        style = MaterialTheme.typography.bodySmall,
                        color = MasaColors.TextSecondary,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        EngineChipBadge(
                            title = "Hexagon NPU (DiT)",
                            subtitle = "FastWan2.2 5B (3 خطوات)",
                            ready = hasNpuDit,
                            modifier = Modifier.weight(1f),
                        )
                        EngineChipBadge(
                            title = "GGUF (Vulkan/CPU)",
                            subtitle = "Wan 2.1 1.3B • LTX 2B • Wan 2.2",
                            ready = hasSdCpp,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                            enabled = uiState.videoImportStatus == null,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MasaColors.CyanPrimary,
                                contentColor = MasaColors.OnPrimary,
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("حزمة ZIP", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        }
                        OutlinedButton(
                            onClick = { showSeparateImportDialog = true },
                            enabled = uiState.videoImportStatus == null,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("ملفات GGUF/DiT", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                        }
                    }

                    uiState.videoImportStatus?.let { status ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MasaColors.GoldSecondary)
                            Text(status, style = MaterialTheme.typography.bodySmall, color = MasaColors.GoldSecondary)
                        }
                    }
                }
            }
        }

        // Imported Video Models Selector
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
                    Text(
                        text = "نماذج الفيديو المستوردة (${models.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.GoldSecondary,
                    )

                    if (models.isEmpty()) {
                        Text(
                            text = "أضف نموذج فيديو لبدء التوليد:\n• FastWan2.2 TI2V 5B (ConvRot NPU — الأسرع بـ 3 خطوات)\n• Wan 2.1 T2V 1.3B (GGUF ~1.2 GB — الأخف على RAM)\n• LTX-Video 2B 0.9.8 Distilled / LTX-2.3 (GGUF)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.TextSecondary,
                        )
                    } else {
                        models.forEachIndexed { idx, model ->
                            if (idx > 0) HorizontalDivider(color = MasaColors.Border)
                            VideoModelRow(
                                model = model,
                                selected = selectedModel?.id == model.id,
                                onSelect = { selectedModelId = model.id },
                                onDelete = { viewModel.deleteVideoModel(model) },
                            )
                        }
                    }
                }
            }
        }

        // Video Generation Controls
        if (selectedModel != null) {
            item {
                val resPresets = if (selectedModel.backend.isNpuDit) {
                    VideoPresets.RESOLUTIONS_FASTWAN_NPU
                } else {
                    VideoPresets.RESOLUTIONS_GGUF
                }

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
                            text = "إعدادات توليد الفيديو (${selectedModel.name})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.CyanPrimary,
                        )

                        OutlinedTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            label = { Text("وصف المشهد والحركة (Prompt)") },
                            placeholder = { Text("a golden falcon soaring over desert dunes at sunset, cinematic tracking shot, 4k") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 5,
                        )

                        OutlinedTextField(
                            value = negativePrompt,
                            onValueChange = { negativePrompt = it },
                            label = { Text("الوصف السلبي (Negative Prompt)") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 2,
                        )

                        // Image-to-Video (I2V) optional init image
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MasaColors.Background,
                            border = BorderStroke(1.dp, if (initImagePath != null) MasaColors.GoldSecondary else MasaColors.Border),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (initImageThumb != null) {
                                    Image(
                                        bitmap = initImageThumb.asImageBitmap(),
                                        contentDescription = "صورة البداية",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(54.dp)
                                            .clip(RoundedCornerShape(8.dp)),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (initImagePath != null) "تحريك صورة (Image-to-Video ✓)" else "تحريك صورة (Image-to-Video — اختياري)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (initImagePath != null) MasaColors.GoldSecondary else MasaColors.TextPrimary,
                                    )
                                    OutlinedButton(
                                        onClick = { pickInitImageLauncher.launch("image/*") },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    ) {
                                        Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            if (initImagePath == null) "اختيار صورة بداية" else "تغيير الصورة",
                                            style = MaterialTheme.typography.labelSmall,
                                        )
                                    }
                                }
                                if (initImagePath != null) {
                                    IconButton(onClick = { initImagePath = null }) {
                                        Icon(Icons.Outlined.Close, contentDescription = "إزالة", tint = MasaColors.Error, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }

                        Text("الأبعاد (${selectedRes})", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            resPresets.forEach { res ->
                                FilterChip(
                                    selected = selectedRes.width == res.width && selectedRes.height == res.height,
                                    onClick = { selectedRes = res },
                                    label = { Text(res.toString(), style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }

                        Text("المدة (Duration): $durationSeconds ثانية (${selectedModel.backend.defaultFps} FPS)", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                        Slider(value = durationSeconds.toFloat(), onValueChange = { durationSeconds = it.toInt() }, valueRange = 1f..5f, steps = 3)

                        Text("الخطوات (Steps): $steps", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                        Slider(value = steps.toFloat(), onValueChange = { steps = it.toInt() }, valueRange = 2f..35f)

                        Text("CFG Scale: ${String.format("%.1f", cfg)}", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                        Slider(value = cfg, onValueChange = { cfg = it }, valueRange = 1f..10f)

                        if (!selectedModel.backend.isNpuDit) {
                            Text("المُجدول (Sampling Method)", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                VideoPresets.SD_CPP_SCHEDULERS.forEach { (id, label) ->
                                    FilterChip(
                                        selected = scheduler == id,
                                        onClick = { scheduler = id },
                                        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("تسريع Vulkan GPU (Adreno)", style = MaterialTheme.typography.bodySmall, color = MasaColors.TextPrimary)
                                Switch(checked = useVulkan, onCheckedChange = { useVulkan = it })
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("وضع توفير الذاكرة (Low-RAM / Offload)", style = MaterialTheme.typography.bodySmall, color = MasaColors.TextPrimary)
                            Switch(checked = lowRam, onCheckedChange = { lowRam = it })
                        }

                        OutlinedTextField(
                            value = seedText,
                            onValueChange = { seedText = it.filter { ch -> ch.isDigit() }.take(12) },
                            label = { Text("Seed (اختياري)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (isBusy) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = snapshot.statusDetail.ifBlank { snapshot.state.labelAr },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MasaColors.GoldSecondary,
                                )
                                LinearProgressIndicator(
                                    progress = { snapshot.progressFraction },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = MasaColors.CyanPrimary,
                                    trackColor = MasaColors.Background,
                                )
                                Button(
                                    onClick = { viewModel.abortVideoGeneration() },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MasaColors.Error),
                                ) {
                                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("إيقاف توليد الفيديو", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                            Button(
                                onClick = {
                                    if (prompt.isBlank()) {
                                        viewModel.showBanner("اكتب وصف الفيديو أولاً.", isError = true)
                                    } else {
                                        viewModel.generateVideo(
                                            model = selectedModel,
                                            params = VideoGenParams(
                                                prompt = prompt.trim(),
                                                negativePrompt = negativePrompt.trim(),
                                                width = selectedRes.width,
                                                height = selectedRes.height,
                                                durationSeconds = durationSeconds,
                                                fps = selectedModel.backend.defaultFps,
                                                steps = steps,
                                                cfg = cfg,
                                                seed = seedText.toLongOrNull(),
                                                scheduler = scheduler,
                                                flowShift = flowShift,
                                                useVulkan = useVulkan,
                                                lowRam = lowRam,
                                                initImagePath = initImagePath,
                                            ),
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MasaColors.CyanPrimary,
                                    contentColor = MasaColors.OnPrimary,
                                ),
                            ) {
                                Icon(Icons.Outlined.Movie, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (initImagePath != null) "توليد فيديو من صورة (I2V)" else "توليد الفيديو محلياً (MP4)",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Video Player Card (Latest or Selected)
        val activeVideo = viewingRecord ?: snapshot.latestRecord
        if (activeVideo != null && File(activeVideo.filePath).exists()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.dp, MasaColors.CyanPrimary.copy(alpha = 0.55f)),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val ratio = (activeVideo.width.toFloat() / activeVideo.height.coerceAtLeast(1).toFloat()).coerceIn(0.5f, 2.2f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(ratio)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.Black),
                        ) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        layoutParams = android.view.ViewGroup.LayoutParams(
                                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                        )
                                        val mc = MediaController(ctx)
                                        mc.setAnchorView(this)
                                        setMediaController(mc)
                                        setOnPreparedListener { mp ->
                                            mp.isLooping = true
                                            start()
                                        }
                                        setVideoPath(activeVideo.filePath)
                                    }
                                },
                                update = { vv ->
                                    if (vv.tag != activeVideo.filePath) {
                                        vv.tag = activeVideo.filePath
                                        vv.setVideoPath(activeVideo.filePath)
                                        vv.start()
                                    }
                                },
                            )
                        }
                        Text(
                            text = "${activeVideo.width}×${activeVideo.height} • ${activeVideo.fps}fps • ${activeVideo.backendLabel} • ${String.format("%.1fs", activeVideo.generationMs / 1000.0)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MasaColors.TextSecondary,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { viewModel.saveGeneratedVideoToGallery(activeVideo) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MasaColors.GoldSecondary,
                                    contentColor = MasaColors.OnSecondary,
                                ),
                            ) {
                                Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("حفظ MP4 في المعرض", fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.deleteGeneratedVideo(activeVideo)
                                    if (viewingRecord?.id == activeVideo.id) viewingRecord = null
                                },
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MasaColors.Error, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
        }

        // Local Video History Strip
        if (gallery.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.dp, MasaColors.Border),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "معرض الفيديوهات (${gallery.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.GoldSecondary,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(gallery, key = { it.id }) { rec ->
                                val thumb = remember(rec.thumbnailPath) {
                                    rec.thumbnailPath?.let { BitmapFactory.decodeFile(it) }
                                }
                                Box(
                                    modifier = Modifier
                                        .size(92.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MasaColors.Background)
                                        .clickable { viewingRecord = rec },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (thumb != null) {
                                        Image(
                                            bitmap = thumb.asImageBitmap(),
                                            contentDescription = rec.prompt,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Outlined.PlayCircleOutline,
                                        contentDescription = "تشغيل",
                                        tint = Color.White,
                                        modifier = Modifier.size(30.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSeparateImportDialog) {
        SeparateVideoFilesImportDialog(
            onDismiss = { showSeparateImportDialog = false },
            onImport = { name, backend, ditUri, vaeUri, teUri ->
                showSeparateImportDialog = false
                viewModel.importVideoSeparateFiles(name, backend, ditUri, vaeUri, teUri)
            },
        )
    }
}

@Composable
private fun EngineChipBadge(
    title: String,
    subtitle: String,
    ready: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MasaColors.Background,
        border = BorderStroke(1.dp, if (ready) MasaColors.Success.copy(alpha = 0.55f) else MasaColors.Border),
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            Text(
                text = "$title ${if (ready) "✓" else "•"}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (ready) MasaColors.Success else MasaColors.Warning,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MasaColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VideoModelRow(
    model: VideoModelEntry,
    selected: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MasaColors.SurfaceVariant else MasaColors.Background,
        border = BorderStroke(1.dp, if (selected) MasaColors.CyanPrimary else MasaColors.Border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${model.backend.labelAr} • ${NativeEngineProbe.formatSize(model.totalSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (model.backend.isNpuDit) MasaColors.Success else MasaColors.CyanPrimary,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "حذف", tint = MasaColors.Error, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeparateVideoFilesImportDialog(
    onDismiss: () -> Unit,
    onImport: (String, VideoEngineBackend, Uri, Uri?, Uri?) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var backend by remember { mutableStateOf(VideoEngineBackend.WAN21_GGUF) }
    var ditUri by remember { mutableStateOf<Uri?>(null) }
    var vaeUri by remember { mutableStateOf<Uri?>(null) }
    var teUri by remember { mutableStateOf<Uri?>(null) }

    val pickDit = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) ditUri = it }
    val pickVae = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) vaeUri = it }
    val pickTe = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) teUri = it }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MasaColors.Surface,
        title = { Text("استيراد نموذج فيديو بملفات منفصلة", color = MasaColors.CyanPrimary) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم النموذج") },
                    placeholder = { Text("مثال: Wan 2.1 1.3B Q4") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("نوع المحرك / المعمارية:", style = MaterialTheme.typography.labelMedium, color = MasaColors.GoldSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    VideoEngineBackend.entries.forEach { b ->
                        FilterChip(
                            selected = backend == b,
                            onClick = { backend = b },
                            label = { Text(b.shortBadge, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                Text(backend.labelAr, style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)

                OutlinedButton(
                    onClick = { pickDit.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (ditUri != null) "1. النموذج الرئيسي (DiT) ✓" else "1. اختيار ملف DiT (.gguf / .safetensors) *")
                }
                OutlinedButton(
                    onClick = { pickVae.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (vaeUri != null) "2. ملف VAE ✓" else "2. اختيار ملف VAE (.safetensors / .gguf)")
                }
                OutlinedButton(
                    onClick = { pickTe.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (teUri != null) "3. مشفّر النص (T5XXL / LLM) ✓" else "3. اختيار ملف Text Encoder (.gguf / .safetensors)")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val d = ditUri ?: return@Button
                    onImport(name.ifBlank { backend.labelAr }, backend, d, vaeUri, teUri)
                },
                enabled = ditUri != null,
            ) { Text("استيراد") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("إلغاء") }
        },
    )
}
