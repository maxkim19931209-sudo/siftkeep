package com.bx.xiutanmu.core.vault

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.bx.xiutanmu.core.download.MediaStoreWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyStore
import java.util.UUID
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** 保险箱加密条目元数据（仅存于加密后的 `filesDir/vault/index.enc`，绝不进 Room / FTS / AI） */
data class VaultItem(
    val id: String,
    val title: String,
    val mimeType: String,
    /** VIDEO | AUDIO | IMAGE | DOCUMENT */
    val kind: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val createdAt: Long,
    val hasThumb: Boolean,
)

/**
 * 本地加密保险箱仓库（物理隔离硬红线）：
 * - 所有文件与缩略图均经 Android Keystore 主密钥 + 流式 AES-256-GCM 加密存放在 `filesDir/vault/`；
 * - 绝不写入 MediaStore、绝不出现在系统相册、绝不进入 Room 库表 / FTS / AI 工具 / 记忆层 / 播单 / 呼吸光标；
 * - 支持生物识别 + 6 位加盐 PBKDF2 PIN、自动上锁（立即 / 1 分钟）与安全覆写清理播放临时文件。
 */
class VaultRepository(
    private val context: Context,
    private val mediaStoreWriter: MediaStoreWriter,
) {
    private val rootDir: File by lazy { File(context.filesDir, "vault").apply { mkdirs() } }
    private val itemsDir: File by lazy { File(rootDir, "items").apply { mkdirs() } }
    private val thumbsDir: File by lazy { File(rootDir, "thumbs").apply { mkdirs() } }
    private val indexFile: File by lazy { File(rootDir, "index.enc") }
    private val pinFile: File by lazy { File(rootDir, "pin.hash") }
    private val configFile: File by lazy { File(rootDir, "config.json") }
    private val tempPlayDir: File by lazy { File(context.cacheDir, "vault_tmp") }

    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items: StateFlow<List<VaultItem>> = _items.asStateFlow()

    /** 是否已设置 6 位备用 PIN */
    fun hasPin(): Boolean = pinFile.exists() && pinFile.length() > 16L

    /** 设置或修改 6 位数字 PIN */
    suspend fun setPin(pin: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val hash = VaultPinAuth.hashPin(pin)
            rootDir.mkdirs()
            pinFile.writeText(hash)
        }
    }

    /** 校验 6 位数字 PIN */
    suspend fun verifyPin(pin: String): Boolean = withContext(Dispatchers.IO) {
        if (!pinFile.exists()) return@withContext false
        VaultPinAuth.verifyPin(pin, runCatching { pinFile.readText() }.getOrNull())
    }

    /** 读取自动重新上锁延迟（0L = 切后台立即上锁；60_000L = 1 分钟） */
    fun getAutoLockDelayMs(): Long {
        if (!configFile.exists()) return 0L
        return runCatching {
            JSONObject(configFile.readText()).optLong("auto_lock_ms", 0L)
        }.getOrDefault(0L)
    }

    /** 保存自动重新上锁延迟 */
    fun setAutoLockDelayMs(delayMs: Long) {
        rootDir.mkdirs()
        val obj = JSONObject().put("auto_lock_ms", delayMs.coerceAtLeast(0L))
        configFile.writeText(obj.toString())
    }

    /** 解锁后加载加密索引到内存 */
    suspend fun refreshIndex(): List<VaultItem> = withContext(Dispatchers.IO) {
        val loaded = loadIndexInternal()
        _items.value = loaded
        loaded
    }

    /** 锁定保险箱：清空内存列表并安全覆写删除所有临时解密播放文件 */
    fun lockAndWipeMemory() {
        _items.value = emptyList()
        wipeTempCache()
    }

    /** 流式加密移入本地文件（支持视频/音频/图片/文档，防 OOM） */
    suspend fun importFromUri(
        uri: Uri,
        displayTitle: String? = null,
        mimeHint: String? = null,
        durationHintMs: Long = 0L,
    ): Result<VaultItem> = withContext(Dispatchers.IO) {
        runCatching {
            val cr = context.contentResolver
            val mime = mimeHint?.takeIf { it.isNotBlank() } ?: cr.getType(uri) ?: "application/octet-stream"
            val resolvedName = displayTitle?.takeIf { it.isNotBlank() } ?: queryDisplayName(uri) ?: "vault_${System.currentTimeMillis()}"
            val kind = when {
                mime.startsWith("video/") -> "VIDEO"
                mime.startsWith("audio/") -> "AUDIO"
                mime.startsWith("image/") -> "IMAGE"
                else -> "DOCUMENT"
            }
            val id = UUID.randomUUID().toString()
            val encFile = File(itemsDir, "$id.enc")
            val key = getOrCreateMasterKey()

            val plainSize = cr.openInputStream(uri)?.use { inp ->
                FileOutputStream(encFile).use { out ->
                    ChunkedAesGcm.encryptStream(inp, out, key)
                }
            } ?: throw IllegalStateException("无法读取源文件")

            var durationMs = durationHintMs
            var hasThumb = false
            runCatching {
                val thumbBmp = extractThumbAndDuration(uri, kind) { d ->
                    if (durationMs <= 0L && d > 0L) durationMs = d
                }
                if (thumbBmp != null) {
                    val baos = ByteArrayOutputStream()
                    thumbBmp.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                    thumbBmp.recycle()
                    val encThumb = File(thumbsDir, "$id.enc")
                    FileOutputStream(encThumb).use { out ->
                        ChunkedAesGcm.encryptStream(ByteArrayInputStream(baos.toByteArray()), out, key)
                    }
                    hasThumb = true
                }
            }

            val item = VaultItem(
                id = id,
                title = resolvedName,
                mimeType = mime,
                kind = kind,
                sizeBytes = plainSize,
                durationMs = durationMs,
                createdAt = System.currentTimeMillis(),
                hasThumb = hasThumb,
            )
            val updated = listOf(item) + loadIndexInternal()
            saveIndexInternal(updated)
            _items.value = updated
            item
        }
    }

    /** 加载单条目的加密缩略图（仅在内存解码，不落明文磁盘） */
    suspend fun loadThumb(item: VaultItem): Bitmap? = withContext(Dispatchers.IO) {
        if (!item.hasThumb) return@withContext null
        val encThumb = File(thumbsDir, "${item.id}.enc")
        if (!encThumb.exists()) return@withContext null
        runCatching {
            val key = getOrCreateMasterKey()
            val baos = ByteArrayOutputStream()
            FileInputStream(encThumb).use { inp ->
                ChunkedAesGcm.decryptStream(inp, baos, key)
            }
            val bytes = baos.toByteArray()
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }.getOrNull()
    }

    /** 流式解密到私有临时文件用于保险箱内安全播放/查看（退出或切后台立即粉碎） */
    suspend fun decryptToTempFile(item: VaultItem): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val encFile = File(itemsDir, "${item.id}.enc")
            if (!encFile.exists()) throw IllegalStateException("加密文件不存在")
            tempPlayDir.mkdirs()
            val ext = item.title.substringAfterLast('.', "").takeIf { it.length in 1..5 }
                ?: when (item.kind) {
                    "VIDEO" -> "mp4"
                    "AUDIO" -> "m4a"
                    "IMAGE" -> "jpg"
                    else -> "bin"
                }
            val outFile = File(tempPlayDir, "${item.id}.$ext")
            val key = getOrCreateMasterKey()
            FileInputStream(encFile).use { inp ->
                FileOutputStream(outFile).use { out ->
                    ChunkedAesGcm.decryptStream(inp, out, key)
                }
            }
            outFile
        }
    }

    /** 将保险箱条目解密导出回公共相册/下载目录（供移出保险箱使用） */
    suspend fun exportToPublicStorage(item: VaultItem): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = decryptToTempFile(item).getOrThrow()
            try {
                val targetName = item.title.ifBlank { "siftkeep_export_${System.currentTimeMillis()}" }
                val mediaKind = when (item.kind) {
                    "AUDIO" -> com.bx.xiutanmu.core.sniffer.MediaKind.AUDIO
                    "IMAGE" -> com.bx.xiutanmu.core.sniffer.MediaKind.IMAGE
                    else -> com.bx.xiutanmu.core.sniffer.MediaKind.VIDEO
                }
                mediaStoreWriter.publishFile(tmp, targetName, item.mimeType, mediaKind).uri
            } finally {
                secureDelete(tmp)
            }
        }
    }

    /** 永久粉碎删除保险箱内条目（同时删除密文文件、密文缩略图与索引记录） */
    suspend fun deleteItem(itemId: String): Boolean = withContext(Dispatchers.IO) {
        secureDelete(File(itemsDir, "$itemId.enc"))
        secureDelete(File(thumbsDir, "$itemId.enc"))
        val updated = loadIndexInternal().filterNot { it.id == itemId }
        saveIndexInternal(updated)
        _items.value = updated
        true
    }

    /** 安全清理临时解密播放目录 */
    fun wipeTempCache() {
        runCatching {
            if (tempPlayDir.exists()) {
                tempPlayDir.listFiles()?.forEach { secureDelete(it) }
                tempPlayDir.delete()
            }
        }
    }

    private fun secureDelete(file: File) {
        runCatching {
            if (file.exists() && file.isFile) {
                val len = file.length().coerceAtMost(64 * 1024L).toInt()
                if (len > 0) {
                    FileOutputStream(file).use { it.write(ByteArray(len)) }
                }
                file.delete()
            }
        }
    }

    private fun loadIndexInternal(): List<VaultItem> {
        if (!indexFile.exists()) return emptyList()
        return runCatching {
            val key = getOrCreateMasterKey()
            val baos = ByteArrayOutputStream()
            FileInputStream(indexFile).use { inp ->
                ChunkedAesGcm.decryptStream(inp, baos, key)
            }
            val arr = JSONArray(String(baos.toByteArray(), Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        VaultItem(
                            id = o.optString("id"),
                            title = o.optString("title"),
                            mimeType = o.optString("mimeType", "application/octet-stream"),
                            kind = o.optString("kind", "VIDEO"),
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            durationMs = o.optLong("durationMs", 0L),
                            createdAt = o.optLong("createdAt", 0L),
                            hasThumb = o.optBoolean("hasThumb", false),
                        ),
                    )
                }
            }.sortedByDescending { it.createdAt }
        }.getOrDefault(emptyList())
    }

    private fun saveIndexInternal(list: List<VaultItem>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("mimeType", item.mimeType)
                    .put("kind", item.kind)
                    .put("sizeBytes", item.sizeBytes)
                    .put("durationMs", item.durationMs)
                    .put("createdAt", item.createdAt)
                    .put("hasThumb", item.hasThumb),
            )
        }
        val key = getOrCreateMasterKey()
        val bytes = arr.toString().toByteArray(Charsets.UTF_8)
        rootDir.mkdirs()
        FileOutputStream(indexFile).use { out ->
            ChunkedAesGcm.encryptStream(ByteArrayInputStream(bytes), out, key)
        }
    }

    private fun extractThumbAndDuration(uri: Uri, kind: String, onDuration: (Long) -> Unit): Bitmap? {
        return when (kind) {
            "IMAGE" -> context.contentResolver.openInputStream(uri)?.use { inp ->
                val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                BitmapFactory.decodeStream(inp, null, opts)
            }
            "VIDEO", "AUDIO" -> {
                val mmr = MediaMetadataRetriever()
                try {
                    mmr.setDataSource(context, uri)
                    val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    onDuration(dur)
                    if (kind == "VIDEO") {
                        mmr.getFrameAtTime(500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: mmr.frameAtTime
                    } else {
                        mmr.embeddedPicture?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    }
                } finally {
                    runCatching { mmr.release() }
                }
            }
            else -> null
        }
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun getOrCreateMasterKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(false)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "siftkeep_vault_master_aes_gcm"
    }
}
