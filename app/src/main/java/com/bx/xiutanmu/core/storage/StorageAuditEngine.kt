package com.bx.xiutanmu.core.storage

import android.content.Context
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File

/** 第一级可一键安全清理项 */
data class CleanableCacheBucket(
    val id: String,
    val title: String,
    val description: String,
    val bytes: Long,
    val fileCount: Int,
)

/** 第二级需用户自行判断的只读审阅项（默认不勾选、绝不自动删除） */
data class ReviewFileItem(
    val downloadId: Long,
    val title: String,
    val sizeBytes: Long,
    val reason: String,
)

/** 两级空间体检报告 */
data class StorageAuditReport(
    val tierOneBuckets: List<CleanableCacheBucket>,
    val tierOneTotalBytes: Long,
    val largeFiles: List<ReviewFileItem>,
    val duplicateFiles: List<ReviewFileItem>,
    val sensitiveFiles: List<ReviewFileItem>,
)

/**
 * 两级空间体检引擎：
 * - 第一级（可一键安全清理）：纯临时缓存、失败残余碎片、孤立缩略图；
 * - 第二级（仅列清单，默认不勾选、绝不自动删）：大体积文件、疑似重复文件、敏感文件，由用户逐项自行判断。
 */
class StorageAuditEngine(
    private val context: Context,
    private val downloadDao: DownloadDao,
) {
    suspend fun scan(): StorageAuditReport = withContext(Dispatchers.IO) {
        val all = downloadDao.observeAll().first()
        val activeIds = all.filter {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.PAUSED
        }.map { it.id }.toSet()
        val done = all.filter { it.status == DownloadStatus.DONE }
        val doneIds = done.map { it.id }.toSet()

        // 第一级：1) 临时转码/解析缓存
        val tempFiles = collectTempCacheFiles()
        val tempBytes = tempFiles.sumOf { fileSizeRecursive(it) }

        // 第一级：2) 失败/取消残余碎片（非活跃任务的 partial 目录文件）
        val orphanPartials = collectOrphanPartialFiles(activeIds)
        val partialBytes = orphanPartials.sumOf { fileSizeRecursive(it) }

        // 第一级：3) 孤立缩略图（已移出库的 thumbs_v2/*.jpg）
        val orphanThumbs = collectOrphanThumbnails(doneIds)
        val thumbBytes = orphanThumbs.sumOf { it.length() }

        val buckets = listOf(
            CleanableCacheBucket(
                id = "temp_cache",
                title = "临时转码与解析缓存",
                description = "音频转写、合并临时文件与网页缓存",
                bytes = tempBytes,
                fileCount = tempFiles.size,
            ),
            CleanableCacheBucket(
                id = "failed_partials",
                title = "失败与残余碎片",
                description = "已终止或失败任务的临时分片（不影响进行中任务）",
                bytes = partialBytes,
                fileCount = orphanPartials.size,
            ),
            CleanableCacheBucket(
                id = "orphan_thumbs",
                title = "孤立封面缩略图",
                description = "已移出库条目遗留的封面缓存",
                bytes = thumbBytes,
                fileCount = orphanThumbs.size,
            ),
        )

        // 第二级（只读审阅清单，绝不自动删除）
        val (large, duplicates, sensitive) = classifyReviewItems(done)

        StorageAuditReport(
            tierOneBuckets = buckets,
            tierOneTotalBytes = tempBytes + partialBytes + thumbBytes,
            largeFiles = large,
            duplicateFiles = duplicates,
            sensitiveFiles = sensitive,
        )
    }

    /** 仅清理第一级纯缓存与残余碎片，返回释放字节数（绝不触碰库内资产与相册原文件） */
    suspend fun cleanTierOne(): Long = withContext(Dispatchers.IO) {
        val all = downloadDao.observeAll().first()
        val activeIds = all.filter {
            it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.PAUSED
        }.map { it.id }.toSet()
        val doneIds = all.filter { it.status == DownloadStatus.DONE }.map { it.id }.toSet()

        var freed = 0L
        collectTempCacheFiles().forEach { f ->
            freed += fileSizeRecursive(f)
            runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
        }
        collectOrphanPartialFiles(activeIds).forEach { f ->
            freed += fileSizeRecursive(f)
            runCatching { if (f.isDirectory) f.deleteRecursively() else f.delete() }
        }
        collectOrphanThumbnails(doneIds).forEach { f ->
            freed += f.length()
            runCatching { f.delete() }
        }
        freed
    }

    private fun collectTempCacheFiles(): List<File> {
        val dir = context.cacheDir ?: return emptyList()
        return dir.listFiles()?.filter { f ->
            val n = f.name
            n.startsWith("asr_") ||
                n.startsWith("ytdlp_") ||
                n.startsWith("dash_merge_") ||
                n.startsWith("frame_") ||
                n.endsWith(".tmp")
        }.orEmpty()
    }

    private fun collectOrphanPartialFiles(activeIds: Set<Long>): List<File> {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "partial")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.filter { f ->
            val id = when {
                f.isDirectory && f.name.startsWith("hls_") -> f.name.removePrefix("hls_").toLongOrNull()
                f.name.endsWith(".part") -> f.name.removeSuffix(".part").toLongOrNull()
                f.name.endsWith(".ranges") -> f.name.removeSuffix(".ranges").toLongOrNull()
                else -> null
            }
            id == null || id !in activeIds
        }.orEmpty()
    }

    private fun collectOrphanThumbnails(doneIds: Set<Long>): List<File> {
        val dir = File(context.cacheDir, "thumbs_v2")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.filter { f ->
            val id = f.name.removeSuffix(".jpg").toLongOrNull()
            id == null || id !in doneIds
        }.orEmpty()
    }

    private fun fileSizeRecursive(f: File): Long {
        if (!f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { fileSizeRecursive(it) } ?: 0L
    }

    companion object {
        const val LARGE_FILE_THRESHOLD_BYTES = 50L * 1024L * 1024L

        private val SENSITIVE_KEYWORDS = listOf(
            "身份证", "护照", "密码", "合同", "银行", "账单", "隐私", "机密", "私密", "证件", "社保", "病例",
            "id_card", "passport", "password", "secret", "private", "invoice", "bank", "contract",
        )

        /** 纯 Kotlin 可单测：对库内已完成条目进行第二级审阅分类（大文件 / 疑似重复 / 敏感文件） */
        internal fun classifyReviewItems(
            items: List<DownloadEntity>,
        ): Triple<List<ReviewFileItem>, List<ReviewFileItem>, List<ReviewFileItem>> {
            val large = items
                .filter { it.totalBytes >= LARGE_FILE_THRESHOLD_BYTES }
                .sortedByDescending { it.totalBytes }
                .map { ReviewFileItem(it.id, it.fileName, it.totalBytes, "体积超过 50 MB") }

            // 疑似重复：相同规范化标题或相同非零体积（>= 256 KB）
            val dupList = mutableListOf<ReviewFileItem>()
            val seenIds = HashSet<Long>()
            val byName = items.groupBy { it.fileName.substringBeforeLast('.').trim().lowercase() }
            byName.values.filter { it.size >= 2 }.forEach { group ->
                group.drop(1).forEach { rec ->
                    if (seenIds.add(rec.id)) {
                        dupList += ReviewFileItem(rec.id, rec.fileName, rec.totalBytes, "疑似同名重复（共 ${group.size} 份）")
                    }
                }
            }
            val bySize = items.filter { it.totalBytes >= 256 * 1024L }.groupBy { it.totalBytes }
            bySize.values.filter { it.size >= 2 }.forEach { group ->
                group.drop(1).forEach { rec ->
                    if (seenIds.add(rec.id)) {
                        dupList += ReviewFileItem(rec.id, rec.fileName, rec.totalBytes, "疑似同体积重复（共 ${group.size} 份）")
                    }
                }
            }

            val sensitive = items.filter { rec ->
                val lower = "${rec.fileName} ${rec.tag}".lowercase()
                SENSITIVE_KEYWORDS.any { lower.contains(it) }
            }.map { ReviewFileItem(it.id, it.fileName, it.totalBytes, "文件名含敏感关键词，建议核查") }

            return Triple(large, dupList, sensitive)
        }
    }
}
