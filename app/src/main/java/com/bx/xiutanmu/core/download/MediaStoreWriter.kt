package com.bx.xiutanmu.core.download

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import com.bx.xiutanmu.core.sniffer.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.coroutines.resume

/**
 * 将文件写入系统公共媒体库，并调用 `MediaScannerConnection.scanFile()` 让相册/播放器立即可见。
 *
 * - Android 10+（API 29+）：MediaStore + RELATIVE_PATH + IS_PENDING，无需任何存储权限；
 * - Android 8–9（API 26–28）：平台限制必须写公共目录，依赖 `WRITE_EXTERNAL_STORAGE`（maxSdkVersion=28）。
 *
 * 归档目录：视频 `Movies/Siftkeep`、音频 `Music/Siftkeep`、图片 `Pictures/Siftkeep`、其他 `Download/Siftkeep`；
 * 若用户通过系统 SAF（OpenDocumentTree）指定了自定义目录，优先写入该持久化授权目录，严禁申请 `MANAGE_EXTERNAL_STORAGE`。
 */
class MediaStoreWriter(
    private val context: Context,
    private val customTreeUriProvider: () -> String? = { null },
) {

    /** 写入完成的结果 */
    data class Published(val uri: Uri, val displayPath: String)

    /** Android 10+ MediaStore 删改结果（兼容 RecoverableSecurityException） */
    sealed interface MediaOpResult {
        data object Ok : MediaOpResult
        data class NeedPermission(val intentSender: IntentSender) : MediaOpResult
        data class Failed(val message: String) : MediaOpResult
    }

    /** 兼容 Android 10+ 的 MediaStore 删除：遇 RecoverableSecurityException 返回 IntentSender 供用户授权 */
    suspend fun deleteMedia(uri: Uri): MediaOpResult = withContext(Dispatchers.IO) {
        try {
            val rows = context.contentResolver.delete(uri, null, null)
            if (rows > 0) MediaOpResult.Ok else MediaOpResult.Failed("未找到可删除的媒体记录")
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                MediaOpResult.NeedPermission(e.userAction.actionIntent.intentSender)
            } else {
                MediaOpResult.Failed(e.message ?: "无权限删除")
            }
        } catch (e: Throwable) {
            MediaOpResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** 兼容 Android 10+ 的 MediaStore 修改：遇 RecoverableSecurityException 返回 IntentSender 供用户授权 */
    suspend fun updateMedia(uri: Uri, values: ContentValues): MediaOpResult = withContext(Dispatchers.IO) {
        try {
            val rows = context.contentResolver.update(uri, values, null, null)
            if (rows > 0) MediaOpResult.Ok else MediaOpResult.Failed("未找到可修改的媒体记录")
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                MediaOpResult.NeedPermission(e.userAction.actionIntent.intentSender)
            } else {
                MediaOpResult.Failed(e.message ?: "无权限修改")
            }
        } catch (e: Throwable) {
            MediaOpResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    suspend fun publishFile(
        source: File,
        displayName: String,
        mimeType: String,
        kind: MediaKind,
        relativeSubfolder: String? = null,
    ): Published =
        publish(displayName, mimeType, kind, relativeSubfolder) { out -> source.inputStream().use { it.copyTo(out, BUFFER) } }

    /**
     * 显式导出到系统公共相册/媒体库（如 `Pictures/Siftkeep`），不走自定义 SAF 目录，
     * 确保用户点击「保存到相册」后在系统相册立即可见。
     */
    suspend fun publishToSystemGallery(
        displayName: String,
        mimeType: String,
        kind: MediaKind = MediaKind.IMAGE,
        writer: (OutputStream) -> Unit,
    ): Published = withContext(Dispatchers.IO) {
        val target = Target.of(kind)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                publishScoped(displayName, mimeType, target, subfolder = null, writer = writer)
            } catch (e: IllegalArgumentException) {
                if (target == Target.DOWNLOAD) throw e
                publishScoped(displayName, mimeType, Target.DOWNLOAD, subfolder = null, writer = writer)
            }
        } else {
            publishLegacy(displayName, mimeType, target, subfolder = null, writer = writer)
        }
    }

    /**
     * 以流的方式写入。[writer] 在 IO 线程执行。
     */
    suspend fun publish(
        displayName: String,
        mimeType: String,
        kind: MediaKind,
        relativeSubfolder: String? = null,
        writer: (OutputStream) -> Unit,
    ): Published = withContext(Dispatchers.IO) {
        val cleanSub = sanitizeSubfolder(relativeSubfolder)
        val customTree = customTreeUriProvider()?.takeIf { it.isNotBlank() }
        if (customTree != null) {
            val saf = runCatching { publishToSafTree(Uri.parse(customTree), displayName, mimeType, writer) }.getOrNull()
            if (saf != null) return@withContext saf
        }
        val target = Target.of(kind)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                publishScoped(displayName, mimeType, target, cleanSub, writer)
            } catch (e: IllegalArgumentException) {
                // MIME 与集合不匹配时（例如未知类型写入 Video 集合）回退到 Download
                if (target == Target.DOWNLOAD) throw e
                publishScoped(displayName, mimeType, Target.DOWNLOAD, cleanSub, writer)
            }
        } else {
            publishLegacy(displayName, mimeType, target, cleanSub, writer)
        }
    }

    /** 写入用户通过 SAF OpenDocumentTree 授权的自定义目录（失败返回 null 自动回退默认 MediaStore） */
    private fun publishToSafTree(
        treeUri: Uri,
        displayName: String,
        mimeType: String,
        writer: (OutputStream) -> Unit,
    ): Published? {
        val resolver = context.contentResolver
        val hasPerm = resolver.persistedUriPermissions.any { it.uri == treeUri && it.isWritePermission }
        if (!hasPerm) return null
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val createdUri = DocumentsContract.createDocument(resolver, parentDocUri, mimeType, displayName)
            ?: return null
        try {
            val out = resolver.openOutputStream(createdUri) ?: throw IOException("无法打开 SAF 输出流")
            out.use(writer)
            val label = docId.substringAfterLast(':', docId).substringAfterLast('/', docId)
            return Published(createdUri, "$label/$displayName")
        } catch (e: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
            throw e
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun publishScoped(
        displayName: String,
        mimeType: String,
        target: Target,
        subfolder: String? = null,
        writer: (OutputStream) -> Unit,
    ): Published {
        val resolver = context.contentResolver
        val collection = when (target) {
            Target.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Target.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Target.IMAGE -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            Target.DOWNLOAD -> MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relative = if (subfolder.isNullOrBlank()) "${target.publicDir}/$FOLDER" else "${target.publicDir}/$FOLDER/$subfolder"
        val finalName = uniqueScopedName(collection, relative, displayName)
        val nowMs = System.currentTimeMillis()
        val nowSec = nowMs / 1000L
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relative)
            put(MediaStore.MediaColumns.DATE_TAKEN, nowMs)
            put(MediaStore.MediaColumns.DATE_ADDED, nowSec)
            put(MediaStore.MediaColumns.DATE_MODIFIED, nowSec)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("MediaStore 插入失败")
        try {
            val out = resolver.openOutputStream(uri) ?: throw IOException("无法打开输出流")
            out.use(writer)
            val finishMs = System.currentTimeMillis()
            val finishSec = finishMs / 1000L
            resolver.update(
                uri,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    put(MediaStore.MediaColumns.DATE_TAKEN, finishMs)
                    put(MediaStore.MediaColumns.DATE_MODIFIED, finishSec)
                },
                null,
                null,
            )
            val path = queryDataPath(uri)
            if (path != null) {
                runCatching { File(path).setLastModified(finishMs) }
                scan(path, mimeType)
            }
            return Published(uri, path ?: "$relative/$finalName")
        } catch (e: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private suspend fun publishLegacy(
        displayName: String,
        mimeType: String,
        target: Target,
        subfolder: String? = null,
        writer: (OutputStream) -> Unit,
    ): Published {
        val baseDir = File(Environment.getExternalStoragePublicDirectory(target.publicDir), FOLDER)
        val dir = if (subfolder.isNullOrBlank()) baseDir else File(baseDir, subfolder)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建目录 ${dir.path}（请授予存储权限）")
        val file = uniqueFile(dir, displayName)
        try {
            file.outputStream().use(writer)
            runCatching { file.setLastModified(System.currentTimeMillis()) }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
        val uri = scan(file.absolutePath, mimeType) ?: Uri.fromFile(file)
        return Published(uri, file.absolutePath)
    }

    /** 调用系统媒体扫描，返回扫描得到的 content Uri（超时返回 null） */
    private suspend fun scan(path: String, mimeType: String): Uri? = withTimeoutOrNull(SCAN_TIMEOUT_MS) {
        suspendCancellableCoroutine { cont ->
            MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf(mimeType)) { _, uri ->
                if (cont.isActive) cont.resume(uri)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryDataPath(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun uniqueScopedName(collection: Uri, relativePath: String, name: String): String {
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var candidate = name
        var index = 2
        while (scopedExists(collection, relativePath, candidate) && index < 100) {
            candidate = "$base ($index)$ext"
            index++
        }
        return candidate
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun scopedExists(collection: Uri, relativePath: String, displayName: String): Boolean = runCatching {
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
        val args = arrayOf(displayName, "$relativePath%")
        context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), sel, args, null)?.use {
            it.moveToFirst()
        } ?: false
    }.getOrDefault(false)

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val base = name.substringBeforeLast('.')
        val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var i = 2
        while (f.exists()) f = File(dir, "$base ($i)$ext").also { i++ }
        return f
    }

    private fun sanitizeSubfolder(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.split('/', '\\')
            .map { seg -> seg.replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_").replace("..", "_").trim().trim('.') }
            .filter { it.isNotBlank() }
            .joinToString("/")
        return cleaned.takeIf { it.isNotBlank() }
    }

    private enum class Target(val publicDir: String) {
        VIDEO(Environment.DIRECTORY_MOVIES),
        AUDIO(Environment.DIRECTORY_MUSIC),
        IMAGE(Environment.DIRECTORY_PICTURES),
        DOWNLOAD(Environment.DIRECTORY_DOWNLOADS);

        companion object {
            fun of(kind: MediaKind) = when (kind) {
                MediaKind.VIDEO -> VIDEO
                MediaKind.AUDIO -> AUDIO
                MediaKind.IMAGE -> IMAGE
                MediaKind.STREAM, MediaKind.SEGMENT, MediaKind.FILE -> DOWNLOAD
            }
        }
    }

    companion object {
        const val FOLDER = "Siftkeep"
        private const val BUFFER = 64 * 1024
        private const val SCAN_TIMEOUT_MS = 5_000L

        /** 仅 API 26–28 且未授权时需要申请旧版存储权限 */
        fun needsLegacyPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
    }
}
