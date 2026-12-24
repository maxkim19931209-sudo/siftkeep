package com.bx.xiutanmu.core.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.bx.xiutanmu.core.download.MediaStoreWriter
import com.bx.xiutanmu.core.sniffer.FileNames
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * 原生 `MediaExtractor + MediaMuxer` 无损音轨提取器（不依赖 ffmpeg）。
 *
 * 从本地已下载的 `.mp4`（通过 `content://` Uri 读取）中寻找首个音频轨，
 * 仅对 MPEG-4 容器兼容的编码（AAC / MP4A）直接重封装为 `.m4a`，
 * 写入 `Music/Xiutanmu/` 并由 [MediaStoreWriter] 触发 `scanFile()`。
 */
class AudioExtractor(
    private val context: Context,
    private val writer: MediaStoreWriter,
) {
    suspend fun extractToM4a(sourceUri: Uri, sourceFileName: String): MediaStoreWriter.Published =
        withContext(Dispatchers.IO) {
            val outDir = File(context.cacheDir, "audio_extract").apply { mkdirs() }
            val tempOut = File(outDir, "extract_${System.currentTimeMillis()}.m4a")
            val extractor = MediaExtractor()
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            try {
                context.contentResolver.openAssetFileDescriptor(sourceUri, "r")?.use { afd ->
                    extractor.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                } ?: throw IOException("无法打开源文件")

                var audioTrackIndex = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        audioTrackIndex = i
                        audioFormat = fmt
                        break
                    }
                }
                if (audioTrackIndex < 0 || audioFormat == null) {
                    throw IOException("未在视频中找到音轨")
                }

                val audioMime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()
                if (audioMime != MediaFormat.MIMETYPE_AUDIO_AAC) {
                    throw IOException("不支持无损封装为 M4A 的音频编码：$audioMime")
                }

                extractor.selectTrack(audioTrackIndex)
                muxer = MediaMuxer(tempOut.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val outTrack = muxer.addTrack(audioFormat)
                muxer.start()
                muxerStarted = true

                val maxInput = if (audioFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                    audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceAtLeast(DEFAULT_BUFFER_SIZE)
                } else {
                    DEFAULT_BUFFER_SIZE
                }
                val buffer = ByteBuffer.allocate(maxInput)
                val info = MediaCodec.BufferInfo()
                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = mapSampleFlags(extractor.sampleFlags)
                    muxer.writeSampleData(outTrack, buffer, info)
                    extractor.advance()
                }

                muxer.stop()
                muxerStarted = false
                muxer.release()
                muxer = null

                if (!tempOut.exists() || tempOut.length() == 0L) {
                    throw IOException("提取结果为空")
                }

                val baseName = sourceFileName.substringBeforeLast('.', sourceFileName)
                val targetName = TitleCleaner.toFileName(baseName, "m4a", FileNames.sanitize("$baseName.m4a"))
                writer.publishFile(tempOut, targetName, "audio/mp4", MediaKind.AUDIO)
            } finally {
                runCatching { extractor.release() }
                if (muxer != null) {
                    if (muxerStarted) runCatching { muxer.stop() }
                    runCatching { muxer.release() }
                }
                tempOut.delete()
            }
        }

    private fun mapSampleFlags(sampleFlags: Int): Int {
        var flags = 0
        if ((sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
            flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
        }
        return flags
    }

    companion object {
        private const val DEFAULT_BUFFER_SIZE = 256 * 1024
    }
}
