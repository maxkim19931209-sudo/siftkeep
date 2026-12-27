package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.DownloadEntity
import java.io.File
import java.io.InputStream

/** 库条目文件可用性判定结果（严格区分「在回收站中」与「副本确实缺失」） */
enum class LibraryFileAvailability {
    /** 正常可读 */
    AVAILABLE,
    /** 仅在 30 天回收站中（可一键恢复，绝不报错“文件已删除或移动”） */
    IN_TRASH,
    /** 活跃条目的库内副本确实被外部删除或移动 */
    MISSING_COPY,
}

/**
 * 独立副本写入与文件可用性判定工具（纯 Kotlin，便于单元测试）：
 * - 任何导入/重新定位都必须将真实字节流完整复制进库内独立目录（SAF 根目录或应用私有 `filesDir/imported/`），
 *   绝不把外部原件 `content://` 当作唯一引用存入 Room；
 * - 删除外部原文件后，库内独立副本依然完整可读。
 */
object IndependentCopyHelper {

    /** 将输入流完整复制到目标目录生成独立副本文件（原件不动，目标文件防重名冲突） */
    fun copyStreamToIndependentFile(
        input: InputStream,
        destDir: File,
        desiredName: String,
    ): File {
        if (!destDir.exists()) destDir.mkdirs()
        val sanitized = desiredName
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .trim()
            .ifBlank { "asset_${System.currentTimeMillis()}.bin" }
        val base = sanitized.substringBeforeLast('.', sanitized)
        val ext = sanitized.substringAfterLast('.', "")
        var candidate = File(destDir, sanitized)
        var seq = 1
        while (candidate.exists()) {
            val numbered = if (ext.isNotEmpty()) "${base}_$seq.$ext" else "${base}_$seq"
            candidate = File(destDir, numbered)
            seq++
        }
        val tmp = File(destDir, ".tmp_${System.nanoTime()}_$sanitized")
        try {
            tmp.outputStream().use { out -> input.copyTo(out) }
            if (!tmp.renameTo(candidate)) {
                tmp.copyTo(candidate, overwrite = true)
                tmp.delete()
            }
            return candidate
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            throw t
        }
    }

    /** 判定库条目可用性：优先识别回收站状态，避免对回收站条目误报「文件已删除或移动」 */
    fun resolveAvailability(
        record: DownloadEntity,
        fileExists: Boolean,
    ): LibraryFileAvailability = when {
        record.deletedAtMs > 0L -> LibraryFileAvailability.IN_TRASH
        fileExists -> LibraryFileAvailability.AVAILABLE
        else -> LibraryFileAvailability.MISSING_COPY
    }
}
