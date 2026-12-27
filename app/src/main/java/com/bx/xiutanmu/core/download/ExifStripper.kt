package com.bx.xiutanmu.core.download

import android.content.Context
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 分享前零解码字节级 EXIF / 敏感元数据剥离器（v1.1 图片隐私兜底）：
 * - 不解码 Bitmap、不重压缩像素，100% 保持原画质与分辨率；
 * - 仅操作临时副本，绝不修改 SAF 目录或相册中的原始图片文件；
 * - 支持格式：
 *   1. **JPEG**（`FF D8`）：无损跳过 `APP1`（`FF E1`，含 EXIF/GPS/拍摄时间/相机型号/XMP）、`APP13`（`FF ED`，IPTC/Photoshop）与 `COM`（`FF FE` 注释），
 *      完整保留 `DQT`/`SOF`/`DHT`/`APP0`(JFIF)/`APP2`(ICC 色彩配置)/`SOS` 及全部熵编码图像流直至 `EOI`；
 *   2. **PNG**（`89 50 4E 47 0D 0A 1A 0A`）：按 Chunk 流式过滤 `eXIf`、`tEXt`、`zTXt`、`iTXt`、`tIME`，
 *      完整保留 `IHDR`、`PLTE`、`IDAT`、`IEND` 及色彩/透明块；
 *   3. **WebP**（`RIFF....WEBP`）：剥离 `EXIF` 与 `XMP ` Chunk，并同步修正 RIFF 总长度与 `VP8X` 标志位；
 *   4. 其他格式原样透传，确保绝不破坏文件。
 */
object ExifStripper {

    private const val SHARE_CACHE_DIR = "shared_clean"
    private val CACHE_TTL_MS = TimeUnit.HOURS.toMillis(24)

    /** 判断该 MIME 或文件名是否适合走图片零解码 EXIF 剥离 */
    fun isSupportedImage(mimeType: String?, fileName: String? = null): Boolean {
        val m = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (m == "image/jpeg" || m == "image/jpg" || m == "image/png" || m == "image/webp") return true
        val n = fileName?.trim()?.lowercase(Locale.US).orEmpty()
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
    }

    /**
     * 纯 Kotlin 可单测：对原始图片字节数组执行零解码无损元数据剥离，返回剥离后的新字节数组（绝不原地修改 [input]）。
     */
    fun stripBytes(input: ByteArray): ByteArray {
        if (input.size < 12) return input.copyOf()
        return when {
            isJpeg(input) -> stripJpeg(input)
            isPng(input) -> stripPng(input)
            isWebp(input) -> stripWebp(input)
            else -> input.copyOf()
        }
    }

    /**
     * 从任意 `content://` 或 `file://` URI 读取图片并在应用私有缓存目录生成无 EXIF 临时副本。
     * - 严禁改动源文件；
     * - 顺手清理超过 24 小时的历史分享临时副本；
     * - 若读取或处理失败返回 `null`（调用方可安全回退原分享流程）。
     */
    fun stripUriToTempFile(
        context: Context,
        sourceUri: Uri,
        mimeType: String,
        displayNameHint: String? = null,
    ): File? {
        val raw = runCatching {
            when (sourceUri.scheme) {
                "file" -> sourceUri.path?.let { File(it).takeIf(File::isFile)?.readBytes() }
                else -> context.contentResolver.openInputStream(sourceUri)?.use(InputStream::readBytes)
            }
        }.getOrNull() ?: return null
        if (raw.isEmpty()) return null

        val cleaned = runCatching { stripBytes(raw) }.getOrElse { return null }
        val dir = File(context.cacheDir, SHARE_CACHE_DIR).apply { if (!exists()) mkdirs() }
        pruneOldTempFiles(dir)

        val ext = resolveExtension(raw, mimeType, displayNameHint)
        val baseName = displayNameHint
            ?.substringBeforeLast('.')
            ?.replace(Regex("""[^\w\u4e00-\u9fa5\-]+"""), "_")
            ?.trim('_')
            ?.take(36)
            ?.ifBlank { null }
            ?: "siftkeep_share"
        val outFile = File(dir, "${baseName}_${System.currentTimeMillis()}.$ext")
        return runCatching {
            outFile.writeBytes(cleaned)
            outFile
        }.getOrNull()
    }

    private fun pruneOldTempFiles(dir: File) {
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f ->
            if (f.isFile && now - f.lastModified() > CACHE_TTL_MS) {
                runCatching { f.delete() }
            }
        }
    }

    private fun resolveExtension(bytes: ByteArray, mimeType: String, hint: String?): String = when {
        isJpeg(bytes) -> "jpg"
        isPng(bytes) -> "png"
        isWebp(bytes) -> "webp"
        mimeType.contains("png", true) -> "png"
        mimeType.contains("webp", true) -> "webp"
        mimeType.contains("jpeg", true) || mimeType.contains("jpg", true) -> "jpg"
        else -> hint?.substringAfterLast('.', "")?.lowercase(Locale.US)?.ifBlank { "jpg" } ?: "jpg"
    }

    private fun isJpeg(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()

    private fun isPng(b: ByteArray): Boolean =
        b.size >= 8 &&
            b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte() &&
            b[4] == 0x0D.toByte() && b[5] == 0x0A.toByte() && b[6] == 0x1A.toByte() && b[7] == 0x0A.toByte()

    private fun isWebp(b: ByteArray): Boolean =
        b.size >= 12 &&
            b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() && b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte()

    /**
     * JPEG 零解码段级剥离：
     * 跳过 APP1 (0xE1: EXIF/GPS/XMP)、APP13 (0xED: IPTC)、COM (0xFE: 注释)；
     * 到达 SOS (0xDA) 后原样拷贝剩余全部压缩扫描数据直到文件尾（EOI 0xD9）。
     */
    private fun stripJpeg(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(src.size)
        out.write(0xFF)
        out.write(0xD8)
        var pos = 2
        val len = src.size

        while (pos < len) {
            if (src[pos] != 0xFF.toByte()) {
                // 非预期字节：安全起见原样返回副本，绝不损坏原图
                return src.copyOf()
            }
            // 跳过连续的 0xFF 填充字节
            while (pos < len && src[pos] == 0xFF.toByte()) pos++
            if (pos >= len) break
            val marker = src[pos].toInt() and 0xFF
            pos++

            // EOI (0xD9)：写入结束标记并完成
            if (marker == 0xD9) {
                out.write(0xFF)
                out.write(0xD9)
                return out.toByteArray()
            }

            // 独立无长度字段标记：RST0..RST7 (0xD0..0xD7)、TEM (0x01)
            if (marker in 0xD0..0xD7 || marker == 0x01) {
                out.write(0xFF)
                out.write(marker)
                continue
            }

            // SOS (0xDA)：从这里开始直到文件末尾全是压缩图像数据与 EOI，原样高速拷贝
            if (marker == 0xDA) {
                out.write(0xFF)
                out.write(0xDA)
                out.write(src, pos, len - pos)
                return out.toByteArray()
            }

            // 读取 2 字节大端段长度（包含自身 2 字节）
            if (pos + 2 > len) return src.copyOf()
            val segLen = ((src[pos].toInt() and 0xFF) shl 8) or (src[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > len) return src.copyOf()

            val shouldStrip = marker == 0xE1 || // APP1 (EXIF / GPS / XMP)
                marker == 0xED || // APP13 (IPTC / Photoshop)
                marker == 0xFE    // COM (注释)

            if (!shouldStrip) {
                out.write(0xFF)
                out.write(marker)
                out.write(src, pos, segLen)
            }
            pos += segLen
        }
        return out.toByteArray()
    }

    /**
     * PNG 零解码 Chunk 级剥离：
     * 跳过 `eXIf`、`tEXt`、`zTXt`、`iTXt`、`tIME`，原样保留其他所有 Chunk（含原始 CRC）。
     */
    private fun stripPng(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(src.size)
        out.write(src, 0, 8)
        var pos = 8
        val len = src.size

        while (pos + 12 <= len) {
            val chunkLen = readIntBE(src, pos)
            if (chunkLen < 0 || pos.toLong() + 12L + chunkLen.toLong() > len.toLong()) {
                return src.copyOf()
            }
            val type = String(src, pos + 4, 4, Charsets.US_ASCII)
            val totalChunkBytes = 12 + chunkLen
            val shouldStrip = type == "eXIf" || type == "tEXt" || type == "zTXt" || type == "iTXt" || type == "tIME"
            if (!shouldStrip) {
                out.write(src, pos, totalChunkBytes)
            }
            pos += totalChunkBytes
            if (type == "IEND") break
        }
        return out.toByteArray()
    }

    /**
     * WebP (RIFF) 零解码 Chunk 级剥离：
     * 跳过 `EXIF` 与 `XMP ` Chunk，清除 `VP8X` 中的 EXIF(0x08) / XMP(0x04) 标志位，并更新 RIFF 文件头总长度。
     */
    private fun stripWebp(src: ByteArray): ByteArray {
        val body = ByteArrayOutputStream(src.size)
        var pos = 12
        val len = src.size

        while (pos + 8 <= len) {
            val fourCc = String(src, pos, 4, Charsets.US_ASCII)
            val chunkLen = readIntLE(src, pos + 4)
            if (chunkLen < 0) return src.copyOf()
            val paddedLen = chunkLen + (chunkLen and 1)
            val totalBytes = 8 + paddedLen
            if (pos.toLong() + totalBytes.toLong() > len.toLong()) return src.copyOf()

            if (fourCc != "EXIF" && fourCc != "XMP ") {
                if (fourCc == "VP8X" && chunkLen >= 1) {
                    val copy = src.copyOfRange(pos, pos + totalBytes)
                    // 清除 VP8X 标志位中的 EXIF (bit 3 = 0x08) 与 XMP (bit 2 = 0x04)
                    copy[8] = (copy[8].toInt() and 0xF3).toByte()
                    body.write(copy)
                } else {
                    body.write(src, pos, totalBytes)
                }
            }
            pos += totalBytes
        }

        val bodyBytes = body.toByteArray()
        val riffSize = 4 + bodyBytes.size
        val out = ByteArrayOutputStream(12 + bodyBytes.size)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        writeIntLE(out, riffSize)
        out.write("WEBP".toByteArray(Charsets.US_ASCII))
        out.write(bodyBytes)
        return out.toByteArray()
    }

    private fun readIntBE(b: ByteArray, offset: Int): Int =
        ((b[offset].toInt() and 0xFF) shl 24) or
            ((b[offset + 1].toInt() and 0xFF) shl 16) or
            ((b[offset + 2].toInt() and 0xFF) shl 8) or
            (b[offset + 3].toInt() and 0xFF)

    private fun readIntLE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16) or
            ((b[offset + 3].toInt() and 0xFF) shl 24)

    private fun writeIntLE(out: OutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }
}
