package com.bx.xiutanmu.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** 抽取到的单张带时间戳关键帧 */
data class ExtractedVideoFrame(
    val timeSec: Int,
    val timestamp: String,
    val dataUrl: String,
)

/**
 * 本地离线视频智能抽帧模块（零相册污染、零云端上传）：
 * - 「当前帧」：截取播放器当前时间点 1 张高清帧（长边 <= 1280px，JPEG 85）；
 * - 「整段关键帧」：按视频时长自适应均匀抽帧（<= 30s 每 2–3 秒 1 帧；> 30s 均匀抽取 8–12 帧，每帧长边 <= 1024px，JPEG 82）。
 */
object VideoFrameExtractor {

    /** 截取指定时间点的单张高清帧（长边 <= 1280px，JPEG 85） */
    suspend fun extractCurrentFrame(
        context: Context,
        uri: Uri,
        positionMs: Long,
    ): Result<ExtractedVideoFrame> = withContext(Dispatchers.IO) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val timeUs = (positionMs.coerceAtLeast(0L)) * 1000L
                val raw = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    ?: retriever.getFrameAtTime(timeUs)
                    ?: error("无法截取当前画面帧")
                val sec = (positionMs / 1000L).toInt().coerceAtLeast(0)
                val dataUrl = encodeBitmapToDataUrl(raw, maxEdge = 1280, quality = 85)
                raw.recycle()
                ExtractedVideoFrame(sec, formatStamp(sec), dataUrl)
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    /** 整段自适应均匀抽帧（附带时间戳，每帧长边 <= 1024px，JPEG 82） */
    suspend fun extractKeyFrames(
        context: Context,
        uri: Uri,
        durationMsHint: Long = 0L,
    ): Result<List<ExtractedVideoFrame>> = withContext(Dispatchers.IO) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val metaDur = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                val durMs = if (metaDur > 0L) metaDur else durationMsHint
                val timestampsMs = computeSampleTimestampsMs(durMs)
                val frames = mutableListOf<ExtractedVideoFrame>()
                for (tMs in timestampsMs) {
                    val raw = retriever.getFrameAtTime(tMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.getFrameAtTime(tMs * 1000L)
                        ?: continue
                    val dataUrl = encodeBitmapToDataUrl(raw, maxEdge = 1024, quality = 82)
                    raw.recycle()
                    val sec = (tMs / 1000L).toInt().coerceAtLeast(0)
                    frames += ExtractedVideoFrame(sec, formatStamp(sec), dataUrl)
                }
                if (frames.isEmpty()) error("未能从该视频抽取到有效画面帧")
                frames
            } finally {
                runCatching { retriever.release() }
            }
        }
    }

    /**
     * 纯 Kotlin 可单测：按视频时长自适应计算均匀采样时间点（毫秒）。
     * - <= 30s：每 2–3 秒 1 帧（最多 10 帧）；
     * - > 30s：均匀抽取 8–12 帧（随长度在 8..12 之间自适应）。
     */
    internal fun computeSampleTimestampsMs(durationMs: Long): List<Long> {
        if (durationMs <= 1_000L) return listOf(0L)
        val durSec = durationMs / 1000.0
        val count = when {
            durSec <= 10.0 -> (durSec / 2.0).toInt().coerceIn(2, 5)
            durSec <= 30.0 -> (durSec / 3.0).toInt().coerceIn(5, 10)
            durSec <= 120.0 -> 8
            durSec <= 300.0 -> 10
            else -> 12
        }
        val startMs = (durationMs * 0.04).toLong()
        val endMs = (durationMs * 0.96).toLong().coerceAtLeast(startMs + 1L)
        val step = (endMs - startMs).toDouble() / (count - 1).coerceAtLeast(1)
        return (0 until count).map { idx -> (startMs + idx * step).toLong().coerceIn(0L, durationMs) }
    }

    internal fun formatStamp(sec: Int): String = "%02d:%02d".format(sec / 60, sec % 60)

    private fun encodeBitmapToDataUrl(raw: Bitmap, maxEdge: Int, quality: Int): String {
        val maxDim = maxOf(raw.width, raw.height)
        val scaled = if (maxDim > maxEdge) {
            val ratio = maxEdge.toFloat() / maxDim
            Bitmap.createScaledBitmap(
                raw,
                (raw.width * ratio).toInt().coerceAtLeast(1),
                (raw.height * ratio).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            raw
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        if (scaled !== raw) scaled.recycle()
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$b64"
    }
}
