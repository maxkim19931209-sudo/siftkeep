package com.bx.xiutanmu.core.nas

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.bx.xiutanmu.core.settings.NasProtocol
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 基于 Android Keystore（AES-256-GCM）的 NAS 凭证本地加密存储（按协议分文件隔离，零第三方加密 SDK）。
 * 密钥永不离开系统 Keystore，磁盘只存 `IV:密文` Base64，不落明文。
 */
class NasCredentialStore(private val context: Context) {

    private val legacyFile: File by lazy { File(context.filesDir, "nas/cred.enc") }

    private fun fileFor(protocol: NasProtocol?): File =
        if (protocol == null) legacyFile
        else File(context.filesDir, "nas/cred_${protocol.name.lowercase()}.enc")

    fun hasSecret(protocol: NasProtocol): Boolean = fileFor(protocol).exists() || legacyFile.exists()

    fun saveSecret(plain: String, protocol: NasProtocol? = null) {
        val target = fileFor(protocol)
        if (plain.isBlank()) {
            target.delete()
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.getEncoder().encodeToString(cipher.iv)
        val dataB64 = Base64.getEncoder().encodeToString(encrypted)
        target.parentFile?.mkdirs()
        target.writeText("$ivB64:$dataB64")
    }

    fun loadSecret(protocol: NasProtocol? = null): String? {
        val primary = fileFor(protocol)
        val target = when {
            primary.exists() -> primary
            protocol == NasProtocol.WEBHOOK && legacyFile.exists() -> legacyFile
            else -> return null
        }
        return runCatching {
            val parts = target.readText().trim().split(':')
            if (parts.size != 2) return null
            val iv = Base64.getDecoder().decode(parts[0])
            val data = Base64.getDecoder().decode(parts[1])
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        }.getOrNull()
    }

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
        private const val KEY_ALIAS = "xiutanmu_nas_aes_gcm"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
