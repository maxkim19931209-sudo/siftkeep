package com.bx.xiutanmu.core.storage

import android.net.Uri
import com.bx.xiutanmu.core.database.DownloadEntity
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** 抽取式兜底摘要结果（无 LLM 可用时纯本地保底生成） */
data class ExtractiveSummary(
    val oneLiner: String,
    val bullets: List<String>,
)

/** 同目录 `.meta.md` 伴生元数据文档 */
data class SidecarMetaDocument(
    val sourceFileName: String,
    val sourceUrl: String = "",
    val sourceKey: String = "",
    val folderPath: String = "",
    val tags: List<String> = emptyList(),
    val summaryMode: String = "extractive",
    val oneLiner: String = "",
    val bullets: List<String> = emptyList(),
    val highlights: List<String> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/** 沉浸阅读器柔和纸白/暗房高亮配色（克制低饱和，3 档柔和色调） */
enum class HighlightTone(val code: String, val labelZh: String) {
    /** 暖琥珀：纸白微暖麦黄 / 暗房柔琥珀 */
    AMBER("amber", "琥珀"),
    /** 青苔：纸白淡雾竹绿 / 暗房静谧青灰 */
    SAGE("sage", "青苔"),
    /** 烟蓝：纸白浅雾烟蓝 / 暗房深岩蓝 */
    SLATE("slate", "烟蓝");

    companion object {
        fun fromCode(raw: String?): HighlightTone {
            val clean = raw?.trim()?.lowercase(Locale.US).orEmpty()
            return when (clean) {
                "sage", "青苔", "绿", "green" -> SAGE
                "slate", "烟蓝", "蓝", "blue" -> SLATE
                else -> AMBER
            }
        }
    }
}

/** 单条划线/批注记录（原子写回同目录 `<原件>.meta.md` 的「划线与批注」区块，绝不改动原正文） */
data class HighlightEntry(
    val quote: String,
    val chapterTitle: String = "",
    val paragraphNo: Int = 1,
    val note: String = "",
    val tone: HighlightTone = HighlightTone.AMBER,
    val createdAtMs: Long = System.currentTimeMillis(),
)

/**
 * 同目录可见 `.meta.md` 伴生元数据写入器（纯 Kotlin 逻辑可单测）。
 *
 * 设计红线（2026-12-27 仲裁定版）：
 * 1. 命名统一为 `<原件完整文件名>.meta.md`（保留原扩展名，如 `方案.docx.meta.md` / `方案.pdf.meta.md`），避免同名不同格式撞名覆盖；
 * 2. 放原件同目录、可见不隐藏，手动拷走文件夹时知识随原件一起走；绝不写回或修改原件；
 * 3. 防标签爆炸：优先归一化复用已有词表，单篇受控标签上限 5；
 * 4. 抽取式摘要兜底：离线或无 LLM 时纯本地保底生成；
 * 5. 库内视图通过 [isSidecarFileName] 过滤伴生文件，不重复显示为独立条目。
 */
object SidecarMetadataWriter {

    const val MAX_CONTROLLED_TAGS = 5
    private const val SIDECAR_SUFFIX = ".meta.md"
    private const val HIGHLIGHTS_SECTION_HEADER = "## 划线与批注"
    private const val EMPTY_HIGHLIGHTS_PLACEHOLDER = "（暂无划线批注）"

    /** 按文档粒度隔离的写入互斥锁，严防快速高亮/编辑/自动摘要并发覆写 `.meta.md` */
    private val sidecarMutexMap = ConcurrentHashMap<String, Mutex>()

    private fun mutexFor(lockKey: String): Mutex =
        sidecarMutexMap.computeIfAbsent(lockKey) { Mutex() }

    private fun recordLockKey(record: DownloadEntity): String {
        val folder = record.folderPath.trim().lowercase(Locale.US)
        val name = sidecarFileNameFor(record.fileName).lowercase(Locale.US)
        return if (folder.isNotBlank()) "saf:$folder/$name" else "rec:${record.id}:$name"
    }

    /**
     * 原子写入本地文本文件：先写同目录 `.tmp` 临时文件并刷盘，再原子重命名替换目标文件，
     * 杜绝中途崩溃/断电导致 `.meta.md` 截断损坏。
     */
    fun writeTextAtomically(targetFile: File, content: String) {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent ?: targetFile.absoluteFile.parentFile, ".${targetFile.name}.${UUID.randomUUID()}.tmp")
        val bytes = content.toByteArray(Charsets.UTF_8)
        try {
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmpFile.renameTo(targetFile)) {
                // Windows 或部分文件系统在目标已存在时 renameTo 可能返回 false，回退至受控替换
                val replaced = runCatching {
                    java.nio.file.Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    )
                    true
                }.recoverCatching {
                    java.nio.file.Files.move(
                        tmpFile.toPath(),
                        targetFile.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                    true
                }.getOrDefault(false)
                if (!replaced) {
                    if (targetFile.exists()) targetFile.delete()
                    if (!tmpFile.renameTo(targetFile)) {
                        targetFile.writeBytes(bytes)
                        tmpFile.delete()
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }
    }

    /** 生成伴生文件名：严格保留原扩展名，避免同名不同格式文件撞名覆盖 */
    fun sidecarFileNameFor(originalFileName: String): String {
        val clean = originalFileName.trim().ifBlank { "untitled" }
        return if (clean.lowercase(Locale.US).endsWith(SIDECAR_SUFFIX)) clean else "$clean$SIDECAR_SUFFIX"
    }

    /** 判断是否为伴生元数据文件（供库视图过滤，避免重复显示为独立条目） */
    fun isSidecarFileName(fileName: String?): Boolean =
        fileName?.trim()?.lowercase(Locale.US)?.endsWith(SIDECAR_SUFFIX) == true

    /**
     * 防标签爆炸：
     * - 归一化比对（去 `#`、折叠空格、忽略大小写与全角空格）；
     * - 若候选词命中 [existingVocabulary]，优先复用已有词表中的规范写法；
     * - 去重后严格限制最多 [maxTags] 个（默认 5）。
     */
    fun normalizeAndCapTags(
        candidateTags: List<String>,
        existingVocabulary: Collection<String>,
        maxTags: Int = MAX_CONTROLLED_TAGS,
    ): List<String> {
        if (maxTags <= 0) return emptyList()
        val vocabIndex = LinkedHashMap<String, String>()
        for (raw in existingVocabulary) {
            val clean = cleanTagToken(raw)
            if (clean.isNotEmpty()) {
                val norm = normalizeTagKey(clean)
                vocabIndex.putIfAbsent(norm, clean)
            }
        }
        val result = ArrayList<String>(maxTags)
        val seenNorm = HashSet<String>()
        for (raw in candidateTags) {
            val clean = cleanTagToken(raw)
            if (clean.isEmpty()) continue
            val norm = normalizeTagKey(clean)
            if (!seenNorm.add(norm)) continue
            val canonical = vocabIndex[norm] ?: clean
            result += canonical
            if (result.size >= maxTags) break
        }
        return result
    }

    /**
     * 纯本地抽取式摘要兜底（零 LLM / 零网络依赖）：
     * 按句末标点与换行切分有效句子，挑选首句与高信息密度代表句作为一句话概述与要点列表。
     */
    fun buildExtractiveSummary(
        title: String,
        rawText: String,
        maxBullets: Int = 3,
    ): ExtractiveSummary {
        val cleaned = rawText
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""^#{1,6}\s+""", RegexOption.MULTILINE), "")
            .replace(Regex("""\[(?:§|P)\d+]\s*"""), "")
            .replace(Regex("""\r\n?"""), "\n")
            .trim()

        val sentences = cleaned
            .split(Regex("""[。！？!?\n]+"""))
            .map { it.replace(Regex("""\s+"""), " ").trim().trimStart('-', '•', '*', '·', ' ') }
            .filter { it.length >= 8 }
            .distinct()

        if (sentences.isEmpty()) {
            val fallback = title.trim().ifBlank { "本地离线文档" }
            return ExtractiveSummary(oneLiner = fallback, bullets = emptyList())
        }

        val oneLiner = sentences.first().let { s ->
            if (s.length > 80) s.take(79).trimEnd() + "…" else s
        }

        val bullets = sentences
            .drop(1)
            .filter { it != oneLiner }
            .sortedByDescending { scoreSentence(it) }
            .take(maxBullets.coerceAtLeast(0))
            .map { s -> if (s.length > 96) s.take(95).trimEnd() + "…" else s }

        return ExtractiveSummary(oneLiner = oneLiner, bullets = bullets)
    }

    /** 渲染 UTF-8 YAML frontmatter + 摘要与划线批注正文区 */
    fun renderMetaMarkdown(doc: SidecarMetaDocument): String = buildString {
        val iso = formatIsoUtc(doc.updatedAtMs)
        appendLine("---")
        appendLine("source_file: \"${escapeYaml(doc.sourceFileName)}\"")
        if (doc.sourceUrl.isNotBlank()) {
            appendLine("source_url: \"${escapeYaml(doc.sourceUrl)}\"")
        }
        if (doc.sourceKey.isNotBlank()) {
            appendLine("source_key: \"${escapeYaml(doc.sourceKey)}\"")
        }
        if (doc.folderPath.isNotBlank()) {
            appendLine("folder_path: \"${escapeYaml(doc.folderPath)}\"")
        }
        appendLine("summary_mode: \"${escapeYaml(doc.summaryMode.ifBlank { "extractive" })}\"")
        appendLine("updated_at: \"$iso\"")
        if (doc.tags.isEmpty()) {
            appendLine("tags: []")
        } else {
            appendLine("tags:")
            doc.tags.forEach { tag ->
                appendLine("  - \"${escapeYaml(tag)}\"")
            }
        }
        appendLine("---")
        appendLine()
        appendLine("## 摘要")
        if (doc.oneLiner.isNotBlank()) {
            appendLine(doc.oneLiner.trim())
            appendLine()
        }
        if (doc.bullets.isNotEmpty()) {
            doc.bullets.forEach { b ->
                appendLine("- ${b.trim()}")
            }
            appendLine()
        }
        appendLine("## 划线与批注")
        if (doc.highlights.isEmpty()) {
            appendLine("（暂无划线批注）")
        } else {
            doc.highlights.forEach { h ->
                appendLine("> ${h.trim()}")
                appendLine()
            }
        }
    }.trimEnd() + "\n"

    /**
     * 将伴生 `.meta.md` 写入原件同目录（SAF 优先；其次本地 `file://` 同目录）。
     * 严格走同文件互斥锁与原子写，绝不修改原件；失败返回 null 不抛出影响主流程。
     */
    suspend fun writeSidecarForRecord(
        record: DownloadEntity,
        meta: SidecarMetaDocument,
        smartFolders: SmartFolderRepository?,
    ): String? = mutexFor(recordLockKey(record)).withLock {
        val sidecarName = sidecarFileNameFor(record.fileName)
        val content = renderMetaMarkdown(meta)

        // 1. 若有有效 SAF 根目录且记录落盘在 SAF 子目录，则写到同一 SAF 子目录（可见、覆写更新）
        val safTree = smartFolders?.getActiveSafTreeUri()
        if (safTree != null && record.folderPath.isNotBlank()) {
            val written = runCatching {
                smartFolders.writer.writeUtf8TextToSubfolder(
                    treeUri = safTree,
                    relativeSubfolder = record.folderPath,
                    desiredName = sidecarName,
                    mimeType = "text/markdown",
                    content = content,
                    overwriteExisting = true,
                )
            }.getOrNull()
            if (written != null) return@withLock written.uri.toString()
        }

        // 2. 若原件为本地 file:// 路径，则直接在原件同目录原子落盘可见的 <原件名>.meta.md
        val localFile = resolveLocalSidecarFile(record)
        if (localFile != null) {
            return@withLock runCatching {
                writeTextAtomically(localFile, content)
                Uri.fromFile(localFile).toString()
            }.getOrNull()
        }

        null
    }

    /**
     * 永久删除回收站条目时，同步清理同目录 `<原件完整文件名>.meta.md` 伴生文件。
     * 仅在确认无其他记录引用同一原件后调用；失败静默返回 false 不抛异常。
     */
    suspend fun deleteSidecarForRecord(
        record: DownloadEntity,
        smartFolders: SmartFolderRepository?,
    ): Boolean = mutexFor(recordLockKey(record)).withLock {
        val sidecarName = sidecarFileNameFor(record.fileName)
        var deleted = false

        val safTree = smartFolders?.getActiveSafTreeUri()
        if (safTree != null && record.folderPath.isNotBlank()) {
            deleted = runCatching {
                smartFolders.writer.deleteFileInSubfolder(
                    treeUri = safTree,
                    relativeSubfolder = record.folderPath,
                    fileName = sidecarName,
                )
            }.getOrDefault(false)
        }

        if (!deleted) {
            val localFile = resolveLocalSidecarFile(record)
            if (localFile != null && localFile.isFile) {
                deleted = runCatching { localFile.delete() }.getOrDefault(false)
            }
        }
        deleted
    }

    /** 纯 Kotlin 可单测：将段号格式化为自然语言（中文「第 N 段」/ 英文「Para N」） */
    fun formatParagraphLabel(paragraphNo: Int, isEnglish: Boolean = false): String =
        if (isEnglish) "Para $paragraphNo" else "第 $paragraphNo 段"

    /**
     * 纯 Kotlin 可单测：格式化高亮卡片顶部位置标签。
     * 优先使用记录自身的小标题，若为空则回退动态回溯的小标题；
     * 最终统一输出「小标题 · 第 N 段」（若确实无上级小标题则仅输出「第 N 段」）。
     */
    fun formatHighlightLocation(
        entry: HighlightEntry,
        fallbackChapterTitle: String = "",
        isEnglish: Boolean = false,
    ): String {
        val chapter = entry.chapterTitle.trim().ifBlank { fallbackChapterTitle.trim() }
        val para = if (entry.paragraphNo > 0) formatParagraphLabel(entry.paragraphNo, isEnglish) else ""
        return listOf(chapter, para).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** 纯 Kotlin 可单测：将单条划线与批注格式化为统一、脱离 App 亦可直读的 Markdown 引用块 */
    fun formatHighlightBlock(entry: HighlightEntry): String {
        val cleanQuote = entry.quote.replace(Regex("""\s+"""), " ").trim()
        val locParts = ArrayList<String>()
        if (entry.chapterTitle.isNotBlank()) locParts += entry.chapterTitle.trim()
        if (entry.paragraphNo > 0) locParts += formatParagraphLabel(entry.paragraphNo, isEnglish = false)
        locParts += "[${entry.tone.labelZh}]"
        val dateStr = formatDateOnlyUtc(entry.createdAtMs)
        val metaLine = buildString {
            append("— ")
            append(locParts.joinToString(" · "))
            if (entry.note.isNotBlank()) {
                append(" · 批注：")
                append(entry.note.replace(Regex("""\s+"""), " ").trim())
            }
            append("（$dateStr）")
        }
        return "> $cleanQuote\n> $metaLine"
    }

    /**
     * 纯 Kotlin 可单测：从 `.meta.md` 文本解析「## 划线与批注」区块中的所有高亮与批注，
     * 完整兼容新格式（含 `[琥珀]`/`[青苔]`/`[烟蓝]` 色标）、旧版无色标格式与单行引用格式。
     */
    fun parseHighlightsFromMetaMarkdown(metaMarkdown: String?): List<HighlightEntry> {
        val raw = metaMarkdown?.takeIf { it.isNotBlank() } ?: return emptyList()
        val normalized = raw.replace("\r\n", "\n").replace("\r", "\n")
        val lines = normalized.lines()
        val sectionStart = lines.indexOfFirst { it.trim() == HIGHLIGHTS_SECTION_HEADER }
        if (sectionStart < 0) return emptyList()

        val sectionLines = ArrayList<String>()
        for (i in (sectionStart + 1) until lines.size) {
            val trimmed = lines[i].trim()
            if (trimmed.startsWith("## ") && trimmed != HIGHLIGHTS_SECTION_HEADER) break
            sectionLines += lines[i]
        }

        val blocks = ArrayList<List<String>>()
        val currentBlock = ArrayList<String>()
        for (line in sectionLines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed == EMPTY_HIGHLIGHTS_PLACEHOLDER) {
                if (currentBlock.isNotEmpty()) {
                    blocks += currentBlock.toList()
                    currentBlock.clear()
                }
            } else if (trimmed.startsWith(">")) {
                currentBlock += trimmed.removePrefix(">").trim()
            } else {
                if (currentBlock.isNotEmpty()) {
                    blocks += currentBlock.toList()
                    currentBlock.clear()
                }
            }
        }
        if (currentBlock.isNotEmpty()) {
            blocks += currentBlock.toList()
        }

        val results = ArrayList<HighlightEntry>(blocks.size)
        for (block in blocks) {
            val entry = parseSingleHighlightBlock(block)
            if (entry != null) results += entry
        }
        return results
    }

    private fun parseSingleHighlightBlock(lines: List<String>): HighlightEntry? {
        if (lines.isEmpty()) return null
        val quoteLines = ArrayList<String>()
        var metaLine: String? = null
        for (line in lines) {
            val t = line.trim()
            if (t.isEmpty()) continue
            if (metaLine == null && quoteLines.isNotEmpty() && (t.startsWith("— ") || t.startsWith("—") || t.startsWith("-- "))) {
                metaLine = t.removePrefix("—").removePrefix("--").trim()
            } else {
                quoteLines += t
            }
        }
        val quote = quoteLines.joinToString(" ").replace(Regex("""\s+"""), " ").trim()
        if (quote.isEmpty() || quote == EMPTY_HIGHLIGHTS_PLACEHOLDER) return null

        if (metaLine.isNullOrBlank()) {
            return HighlightEntry(quote = quote, paragraphNo = 0, tone = HighlightTone.AMBER, createdAtMs = 0L)
        }

        // 提取尾部日期（yyyy-MM-dd）
        var body = metaLine.trim()
        var createdAtMs = 0L
        val dateMatch = Regex("""[（(](\d{4}-\d{2}-\d{2})[）)]\s*$""").find(body)
        if (dateMatch != null) {
            val dateStr = dateMatch.groupValues[1]
            createdAtMs = parseDateOnlyUtc(dateStr) ?: 0L
            body = body.substring(0, dateMatch.range.first).trim()
        }

        // 提取批注内容
        var note = ""
        val noteMarkerIdx = body.indexOf("批注：")
        if (noteMarkerIdx >= 0) {
            note = body.substring(noteMarkerIdx + "批注：".length).trim()
            body = body.substring(0, noteMarkerIdx).trim().trimEnd('·', ' ')
        }

        var tone = HighlightTone.AMBER
        var paragraphNo = 0
        val chapterParts = ArrayList<String>()
        val tokens = body.split("·").map { it.trim() }.filter { it.isNotEmpty() }
        for (tok in tokens) {
            when {
                tok.startsWith("[") && tok.endsWith("]") && tok.length >= 3 -> {
                    tone = HighlightTone.fromCode(tok.substring(1, tok.length - 1))
                }
                Regex("""^§(\d+)$""").matches(tok) -> {
                    paragraphNo = tok.removePrefix("§").toIntOrNull() ?: paragraphNo
                }
                Regex("""^第\s*(\d+)\s*段$""").find(tok) != null -> {
                    paragraphNo = Regex("""^第\s*(\d+)\s*段$""").find(tok)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: paragraphNo
                }
                Regex("""^(?:Para(?:graph)?)\s+(\d+)$""", RegexOption.IGNORE_CASE).find(tok) != null -> {
                    paragraphNo = Regex("""^(?:Para(?:graph)?)\s+(\d+)$""", RegexOption.IGNORE_CASE)
                        .find(tok)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: paragraphNo
                }
                tok == "正文" -> {
                    // 缺省定位标记，不作为章节名
                }
                else -> chapterParts += tok
            }
        }
        return HighlightEntry(
            quote = quote,
            chapterTitle = chapterParts.joinToString(" · "),
            paragraphNo = paragraphNo,
            note = note,
            tone = tone,
            createdAtMs = createdAtMs,
        )
    }

    /**
     * 纯 Kotlin 可单测：将单条高亮/批注原子合并（新增或原地更新同段配色/批注）至 `.meta.md`，
     * 完整保留 frontmatter、`## 摘要` 以及用户手工编辑过的其他所有 Markdown 区块。
     */
    fun upsertHighlightToMetaMarkdown(
        existingMeta: String?,
        originalFileName: String,
        entry: HighlightEntry,
        sourceUrl: String = "",
        sourceKey: String = "",
        folderPath: String = "",
        tags: List<String> = emptyList(),
    ): String {
        val currentList = parseHighlightsFromMetaMarkdown(existingMeta).toMutableList()
        val matchIdx = currentList.indexOfFirst { isSameHighlightTarget(it, entry) }
        if (matchIdx >= 0) {
            currentList[matchIdx] = entry
        } else {
            currentList += entry
        }
        return rebuildMetaMarkdownWithHighlights(
            existingMeta = existingMeta,
            originalFileName = originalFileName,
            entries = currentList,
            updatedAtMs = entry.createdAtMs,
            sourceUrl = sourceUrl,
            sourceKey = sourceKey,
            folderPath = folderPath,
            tags = tags,
        )
    }

    /**
     * 纯 Kotlin 可单测：从 `.meta.md` 移除指定段落的高亮与批注（全部移除时优雅回写占位行），
     * 保留 frontmatter 与其他所有内容。
     */
    fun removeHighlightFromMetaMarkdown(
        existingMeta: String?,
        originalFileName: String,
        paragraphNo: Int,
        quote: String? = null,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val currentList = parseHighlightsFromMetaMarkdown(existingMeta)
        val normTargetQuote = quote?.let { normalizeQuoteKey(it) }
        val filtered = currentList.filterNot { item ->
            when {
                paragraphNo > 0 && item.paragraphNo == paragraphNo -> true
                !normTargetQuote.isNullOrBlank() && normalizeQuoteKey(item.quote) == normTargetQuote -> true
                else -> false
            }
        }
        return rebuildMetaMarkdownWithHighlights(
            existingMeta = existingMeta,
            originalFileName = originalFileName,
            entries = filtered,
            updatedAtMs = updatedAtMs,
        )
    }

    /**
     * 纯 Kotlin 可单测：将新划线原子合并至已有 `.meta.md` 的「## 划线与批注」区块（不触碰原正文文件）。
     * 若尚无 `.meta.md`，自动生成规范 frontmatter 与划线区块。
     */
    fun appendHighlightToMetaMarkdown(
        existingMeta: String?,
        originalFileName: String,
        entry: HighlightEntry,
        sourceUrl: String = "",
        sourceKey: String = "",
        folderPath: String = "",
        tags: List<String> = emptyList(),
    ): String = upsertHighlightToMetaMarkdown(
        existingMeta = existingMeta,
        originalFileName = originalFileName,
        entry = entry,
        sourceUrl = sourceUrl,
        sourceKey = sourceKey,
        folderPath = folderPath,
        tags = tags,
    )

    private fun rebuildMetaMarkdownWithHighlights(
        existingMeta: String?,
        originalFileName: String,
        entries: List<HighlightEntry>,
        updatedAtMs: Long,
        sourceUrl: String = "",
        sourceKey: String = "",
        folderPath: String = "",
        tags: List<String> = emptyList(),
    ): String {
        val renderedSection = buildString {
            appendLine(HIGHLIGHTS_SECTION_HEADER)
            if (entries.isEmpty()) {
                appendLine(EMPTY_HIGHLIGHTS_PLACEHOLDER)
            } else {
                appendLine()
                entries.forEachIndexed { i, item ->
                    append(formatHighlightBlock(item))
                    appendLine()
                    if (i < entries.lastIndex) appendLine()
                }
            }
        }.trimEnd()

        val base = existingMeta?.takeIf { it.isNotBlank() }
        if (base == null) {
            val baseDoc = renderMetaMarkdown(
                SidecarMetaDocument(
                    sourceFileName = originalFileName,
                    sourceUrl = sourceUrl,
                    sourceKey = sourceKey,
                    folderPath = folderPath,
                    tags = tags,
                    highlights = emptyList(),
                    updatedAtMs = updatedAtMs,
                ),
            )
            return replaceHighlightsSection(baseDoc, renderedSection, updatedAtMs)
        }
        return replaceHighlightsSection(base, renderedSection, updatedAtMs)
    }

    private fun replaceHighlightsSection(
        baseMarkdown: String,
        renderedSection: String,
        updatedAtMs: Long,
    ): String {
        val normalized = baseMarkdown.replace("\r\n", "\n").replace("\r", "\n")
        val updatedFrontmatter = updateFrontmatterTimestamp(normalized, updatedAtMs)
        val lines = updatedFrontmatter.lines()
        val startIdx = lines.indexOfFirst { it.trim() == HIGHLIGHTS_SECTION_HEADER }
        if (startIdx < 0) {
            return "${updatedFrontmatter.trimEnd()}\n\n$renderedSection\n"
        }
        var endIdx = lines.size
        for (i in (startIdx + 1) until lines.size) {
            val t = lines[i].trim()
            if (t.startsWith("## ") && t != HIGHLIGHTS_SECTION_HEADER) {
                endIdx = i
                break
            }
        }
        val before = lines.subList(0, startIdx).joinToString("\n").trimEnd()
        val after = if (endIdx < lines.size) lines.subList(endIdx, lines.size).joinToString("\n").trimStart() else ""
        return buildString {
            if (before.isNotEmpty()) {
                append(before)
                append("\n\n")
            }
            append(renderedSection)
            if (after.isNotEmpty()) {
                append("\n\n")
                append(after.trimEnd())
            }
            append("\n")
        }
    }

    private fun updateFrontmatterTimestamp(markdown: String, updatedAtMs: Long): String {
        if (!markdown.startsWith("---\n")) return markdown
        val closingIdx = markdown.indexOf("\n---\n", startIndex = 4)
        if (closingIdx < 0) return markdown
        val fm = markdown.substring(0, closingIdx)
        val rest = markdown.substring(closingIdx)
        val iso = formatIsoUtc(updatedAtMs)
        val updatedFm = if (Regex("""(?m)^updated_at:.*$""").containsMatchIn(fm)) {
            fm.replace(Regex("""(?m)^updated_at:.*$"""), "updated_at: \"$iso\"")
        } else {
            "$fm\nupdated_at: \"$iso\""
        }
        return updatedFm + rest
    }

    private fun isSameHighlightTarget(a: HighlightEntry, b: HighlightEntry): Boolean {
        if (a.paragraphNo > 0 && b.paragraphNo > 0 && a.paragraphNo == b.paragraphNo) {
            return true
        }
        return normalizeQuoteKey(a.quote) == normalizeQuoteKey(b.quote)
    }

    private fun normalizeQuoteKey(raw: String): String =
        raw.replace(Regex("""\s+"""), "").trim().lowercase(Locale.US)

    /** 将高亮与批注列表转为供离线搜索与引用问答使用的紧凑文本列表 */
    fun toSearchableHighlightStrings(entries: List<HighlightEntry>): List<String> =
        entries.map { entry ->
            buildString {
                append(entry.quote.replace(Regex("""\s+"""), " ").trim())
                if (entry.note.isNotBlank()) {
                    append("（批注：")
                    append(entry.note.replace(Regex("""\s+"""), " ").trim())
                    append("）")
                }
            }
        }.filter { it.isNotBlank() }

    /**
     * 读取文档对应的本地 `.meta.md` 中所有已保存的高亮与批注（互斥锁保护），
     * 重进 `.md` / `.docx` / 步骤卡笔记时调用以自动还原高亮与批注入口。
     */
    suspend fun readHighlightsForRecord(
        context: android.content.Context,
        record: DownloadEntity,
        smartFolders: SmartFolderRepository?,
        knowledgeDao: com.bx.xiutanmu.core.database.MediaKnowledgeDao? = null,
    ): List<HighlightEntry> = mutexFor(recordLockKey(record)).withLock {
        val sidecarName = sidecarFileNameFor(record.fileName)
        val existingMeta = readExistingSidecarText(context, record, sidecarName, smartFolders)
        val entries = parseHighlightsFromMetaMarkdown(existingMeta)
        if (entries.isNotEmpty() && knowledgeDao != null) {
            syncHighlightsToSearchIndex(record, entries, System.currentTimeMillis(), knowledgeDao)
        }
        entries
    }

    /**
     * 在互斥锁内原子新增或更新单条高亮与批注并写回同目录 `.meta.md`（绝不改动原正文），
     * 同时同步更新 Room `media_knowledge.summaryJson.highlights`（严格排除回收站与保险箱条目），
     * 返回更新后的最新高亮列表供阅读器即时刷新。
     */
    suspend fun upsertHighlightForRecord(
        context: android.content.Context,
        record: DownloadEntity,
        entry: HighlightEntry,
        smartFolders: SmartFolderRepository?,
        knowledgeDao: com.bx.xiutanmu.core.database.MediaKnowledgeDao? = null,
    ): Pair<String?, List<HighlightEntry>> = mutexFor(recordLockKey(record)).withLock {
        val sidecarName = sidecarFileNameFor(record.fileName)
        val existingMeta = readExistingSidecarText(context, record, sidecarName, smartFolders)
        val updatedMeta = upsertHighlightToMetaMarkdown(
            existingMeta = existingMeta,
            originalFileName = record.fileName,
            entry = entry,
            sourceUrl = record.url,
            sourceKey = record.sourceKey,
            folderPath = record.folderPath,
            tags = if (record.tag.isNotBlank()) listOf(record.tag) else emptyList(),
        )
        val writtenUri = writeSidecarTextLocked(context, record, sidecarName, updatedMeta, smartFolders)
        val latestEntries = parseHighlightsFromMetaMarkdown(updatedMeta)
        syncHighlightsToSearchIndex(record, latestEntries, entry.createdAtMs, knowledgeDao)
        writtenUri to latestEntries
    }

    /**
     * 在互斥锁内原子移除指定段落的高亮与批注并写回同目录 `.meta.md`，
     * 同步刷新离线搜索索引，返回最新高亮列表。
     */
    suspend fun removeHighlightForRecord(
        context: android.content.Context,
        record: DownloadEntity,
        paragraphNo: Int,
        quote: String? = null,
        smartFolders: SmartFolderRepository?,
        knowledgeDao: com.bx.xiutanmu.core.database.MediaKnowledgeDao? = null,
    ): Pair<String?, List<HighlightEntry>> = mutexFor(recordLockKey(record)).withLock {
        val nowMs = System.currentTimeMillis()
        val sidecarName = sidecarFileNameFor(record.fileName)
        val existingMeta = readExistingSidecarText(context, record, sidecarName, smartFolders)
        val updatedMeta = removeHighlightFromMetaMarkdown(
            existingMeta = existingMeta,
            originalFileName = record.fileName,
            paragraphNo = paragraphNo,
            quote = quote,
            updatedAtMs = nowMs,
        )
        val writtenUri = writeSidecarTextLocked(context, record, sidecarName, updatedMeta, smartFolders)
        val latestEntries = parseHighlightsFromMetaMarkdown(updatedMeta)
        syncHighlightsToSearchIndex(record, latestEntries, nowMs, knowledgeDao)
        writtenUri to latestEntries
    }

    /**
     * 读取已有同目录 `.meta.md`、原子追加新划线并覆写 `.meta.md`（严禁改动原正文 `.md`），
     * 同时同步更新 Room `media_knowledge.summaryJson` 中的 `highlights` 数组，确保库内检索立即可搜到。
     */
    suspend fun appendHighlightForRecord(
        context: android.content.Context,
        record: DownloadEntity,
        entry: HighlightEntry,
        smartFolders: SmartFolderRepository?,
        knowledgeDao: com.bx.xiutanmu.core.database.MediaKnowledgeDao? = null,
    ): String? = upsertHighlightForRecord(context, record, entry, smartFolders, knowledgeDao).first

    private suspend fun writeSidecarTextLocked(
        context: android.content.Context,
        record: DownloadEntity,
        sidecarName: String,
        updatedMeta: String,
        smartFolders: SmartFolderRepository?,
    ): String? {
        // 1. SAF 原件同目录优先
        val safTree = smartFolders?.getActiveSafTreeUri()
        if (safTree != null && record.folderPath.isNotBlank()) {
            val safUri = runCatching {
                smartFolders.writer.writeUtf8TextToSubfolder(
                    treeUri = safTree,
                    relativeSubfolder = record.folderPath,
                    desiredName = sidecarName,
                    mimeType = "text/markdown",
                    content = updatedMeta,
                    overwriteExisting = true,
                )?.uri?.toString()
            }.getOrNull()
            if (safUri != null) return safUri
        }

        // 2. 本地 file:// 原件同目录原子落盘
        val localFile = resolveLocalSidecarFile(record)
        if (localFile != null) {
            val localUri = runCatching {
                writeTextAtomically(localFile, updatedMeta)
                Uri.fromFile(localFile).toString()
            }.getOrNull()
            if (localUri != null) return localUri
        }

        // 3. 纯数据库笔记或无直写目录权限的条目，落盘至应用可见侧车目录（仍为标准 .meta.md，随时可读可迁）
        val fallbackFile = resolveAppSidecarFallbackFile(context, record)
        return runCatching {
            writeTextAtomically(fallbackFile, updatedMeta)
            Uri.fromFile(fallbackFile).toString()
        }.getOrNull()
    }

    private suspend fun syncHighlightsToSearchIndex(
        record: DownloadEntity,
        entries: List<HighlightEntry>,
        updatedAtMs: Long,
        knowledgeDao: com.bx.xiutanmu.core.database.MediaKnowledgeDao?,
    ) {
        if (knowledgeDao == null) return
        // 硬性隐私边界：保险箱与回收站条目严禁写入离线检索索引
        if (record.deletedAtMs > 0L || LibrarySearchEngine.isVaultRecord(record)) return
        runCatching {
            val cur = knowledgeDao.getByDownloadId(record.id)
            val obj = cur?.summaryJson?.trim()?.takeIf { it.startsWith("{") }
                ?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
                ?: org.json.JSONObject()
            val arr = org.json.JSONArray()
            toSearchableHighlightStrings(entries).forEach { arr.put(it) }
            obj.put("highlights", arr)
            knowledgeDao.upsert(
                com.bx.xiutanmu.core.database.MediaKnowledgeEntity(
                    downloadId = record.id,
                    transcript = cur?.transcript.orEmpty(),
                    summaryJson = obj.toString(),
                    sourceType = cur?.sourceType?.ifBlank { "highlight" } ?: "highlight",
                    updatedAt = updatedAtMs,
                ),
            )
        }
    }

    private fun resolveLocalSidecarFile(record: DownloadEntity): File? {
        val contentUri = record.contentUri?.takeIf { it.isNotBlank() } ?: return null
        val parsed = runCatching { Uri.parse(contentUri) }.getOrNull()
        val origFile = when {
            parsed?.scheme.equals("file", ignoreCase = true) -> parsed?.path?.let { File(it) }
            contentUri.startsWith("/") -> File(contentUri)
            else -> null
        } ?: return null
        val parent = origFile.parentFile ?: return null
        return File(parent, sidecarFileNameFor(origFile.name))
    }

    private fun resolveAppSidecarFallbackFile(context: android.content.Context, record: DownloadEntity): File {
        val dir = File(context.filesDir, "sidecars")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "rec_${record.id}_${sidecarFileNameFor(record.fileName)}")
    }

    private suspend fun readExistingSidecarText(
        context: android.content.Context,
        record: DownloadEntity,
        sidecarName: String,
        smartFolders: SmartFolderRepository?,
    ): String? {
        val safTree = smartFolders?.getActiveSafTreeUri()
        if (safTree != null && record.folderPath.isNotBlank()) {
            val fromSaf = runCatching {
                val resolver = context.contentResolver
                var docId = android.provider.DocumentsContract.getTreeDocumentId(safTree)
                val segments = record.folderPath.split('/').map { it.trim() }.filter { it.isNotBlank() }
                for (seg in segments) {
                    val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(safTree, docId)
                    var nextId: String? = null
                    resolver.query(
                        childrenUri,
                        arrayOf(
                            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        ),
                        null,
                        null,
                        null,
                    )?.use { c ->
                        while (c.moveToNext()) {
                            if (c.getString(1) == seg) {
                                nextId = c.getString(0)
                                break
                            }
                        }
                    }
                    docId = nextId ?: return@runCatching null
                }
                val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(safTree, docId)
                var targetId: String? = null
                resolver.query(
                    childrenUri,
                    arrayOf(
                        android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    ),
                    null,
                    null,
                    null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getString(1) == sidecarName) {
                            targetId = c.getString(0)
                            break
                        }
                    }
                }
                val docUri = targetId?.let { android.provider.DocumentsContract.buildDocumentUriUsingTree(safTree, it) }
                    ?: return@runCatching null
                resolver.openInputStream(docUri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            if (!fromSaf.isNullOrBlank()) return fromSaf
        }

        val localFile = resolveLocalSidecarFile(record)
        if (localFile != null && localFile.isFile) {
            val text = runCatching { localFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!text.isNullOrBlank()) return text
        }

        val fallbackFile = resolveAppSidecarFallbackFile(context, record)
        if (fallbackFile.isFile) {
            return runCatching { fallbackFile.readText(Charsets.UTF_8) }.getOrNull()
        }
        return null
    }

    private fun parseDateOnlyUtc(dateStr: String): Long? = runCatching {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        sdf.parse(dateStr)?.time
    }.getOrNull()

    private fun formatDateOnlyUtc(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }

    private fun cleanTagToken(raw: String): String =
        raw.replace('\u3000', ' ')
            .trim()
            .trimStart('#', '＃')
            .replace(Regex("""\s+"""), " ")
            .trim()
            .take(24)

    private fun normalizeTagKey(clean: String): String =
        clean.lowercase(Locale.US).replace(" ", "")

    private fun scoreSentence(sentence: String): Int {
        val lenScore = when (sentence.length) {
            in 18..72 -> 20
            in 10..17 -> 10
            in 73..110 -> 12
            else -> 4
        }
        val infoBonus = if (sentence.any { it.isDigit() } || sentence.contains('：') || sentence.contains(':')) 6 else 0
        return lenScore + infoBonus
    }

    private fun escapeYaml(raw: String): String =
        raw.replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\r", " ")
            .replace("\n", " ")

    private fun formatIsoUtc(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }
}
