package com.bx.xiutanmu.core.vault

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

/**
 * 流式分块 AES-256-GCM 加解密引擎（防大视频 OOM）：
 * - 格式：`MAGIC(4B "SKV1") + CHUNK_SIZE(4B) + [IV(12B) + CIPHERTEXT_LEN(4B) + CIPHERTEXT_WITH_16B_TAG]*`；
 * - 每个 256KB 数据块使用独立随机 12 字节 IV 与完整 GCM 认证标签，任意字节篡改均会校验失败；
 * - 内存占用恒定 < 1 MB，可流式处理数百 MB 甚至数 GB 视频文件。
 */
object ChunkedAesGcm {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'K'.code.toByte(), 'V'.code.toByte(), '1'.code.toByte())
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    const val DEFAULT_CHUNK_SIZE = 256 * 1024

    fun encryptStream(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
    ): Long {
        require(chunkSize in 4096..(4 * 1024 * 1024)) { "invalid chunkSize" }
        val rng = SecureRandom()
        val bufIn = BufferedInputStream(input, chunkSize)
        val out = DataOutputStream(BufferedOutputStream(output, chunkSize))
        out.write(MAGIC)
        out.writeInt(chunkSize)

        val plainBuf = ByteArray(chunkSize)
        var totalPlain = 0L
        while (true) {
            val read = readFullyChunk(bufIn, plainBuf)
            if (read <= 0) break
            totalPlain += read
            val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            val encrypted = cipher.doFinal(plainBuf, 0, read)
            out.write(iv)
            out.writeInt(encrypted.size)
            out.write(encrypted)
        }
        out.flush()
        return totalPlain
    }

    fun decryptStream(
        input: InputStream,
        output: OutputStream,
        key: SecretKey,
    ): Long {
        val inp = DataInputStream(BufferedInputStream(input, DEFAULT_CHUNK_SIZE))
        val magic = ByteArray(4)
        inp.readFully(magic)
        if (!magic.contentEquals(MAGIC)) throw IOException("无效的保险箱加密文件头")
        val chunkSize = inp.readInt()
        if (chunkSize !in 4096..(4 * 1024 * 1024)) throw IOException("异常的分块尺寸")

        val out = BufferedOutputStream(output, chunkSize)
        val iv = ByteArray(IV_LEN)
        var totalPlain = 0L
        while (true) {
            val firstByte = inp.read()
            if (firstByte == -1) break
            iv[0] = firstByte.toByte()
            inp.readFully(iv, 1, IV_LEN - 1)
            val cipherLen = inp.readInt()
            if (cipherLen <= 16 || cipherLen > chunkSize + 1024) throw IOException("加密块长度异常")
            val cipherBytes = ByteArray(cipherLen)
            inp.readFully(cipherBytes)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            val plain = cipher.doFinal(cipherBytes)
            out.write(plain)
            totalPlain += plain.size
        }
        out.flush()
        return totalPlain
    }

    private fun readFullyChunk(input: InputStream, buffer: ByteArray): Int {
        var offset = 0
        while (offset < buffer.size) {
            val n = input.read(buffer, offset, buffer.size - offset)
            if (n < 0) break
            offset += n
        }
        return offset
    }
}

/**
 * 6 位数字备用 PIN 加盐哈希认证（PBKDF2WithHmacSHA256，100,000 次迭代，16 字节随机盐）。
 */
object VaultPinAuth {
    private const val ALGO = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun isValidPinFormat(pin: String): Boolean = pin.length == 6 && pin.all { it.isDigit() }

    fun hashPin(pin: String): String {
        require(isValidPinFormat(pin)) { "PIN 必须为 6 位数字" }
        val salt = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
        val dk = derive(pin, salt, ITERATIONS)
        val saltB64 = Base64.getEncoder().encodeToString(salt)
        val hashB64 = Base64.getEncoder().encodeToString(dk)
        return "v1:$ITERATIONS:$saltB64:$hashB64"
    }

    fun verifyPin(pin: String, storedHash: String?): Boolean {
        if (!isValidPinFormat(pin) || storedHash.isNullOrBlank()) return false
        val parts = storedHash.trim().split(':')
        if (parts.size != 4 || parts[0] != "v1") return false
        val iters = parts[1].toIntOrNull() ?: return false
        val salt = runCatching { Base64.getDecoder().decode(parts[2]) }.getOrNull() ?: return false
        val expected = runCatching { Base64.getDecoder().decode(parts[3]) }.getOrNull() ?: return false
        val actual = derive(pin, salt, iters)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGO).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
