package com.masaai.app.ui.opencode

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.opencode.OpenCodeApiKeys
import com.masaai.app.opencode.OpenCodeState
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors

@OptIn(ExperimentalLayoutApi::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OpenCodeScreen(
    viewModel: MasaViewModel,
) {
    val openCodeSnap by viewModel.openCodeEngine.snapshot.collectAsState()
    val engineSnap by viewModel.engine.snapshot.collectAsState()
    val hasBinary = remember { viewModel.openCodeEngine.isBinaryAvailable() }

    var showNewWorkspaceDialog by remember { mutableStateOf(false) }
    var showApiKeysDialog by remember { mutableStateOf(false) }
    var showLogsOverlay by remember { mutableStateOf(false) }
    var webReloadTick by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Compact control bar when running, or header bar always visible
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MasaColors.Surface,
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Code,
                        contentDescription = null,
                        tint = MasaColors.CyanPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "OpenCode — ${openCodeSnap.activeWorkspaceName}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = when (openCodeSnap.state) {
                                OpenCodeState.RUNNING -> "يعمل على 127.0.0.1:${openCodeSnap.port}" +
                                    (openCodeSnap.linkedLocalModel?.let { " • $it" } ?: "")
                                OpenCodeState.STARTING -> "جاري تشغيل الخادم المحلي..."
                                OpenCodeState.ERROR -> openCodeSnap.errorMessage ?: "حدث خطأ"
                                OpenCodeState.STOPPED -> if (engineSnap.state == EngineRuntimeState.READY) {
                                    "جاهز للربط التلقائي مع ${engineSnap.activeModel?.name}"
                                } else {
                                    "يدعم النماذج المحلية أوفلاين + مفاتيح API الخارجية"
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = when (openCodeSnap.state) {
                                OpenCodeState.RUNNING -> MasaColors.Success
                                OpenCodeState.ERROR -> MasaColors.Error
                                else -> MasaColors.TextSecondary
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { showApiKeysDialog = true }) {
                        Icon(Icons.Outlined.Key, contentDescription = "مفاتيح API", tint = MasaColors.GoldSecondary, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { showLogsOverlay = !showLogsOverlay }) {
                        Icon(
                            Icons.Outlined.Terminal,
                            contentDescription = "سجل OpenCode",
                            tint = if (showLogsOverlay) MasaColors.CyanPrimary else MasaColors.TextSecondary,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                    if (openCodeSnap.state == OpenCodeState.RUNNING) {
                        IconButton(onClick = { webReloadTick++ }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "تحديث", tint = MasaColors.CyanPrimary, modifier = Modifier.size(19.dp))
                        }
                        IconButton(onClick = { viewModel.stopOpenCode() }) {
                            Icon(Icons.Outlined.Stop, contentDescription = "إيقاف", tint = MasaColors.Error, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        if (showLogsOverlay) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MasaColors.Background,
                    border = BorderStroke(1.dp, MasaColors.Border),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp),
                    ) {
                        Text(
                            text = if (openCodeSnap.recentLogs.isEmpty()) {
                                "(لا توجد سجلات من OpenCode بعد)"
                            } else {
                                openCodeSnap.recentLogs.takeLast(40).joinToString("\n")
                            },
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

        // Main body: Embedded live OpenCode WebView when RUNNING, or sleek Setup/Launch view when STOPPED/STARTING/ERROR
        if (openCodeSnap.state == OpenCodeState.RUNNING && !openCodeSnap.serverUrl.isNullOrBlank()) {
            val url = openCodeSnap.serverUrl!!
            val port = openCodeSnap.port
            val sessionToken = openCodeSnap.sessionToken
            val serverPassword = openCodeSnap.serverPassword.orEmpty()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            isFocusable = true
                            isFocusableInTouchMode = true
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.databaseEnabled = true
                            settings.allowFileAccess = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = false
                            syncOpenCodeCookies(this, port, sessionToken)
                            webViewClient = object : WebViewClient() {
                                override fun onReceivedHttpAuthRequest(
                                    view: WebView?,
                                    handler: android.webkit.HttpAuthHandler?,
                                    host: String?,
                                    realm: String?,
                                ) {
                                    if (host == "127.0.0.1" || host == "localhost") {
                                        handler?.proceed("opencode", serverPassword)
                                    } else {
                                        super.onReceivedHttpAuthRequest(view, handler, host, realm)
                                    }
                                }
                            }
                            webChromeClient = WebChromeClient()
                            loadUrl(url)
                        }
                    },
                    update = { webView ->
                        val tag = "${url}_${sessionToken}_$webReloadTick"
                        if (webView.tag != tag) {
                            webView.tag = tag
                            syncOpenCodeCookies(webView, port, sessionToken)
                            webView.loadUrl(url)
                        }
                    },
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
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
                            text = "وكيل البرمجة OpenCode (مدمج أصلياً على Android)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.CyanPrimary,
                        )
                        Text(
                            text = "يعمل محلياً عبر نسخة Android Bionic ARM64 بدون Termux أو Root. يقرأ ملفات مشروعك ويعدّلها وينفّذ مهام Build/Plan باستخدام نموذجك المحلي أوفلاين (عبر سيرفر Masa Ai) أو مفاتيح API الخارجية.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.TextSecondary,
                        )
                        Text(
                            text = "حالة الثنائي المدمج: ${if (hasBinary) "جاهز ومدمج (libmasa_opencode.so) ✓" else "يُدمج تلقائياً في بناء GitHub Actions"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (hasBinary) MasaColors.Success else MasaColors.Warning,
                        )
                        if (engineSnap.state == EngineRuntimeState.READY && engineSnap.activeModel != null) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MasaColors.Success.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, MasaColors.Success.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "سيتم ربط OpenCode تلقائياً بالنموذج المحلي المحمّل: ${engineSnap.activeModel?.name} (أوفلاين ✓)",
                                    modifier = Modifier.padding(10.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MasaColors.Success,
                                )
                            }
                        }
                    }
                }

                // Project workspace selector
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
                                text = "مساحة العمل (المشروع)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.GoldSecondary,
                            )
                            OutlinedButton(onClick = { showNewWorkspaceDialog = true }) {
                                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("مشروع جديد", style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            openCodeSnap.availableWorkspaces.forEach { ws ->
                                FilterChip(
                                    selected = openCodeSnap.activeWorkspaceName == ws,
                                    onClick = { viewModel.openCodeEngine.selectWorkspace(ws) },
                                    label = { Text(ws, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }

                        Text(
                            text = "المسار: ${openCodeSnap.activeWorkspacePath}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MasaColors.TextSecondary,
                        )

                        Button(
                            onClick = { viewModel.startOpenCode() },
                            enabled = openCodeSnap.state != OpenCodeState.STARTING && hasBinary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MasaColors.CyanPrimary,
                                contentColor = MasaColors.OnPrimary,
                            ),
                        ) {
                            if (openCodeSnap.state == OpenCodeState.STARTING) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MasaColors.OnPrimary,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text("جاري تشغيل OpenCode...", fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("تشغيل OpenCode وفتح واجهة البرمجة", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showNewWorkspaceDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewWorkspaceDialog = false },
            containerColor = MasaColors.Surface,
            title = { Text("إنشاء مشروع جديد", color = MasaColors.CyanPrimary) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم المجلد") },
                    placeholder = { Text("مثال: my-web-app") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.openCodeEngine.createWorkspace(name)
                        showNewWorkspaceDialog = false
                    },
                ) { Text("إنشاء") }
            },
            dismissButton = {
                TextButton(onClick = { showNewWorkspaceDialog = false }) { Text("إلغاء") }
            },
        )
    }

    if (showApiKeysDialog) {
        val current = remember { viewModel.openCodeEngine.loadApiKeys() }
        var openAi by remember { mutableStateOf(current.openAiKey) }
        var anthropic by remember { mutableStateOf(current.anthropicKey) }
        var gemini by remember { mutableStateOf(current.geminiKey) }
        var openRouter by remember { mutableStateOf(current.openRouterKey) }

        AlertDialog(
            onDismissRequest = { showApiKeysDialog = false },
            containerColor = MasaColors.Surface,
            title = { Text("مفاتيح API الخارجية (اختيارية)", color = MasaColors.GoldSecondary) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "اتركها فارغة إذا كنت تستخدم نموذج Masa Ai المحلي أوفلاين، أو أضف مفاتيحك لاستخدام النماذج السحابية داخل OpenCode.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MasaColors.TextSecondary,
                    )
                    OutlinedTextField(
                        value = openAi,
                        onValueChange = { openAi = it },
                        label = { Text("OPENAI_API_KEY") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = anthropic,
                        onValueChange = { anthropic = it },
                        label = { Text("ANTHROPIC_API_KEY") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = gemini,
                        onValueChange = { gemini = it },
                        label = { Text("GEMINI_API_KEY") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = openRouter,
                        onValueChange = { openRouter = it },
                        label = { Text("OPENROUTER_API_KEY") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.openCodeEngine.saveApiKeys(
                            OpenCodeApiKeys(openAi, anthropic, gemini, openRouter),
                        )
                        showApiKeysDialog = false
                        viewModel.showBanner("تم حفظ مفاتيح OpenCode (أعد تشغيل OpenCode لتطبيقها).")
                    },
                ) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { showApiKeysDialog = false }) { Text("إلغاء") }
            },
        )
    }
}

private fun syncOpenCodeCookies(webView: WebView, port: Int, sessionToken: String?) {
    runCatching {
        val cm = android.webkit.CookieManager.getInstance()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(webView, true)
        val origins = listOf("http://127.0.0.1:$port", "http://localhost:$port")
        val expiredAttrs = "=; Path=/; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT"
        for (origin in origins) {
            cm.setCookie(origin, "opencode_session$expiredAttrs")
            cm.setCookie(origin, "opencode_session_$port$expiredAttrs")
            cm.getCookie(origin)?.split(";")?.forEach { part ->
                val name = part.substringBefore('=').trim()
                if (name == "opencode_session" || name.startsWith("opencode_session_")) {
                    cm.setCookie(origin, "$name$expiredAttrs")
                }
            }
            if (!sessionToken.isNullOrBlank()) {
                cm.setCookie(origin, "opencode_session_$port=$sessionToken; Path=/; Max-Age=2592000; HttpOnly; SameSite=Lax")
                cm.setCookie(origin, "opencode_session=$sessionToken; Path=/; Max-Age=2592000; HttpOnly; SameSite=Lax")
            }
        }
        cm.flush()
    }
}
