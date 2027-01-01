package com.masaai.app.ui.imagegen

import android.graphics.BitmapFactory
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Image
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import com.masaai.app.engine.NativeEngineProbe
import com.masaai.app.imagegen.GeneratedImageRecord
import com.masaai.app.imagegen.ImageGenParams
import com.masaai.app.imagegen.ImageModelEntry
import com.masaai.app.imagegen.ImageResolution
import com.masaai.app.imagegen.LocalDreamSchedulers
import com.masaai.app.imagegen.LocalDreamState
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocalDreamScreen(
    viewModel: MasaViewModel,
) {
    val engine = viewModel.localDreamEngine
    val snapshot by engine.snapshot.collectAsState()
    val models by engine.models.collectAsState()
    val gallery by engine.gallery.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedModelId by remember { mutableStateOf<String?>(null) }
    val selectedModel = models.firstOrNull { it.id == selectedModelId } ?: models.firstOrNull()

    var prompt by remember { mutableStateOf("") }
    var negativePrompt by remember {
        mutableStateOf("lowres, bad anatomy, bad hands, text, error, blurry, worst quality, low quality")
    }
    var steps by remember { mutableIntStateOf(25) }
    var cfg by remember { mutableFloatStateOf(7.0f) }
    var scheduler by remember { mutableStateOf("dpm_karras") }
    var seedText by remember { mutableStateOf("") }
    var selectedResolution by remember { mutableStateOf(ImageResolution(512, 512, "1:1")) }
    var showPreview by remember { mutableStateOf(true) }
    var lowRam by remember { mutableStateOf(true) }
    var viewingRecord by remember { mutableStateOf<GeneratedImageRecord?>(null) }

    // Image-to-Image (img2img) state
    var img2ImgPath by remember { mutableStateOf<String?>(null) }
    var denoiseStrength by remember { mutableFloatStateOf(0.65f) }

    LaunchedEffect(selectedModel?.id) {
        selectedModel?.let { m ->
            steps = m.defaultSteps
            cfg = m.defaultCfg
            scheduler = m.defaultScheduler
            selectedResolution = m.availableResolutions.firstOrNull() ?: ImageResolution(m.defaultWidth, m.defaultHeight, "1:1")
        }
    }

    val importZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.importLocalDreamQnnZip(uri)
    }

    val pickSourceImageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                engine.stageInputImage(uri)
                    .onSuccess { path ->
                        img2ImgPath = path
                        viewModel.showBanner("تم اختيار الصورة المرجعية لوضع (صورة إلى صورة).")
                    }
                    .onFailure { err ->
                        viewModel.showBanner("تعذّر تحميل الصورة المرجعية: ${err.message}", isError = true)
                    }
            }
        }
    }

    val isBusy = snapshot.state == LocalDreamState.STARTING || snapshot.state == LocalDreamState.GENERATING
    val viewedBitmap = remember(viewingRecord?.filePath) {
        viewingRecord?.filePath?.let { BitmapFactory.decodeFile(it) }
    }
    val img2ImgPreview = remember(img2ImgPath) {
        img2ImgPath?.let { BitmapFactory.decodeFile(it) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Import QNN ZIP & Engine Status Card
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
                                text = "Local Dream — توليد الصور على NPU",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.CyanPrimary,
                            )
                            Text(
                                text = "يدعم SD 1.5 وSDXL وAnima وZ-Image وFLUX.2 Klein مع صورة-إلى-صورة و9 مُجدولات حديثة",
                                style = MaterialTheme.typography.bodySmall,
                                color = MasaColors.TextSecondary,
                            )
                        }
                        if (snapshot.state != LocalDreamState.IDLE) {
                            OutlinedButton(onClick = { viewModel.stopLocalDreamBackend() }) {
                                Text("تفريغ", color = MasaColors.Error, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    Button(
                        onClick = { importZipLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                        enabled = uiState.localDreamImportStatus == null,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MasaColors.CyanPrimary,
                            contentColor = MasaColors.OnPrimary,
                        ),
                    ) {
                        Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("إضافة نموذج صور QNN / DiT بصيغة (.zip)", fontWeight = FontWeight.Bold)
                    }

                    uiState.localDreamImportStatus?.let { status ->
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

        // Imported Image Models Selector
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
                        text = "نماذج الصور المستوردة (${models.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.GoldSecondary,
                    )

                    if (models.isEmpty()) {
                        Text(
                            text = "لا توجد نماذج صور بعد. استورد ملف .zip مخصص لـLocal Dream أو حوّل ملف .safetensors من تبويب NPU Forge.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.TextSecondary,
                        )
                    } else {
                        models.forEachIndexed { idx, model ->
                            if (idx > 0) HorizontalDivider(color = MasaColors.Border)
                            val isSelected = selectedModel?.id == model.id
                            ImageModelRow(
                                model = model,
                                selected = isSelected,
                                onSelect = { selectedModelId = model.id },
                                onDelete = { viewModel.deleteLocalDreamModel(model) },
                            )
                        }
                    }
                }
            }
        }

        // Generation Controls Card
        if (selectedModel != null) {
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
                        Text(
                            text = "إعدادات التوليد (${selectedModel.name})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.CyanPrimary,
                        )

                        OutlinedTextField(
                            value = prompt,
                            onValueChange = { prompt = it },
                            label = { Text("الوصف (Prompt)") },
                            placeholder = { Text("a cinematic futuristic desert city at night, glowing neon, ultra detailed") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2,
                            maxLines = 5,
                        )

                        OutlinedTextField(
                            value = negativePrompt,
                            onValueChange = { negativePrompt = it },
                            label = { Text("الوصف السلبي (Negative Prompt)") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 3,
                        )

                        // Image-to-Image (صورة إلى صورة) Section
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MasaColors.Background,
                            border = BorderStroke(
                                1.dp,
                                if (img2ImgPath != null) MasaColors.GoldSecondary.copy(alpha = 0.65f) else MasaColors.Border,
                            ),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (img2ImgPath != null) "صورة إلى صورة (Img2Img مفعّل ✓)" else "صورة إلى صورة (Img2Img — اختياري)",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (img2ImgPath != null) MasaColors.GoldSecondary else MasaColors.TextPrimary,
                                    )
                                    if (img2ImgPath != null) {
                                        IconButton(
                                            onClick = { img2ImgPath = null },
                                            modifier = Modifier.size(26.dp),
                                        ) {
                                            Icon(Icons.Outlined.Close, contentDescription = "إزالة الصورة", tint = MasaColors.Error, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (img2ImgPreview != null) {
                                        Image(
                                            bitmap = img2ImgPreview.asImageBitmap(),
                                            contentDescription = "صورة مرجعية",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(62.dp)
                                                .clip(RoundedCornerShape(10.dp)),
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        OutlinedButton(
                                            onClick = { pickSourceImageLauncher.launch("image/*") },
                                            modifier = Modifier.fillMaxWidth(),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                        ) {
                                            Icon(Icons.Outlined.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(5.dp))
                                            Text(
                                                if (img2ImgPath == null) "اختيار صورة من المعرض" else "تغيير الصورة المرجعية",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        }
                                        val latestPath = (viewingRecord ?: snapshot.latestRecord)?.filePath
                                        if (latestPath != null && latestPath != img2ImgPath) {
                                            OutlinedButton(
                                                onClick = {
                                                    img2ImgPath = latestPath
                                                    viewModel.showBanner("تم تعيين آخر صورة مولّدة كمرجع لـ Img2Img.")
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                            ) {
                                                Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(5.dp))
                                                Text("استخدام آخر صورة مولّدة", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }

                                if (img2ImgPath != null) {
                                    Text(
                                        text = "قوة التعديل (Denoise Strength): ${String.format("%.2f", denoiseStrength)} — ${
                                            when {
                                                denoiseStrength < 0.4f -> "تعديل خفيف جداً (يحافظ على الأصل)"
                                                denoiseStrength < 0.7f -> "تعديل متوازن (موصى به)"
                                                else -> "إعادة تخيّل قوية"
                                            }
                                        }",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MasaColors.GoldSecondary,
                                    )
                                    Slider(
                                        value = denoiseStrength,
                                        onValueChange = { denoiseStrength = it },
                                        valueRange = 0.15f..0.95f,
                                    )
                                }
                            }
                        }

                        // Rich Resolutions & Aspect Ratios Picker
                        Text(
                            text = "الأبعاد ونسبة العرض (${selectedResolution})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MasaColors.GoldSecondary,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            selectedModel.availableResolutions.forEach { res ->
                                FilterChip(
                                    selected = selectedResolution.width == res.width && selectedResolution.height == res.height,
                                    onClick = { selectedResolution = res },
                                    label = { Text(res.toString(), style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }

                        Text("الخطوات (Steps): $steps", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                        Slider(value = steps.toFloat(), onValueChange = { steps = it.toInt() }, valueRange = 2f..50f)

                        Text("CFG Scale: ${String.format("%.1f", cfg)}", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextPrimary)
                        Slider(value = cfg, onValueChange = { cfg = it }, valueRange = 1f..15f)

                        // Full 9 Modern Schedulers Selector
                        Text(
                            text = "المُجدول (Scheduler): ${LocalDreamSchedulers.labelFor(scheduler)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MasaColors.GoldSecondary,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            LocalDreamSchedulers.ALL.forEach { opt ->
                                FilterChip(
                                    selected = scheduler == opt.id,
                                    onClick = { scheduler = opt.id },
                                    label = { Text(opt.label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = seedText,
                            onValueChange = { seedText = it.filter { ch -> ch.isDigit() }.take(12) },
                            label = { Text("Seed (اختياري — اتركه فارغاً لعشوائي)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("معاينة حية أثناء الخطوات", style = MaterialTheme.typography.bodySmall, color = MasaColors.TextPrimary)
                            Switch(checked = showPreview, onCheckedChange = { showPreview = it })
                        }

                        if (selectedModel.defaultWidth >= 1024 || selectedModel.backend.isDit) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("وضع توفير الذاكرة (Low-RAM)", style = MaterialTheme.typography.bodySmall, color = MasaColors.TextPrimary)
                                Switch(checked = lowRam, onCheckedChange = { lowRam = it })
                            }
                        }

                        if (isBusy) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = if (snapshot.state == LocalDreamState.STARTING) {
                                        "جاري تحميل نموذج الصور على ${selectedModel.backend.labelAr}..."
                                    } else {
                                        "الخطوة ${snapshot.progressStep} / ${snapshot.progressTotalSteps}"
                                    },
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
                                    onClick = { viewModel.abortLocalDreamGeneration() },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(containerColor = MasaColors.Error),
                                ) {
                                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("إيقاف التوليد", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        } else {
                            Button(
                                onClick = {
                                    if (prompt.isBlank()) {
                                        viewModel.showBanner("اكتب وصف الصورة أولاً.", isError = true)
                                    } else {
                                        viewModel.generateLocalDreamImage(
                                            model = selectedModel,
                                            params = ImageGenParams(
                                                prompt = prompt.trim(),
                                                negativePrompt = negativePrompt.trim(),
                                                steps = steps,
                                                cfg = cfg,
                                                width = selectedResolution.width,
                                                height = selectedResolution.height,
                                                aspectRatio = selectedResolution.effectiveAspectRatio,
                                                seed = seedText.toLongOrNull(),
                                                scheduler = scheduler,
                                                showPreview = showPreview,
                                                lowRam = lowRam,
                                                inputImagePath = img2ImgPath,
                                                denoiseStrength = denoiseStrength,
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
                                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    if (img2ImgPath != null) "توليد صورة من صورة (Img2Img)" else "توليد الصورة محلياً",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Live Preview / Latest Result Image Card
        val displayBitmap = snapshot.previewBitmap ?: viewedBitmap ?: snapshot.latestBitmap
        val displayRecord = viewingRecord ?: snapshot.latestRecord

        if (displayBitmap != null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
                    border = BorderStroke(1.dp, MasaColors.CyanPrimary.copy(alpha = 0.5f)),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Image(
                            bitmap = displayBitmap.asImageBitmap(),
                            contentDescription = "الصورة المولّدة",
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(displayBitmap.width.toFloat() / displayBitmap.height.coerceAtLeast(1).toFloat())
                                .clip(RoundedCornerShape(12.dp)),
                            contentScale = ContentScale.Fit,
                        )
                        if (displayRecord != null && snapshot.previewBitmap == null) {
                            Text(
                                text = "${displayRecord.width}×${displayRecord.height} • ${LocalDreamSchedulers.labelFor(displayRecord.scheduler)} • Seed: ${displayRecord.seed} • ${String.format("%.1fs", displayRecord.durationMs / 1000.0)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.TextSecondary,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { viewModel.saveGeneratedImageToGallery(displayRecord) },
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MasaColors.GoldSecondary,
                                        contentColor = MasaColors.OnSecondary,
                                    ),
                                ) {
                                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("حفظ في المعرض", fontWeight = FontWeight.Bold)
                                }
                                OutlinedButton(
                                    onClick = {
                                        viewModel.deleteGeneratedImage(displayRecord)
                                        if (viewingRecord?.id == displayRecord.id) viewingRecord = null
                                    },
                                ) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MasaColors.Error, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Generated Gallery Strip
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
                            text = "المعرض المحلي (${gallery.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.GoldSecondary,
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(gallery, key = { it.id }) { rec ->
                                val thumb = remember(rec.filePath) { BitmapFactory.decodeFile(rec.filePath) }
                                Box(
                                    modifier = Modifier
                                        .size(86.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MasaColors.Background)
                                        .clickable { viewingRecord = rec },
                                ) {
                                    if (thumb != null) {
                                        Image(
                                            bitmap = thumb.asImageBitmap(),
                                            contentDescription = rec.prompt,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageModelRow(
    model: ImageModelEntry,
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
                    text = "${model.backend.labelAr} • ${NativeEngineProbe.formatSize(model.totalSizeBytes)}" +
                        if (model.useVPred) " • V-Pred" else "",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (model.backend.isNpu) MasaColors.Success else MasaColors.TextSecondary,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = "حذف", tint = MasaColors.Error, modifier = Modifier.size(18.dp))
            }
        }
    }
}
