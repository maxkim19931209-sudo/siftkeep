package com.bx.xiutanmu.core.storage

import android.net.Uri
import com.bx.xiutanmu.core.database.DownloadEntity
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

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
     * 绝不修改原件；失败返回 null 不抛出影响主流程。
     */
    suspend fun writeSidecarForRecord(
        record: DownloadEntity,
        meta: SidecarMetaDocument,
        smartFolders: SmartFolderRepository?,
    ): String? {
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
            if (written != null) return written.uri.toString()
        }

        // 2. 若原件为本地 file:// 路径，则直接在原件同目录落盘可见的 <原件名>.meta.md
        val contentUri = record.contentUri?.takeIf { it.isNotBlank() } ?: return null
        val parsed = runCatching { Uri.parse(contentUri) }.getOrNull() ?: return null
        if (parsed.scheme.equals("file", ignoreCase = true)) {
            val origPath = parsed.path ?: return null
            val origFile = File(origPath)
            val parent = origFile.parentFile ?: return null
            if (!parent.exists()) parent.mkdirs()
            val sidecarFile = File(parent, sidecarFileNameFor(origFile.name))
            return runCatching {
                sidecarFile.writeText(content, Charsets.UTF_8)
                Uri.fromFile(sidecarFile).toString()
            }.getOrNull()
        }

        return null
    }

    /**
     * 永久删除回收站条目时，同步清理同目录 `<原件完整文件名>.meta.md` 伴生文件。
     * 仅在确认无其他记录引用同一原件后调用；失败静默返回 false 不抛异常。
     */
    suspend fun deleteSidecarForRecord(
        record: DownloadEntity,
        smartFolders: SmartFolderRepository?,
    ): Boolean {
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

        val contentUri = record.contentUri?.takeIf { it.isNotBlank() }
        if (!deleted && contentUri != null) {
            val parsed = runCatching { Uri.parse(contentUri) }.getOrNull()
            if (parsed?.scheme.equals("file", ignoreCase = true)) {
                val origFile = parsed?.path?.let { File(it) }
                val parent = origFile?.parentFile
                if (origFile != null && parent != null) {
                    val sidecarFile = File(parent, sidecarFileNameFor(origFile.name))
                    if (sidecarFile.isFile) {
                        deleted = runCatching { sidecarFile.delete() }.getOrDefault(false)
                    }
                }
            }
        }
        return deleted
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
