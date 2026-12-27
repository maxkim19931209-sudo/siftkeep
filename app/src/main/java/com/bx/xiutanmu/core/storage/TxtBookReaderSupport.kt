package com.bx.xiutanmu.core.storage

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** 本地 TXT / Markdown 章节目录项 */
data class TxtChapterEntry(
    val index: Int,
    val title: String,
    val lineIndex: Int,
)

/**
 * 本地 `.txt` / `.md` 轻阅读支持（纯 Kotlin 可单测，零外部依赖）：
 * 1. 自动识别 UTF-8（含 BOM）/ UTF-16 / GB18030，解决中文小说常见乱码；
 * 2. 按常见中英文章节正则与 Markdown `##` 标题生成简易目录。
 */
object TxtBookReaderSupport {

    private val CHAPTER_LINE_REGEX = Regex(
        """^(?:第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇](?:[\s　：:、.-].*)?|Chapter\s+\d+(?:[\s:.-].*)?|序章(?:[\s　：:].*)?|楔子(?:[\s　：:].*)?|尾声(?:[\s　：:].*)?)$""",
        RegexOption.IGNORE_CASE,
    )

    private val MD_CHAPTER_REGEX = Regex("""^##\s+(.+)$""")

    /** 兼容 minSdk 26 的安全限长字节读取（替代 Java 11/API 33 的 InputStream.readNBytes） */
    fun readUpToBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buf = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    /**
     * 自动识别字节数组编码（UTF-8 / UTF-16 / GB18030）并解码为可读字符串。
     * 返回 `decodedText to charsetName`。
     */
    fun decodeBytesSmart(bytes: ByteArray): Pair<String, String> {
        if (bytes.isEmpty()) return "" to "UTF-8"

        // 1. UTF-8 BOM
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8) to "UTF-8"
        }

        // 2. UTF-16 LE / BE BOM
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE) to "UTF-16LE"
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE) to "UTF-16BE"
        }

        // 3. 严格 UTF-8 校验（采样前 64KB 时必须回退到完整 UTF-8 字符边界，避免把 3 字节中文从中间截断误判为 GB18030！）
        val sampleLen = safeUtf8SampleLength(bytes, 64 * 1024)
        val isValidUtf8 = runCatching {
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(bytes, 0, sampleLen))
            true
        }.getOrDefault(false)

        if (isValidUtf8) {
            return String(bytes, Charsets.UTF_8) to "UTF-8"
        }

        // 4. 中文旧版小说广泛使用的 GB18030（向下兼容 GBK / GB2312）
        val gb = runCatching { Charset.forName("GB18030") }.getOrElse { Charsets.UTF_8 }
        return String(bytes, gb) to gb.name()
    }

    /** 计算不截断末尾 UTF-8 多字节字符的安全采样长度 */
    internal fun safeUtf8SampleLength(bytes: ByteArray, maxSample: Int): Int {
        if (bytes.size <= maxSample) return bytes.size
        var end = maxSample
        // 回退末尾续字节 10xxxxxx，以及紧邻的前导多字节头（11xxxxxx）
        var back = 0
        while (end > 0 && back < 4 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
            end--
            back++
        }
        if (end > 0 && (bytes[end - 1].toInt() and 0xC0) == 0xC0) {
            end--
        }
        return if (end > 0) end else maxSample
    }

    /**
     * 提取文本中的章节目录：
     * - 若文档包含 Markdown `## ` 章节头（排除 `## 目录`），严格只解析 `^##\s+` 行，绝不混用正文正则导致计数虚高；
     * - 仅当无 `## ` 章节头的纯 `.txt` 文件时，才回退中英文章节正则。
     */
    fun extractChapterToc(text: String, maxEntries: Int = 500): List<TxtChapterEntry> {
        if (text.isBlank()) return emptyList()
        val lines = text.replace("\r\n", "\n").replace("\r", "\n").lines()

        // 1. 先检查是否为含 `## ` 章节头的 Markdown 文档
        val mdEntries = mutableListOf<TxtChapterEntry>()
        lines.forEachIndexed { idx, raw ->
            if (mdEntries.size >= maxEntries) return@forEachIndexed
            val line = raw.trim()
            if (line.isEmpty() || line.length > 80) return@forEachIndexed
            val mdMatch = MD_CHAPTER_REGEX.matchEntire(line) ?: return@forEachIndexed
            val h = mdMatch.groupValues[1].trim()
            if (h.isNotEmpty() && h != "目录" && !h.equals("Table of Contents", ignoreCase = true)) {
                mdEntries += TxtChapterEntry(mdEntries.size + 1, h, idx)
            }
        }
        if (mdEntries.isNotEmpty()) {
            return mdEntries
        }

        // 2. 纯 .txt 文件回退常见章节标题正则
        val txtEntries = mutableListOf<TxtChapterEntry>()
        lines.forEachIndexed { idx, raw ->
            if (txtEntries.size >= maxEntries) return@forEachIndexed
            val line = raw.trim()
            if (line.isEmpty() || line.length > 64) return@forEachIndexed
            if (CHAPTER_LINE_REGEX.matches(line)) {
                txtEntries += TxtChapterEntry(txtEntries.size + 1, line, idx)
            }
        }
        return txtEntries
    }
}
