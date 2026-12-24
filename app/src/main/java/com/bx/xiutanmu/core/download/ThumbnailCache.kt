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
    private val diskDir: File by lazy { File(context.cacheDir, "thumbs").apply { mkdirs() } }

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
                if (isAudio) return@withContext null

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
