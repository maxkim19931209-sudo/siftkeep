package com.bx.xiutanmu.core.download

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ExifStripperTest {

    @Test
    fun stripJpegRemovesExifAndCommentWhilePreservingImageStreamAndOriginalArray() {
        val fakeExifPayload = "Exif\u0000\u0000GPS:39.9042N,116.4074E;Camera=iPhone16Pro;Date=2026:12:27".toByteArray(Charsets.US_ASCII)
        val fakeCommentPayload = "Secret-Author-Comment".toByteArray(Charsets.US_ASCII)
        val fakeDqtPayload = byteArrayOf(0x00, 0x10, 0x11, 0x12, 0x13)
        val fakeScanData = byteArrayOf(0x01, 0x02, 0x03, 0x7F, 0x55, 0xAA.toByte())

        val jpeg = ByteArrayOutputStream().apply {
            // SOI
            write(0xFF); write(0xD8)
            // APP1 (EXIF)
            writeJpegSegment(this, 0xE1, fakeExifPayload)
            // COM (Comment)
            writeJpegSegment(this, 0xFE, fakeCommentPayload)
            // DQT (量化表，必须保留)
            writeJpegSegment(this, 0xDB, fakeDqtPayload)
            // SOS + 图像熵编码流 + EOI
            write(0xFF); write(0xDA)
            write(fakeScanData)
            write(0xFF); write(0xD9)
        }.toByteArray()

        val originalCopy = jpeg.copyOf()
        val cleaned = ExifStripper.stripBytes(jpeg)

        // 1. 原始字节数组纹丝不动
        assertArrayEquals(originalCopy, jpeg)
        // 2. 剥离后不含 GPS / 相机 / 注释敏感信息
        val cleanedAscii = String(cleaned, Charsets.ISO_8859_1)
        assertFalse(cleanedAscii.contains("GPS:39.9042N"))
        assertFalse(cleanedAscii.contains("iPhone16Pro"))
        assertFalse(cleanedAscii.contains("Secret-Author-Comment"))
        // 3. 结构完整：SOI 开头、EOI 结尾、保留 DQT 与 SOS 图像流
        assertEquals(0xFF.toByte(), cleaned[0])
        assertEquals(0xD8.toByte(), cleaned[1])
        assertEquals(0xFF.toByte(), cleaned[cleaned.size - 2])
        assertEquals(0xD9.toByte(), cleaned[cleaned.size - 1])
        assertTrue(cleaned.size < jpeg.size)
        assertTrue(cleanedAscii.contains(String(fakeScanData, Charsets.ISO_8859_1)))
    }

    @Test
    fun stripPngRemovesExifAndTextChunksWhileKeepingIhdrIdatIend() {
        val ihdrData = ByteArray(13) { it.toByte() }
        val exifData = "GPS_LAT_31.2304_CAMERA_SONY".toByteArray(Charsets.US_ASCII)
        val textData = "Author\u0000PrivateName".toByteArray(Charsets.US_ASCII)
        val idatData = byteArrayOf(0x78, 0x9C.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0x01)

        val png = ByteArrayOutputStream().apply {
            write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            writePngChunk(this, "IHDR", ihdrData)
            writePngChunk(this, "eXIf", exifData)
            writePngChunk(this, "tEXt", textData)
            writePngChunk(this, "IDAT", idatData)
            writePngChunk(this, "IEND", ByteArray(0))
        }.toByteArray()

        val cleaned = ExifStripper.stripBytes(png)
        val cleanedAscii = String(cleaned, Charsets.ISO_8859_1)

        assertFalse(cleanedAscii.contains("GPS_LAT_31.2304"))
        assertFalse(cleanedAscii.contains("PrivateName"))
        assertFalse(cleanedAscii.contains("eXIf"))
        assertFalse(cleanedAscii.contains("tEXt"))
        assertTrue(cleanedAscii.contains("IHDR"))
        assertTrue(cleanedAscii.contains("IDAT"))
        assertTrue(cleanedAscii.contains("IEND"))
    }

    @Test
    fun stripWebpRemovesExifAndXmpAndClearsVp8xFlags() {
        val vp8xPayload = ByteArray(10).apply { this[0] = 0x0C } // EXIF(0x08) | XMP(0x04)
        val exifPayload = "GPS_WEBP_LOCATION".toByteArray(Charsets.US_ASCII)
        val vp8Payload = byteArrayOf(0x11, 0x22, 0x33, 0x44)

        val body = ByteArrayOutputStream().apply {
            writeRiffChunk(this, "VP8X", vp8xPayload)
            writeRiffChunk(this, "EXIF", exifPayload)
            writeRiffChunk(this, "VP8 ", vp8Payload)
        }.toByteArray()

        val webp = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLE(this, 4 + body.size)
            write("WEBP".toByteArray(Charsets.US_ASCII))
            write(body)
        }.toByteArray()

        val cleaned = ExifStripper.stripBytes(webp)
        val cleanedAscii = String(cleaned, Charsets.ISO_8859_1)

        assertFalse(cleanedAscii.contains("GPS_WEBP_LOCATION"))
        assertFalse(cleanedAscii.contains("EXIF"))
        assertTrue(cleanedAscii.contains("VP8X"))
        assertTrue(cleanedAscii.contains("VP8 "))
        // 验证 VP8X 标志位已清除 EXIF/XMP bit
        assertEquals(0x00.toByte(), cleaned[20])
        // 验证 RIFF 头长度精确等于 cleaned.size - 8
        val riffSize = (cleaned[4].toInt() and 0xFF) or
            ((cleaned[5].toInt() and 0xFF) shl 8) or
            ((cleaned[6].toInt() and 0xFF) shl 16) or
            ((cleaned[7].toInt() and 0xFF) shl 24)
        assertEquals(cleaned.size - 8, riffSize)
    }

    private fun writeJpegSegment(out: ByteArrayOutputStream, marker: Int, payload: ByteArray) {
        out.write(0xFF)
        out.write(marker)
        val len = payload.size + 2
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(payload)
    }

    private fun writePngChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val len = data.size
        out.write((len ushr 24) and 0xFF)
        out.write((len ushr 16) and 0xFF)
        out.write((len ushr 8) and 0xFF)
        out.write(len and 0xFF)
        out.write(type.toByteArray(Charsets.US_ASCII))
        out.write(data)
        out.write(byteArrayOf(0, 0, 0, 0)) // 测试用占位 CRC
    }

    private fun writeRiffChunk(out: ByteArrayOutputStream, fourCc: String, data: ByteArray) {
        out.write(fourCc.toByteArray(Charsets.US_ASCII))
        writeIntLE(out, data.size)
        out.write(data)
        if (data.size % 2 == 1) out.write(0)
    }

    private fun writeIntLE(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 24) and 0xFF)
    }
}
