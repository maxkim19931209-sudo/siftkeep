package com.bx.xiutanmu.core.storage

import android.content.Context
import android.net.Uri
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeDao
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.download.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 浏览器重访微提示模型 */
data class WebRevisitHint(
    val sourceKey: String,
    val hostLabel: String,
    val savedCountForHost: Int,
    val currentPageOffline: Boolean,
    val lastReadPercent: Int,
    val latestRecordId: Long?,
)

/** 浏览器存入结果（含家人语气回执、重复标记与可撤销凭据） */
data class BrowserSaveResult(
    val ok: Boolean,
    val message: String,
    val record: DownloadEntity? = null,
    val sidecarUri: String? = null,
    val canUndo: Boolean = false,
    val isDuplicate: Boolean = false,
    val savedMarkdown: String = "",
)

/**
 * 浏览器直通 [SafFolderWriter] 桥梁（纯 Kotlin 规则逻辑可单测）：
 * 1. 域名确定性 `sourceKey`（剥离协议、端口、路径与 `www.` 前缀并小写；非法或 `file://` 兜底 `unknown_web`）；
 * 2. 网页正文清洗为干净 Markdown 并保留原文链接；
 * 3. 复用 `folder_rules` 规则记忆 + SAF 真实子目录写入（默认复制保留原件，严禁 `MANAGE_EXTERNAL_STORAGE`）；
 * 4. 同步生成同目录 `.meta.md` 伴生文件（离线/无 LLM 时走抽取式摘要兜底）；
 * 5. 重访微提示 + 家人语气回执 + 失败人话说明与可撤销回滚。
 */
object BrowserSaveBridge {

    const val SOURCE_UNKNOWN_WEB = "unknown_web"
    const val MIN_EFFECTIVE_ARTICLE_CHARS = 15

    /** 校验提取到的正文是否具备有效可读长度，防止把空页或残缺导航词静默落盘 */
    fun isEffectiveArticleBody(rawBody: String?): Boolean {
        val text = rawBody?.trim().orEmpty()
        if (text.isEmpty()) return false
        val meaningful = text.count { it.isLetterOrDigit() || it in '\u4E00'..'\u9FFF' }
        return meaningful >= MIN_EFFECTIVE_ARTICLE_CHARS
    }

    /**
     * 结合页面 h1（如章节名）与页面标题生成去重文件名主干，避免同书不同章节撞名。
     */
    fun buildArticleFileStem(
        pageTitle: String,
        headingH1: String,
        sourceUrl: String,
    ): String {
        val cleanH1 = headingH1.replace(Regex("""\s+"""), " ").trim()
        val cleanTitle = pageTitle.replace(Regex("""\s+"""), " ").trim()
        val combined = when {
            cleanH1.length in 2..48 && cleanTitle.isNotEmpty() && !cleanTitle.contains(cleanH1, ignoreCase = true) ->
                "$cleanH1 - $cleanTitle"
            cleanH1.length in 2..48 && cleanTitle.isEmpty() ->
                cleanH1
            cleanTitle.isNotEmpty() ->
                cleanTitle
            else ->
                extractNormalizedHost(sourceUrl) ?: "article"
        }
        return SmartFolderEngine.sanitizeSegment(combined).take(64).ifBlank { "article" }
    }

    /**
     * 确定性域名 `sourceKey`：
     * - 仅接受 `http://` / `https://`；
     * - 剥离协议、端口、路径、查询参数与 `www.` 前缀并小写；
     * - 非法链接、`file://`、`about:`、`javascript:` 等一律兜底返回 `unknown_web`。
     */
    fun normalizeWebSourceKey(rawUrl: String?): String {
        val host = extractNormalizedHost(rawUrl) ?: return SOURCE_UNKNOWN_WEB
        return "web_$host"
    }

    /** 提取归一化后的纯域名（无协议/端口/路径/`www.`，小写）；非法或非 http(s) 返回 null */
    fun extractNormalizedHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val rawHost = uri.host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: return null
        if (rawHost.isEmpty() || rawHost.any { it.isWhitespace() || it == '/' || it == '\\' }) return null
        val cleanHost = rawHost.removePrefix("www.").trim()
        if (cleanHost.isEmpty()) return null
        return cleanHost
    }

    /** 将浏览器 URL 转为对齐 `folder_rules` 的 [DetectedSource] */
    fun detectWebSource(rawUrl: String?): DetectedSource {
        val host = extractNormalizedHost(rawUrl)
        if (host == null) {
            return DetectedSource(
                sourceKey = SOURCE_UNKNOWN_WEB,
                labelZh = "网页",
                labelEn = "Web",
            )
        }
        return DetectedSource(
            sourceKey = "web_$host",
            labelZh = host,
            labelEn = host,
        )
    }

    /** 清洗网页正文并生成带原文链接的干净 Markdown */
    fun buildCleanArticleMarkdown(
        title: String,
        sourceUrl: String,
        bodyText: String,
        savedAtMs: Long = System.currentTimeMillis(),
    ): String {
        val safeTitle = title.trim().ifBlank { extractNormalizedHost(sourceUrl) ?: "网页正文" }
        val cleanBody = bodyText
            .replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("""[ \t]+\n"""), "\n")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        val iso = formatIsoUtc(savedAtMs)
        return buildString {
            appendLine("# $safeTitle")
            appendLine()
            if (sourceUrl.isNotBlank()) {
                appendLine("> 原文链接：[$sourceUrl]($sourceUrl)")
                appendLine("> 收存时间：$iso")
                appendLine()
            }
            if (cleanBody.isNotBlank()) {
                appendLine(cleanBody)
            }
        }.trimEnd() + "\n"
    }

    /** 规范化重访提示（查询同站已存条数、本页是否已离线及上次阅读位置） */
    suspend fun inspectRevisit(
        rawUrl: String,
        dao: DownloadDao,
    ): WebRevisitHint? = withContext(Dispatchers.IO) {
        val host = extractNormalizedHost(rawUrl) ?: return@withContext null
        val sourceKey = "web_$host"
        val sameHostItems = dao.listDoneBySourceKey(sourceKey)
            .filterNot { SidecarMetadataWriter.isSidecarFileName(it.fileName) }
        val exactPage = dao.findLatestDoneByUrl(rawUrl.trim())
        if (sameHostItems.isEmpty() && exactPage == null) return@withContext null
        WebRevisitHint(
            sourceKey = sourceKey,
            hostLabel = host,
            savedCountForHost = sameHostItems.size.coerceAtLeast(if (exactPage != null) 1 else 0),
            currentPageOffline = exactPage?.isOfflineAvailable == true,
            lastReadPercent = (exactPage?.readProgressPercent ?: 0).coerceIn(0, 100),
            latestRecordId = exactPage?.id ?: sameHostItems.firstOrNull()?.id,
        )
    }

    /**
     * 将当前网页干净 Markdown 直通 [SafFolderWriter] 落盘，同步写入库索引、知识正文缓存与同目录 `.meta.md` 伴生层。
     * - 空正文/过短正文严禁落盘，返回家人语气提示；
     * - 同 URL 已有离线记录且 [overwriteDuplicate] 为 false 时，不重复新建卡片，返回 `isDuplicate = true` 供查看或更新。
     */
    suspend fun saveWebArticle(
        context: Context,
        sourceUrl: String,
        title: String,
        headingH1: String = "",
        bodyText: String,
        readProgressPercent: Int,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        isEnglish: Boolean,
        knowledgeDao: MediaKnowledgeDao? = null,
        overwriteDuplicate: Boolean = false,
        candidateTags: List<String> = emptyList(),
    ): BrowserSaveResult = withContext(Dispatchers.IO) {
        val cleanBody = bodyText.trim()
        if (!isEffectiveArticleBody(cleanBody)) {
            return@withContext BrowserSaveResult(
                ok = false,
                message = if (isEnglish) {
                    "Couldn't read the main text on this page. Try browser reader view first."
                } else {
                    "这一页的正文没读出来，可以先试试浏览器阅读模式"
                },
            )
        }

        val normalizedUrl = sourceUrl.trim()
        val existingRecord = downloadDao.findLatestDoneByUrl(normalizedUrl)
        if (existingRecord != null && existingRecord.isOfflineAvailable && !overwriteDuplicate) {
            return@withContext BrowserSaveResult(
                ok = false,
                isDuplicate = true,
                record = existingRecord,
                message = if (isEnglish) {
                    "This page is already saved in your library"
                } else {
                    "这页已经存过啦"
                },
            )
        }

        val now = System.currentTimeMillis()
        val detected = detectWebSource(normalizedUrl)
        val matchedRule = smartFolders.getRule(detected.sourceKey)
        val safTree = smartFolders.getActiveSafTreeUri()
        val targetSubfolder = when {
            existingRecord != null && existingRecord.folderPath.isNotBlank() -> existingRecord.folderPath
            matchedRule != null -> SmartFolderEngine.resolveFinalSubfolder(matchedRule, "DOCUMENT")
            safTree != null -> if (isEnglish) "Inbox" else "收件箱"
            else -> ""
        }

        val displayTitle = buildArticleFileStem(title, headingH1, normalizedUrl)
        val desiredFileName = if (overwriteDuplicate && existingRecord != null && existingRecord.fileName.endsWith(".md", true)) {
            existingRecord.fileName
        } else {
            "$displayTitle.md"
        }
        val markdown = buildCleanArticleMarkdown(displayTitle, normalizedUrl, cleanBody, now)

        var createdSafUri: Uri? = null
        var createdLocalFile: File? = null
        try {
            val (finalUriStr, finalName, finalFolder, byteCount) = if (safTree != null && targetSubfolder.isNotBlank()) {
                val safRes = smartFolders.writer.writeUtf8TextToSubfolder(
                    treeUri = safTree,
                    relativeSubfolder = targetSubfolder,
                    desiredName = desiredFileName,
                    mimeType = "text/markdown",
                    content = markdown,
                    overwriteExisting = overwriteDuplicate && existingRecord != null,
                ) ?: error("SAF 文件夹写入未返回文件地址")
                if (!(overwriteDuplicate && existingRecord != null)) {
                    createdSafUri = safRes.uri
                }
                Quad(safRes.uri.toString(), safRes.finalFileName, safRes.folderPath, safRes.copiedBytes)
            } else {
                val dir = File(context.filesDir, "web_articles").apply { mkdirs() }
                val targetName = if (overwriteDuplicate && existingRecord != null) {
                    desiredFileName
                } else {
                    val existingNames = dir.list()?.toSet().orEmpty()
                    SmartFolderEngine.nextUniqueFileName(existingNames, desiredFileName)
                }
                val outFile = File(dir, targetName)
                outFile.writeText(markdown, Charsets.UTF_8)
                if (!(overwriteDuplicate && existingRecord != null)) {
                    createdLocalFile = outFile
                }
                Quad(Uri.fromFile(outFile).toString(), targetName, "", outFile.length())
            }

            // 归一化受控标签（优先复用库内已有词表，上限 5）
            val existingVocab = runCatching { downloadDao.listExistingTags() }.getOrDefault(emptyList())
            val defaultSeeds = buildList {
                addAll(candidateTags)
                add(if (isEnglish) "Web" else "网页")
                extractNormalizedHost(normalizedUrl)?.let { add(it) }
            }
            val controlledTags = SidecarMetadataWriter.normalizeAndCapTags(defaultSeeds, existingVocab)
            val primaryTag = controlledTags.firstOrNull().orEmpty()

            val savedEntity = if (overwriteDuplicate && existingRecord != null) {
                val updated = existingRecord.copy(
                    fileName = finalName,
                    totalBytes = byteCount,
                    downloadedBytes = byteCount,
                    contentUri = finalUriStr,
                    lastPlayedAt = now,
                    sourceKey = detected.sourceKey,
                    folderPath = finalFolder,
                    readProgressPercent = readProgressPercent.coerceIn(0, 100),
                    isOfflineAvailable = true,
                )
                downloadDao.update(updated)
                updated
            } else {
                val entity = DownloadEntity(
                    url = normalizedUrl,
                    fileName = finalName,
                    mimeType = "text/markdown",
                    kind = "DOCUMENT",
                    status = DownloadStatus.DONE,
                    totalBytes = byteCount,
                    downloadedBytes = byteCount,
                    contentUri = finalUriStr,
                    createdAt = now,
                    referer = normalizedUrl,
                    tag = primaryTag,
                    lastPlayedAt = now,
                    sourceKey = detected.sourceKey,
                    folderPath = finalFolder,
                    readProgressPercent = readProgressPercent.coerceIn(0, 100),
                    isOfflineAvailable = true,
                )
                val insertedId = downloadDao.insert(entity)
                entity.copy(id = insertedId)
            }

            // 同步写入本地知识正文缓存，保障库卡片摘要与预览秒开
            runCatching {
                knowledgeDao?.upsert(
                    MediaKnowledgeEntity(
                        downloadId = savedEntity.id,
                        transcript = markdown,
                        sourceType = "web_markdown",
                        updatedAt = now,
                    ),
                )
            }

            // 同步写入同目录可见 .meta.md 伴生层（离线/无 LLM 走抽取式摘要兜底）
            val extractive = SidecarMetadataWriter.buildExtractiveSummary(displayTitle, cleanBody)
            val sidecarUri = SidecarMetadataWriter.writeSidecarForRecord(
                record = savedEntity,
                meta = SidecarMetaDocument(
                    sourceFileName = finalName,
                    sourceUrl = normalizedUrl,
                    sourceKey = detected.sourceKey,
                    folderPath = finalFolder,
                    tags = controlledTags,
                    summaryMode = "extractive",
                    oneLiner = extractive.oneLiner,
                    bullets = extractive.bullets,
                    updatedAtMs = now,
                ),
                smartFolders = smartFolders,
            )

            val receipt = if (overwriteDuplicate && existingRecord != null) {
                if (isEnglish) "Updated offline copy in your library" else "已帮你更新这一页的离线正文啦"
            } else {
                buildSuccessReceipt(finalFolder, isEnglish)
            }
            BrowserSaveResult(
                ok = true,
                message = receipt,
                record = savedEntity,
                sidecarUri = sidecarUri,
                canUndo = !(overwriteDuplicate && existingRecord != null),
                savedMarkdown = markdown,
            )
        } catch (t: Throwable) {
            createdSafUri?.let { runCatching { smartFolders.writer.deleteDocumentUri(it) } }
            createdLocalFile?.let { runCatching { it.delete() } }
            BrowserSaveResult(
                ok = false,
                message = buildFailureReceipt(t, isEnglish),
                canUndo = false,
            )
        }
    }

    /** 撤销刚刚存入的网页正文及其同目录伴生 `.meta.md` */
    suspend fun undoSavedArticle(
        result: BrowserSaveResult,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
    ): Boolean = withContext(Dispatchers.IO) {
        val rec = result.record ?: return@withContext false
        runCatching { downloadDao.delete(rec.id) }
        deleteStoredUri(rec.contentUri, smartFolders.writer)
        deleteStoredUri(result.sidecarUri, smartFolders.writer)
        true
    }

    /** 家人语气成功回执 */
    fun buildSuccessReceipt(folderPath: String, isEnglish: Boolean): String = when {
        folderPath.isNotBlank() && isEnglish -> "Saved to \"$folderPath\" — ready offline anytime"
        folderPath.isNotBlank() -> "帮你收进「$folderPath」啦，断网也能随时翻看"
        isEnglish -> "Saved to your Siftkeep library — ready offline anytime"
        else -> "帮你收进澄镜库啦，断网也能随时翻看"
    }

    /** 人话失败回执（不暴露英文堆栈） */
    fun buildFailureReceipt(error: Throwable?, isEnglish: Boolean): String {
        val raw = error?.message.orEmpty()
        val isPerm = raw.contains("permission", true) || raw.contains("SecurityException", true)
        return when {
            isPerm && isEnglish -> "Folder permission expired. Re-select your Siftkeep folder in Settings and try again."
            isPerm -> "文件夹授权好像过期了，去设置里重新选一下澄镜目录再试就行"
            isEnglish -> "Couldn't save this page right now. Nothing was changed — feel free to try again."
            else -> "这次没存下来，原文件没有受影响，你可以稍后再试一次"
        }
    }

    private suspend fun deleteStoredUri(uriStr: String?, writer: SafFolderWriter) {
        val raw = uriStr?.trim().orEmpty()
        if (raw.isEmpty()) return
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return
        if (uri.scheme.equals("file", ignoreCase = true)) {
            uri.path?.let { runCatching { File(it).delete() } }
        } else {
            writer.deleteDocumentUri(uri)
        }
    }

    private data class Quad(
        val uri: String,
        val name: String,
        val folder: String,
        val bytes: Long,
    )

    private fun formatIsoUtc(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }
}
