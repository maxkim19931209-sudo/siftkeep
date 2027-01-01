package com.bx.xiutanmu.core.download

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.WebHeaders
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaFtsDao
import com.bx.xiutanmu.core.database.MediaFtsEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeDao
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.sniffer.MediaClassifier
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.SniffedMedia
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** 下载请求 */
data class DownloadRequest(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val kind: MediaKind,
    val referer: String? = null,
    val isHls: Boolean = false,
    /** 并发线程上限（1 / 3 / 5，默认 3） */
    val maxThreads: Int = 3,
    /** 仅 Wi-Fi 下载 */
    val wifiOnly: Boolean = false,
    /** 下载 .mp4 完成后自动提取纯音频 .m4a */
    val autoExtractAudio: Boolean = false,
    /** 页面抓取到的封面 URL（入库时缓存到本地，供音频/视频网格展示） */
    val coverUrl: String? = null,
    /** 与网页一致的 UA / Referer / Cookie，只为保持同一会话，不做任何鉴权绕过 */
    val headers: Map<String, String> = emptyMap(),
)

/** 实时进度（仅内存，供 UI 与前台服务通知共用） */
data class DownloadProgress(
    val downloaded: Long,
    val total: Long,
    val bytesPerSecond: Long,
    val threads: Int,
    val completedSegments: Int = 0,
    val totalSegments: Int = 0,
    val isHls: Boolean = false,
)

object DownloadStatus {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val PAUSED = "PAUSED"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    const val CANCELED = "CANCELED"
}

/**
 * 持久化单/多线程 HTTP 下载器 + HLS（`.m3u8`）分片下载合并器。
 *
 * 特性：
 * - 支持暂停与进程被杀后断点续传（HTTP Range 分段元数据落盘至 `.ranges`，HLS 已完成分片落盘至 `hls_<id>/`）；
 * - 有活跃任务时自动拉起 [DownloadForegroundService] 保持后台运行并展示进度通知；
 * - 完成后流式写入 MediaStore 并调用 `scanFile()`，再清理临时文件。
 */
class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
    private val http: OkHttpClient,
    private val writer: MediaStoreWriter,
    private val webHeaders: WebHeaders,
    private val scope: CoroutineScope,
    private val thumbnails: ThumbnailCache? = null,
    private val companionTrackProvider: ((pageUrl: String?, needAudio: Boolean, excludeUrl: String) -> SniffedMedia?)? = null,
    private val knowledgeDao: MediaKnowledgeDao? = null,
    private val ftsDao: MediaFtsDao? = null,
    private val smartFolders: com.bx.xiutanmu.core.storage.SmartFolderRepository? = null,
    private val archiveHints: ArchiveHintProvider? = null,
    private val archiveLanguage: com.bx.xiutanmu.core.resources.DownloadArchiveLanguage? = null,
) {
    val records: Flow<List<DownloadEntity>> = dao.observeAll()
    /** v11 回收站：已软删除且待 30 天清理的记录流 */
    val trashedRecords: Flow<List<DownloadEntity>> = dao.observeTrashed()

    private val _progress = MutableStateFlow<Map<Long, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, DownloadProgress>> = _progress.asStateFlow()

    private val _activeCount = MutableStateFlow(0)
    /** 当前活跃（运行中）的任务数，用于驱动前台服务启停 */
    val activeCount: StateFlow<Int> = _activeCount.asStateFlow()

    private val _completedEvents = MutableSharedFlow<DownloadEntity>(extraBufferCapacity = 4)
    /** 下载完成事件（用于顶部轻提示「已存入库 · 打开」） */
    val completedEvents: SharedFlow<DownloadEntity> = _completedEvents.asSharedFlow()

    private val _duplicateEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** 重复任务拦截提示事件（避免反复保存同一文件） */
    val duplicateEvents: SharedFlow<String> = _duplicateEvents.asSharedFlow()

    private val hlsDownloader = HlsDownloader(http, writer)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val pauseFlags = ConcurrentHashMap.newKeySet<Long>()

    init {
        scope.launch(Dispatchers.IO) {
            // 进程被杀后：保留未完成任务的临时文件，将其状态置为 PAUSED 以便用户一键续传
            dao.markInterruptedAsPaused()
            val keepIds = dao.getRetainableTempIds().toHashSet()
            cleanupOrphanTemps(keepIds)
            // v11 回收站：启动时静默清理超过 30 天的过期条目及无引用文件
            runCatching { pruneExpiredTrash() }
        }
    }

    /** 加入下载队列并立即启动（内置去重保护：已在队列中或已入库时跳过并提示） */
    fun enqueue(req: DownloadRequest, allowDuplicate: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            if (!allowDuplicate) {
                val dup = dao.findDuplicateActiveOrDone(req.url, req.fileName, req.referer)
                if (dup != null) {
                    val tip = if (dup.status == DownloadStatus.DONE) {
                        context.getString(R.string.coreui_dl_dup_in_library, dup.fileName)
                    } else {
                        context.getString(R.string.coreui_dl_dup_in_queue, dup.fileName)
                    }
                    _duplicateEvents.tryEmit(tip)
                    return@launch
                }
            }
            val isHls = req.isHls || (req.kind == MediaKind.STREAM && MediaClassifier.isM3u8(req.url, req.mimeType))
            val id = dao.insert(
                DownloadEntity(
                    url = req.url,
                    fileName = req.fileName,
                    mimeType = req.mimeType,
                    kind = req.kind.name,
                    status = DownloadStatus.QUEUED,
                    referer = req.referer,
                    isHls = isHls,
                ),
            )
            startJob(id, req.copy(isHls = isHls))
        }
    }

    /**
     * 通过 yt-dlp + ffmpeg 下载并合并网页视频（如 B 站 DASH / YouTube / 抖音），
     * 完成后执行真实音视频轨双向校验，并缓存真实封面图；
     * 若遇需要新鲜 Cookie / 风控且提供了 [webViewFallback]，自动切入已登录 WebView 会话直链兜底，与手动保存共用同一套 Cookie/UA/Referer。
     */
    fun enqueueYtDlpDownload(
        pageUrl: String,
        titleHint: String?,
        audioOnly: Boolean,
        userAgent: String? = null,
        allowDuplicate: Boolean = false,
        webViewFallback: (suspend (String) -> Pair<String, String?>?)? = null,
    ) {
        scope.launch(Dispatchers.IO) {
            val ext = if (audioOnly) "m4a" else "mp4"
            val initialName = TitleCleaner.toFileName(titleHint, ext, "siftkeep.$ext")
            if (!allowDuplicate) {
                val dup = dao.findDuplicateActiveOrDone(pageUrl, initialName, pageUrl)
                if (dup != null) {
                    val tip = if (dup.status == DownloadStatus.DONE) {
                        context.getString(R.string.coreui_dl_dup_in_library, dup.fileName)
                    } else {
                        context.getString(R.string.coreui_dl_dup_in_queue, dup.fileName)
                    }
                    _duplicateEvents.tryEmit(tip)
                    return@launch
                }
            }
            val kind = if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO
            val id = dao.insert(
                DownloadEntity(
                    url = pageUrl,
                    fileName = initialName,
                    mimeType = if (audioOnly) "audio/mp4" else "video/mp4",
                    kind = kind.name,
                    status = DownloadStatus.RUNNING,
                    referer = pageUrl,
                ),
            )
            val job = scope.launch(Dispatchers.IO) {
                val workDir = File(context.cacheDir, "ytdlp_job_$id")
                try {
                    runCatching { android.webkit.CookieManager.getInstance().flush() }
                    val ytdlpRes = YtDlpBridge.downloadMediaToFile(
                        context = context,
                        url = pageUrl,
                        workDir = workDir,
                        audioOnly = audioOnly,
                        userAgent = userAgent,
                    )
                    if (ytdlpRes.isFailure && webViewFallback != null) {
                        val errMsg = ytdlpRes.exceptionOrNull()?.message.orEmpty().lowercase()
                        val isAuthOrCookieErr = errMsg.contains("cookie") || errMsg.contains("fresh") ||
                            errMsg.contains("login") || errMsg.contains("sign") || errMsg.contains("403") ||
                            errMsg.contains("douyin") || errMsg.contains("风控")
                        if (isAuthOrCookieErr) {
                            val fallback = runCatching { webViewFallback(pageUrl) }.getOrNull()
                            if (fallback != null && fallback.first.startsWith("http")) {
                                val (directUrl, coverUrl) = fallback
                                val directReq = DownloadRequest(
                                    url = directUrl,
                                    fileName = initialName,
                                    mimeType = if (audioOnly) "audio/mp4" else "video/mp4",
                                    kind = kind,
                                    referer = pageUrl,
                                    isHls = directUrl.contains(".m3u8", true),
                                    coverUrl = coverUrl,
                                    headers = webHeaders.forUrl(directUrl, pageUrl, userAgent),
                                )
                                runTask(id, directReq)
                                return@launch
                            }
                        }
                    }
                    val dl = ytdlpRes.getOrThrow()
                    val tracks = inspectMediaTracks(dl.file)
                    val valid = when (kind) {
                        MediaKind.AUDIO -> tracks.hasAudio && tracks.durationMs > 0L
                        MediaKind.VIDEO -> tracks.hasVideo && tracks.hasAudio && tracks.durationMs > 0L
                        else -> tracks.durationMs > 0L
                    }
                    if (!valid) {
                        // 允许确实无声轨的静音短视频仅在有画面且时长>0时保留，但拒绝纯音频伪装视频
                        if (kind == MediaKind.VIDEO && (!tracks.hasVideo || tracks.durationMs <= 0L)) {
                            throw IOException(context.getString(R.string.coreui_dl_err_no_video_track))
                        }
                        if (tracks.durationMs <= 0L) {
                            throw IOException(context.getString(R.string.coreui_dl_err_no_valid_track))
                        }
                    }
                    val finalExt = dl.file.extension.lowercase().ifBlank { ext }
                    // 若传入 titleHint 为空或形如裸 BV 号/视频 ID，优先用 yt-dlp 实际解析的真实标题覆盖，严禁把 BV 号写死入库
                    val preferredTitle = when {
                        !YtDlpBridge.isBareVideoIdTitle(dl.title) && YtDlpBridge.isBareVideoIdTitle(titleHint) -> dl.title
                        !titleHint.isNullOrBlank() && !YtDlpBridge.isBareVideoIdTitle(titleHint) -> titleHint
                        dl.title.isNotBlank() -> dl.title
                        else -> titleHint
                    }
                    val finalName = TitleCleaner.toFileName(preferredTitle, finalExt, initialName)
                    val autoMeta = resolveAutoArchiveMeta(finalName, dl.mimeType, kind.name, pageUrl)
                    val published = writer.publishFile(dl.file, finalName, dl.mimeType, kind, autoMeta?.first)
                    val size = dl.file.length()
                    dl.coverUrl?.let { cover ->
                        runCatching { thumbnails?.cacheRemoteCover(id, cover) }
                    }
                    updateRecord(id) {
                        it.copy(
                            status = DownloadStatus.DONE,
                            fileName = finalName,
                            mimeType = dl.mimeType,
                            downloadedBytes = size,
                            totalBytes = size,
                            durationMs = tracks.durationMs,
                            contentUri = published.uri.toString(),
                            folderPath = autoMeta?.first ?: it.folderPath,
                            tag = it.tag.ifBlank { autoMeta?.second.orEmpty() },
                            error = null,
                        )
                    }
                    dao.getById(id)?.let { doneEntity ->
                        _completedEvents.tryEmit(doneEntity)
                    }
                } catch (e: CancellationException) {
                    updateRecord(id) { it.copy(status = DownloadStatus.CANCELED, error = context.getString(R.string.coreui_task_status_canceled)) }
                } catch (e: Throwable) {
                    val reason = e.message ?: e.javaClass.simpleName
                    DiagnosticsLog.recordRuntimeError("download_ytdlp", pageUrl, reason)
                    val isEn = context.resources.configuration.locales[0]?.language != "zh"
                    val friendly = com.bx.xiutanmu.core.diagnostics.ErrorFormatter.toUserMessage(reason, isEnglish = isEn)
                    updateRecord(id) { it.copy(status = DownloadStatus.FAILED, error = friendly) }
                } finally {
                    workDir.deleteRecursively()
                }
            }
            jobs[id] = job
            _activeCount.value = jobs.size
            DownloadForegroundService.start(context)
            job.invokeOnCompletion {
                jobs.remove(id)
                _activeCount.value = jobs.size
            }
        }
    }

    /** 暂停任务（保留临时文件与分段进度，可随时恢复续传） */
    fun pause(id: Long) {
        pauseFlags.add(id)
        jobs[id]?.cancel()
    }

    /** 恢复/重试已暂停或失败的任务（进程重启后同样可用） */
    fun resume(id: Long) {
        if (jobs.containsKey(id)) return
        scope.launch(Dispatchers.IO) {
            val entity = dao.getById(id) ?: return@launch
            if (entity.status == DownloadStatus.DONE) return@launch
            val kind = runCatching { MediaKind.valueOf(entity.kind) }.getOrDefault(MediaKind.FILE)
            val req = DownloadRequest(
                url = entity.url,
                fileName = entity.fileName,
                mimeType = entity.mimeType,
                kind = kind,
                referer = entity.referer,
                isHls = entity.isHls,
                headers = webHeaders.forUrl(entity.url, entity.referer),
            )
            updateRecord(id) { it.copy(status = DownloadStatus.QUEUED, error = null) }
            startJob(id, req)
        }
    }

    /** 仅更新库索引的显示标题（绝不改磁盘原文件） */
    fun updateDisplayTitle(id: Long, title: String) {
        val clean = title.trim()
        if (clean.isEmpty()) return
        scope.launch(Dispatchers.IO) { dao.updateDisplayTitle(id, clean) }
    }

    /** 取消任务并删除临时文件 */
    fun cancel(id: Long) {
        pauseFlags.remove(id)
        val running = jobs[id]
        if (running != null) {
            running.cancel()
        } else {
            scope.launch(Dispatchers.IO) {
                deleteTempFor(id)
                updateRecord(id) { it.copy(status = DownloadStatus.CANCELED, error = null) }
            }
        }
    }

    /** 软删除单条记录：移入 30 天回收站，保留同目录原件与 `.meta.md` */
    fun moveToTrash(id: Long, deletedAtMs: Long = System.currentTimeMillis()) {
        moveToTrash(listOf(id), deletedAtMs)
    }

    /** 批量软删除：移入 30 天回收站，保留同目录原件与 `.meta.md` */
    fun moveToTrash(ids: List<Long>, deletedAtMs: Long = System.currentTimeMillis()) {
        if (ids.isEmpty()) return
        ids.forEach { id ->
            pauseFlags.remove(id)
            jobs[id]?.cancel()
        }
        scope.launch(Dispatchers.IO) {
            dao.moveToTrash(ids, deletedAtMs)
        }
    }

    /** 从回收站恢复（撤销删除或单条恢复） */
    fun restoreFromTrash(ids: List<Long>) {
        if (ids.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            dao.restoreFromTrash(ids)
        }
    }

    /** 彻底删除回收站中的指定记录，并同步清理无其他记录引用的本地/SAF 文件及同目录 `.meta.md` */
    suspend fun permanentlyDeleteRecords(records: List<DownloadEntity>): Int = withContext(Dispatchers.IO) {
        if (records.isEmpty()) return@withContext 0
        val ids = records.map { it.id }
        ids.forEach { id ->
            pauseFlags.remove(id)
            jobs[id]?.cancel()
            deleteTempFor(id)
        }
        for (rec in records) {
            val uriStr = rec.contentUri?.takeIf { it.isNotBlank() }
            val hasOtherRef = if (uriStr != null) {
                runCatching { dao.countOtherReferences(uriStr, ids) > 0 }.getOrDefault(true)
            } else {
                false
            }
            if (!hasOtherRef) {
                if (uriStr != null) {
                    val parsed = runCatching { Uri.parse(uriStr) }.getOrNull()
                    if (parsed != null) {
                        when {
                            parsed.scheme.equals("file", ignoreCase = true) -> {
                                parsed.path?.let { p -> runCatching { File(p).delete() } }
                            }
                            parsed.scheme.equals("content", ignoreCase = true) -> {
                                // 仅清理 SAF 文档（位于用户授权的 Siftkeep 目录下）或应用私有文件，绝不越权删公共相册
                                val isSafDoc = runCatching {
                                    android.provider.DocumentsContract.isDocumentUri(context, parsed)
                                }.getOrDefault(false)
                                if (isSafDoc) {
                                    runCatching { smartFolders?.writer?.deleteDocumentUri(parsed) }
                                }
                            }
                        }
                    }
                }
                runCatching {
                    com.bx.xiutanmu.core.storage.SidecarMetadataWriter.deleteSidecarForRecord(rec, smartFolders)
                }
            }
            runCatching { knowledgeDao?.deleteByDownloadId(rec.id) }
            runCatching { ftsDao?.deleteByDownloadId(rec.id) }
        }
        dao.deleteByIds(ids)
        ids.size
    }

    /** 一键清空回收站 */
    suspend fun emptyTrash(): Int = withContext(Dispatchers.IO) {
        val trashed = dao.listTrashed()
        permanentlyDeleteRecords(trashed)
    }

    /** 启动静默清理：删除回收站中超过 30 天的过期条目及其无引用文件与 sidecar */
    suspend fun pruneExpiredTrash(nowMs: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val cutoff = com.bx.xiutanmu.core.storage.RecycleBinPolicy.expiredCutoffMs(nowMs)
        val expired = dao.listExpiredTrash(cutoff)
        permanentlyDeleteRecords(expired)
    }

    fun deleteRecord(id: Long) {
        pauseFlags.remove(id)
        jobs[id]?.cancel()
        scope.launch(Dispatchers.IO) {
            deleteTempFor(id)
            dao.delete(id)
        }
    }

    /** 批量移出库（仅移除数据库记录，不删除系统相册/媒体库原文件） */
    fun removeRecords(ids: List<Long>) {
        if (ids.isEmpty()) return
        scope.launch(Dispatchers.IO) { dao.deleteByIds(ids) }
    }

    fun toggleFavorite(id: Long, favorite: Boolean) {
        scope.launch(Dispatchers.IO) { dao.setFavorite(id, favorite) }
    }

    fun setTag(ids: List<Long>, tag: String) {
        if (ids.isEmpty()) return
        scope.launch(Dispatchers.IO) { dao.setTag(ids, tag.trim().take(20)) }
    }

    private fun startJob(id: Long, req: DownloadRequest) {
        pauseFlags.remove(id)
        val job = scope.launch(Dispatchers.IO) { runTask(id, req) }
        jobs[id] = job
        _activeCount.value = jobs.size
        DownloadForegroundService.start(context)
        job.invokeOnCompletion {
            jobs.remove(id)
            _activeCount.value = jobs.size
        }
    }

    private suspend fun runTask(id: Long, req: DownloadRequest) {
        val downloaded = AtomicLong(0)
        val completedSegs = AtomicInteger(0)
        val totalSegs = AtomicInteger(0)
        var total = -1L
        var threads = 1
        var reporter: Job? = null

        try {
            if (req.isHls) {
                threads = HlsDownloader.CONCURRENT_SEGMENTS
                updateRecord(id) {
                    it.copy(status = DownloadStatus.RUNNING, threads = threads, isHls = true, error = null)
                }
                reporter = scope.launch {
                    report(id, downloaded, { -1L }, threads, isHls = true, completedSegs = completedSegs, totalSegs = totalSegs)
                }
                val hlsDir = hlsDirFor(id)
                val result = hlsDownloader.downloadAndMerge(
                    m3u8Url = req.url,
                    baseFileName = req.fileName,
                    headers = req.headers,
                    workDir = hlsDir,
                    downloadedBytesCounter = downloaded,
                ) { done, all ->
                    completedSegs.set(done)
                    totalSegs.set(all)
                }
                hlsDir.deleteRecursively()
                updateRecord(id) {
                    it.copy(
                        status = DownloadStatus.DONE,
                        fileName = result.fileName,
                        mimeType = result.mimeType,
                        downloadedBytes = result.totalBytes,
                        totalBytes = result.totalBytes,
                        totalSegments = result.totalSegments,
                        completedSegments = result.totalSegments,
                        contentUri = result.published.uri.toString(),
                        error = null,
                    )
                }
            } else {
                val part = partFileFor(id)
                val rangeMeta = rangeMetaFileFor(id)
                val probe = probe(req)
                total = probe.total
                val canResumeSegmented = probe.rangeSupported && total >= MULTI_THREAD_THRESHOLD
                val cap = req.maxThreads.coerceIn(1, 5)
                threads = if (canResumeSegmented && cap > 1) {
                    (total / SEGMENT_TARGET).toInt().coerceIn(2, cap)
                } else {
                    1
                }
                updateRecord(id) {
                    it.copy(
                        status = DownloadStatus.RUNNING,
                        totalBytes = total,
                        threads = threads,
                        supportsRange = probe.rangeSupported,
                        error = null,
                    )
                }
                reporter = scope.launch {
                    report(id, downloaded, { total }, threads, isHls = false, completedSegs = completedSegs, totalSegs = totalSegs)
                }

                if (threads > 1) {
                    downloadSegmentedResumable(req, part, rangeMeta, total, threads, downloaded)
                } else {
                    total = downloadSingleResumable(req, part, total, probe.rangeSupported, downloaded)
                }

                // 严格拒绝 0 字节文件写入成功状态
                if (!part.exists() || part.length() <= 0L) {
                    part.delete()
                    rangeMeta.delete()
                    DiagnosticsLog.recordRuntimeError(
                        "download_verify",
                        DownloadNetworkPolicy.sanitizeUrlForLog(req.url),
                        "empty downloaded file (0 bytes)",
                    )
                    throw IOException(context.getString(R.string.coreui_dl_err_empty_body))
                }

                val headBytes = runCatching {
                    part.inputStream().use { inp ->
                        val buf = ByteArray(256)
                        val n = inp.read(buf)
                        if (n > 0) buf.copyOf(n) else ByteArray(0)
                    }
                }.getOrNull()
                val payloadCheck = DownloadNetworkPolicy.evaluateResponsePayload(
                    statusCode = probe.statusCode,
                    contentType = probe.contentType,
                    headBytes = headBytes,
                    kind = req.kind,
                )
                if (!payloadCheck.accepted) {
                    part.delete()
                    rangeMeta.delete()
                    DiagnosticsLog.recordRuntimeError(
                        "download_verify",
                        DownloadNetworkPolicy.sanitizeUrlForLog(req.url),
                        "rejected payload magic=${payloadCheck.magicKind}, content-type=${probe.contentType}, http=${probe.statusCode}, finalHost=${probe.finalHost}",
                    )
                    val isEnNow = context.resources.configuration.locales[0]?.language != "zh"
                    val msg = (if (isEnNow) payloadCheck.rejectReasonEn else payloadCheck.rejectReasonZh)
                        ?: context.getString(R.string.coreui_dl_err_not_media, probe.statusCode, probe.contentType.orEmpty(), probe.finalHost)
                    throw IOException(msg)
                }
                val mime = payloadCheck.inferredMime ?: resolveMime(req, probe.contentType)
                var verifiedDurationMs = 0L
                var finalPartFile = part
                var extraTempDir: File? = null
                if (req.kind == MediaKind.VIDEO || req.kind == MediaKind.AUDIO) {
                    var tracks = inspectMediaTracks(part)
                    if (tracks.durationMs <= 0L || (!tracks.hasVideo && !tracks.hasAudio)) {
                        part.delete()
                        rangeMeta.delete()
                        DiagnosticsLog.recordRuntimeError("download_verify", req.url, "invalid media track or duration=0")
                        throw IOException(context.getString(R.string.coreui_dl_err_fake_media))
                    }
                    // 双向 DASH 缺轨校验：用户保存视频却只拿到纯视频（无声）或纯音频（无画面）时，自动合并同页互补轨或回退 yt-dlp 合并
                    if (req.kind == MediaKind.VIDEO && (!tracks.hasVideo || !tracks.hasAudio)) {
                        val needAudio = !tracks.hasAudio
                        val mergeDir = File(context.cacheDir, "dash_merge_$id").apply { mkdirs() }
                        extraTempDir = mergeDir
                        var repaired: File? = null
                        val failReasons = mutableListOf<String>()

                        // 优先尝试 1：查找同页互补音/视频轨并用内置 ffmpeg（含完整 LD_LIBRARY_PATH）无损合并
                        val companion = companionTrackProvider?.invoke(req.referer, needAudio, req.url)
                        if (companion != null) {
                            val compFile = File(mergeDir, "companion.part")
                            val compRes = runCatching {
                                val cReq = Request.Builder().url(companion.url).apply {
                                    webHeaders.forUrl(companion.url, req.referer).forEach { (k, v) -> header(k, v) }
                                }.build()
                                http.newCall(cReq).execute().use { resp ->
                                    if (!resp.isSuccessful) error(context.getString(R.string.coreui_dl_err_companion_http, resp.code))
                                    resp.body?.byteStream()?.use { inp ->
                                        compFile.outputStream().use { out -> inp.copyTo(out) }
                                    }
                                }
                                if (!compFile.exists() || compFile.length() <= 4096L) error(context.getString(R.string.coreui_dl_err_companion_empty))
                            }
                            if (compRes.isSuccess) {
                                val videoSrc = if (needAudio) part else compFile
                                val audioSrc = if (needAudio) compFile else part
                                val mergedOut = File(mergeDir, "merged.mp4")
                                val muxRes = YtDlpBridge.muxVideoAndAudio(context, videoSrc, audioSrc, mergedOut)
                                if (muxRes.isSuccess) {
                                    val muxed = muxRes.getOrThrow()
                                    val mTracks = inspectMediaTracks(muxed)
                                    if (mTracks.hasVideo && mTracks.hasAudio && mTracks.durationMs > 0L) {
                                        repaired = muxed
                                        tracks = mTracks
                                    } else {
                                        failReasons += context.getString(R.string.coreui_dl_err_mux_incomplete)
                                    }
                                } else {
                                    failReasons += context.getString(R.string.coreui_dl_err_mux_failed, muxRes.exceptionOrNull()?.message.orEmpty().take(80))
                                }
                            } else {
                                failReasons += context.getString(R.string.coreui_dl_err_companion_failed, compRes.exceptionOrNull()?.message.orEmpty().take(60))
                            }
                        } else {
                            failReasons += context.getString(if (needAudio) R.string.coreui_dl_err_no_companion_audio else R.string.coreui_dl_err_no_companion_video)
                        }

                        // 优先尝试 2：同页未配对成功且存在原网页 URL 时，回退 yt-dlp + ffmpeg 合并下载完整视频
                        if (repaired == null && !req.referer.isNullOrBlank() && req.referer.startsWith("http")) {
                            val ytdlpDir = File(mergeDir, "ytdlp").apply { mkdirs() }
                            val fbRes = YtDlpBridge.downloadMediaToFile(context, req.referer, ytdlpDir, audioOnly = false)
                            if (fbRes.isSuccess) {
                                val fallback = fbRes.getOrThrow()
                                val fTracks = inspectMediaTracks(fallback.file)
                                if (fTracks.hasVideo && fTracks.hasAudio && fTracks.durationMs > 0L) {
                                    repaired = fallback.file
                                    tracks = fTracks
                                } else {
                                    failReasons += context.getString(R.string.coreui_dl_err_ytdlp_incomplete)
                                }
                            } else {
                                failReasons += context.getString(R.string.coreui_dl_err_ytdlp_failed, fbRes.exceptionOrNull()?.message.orEmpty().take(80))
                            }
                        }

                        if (repaired != null) {
                            finalPartFile = repaired
                        } else {
                            // 禁止静默吞错或落盘无声/无画半成品，写入具体失败原因至任务状态
                            part.delete()
                            rangeMeta.delete()
                            mergeDir.deleteRecursively()
                            val missingDesc = context.getString(if (!tracks.hasVideo) R.string.coreui_dl_err_missing_video else R.string.coreui_dl_err_missing_audio)
                            val detail = failReasons.joinToString("; ").ifBlank { context.getString(R.string.coreui_dl_err_auto_merge_failed) }
                            DiagnosticsLog.recordRuntimeError("download_dash", req.url, "$missingDesc: $detail")
                            throw IOException(context.getString(R.string.coreui_dl_err_dash_merge_failed, missingDesc, detail))
                        }
                    }
                    verifiedDurationMs = tracks.durationMs
                }
                val finalMime = DownloadAutoClassifier.canonicalMime(req.fileName, mime)
                val autoMeta = resolveAutoArchiveMeta(req.fileName, finalMime, req.kind.name, req.referer)
                val published = writer.publishFile(finalPartFile, req.fileName, finalMime, req.kind, autoMeta?.first)
                val finalSize = finalPartFile.length().takeIf { it > 0L } ?: downloaded.get()
                part.delete()
                rangeMeta.delete()
                extraTempDir?.deleteRecursively()
                req.coverUrl?.let { url ->
                    scope.launch(Dispatchers.IO) { thumbnails?.cacheRemoteCover(id, url) }
                }
                updateRecord(id) {
                    it.copy(
                        status = DownloadStatus.DONE,
                        downloadedBytes = finalSize,
                        totalBytes = finalSize,
                        durationMs = if (verifiedDurationMs > 0L) verifiedDurationMs else it.durationMs,
                        mimeType = finalMime,
                        contentUri = published.uri.toString(),
                        folderPath = autoMeta?.first ?: it.folderPath,
                        tag = it.tag.ifBlank { autoMeta?.second.orEmpty() },
                        error = null,
                    )
                }
            }
        } catch (e: CancellationException) {
            val isPause = pauseFlags.remove(id)
            withContext(NonCancellable) {
                if (isPause) {
                    // 暂停：保留临时文件与已下载进度
                    updateRecord(id) {
                        it.copy(
                            status = DownloadStatus.PAUSED,
                            downloadedBytes = downloaded.get(),
                            totalSegments = totalSegs.get().takeIf { n -> n > 0 } ?: it.totalSegments,
                            completedSegments = completedSegs.get().takeIf { n -> n > 0 } ?: it.completedSegments,
                            error = null,
                        )
                    }
                } else {
                    deleteTempFor(id)
                    updateRecord(id) {
                        it.copy(status = DownloadStatus.CANCELED, downloadedBytes = downloaded.get(), error = null)
                    }
                }
            }
            throw e
        } catch (e: Throwable) {
            val rawReason = e.message ?: e.javaClass.simpleName
            DiagnosticsLog.recordRuntimeError("download_http", DownloadNetworkPolicy.sanitizeUrlForLog(req.url), rawReason)
            val isEn = context.resources.configuration.locales[0]?.language != "zh"
            val friendly = com.bx.xiutanmu.core.diagnostics.ErrorFormatter.toUserMessage(rawReason, isEnglish = isEn)
            // 失败时保留临时文件，允许用户直接点继续/重试
            updateRecord(id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    downloadedBytes = downloaded.get(),
                    totalSegments = totalSegs.get().takeIf { n -> n > 0 } ?: it.totalSegments,
                    completedSegments = completedSegs.get().takeIf { n -> n > 0 } ?: it.completedSegments,
                    error = friendly,
                )
            }
        } finally {
            reporter?.cancel()
            _progress.update { it - id }
        }
    }

    private data class Probe(
        val total: Long,
        val rangeSupported: Boolean,
        val contentType: String?,
        val statusCode: Int = 200,
        val finalHost: String = "",
    )

    /**
     * 用 `Range: bytes=0-63` 探测总长度、分段支持、重定向终点及前 64 字节魔数：
     * - 跟随跨协议重定向链（最多 5 跳），跨域不泄漏旧站 Cookie；
     * - 400 / 403 / 410 等客户端错误立即停止重试并抛出明确原因；
     * - 仅对可恢复错误做最多 2 次退避重试；
     * - 兼容 `application/octet-stream` 并通过魔数二次确认真实媒体，拦截 HTML/JSON 错误页。
     */
    private suspend fun probe(req: DownloadRequest): Probe {
        runCatching { android.webkit.CookieManager.getInstance().flush() }
        val isEn = context.resources.configuration.locales[0]?.language != "zh"
        var lastError: IOException? = null
        for (attempt in 0..DownloadNetworkPolicy.MAX_RETRIES) {
            try {
                var currentUrl = DownloadNetworkPolicy.normalizeDownloadUrl(req.url)
                var hops = 0
                while (hops <= DownloadNetworkPolicy.MAX_REDIRECTS) {
                    val request = baseRequest(req, overrideUrl = currentUrl)
                        .header("Range", "bytes=0-63")
                        .build()
                    http.newCall(request).execute().use { resp ->
                        if (resp.code in listOf(301, 302, 303, 307, 308)) {
                            val loc = resp.header("Location")?.trim().orEmpty()
                            if (loc.isNotEmpty() && hops < DownloadNetworkPolicy.MAX_REDIRECTS) {
                                val resolved = resp.request.url.resolve(loc)?.toString() ?: loc
                                currentUrl = DownloadNetworkPolicy.normalizeDownloadUrl(resolved)
                                hops++
                                return@use
                            }
                        }
                        val type = resp.header("Content-Type")
                        val finalHost = resp.request.url.host
                        if (!resp.isSuccessful && resp.code != 206) {
                            val msg = DownloadNetworkPolicy.clientErrorMessage(resp.code, finalHost, isEn)
                            if (!DownloadNetworkPolicy.shouldRetryHttpStatus(resp.code)) {
                                throw HttpClientFatalException(resp.code, finalHost, msg)
                            }
                            throw IOException("HTTP ${resp.code} ($finalHost)")
                        }
                        val headBytes = runCatching {
                            resp.body?.byteStream()?.use { inp ->
                                val buf = ByteArray(256)
                                val n = inp.read(buf)
                                if (n > 0) buf.copyOf(n) else ByteArray(0)
                            }
                        }.getOrNull()
                        val check = DownloadNetworkPolicy.evaluateResponsePayload(
                            statusCode = resp.code,
                            contentType = type,
                            headBytes = headBytes,
                            kind = req.kind,
                        )
                        if (!check.accepted) {
                            val reason = (if (isEn) check.rejectReasonEn else check.rejectReasonZh)
                                ?: context.getString(R.string.coreui_dl_err_not_media, resp.code, type.orEmpty(), finalHost)
                            throw HttpClientFatalException(resp.code, finalHost, reason)
                        }
                        return when {
                            resp.code == 206 -> {
                                val total = DownloadNetworkPolicy.parseContentRangeTotal(resp.header("Content-Range"), expectedStart = 0L)
                                Probe(total, total > 0, check.inferredMime ?: type, resp.code, finalHost)
                            }
                            else -> {
                                val contentLen = resp.body?.contentLength() ?: -1L
                                Probe(contentLen, false, check.inferredMime ?: type, resp.code, finalHost)
                            }
                        }
                    }
                }
                throw IOException("Too many redirects")
            } catch (fatal: HttpClientFatalException) {
                throw fatal
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt >= DownloadNetworkPolicy.MAX_RETRIES) throw e
                delay(DownloadNetworkPolicy.retryDelayMs(attempt + 1))
            }
        }
        throw lastError ?: IOException("Probe failed")
    }

    /** 单线程下载：若服务器支持 Range 且本地已有部分数据则断点续传；4xx 立即止损，可恢复错误最多重试 2 次 */
    private suspend fun downloadSingleResumable(
        req: DownloadRequest,
        part: File,
        knownTotal: Long,
        rangeSupported: Boolean,
        downloaded: AtomicLong,
    ): Long {
        val isEn = context.resources.configuration.locales[0]?.language != "zh"
        var lastError: IOException? = null
        for (attempt in 0..DownloadNetworkPolicy.MAX_RETRIES) {
            try {
                val existing = if (rangeSupported && part.exists()) part.length() else 0L
                if (rangeSupported && knownTotal > 0 && existing == knownTotal) {
                    downloaded.set(existing)
                    return knownTotal
                }
                val canAppend = rangeSupported && existing > 0 && (knownTotal <= 0 || existing < knownTotal)
                val reqBuilder = baseRequest(req)
                if (canAppend) {
                    reqBuilder.header("Range", "bytes=$existing-")
                }
                http.newCall(reqBuilder.build()).execute().use { resp ->
                    val finalHost = resp.request.url.host
                    val appending = canAppend && resp.code == 206
                    if (!appending && !resp.isSuccessful) {
                        val msg = DownloadNetworkPolicy.clientErrorMessage(resp.code, finalHost, isEn)
                        if (!DownloadNetworkPolicy.shouldRetryHttpStatus(resp.code)) {
                            throw HttpClientFatalException(resp.code, finalHost, msg)
                        }
                        throw IOException("HTTP ${resp.code} ($finalHost)")
                    }
                    val body = resp.body ?: throw IOException(context.getString(R.string.coreui_dl_err_empty_body))
                    downloaded.set(if (appending) existing else 0L)
                    var readThisCall = 0L
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(part, appending).use { out ->
                            val buf = ByteArray(BUFFER)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                readThisCall += n.toLong()
                                downloaded.addAndGet(n.toLong())
                            }
                        }
                    }
                    val finalLen = part.length()
                    if (readThisCall <= 0L || finalLen <= 0L) {
                        throw IOException(context.getString(R.string.coreui_dl_err_empty_body))
                    }
                    return finalLen
                }
            } catch (fatal: HttpClientFatalException) {
                throw fatal
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt >= DownloadNetworkPolicy.MAX_RETRIES) throw e
                delay(DownloadNetworkPolicy.retryDelayMs(attempt + 1))
            }
        }
        throw lastError ?: IOException(context.getString(R.string.coreui_dl_err_empty_body))
    }

    /** 多线程断点续传：通过 `.ranges` 文件持久化各分段进度 */
    private suspend fun downloadSegmentedResumable(
        req: DownloadRequest,
        part: File,
        metaFile: File,
        total: Long,
        threads: Int,
        downloaded: AtomicLong,
    ) = coroutineScope {
        val loaded = if (part.exists() && part.length() == total && metaFile.exists()) {
            RangeState.read(metaFile)?.takeIf { it.total == total }
        } else {
            null
        }
        val state = loaded ?: RangeState.create(total, threads).also {
            RandomAccessFile(part, "rw").use { raf -> raf.setLength(total) }
            it.writeTo(metaFile)
        }
        downloaded.set(state.downloadedBytes())

        val saveLock = Any()
        state.segments.mapIndexed { idx, seg ->
            async(Dispatchers.IO) {
                fetchRangeResumable(req, part, seg, downloaded) {
                    synchronized(saveLock) { state.writeTo(metaFile) }
                }
            }
        }.awaitAll()
    }

    private suspend fun fetchRangeResumable(
        req: DownloadRequest,
        part: File,
        seg: RangeSegment,
        downloaded: AtomicLong,
        persistMeta: () -> Unit,
    ) {
        val isEn = context.resources.configuration.locales[0]?.language != "zh"
        var attempt = 0
        var lastPersist = System.nanoTime()
        while (seg.current.get() <= seg.end) {
            try {
                val offset = seg.current.get()
                val request = baseRequest(req).header("Range", "bytes=$offset-${seg.end}").build()
                http.newCall(request).execute().use { resp ->
                    val finalHost = resp.request.url.host
                    if (resp.code != 206) {
                        val msg = DownloadNetworkPolicy.clientErrorMessage(resp.code, finalHost, isEn)
                        if (!DownloadNetworkPolicy.shouldRetryHttpStatus(resp.code)) {
                            throw HttpClientFatalException(resp.code, finalHost, msg)
                        }
                        throw IOException(context.getString(R.string.coreui_dl_err_range_http, resp.code))
                    }
                    val input = resp.body?.byteStream() ?: throw IOException(context.getString(R.string.coreui_dl_err_empty_body))
                    var segRead = 0L
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(offset)
                        val buf = ByteArray(BUFFER)
                        var pos = offset
                        while (pos <= seg.end) {
                            coroutineContext.ensureActive()
                            val want = minOf(buf.size.toLong(), seg.end - pos + 1).toInt()
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            pos += n
                            segRead += n.toLong()
                            seg.current.set(pos)
                            downloaded.addAndGet(n.toLong())
                            val now = System.nanoTime()
                            if (now - lastPersist >= META_PERSIST_INTERVAL_NS) {
                                lastPersist = now
                                persistMeta()
                            }
                        }
                    }
                    // 严禁接受 0 字节分片
                    if (segRead <= 0L) throw IOException(context.getString(R.string.coreui_dl_err_empty_body))
                }
                persistMeta()
                if (seg.current.get() <= seg.end) throw IOException(context.getString(R.string.coreui_dl_err_range_eof))
            } catch (fatal: HttpClientFatalException) {
                persistMeta()
                throw fatal
            } catch (e: CancellationException) {
                persistMeta()
                throw e
            } catch (e: IOException) {
                persistMeta()
                if (++attempt > DownloadNetworkPolicy.MAX_RETRIES) throw e
                delay(DownloadNetworkPolicy.retryDelayMs(attempt))
            }
        }
    }

    /** 每 500ms 推送一次实时进度与速度，并每 3 秒同步一次数据库以便进程异常退出时保留进度 */
    private suspend fun report(
        id: Long,
        downloaded: AtomicLong,
        total: () -> Long,
        threads: Int,
        isHls: Boolean,
        completedSegs: AtomicInteger,
        totalSegs: AtomicInteger,
    ) {
        var last = downloaded.get()
        var lastTime = System.nanoTime()
        var tick = 0
        while (coroutineContext.isActive) {
            delay(500)
            val now = downloaded.get()
            val t = System.nanoTime()
            val speed = ((now - last) * 1_000_000_000L / (t - lastTime).coerceAtLeast(1)).coerceAtLeast(0)
            last = now
            lastTime = t
            val cSeg = completedSegs.get()
            val tSeg = totalSegs.get()
            _progress.update {
                it + (id to DownloadProgress(now, total(), speed, threads, cSeg, tSeg, isHls))
            }
            if (++tick % 6 == 0) {
                updateRecord(id) {
                    it.copy(
                        downloadedBytes = now,
                        completedSegments = cSeg.takeIf { n -> n > 0 } ?: it.completedSegments,
                        totalSegments = tSeg.takeIf { n -> n > 0 } ?: it.totalSegments,
                    )
                }
            }
        }
    }

    private fun baseRequest(req: DownloadRequest, overrideUrl: String? = null): Request.Builder {
        val normalizedUrl = DownloadNetworkPolicy.normalizeDownloadUrl(overrideUrl ?: req.url)
        val b = Request.Builder().url(normalizedUrl)
        req.headers.forEach { (k, v) -> b.header(k, v) }
        if (req.headers.keys.none { it.equals("Referer", ignoreCase = true) } &&
            !req.referer.isNullOrBlank() && req.referer.startsWith("http")
        ) {
            b.header("Referer", req.referer)
        }
        if (req.headers.keys.none { it.equals("Origin", ignoreCase = true) }) {
            DownloadNetworkPolicy.extractOrigin(req.referer)?.let { origin ->
                b.header("Origin", origin)
            }
        }
        // 禁用透明 gzip，保证 Range 偏移与 Content-Length 对应原始字节
        b.header("Accept-Encoding", "identity")
        return b
    }

    /** 按扩展名/MIME 自动计算归档子目录与分类标签（遵循语言锁防止切语言分裂目录） */
    private fun resolveAutoArchiveMeta(
        fileName: String,
        mimeType: String,
        kind: String,
        referer: String?,
    ): Pair<String, String>? {
        val category = DownloadAutoClassifier.classify(fileName, mimeType, kind) ?: return null
        val uiIsEn = context.resources.configuration.locales[0]?.language != "zh"
        val dirIsEn = archiveLanguage?.isEnglish(uiIsEn) ?: uiIsEn
        val folder = DownloadAutoClassifier.subfolderFor(category, referer, dirIsEn, archiveHints)
        val tag = category.tag(uiIsEn)
        return folder to tag
    }

    private fun resolveMime(req: DownloadRequest, responseType: String?): String {
        val resp = responseType?.substringBefore(';')?.trim()?.lowercase()
        if (resp != null && MediaClassifier.kindForMime(resp) == req.kind) return resp
        return when {
            req.mimeType.isNotBlank() && req.mimeType != "application/octet-stream" -> req.mimeType
            req.kind == MediaKind.VIDEO -> "video/mp4"
            req.kind == MediaKind.AUDIO -> "audio/mp4"
            else -> resp ?: "application/octet-stream"
        }
    }

    private suspend fun updateRecord(id: Long, transform: (DownloadEntity) -> DownloadEntity) {
        val e = dao.getById(id) ?: return
        val updated = transform(e)
        dao.update(updated)
        if (e.status != DownloadStatus.DONE && updated.status == DownloadStatus.DONE) {
            _completedEvents.tryEmit(updated)
            DownloadForegroundService.notifyResult(context, updated.id, updated.fileName, success = true, error = null)
        } else if (e.status != DownloadStatus.FAILED && updated.status == DownloadStatus.FAILED) {
            DownloadForegroundService.notifyResult(context, updated.id, updated.fileName, success = false, error = updated.error)
        }
    }

    private fun tempDir(): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "partial").apply { mkdirs() }

    private fun partFileFor(id: Long): File = File(tempDir(), "$id.part")
    private fun rangeMetaFileFor(id: Long): File = File(tempDir(), "$id.ranges")
    private fun hlsDirFor(id: Long): File = File(tempDir(), "hls_$id")

    private fun deleteTempFor(id: Long) {
        partFileFor(id).delete()
        rangeMetaFileFor(id).delete()
        hlsDirFor(id).deleteRecursively()
    }

    private fun cleanupOrphanTemps(keepIds: Set<Long>) {
        tempDir().listFiles()?.forEach { f ->
            val id = when {
                f.isDirectory && f.name.startsWith("hls_") -> f.name.removePrefix("hls_").toLongOrNull()
                f.name.endsWith(".part") -> f.name.removeSuffix(".part").toLongOrNull()
                f.name.endsWith(".ranges") -> f.name.removeSuffix(".ranges").toLongOrNull()
                else -> null
            }
            if (id == null || id !in keepIds) {
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            }
        }
    }

    /** 通介质导入本地资产（视频 / 音频 / 图片 / PDF / 文本文档）：已授权 SAF 根目录时按智能文件夹规则流式复制到真实子目录（默认保留原文件），并写入库索引与全文索引 */
    suspend fun importLocalMedia(uris: List<Uri>, fromSystemShare: Boolean = false): List<DownloadEntity> =
        withContext(Dispatchers.IO) {
            val imported = mutableListOf<DownloadEntity>()
            val safTree = smartFolders?.getActiveSafTreeUri()
            val deleteOriginal = smartFolders?.shouldDeleteSourceAfterImport() == true
            val isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
            for (uri in uris) {
                runCatching {
                    val rawMime = context.contentResolver.getType(uri).orEmpty()
                    var displayName = ""
                    var sizeBytes = -1L
                    context.contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                        null,
                        null,
                        null,
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            displayName = c.getString(0).orEmpty()
                            sizeBytes = c.getLong(1)
                        }
                    }
                    // 伴生 .meta.md 文件跟随原件存在，不重复导入为库内独立条目
                    if (com.bx.xiutanmu.core.storage.SidecarMetadataWriter.isSidecarFileName(displayName)) {
                        return@runCatching
                    }
                    val (mime, kindStr) = com.bx.xiutanmu.core.storage.SmartFolderEngine.resolveMimeAndKind(rawMime, displayName)
                    val isAudio = kindStr == MediaKind.AUDIO.name
                    val isVideo = kindStr == MediaKind.VIDEO.name
                    val isImage = kindStr == MediaKind.IMAGE.name
                    val isTextDoc = mime.startsWith("text/", ignoreCase = true) || mime == "application/json"
                    val isPdf = mime == "application/pdf"
                    val safeName = displayName.ifBlank {
                        val ext = when {
                            isAudio -> "m4a"
                            isVideo -> "mp4"
                            isImage -> "jpg"
                            isPdf -> "pdf"
                            isTextDoc -> "txt"
                            else -> "bin"
                        }
                        "${context.getString(R.string.coreui_dl_local_asset_prefix)}_${System.currentTimeMillis()}.$ext"
                    }
                    val detectedSource = com.bx.xiutanmu.core.storage.SmartFolderEngine.detectSource(
                        uriString = uri.toString(),
                        mimeType = mime,
                        fileName = safeName,
                        fromSystemShare = fromSystemShare,
                    )
                    val matchedRule = smartFolders?.getRule(detectedSource.sourceKey)
                    val resolvedFolderPath = if (matchedRule != null) {
                        com.bx.xiutanmu.core.storage.SmartFolderEngine.resolveFinalSubfolder(matchedRule, kindStr)
                    } else if (safTree != null) {
                        if (isEnglish) "Inbox" else "收件箱"
                    } else {
                        ""
                    }

                    var finalFileName = safeName
                    var finalFolderPath = resolvedFolderPath
                    val safCopied = if (safTree != null && resolvedFolderPath.isNotBlank()) {
                        runCatching {
                            smartFolders.writer.copyUriToSubfolder(
                                treeUri = safTree,
                                relativeSubfolder = resolvedFolderPath,
                                desiredName = safeName,
                                mimeType = mime,
                                sourceUri = uri,
                            )
                        }.getOrNull()
                    } else {
                        null
                    }

                    val finalUriStr = if (safCopied != null) {
                        finalFileName = safCopied.finalFileName
                        finalFolderPath = safCopied.folderPath
                        if (safCopied.copiedBytes > 0L) sizeBytes = safCopied.copiedBytes
                        if (deleteOriginal && safCopied.copiedBytes > 0L) {
                            smartFolders?.writer?.tryDeleteSourceOriginal(uri)
                        }
                        safCopied.uri.toString()
                    } else {
                        // 无论是否拿到外部 URI 持久权限，均完整复制字节流到库内独立副本目录，
                        // 确保用户删除手机相册/文件管理器里的原件后，库内文件依然完整可读。
                        val dir = File(context.filesDir, "imported").apply { mkdirs() }
                        val dst = context.contentResolver.openInputStream(uri)?.use { input ->
                            com.bx.xiutanmu.core.storage.IndependentCopyHelper.copyStreamToIndependentFile(
                                input = input,
                                destDir = dir,
                                desiredName = safeName,
                            )
                        } ?: error(context.getString(R.string.coreui_dl_err_unreadable_shared))
                        finalFileName = dst.name
                        if (sizeBytes <= 0L) sizeBytes = dst.length()
                        if (deleteOriginal && dst.length() > 0L) {
                            smartFolders?.writer?.tryDeleteSourceOriginal(uri)
                        }
                        Uri.fromFile(dst).toString()
                    }

                    val durationMs = if (isAudio || isVideo) {
                        runCatching {
                            val mmr = MediaMetadataRetriever()
                            try {
                                mmr.setDataSource(context, Uri.parse(finalUriStr))
                                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                            } finally {
                                runCatching { mmr.release() }
                            }
                        }.getOrDefault(0L)
                    } else 0L
                    val tag = when {
                        isAudio || finalFileName.contains("录音") || finalFileName.contains("record", true) -> context.getString(R.string.coreui_tag_recording)
                        isImage -> context.getString(R.string.coreui_tag_image)
                        kindStr == "DOCUMENT" || isPdf || isTextDoc -> context.getString(R.string.coreui_tag_doc)
                        else -> context.getString(R.string.coreui_tag_local_import)
                    }
                    val entity = DownloadEntity(
                        url = "",
                        fileName = finalFileName,
                        mimeType = mime,
                        kind = kindStr,
                        status = DownloadStatus.DONE,
                        totalBytes = sizeBytes.coerceAtLeast(0L),
                        downloadedBytes = sizeBytes.coerceAtLeast(0L),
                        contentUri = finalUriStr,
                        tag = tag,
                        durationMs = durationMs,
                        sourceKey = detectedSource.sourceKey,
                        folderPath = finalFolderPath,
                    )
                    val id = dao.insert(entity)
                    // 文本类与 .docx 文档自动读取前 32KB 正文写入本地知识库与 FTS 全文索引（纯离线）
                    var bodyText = ""
                    val isDocxFile = safeName.endsWith(".docx", true) ||
                        mime.contains("wordprocessingml", ignoreCase = true)
                    if (isDocxFile || isTextDoc || safeName.endsWith(".md", true) || safeName.endsWith(".txt", true)) {
                        bodyText = runCatching {
                            val parsedUri = Uri.parse(finalUriStr)
                            val input = if (parsedUri.scheme.equals("file", ignoreCase = true)) {
                                parsedUri.path?.let { File(it).takeIf { f -> f.exists() }?.inputStream() }
                            } else {
                                context.contentResolver.openInputStream(parsedUri)
                            }
                            input?.use { inp ->
                                if (isDocxFile) {
                                    com.bx.xiutanmu.ui.library.DocxXmlParser.extractMarkdownFromStream(inp)
                                        .getOrDefault("")
                                        .take(32 * 1024)
                                } else {
                                    val buf = ByteArray(32 * 1024)
                                    val n = inp.read(buf)
                                    if (n > 0) String(buf, 0, n, Charsets.UTF_8) else ""
                                }
                            }.orEmpty()
                        }.getOrDefault("")
                        if (bodyText.isNotBlank()) {
                            knowledgeDao?.upsert(
                                MediaKnowledgeEntity(
                                    downloadId = id,
                                    transcript = bodyText,
                                    sourceType = "document",
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                    }
                    runCatching {
                        ftsDao?.deleteByDownloadId(id)
                        ftsDao?.insert(MediaFtsEntity(downloadId = id, title = safeName, tag = tag, body = bodyText))
                    }
                    imported += entity.copy(id = id)
                }
            }
            imported
        }

    /** 重新定位缺失的库内副本：将新选文件完整复制进 SAF 目录或独立副本目录，更新 Room 指向新副本 */
    suspend fun relocateRecordFile(recordId: Long, newSourceUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val rec = dao.getById(recordId) ?: return@withContext false
        val safTree = smartFolders?.getActiveSafTreeUri()
        val folderPath = rec.folderPath.ifBlank {
            if (com.bx.xiutanmu.core.ai.AiLocale.isEnglish()) "Inbox" else "收件箱"
        }
        val safCopied = if (safTree != null) {
            runCatching {
                smartFolders.writer.copyUriToSubfolder(
                    treeUri = safTree,
                    relativeSubfolder = folderPath,
                    desiredName = rec.fileName,
                    mimeType = rec.mimeType.ifBlank { "application/octet-stream" },
                    sourceUri = newSourceUri,
                )
            }.getOrNull()
        } else {
            null
        }
        val (newUriStr, newSize) = if (safCopied != null) {
            safCopied.uri.toString() to safCopied.copiedBytes
        } else {
            val dir = File(context.filesDir, "imported").apply { mkdirs() }
            val dst = context.contentResolver.openInputStream(newSourceUri)?.use { inp ->
                com.bx.xiutanmu.core.storage.IndependentCopyHelper.copyStreamToIndependentFile(
                    input = inp,
                    destDir = dir,
                    desiredName = rec.fileName,
                )
            } ?: return@withContext false
            Uri.fromFile(dst).toString() to dst.length()
        }
        dao.update(
            rec.copy(
                contentUri = newUriStr,
                totalBytes = if (newSize > 0L) newSize else rec.totalBytes,
                downloadedBytes = if (newSize > 0L) newSize else rec.downloadedBytes,
                deletedAtMs = 0L,
            ),
        )
        true
    }

    /** 将 AI 生成的导出文档（如 `.xlsx` / `.csv`）写入系统文档目录并自动入库，支持即时分享与检索 */
    suspend fun saveExportedDocument(
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        tag: String = "",
    ): DownloadEntity = withContext(Dispatchers.IO) {
        val resolvedTag = tag.ifBlank { context.getString(R.string.coreui_tag_table) }
        val tmp = File(context.cacheDir, "export_${System.nanoTime()}_${fileName.replace(Regex("""[^\w.\-\u4e00-\u9fa5]"""), "_")}")
        try {
            tmp.writeBytes(bytes)
            val published = writer.publishFile(tmp, fileName, mimeType, MediaKind.FILE)
            val entity = DownloadEntity(
                url = "local://export/${System.currentTimeMillis()}",
                fileName = fileName,
                mimeType = mimeType,
                kind = "DOCUMENT",
                status = DownloadStatus.DONE,
                totalBytes = bytes.size.toLong(),
                downloadedBytes = bytes.size.toLong(),
                contentUri = published.uri.toString(),
                tag = resolvedTag,
            )
            val id = dao.insert(entity)
            entity.copy(id = id)
        } finally {
            runCatching { tmp.delete() }
        }
    }

    /** 新建或更新库内「短笔记」（纯本地存储 + 自动入 FTS 全文索引） */
    suspend fun saveQuickNote(title: String, body: String, tag: String = "", existingId: Long = 0L): DownloadEntity =
        withContext(Dispatchers.IO) {
            val cleanTitle = title.trim().ifEmpty { body.trim().lineSequence().firstOrNull()?.take(24).orEmpty().ifEmpty { context.getString(R.string.coreui_note_untitled) } }
            val cleanBody = body.trim()
            val cleanTag = tag.trim().ifEmpty { context.getString(R.string.coreui_tag_note) }
            val bytes = cleanBody.toByteArray(Charsets.UTF_8).size.toLong()
            val id = if (existingId > 0L) {
                val old = dao.getById(existingId)
                if (old != null) {
                    dao.update(old.copy(fileName = cleanTitle, tag = cleanTag, totalBytes = bytes, downloadedBytes = bytes))
                    existingId
                } else {
                    dao.insert(
                        DownloadEntity(
                            url = "",
                            fileName = cleanTitle,
                            mimeType = "text/plain",
                            kind = "NOTE",
                            status = DownloadStatus.DONE,
                            totalBytes = bytes,
                            downloadedBytes = bytes,
                            tag = cleanTag,
                        ),
                    )
                }
            } else {
                dao.insert(
                    DownloadEntity(
                        url = "",
                        fileName = cleanTitle,
                        mimeType = "text/plain",
                        kind = "NOTE",
                        status = DownloadStatus.DONE,
                        totalBytes = bytes,
                        downloadedBytes = bytes,
                        tag = cleanTag,
                    ),
                )
            }
            knowledgeDao?.upsert(
                MediaKnowledgeEntity(
                    downloadId = id,
                    transcript = cleanBody,
                    sourceType = "note",
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            runCatching {
                ftsDao?.deleteByDownloadId(id)
                ftsDao?.insert(MediaFtsEntity(downloadId = id, title = cleanTitle, tag = cleanTag, body = cleanBody))
            }
            dao.getById(id) ?: DownloadEntity(
                id = id,
                url = "",
                fileName = cleanTitle,
                mimeType = "text/plain",
                kind = "NOTE",
                status = DownloadStatus.DONE,
                totalBytes = bytes,
                downloadedBytes = bytes,
                tag = cleanTag,
            )
        }

    /** 跨媒体本地 FTS 全文搜索（命中标题、标签、AI 摘要、逐字稿、短笔记与文档正文） */
    suspend fun searchFullTextIds(query: String): Set<Long> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isEmpty() || ftsDao == null) return@withContext emptySet()
        val ids = HashSet<Long>()
        runCatching {
            val safeFts = q.replace("\"", " ").trim()
            if (safeFts.isNotEmpty()) ids += ftsDao.searchMatch("\"$safeFts\"")
        }
        runCatching {
            ids += ftsDao.searchLike("%$q%")
        }
        ids
    }

    companion object {
        /** 严禁将 text/html / application/json / text/plain 响应存为音视频文件 */
        fun isRejectedFakeMediaContentType(contentType: String?, kind: MediaKind): Boolean {
            if (kind != MediaKind.VIDEO && kind != MediaKind.AUDIO) return false
            val ct = contentType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
            return ct == "text/html" || ct == "application/json" || ct == "text/plain" || ct == "application/xhtml+xml"
        }

        /** 媒体轨道双向检测结果 */
        data class MediaTrackInfo(
            val hasVideo: Boolean,
            val hasAudio: Boolean,
            val durationMs: Long,
        )

        /** 结合 MediaMetadataRetriever 与 MediaExtractor 双向检测文件是否同时包含视频轨与音频轨 */
        fun inspectMediaTracks(file: File): MediaTrackInfo {
            if (!file.exists() || file.length() < 4096L) return MediaTrackInfo(false, false, 0L)
            var hasVideo = false
            var hasAudio = false
            var dur = 0L
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
                hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            } catch (_: Throwable) {
            } finally {
                runCatching { retriever.release() }
            }
            // 用 MediaExtractor 做二次轨扫描兜底，防止某些 DASH 分片元数据缺失导致漏判
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(file.absolutePath)
                for (i in 0 until extractor.trackCount) {
                    val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("video/")) hasVideo = true
                    if (mime.startsWith("audio/")) hasAudio = true
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { extractor.release() }
            }
            return MediaTrackInfo(hasVideo = hasVideo, hasAudio = hasAudio, durationMs = dur)
        }

        /** 用 MediaMetadataRetriever 验证本地媒体文件至少含有效音/视频轨且时长 > 0，返回时长毫秒；无效返回 null */
        fun validatePlayableMedia(file: File, kind: MediaKind): Long? {
            val info = inspectMediaTracks(file)
            val validTrack = when (kind) {
                MediaKind.VIDEO -> info.hasVideo
                MediaKind.AUDIO -> info.hasAudio
                else -> true
            }
            return if (validTrack && info.durationMs > 0L) info.durationMs else null
        }

        private const val BUFFER = 64 * 1024
        private const val MULTI_THREAD_THRESHOLD = 8L * 1024 * 1024
        private const val SEGMENT_TARGET = 8L * 1024 * 1024
        private const val MAX_THREADS = 4
        private const val SEGMENT_RETRIES = 3
        private const val META_PERSIST_INTERVAL_NS = 1_500_000_000L
    }
}

/** 分段断点状态（供多协程共享并序列化到 `.ranges`） */
internal class RangeSegment(val start: Long, val end: Long, initialCurrent: Long) {
    val current = AtomicLong(initialCurrent)
}

internal class RangeState(val total: Long, val segments: List<RangeSegment>) {
    fun downloadedBytes(): Long = segments.sumOf { (it.current.get() - it.start).coerceAtLeast(0L) }

    fun writeTo(file: File) {
        val text = buildString {
            appendLine(total)
            segments.forEach { appendLine("${it.start},${it.end},${it.current.get()}") }
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.writeText(text)
            tmp.delete()
        }
    }

    companion object {
        fun create(total: Long, threads: Int): RangeState {
            val size = total / threads
            val segs = (0 until threads).map { i ->
                val start = i * size
                val end = if (i == threads - 1) total - 1 else start + size - 1
                RangeSegment(start, end, start)
            }
            return RangeState(total, segs)
        }

        fun read(file: File): RangeState? = runCatching {
            val lines = file.readLines().filter { it.isNotBlank() }
            if (lines.size < 2) return null
            val total = lines.first().trim().toLong()
            val segs = lines.drop(1).map { line ->
                val p = line.split(',')
                RangeSegment(p[0].toLong(), p[1].toLong(), p[2].toLong())
            }
            RangeState(total, segs)
        }.getOrNull()
    }
}
