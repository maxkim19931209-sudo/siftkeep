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

    /**
     * 解析当前 TTS 请求应使用的 API Key：
     * - 优先采用用户当前输入框中刚填入的新 Key；
     * - 当目标为小米 MiMo TTS 时，若已存 TTS Key 为空或明显是旧 Fish Audio Key（`sk-fish-`），
     *   自动复用已保存的 MiMo ASR Key，避免从 Fish 切换至 MiMo 后因残留旧 Key 触发 401。
     */
    fun resolveTtsApiKey(isMiMoTts: Boolean, inputOverride: String? = null): String {
        val typed = normalizeApiKey(inputOverride)
        if (typed.isNotEmpty()) return typed
        val savedTts = normalizeApiKey(loadTtsApiKey())
        if (isMiMoTts) {
            val isStaleFishKey = savedTts.startsWith("sk-fish-", ignoreCase = true)
            if (savedTts.isEmpty() || isStaleFishKey) {
                val asrKey = normalizeApiKey(loadAsrApiKey())
                if (asrKey.isNotEmpty()) return asrKey
            }
        }
        return savedTts
    }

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
        /** 判断请求目标是否为小米 MiMo 官方接口域名（鉴权需用 `api-key: <Key>`，禁用 `Authorization: Bearer`） */
        fun isXiaomiMiMoUrl(url: String): Boolean =
            url.trim().lowercase(java.util.Locale.ROOT).contains("xiaomimimo.com")

        /**
         * 统一挂载 AI / ASR / TTS 鉴权请求头（严禁打印 Key 明文）：
         * - 当目标 URL 包含 `xiaomimimo.com` 时，严格使用 `api-key: <Key>`（不加 `Bearer ` 前缀，不发送 `Authorization`）；
         * - 其他 OpenAI 兼容服务保持标准 `Authorization: Bearer <Key>`。
         */
        fun applyAuthHeader(
            builder: okhttp3.Request.Builder,
            url: String,
            rawApiKey: String?,
        ): okhttp3.Request.Builder {
            val cleanKey = normalizeApiKey(rawApiKey)
            if (cleanKey.isEmpty()) return builder
            return if (isXiaomiMiMoUrl(url)) {
                builder.removeHeader("Authorization").header("api-key", cleanKey)
            } else {
                builder.removeHeader("api-key").header("Authorization", "Bearer $cleanKey")
            }
        }
    }
}
