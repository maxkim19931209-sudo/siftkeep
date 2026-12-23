package com.bx.xiutanmu.core.download

import android.content.Context
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.sniffer.MediaClassifier
import com.bx.xiutanmu.core.sniffer.MediaKind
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/** 下载请求 */
data class DownloadRequest(
    val url: String,
    val fileName: String,
    val mimeType: String,
    val kind: MediaKind,
    /** 与网页一致的 UA / Referer / Cookie，只为保持同一会话，不做任何鉴权绕过 */
    val headers: Map<String, String>,
)

/** 实时进度（仅内存） */
data class DownloadProgress(val downloaded: Long, val total: Long, val bytesPerSecond: Long, val threads: Int)

object DownloadStatus {
    const val QUEUED = "QUEUED"
    const val RUNNING = "RUNNING"
    const val DONE = "DONE"
    const val FAILED = "FAILED"
    const val CANCELED = "CANCELED"
}

/**
 * 单/多线程 HTTP 下载器。
 *
 * 流程：Range 探测 → 服务器支持分段且文件 ≥ 8 MB 时按 2–4 线程并行写入同一临时文件，
 * 否则单线程顺序下载 → 写入 MediaStore → `scanFile()` → 删除临时文件。
 * 临时文件位于应用专属外部目录，无需任何权限。
 */
class DownloadRepository(
    private val context: Context,
    private val dao: DownloadDao,
    private val http: OkHttpClient,
    private val writer: MediaStoreWriter,
    private val scope: CoroutineScope,
) {
    val records: Flow<List<DownloadEntity>> = dao.observeAll()

    private val _progress = MutableStateFlow<Map<Long, DownloadProgress>>(emptyMap())
    val progress: StateFlow<Map<Long, DownloadProgress>> = _progress.asStateFlow()

    private val jobs = ConcurrentHashMap<Long, Job>()

    init {
        scope.launch(Dispatchers.IO) {
            dao.markInterrupted()
            // 清理上次残留的分段临时文件
            tempDir().listFiles()?.forEach { it.delete() }
        }
    }

    /** 加入下载队列，立即开始 */
    fun enqueue(req: DownloadRequest) {
        scope.launch(Dispatchers.IO) {
            val id = dao.insert(
                DownloadEntity(
                    url = req.url,
                    fileName = req.fileName,
                    mimeType = req.mimeType,
                    kind = req.kind.name,
                    status = DownloadStatus.QUEUED,
                ),
            )
            val job = scope.launch(Dispatchers.IO) { run(id, req) }
            jobs[id] = job
            job.invokeOnCompletion { jobs.remove(id) }
        }
    }

    fun cancel(id: Long) {
        jobs[id]?.cancel()
    }

    fun deleteRecord(id: Long) {
        cancel(id)
        scope.launch(Dispatchers.IO) { dao.delete(id) }
    }

    private suspend fun run(id: Long, req: DownloadRequest) {
        val part = File(tempDir(), "$id.part")
        val downloaded = AtomicLong(0)
        var total = -1L
        var threads = 1
        var reporter: Job? = null
        try {
            val probe = probe(req)
            total = probe.total
            threads = if (probe.rangeSupported && total >= MULTI_THREAD_THRESHOLD) {
                (total / SEGMENT_TARGET).toInt().coerceIn(2, MAX_THREADS)
            } else {
                1
            }
            updateRecord(id) { it.copy(status = DownloadStatus.RUNNING, totalBytes = total, threads = threads) }

            reporter = scope.launch { report(id, downloaded, { total }, threads) }

            if (threads > 1) {
                downloadSegmented(req, part, total, threads, downloaded)
            } else {
                total = downloadSingle(req, part, downloaded).let { if (it > 0) it else total }
            }

            val mime = resolveMime(req, probe.contentType)
            val published = writer.publishFile(part, req.fileName, mime, req.kind)
            updateRecord(id) {
                it.copy(
                    status = DownloadStatus.DONE,
                    downloadedBytes = part.length(),
                    totalBytes = part.length(),
                    mimeType = mime,
                    contentUri = published.uri.toString(),
                )
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                updateRecord(id) { it.copy(status = DownloadStatus.CANCELED, downloadedBytes = downloaded.get()) }
            }
            throw e
        } catch (e: Throwable) {
            updateRecord(id) {
                it.copy(status = DownloadStatus.FAILED, downloadedBytes = downloaded.get(), error = e.message ?: e.javaClass.simpleName)
            }
        } finally {
            reporter?.cancel()
            part.delete()
            _progress.update { it - id }
        }
    }

    private data class Probe(val total: Long, val rangeSupported: Boolean, val contentType: String?)

    /** 用 `Range: bytes=0-0` 探测总长度与分段支持 */
    private fun probe(req: DownloadRequest): Probe {
        val request = baseRequest(req).header("Range", "bytes=0-0").build()
        http.newCall(request).execute().use { resp ->
            val type = resp.header("Content-Type")
            return when {
                resp.code == 206 -> {
                    val total = resp.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                    Probe(total, total > 0, type)
                }
                resp.isSuccessful -> Probe(resp.body?.contentLength() ?: -1L, false, type)
                else -> throw IOException("HTTP ${resp.code}")
            }
        }
    }

    private suspend fun downloadSingle(req: DownloadRequest, part: File, downloaded: AtomicLong): Long {
        http.newCall(baseRequest(req).build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("响应体为空")
            body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(BUFFER)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        downloaded.addAndGet(n.toLong())
                    }
                }
            }
            return part.length()
        }
    }

    private suspend fun downloadSegmented(
        req: DownloadRequest,
        part: File,
        total: Long,
        threads: Int,
        downloaded: AtomicLong,
    ) = coroutineScope {
        RandomAccessFile(part, "rw").use { it.setLength(total) }
        val size = total / threads
        (0 until threads).map { i ->
            val start = i * size
            val end = if (i == threads - 1) total - 1 else start + size - 1
            async(Dispatchers.IO) { fetchRange(req, part, start, end, downloaded) }
        }.awaitAll()
    }

    /** 下载单个分段，失败时从断点重试 [SEGMENT_RETRIES] 次 */
    private suspend fun fetchRange(req: DownloadRequest, part: File, start: Long, end: Long, downloaded: AtomicLong) {
        var offset = start
        var attempt = 0
        while (offset <= end) {
            try {
                val request = baseRequest(req).header("Range", "bytes=$offset-$end").build()
                http.newCall(request).execute().use { resp ->
                    if (resp.code != 206) throw IOException("分段请求返回 HTTP ${resp.code}")
                    val input = resp.body?.byteStream() ?: throw IOException("响应体为空")
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(offset)
                        val buf = ByteArray(BUFFER)
                        while (offset <= end) {
                            coroutineContext.ensureActive()
                            val want = minOf(buf.size.toLong(), end - offset + 1).toInt()
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            raf.write(buf, 0, n)
                            offset += n
                            downloaded.addAndGet(n.toLong())
                        }
                    }
                }
                if (offset <= end) throw IOException("分段数据提前结束")
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (++attempt > SEGMENT_RETRIES) throw e
                delay(800L * attempt)
            }
        }
    }

    /** 每 500ms 推送一次进度与速度 */
    private suspend fun report(id: Long, downloaded: AtomicLong, total: () -> Long, threads: Int) {
        var last = downloaded.get()
        var lastTime = System.nanoTime()
        while (coroutineContext.isActive) {
            delay(500)
            val now = downloaded.get()
            val t = System.nanoTime()
            val speed = ((now - last) * 1_000_000_000L / (t - lastTime).coerceAtLeast(1)).coerceAtLeast(0)
            last = now
            lastTime = t
            _progress.update { it + (id to DownloadProgress(now, total(), speed, threads)) }
        }
    }

    private fun baseRequest(req: DownloadRequest): Request.Builder {
        val b = Request.Builder().url(req.url)
        req.headers.forEach { (k, v) -> b.header(k, v) }
        // 禁用透明 gzip，保证 Range 偏移与 Content-Length 对应原始字节
        b.header("Accept-Encoding", "identity")
        return b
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
        dao.update(transform(e))
    }

    private fun tempDir(): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "partial").apply { mkdirs() }

    companion object {
        private const val BUFFER = 64 * 1024
        private const val MULTI_THREAD_THRESHOLD = 8L * 1024 * 1024
        private const val SEGMENT_TARGET = 8L * 1024 * 1024
        private const val MAX_THREADS = 4
        private const val SEGMENT_RETRIES = 3
    }
}
