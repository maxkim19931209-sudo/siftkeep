package com.bx.xiutanmu.core.download

import java.util.Locale

/** 下载自动归类类别：对应「库」筛选条与落盘子目录 */
enum class DownloadCategory(
    val folderZh: String,
    val folderEn: String,
    val tagZh: String,
    val tagEn: String,
) {
    VIDEO("个人视频", "Personal Videos", "个人视频", "Personal Videos"),
    AUDIO("音频", "Audio", "音频", "Audio"),
    BOOK("书籍", "Books", "书籍", "Books"),
    IMAGE("图片", "Images", "图片", "Images"),
    INSTALLER("软件安装包", "Software Installers", "安装包", "Installers"),
    ;

    fun folder(isEnglish: Boolean): String = if (isEnglish) folderEn else folderZh

    fun tag(isEnglish: Boolean): String = if (isEnglish) tagEn else tagZh
}

/** 站点归类提示：按来源页与文件类型返回更细的子目录（如 `视频/电影`），无匹配返回 null */
fun interface ArchiveHintProvider {
    fun archiveFolderFor(referer: String?, category: DownloadCategory, isEnglish: Boolean): String?
}

/**
 * 下载自动归类（纯规则、无 Android 依赖）：
 * 按「扩展名（强信号）+ MIME（辅助）+ 既有大类（辅助）」打分，取得分最高者。
 * 安装包（.apk）仅作普通文件归档，不提供任何安装能力。
 */
object DownloadAutoClassifier {

    const val APK_MIME = "application/vnd.android.package-archive"

    private val EXT_TO_CATEGORY: Map<String, DownloadCategory> = buildMap {
        listOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "flv", "3gp").forEach { put(it, DownloadCategory.VIDEO) }
        listOf("mp3", "m4a", "flac", "ogg", "wav", "opus", "aac").forEach { put(it, DownloadCategory.AUDIO) }
        listOf("epub", "pdf", "mobi", "azw3", "txt").forEach { put(it, DownloadCategory.BOOK) }
        listOf("jpg", "jpeg", "png", "webp", "gif", "svg").forEach { put(it, DownloadCategory.IMAGE) }
        put("apk", DownloadCategory.INSTALLER)
    }

    private val BOOK_MIMES = setOf(
        "application/epub+zip",
        "application/pdf",
        "application/x-mobipocket-ebook",
        "application/vnd.amazon.ebook",
        "application/vnd.amazon.mobi8-ebook",
    )

    private val CANONICAL_MIME: Map<String, String> = mapOf(
        "epub" to "application/epub+zip",
        "pdf" to "application/pdf",
        "mobi" to "application/x-mobipocket-ebook",
        "azw3" to "application/vnd.amazon.ebook",
        "txt" to "text/plain",
        "apk" to APK_MIME,
    )

    private const val EXT_SCORE = 3
    private const val MIME_SCORE = 2
    private const val KIND_SCORE = 1

    fun extensionOf(fileName: String?): String =
        fileName?.trim()?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()

    /** 按扩展名 / MIME / 既有大类打分归类；无法判断（如普通文档）返回 null */
    fun classify(fileName: String?, mimeType: String?, kind: String? = null): DownloadCategory? {
        val scores = HashMap<DownloadCategory, Int>()
        fun add(c: DownloadCategory?, s: Int) {
            if (c != null) scores[c] = (scores[c] ?: 0) + s
        }
        add(EXT_TO_CATEGORY[extensionOf(fileName)], EXT_SCORE)
        add(categoryOfMime(mimeType), MIME_SCORE)
        add(
            when (kind?.trim()?.uppercase(Locale.ROOT)) {
                "VIDEO" -> DownloadCategory.VIDEO
                "AUDIO" -> DownloadCategory.AUDIO
                "IMAGE" -> DownloadCategory.IMAGE
                else -> null
            },
            KIND_SCORE,
        )
        return scores.maxByOrNull { it.value }?.key
    }

    private fun categoryOfMime(mimeType: String?): DownloadCategory? {
        val m = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when {
            m.isEmpty() -> null
            m == APK_MIME -> DownloadCategory.INSTALLER
            m.startsWith("video/") && m != "video/mp2t" -> DownloadCategory.VIDEO
            m.startsWith("audio/") -> DownloadCategory.AUDIO
            m.startsWith("image/") -> DownloadCategory.IMAGE
            m in BOOK_MIMES -> DownloadCategory.BOOK
            else -> null
        }
    }

    /** 服务器只返回通用类型（octet-stream / zip 等）时，按扩展名补全规范 MIME */
    fun canonicalMime(fileName: String?, mimeType: String?): String {
        val m = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val generic = m.isEmpty() || m == "application/octet-stream" || m == "binary/octet-stream" ||
            m == "application/zip" || m == "application/x-zip-compressed" || m == "*/*"
        if (!generic) return mimeType?.substringBefore(';')?.trim().orEmpty()
        return CANONICAL_MIME[extensionOf(fileName)] ?: m.ifEmpty { "application/octet-stream" }
    }

    /** 落盘子目录：优先采用站点归类提示（如 `视频/电影`），否则使用类别默认目录 */
    fun subfolderFor(
        category: DownloadCategory,
        referer: String?,
        isEnglish: Boolean,
        hints: ArchiveHintProvider? = null,
    ): String = hints?.archiveFolderFor(referer, category, isEnglish)?.takeIf { it.isNotBlank() }
        ?: category.folder(isEnglish)

    /** 是否为安装包：仅归档保存，打开时交给系统文件管理器处理 */
    fun isInstaller(fileName: String?, mimeType: String?): Boolean =
        mimeType?.substringBefore(';')?.trim()?.equals(APK_MIME, ignoreCase = true) == true ||
            extensionOf(fileName) == "apk"
}
