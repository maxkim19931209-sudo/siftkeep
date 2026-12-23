package com.bx.xiutanmu.core.download

import com.bx.xiutanmu.core.sniffer.M3u8Manifest
import com.bx.xiutanmu.core.sniffer.M3u8Parser
import com.bx.xiutanmu.core.sniffer.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

/**
 * 纯 Kotlin HLS（`.m3u8`）分片下载与无损顺序合并器。
 *
 * - 支持暂停及进程被杀后断点续传：已完成的分片落地为 `seg_000001.ts`，恢复时自动跳过；
 * - 严守安全红线：检测到 `#EXT-X-KEY`（`METHOD != NONE`）立即中止，不绕过任何加密/DRM；
 * - 直播流（无 `#EXT-X-ENDLIST`）不支持离线合并；
 * - 合并阶段直接流式写入 [MediaStoreWriter]，零内存峰值，无需内嵌 ffmpeg。
 */
class HlsDownloader(
    private val http: OkHttpClient,
    private val writer: MediaStoreWriter,
) {
    data class Result(
        val published: MediaStoreWriter.Published,
        val totalBytes: Long,
        val mimeType: String,
        val fileName: String,
        val totalSegments: Int,
    )

    suspend fun downloadAndMerge(
        m3u8Url: String,
        baseFileName: String,
        headers: Map<String, String>,
        workDir: File,
        downloadedBytesCounter: AtomicLong,
        onProgress: (completedSegments: Int, totalSegments: Int) -> Unit,
    ): Result {
        workDir.mkdirs()
        val media = resolveMediaManifest(m3u8Url, headers)
        if (media.isEncrypted) {
            throw IOException("检测到加密流（${media.encryptionMethod ?: "ENCRYPTED"}），不支持下载")
        }
        if (media.isLive) {
            throw IOException("直播流不支持离线下载")
        }
        if (media.segments.isEmpty()) {
            throw IOException("清单中未找到可下载的分片")
        }

        val totalSegments = media.segments.size
        val initFile = media.initSegmentUrl?.let { File(workDir, "init.seg") }

        // 统计恢复续传前已经落盘的完整分片
        var initialDone = 0
        var initialBytes = 0L
        if (initFile != null && initFile.exists() && initFile.length() > 0) {
            initialBytes += initFile.length()
        }
        media.segments.indices.forEach { idx ->
            val segFile = segmentFile(workDir, idx)
            if (segFile.exists() && segFile.length() > 0) {
                initialDone++
                initialBytes += segFile.length()
            }
        }
        downloadedBytesCounter.set(initialBytes)
        val completed = AtomicInteger(initialDone)
        onProgress(initialDone, totalSegments)

        // 先下载 fMP4 初始化分片（如有）
        if (media.initSegmentUrl != null && initFile != null && (!initFile.exists() || initFile.length() == 0L)) {
            fetchFileWithRetry(media.initSegmentUrl, headers, initFile, downloadedBytesCounter)
        }

        // 并发下载剩余分片
        val limiter = Semaphore(CONCURRENT_SEGMENTS)
        coroutineScope {
            media.segments.mapIndexed { idx, seg ->
                async(Dispatchers.IO) {
                    val target = segmentFile(workDir, idx)
                    if (target.exists() && target.length() > 0) return@async
                    limiter.withPermit {
                        coroutineContext.ensureActive()
                        fetchFileWithRetry(seg.url, headers, target, downloadedBytesCounter)
                        onProgress(completed.incrementAndGet(), totalSegments)
                    }
                }
            }.awaitAll()
        }

        // 决定输出容器格式（含 #EXT-X-MAP 为 fMP4，否则为标准 MPEG-TS）
        val isFmp4 = initFile != null
        val targetExt = if (isFmp4) "mp4" else "ts"
        val targetMime = if (isFmp4) "video/mp4" else "video/mp2t"
        val finalName = replaceExtension(baseFileName, targetExt)

        // 流式顺序合并写入 MediaStore
        var mergedBytes = 0L
        val published = writer.publish(finalName, targetMime, MediaKind.VIDEO) { out ->
            val buf = ByteArray(BUFFER)
            if (initFile != null && initFile.exists()) {
                initFile.inputStream().use { input ->
                    mergedBytes += copyChecked(input, out, buf)
                }
            }
            for (idx in media.segments.indices) {
                val segFile = segmentFile(workDir, idx)
                if (!segFile.exists()) throw IOException("缺少分片 #$idx，请重试")
                segFile.inputStream().use { input ->
                    mergedBytes += copyChecked(input, out, buf)
                }
            }
        }
        return Result(published, mergedBytes, targetMime, finalName, totalSegments)
    }

    private fun resolveMediaManifest(url: String, headers: Map<String, String>): M3u8Manifest.Media {
        val first = fetchManifest(url, headers)
        return when (first) {
            is M3u8Manifest.Media -> first
            is M3u8Manifest.Master -> {
                val best = first.variants.firstOrNull() ?: throw IOException("Master 清单中没有可用清晰度")
                when (val sub = fetchManifest(best.url, headers)) {
                    is M3u8Manifest.Media -> sub
                    is M3u8Manifest.Master -> throw IOException("不支持多层嵌套 Master 清单")
                }
            }
        }
    }

    private fun fetchManifest(url: String, headers: Map<String, String>): M3u8Manifest {
        val builder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> builder.header(k, v) }
        http.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("拉取清单失败：HTTP ${resp.code}")
            val text = resp.body?.string() ?: throw IOException("清单响应为空")
            return M3u8Parser.parse(resp.request.url.toString(), text)
                ?: throw IOException("不是有效的 M3U8 清单")
        }
    }

    private suspend fun fetchFileWithRetry(
        url: String,
        headers: Map<String, String>,
        target: File,
        downloadedBytes: AtomicLong,
    ) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        var attempt = 0
        while (true) {
            try {
                val builder = Request.Builder().url(url).get()
                headers.forEach { (k, v) -> builder.header(k, v) }
                var writtenThisAttempt = 0L
                http.newCall(builder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("分片 HTTP ${resp.code}")
                    val input = resp.body?.byteStream() ?: throw IOException("分片响应为空")
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(BUFFER)
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            writtenThisAttempt += n
                            downloadedBytes.addAndGet(n.toLong())
                        }
                    }
                }
                if (tmp.length() == 0L) throw IOException("分片为空")
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                return
            } catch (e: CancellationException) {
                tmp.delete()
                throw e
            } catch (e: IOException) {
                tmp.delete()
                if (++attempt > SEGMENT_RETRIES) throw e
                delay(600L * attempt)
            }
        }
    }

    private fun copyChecked(input: java.io.InputStream, out: java.io.OutputStream, buf: ByteArray): Long {
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return total
    }

    private fun segmentFile(dir: File, index: Int): File =
        File(dir, String.format(Locale.US, "seg_%06d.ts", index))

    private fun replaceExtension(fileName: String, newExt: String): String {
        val base = fileName.substringBeforeLast('.', fileName)
        return "$base.$newExt"
    }

    companion object {
        const val CONCURRENT_SEGMENTS = 3
        private const val BUFFER = 64 * 1024
        private const val SEGMENT_RETRIES = 3
    }
}
