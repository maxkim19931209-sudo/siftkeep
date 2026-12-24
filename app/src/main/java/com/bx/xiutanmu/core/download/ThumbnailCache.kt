package com.bx.xiutanmu.core.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import com.bx.xiutanmu.core.database.DownloadDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 原生 `MediaMetadataRetriever` 异步抽帧与磁盘缓存（零第三方图片库依赖）。
 *
 * 抽帧时顺带提取媒体时长并回写 [DownloadDao]，供缩略图网格右下角显示等宽时长角标。
 */
class ThumbnailCache(
    private val context: Context,
    private val dao: DownloadDao,
) {
    private val memCache = object : LruCache<Long, Bitmap>(MAX_MEM_ENTRIES) {}
    /** 升级缓存目录至 thumbs_v2，自动淘汰旧版缓存的汽水音乐通用 Logo */
    private val diskDir: File by lazy { File(context.cacheDir, "thumbs_v2").apply { mkdirs() } }

    suspend fun load(id: Long, contentUri: String, isAudio: Boolean): Bitmap? {
        memCache.get(id)?.let { return it }
        return withContext(Dispatchers.IO) {
            val file = File(diskDir, "$id.jpg")
            if (file.exists() && file.length() > 0) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    memCache.put(id, bmp)
                    return@withContext bmp
                }
            }
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(contentUri))
                val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                if (dur > 0L) {
                    dao.updateDurationIfMissing(id, dur)
                }
                if (isAudio) {
                    // 音频优先尝试内嵌专辑封面
                    val pic = retriever.embeddedPicture
                    if (pic != null && pic.isNotEmpty()) {
                        val bmp = BitmapFactory.decodeByteArray(pic, 0, pic.size)
                        if (bmp != null) {
                            val scaled = scaleDown(bmp, TARGET_WIDTH)
                            if (scaled !== bmp) bmp.recycle()
                            runCatching { file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 78, it) } }
                            memCache.put(id, scaled)
                            return@withContext scaled
                        }
                    }
                    return@withContext null
                }

                val raw = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(0L)
                    ?: return@withContext null
                val scaled = scaleDown(raw, TARGET_WIDTH)
                if (scaled !== raw) raw.recycle()
                runCatching {
                    file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 78, it) }
                }
                memCache.put(id, scaled)
                scaled
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    /** 入库时把页面封面（专辑封面 / og:image）异步缓存到本地磁盘，跳过明显通用 Logo */
    suspend fun cacheRemoteCover(id: Long, coverUrl: String) = withContext(Dispatchers.IO) {
        if (id <= 0L || !coverUrl.startsWith("http")) return@withContext
        val lower = coverUrl.lowercase()
        if (lower.contains("qishui_logo") || lower.contains("/logo.") || lower.contains("favicon")) return@withContext
        val file = File(diskDir, "$id.jpg")
        runCatching {
            val raw = java.net.URL(coverUrl).openStream().use { BitmapFactory.decodeStream(it) } ?: return@withContext
            val scaled = scaleDown(raw, TARGET_WIDTH)
            if (scaled !== raw) raw.recycle()
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            memCache.put(id, scaled)
        }
    }

    /** 供纯音频播放器加载封面：优先本地内嵌封面，其次远程封面 URL */
    suspend fun loadCover(id: Long, contentUri: String?, coverUrl: String?): Bitmap? {
        if (id > 0L && contentUri != null) {
            load(id, contentUri, isAudio = true)?.let { return it }
        }
        if (coverUrl.isNullOrBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                java.net.URL(coverUrl).openStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }

    private fun scaleDown(src: Bitmap, maxWidth: Int): Bitmap {
        if (src.width <= maxWidth) return src
        val ratio = maxWidth.toFloat() / src.width
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, maxWidth, h, true)
    }

    companion object {
        private const val MAX_MEM_ENTRIES = 48
        private const val TARGET_WIDTH = 360
    }
}
