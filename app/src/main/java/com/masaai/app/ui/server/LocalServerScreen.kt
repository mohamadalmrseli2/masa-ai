package com.masaai.app.ui.server

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.engine.EngineSnapshot
import com.masaai.app.server.LocalServerStatus
import com.masaai.app.ui.MasaUiState
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors

@Composable
fun LocalServerScreen(
    uiState: MasaUiState,
    serverStatus: LocalServerStatus,
    engineSnapshot: EngineSnapshot,
    viewModel: MasaViewModel,
) {
    val clipboard = LocalClipboardManager.current
    var portInput by remember(uiState.appSettings.localServerPort) {
        mutableStateOf(uiState.appSettings.localServerPort.toString())
    }
    var revealKey by remember { mutableStateOf(false) }

    val apiKey = uiState.appSettings.localServerApiKey
    val portNum = portInput.toIntOrNull()?.coerceIn(1024, 65535) ?: 8080
    val endpointUrl = "http://127.0.0.1:$portNum/v1"
    val curlExample = """
        curl $endpointUrl/chat/completions \
          -H "Content-Type: application/json" \
          -H "Authorization: Bearer $apiKey" \
          -d '{"model":"local","messages":[{"role":"user","content":"مرحباً"}]}'
    """.trimIndent()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Control card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MasaColors.Surface),
            border = BorderStroke(
                1.dp,
                if (serverStatus.running) MasaColors.Success else MasaColors.Border,
            ),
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
                            text = "السيرفر المحلي (OpenAI API)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MasaColors.CyanPrimary,
                        )
                        Text(
                            text = if (serverStatus.running) {
                                "يعمل على 127.0.0.1:${serverStatus.port} • الطلبات: ${serverStatus.totalRequests}"
                            } else {
                                "متوقف • يعمل محلياً على الجهاز فقط (127.0.0.1)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (serverStatus.running) MasaColors.Success else MasaColors.TextSecondary,
                        )
                    }
                    Switch(
                        checked = serverStatus.running,
                        onCheckedChange = { enable -> viewModel.toggleLocalServer(enable, portNum) },
                    )
                }

                if (engineSnapshot.state != EngineRuntimeState.READY) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MasaColors.Warning.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "ملاحظة: حمّل نموذجاً من تبويب (النماذج) لتتمكن طلبات /v1/chat/completions من الحصول على ردود.",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MasaColors.Warning,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                        label = { Text("المنفذ (Port)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { viewModel.toggleLocalServer(!serverStatus.running, portNum) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (serverStatus.running) MasaColors.Error else MasaColors.CyanPrimary,
                            contentColor = if (serverStatus.running) Color.White else MasaColors.OnPrimary,
                        ),
                    ) {
                        Text(if (serverStatus.running) "إيقاف" else "تشغيل", fontWeight = FontWeight.Bold)
                    }
                }

                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MasaColors.Background,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = endpointUrl,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MasaColors.CyanPrimary,
                            )
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(endpointUrl))
                                    viewModel.showBanner("تم نسخ عنوان السيرفر المحلي.")
                                },
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = "نسخ العنوان", tint = MasaColors.TextSecondary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        // Local API Key Card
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
                    text = "المفتاح المحلي (API Key)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MasaColors.GoldSecondary,
                )
                Text(
                    text = "يتولد عشوائياً على الجهاز ويحمي جميع نقاط /v1/* عبر Authorization: Bearer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MasaColors.TextSecondary,
                )

                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MasaColors.Background,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val shownKey = if (revealKey) apiKey else {
                                apiKey.take(10) + "••••••••••••••••" + apiKey.takeLast(4)
                            }
                            Text(
                                text = shownKey,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                color = MasaColors.TextPrimary,
                            )
                            IconButton(onClick = { revealKey = !revealKey }) {
                                Icon(
                                    imageVector = if (revealKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                    contentDescription = "إظهار/إخفاء",
                                    tint = MasaColors.TextSecondary,
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(apiKey))
                            viewModel.showBanner("تم نسخ المفتاح المحلي.")
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("نسخ المفتاح")
                    }
                    OutlinedButton(
                        onClick = { viewModel.regenerateLocalApiKey() },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("تجديد المفتاح")
                    }
                }
            }
        }

        // Quick cURL Test Card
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
                        text = "مثال اختبار سريع (OpenAI Compatible)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.CyanPrimary,
                    )
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(curlExample))
                            viewModel.showBanner("تم نسخ أمر curl.")
                        },
                    ) {
                        Text("نسخ")
                    }
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MasaColors.Background,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = curlExample,
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                            ),
                            color = MasaColors.TextSecondary,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "النقاط المدعومة: GET /health • GET /v1/models • POST /v1/chat/completions (Streaming) • POST /v1/completions",
                    style = MaterialTheme.typography.labelSmall,
                    color = MasaColors.TextSecondary,
                )
            }
        }
    }
}
