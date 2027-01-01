package com.masaai.app.ui.chat

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.masaai.app.ui.theme.MasaColors

data class CodePreviewPayload(
    val title: String,
    val language: String,
    val htmlDocument: String,
    val rawCode: String,
)

fun isPreviewableCode(language: String, code: String): Boolean {
    val lang = language.trim().lowercase()
    if (lang in setOf("html", "htm", "svg", "css", "js", "javascript")) return true
    val trimmed = code.trimStart()
    return trimmed.startsWith("<!doctype", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<svg", ignoreCase = true) ||
        (lang == "xml" && trimmed.contains("<svg", ignoreCase = true))
}

fun buildPreviewPayload(
    language: String,
    code: String,
    siblingCodeBlocks: List<Pair<String, String>>,
): CodePreviewPayload {
    val lang = language.trim().lowercase()
    val siblingCss = siblingCodeBlocks
        .filter { it.first.equals("css", ignoreCase = true) }
        .joinToString("\n") { it.second }
    val siblingJs = siblingCodeBlocks
        .filter { it.first.equals("js", ignoreCase = true) || it.first.equals("javascript", ignoreCase = true) }
        .joinToString("\n") { it.second }
    val siblingHtml = siblingCodeBlocks
        .firstOrNull { it.first.equals("html", ignoreCase = true) || it.first.equals("htm", ignoreCase = true) }
        ?.second

    val html = when {
        lang == "svg" || code.trimStart().startsWith("<svg", ignoreCase = true) -> {
            """
            <!DOCTYPE html>
            <html dir="auto">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <style>
                body { margin: 0; min-height: 100vh; display: flex; align-items: center; justify-content: center; background: #0b1220; color: #f8fafc; padding: 16px; box-sizing: border-box; }
                svg { max-width: 100%; height: auto; }
              </style>
            </head>
            <body>$code</body>
            </html>
            """.trimIndent()
        }

        lang == "html" || lang == "htm" || code.contains("<html", true) || code.contains("<!doctype", true) -> {
            var doc = code
            if (!doc.contains("<html", true)) {
                doc = """
                <!DOCTYPE html>
                <html dir="auto">
                <head>
                  <meta charset="utf-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  ${if (siblingCss.isNotBlank()) "<style>$siblingCss</style>" else ""}
                </head>
                <body>
                  $doc
                  ${if (siblingJs.isNotBlank()) "<script>$siblingJs</script>" else ""}
                </body>
                </html>
                """.trimIndent()
            } else {
                if (siblingCss.isNotBlank() && !doc.contains(siblingCss.take(40))) {
                    doc = doc.replace("</head>", "<style>$siblingCss</style></head>", ignoreCase = true)
                }
                if (siblingJs.isNotBlank() && !doc.contains(siblingJs.take(40))) {
                    doc = doc.replace("</body>", "<script>$siblingJs</script></body>", ignoreCase = true)
                }
            }
            doc
        }

        lang == "css" && siblingHtml != null -> {
            buildPreviewPayload("html", siblingHtml, siblingCodeBlocks).htmlDocument
        }

        (lang == "js" || lang == "javascript") && siblingHtml != null -> {
            buildPreviewPayload("html", siblingHtml, siblingCodeBlocks).htmlDocument
        }

        lang == "js" || lang == "javascript" -> {
            """
            <!DOCTYPE html>
            <html dir="ltr">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <style>
                body { margin: 0; background: #090f1a; color: #e2e8f0; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; padding: 14px; }
                h3 { margin: 0 0 10px 0; color: #38d4ff; font-size: 14px; }
                #out { white-space: pre-wrap; background: #0f1b2d; border: 1px solid #223855; border-radius: 10px; padding: 12px; font-size: 13px; line-height: 1.5; min-height: 120px; }
                .err { color: #f87171; }
              </style>
            </head>
            <body>
              <h3>JavaScript Console Output</h3>
              <div id="out"></div>
              <script>
                (function() {
                  var out = document.getElementById('out');
                  function append(cls, args) {
                    var line = document.createElement('div');
                    if (cls) line.className = cls;
                    line.textContent = Array.prototype.slice.call(args).map(function(a) {
                      try { return typeof a === 'object' ? JSON.stringify(a, null, 2) : String(a); } catch (e) { return String(a); }
                    }).join(' ');
                    out.appendChild(line);
                  }
                  console.log = function() { append('', arguments); };
                  console.warn = function() { append('err', arguments); };
                  console.error = function() { append('err', arguments); };
                  window.onerror = function(msg) { append('err', ['Error:', msg]); };
                })();
                try {
                  $code
                } catch (e) {
                  console.error(e && e.stack ? e.stack : String(e));
                }
              </script>
            </body>
            </html>
            """.trimIndent()
        }

        else -> {
            """
            <!DOCTYPE html>
            <html dir="auto">
            <head>
              <meta charset="utf-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <style>$code</style>
            </head>
            <body style="font-family: sans-serif; padding: 20px;">
              <h1>CSS Live Preview</h1>
              <p>Sample paragraph styled with your CSS rules.</p>
              <button>Button</button>
              <div class="card box container">Card / Container</div>
            </body>
            </html>
            """.trimIndent()
        }
    }

    return CodePreviewPayload(
        title = "معاينة حية (${lang.ifBlank { "HTML" }.uppercase()})",
        language = lang.ifBlank { "html" },
        htmlDocument = html,
        rawCode = code,
    )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CodePreviewDialog(
    payload: CodePreviewPayload,
    onDismiss: () -> Unit,
    onSavedHtml: (String) -> Unit,
) {
    val context = LocalContext.current
    var reloadNonce by remember { mutableIntStateOf(0) }
    val consoleLogs = remember { mutableStateListOf<String>() }

    val saveHtmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/html"),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(payload.htmlDocument.toByteArray(Charsets.UTF_8))
                }
                onSavedHtml("تم حفظ ملف المعاينة بنجاح (.html).")
            }.onFailure { err ->
                onSavedHtml("تعذّر حفظ الملف: ${err.message}")
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 22.dp),
            shape = RoundedCornerShape(18.dp),
            color = MasaColors.Surface,
            border = BorderStroke(1.2.dp, MasaColors.dualAccentBrush()),
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MasaColors.SurfaceVariant)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = MasaColors.CyanPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = payload.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            consoleLogs.clear()
                            reloadNonce++
                        }) {
                            Icon(Icons.Outlined.Refresh, contentDescription = "إعادة تحميل", tint = MasaColors.CyanPrimary)
                        }
                        IconButton(onClick = { saveHtmlLauncher.launch("masa-preview.html") }) {
                            Icon(Icons.Outlined.Download, contentDescription = "حفظ كـ HTML", tint = MasaColors.GoldSecondary)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Outlined.Close, contentDescription = "إغلاق", tint = MasaColors.TextSecondary)
                        }
                    }
                }

                // Isolated offline WebView canvas with explicit MATCH_PARENT layout params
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
                                setBackgroundColor(android.graphics.Color.WHITE)
                                isVerticalScrollBarEnabled = true
                                isHorizontalScrollBarEnabled = true
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.builtInZoomControls = true
                                settings.displayZoomControls = false
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = false
                                settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
                                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                        val scheme = request?.url?.scheme?.lowercase()
                                        // Keep preview strictly sandboxed offline
                                        return scheme != "about" && scheme != "data" && scheme != "javascript"
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                                        if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                            if (consoleLogs.size > 12) consoleLogs.removeAt(0)
                                            consoleLogs.add("ERR [L${cm.lineNumber()}]: ${cm.message()}")
                                        }
                                        return true
                                    }
                                }
                                loadDataWithBaseURL("https://masa.local/", payload.htmlDocument, "text/html", "UTF-8", null)
                            }
                        },
                        update = { webView ->
                            val tag = "${payload.htmlDocument.hashCode()}_$reloadNonce"
                            if (webView.tag != tag) {
                                webView.tag = tag
                                webView.loadDataWithBaseURL("https://masa.local/", payload.htmlDocument, "text/html", "UTF-8", null)
                            }
                        },
                    )
                }

                // Optional console error strip
                if (consoleLogs.isNotEmpty()) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MasaColors.Error.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, MasaColors.Error.copy(alpha = 0.45f)),
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)) {
                            Text(
                                text = consoleLogs.takeLast(3).joinToString("\n"),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                ),
                                color = MasaColors.Error,
                            )
                        }
                    }
                }
            }
        }
    }
}
