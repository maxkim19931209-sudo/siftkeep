package com.bx.xiutanmu.core.storage

import android.content.Context
import android.net.Uri
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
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

/** 浏览器存入结果（含家人语气回执与可撤销凭据） */
data class BrowserSaveResult(
    val ok: Boolean,
    val message: String,
    val record: DownloadEntity? = null,
    val sidecarUri: String? = null,
    val canUndo: Boolean = false,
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
     * 将当前网页干净 Markdown 直通 [SafFolderWriter] 落盘，同步写入库索引与同目录 `.meta.md` 伴生层。
     * - 已授权 SAF 时走 `folder_rules` 规则子目录；未授权 SAF 时安全落盘应用私有 `web_articles/`；
     * - 返回家人语气回执与可撤销凭据。
     */
    suspend fun saveWebArticle(
        context: Context,
        sourceUrl: String,
        title: String,
        bodyText: String,
        readProgressPercent: Int,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        isEnglish: Boolean,
        candidateTags: List<String> = emptyList(),
    ): BrowserSaveResult = withContext(Dispatchers.IO) {
        val cleanBody = bodyText.trim()
        if (cleanBody.isEmpty()) {
            return@withContext BrowserSaveResult(
                ok = false,
                message = if (isEnglish) {
                    "Couldn't read article text on this page yet. Wait a second and try again."
                } else {
                    "这一页还没加载出正文内容，稍等一两秒再试试吧"
                },
            )
        }

        val now = System.currentTimeMillis()
        val detected = detectWebSource(sourceUrl)
        val matchedRule = smartFolders.getRule(detected.sourceKey)
        val safTree = smartFolders.getActiveSafTreeUri()
        val targetSubfolder = when {
            matchedRule != null -> SmartFolderEngine.resolveFinalSubfolder(matchedRule, "DOCUMENT")
            safTree != null -> if (isEnglish) "Inbox" else "收件箱"
            else -> ""
        }

        val safeStem = SmartFolderEngine.sanitizeSegment(title.ifBlank { detected.displayLabel(isEnglish) })
            .ifBlank { "article_$now" }
        val desiredFileName = "$safeStem.md"
        val markdown = buildCleanArticleMarkdown(title, sourceUrl, cleanBody, now)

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
                    overwriteExisting = false,
                ) ?: error("SAF 文件夹写入未返回文件地址")
                createdSafUri = safRes.uri
                Quad(safRes.uri.toString(), safRes.finalFileName, safRes.folderPath, safRes.copiedBytes)
            } else {
                val dir = File(context.filesDir, "web_articles").apply { mkdirs() }
                val existingNames = dir.list()?.toSet().orEmpty()
                val uniqueName = SmartFolderEngine.nextUniqueFileName(existingNames, desiredFileName)
                val outFile = File(dir, uniqueName)
                outFile.writeText(markdown, Charsets.UTF_8)
                createdLocalFile = outFile
                Quad(Uri.fromFile(outFile).toString(), uniqueName, "", outFile.length())
            }

            // 归一化受控标签（优先复用库内已有词表，上限 5）
            val existingVocab = runCatching { downloadDao.listExistingTags() }.getOrDefault(emptyList())
            val defaultSeeds = buildList {
                addAll(candidateTags)
                add(if (isEnglish) "Web" else "网页")
                extractNormalizedHost(sourceUrl)?.let { add(it) }
            }
            val controlledTags = SidecarMetadataWriter.normalizeAndCapTags(defaultSeeds, existingVocab)
            val primaryTag = controlledTags.firstOrNull().orEmpty()

            val entity = DownloadEntity(
                url = sourceUrl.trim(),
                fileName = finalName,
                mimeType = "text/markdown",
                kind = "DOCUMENT",
                status = DownloadStatus.DONE,
                totalBytes = byteCount,
                downloadedBytes = byteCount,
                contentUri = finalUriStr,
                createdAt = now,
                referer = sourceUrl.trim(),
                tag = primaryTag,
                lastPlayedAt = now,
                sourceKey = detected.sourceKey,
                folderPath = finalFolder,
                readProgressPercent = readProgressPercent.coerceIn(0, 100),
                isOfflineAvailable = true,
            )
            val insertedId = downloadDao.insert(entity)
            val savedEntity = entity.copy(id = insertedId)

            // 同步写入同目录可见 .meta.md 伴生层（离线/无 LLM 走抽取式摘要兜底）
            val extractive = SidecarMetadataWriter.buildExtractiveSummary(title, cleanBody)
            val sidecarUri = SidecarMetadataWriter.writeSidecarForRecord(
                record = savedEntity,
                meta = SidecarMetaDocument(
                    sourceFileName = finalName,
                    sourceUrl = sourceUrl.trim(),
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

            val receipt = buildSuccessReceipt(finalFolder, isEnglish)
            BrowserSaveResult(
                ok = true,
                message = receipt,
                record = savedEntity,
                sidecarUri = sidecarUri,
                canUndo = true,
            )
        } catch (t: Throwable) {
            // 失败自动回滚残留空文件，给出人话提示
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
