package com.masaai.app.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.masaai.app.ui.theme.MasaColors

private sealed class MdBlock {
    data class TextBlock(val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String) : MdBlock()
}

@Composable
fun ThinkingCollapsibleCard(
    thinkingText: String,
    isStreaming: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MasaColors.Background.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MasaColors.GoldSecondary.copy(alpha = 0.35f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Psychology,
                        contentDescription = null,
                        tint = MasaColors.GoldSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (isStreaming) "جاري التفكير..." else "مسار التفكير (${thinkingText.length} حرف)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MasaColors.GoldSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = MasaColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (expanded) {
                SelectionContainer {
                    Text(
                        text = thinkingText.trim(),
                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                        color = MasaColors.TextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
fun MarkdownContent(
    markdown: String,
    onCodeCopied: () -> Unit = {},
    onPreviewCode: ((CodePreviewPayload) -> Unit)? = null,
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val siblingCodeBlocks = remember(blocks) {
        blocks.filterIsInstance<MdBlock.CodeBlock>().map { it.language to it.code }
    }
    val clipboard = LocalClipboardManager.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.CodeBlock -> {
                    val canPreview = onPreviewCode != null && isPreviewableCode(block.language, block.code)
                    CodeBlockCard(
                        language = block.language,
                        code = block.code,
                        canPreview = canPreview,
                        onPreview = if (canPreview) {
                            { onPreviewCode?.invoke(buildPreviewPayload(block.language, block.code, siblingCodeBlocks)) }
                        } else {
                            null
                        },
                        onCopy = {
                            clipboard.setText(AnnotatedString(block.code))
                            onCodeCopied()
                        },
                    )
                }
                is MdBlock.TextBlock -> {
                    if (block.text.isNotBlank()) {
                        SelectionContainer {
                            Text(
                                text = remember(block.text) { formatInlineMarkdown(block.text) },
                                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                color = MasaColors.TextPrimary,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeBlockCard(
    language: String,
    code: String,
    canPreview: Boolean,
    onPreview: (() -> Unit)?,
    onCopy: () -> Unit,
) {
    val highlighted = remember(code, language) { highlightCodeSyntax(code, language) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF050B14),
            border = BorderStroke(1.dp, MasaColors.Border),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0C1828))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = language.ifBlank { "code" }.lowercase(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = MasaColors.CyanPrimary,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (canPreview && onPreview != null) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = MasaColors.CyanPrimary.copy(alpha = 0.18f),
                                border = BorderStroke(1.dp, MasaColors.CyanPrimary.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onPreview),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Visibility,
                                        contentDescription = "معاينة الكود",
                                        tint = MasaColors.CyanPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Text(
                                        text = "معاينة حية",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MasaColors.CyanPrimary,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onCopy)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = "نسخ الكود",
                                tint = MasaColors.TextSecondary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "نسخ",
                                style = MaterialTheme.typography.labelSmall,
                                color = MasaColors.TextSecondary,
                            )
                        }
                    }
                }
                SelectionContainer {
                    Text(
                        text = highlighted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(10.dp),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        ),
                    )
                }
            }
        }
    }
}

private fun parseMarkdownBlocks(input: String): List<MdBlock> {
    val result = mutableListOf<MdBlock>()
    val lines = input.replace("\r\n", "\n").split("\n")
    val textBuf = StringBuilder()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()

    for (line in lines) {
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (!inCode) {
                if (textBuf.isNotEmpty()) {
                    result.add(MdBlock.TextBlock(textBuf.toString().trimEnd()))
                    textBuf.clear()
                }
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
                codeBuf.clear()
            } else {
                result.add(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
                codeBuf.clear()
                inCode = false
                codeLang = ""
            }
        } else if (inCode) {
            codeBuf.appendLine(line)
        } else {
            textBuf.appendLine(line)
        }
    }
    if (inCode && codeBuf.isNotEmpty()) {
        // Streaming open code block
        result.add(MdBlock.CodeBlock(codeLang, codeBuf.toString().trimEnd()))
    } else if (textBuf.isNotEmpty()) {
        result.add(MdBlock.TextBlock(textBuf.toString().trimEnd()))
    }
    return result
}

private fun formatInlineMarkdown(text: String): AnnotatedString = buildAnnotatedString {
    val lines = text.split("\n")
    lines.forEachIndexed { idx, rawLine ->
        val trimmed = rawLine.trimStart()
        when {
            trimmed.startsWith("### ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 15.sp, color = MasaColors.GoldSecondary)) {
                    appendInlineSpans(trimmed.removePrefix("### "))
                }
            }
            trimmed.startsWith("## ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, color = MasaColors.CyanPrimary)) {
                    appendInlineSpans(trimmed.removePrefix("## "))
                }
            }
            trimmed.startsWith("# ") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = 18.sp, color = MasaColors.CyanPrimary)) {
                    appendInlineSpans(trimmed.removePrefix("# "))
                }
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                append("• ")
                appendInlineSpans(trimmed.substring(2))
            }
            else -> appendInlineSpans(rawLine)
        }
        if (idx < lines.lastIndex) append("\n")
    }
}

private fun AnnotatedString.Builder.appendInlineSpans(line: String) {
    var i = 0
    val n = line.length
    while (i < n) {
        when {
            line.startsWith("**", i) -> {
                val end = line.indexOf("**", i + 2)
                if (end > i + 2) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MasaColors.TextPrimary)) {
                        append(line.substring(i + 2, end))
                    }
                    i = end + 2
                } else {
                    append(line[i]); i++
                }
            }
            line[i] == '`' -> {
                val end = line.indexOf('`', i + 1)
                if (end > i + 1) {
                    withStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = Color(0xFF1A2F48),
                            color = MasaColors.CyanPrimary,
                            fontSize = 13.sp,
                        ),
                    ) {
                        append(" ${line.substring(i + 1, end)} ")
                    }
                    i = end + 1
                } else {
                    append(line[i]); i++
                }
            }
            line[i] == '*' && (i + 1 < n && line[i + 1] != ' ') -> {
                val end = line.indexOf('*', i + 1)
                if (end > i + 1) {
                    withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                        append(line.substring(i + 1, end))
                    }
                    i = end + 1
                } else {
                    append(line[i]); i++
                }
            }
            else -> {
                append(line[i])
                i++
            }
        }
    }
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "data", "sealed", "enum", "return",
    "if", "else", "when", "for", "while", "try", "catch", "finally", "import", "package",
    "private", "public", "internal", "override", "suspend", "true", "false", "null",
    "function", "const", "let", "async", "await", "export", "default", "from", "new",
    "def", "class", "elif", "with", "as", "pass", "yield", "lambda", "None", "True", "False",
    "int", "void", "boolean", "String", "final", "static", "extends", "implements", "throws",
    "div", "span", "html", "head", "body", "script", "style", "button", "input", "section",
)

private val CODE_TOKEN_REGEX = Regex(
    """(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|</?[A-Za-z][A-Za-z0-9\-]*|\b\d+(?:\.\d+)?\b|\b[A-Za-z_][A-Za-z0-9_]*\b)""",
)

private fun highlightCodeSyntax(code: String, @Suppress("UNUSED_PARAMETER") lang: String): AnnotatedString =
    buildAnnotatedString {
        var lastEnd = 0
        for (match in CODE_TOKEN_REGEX.findAll(code)) {
            if (match.range.first > lastEnd) {
                withStyle(SpanStyle(color = Color(0xFFD7E4F2))) {
                    append(code.substring(lastEnd, match.range.first))
                }
            }
            val token = match.value
            val color = when {
                token.startsWith("//") || token.startsWith("/*") || token.startsWith("#") -> Color(0xFF6B859E)
                token.startsWith("\"") || token.startsWith("'") -> Color(0xFF86EFAC)
                token.startsWith("<") -> Color(0xFF38D4FF)
                token[0].isDigit() -> Color(0xFFFBBF24)
                token in CODE_KEYWORDS -> Color(0xFFC084FC)
                else -> Color(0xFFD7E4F2)
            }
            withStyle(SpanStyle(color = color)) {
                append(token)
            }
            lastEnd = match.range.last + 1
        }
        if (lastEnd < code.length) {
            withStyle(SpanStyle(color = Color(0xFFD7E4F2))) {
                append(code.substring(lastEnd))
            }
        }
    }
