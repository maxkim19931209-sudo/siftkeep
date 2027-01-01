package com.bx.xiutanmu.core.storage

import com.bx.xiutanmu.core.database.FolderRuleEntity
import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** 智能文件夹整理策略（本期仅做「来源 -> 分类」明确规则记忆，零黑盒猜测） */
enum class FolderStrategy(val code: String) {
    /** ① 单独建「<来源>」文件夹 */
    SOURCE_FOLDER("SOURCE_FOLDER"),

    /** ② 按内容主题分类（视频 / 音频 / 图片 / 文档） */
    TOPIC_FOLDER("TOPIC_FOLDER"),

    /** ③ 先放「收件箱」 */
    INBOX("INBOX");

    companion object {
        fun fromCode(code: String?): FolderStrategy =
            entries.firstOrNull { it.code.equals(code?.trim(), ignoreCase = true) } ?: INBOX
    }
}

/** 来源识别结果（确定性特征提取，未知一律归入 other_local） */
data class DetectedSource(
    val sourceKey: String,
    val labelZh: String,
    val labelEn: String,
) {
    fun displayLabel(isEnglish: Boolean): String = if (isEnglish) labelEn else labelZh
}

/**
 * 澄镜 · Siftkeep v1.1「智能文件夹」纯 Kotlin 规则与路径引擎：
 * - 确定性来源识别：结合网页域名、URI authority/路径特征与文件名特征；无明确特征时兜底 `other_local` 交由用户轻问一次，绝不硬猜。
 * - 防语言切换分裂目录：用户选定策略后将固定 `targetSubfolder` 写入 `folder_rules`，后续同来源严格沿用持久化路径，切换界面语言绝不产生中英文两套真实目录。
 * - 旧数据兼容：既有记录 `sourceKey` / `folderPath` 为空时统一归入「早期导入」兜底分组。
 */
object SmartFolderEngine {

    const val SOURCE_OTHER_LOCAL = "other_local"
    const val LEGACY_GROUP_KEY = "__legacy__"

    private val ILLEGAL_SEGMENT_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val VIDEO_EXTS = setOf("mp4", "mkv", "mov", "webm", "avi", "m4v", "flv", "3gp", "ts")
    private val AUDIO_EXTS = setOf("m4a", "mp3", "wav", "aac", "flac", "ogg", "opus", "wma", "amr")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp", "svg", "avif")

    /** 统一判断条目是否为图片资产（兼容大小写扩展名、常见 MIME 与大类） */
    fun isImageAsset(kind: String?, mimeType: String?, fileName: String?): Boolean {
        val upperKind = kind?.trim()?.uppercase(Locale.US).orEmpty()
        if (upperKind == "IMAGE") return true
        val cleanMime = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (cleanMime.startsWith("image/")) return true
        val ext = fileName?.trim()?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        return ext in IMAGE_EXTS
    }
    private val DOC_EXTS = setOf("doc", "docx", "pdf", "xls", "xlsx", "csv", "ppt", "pptx", "txt", "md", "markdown", "json", "rtf", "epub", "mobi", "azw3")

    /** 库卡片无实际缩略图时的占位类型（绝不将未知文件兜底为视频） */
    enum class LibraryPlaceholderType { VIDEO, AUDIO, IMAGE, DOCUMENT, GENERIC }

    /** 文档格式角标色系 */
    enum class DocumentBadgeStyle { WORD, PDF, SHEET, SLIDE, TEXT, OTHER }

    /** 库卡片占位图规格 */
    data class LibraryPlaceholderSpec(
        val type: LibraryPlaceholderType,
        val docBadgeLabel: String? = null,
        val docBadgeStyle: DocumentBadgeStyle = DocumentBadgeStyle.OTHER,
    )

    /**
     * 严格按 kind / mimeType / 文件扩展名判定库卡片占位类型与文档角标。
     * 仅明确为视频时才返回 VIDEO；未知扩展名一律返回 GENERIC。
     */
    fun resolvePlaceholderSpec(
        kind: String?,
        mimeType: String?,
        fileName: String?,
    ): LibraryPlaceholderSpec {
        val upperKind = kind?.trim()?.uppercase(Locale.US).orEmpty()
        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        val ext = fileName?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.US).orEmpty()

        // 明确扩展名属于办公/文本文档时优先判定为文档，避免旧记录 kind/mime 异常误显示视频图标
        if (ext in DOC_EXTS ||
            upperKind == "DOCUMENT" ||
            upperKind == "NOTE" ||
            cleanMime == "application/pdf" ||
            cleanMime.startsWith("text/") ||
            cleanMime.contains("word") ||
            cleanMime.contains("excel") ||
            cleanMime.contains("spreadsheet") ||
            cleanMime.contains("powerpoint") ||
            cleanMime.contains("presentation")
        ) {
            val (label, style) = when {
                ext == "docx" || cleanMime.contains("wordprocessingml") -> "DOCX" to DocumentBadgeStyle.WORD
                ext == "doc" || cleanMime == "application/msword" -> "DOC" to DocumentBadgeStyle.WORD
                ext == "pdf" || cleanMime == "application/pdf" -> "PDF" to DocumentBadgeStyle.PDF
                ext == "xlsx" || cleanMime.contains("spreadsheetml") -> "XLSX" to DocumentBadgeStyle.SHEET
                ext == "xls" || cleanMime == "application/vnd.ms-excel" -> "XLS" to DocumentBadgeStyle.SHEET
                ext == "csv" || cleanMime == "text/csv" -> "CSV" to DocumentBadgeStyle.SHEET
                ext == "pptx" || cleanMime.contains("presentationml") -> "PPTX" to DocumentBadgeStyle.SLIDE
                ext == "ppt" || cleanMime == "application/vnd.ms-powerpoint" -> "PPT" to DocumentBadgeStyle.SLIDE
                ext == "md" || ext == "markdown" || cleanMime == "text/markdown" -> "MD" to DocumentBadgeStyle.TEXT
                ext == "txt" || cleanMime == "text/plain" -> "TXT" to DocumentBadgeStyle.TEXT
                ext == "json" || cleanMime == "application/json" -> "JSON" to DocumentBadgeStyle.TEXT
                ext.length in 2..5 -> ext.uppercase(Locale.US) to DocumentBadgeStyle.OTHER
                else -> "DOC" to DocumentBadgeStyle.OTHER
            }
            return LibraryPlaceholderSpec(
                type = LibraryPlaceholderType.DOCUMENT,
                docBadgeLabel = label,
                docBadgeStyle = style,
            )
        }

        if (upperKind == "VIDEO" || cleanMime.startsWith("video/") || ext in VIDEO_EXTS) {
            return LibraryPlaceholderSpec(type = LibraryPlaceholderType.VIDEO)
        }
        if (upperKind == "AUDIO" || cleanMime.startsWith("audio/") || ext in AUDIO_EXTS) {
            return LibraryPlaceholderSpec(type = LibraryPlaceholderType.AUDIO)
        }
        if (upperKind == "IMAGE" || cleanMime.startsWith("image/") || ext in IMAGE_EXTS) {
            return LibraryPlaceholderSpec(type = LibraryPlaceholderType.IMAGE)
        }
        return LibraryPlaceholderSpec(type = LibraryPlaceholderType.GENERIC)
    }
    private val MULTI_SPACES = Regex("""\s+""")

    /** 确定性来源识别（零黑盒自动猜测） */
    fun detectSource(
        uriString: String? = null,
        mimeType: String? = null,
        fileName: String? = null,
        referer: String? = null,
        fromSystemShare: Boolean = false,
    ): DetectedSource {
        // 1. 网页/公开链接保存来源（优先按主域名确定）
        val host = extractHost(referer) ?: extractHost(uriString?.takeIf { it.startsWith("http", ignoreCase = true) })
        if (!host.isNullOrBlank()) {
            return when {
                host.endsWith("bilibili.com") || host.endsWith("b23.tv") ->
                    DetectedSource("bilibili", "B 站", "Bilibili")
                host.endsWith("douyin.com") || host.endsWith("iesdouyin.com") ->
                    DetectedSource("douyin", "抖音", "Douyin")
                host.endsWith("youtube.com") || host.endsWith("youtu.be") ->
                    DetectedSource("youtube", "YouTube", "YouTube")
                host.endsWith("xiaohongshu.com") || host.endsWith("xhslink.com") ->
                    DetectedSource("xiaohongshu", "小红书", "Xiaohongshu")
                else -> {
                    val cleanHost = host.removePrefix("www.").removePrefix("m.")
                    val safeKey = "web_${cleanHost.replace(Regex("[^a-z0-9._-]"), "_")}"
                    DetectedSource(safeKey, cleanHost, cleanHost)
                }
            }
        }

        // 2. 结合解码后的 URI 路径特征与文件名特征识别本地常见来源
        val decodedUri = decodeSafely(uriString.orEmpty()).lowercase(Locale.US)
        val lowerName = fileName.orEmpty().trim().lowercase(Locale.US)
        val combined = "$decodedUri $lowerName"

        return when {
            containsAny(combined, "weixin", "micromsg", "wechat", "wx_camera", "mmexport") ->
                DetectedSource("wechat", "微信", "WeChat")
            containsAny(combined, "qqfile_recv", "tencent/qq", "mobileqq", "qq_images", "timfile_recv") ->
                DetectedSource("qq", "QQ", "QQ")
            containsAny(combined, "telegram", "org.telegram") ->
                DetectedSource("telegram", "Telegram", "Telegram")
            containsAny(combined, "bilibili", "tv.danmaku.bili") ->
                DetectedSource("bilibili", "B 站", "Bilibili")
            containsAny(combined, "douyin", "aweme", "ss.android.ugc.aweme") ->
                DetectedSource("douyin", "抖音", "Douyin")
            containsAny(combined, "screenshots", "screenshot", "截屏", "截图") ->
                DetectedSource("screenshots", "截屏", "Screenshots")
            containsAny(combined, "recordings", "soundrecorder", "callrecord", "voice_recorder", "录音", "语音 ") ->
                DetectedSource("recorder", "录音", "Recordings")
            containsAny(combined, "dcim/camera", "/camera/", "pxl_") ||
                Regex("""^(img|vid|mvimg)_\d{8}_""").containsMatchIn(lowerName) ->
                DetectedSource("camera", "相机", "Camera")
            containsAny(decodedUri, "/download/", "/downloads/", "primary:download") ->
                DetectedSource("downloads_dir", "系统下载", "Downloads")
            fromSystemShare ->
                DetectedSource("system_share", "系统分享", "Shared")
            else ->
                DetectedSource(SOURCE_OTHER_LOCAL, "本地导入", "Local Imports")
        }
    }

    /**
     * 首次为某来源创建规则时生成固定 `targetSubfolder`（存入 `folder_rules` 后永久锁定，切语言不再分裂真实目录）。
     * - SOURCE_FOLDER：中文 `来源/<来源>` / 英文 `Sources/<Source>`
     * - TOPIC_FOLDER：中文 `主题` / 英文 `Topics`（实际写入时按该前缀追加子主题目录）
     * - INBOX：中文 `收件箱` / 英文 `Inbox`
     */
    fun buildInitialTargetSubfolder(
        source: DetectedSource,
        strategy: FolderStrategy,
        isEnglish: Boolean,
    ): String {
        return when (strategy) {
            FolderStrategy.SOURCE_FOLDER -> {
                val root = if (isEnglish) "Sources" else "来源"
                val leaf = sanitizeSegment(source.displayLabel(isEnglish)).ifBlank { "Other" }
                "$root/$leaf"
            }
            FolderStrategy.TOPIC_FOLDER -> if (isEnglish) "Topics" else "主题"
            FolderStrategy.INBOX -> if (isEnglish) "Inbox" else "收件箱"
        }
    }

    /**
     * 根据已持久化的规则与文件类型（VIDEO / AUDIO / IMAGE / DOCUMENT / NOTE）计算最终真实子目录。
     * 严格遵循 `rule.targetSubfolder` 既定语言前缀，不受后续 UI 语言切换影响！
     */
    fun resolveFinalSubfolder(rule: FolderRuleEntity, kind: String): String {
        val strategy = FolderStrategy.fromCode(rule.strategy)
        val base = sanitizeRelativePath(rule.targetSubfolder)
        return when (strategy) {
            FolderStrategy.SOURCE_FOLDER -> base.ifBlank { "来源/${sanitizeSegment(rule.sourceLabel).ifBlank { "其他" }}" }
            FolderStrategy.INBOX -> base.ifBlank { "收件箱" }
            FolderStrategy.TOPIC_FOLDER -> {
                val topicRoot = base.ifBlank { "主题" }
                val useEnglishLeaf = topicRoot.startsWith("Topics", ignoreCase = true)
                val leaf = topicLeafForKind(kind, useEnglishLeaf)
                // 若用户已手动填了二级路径（如 "主题/学习"），直接尊重用户自定义路径
                if (topicRoot.contains('/')) topicRoot else "$topicRoot/$leaf"
            }
        }
    }

    /**
     * 结合系统上报 MIME 与文件扩展名兜底识别规范 MIME 与大类（VIDEO / AUDIO / IMAGE / DOCUMENT）：
     * 专门解决部分国产 ROM 或微信分享将 .docx / .doc / .xlsx / .pptx / .md 误报为 application/octet-stream 或 application/zip 的问题。
     */
    fun resolveMimeAndKind(rawMime: String?, fileName: String?): Pair<String, String> {
        val cleanMime = rawMime?.trim()?.lowercase(Locale.US).orEmpty()
        val ext = fileName?.trim()?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        val isGenericMime = cleanMime.isEmpty() ||
            cleanMime == "application/octet-stream" ||
            cleanMime == "application/zip" ||
            cleanMime == "*/*"

        val byExt: Pair<String, String>? = when (ext) {
            "doc" -> "application/msword" to "DOCUMENT"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document" to "DOCUMENT"
            "xls" -> "application/vnd.ms-excel" to "DOCUMENT"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" to "DOCUMENT"
            "ppt" -> "application/vnd.ms-powerpoint" to "DOCUMENT"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation" to "DOCUMENT"
            "pdf" -> "application/pdf" to "DOCUMENT"
            "epub" -> "application/epub+zip" to "DOCUMENT"
            "mobi" -> "application/x-mobipocket-ebook" to "DOCUMENT"
            "azw3" -> "application/vnd.amazon.ebook" to "DOCUMENT"
            "apk" -> "application/vnd.android.package-archive" to "FILE"
            "md", "markdown" -> "text/markdown" to "DOCUMENT"
            "txt" -> "text/plain" to "DOCUMENT"
            "csv" -> "text/csv" to "DOCUMENT"
            "json" -> "application/json" to "DOCUMENT"
            "mp4", "mkv", "mov", "webm", "avi", "m4v" -> "video/$ext" to "VIDEO"
            "m4a", "mp3", "wav", "aac", "flac", "ogg", "opus" -> "audio/$ext" to "AUDIO"
            "jpg", "jpeg" -> "image/jpeg" to "IMAGE"
            "png" -> "image/png" to "IMAGE"
            "webp" -> "image/webp" to "IMAGE"
            "gif" -> "image/gif" to "IMAGE"
            "heic" -> "image/heic" to "IMAGE"
            "heif" -> "image/heif" to "IMAGE"
            "bmp" -> "image/bmp" to "IMAGE"
            "avif" -> "image/avif" to "IMAGE"
            "svg" -> "image/svg+xml" to "IMAGE"
            else -> null
        }

        if (isGenericMime && byExt != null) return byExt
        // 即使系统误报了非图片或通用 MIME，只要扩展名明确属于常见图片格式，优先按扩展名归为 IMAGE
        if (byExt != null && byExt.second == "IMAGE" && !cleanMime.startsWith("image/")) {
            return byExt
        }
        // 即使系统误报了 zip 给 .docx/.xlsx/.pptx，只要扩展名明确属于办公文档，优先按扩展名归为 DOCUMENT
        if (byExt != null && byExt.second == "DOCUMENT" && ext in setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "pdf", "md", "markdown", "csv")) {
            return byExt
        }

        val resolvedMime = cleanMime.ifBlank { byExt?.first ?: "application/octet-stream" }
        val resolvedKind = when {
            resolvedMime.startsWith("video/") -> "VIDEO"
            resolvedMime.startsWith("audio/") -> "AUDIO"
            resolvedMime.startsWith("image/") -> "IMAGE"
            else -> byExt?.second ?: "DOCUMENT"
        }
        return resolvedMime to resolvedKind
    }

    /** 构造按内容主题分类的子目录名 */
    fun topicLeafForKind(kind: String, isEnglish: Boolean): String = when (kind.uppercase(Locale.US)) {
        "VIDEO" -> if (isEnglish) "Videos" else "视频"
        "AUDIO" -> if (isEnglish) "Audio" else "音频"
        "IMAGE" -> if (isEnglish) "Images" else "图片"
        else -> if (isEnglish) "Documents" else "文档"
    }

    /** 清洗单个目录段/文件名段，避免非法字符与路径穿越 */
    fun sanitizeSegment(raw: String): String {
        val cleaned = raw
            .replace(ILLEGAL_SEGMENT_CHARS, "_")
            .replace("..", "_")
            .replace(MULTI_SPACES, " ")
            .trim()
            .trim('.')
        return cleaned.take(48)
    }

    /** 清洗相对子目录路径（如 `来源/微信`），返回规范 `/` 分隔路径 */
    fun sanitizeRelativePath(raw: String): String {
        return raw.split('/', '\\')
            .map { sanitizeSegment(it) }
            .filter { it.isNotBlank() }
            .joinToString("/")
    }

    /** 防重名文件命名：若目标目录已有同名文件，自动追加 ` (1)`、` (2)`，绝不覆盖 */
    fun nextUniqueFileName(existingNames: Set<String>, desiredName: String): String {
        val safeDesired = sanitizeFileName(desiredName)
        val lowerExisting = existingNames.map { it.lowercase(Locale.US) }.toSet()
        if (safeDesired.lowercase(Locale.US) !in lowerExisting) return safeDesired
        val dot = safeDesired.lastIndexOf('.')
        val stem = if (dot > 0) safeDesired.substring(0, dot) else safeDesired
        val ext = if (dot > 0) safeDesired.substring(dot) else ""
        var idx = 1
        while (idx < 10_000) {
            val candidate = "$stem ($idx)$ext"
            if (candidate.lowercase(Locale.US) !in lowerExisting) return candidate
            idx++
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    /** 清洗文件名（保留扩展名点号） */
    fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace(ILLEGAL_SEGMENT_CHARS, "_")
            .replace(MULTI_SPACES, " ")
            .trim()
            .trimStart('.')
        return cleaned.ifBlank { "file_${System.currentTimeMillis()}" }.take(120)
    }

    /** 旧数据兼容：空 folderPath 统一归入「早期导入」分组 */
    fun displayFolderGroup(folderPath: String?, legacyLabel: String): String =
        folderPath?.trim()?.takeIf { it.isNotEmpty() } ?: legacyLabel

    /** 旧数据兼容：空 sourceKey 统一归入「早期导入」分组 */
    fun displaySourceGroup(
        sourceKey: String?,
        knownRuleLabel: String?,
        isEnglish: Boolean,
        legacyLabel: String,
    ): String {
        val key = sourceKey?.trim().orEmpty()
        if (key.isEmpty()) return legacyLabel
        if (!knownRuleLabel.isNullOrBlank()) return knownRuleLabel
        return knownSourceLabel(key, isEnglish)
    }

    /** 根据 sourceKey 映射友好的内置显示名 */
    fun knownSourceLabel(sourceKey: String, isEnglish: Boolean): String = when (sourceKey) {
        "wechat" -> if (isEnglish) "WeChat" else "微信"
        "qq" -> "QQ"
        "telegram" -> "Telegram"
        "bilibili" -> if (isEnglish) "Bilibili" else "B 站"
        "douyin" -> if (isEnglish) "Douyin" else "抖音"
        "youtube" -> "YouTube"
        "xiaohongshu" -> if (isEnglish) "Xiaohongshu" else "小红书"
        "screenshots" -> if (isEnglish) "Screenshots" else "截屏"
        "recorder" -> if (isEnglish) "Recordings" else "录音"
        "camera" -> if (isEnglish) "Camera" else "相机"
        "downloads_dir" -> if (isEnglish) "Downloads" else "系统下载"
        "system_share" -> if (isEnglish) "Shared" else "系统分享"
        SOURCE_OTHER_LOCAL -> if (isEnglish) "Local Imports" else "本地导入"
        else -> sourceKey.removePrefix("web_")
    }

    private fun extractHost(rawUrl: String?): String? {
        if (rawUrl.isNullOrBlank()) return null
        return runCatching {
            URI(rawUrl.trim()).host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    private fun decodeSafely(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private fun containsAny(haystack: String, vararg needles: String): Boolean =
        needles.any { haystack.contains(it) }
}
