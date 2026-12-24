package com.bx.xiutanmu.core.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 基于 Android Keystore（AES-256-GCM）的 AI API Key 本地加密存储。
 * 密钥永不离开系统 Keystore，磁盘只存 `IV:密文` Base64，禁止明文落盘/导出/进日志。
 */
class AiKeyStore(private val context: Context) {

    private val file: File by lazy { File(context.filesDir, "ai/key.enc") }
    private val asrFile: File by lazy { File(context.filesDir, "ai/asr_key.enc") }
    private val vlmFile: File by lazy { File(context.filesDir, "ai/vlm_key.enc") }
    private val ttsFile: File by lazy { File(context.filesDir, "ai/tts_key.enc") }

    fun saveApiKey(plain: String) = saveTo(file, plain)

    fun loadApiKey(): String? = loadFrom(file)

    fun hasApiKey(): Boolean = file.exists() && file.length() > 8L

    fun saveAsrApiKey(plain: String) = saveTo(asrFile, plain)

    fun loadAsrApiKey(): String? = loadFrom(asrFile)

    fun hasAsrApiKey(): Boolean = asrFile.exists() && asrFile.length() > 8L

    fun saveVlmApiKey(plain: String) = saveTo(vlmFile, plain)

    fun loadVlmApiKey(): String? = loadFrom(vlmFile)

    fun hasVlmApiKey(): Boolean = vlmFile.exists() && vlmFile.length() > 8L

    fun saveTtsApiKey(plain: String) = saveTo(ttsFile, plain)

    fun loadTtsApiKey(): String? = loadFrom(ttsFile)

    fun hasTtsApiKey(): Boolean = ttsFile.exists() && ttsFile.length() > 8L

    private fun saveTo(target: File, plain: String) {
        val cleaned = normalizeApiKey(plain)
        if (cleaned.isEmpty()) {
            target.delete()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(cleaned.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.getEncoder().encodeToString(cipher.iv)
        val dataB64 = Base64.getEncoder().encodeToString(encrypted)
        target.parentFile?.mkdirs()
        target.writeText("$ivB64:$dataB64")
    }

    private fun loadFrom(target: File): String? = runCatching {
        if (!target.exists()) return null
        val parts = target.readText().trim().split(':')
        if (parts.size != 2) return null
        val iv = Base64.getDecoder().decode(parts[0])
        val data = Base64.getDecoder().decode(parts[1])
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        normalizeApiKey(String(cipher.doFinal(data), Charsets.UTF_8)).ifEmpty { null }
    }.getOrNull()

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "siftkeep_ai_api_key_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        /**
         * 统一清洗 API Key：
         * - 去除首尾空白、换行符、回车符与零宽字符；
         * - 剥离首尾误粘的引号；
         * - 循环剔除误粘的 `Bearer ` 前缀（忽略大小写），确保拼装请求头时严格为单层 `Authorization: Bearer {key}`。
         */
        fun normalizeApiKey(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            var s = raw
                .replace("\uFEFF", "")
                .replace("\u200B", "")
                .replace("\r", "")
                .replace("\n", "")
                .trim()
                .trim('"', '\'')
                .trim()
            val bearerPrefix = Regex("""(?i)^bearer\s+""")
            while (bearerPrefix.containsMatchIn(s)) {
                s = s.replaceFirst(bearerPrefix, "").trim()
            }
            return s.trim('"', '\'').trim()
        }
    }
}
