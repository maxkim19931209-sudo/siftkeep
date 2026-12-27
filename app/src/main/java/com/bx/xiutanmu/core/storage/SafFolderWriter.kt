package com.bx.xiutanmu.core.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/** SAF 子目录流式复制结果 */
data class SafCopyResult(
    val uri: Uri,
    val finalFileName: String,
    val folderPath: String,
    val copiedBytes: Long,
)

/**
 * 基于 Android 原生 SAF（`ACTION_OPEN_DOCUMENT_TREE` + `DocumentsContract`）的真实子目录写入器：
 * - 零新增高危权限（严禁 `MANAGE_EXTERNAL_STORAGE`）；
 * - 逐级查找/创建真实子目录（Mutex 互斥防并发重复建目录）；
 * - 同名自动编号防覆盖；64 KB 缓冲流式复制防大视频 OOM；失败自动回滚删空文件；
 * - 默认保留原文件；仅在用户显式开启「存入后删除原文件」且复制校验通过后尝试安全删除原文件。
 */
class SafFolderWriter(private val context: Context) {

    private val dirMutex = Mutex()

    /** 校验持久化 SAF 根目录是否具备有效的读写权限 */
    fun hasValidTreePermission(treeUriStr: String?): Boolean {
        val raw = treeUriStr?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val target = runCatching { Uri.parse(raw) }.getOrNull() ?: return false
        return runCatching {
            context.contentResolver.persistedUriPermissions.any { perm ->
                perm.uri == target && perm.isReadPermission && perm.isWritePermission
            }
        }.getOrDefault(false)
    }

    /** 将 [sourceUri] 流式复制到 SAF 根目录下的 [relativeSubfolder] 真实子目录 */
    suspend fun copyUriToSubfolder(
        treeUri: Uri,
        relativeSubfolder: String,
        desiredName: String,
        mimeType: String,
        sourceUri: Uri,
    ): SafCopyResult? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (!hasValidTreePermission(treeUri.toString())) return@withContext null

        val cleanPath = SmartFolderEngine.sanitizeRelativePath(relativeSubfolder)
        val segments = cleanPath.split('/').filter { it.isNotBlank() }

        val targetDirDocId = dirMutex.withLock {
            ensureDirectoryPathLocked(treeUri, segments)
        } ?: return@withContext null

        val targetDirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDirDocId)
        val existingNames = listChildNames(treeUri, targetDirDocId)
        val finalName = SmartFolderEngine.nextUniqueFileName(existingNames, desiredName)

        val createdUri = DocumentsContract.createDocument(
            resolver,
            targetDirUri,
            mimeType.ifBlank { "application/octet-stream" },
            finalName,
        ) ?: return@withContext null

        var copied = 0L
        try {
            val inp = resolver.openInputStream(sourceUri) ?: throw IOException("无法读取待导入文件")
            inp.use { input ->
                val out = resolver.openOutputStream(createdUri) ?: throw IOException("无法打开 SAF 目标输出流")
                out.use { output ->
                    val buf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        copied += n
                    }
                    output.flush()
                }
            }
            SafCopyResult(
                uri = createdUri,
                finalFileName = finalName,
                folderPath = cleanPath,
                copiedBytes = copied,
            )
        } catch (t: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
            throw t
        }
    }

    /**
     * 将 UTF-8 文本直接写入 SAF 根目录下的 [relativeSubfolder] 真实子目录（用于网页正文 Markdown 与同目录 `.meta.md` 伴生层）。
     * - [overwriteExisting] 为 true 时复用并覆写同名伴生文件（保持原件同目录、可见不隐藏，且绝不触碰原件）；
     * - [overwriteExisting] 为 false 时走防重名自动编号，绝不覆盖已有文章。
     */
    suspend fun writeUtf8TextToSubfolder(
        treeUri: Uri,
        relativeSubfolder: String,
        desiredName: String,
        mimeType: String,
        content: String,
        overwriteExisting: Boolean = false,
    ): SafCopyResult? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        if (!hasValidTreePermission(treeUri.toString())) return@withContext null

        val cleanPath = SmartFolderEngine.sanitizeRelativePath(relativeSubfolder)
        val segments = cleanPath.split('/').filter { it.isNotBlank() }

        val targetDirDocId = dirMutex.withLock {
            ensureDirectoryPathLocked(treeUri, segments)
        } ?: return@withContext null

        val targetDirUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, targetDirDocId)
        val safeDesired = SmartFolderEngine.sanitizeFileName(desiredName)
        val bytes = content.toByteArray(Charsets.UTF_8)

        val (targetUri, finalName, createdFresh) = if (overwriteExisting) {
            val existingDocId = findChildFileId(treeUri, targetDirDocId, safeDesired)
            if (existingDocId != null) {
                Triple(DocumentsContract.buildDocumentUriUsingTree(treeUri, existingDocId), safeDesired, false)
            } else {
                val created = DocumentsContract.createDocument(
                    resolver,
                    targetDirUri,
                    mimeType.ifBlank { "text/markdown" },
                    safeDesired,
                ) ?: return@withContext null
                Triple(created, safeDesired, true)
            }
        } else {
            val existingNames = listChildNames(treeUri, targetDirDocId)
            val uniqueName = SmartFolderEngine.nextUniqueFileName(existingNames, safeDesired)
            val created = DocumentsContract.createDocument(
                resolver,
                targetDirUri,
                mimeType.ifBlank { "text/markdown" },
                uniqueName,
            ) ?: return@withContext null
            Triple(created, uniqueName, true)
        }

        try {
            val mode = if (createdFresh) "w" else "wt"
            val out = resolver.openOutputStream(targetUri, mode)
                ?: resolver.openOutputStream(targetUri)
                ?: throw IOException("无法打开 SAF 文本输出流")
            out.use { output ->
                output.write(bytes)
                output.flush()
            }
            SafCopyResult(
                uri = targetUri,
                finalFileName = finalName,
                folderPath = cleanPath,
                copiedBytes = bytes.size.toLong(),
            )
        } catch (t: Throwable) {
            if (createdFresh) {
                runCatching { DocumentsContract.deleteDocument(resolver, targetUri) }
            }
            throw t
        }
    }

    /** 撤销或回滚 SAF 写入的文档 */
    suspend fun deleteDocumentUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        runCatching {
            DocumentsContract.deleteDocument(resolver, uri)
        }.getOrDefault(false)
    }

    /** 按相对子目录与文件名删除 SAF 下的目标文件（用于回收站永久清理同目录 .meta.md） */
    suspend fun deleteFileInSubfolder(
        treeUri: Uri,
        relativeSubfolder: String,
        fileName: String,
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanName = fileName.trim()
        if (cleanName.isBlank()) return@withContext false
        val segments = relativeSubfolder.split('/').map { it.trim() }.filter { it.isNotBlank() }
        var currentDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: return@withContext false
        for (segment in segments) {
            currentDocId = findChildDirectoryId(treeUri, currentDocId, segment) ?: return@withContext false
        }
        val childId = findChildFileId(treeUri, currentDocId, cleanName) ?: return@withContext false
        val targetUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
        deleteDocumentUri(targetUri)
    }

    /** 仅在用户显式开启「存入后删除原文件」且新副本完整落盘后尝试安全删除原文件 */
    suspend fun tryDeleteSourceOriginal(sourceUri: Uri): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val deletedByDoc = runCatching {
            if (DocumentsContract.isDocumentUri(context, sourceUri)) {
                DocumentsContract.deleteDocument(resolver, sourceUri)
            } else {
                false
            }
        }.getOrDefault(false)
        if (deletedByDoc) return@withContext true

        runCatching {
            resolver.delete(sourceUri, null, null) > 0
        }.getOrDefault(false)
    }

    private fun ensureDirectoryPathLocked(treeUri: Uri, segments: List<String>): String? {
        val resolver = context.contentResolver
        var currentDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return null
        for (segment in segments) {
            val existingId = findChildDirectoryId(treeUri, currentDocId, segment)
            currentDocId = if (existingId != null) {
                existingId
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                val created = runCatching {
                    DocumentsContract.createDocument(
                        resolver,
                        parentUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        segment,
                    )
                }.getOrNull() ?: return null
                runCatching { DocumentsContract.getDocumentId(created) }.getOrNull() ?: return null
            }
        }
        return currentDocId
    }

    private fun findChildDirectoryId(treeUri: Uri, parentDocId: String, dirName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        return runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR && name.equals(dirName, ignoreCase = true)) {
                        return@use id
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun findChildFileId(treeUri: Uri, parentDocId: String, fileName: String): String? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        return runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    val mime = c.getString(2) ?: ""
                    if (mime != DocumentsContract.Document.MIME_TYPE_DIR && name.equals(fileName, ignoreCase = true)) {
                        return@use id
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun listChildNames(treeUri: Uri, parentDocId: String): Set<String> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return runCatching {
            buildSet {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        c.getString(0)?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }
        }.getOrDefault(emptySet())
    }

    companion object {
        private const val BUFFER_SIZE = 64 * 1024
    }
}
