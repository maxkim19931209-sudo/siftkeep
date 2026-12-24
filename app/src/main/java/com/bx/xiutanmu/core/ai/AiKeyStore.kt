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

    fun saveApiKey(plain: String) {
        val trimmed = plain.trim()
        if (trimmed.isEmpty()) {
            file.delete()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.getEncoder().encodeToString(cipher.iv)
        val dataB64 = Base64.getEncoder().encodeToString(encrypted)
        file.parentFile?.mkdirs()
        file.writeText("$ivB64:$dataB64")
    }

    fun loadApiKey(): String? = runCatching {
        if (!file.exists()) return null
        val parts = file.readText().trim().split(':')
        if (parts.size != 2) return null
        val iv = Base64.getDecoder().decode(parts[0])
        val data = Base64.getDecoder().decode(parts[1])
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    }.getOrNull()

    fun hasApiKey(): Boolean = file.exists() && file.length() > 8L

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
    }
}
