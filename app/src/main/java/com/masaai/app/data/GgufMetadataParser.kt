package com.masaai.app.data

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class ParsedGgufMetadata(
    val valid: Boolean,
    val version: Int = 0,
    val architecture: String = "unknown",
    val modelName: String = "",
    val quantization: String = "unknown",
    val layerCount: Int = 0,
    val contextLength: Int = 4096,
    val parameterLabel: String = "",
    val chatTemplate: String = "",
    val capabilities: GgufCapabilities = GgufCapabilities(),
    val error: String? = null,
)

/**
 * Pure Kotlin binary GGUF v2/v3 metadata header reader.
 * Reads only the key-value header at the beginning of the file without loading tensor weights.
 */
object GgufMetadataParser {

    private const val GGUF_MAGIC = 0x46554747 // "GGUF" little-endian

    // GGML metadata value types per GGUF spec
    private const val TYPE_UINT8 = 0
    private const val TYPE_INT8 = 1
    private const val TYPE_UINT16 = 2
    private const val TYPE_INT16 = 3
    private const val TYPE_UINT32 = 4
    private const val TYPE_INT32 = 5
    private const val TYPE_FLOAT32 = 6
    private const val TYPE_BOOL = 7
    private const val TYPE_STRING = 8
    private const val TYPE_ARRAY = 9
    private const val TYPE_UINT64 = 10
    private const val TYPE_INT64 = 11
    private const val TYPE_FLOAT64 = 12

    private val INTERESTING_EXACT_KEYS = setOf(
        "general.architecture",
        "general.name",
        "general.file_type",
        "general.size_label",
        "general.basename",
        "tokenizer.chat_template",
        "clip.has_vision_encoder",
    )

    fun parse(file: File): ParsedGgufMetadata {
        if (!file.exists() || file.length() < 24) {
            return ParsedGgufMetadata(valid = false, error = "الملف غير موجود أو صغير جداً")
        }
        return try {
            BufferedInputStream(FileInputStream(file), 64 * 1024).use { input ->
                val reader = LeReader(input)
                val magic = reader.readInt32()
                if (magic != GGUF_MAGIC) {
                    return ParsedGgufMetadata(valid = false, error = "ترويسة GGUF غير صالحة")
                }
                val version = reader.readInt32()
                if (version !in 2..3) {
                    return ParsedGgufMetadata(valid = false, version = version, error = "إصدار GGUF غير مدعوم: $version")
                }

                // tensor_count and metadata_kv_count are uint64 in GGUF v2/v3
                @Suppress("UNUSED_VARIABLE")
                val tensorCount = reader.readInt64()
                val kvCount = reader.readInt64().coerceAtMost(4096L).toInt()

                val kv = HashMap<String, Any>()
                var hasVisionKeys = false
                var hasToolTemplateKey = false

                for (i in 0 until kvCount) {
                    val key = reader.readString(maxLen = 2048)
                    val valueType = reader.readInt32()

                    if (key.startsWith("clip.vision") || key.startsWith("vision.") || key.contains("mmproj")) {
                        hasVisionKeys = true
                    }
                    if (key.startsWith("tokenizer.chat_template.")) {
                        hasToolTemplateKey = true
                    }

                    val keep = key in INTERESTING_EXACT_KEYS ||
                        key.endsWith(".block_count") ||
                        key.endsWith(".context_length") ||
                        key.endsWith(".num_loops") ||
                        key.endsWith(".expert_count") ||
                        key.endsWith(".expert_used_count") ||
                        key.startsWith("tokenizer.chat_template")

                    if (keep) {
                        val value = readValue(reader, valueType, maxStringLen = 256 * 1024)
                        if (value != null) {
                            kv[key] = value
                        }
                    } else {
                        skipValue(reader, valueType)
                    }
                }

                val arch = (kv["general.architecture"] as? String)?.trim().orEmpty().ifBlank { "unknown" }
                val rawName = (kv["general.name"] as? String)?.trim().orEmpty()
                    .ifBlank { (kv["general.basename"] as? String)?.trim().orEmpty() }
                    .ifBlank { file.nameWithoutExtension }

                val fileTypeInt = (kv["general.file_type"] as? Number)?.toInt()
                val quant = fileTypeToQuantName(fileTypeInt) ?: inferQuantFromFileName(file.name)
                val sizeLabel = (kv["general.size_label"] as? String)?.trim().orEmpty()

                val layerCount = (kv["$arch.block_count"] as? Number)?.toInt()
                    ?: kv.entries.firstOrNull { it.key.endsWith(".block_count") }?.value?.let { (it as? Number)?.toInt() }
                    ?: 0

                val ctxLen = (kv["$arch.context_length"] as? Number)?.toInt()
                    ?: kv.entries.firstOrNull { it.key.endsWith(".context_length") }?.value?.let { (it as? Number)?.toInt() }
                    ?: 4096

                val expertCount = (kv["$arch.expert_count"] as? Number)?.toInt()
                    ?: kv.entries.firstOrNull { it.key.endsWith(".expert_count") }?.value?.let { (it as? Number)?.toInt() }
                    ?: 0

                val expertUsedCount = (kv["$arch.expert_used_count"] as? Number)?.toInt()
                    ?: kv.entries.firstOrNull { it.key.endsWith(".expert_used_count") }?.value?.let { (it as? Number)?.toInt() }
                    ?: 0

                val template = (kv["tokenizer.chat_template"] as? String).orEmpty()
                val isDory = arch.contains("dory", ignoreCase = true) ||
                    rawName.contains("dory", ignoreCase = true) ||
                    file.name.contains("dory", ignoreCase = true)

                val isMoe = expertCount > 1 ||
                    arch.contains("moe", ignoreCase = true) ||
                    rawName.contains("moe", ignoreCase = true) ||
                    file.name.contains("moe", ignoreCase = true) ||
                    Regex("[-_]a\\d+(?:\\.\\d+)?b", RegexOption.IGNORE_CASE).containsMatchIn(file.name)

                val capabilities = analyzeCapabilities(
                    template = template,
                    arch = arch,
                    hasVisionKeys = hasVisionKeys || (kv["clip.has_vision_encoder"] as? Boolean == true),
                    hasToolTemplateKey = hasToolTemplateKey,
                    isDory = isDory,
                    isMoe = isMoe,
                    expertCount = expertCount,
                    expertUsedCount = expertUsedCount,
                )

                ParsedGgufMetadata(
                    valid = true,
                    version = version,
                    architecture = arch,
                    modelName = rawName,
                    quantization = quant,
                    layerCount = layerCount,
                    contextLength = ctxLen.coerceIn(512, 1_048_576),
                    parameterLabel = sizeLabel,
                    chatTemplate = template,
                    capabilities = capabilities,
                )
            }
        } catch (t: Throwable) {
            ParsedGgufMetadata(
                valid = false,
                modelName = file.nameWithoutExtension,
                quantization = inferQuantFromFileName(file.name),
                error = "تعذّر قراءة كامل ترويسة GGUF: ${t.message}",
            )
        }
    }

    private fun analyzeCapabilities(
        template: String,
        arch: String,
        hasVisionKeys: Boolean,
        hasToolTemplateKey: Boolean,
        isDory: Boolean,
        isMoe: Boolean,
        expertCount: Int,
        expertUsedCount: Int,
    ): GgufCapabilities {
        val lower = template.lowercase()
        val supportsTools = hasToolTemplateKey ||
            lower.contains("tools") ||
            lower.contains("tool_call") ||
            lower.contains("function_call") ||
            lower.contains("<|tool")

        val supportsThinking = lower.contains("<think>") ||
            lower.contains("enable_thinking") ||
            lower.contains("reasoning_content") ||
            lower.contains("reasoning_effort") ||
            lower.contains("<|thought|>") ||
            lower.contains("thinking") ||
            isDory

        val supportsVision = hasVisionKeys ||
            arch.contains("clip", ignoreCase = true) ||
            arch.contains("vl", ignoreCase = true) ||
            lower.contains("image_url") ||
            lower.contains("<|image")

        val preview = template.trim().replace("\r", "").take(600)
        return GgufCapabilities(
            supportsTools = supportsTools,
            supportsThinking = supportsThinking,
            supportsVision = supportsVision,
            isDory = isDory,
            isMoe = isMoe,
            expertCount = expertCount,
            expertUsedCount = expertUsedCount,
            hasChatTemplate = template.isNotBlank(),
            chatTemplatePreview = preview,
        )
    }

    private fun readValue(reader: LeReader, type: Int, maxStringLen: Int): Any? = when (type) {
        TYPE_UINT8 -> reader.readUInt8()
        TYPE_INT8 -> reader.readInt8()
        TYPE_UINT16 -> reader.readUInt16()
        TYPE_INT16 -> reader.readInt16()
        TYPE_UINT32 -> reader.readUInt32()
        TYPE_INT32 -> reader.readInt32()
        TYPE_FLOAT32 -> reader.readFloat32()
        TYPE_BOOL -> reader.readUInt8() != 0
        TYPE_STRING -> reader.readString(maxStringLen)
        TYPE_UINT64 -> reader.readInt64()
        TYPE_INT64 -> reader.readInt64()
        TYPE_FLOAT64 -> reader.readFloat64()
        TYPE_ARRAY -> {
            skipArray(reader)
            null
        }
        else -> throw IllegalArgumentException("Unknown GGUF value type: $type")
    }

    private fun skipValue(reader: LeReader, type: Int) {
        when (type) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> reader.skipExact(1)
            TYPE_UINT16, TYPE_INT16 -> reader.skipExact(2)
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> reader.skipExact(4)
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> reader.skipExact(8)
            TYPE_STRING -> {
                val len = reader.readInt64()
                if (len < 0 || len > 512L * 1024L * 1024L) {
                    throw IllegalStateException("Invalid GGUF string length: $len")
                }
                reader.skipExact(len)
            }
            TYPE_ARRAY -> skipArray(reader)
            else -> throw IllegalArgumentException("Unknown GGUF value type: $type")
        }
    }

    private fun skipArray(reader: LeReader) {
        val elemType = reader.readInt32()
        val count = reader.readInt64()
        if (count < 0 || count > 50_000_000L) {
            throw IllegalStateException("Invalid GGUF array length: $count")
        }
        val fixedSize = when (elemType) {
            TYPE_UINT8, TYPE_INT8, TYPE_BOOL -> 1L
            TYPE_UINT16, TYPE_INT16 -> 2L
            TYPE_UINT32, TYPE_INT32, TYPE_FLOAT32 -> 4L
            TYPE_UINT64, TYPE_INT64, TYPE_FLOAT64 -> 8L
            else -> -1L
        }
        if (fixedSize > 0) {
            reader.skipExact(fixedSize * count)
        } else {
            for (i in 0 until count) {
                skipValue(reader, elemType)
            }
        }
    }

    private fun fileTypeToQuantName(ft: Int?): String? = when (ft) {
        0 -> "F32"
        1 -> "F16"
        2 -> "Q4_0"
        3 -> "Q4_1"
        7 -> "Q8_0"
        8 -> "Q5_0"
        9 -> "Q5_1"
        10 -> "Q2_K"
        11 -> "Q3_K_S"
        12 -> "Q3_K_M"
        13 -> "Q3_K_L"
        14 -> "Q4_K_S"
        15 -> "Q4_K_M"
        16 -> "Q5_K_S"
        17 -> "Q5_K_M"
        18 -> "Q6_K"
        19 -> "IQ2_XXS"
        20 -> "IQ2_XS"
        21 -> "Q2_K_S"
        22 -> "IQ3_XS"
        23 -> "IQ3_XXS"
        24 -> "IQ1_S"
        25 -> "IQ4_NL"
        26 -> "IQ3_S"
        27 -> "IQ3_M"
        28 -> "IQ2_S"
        29 -> "IQ2_M"
        30 -> "IQ4_XS"
        31 -> "IQ1_M"
        32 -> "BF16"
        36 -> "TQ1_0"
        37 -> "TQ2_0"
        38 -> "MXFP4"
        else -> null
    }

    private fun inferQuantFromFileName(name: String): String {
        val regex = Regex("(IQ[1-4]_[A-Z]+|Q[2-8]_[01K](?:_[SML])?|MXFP4|BF16|F16|F32)", RegexOption.IGNORE_CASE)
        return regex.find(name)?.value?.uppercase() ?: "GGUF"
    }

    private class LeReader(private val input: InputStream) {
        private val buf8 = ByteArray(8)

        private fun readFully(buf: ByteArray, len: Int) {
            var offset = 0
            while (offset < len) {
                val n = input.read(buf, offset, len - offset)
                if (n < 0) throw EOFException("Unexpected EOF in GGUF header")
                offset += n
            }
        }

        fun skipExact(count: Long) {
            var remaining = count
            val scratch = ByteArray(minOf(remaining, 8192L).toInt().coerceAtLeast(1))
            while (remaining > 0) {
                val skipped = input.skip(remaining)
                if (skipped > 0) {
                    remaining -= skipped
                } else {
                    val toRead = minOf(remaining, scratch.size.toLong()).toInt()
                    val r = input.read(scratch, 0, toRead)
                    if (r < 0) throw EOFException("Unexpected EOF while skipping GGUF metadata")
                    remaining -= r
                }
            }
        }

        fun readUInt8(): Int {
            readFully(buf8, 1)
            return buf8[0].toInt() and 0xFF
        }

        fun readInt8(): Int {
            readFully(buf8, 1)
            return buf8[0].toInt()
        }

        fun readUInt16(): Int {
            readFully(buf8, 2)
            return (buf8[0].toInt() and 0xFF) or ((buf8[1].toInt() and 0xFF) shl 8)
        }

        fun readInt16(): Int {
            readFully(buf8, 2)
            return ByteBuffer.wrap(buf8, 0, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt()
        }

        fun readInt32(): Int {
            readFully(buf8, 4)
            return ByteBuffer.wrap(buf8, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        }

        fun readUInt32(): Long = readInt32().toLong() and 0xFFFFFFFFL

        fun readInt64(): Long {
            readFully(buf8, 8)
            return ByteBuffer.wrap(buf8, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
        }

        fun readFloat32(): Float {
            readFully(buf8, 4)
            return ByteBuffer.wrap(buf8, 0, 4).order(ByteOrder.LITTLE_ENDIAN).float
        }

        fun readFloat64(): Double {
            readFully(buf8, 8)
            return ByteBuffer.wrap(buf8, 0, 8).order(ByteOrder.LITTLE_ENDIAN).double
        }

        fun readString(maxLen: Int): String {
            val len = readInt64()
            if (len < 0) throw IllegalStateException("Negative GGUF string length")
            if (len == 0L) return ""
            if (len > maxLen) {
                val kept = ByteArray(maxLen)
                readFully(kept, maxLen)
                skipExact(len - maxLen)
                return String(kept, Charsets.UTF_8)
            }
            val bytes = ByteArray(len.toInt())
            readFully(bytes, bytes.size)
            return String(bytes, Charsets.UTF_8)
        }
    }
}
