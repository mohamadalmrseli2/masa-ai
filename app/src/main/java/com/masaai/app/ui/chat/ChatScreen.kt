package com.masaai.app.ui.chat

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.masaai.app.data.ChatMessage
import com.masaai.app.data.MessageRole
import com.masaai.app.data.MessageStatus
import com.masaai.app.engine.EngineRuntimeState
import com.masaai.app.engine.EngineSnapshot
import com.masaai.app.ui.MasaUiState
import com.masaai.app.ui.MasaViewModel
import com.masaai.app.ui.theme.MasaColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    uiState: MasaUiState,
    engineSnapshot: EngineSnapshot,
    viewModel: MasaViewModel,
    onNavigateToModels: () -> Unit,
) {
    var inputText by remember { mutableStateOf("") }
    var showHistorySheet by remember { mutableStateOf(false) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var exportAsJsonPending by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val clipboard = LocalClipboardManager.current

    val attachFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.addAttachment(uri)
    }

    val exportDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) viewModel.exportActiveConversation(uri, asJson = exportAsJsonPending)
    }

    LaunchedEffect(uiState.messages.size, uiState.messages.lastOrNull()?.content?.length) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val activeModel = engineSnapshot.activeModel
    val contextLimit = activeModel?.settings?.contextSize ?: 4096
    val contextFraction = (uiState.estimatedContextUsedTokens.toFloat() / contextLimit.coerceAtLeast(512).toFloat()).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        // Chat top bar: History, Title, New Chat, Context Summary, Export
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MasaColors.Surface,
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { showHistorySheet = true }) {
                            Icon(Icons.Outlined.History, contentDescription = "سجل المحادثات", tint = MasaColors.CyanPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = uiState.activeConversation?.title ?: "محادثة جديدة",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = if (engineSnapshot.state == EngineRuntimeState.READY && activeModel != null) {
                                    "${activeModel.name} • ${engineSnapshot.activeBackend.labelAr}"
                                } else {
                                    "لا يوجد نموذج محمّل — اضغط لاختيار نموذج"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (engineSnapshot.state == EngineRuntimeState.READY) MasaColors.Success else MasaColors.Warning,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable {
                                    if (engineSnapshot.state != EngineRuntimeState.READY) onNavigateToModels()
                                },
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { viewModel.summarizeActiveConversationNow() },
                            enabled = !uiState.isGenerating && !uiState.isSummarizing && uiState.messages.size >= 2,
                        ) {
                            Icon(Icons.Outlined.Compress, contentDescription = "تلخيص السياق", tint = MasaColors.GoldSecondary)
                        }
                        IconButton(onClick = { viewModel.createNewConversation() }) {
                            Icon(Icons.Outlined.AddComment, contentDescription = "محادثة جديدة", tint = MasaColors.CyanPrimary)
                        }
                    }
                }

                // Compact context usage indicator
                if (uiState.estimatedContextUsedTokens > 0) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LinearProgressIndicator(
                            progress = { contextFraction },
                            modifier = Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(RoundedCornerShape(4.dp)),
                            color = if (contextFraction > 0.78f) MasaColors.Warning else MasaColors.CyanPrimary,
                            trackColor = MasaColors.Background,
                        )
                        Text(
                            text = "${uiState.estimatedContextUsedTokens} / $contextLimit",
                            style = MaterialTheme.typography.labelSmall,
                            color = MasaColors.TextSecondary,
                        )
                    }
                }
            }
        }

        // Messages list
        if (uiState.messages.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = MasaColors.CyanPrimary,
                        modifier = Modifier.size(44.dp),
                    )
                    Text(
                        text = "مرحباً بك في Masa Ai",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.TextPrimary,
                    )
                    Text(
                        text = if (activeModel != null && engineSnapshot.state == EngineRuntimeState.READY) {
                            "النموذج ${activeModel.name} جاهز للعمل محلياً بلا إنترنت."
                        } else {
                            "ابدأ باستيراد وتحميل نموذج GGUF من تبويب النماذج."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MasaColors.TextSecondary,
                    )
                    if (engineSnapshot.state != EngineRuntimeState.READY) {
                        OutlinedButton(onClick = onNavigateToModels) {
                            Text("فتح إدارة النماذج", color = MasaColors.CyanPrimary)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!uiState.activeConversation?.summaryContext.isNullOrBlank()) {
                    item(key = "summary_banner") {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MasaColors.SurfaceVariant,
                            border = BorderStroke(1.dp, MasaColors.GoldSecondary.copy(alpha = 0.35f)),
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "ملخص السياق المضغوط",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MasaColors.GoldSecondary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = uiState.activeConversation?.summaryContext.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MasaColors.TextSecondary,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                items(uiState.messages, key = { it.id }) { msg ->
                    val isLastAssistant = msg.role == MessageRole.ASSISTANT &&
                        msg.id == uiState.messages.lastOrNull { it.role == MessageRole.ASSISTANT }?.id
                    MessageBubble(
                        message = msg,
                        isLastAssistant = isLastAssistant,
                        isGenerating = uiState.isGenerating,
                        onCopy = {
                            clipboard.setText(AnnotatedString(msg.content))
                            viewModel.showBanner("تم نسخ الرسالة.")
                        },
                        onCodeCopied = { viewModel.showBanner("تم نسخ الكود.") },
                        onEditUser = { editingMessage = msg },
                        onRegenerate = { viewModel.regenerateLastResponse() },
                        onResume = { viewModel.resumeMessage(msg.id) },
                    )
                }
            }
        }

        // Pending attachments bar
        if (uiState.pendingAttachments.isNotEmpty()) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MasaColors.Surface)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(uiState.pendingAttachments, key = { it.id }) { att ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MasaColors.SurfaceVariant,
                        border = BorderStroke(1.dp, MasaColors.Border),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = if (att.isImage) Icons.Outlined.Image else Icons.Outlined.AttachFile,
                                contentDescription = null,
                                tint = MasaColors.CyanPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = att.name.take(22),
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.TextPrimary,
                            )
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "إزالة",
                                tint = MasaColors.TextSecondary,
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { viewModel.removePendingAttachment(att.id) },
                            )
                        }
                    }
                }
            }
        }

        // Composer input bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MasaColors.Surface,
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(
                    onClick = { attachFileLauncher.launch(arrayOf("*/*")) },
                    enabled = !uiState.isGenerating,
                ) {
                    Icon(Icons.Outlined.AttachFile, contentDescription = "إرفاق ملف أو صورة", tint = MasaColors.TextSecondary)
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("اكتب رسالتك هنا...", color = MasaColors.TextSecondary) },
                    maxLines = 5,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MasaColors.CyanPrimary,
                        unfocusedBorderColor = MasaColors.Border,
                        focusedContainerColor = MasaColors.Background,
                        unfocusedContainerColor = MasaColors.Background,
                        focusedTextColor = MasaColors.TextPrimary,
                        unfocusedTextColor = MasaColors.TextPrimary,
                    ),
                )

                if (uiState.isGenerating) {
                    IconButton(
                        onClick = { viewModel.stopGeneration() },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MasaColors.Error),
                    ) {
                        Icon(Icons.Outlined.Stop, contentDescription = "إيقاف", tint = Color.White)
                    }
                } else {
                    IconButton(
                        onClick = {
                            val toSend = inputText
                            inputText = ""
                            viewModel.sendMessage(toSend)
                        },
                        enabled = inputText.isNotBlank() || uiState.pendingAttachments.isNotEmpty(),
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (inputText.isNotBlank() || uiState.pendingAttachments.isNotEmpty()) {
                                    MasaColors.CyanPrimary
                                } else {
                                    MasaColors.SurfaceVariant
                                },
                            ),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.Send,
                            contentDescription = "إرسال",
                            tint = Color(0xFF041724),
                        )
                    }
                }
            }
        }
    }

    // Conversation History & Search & Export Bottom Sheet
    if (showHistorySheet) {
        ModalBottomSheet(
            onDismissRequest = { showHistorySheet = false },
            containerColor = MasaColors.Surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "سجل المحادثات (${uiState.conversations.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MasaColors.CyanPrimary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                exportAsJsonPending = false
                                showHistorySheet = false
                                exportDocLauncher.launch("masa-chat.md")
                            },
                        ) {
                            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("تصدير MD")
                        }
                        TextButton(
                            onClick = {
                                exportAsJsonPending = true
                                showHistorySheet = false
                                exportDocLauncher.launch("masa-chat.json")
                            },
                        ) {
                            Text("JSON")
                        }
                    }
                }

                OutlinedTextField(
                    value = uiState.conversationSearchQuery,
                    onValueChange = { viewModel.searchConversations(it) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = MasaColors.TextSecondary) },
                    placeholder = { Text("ابحث في العناوين والرسائل...") },
                    shape = RoundedCornerShape(12.dp),
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(uiState.conversations, key = { it.id }) { conv ->
                        val selected = conv.id == uiState.activeConversation?.id
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.selectConversation(conv)
                                    showHistorySheet = false
                                },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) MasaColors.SurfaceVariant else MasaColors.Background,
                            border = BorderStroke(
                                1.dp,
                                if (selected) MasaColors.CyanPrimary else MasaColors.Border,
                            ),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = conv.title,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = MasaColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(onClick = { viewModel.deleteConversation(conv) }) {
                                    Icon(
                                        Icons.Outlined.DeleteOutline,
                                        contentDescription = "حذف المحادثة",
                                        tint = MasaColors.Error,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Edit user message dialog
    editingMessage?.let { target ->
        var editedText by remember(target.id) { mutableStateOf(target.content) }
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            containerColor = MasaColors.Surface,
            title = { Text("تعديل الرسالة وإعادة الإرسال", color = MasaColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = editedText,
                    onValueChange = { editedText = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 6,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.editUserMessageAndResend(target.id, editedText)
                        editingMessage = null
                    },
                ) { Text("حفظ وإرسال") }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) { Text("إلغاء") }
            },
        )
    }
}

@Composable
private fun MessageBubble(
    message: ChatMessage,
    isLastAssistant: Boolean,
    isGenerating: Boolean,
    onCopy: () -> Unit,
    onCodeCopied: () -> Unit,
    onEditUser: () -> Unit,
    onRegenerate: () -> Unit,
    onResume: () -> Unit,
) {
    val isUser = message.role == MessageRole.USER
    val bgColor = if (isUser) Color(0xFF14314A) else MasaColors.Surface
    val borderColor = when {
        message.status == MessageStatus.INTERRUPTED -> MasaColors.Warning.copy(alpha = 0.7f)
        isUser -> MasaColors.CyanPrimary.copy(alpha = 0.4f)
        else -> MasaColors.Border
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            // Header row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isUser) "أنت" else (message.modelName ?: "Masa Ai"),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isUser) MasaColors.CyanPrimary else MasaColors.GoldSecondary,
                )
                if (!isUser && message.tokensPerSecond > 0.1) {
                    Text(
                        text = String.format("%.1f tok/s", message.tokensPerSecond),
                        style = MaterialTheme.typography.labelSmall,
                        color = MasaColors.TextSecondary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Attachments badges
            if (message.attachments.isNotEmpty()) {
                Row(
                    modifier = Modifier.padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    message.attachments.forEach { att ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MasaColors.Background,
                        ) {
                            Text(
                                text = (if (att.isImage) "صورة: " else "ملف: ") + att.name.take(20),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.CyanPrimary,
                            )
                        }
                    }
                }
            }

            // Thinking block
            if (!isUser && message.thinkingContent.isNotBlank()) {
                ThinkingCollapsibleCard(
                    thinkingText = message.thinkingContent,
                    isStreaming = message.status == MessageStatus.GENERATING && message.content.isBlank(),
                )
            }

            // Main content (Markdown for assistant, plain text for user)
            if (isUser) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MasaColors.TextPrimary,
                )
            } else {
                val displayText = when {
                    message.content.isNotEmpty() -> message.content + if (message.status == MessageStatus.GENERATING) " ▍" else ""
                    message.status == MessageStatus.GENERATING -> "جاري التوليد..."
                    else -> "(رد فارغ)"
                }
                MarkdownContent(markdown = displayText, onCodeCopied = onCodeCopied)
            }

            // Interrupted / Stopped Resume banner + prominent "أكمل" button!
            if (!isUser && (message.status == MessageStatus.INTERRUPTED || message.status == MessageStatus.STOPPED)) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MasaColors.Warning.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, MasaColors.Warning.copy(alpha = 0.5f)),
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
                                text = if (message.status == MessageStatus.INTERRUPTED) {
                                    "رد مقطوع — محفوظ حتى آخر حرف"
                                } else {
                                    "تم إيقاف الرد مؤقتاً"
                                },
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MasaColors.Warning,
                            )
                            if (!message.errorMessage.isNullOrBlank()) {
                                Text(
                                    text = message.errorMessage.take(90),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MasaColors.TextSecondary,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = onResume,
                            enabled = !isGenerating,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MasaColors.GoldSecondary,
                                contentColor = Color(0xFF1F1604),
                            ),
                        ) {
                            Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("أكمل", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Action bar
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = onCopy,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = MasaColors.TextSecondary)
                    Spacer(Modifier.width(4.dp))
                    Text("نسخ", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
                }
                if (isUser && !isGenerating) {
                    TextButton(
                        onClick = onEditUser,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(14.dp), tint = MasaColors.TextSecondary)
                        Spacer(Modifier.width(4.dp))
                        Text("تعديل", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
                    }
                }
                if (isLastAssistant && !isGenerating) {
                    TextButton(
                        onClick = onRegenerate,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(14.dp), tint = MasaColors.TextSecondary)
                        Spacer(Modifier.width(4.dp))
                        Text("إعادة توليد", style = MaterialTheme.typography.labelSmall, color = MasaColors.TextSecondary)
                    }
                }
            }
        }
    }
}
