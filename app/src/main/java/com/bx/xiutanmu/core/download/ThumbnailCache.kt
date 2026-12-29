package com.bx.xiutanmu.core.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import com.bx.xiutanmu.core.database.DownloadDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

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

    suspend fun load(
        id: Long,
        contentUri: String,
        isAudio: Boolean,
        isPdf: Boolean = false,
        isImage: Boolean = false,
    ): Bitmap? {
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
            if (isImage) {
                return@withContext decodeImageThumbnail(id, contentUri, file)
            }
            if (isPdf) {
                return@withContext renderPdfFirstPage(id, contentUri, file)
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

    /** 入库时把页面封面（专辑封面 / og:image）异步缓存到本地磁盘，跳过通用 Logo 与电子营业执照/备案徽章 */
    suspend fun cacheRemoteCover(id: Long, coverUrl: String) = withContext(Dispatchers.IO) {
        if (id <= 0L || !coverUrl.startsWith("http")) return@withContext
        if (isBlockedCoverUrl(coverUrl)) return@withContext
        val file = File(diskDir, "$id.jpg")
        runCatching {
            val raw = java.net.URL(coverUrl).openStream().use { BitmapFactory.decodeStream(it) } ?: return@withContext
            // 排除过小图标/徽章或极端细长条幅
            if (raw.width < 120 || raw.height < 120) {
                raw.recycle()
                return@withContext
            }
            val scaled = scaleDown(raw, TARGET_WIDTH)
            if (scaled !== raw) raw.recycle()
            file.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) }
            memCache.put(id, scaled)
        }
    }

    /** 供应用内全屏看图器加载高清位图（兼容 file:// 与 SAF content://，含采样防 OOM 与 EXIF 旋转校正） */
    suspend fun loadFullImage(contentUri: String, maxEdgePx: Int = 2048): Bitmap? = withContext(Dispatchers.IO) {
        decodeSampledOrientedBitmap(contentUri, maxEdgePx)
    }

    /** 解码本地图片或 SAF 图片为轻量缩略图（采样缩放 + EXIF 旋转校正 + 磁盘缓存），失败安全返回 null */
    private fun decodeImageThumbnail(id: Long, contentUri: String, cacheFile: File): Bitmap? {
        val decoded = decodeSampledOrientedBitmap(contentUri, TARGET_WIDTH * 2) ?: return null
        val scaled = scaleDown(decoded, TARGET_WIDTH)
        if (scaled !== decoded) decoded.recycle()
        runCatching {
            cacheFile.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 82, it) }
        }
        memCache.put(id, scaled)
        return scaled
    }

    /** 统一打开裸绝对路径、file:// 本地独立副本（含 URL 编码）或 SAF content:// 输入流 */
    private fun openUriInputStream(contentUri: String): InputStream? {
        val localPath = resolveLocalFilePath(contentUri)
        if (localPath != null) {
            val f = File(localPath)
            if (f.isFile && f.canRead()) return f.inputStream()
            runCatching { android.util.Log.w(LOG_TAG, "openUriInputStream: local file missing or unreadable: $localPath") }
            return null
        }
        val uri = runCatching { Uri.parse(contentUri) }.getOrNull() ?: return null
        return runCatching { context.contentResolver.openInputStream(uri) }
            .onFailure { e ->
                runCatching { android.util.Log.w(LOG_TAG, "openUriInputStream: contentResolver failed for $contentUri: ${e.javaClass.simpleName}: ${e.message}") }
            }
            .getOrNull()
    }

    /** 按目标最大边长采样解码并应用 EXIF 方向校正 */
    private fun decodeSampledOrientedBitmap(contentUri: String, reqMaxDim: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            // 注意：inJustDecodeBounds = true 时 BitmapFactory.decodeStream 恒返回 null，绝不能对返回值判 null 提前退出
            val boundsOpened = openUriInputStream(contentUri)?.use { inp ->
                BitmapFactory.decodeStream(inp, null, bounds)
                true
            } ?: false
            if (!boundsOpened) {
                runCatching { android.util.Log.w(LOG_TAG, "decodeSampledOrientedBitmap: stream open failed for $contentUri") }
                return null
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                runCatching { android.util.Log.w(LOG_TAG, "decodeSampledOrientedBitmap: invalid bounds (${bounds.outWidth}x${bounds.outHeight}) for $contentUri") }
                return null
            }

            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqMaxDim)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = openUriInputStream(contentUri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            if (raw == null) {
                runCatching { android.util.Log.w(LOG_TAG, "decodeSampledOrientedBitmap: decodeStream returned null (sample=$sampleSize) for $contentUri") }
                return null
            }

            val orientation = readExifOrientation(contentUri)
            applyExifOrientation(raw, orientation)
        }.onFailure { e ->
            runCatching { android.util.Log.w(LOG_TAG, "decodeSampledOrientedBitmap: exception for $contentUri: ${e.javaClass.simpleName}: ${e.message}") }
        }.getOrNull()
    }

    private fun readExifOrientation(contentUri: String): Int = runCatching {
        val localPath = resolveLocalFilePath(contentUri)
        if (localPath != null) {
            ExifInterface(localPath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            openUriInputStream(contentUri)?.use { inp ->
                ExifInterface(inp).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } else {
            ExifInterface.ORIENTATION_NORMAL
        }
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
        val (degrees, flipHorizontal) = exifTransformForOrientation(orientation)
        if (degrees == 0 && !flipHorizontal) return src
        val matrix = Matrix()
        if (flipHorizontal) matrix.postScale(-1f, 1f)
        if (degrees != 0) matrix.postRotate(degrees.toFloat())
        return runCatching {
            val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            if (rotated !== src) src.recycle()
            rotated
        }.getOrDefault(src)
    }

    /** 使用 Android 原生 PdfRenderer 渲染 PDF 首页为白底轻量缩略图并缓存（失败返回 null 回退纸感占位） */
    private fun renderPdfFirstPage(id: Long, contentUri: String, cacheFile: File): Bitmap? {
        val tempPdf = File(context.cacheDir, "pdf_thumb_${id}_${System.nanoTime()}.pdf")
        return try {
            context.contentResolver.openInputStream(Uri.parse(contentUri))?.use { input ->
                tempPdf.outputStream().use { out -> input.copyTo(out) }
            } ?: return null
            val pfd = android.os.ParcelFileDescriptor.open(tempPdf, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            pfd.use { fd ->
                android.graphics.pdf.PdfRenderer(fd).use { renderer ->
                    if (renderer.pageCount <= 0) return null
                    renderer.openPage(0).use { page ->
                        val ratio = TARGET_WIDTH.toFloat() / page.width.coerceAtLeast(1)
                        val w = TARGET_WIDTH
                        val h = (page.height * ratio).toInt().coerceIn(180, 640)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        android.graphics.Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        runCatching {
                            cacheFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                        }
                        memCache.put(id, bmp)
                        bmp
                    }
                }
            }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { tempPdf.delete() }
        }
    }

    /** 补写本地音视频缺失时长（durationMs <= 0）到数据库，供入库后与体检修复调用 */
    suspend fun backfillDurationIfMissing(id: Long, contentUri: String): Long = withContext(Dispatchers.IO) {
        if (id <= 0L || contentUri.isBlank()) return@withContext 0L
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(contentUri))
            val dur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            if (dur > 0L) {
                dao.updateDurationIfMissing(id, dur)
            }
            dur
        } catch (_: Throwable) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** 检查本地是否已有缓存封面 */
    fun hasCachedCover(id: Long): Boolean {
        if (id <= 0L) return false
        if (memCache.get(id) != null) return true
        val file = File(diskDir, "$id.jpg")
        return file.exists() && file.length() > 512L
    }

    /** 强制清除旧封面缓存并从本地视频/音频重新提取缩略图（修复缺图或误取徽章封面的条目） */
    suspend fun forceRefreshThumbnail(id: Long, contentUri: String, isAudio: Boolean): Bitmap? =
        withContext(Dispatchers.IO) {
            memCache.remove(id)
            runCatching { File(diskDir, "$id.jpg").delete() }
            load(id, contentUri, isAudio)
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
        private const val LOG_TAG = "ThumbnailCache"
        private const val MAX_MEM_ENTRIES = 48
        private const val TARGET_WIDTH = 360

        /**
         * 将 `contentUri` 解析为本地文件系统路径（兼容裸绝对路径、`file://` 与百分号编码的中文/空格路径）；
         * 若为 `content://` 或空串则返回 `null`（交由 `ContentResolver` 打开）。纯 Kotlin 便于单测。
         */
        fun resolveLocalFilePath(contentUri: String?): String? {
            val raw = contentUri?.trim().orEmpty()
            if (raw.isEmpty()) return null
            if (raw.startsWith("/")) return raw
            if (raw.startsWith("file://", ignoreCase = true)) {
                val stripped = raw.substring("file://".length)
                if (stripped.isEmpty()) return null
                return runCatching {
                    java.net.URLDecoder.decode(stripped.replace("+", "%2B"), "UTF-8")
                }.getOrDefault(stripped)
            }
            return null
        }

        /** 计算 2 的幂次采样率，避免高清原图解码 OOM（纯 Kotlin，便于单元测试） */
        fun computeInSampleSize(srcWidth: Int, srcHeight: Int, reqMaxDim: Int): Int {
            if (srcWidth <= 0 || srcHeight <= 0 || reqMaxDim <= 0) return 1
            var inSampleSize = 1
            val maxSide = maxOf(srcWidth, srcHeight)
            while (maxSide / (inSampleSize * 2) >= reqMaxDim) {
                inSampleSize *= 2
            }
            return inSampleSize.coerceAtLeast(1)
        }

        /** 根据 EXIF Orientation 常量返回 `(旋转角度, 是否水平翻转)`（纯 Kotlin，便于单元测试） */
        fun exifTransformForOrientation(orientation: Int): Pair<Int, Boolean> = when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> 0 to true
            ExifInterface.ORIENTATION_ROTATE_180 -> 180 to false
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> 180 to true
            ExifInterface.ORIENTATION_TRANSPOSE -> 90 to true
            ExifInterface.ORIENTATION_ROTATE_90 -> 90 to false
            ExifInterface.ORIENTATION_TRANSVERSE -> 270 to true
            ExifInterface.ORIENTATION_ROTATE_270 -> 270 to false
            else -> 0 to false
        }

        /** 排除页脚、备案、电子营业执照、通用 Logo 与小徽章图标 URL */
        fun isBlockedCoverUrl(url: String?): Boolean {
            val lower = url?.trim()?.lowercase().orEmpty()
            if (lower.isEmpty()) return true
            val blockedKeywords = listOf(
                "qishui_logo", "/logo.", "logo_", "favicon",
                "license", "beian", "badge", "/icon", "icon_",
                "gongshang", "zhizhao", "cert", "footer", "icp", "police",
            )
            return blockedKeywords.any { lower.contains(it) }
        }
    }
}
