package com.bx.xiutanmu.core.storage

import android.content.Context
import android.net.Uri
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeDao
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.download.DownloadStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.Locale

/** 同书归组标识（用于将连载章节合并进同一本 `<书名>.md`） */
data class BookIdentity(
    val bookKey: String,
    val bookTitle: String,
    val chapterTitle: String,
    val urlPrefix: String = "",
)

/** 边读边收自动追加门禁判定结果（纯 Kotlin 可单测） */
data class AutoAppendDecision(
    val shouldAppend: Boolean,
    val reason: String,
    val appendResult: ChapterAppendResult? = null,
)

/** 同书已收章数实时刷新事件（bookWriteMutex 落盘后立即通知阅读页顶部胶囊） */
data class BookChapterCountEvent(
    val bookKey: String,
    val sourceKey: String,
    val bookTitle: String,
    val chapterCount: Int,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/** 浏览器重访微提示模型 */
data class WebRevisitHint(
    val sourceKey: String,
    val hostLabel: String,
    val savedCountForHost: Int,
    val currentPageOffline: Boolean,
    val lastReadPercent: Int,
    val latestRecordId: Long?,
    val bookChapterCount: Int = 0,
)

/** 多章节容器视口活跃判定候选项（纯 Kotlin 可单测） */
data class VisibleContainerCandidate(
    val id: String,
    val chapterTitle: String,
    val body: String,
    val top: Float,
    val bottom: Float,
    val width: Float,
    val visible: Boolean = true,
    val containsViewportCenter: Boolean = false,
)

/** 浏览器存入结果（含家人语气回执、重复标记、同书合并轻问与可撤销凭据） */
data class BrowserSaveResult(
    val ok: Boolean,
    val message: String,
    val record: DownloadEntity? = null,
    val sidecarUri: String? = null,
    val canUndo: Boolean = false,
    val isDuplicate: Boolean = false,
    val needsMergeConfirm: Boolean = false,
    val mergeCandidateBook: BookIdentity? = null,
    val isAutoAppended: Boolean = false,
    val savedMarkdown: String = "",
)

/**
 * 浏览器直通 [SafFolderWriter] 桥梁（纯 Kotlin 规则逻辑可单测）：
 * 1. 域名确定性 `sourceKey`（剥离协议、端口、路径与 `www.` 前缀并小写；非法或 `file://` 兜底 `unknown_web`）；
 * 2. 同书合并追加：按 URL 共同书籍目录前缀（如 `/chapter/3448211/`）或相同清理后书名归组，首次轻问一次「要合并到同一本里吗？」，
 *    记住偏好后同书后续章节自动追加到同一 `<书名>.md` 并按章节 URL 去重；
 * 3. 落盘前与合并后统一走 [MarkdownAutoFormatter] 自动排版与目录维护；
 * 4. 免费书直链下载直通（仅限站方直接提供的 `.txt` / `.epub` / `.md`），经 [SafFolderWriter] 落盘并自动建书卡与 `.meta.md`。
 */
object BrowserSaveBridge {

    const val SOURCE_UNKNOWN_WEB = "unknown_web"
    const val MIN_EFFECTIVE_ARTICLE_CHARS = 15
    const val MIN_AUTO_APPEND_CHARS = 200
    private val bookWriteMutex = Mutex()
    private val _chapterCountUpdates = MutableStateFlow<BookChapterCountEvent?>(null)
    val chapterCountUpdates: StateFlow<BookChapterCountEvent?> = _chapterCountUpdates.asStateFlow()
    private const val MERGE_PREFS_NAME = "siftkeep_book_merge_prefs"

    internal fun emitChapterCountUpdate(
        bookKey: String,
        sourceKey: String,
        bookTitle: String,
        chapterCount: Int,
        updatedAtMs: Long = System.currentTimeMillis(),
    ) {
        if (chapterCount <= 0) return
        _chapterCountUpdates.value = BookChapterCountEvent(
            bookKey = bookKey,
            sourceKey = sourceKey,
            bookTitle = bookTitle,
            chapterCount = chapterCount,
            updatedAtMs = updatedAtMs,
        )
    }
    private const val AUTO_APPEND_PREFIX = "auto_append_"
    private const val ACTIVE_AUTO_HOST_PREFIX = "active_auto_host_"
    private const val ACTIVE_AUTO_TITLE_PREFIX = "active_auto_title_"
    const val LOG_TAG_AUTO_APPEND = "AutoAppend"
    private val BOOK_URL_PREFIX_REGEX = Regex("""^/(chapter|book|read|novel|xs|bookchapter|chapters|shuku)/([^/]+)/?""", RegexOption.IGNORE_CASE)
    private val CHAPTER_HINT_REGEX = Regex("""(?:第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇]|Chapter\s+\d+|序章|楔子|尾声)""", RegexOption.IGNORE_CASE)
    private val CHAPTER_HEAD_LINE_REGEX = Regex("""^(?:第.{1,10}[章节回卷集部篇](?:[\s　：:、.-].*)?|Chapter\s+\d+.*|序章.*|楔子.*|尾声.*)$""", RegexOption.IGNORE_CASE)
    private val SITE_SUFFIX_REGEX = Regex("""\s*[-_|丨—–]\s*(?:七猫中文网|七猫免费小说|17k小说网|起点中文网|晋江文学城|纵横中文网|番茄小说|七猫小说|笔趣阁|小说网|免费阅读|最新章节.*|手机版.*)$""", RegexOption.IGNORE_CASE)
    private val PURE_SITE_NAMES = setOf(
        "七猫中文网",
        "七猫免费小说",
        "七猫小说",
        "纵横中文网",
        "17k小说网",
        "起点中文网",
        "晋江文学城",
        "番茄小说",
        "笔趣阁",
    )

    /** 校验提取到的正文是否具备有效可读长度，防止把空页或残缺导航词静默落盘 */
    fun isEffectiveArticleBody(rawBody: String?): Boolean {
        val text = rawBody?.trim().orEmpty()
        if (text.isEmpty()) return false
        val meaningful = text.count { it.isLetterOrDigit() || it in '\u4E00'..'\u9FFF' }
        return meaningful >= MIN_EFFECTIVE_ARTICLE_CHARS
    }

    /** 判断下载链接是否为站方直接提供的电子书文件（仅限 `.txt` / `.epub` / `.md`） */
    fun isDirectBookDownload(url: String?, mimeType: String?, fileName: String?): Boolean {
        val extFromName = fileName?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.US).orEmpty()
        val pathPart = url?.substringBefore('?')?.substringBefore('#').orEmpty()
        val extFromUrl = pathPart.substringAfterLast('/', "").substringAfterLast('.', "").trim().lowercase(Locale.US)
        val ext = extFromName.ifBlank { extFromUrl }
        if (ext in setOf("txt", "epub", "md", "markdown")) return true
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        return mime == "application/epub+zip" || mime == "text/markdown"
    }

    /**
     * 章节标题优先级解析（纯 Kotlin 可单测）：
     * 1. 若 headingH1 含明显章节特征且不与书名/整页标题相同，优先采用；
     * 2. 否则扫描正文前 5 行，提取匹配 `^第.{1,10}[章节回卷集部篇].*` 的短标题（如「第一章 费钱」）；
     * 3. 最后才回退非书名 headingH1 或 pageTitle。
     */
    fun resolveChapterTitle(
        pageTitle: String,
        headingH1: String,
        bodyText: String,
        bookTitle: String,
    ): String {
        val cleanH1 = headingH1.replace(Regex("""\s+"""), " ").trim()
        val cleanPage = pageTitle.replace(Regex("""\s+"""), " ").trim()
        val cleanBook = bookTitle.trim()
        val h1SameAsBookOrPage = cleanH1.isEmpty() ||
            cleanH1.equals(cleanBook, ignoreCase = true) ||
            cleanH1.equals("《$cleanBook》", ignoreCase = true) ||
            cleanH1.equals(cleanPage, ignoreCase = true) ||
            (cleanBook.isNotEmpty() && extractCleanBookTitle(cleanH1).equals(cleanBook, ignoreCase = true) && !CHAPTER_HINT_REGEX.containsMatchIn(cleanH1))

        if (!h1SameAsBookOrPage && CHAPTER_HINT_REGEX.containsMatchIn(cleanH1) && cleanH1.length <= 64) {
            return cleanH1
        }

        // 从正文前 5 行提取章节短标题（如「第一章 费钱」）
        val bodyLines = bodyText.replace("\r\n", "\n").replace("\r", "\n")
            .lineSequence()
            .map { it.trimStart(' ', '\t', '\u3000').trim() }
            .filter { it.isNotEmpty() }
            .take(5)
            .toList()
        for (line in bodyLines) {
            if (line.length in 2..48 && CHAPTER_HEAD_LINE_REGEX.matches(line)) {
                return line
            }
        }

        if (!h1SameAsBookOrPage && cleanH1.length in 2..64) {
            return cleanH1
        }
        return CHAPTER_HINT_REGEX.find(cleanPage)?.value ?: cleanPage.take(48).ifBlank { "章节" }
    }

    /**
     * 同书归组判定：
     * - 规则 1：URL 含共同书籍目录前缀（如 `/chapter/3448211/51234.html` → `host/chapter/3448211/`）；
     * - 规则 2：页面 `h1` 或标题具备明显章节特征（如「第X章」）且能清理出稳定书名；
     * - 无明确同书特征的普通单篇文章返回 null（保持独立 `.md` 落盘）。
     */
    fun detectBookIdentity(
        rawUrl: String,
        pageTitle: String,
        headingH1: String,
        bodyText: String = "",
    ): BookIdentity? {
        val host = extractNormalizedHost(rawUrl) ?: return null
        val path = runCatching { URI(rawUrl.trim()).path.orEmpty() }.getOrDefault("")
        val prefixMatch = BOOK_URL_PREFIX_REGEX.find(path)
        val urlPrefix = prefixMatch?.let { "$host/${it.groupValues[1].lowercase(Locale.US)}/${it.groupValues[2]}/" }.orEmpty()

        val cleanH1 = headingH1.replace(Regex("""\s+"""), " ").trim()
        val cleanBookTitle = extractCleanBookTitle(pageTitle, cleanH1)
        val hasChapterSignal = urlPrefix.isNotEmpty() ||
            CHAPTER_HINT_REGEX.containsMatchIn(cleanH1) ||
            CHAPTER_HINT_REGEX.containsMatchIn(pageTitle)

        if (!hasChapterSignal || cleanBookTitle.isBlank()) return null

        val chapterTitle = resolveChapterTitle(pageTitle, cleanH1, bodyText, cleanBookTitle)

        val key = if (urlPrefix.isNotEmpty()) {
            "book_${urlPrefix.lowercase(Locale.US)}"
        } else {
            "book_${host}_${cleanBookTitle.lowercase(Locale.US)}"
        }
        return BookIdentity(
            bookKey = key,
            bookTitle = cleanBookTitle,
            chapterTitle = chapterTitle,
            urlPrefix = urlPrefix,
        )
    }

    /** 清理书名：去除站点后缀、章节片段与多余符号 */
    fun extractCleanBookTitle(pageTitle: String, headingH1: String = ""): String {
        var s = pageTitle.replace(Regex("""\s+"""), " ").trim()
        if (s.isEmpty()) return ""
        // 优先提取书名号《...》中的书名
        val guillemet = Regex("""《([^《》]{1,40})》""").find(s)?.groupValues?.getOrNull(1)?.trim()
        if (!guillemet.isNullOrBlank()) {
            return SmartFolderEngine.sanitizeSegment(guillemet).take(48)
        }
        if (headingH1.isNotBlank() && s.startsWith(headingH1)) {
            s = s.removePrefix(headingH1).trimStart(' ', '-', '_', '|', '丨', '—', '–', '·', ':')
        }
        s = SITE_SUFFIX_REGEX.replace(s, "").trim()
        // 去掉常见「第X章 ... - 」前缀或后缀
        s = s.replace(Regex("""^(?:第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇][^\-_—|]*[-_—|]\s*)"""), "")
        s = s.replace(Regex("""(?:\s*[-_—|]\s*第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇].*)$"""), "")
        val cleaned = SmartFolderEngine.sanitizeSegment(s).take(48)
        if (cleaned.lowercase(Locale.US) in PURE_SITE_NAMES) return ""
        return cleaned
    }

    /** 读取用户对某本书的合并偏好（null = 尚未询问过） */
    fun getBookMergePreference(context: Context, bookKey: String): Boolean? {
        val prefs = context.getSharedPreferences(MERGE_PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.contains(bookKey)) return null
        return prefs.getBoolean(bookKey, true)
    }

    /** 记住用户对某本书的合并偏好（轻问一次后后续自动照办） */
    fun setBookMergePreference(context: Context, bookKey: String, merge: Boolean) {
        context.getSharedPreferences(MERGE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(bookKey, merge)
            .apply()
    }

    /** 查询某本书是否开启「边读边收」（默认 false，严格按 bookKey 存储，不全局开启） */
    fun isAutoAppendEnabled(context: Context, bookKey: String): Boolean {
        if (bookKey.isBlank()) return false
        return context.getSharedPreferences(MERGE_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean("$AUTO_APPEND_PREFIX$bookKey", false)
    }

    /** 设置某本书的「边读边收」开关（同步记录该站点当前活跃书键，兼容任意 URL 格式翻章不熄火） */
    fun setAutoAppendEnabled(
        context: Context,
        bookKey: String,
        enabled: Boolean,
        host: String = "",
        bookTitle: String = "",
    ) {
        if (bookKey.isBlank()) return
        val prefs = context.getSharedPreferences(MERGE_PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        editor.putBoolean("$AUTO_APPEND_PREFIX$bookKey", enabled)
        if (enabled) editor.putBoolean(bookKey, true)
        val normHost = host.trim().lowercase(Locale.US)
        if (normHost.isNotEmpty()) {
            if (enabled) {
                editor.putString("$ACTIVE_AUTO_HOST_PREFIX$normHost", bookKey)
                if (bookTitle.isNotBlank()) {
                    editor.putString("$ACTIVE_AUTO_TITLE_PREFIX$normHost", bookTitle.trim())
                }
            } else if (prefs.getString("$ACTIVE_AUTO_HOST_PREFIX$normHost", null) == bookKey) {
                editor.remove("$ACTIVE_AUTO_HOST_PREFIX$normHost")
                editor.remove("$ACTIVE_AUTO_TITLE_PREFIX$normHost")
            }
        }
        editor.apply()
    }

    /** 查询当前站点是否存在已开启「边读边收」的活跃书键（全站无关，兼容 QQ阅读/纵横/七猫/17K 任意切章 URL） */
    fun getActiveAutoAppendBookForHost(context: Context, rawUrl: String?): Pair<String, String>? {
        val host = extractNormalizedHost(rawUrl) ?: return null
        val prefs = context.getSharedPreferences(MERGE_PREFS_NAME, Context.MODE_PRIVATE)
        val key = prefs.getString("$ACTIVE_AUTO_HOST_PREFIX$host", null)?.takeIf { it.isNotBlank() } ?: return null
        if (!prefs.getBoolean("$AUTO_APPEND_PREFIX$key", false)) return null
        val title = prefs.getString("$ACTIVE_AUTO_TITLE_PREFIX$host", "").orEmpty()
        return key to title
    }

    /** 解析全站通用监听脚本返回的 `seq|source|sig` 结构（纯 Kotlin 可单测） */
    data class UniversalObserverTick(
        val seq: Long,
        val source: String,
        val signature: String,
    )

    fun parseUniversalObserverTick(raw: String?): UniversalObserverTick? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val firstSep = text.indexOf('|')
        if (firstSep <= 0) return null
        val secondSep = text.indexOf('|', firstSep + 1)
        if (secondSep <= firstSep) return null
        val seq = text.substring(0, firstSep).toLongOrNull() ?: return null
        val source = text.substring(firstSep + 1, secondSep).ifBlank { "mutation" }
        val sig = text.substring(secondSep + 1)
        return UniversalObserverTick(seq = seq, source = source, signature = sig)
    }

    /**
     * 纯 Kotlin「边读边收」触发门禁判定：
     * 1. 必须已按书开启 `autoAppendEnabled`；
     * 2. 有效正文必须 >= 200 字（跳过空页、目录页、登录墙/付费提示短页）；
     * 3. 必须同时通过 URL 去重与正文 SHA-256 指纹去重（防 SPA DOM 未刷新重复追加）。
     */
    fun evaluateAutoAppendCandidate(
        autoAppendEnabled: Boolean,
        existingMarkdown: String,
        bookTitle: String,
        chapterTitle: String,
        chapterUrl: String,
        bodyText: String,
        updatedAtMs: Long = System.currentTimeMillis(),
    ): AutoAppendDecision {
        if (!autoAppendEnabled) {
            return AutoAppendDecision(shouldAppend = false, reason = "disabled")
        }
        val cleanBody = bodyText.trim()
        val effectiveChars = cleanBody.count { it.isLetterOrDigit() || it in '\u4E00'..'\u9FFF' }
        if (effectiveChars < MIN_AUTO_APPEND_CHARS) {
            return AutoAppendDecision(shouldAppend = false, reason = "body_too_short")
        }
        val appendRes = MarkdownAutoFormatter.appendChapterIfAbsent(
            existingMarkdown = existingMarkdown,
            bookTitle = bookTitle,
            newChapter = BookChapter(title = chapterTitle, sourceUrl = chapterUrl, body = cleanBody),
            updatedAtMs = updatedAtMs,
        )
        if (appendRes.alreadyExists) {
            return AutoAppendDecision(
                shouldAppend = false,
                reason = if (appendRes.isDuplicateBody) "duplicate_body" else "duplicate_url",
                appendResult = appendRes,
            )
        }
        return AutoAppendDecision(shouldAppend = true, reason = "ok", appendResult = appendRes)
    }

    /**
     * 零点击「边读边收」静默追加入口（全站无关）：
     * 优先按 `detectBookIdentity` 定位书籍；若站点切章 URL 格式特殊（如 QQ 阅读），自动回退到该站点已开启边读边收的活跃书卡。
     * 输出 `AutoAppend` 调试日志：`source -> title -> result -> totalChapters`。
     */
    suspend fun tryAutoAppendChapter(
        context: Context,
        sourceUrl: String,
        pageTitle: String,
        headingH1: String,
        bodyText: String,
        readProgressPercent: Int,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        knowledgeDao: MediaKnowledgeDao?,
        isEnglish: Boolean,
        triggerSource: String = "url",
    ): BrowserSaveResult? = withContext(Dispatchers.IO) {
        val normalizedUrl = sourceUrl.trim()
        val hostActive = getActiveAutoAppendBookForHost(context, normalizedUrl)
        val detectedBook = detectBookIdentity(normalizedUrl, pageTitle, headingH1, bodyText)
        val bookIdentity = when {
            detectedBook != null && isAutoAppendEnabled(context, detectedBook.bookKey) -> detectedBook
            hostActive != null -> {
                val (activeKey, activeTitle) = hostActive
                val resolvedTitle = activeTitle.ifBlank { detectedBook?.bookTitle ?: extractCleanBookTitle(pageTitle, headingH1) }
                val resolvedChapter = resolveChapterTitle(pageTitle, headingH1, bodyText, resolvedTitle)
                BookIdentity(
                    bookKey = activeKey,
                    bookTitle = resolvedTitle.ifBlank { "未命名合集" },
                    chapterTitle = resolvedChapter,
                    urlPrefix = detectedBook?.urlPrefix.orEmpty(),
                )
            }
            else -> null
        } ?: return@withContext null

        val detected = detectWebSource(normalizedUrl)
        val expectedBookFile = "${bookIdentity.bookTitle}.md"
        val sameHostBooks = downloadDao.listDoneBySourceKey(detected.sourceKey)
            .filter { it.fileName.endsWith(".md", ignoreCase = true) && !SidecarMetadataWriter.isSidecarFileName(it.fileName) }
        val existingBook = sameHostBooks.firstOrNull { rec ->
            rec.fileName.equals(expectedBookFile, ignoreCase = true) ||
                (bookIdentity.urlPrefix.isNotEmpty() && rec.url.lowercase(Locale.US).contains(bookIdentity.urlPrefix.lowercase(Locale.US)))
        } ?: sameHostBooks.firstOrNull() ?: return@withContext null

        val now = System.currentTimeMillis()
        val existingMd = readExistingText(context, existingBook, knowledgeDao)
        val canonicalTitle = MarkdownAutoFormatter.resolveCanonicalBookTitle(
            existingMarkdown = existingMd,
            existingFileName = existingBook.fileName,
            fallbackBookTitle = bookIdentity.bookTitle,
        )
        val decision = evaluateAutoAppendCandidate(
            autoAppendEnabled = true,
            existingMarkdown = existingMd,
            bookTitle = canonicalTitle,
            chapterTitle = bookIdentity.chapterTitle,
            chapterUrl = normalizedUrl,
            bodyText = bodyText,
            updatedAtMs = now,
        )
        if (!decision.shouldAppend || decision.appendResult == null) {
            val curCount = MarkdownAutoFormatter.extractChapterCount(existingMd)
            runCatching {
                android.util.Log.d(
                    LOG_TAG_AUTO_APPEND,
                    "source=$triggerSource -> title=${bookIdentity.chapterTitle} -> result=skip(${decision.reason}) -> totalChapters=$curCount",
                )
            }
            return@withContext null
        }

        val res = appendToExistingBook(
            context = context,
            existingBook = existingBook,
            bookIdentity = bookIdentity.copy(bookTitle = canonicalTitle),
            chapterUrl = normalizedUrl,
            cleanBody = bodyText.trim(),
            readProgressPercent = readProgressPercent,
            downloadDao = downloadDao,
            smartFolders = smartFolders,
            knowledgeDao = knowledgeDao,
            isEnglish = isEnglish,
            now = now,
        )
        val finalCount = MarkdownAutoFormatter.extractChapterCount(res.savedMarkdown)
            .takeIf { it > 0 } ?: MarkdownAutoFormatter.extractChapterCount(existingMd)
        runCatching {
            android.util.Log.d(
                LOG_TAG_AUTO_APPEND,
                "source=$triggerSource -> title=${bookIdentity.chapterTitle} -> result=${if (res.ok) "append" else "skip(write_failed)"} -> totalChapters=$finalCount",
            )
        }
        if (!res.ok) return@withContext null
        val shortMsg = if (isEnglish) {
            "Auto-saved to \"$canonicalTitle\" · ${bookIdentity.chapterTitle}"
        } else {
            "已顺手收进《$canonicalTitle》· ${bookIdentity.chapterTitle}"
        }
        res.copy(
            message = shortMsg,
            mergeCandidateBook = bookIdentity.copy(bookTitle = canonicalTitle),
            isAutoAppended = true,
        )
    }

    /** 供第 1 档 [SilentChapterAutoAppender] 查询同书是否已存在相同正文指纹 */
    suspend fun hasBookBodyFingerprint(
        context: Context,
        sourceUrl: String,
        bookTitle: String,
        urlPrefix: String,
        bodyFingerprint: String,
        downloadDao: DownloadDao,
        knowledgeDao: MediaKnowledgeDao?,
    ): Boolean = withContext(Dispatchers.IO) {
        if (bodyFingerprint.isBlank()) return@withContext false
        val detected = detectWebSource(sourceUrl)
        val expectedBookFile = "$bookTitle.md"
        val existingBook = downloadDao.listDoneBySourceKey(detected.sourceKey)
            .filter { it.fileName.endsWith(".md", ignoreCase = true) && !SidecarMetadataWriter.isSidecarFileName(it.fileName) }
            .firstOrNull { rec ->
                rec.fileName.equals(expectedBookFile, ignoreCase = true) ||
                    (urlPrefix.isNotEmpty() && rec.url.lowercase(Locale.US).contains(urlPrefix.lowercase(Locale.US)))
            } ?: return@withContext false
        val existingMd = readExistingText(context, existingBook, knowledgeDao)
        val chapters = MarkdownAutoFormatter.parseBookChapters(existingMd)
        chapters.any { ch ->
            val cleaned = MarkdownAutoFormatter.stripDuplicateLeadingTitle(ch.title, MarkdownAutoFormatter.cleanBodyParagraphs(ch.body))
            MarkdownAutoFormatter.bodyFingerprint(cleaned) == bodyFingerprint
        }
    }

    /** 供第 1 档 [SilentChapterAutoAppender] 静默追加章节并返回更新后总章数（失败或重复返回 0） */
    suspend fun appendChapterSnapshotSilently(
        context: Context,
        snapshot: ChapterSnapshot,
        pageTitle: String,
        readProgressPercent: Int,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        knowledgeDao: MediaKnowledgeDao?,
        isEnglish: Boolean,
        triggerSource: String = "url",
    ): Int = withContext(Dispatchers.IO) {
        val res = tryAutoAppendChapter(
            context = context,
            sourceUrl = snapshot.url,
            pageTitle = pageTitle,
            headingH1 = snapshot.chapterTitle,
            bodyText = snapshot.bodyText,
            readProgressPercent = readProgressPercent,
            downloadDao = downloadDao,
            smartFolders = smartFolders,
            knowledgeDao = knowledgeDao,
            isEnglish = isEnglish,
            triggerSource = triggerSource,
        ) ?: return@withContext 0
        if (!res.ok) return@withContext 0
        MarkdownAutoFormatter.extractChapterCount(res.savedMarkdown)
    }

    /** 结合页面 h1（如章节名）与页面标题生成去重文件名主干（供单篇/独立保存使用） */
    fun buildArticleFileStem(
        pageTitle: String,
        headingH1: String,
        sourceUrl: String,
    ): String {
        val cleanH1 = headingH1.replace(Regex("""\s+"""), " ").trim()
        val cleanTitle = pageTitle.replace(Regex("""\s+"""), " ").trim()
        val combined = when {
            cleanH1.length in 2..48 && cleanTitle.isNotEmpty() && !cleanTitle.contains(cleanH1, ignoreCase = true) ->
                "$cleanH1 - $cleanTitle"
            cleanH1.length in 2..48 && cleanTitle.isEmpty() ->
                cleanH1
            cleanTitle.isNotEmpty() ->
                cleanTitle
            else ->
                extractNormalizedHost(sourceUrl) ?: "article"
        }
        return SmartFolderEngine.sanitizeSegment(combined).take(64).ifBlank { "article" }
    }

    /**
     * 确定性域名 `sourceKey`：
     * - 仅接受 `http://` / `https://`；
     * - 剥离协议、端口、路径、查询参数与 `www.` 前缀并小写；
     * - 非法链接、`file://`、`about:`、`javascript:` 等一律兜底返回 `unknown_web`。
     */
    fun normalizeWebSourceKey(rawUrl: String?): String {
        val host = extractNormalizedHost(rawUrl) ?: return SOURCE_UNKNOWN_WEB
        return "web_$host"
    }

    /** 提取归一化后的纯域名（剥离协议/端口/路径及 www./m./wap./mobile. 移动端子域，小写）；非法或非 http(s) 返回 null */
    fun extractNormalizedHost(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val rawHost = uri.host?.trim()?.lowercase(Locale.US)?.trimEnd('.') ?: return null
        if (rawHost.isEmpty() || rawHost.any { it.isWhitespace() || it == '/' || it == '\\' }) return null
        var cleanHost = rawHost
        for (prefix in listOf("www.", "m.", "wap.", "mobile.")) {
            if (cleanHost.startsWith(prefix) && cleanHost.length > prefix.length + 3) {
                cleanHost = cleanHost.removePrefix(prefix)
                break
            }
        }
        cleanHost = cleanHost.trim()
        if (cleanHost.isEmpty()) return null
        return cleanHost
    }

    /** 将浏览器 URL 转为对齐 `folder_rules` 的 [DetectedSource] */
    fun detectWebSource(rawUrl: String?): DetectedSource {
        val host = extractNormalizedHost(rawUrl)
        if (host == null) {
            return DetectedSource(
                sourceKey = SOURCE_UNKNOWN_WEB,
                labelZh = "网页",
                labelEn = "Web",
            )
        }
        return DetectedSource(
            sourceKey = "web_$host",
            labelZh = host,
            labelEn = host,
        )
    }

    /** 清洗网页正文并生成带干净原文链接的自动排版 Markdown */
    fun buildCleanArticleMarkdown(
        title: String,
        sourceUrl: String,
        bodyText: String,
        savedAtMs: Long = System.currentTimeMillis(),
    ): String = MarkdownAutoFormatter.formatSingleArticle(title, sourceUrl, bodyText, savedAtMs)

    /**
     * 多章节容器场景下优先选取用户当前正在看的活跃容器（纯 Kotlin 可单测）：
     * - 跳过隐藏或已滑出视口（overlap <= 0）的历史章节容器；
     * - 优先命中视口中心点（containsViewportCenter）的容器，其次选视口重叠面积最大者。
     */
    fun selectActiveVisibleContainer(
        candidates: List<VisibleContainerCandidate>,
        viewportHeight: Float,
    ): VisibleContainerCandidate? {
        if (candidates.isEmpty() || viewportHeight <= 0f) return null
        val visibleInViewport = candidates.mapNotNull { c ->
            if (!c.visible || c.width <= 0f || c.body.trim().isEmpty()) return@mapNotNull null
            val ovH = (minOf(c.bottom, viewportHeight) - maxOf(c.top, 0f)).coerceAtLeast(0f)
            if (ovH <= 0f) return@mapNotNull null
            c to (ovH * c.width)
        }
        if (visibleInViewport.isEmpty()) return null
        visibleInViewport.firstOrNull { it.first.containsViewportCenter }?.let { return it.first }
        return visibleInViewport.maxByOrNull { it.second }?.first
    }

    /** SPA 章节标题/URL 签名变化触发判定（纯 Kotlin 可单测） */
    fun shouldTriggerSpaAutoAppend(
        prevSignature: String,
        newSignature: String,
        autoAppendEnabled: Boolean,
    ): Boolean {
        if (!autoAppendEnabled) return false
        val cleanNew = newSignature.trim()
        if (cleanNew.isEmpty()) return false
        return cleanNew != prevSignature.trim()
    }

    /** 规范化重访提示（查询同站已存条数、同书已收章数、本页是否已离线及上次阅读位置） */
    suspend fun inspectRevisit(
        rawUrl: String,
        dao: DownloadDao,
        knowledgeDao: MediaKnowledgeDao? = null,
        pageTitle: String = "",
    ): WebRevisitHint? = withContext(Dispatchers.IO) {
        val host = extractNormalizedHost(rawUrl) ?: return@withContext null
        val sourceKey = "web_$host"
        val sameHostItems = dao.listDoneBySourceKey(sourceKey)
            .filterNot { SidecarMetadataWriter.isSidecarFileName(it.fileName) }
        val exactPage = dao.findLatestDoneByUrl(rawUrl.trim())
        if (sameHostItems.isEmpty() && exactPage == null) return@withContext null

        val bookIdentity = detectBookIdentity(rawUrl, pageTitle, "")
        val bookRec = if (bookIdentity != null) {
            val expectedBookFile = "${bookIdentity.bookTitle}.md"
            sameHostItems.firstOrNull { rec ->
                rec.fileName.equals(expectedBookFile, ignoreCase = true) ||
                    (bookIdentity.urlPrefix.isNotEmpty() && rec.url.lowercase(Locale.US).contains(bookIdentity.urlPrefix.lowercase(Locale.US)))
            }
        } else {
            sameHostItems.firstOrNull { it.fileName.endsWith(".md", ignoreCase = true) }
        }
        val bookChapters = bookRec?.let { rec ->
            val cachedMd = runCatching { knowledgeDao?.getByDownloadId(rec.id)?.transcript }.getOrNull()
            MarkdownAutoFormatter.extractChapterCount(cachedMd)
        } ?: 0

        WebRevisitHint(
            sourceKey = sourceKey,
            hostLabel = host,
            savedCountForHost = sameHostItems.size.coerceAtLeast(if (exactPage != null) 1 else 0),
            currentPageOffline = exactPage?.isOfflineAvailable == true || (bookRec?.isOfflineAvailable == true && bookChapters > 0),
            lastReadPercent = (exactPage?.readProgressPercent ?: bookRec?.readProgressPercent ?: 0).coerceIn(0, 100),
            latestRecordId = exactPage?.id ?: bookRec?.id ?: sameHostItems.firstOrNull()?.id,
            bookChapterCount = bookChapters,
        )
    }

    /**
     * 将当前网页干净 Markdown 直通 [SafFolderWriter] 落盘，支持同书合并追加、自动排版与同目录 `.meta.md`。
     */
    suspend fun saveWebArticle(
        context: Context,
        sourceUrl: String,
        title: String,
        headingH1: String = "",
        bodyText: String,
        readProgressPercent: Int,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        isEnglish: Boolean,
        knowledgeDao: MediaKnowledgeDao? = null,
        overwriteDuplicate: Boolean = false,
        mergeBookDecision: Boolean? = null,
        candidateTags: List<String> = emptyList(),
    ): BrowserSaveResult = withContext(Dispatchers.IO) {
        val cleanBody = bodyText.trim()
        if (!isEffectiveArticleBody(cleanBody)) {
            return@withContext BrowserSaveResult(
                ok = false,
                message = if (isEnglish) {
                    "Couldn't read the main text on this page. Try browser reader view first."
                } else {
                    "这一页的正文没读出来，可以先试试浏览器阅读模式"
                },
            )
        }

        val normalizedUrl = sourceUrl.trim()
        val now = System.currentTimeMillis()
        val detected = detectWebSource(normalizedUrl)
        val bookIdentity = detectBookIdentity(normalizedUrl, title, headingH1, cleanBody)

        // 1. 若属于同书连载，先查库里是否已有该书记录（按书名 `<书名>.md` 或同书籍 URL 目录前缀）
        val sameHostRecords = if (bookIdentity != null) {
            downloadDao.listDoneBySourceKey(detected.sourceKey)
                .filter { it.fileName.endsWith(".md", ignoreCase = true) && !SidecarMetadataWriter.isSidecarFileName(it.fileName) }
        } else {
            emptyList()
        }
        val existingBookRecord = if (bookIdentity != null) {
            val expectedBookFile = "${bookIdentity.bookTitle}.md"
            sameHostRecords.firstOrNull { rec ->
                rec.fileName.equals(expectedBookFile, ignoreCase = true) ||
                    (bookIdentity.urlPrefix.isNotEmpty() && rec.url.lowercase(Locale.US).contains(bookIdentity.urlPrefix.lowercase(Locale.US)))
            }
        } else {
            null
        }

        // 若找到同书记录，先检查该章节 URL 是否已经存在于该书内容里
        if (bookIdentity != null && existingBookRecord != null) {
            val savedPref = mergeBookDecision ?: getBookMergePreference(context, bookIdentity.bookKey)
            if (mergeBookDecision != null) {
                setBookMergePreference(context, bookIdentity.bookKey, mergeBookDecision)
            }
            if (savedPref == null) {
                // 首次遇到同书新章节：轻问一次「要合并到同一本里吗？」
                return@withContext BrowserSaveResult(
                    ok = false,
                    needsMergeConfirm = true,
                    mergeCandidateBook = bookIdentity,
                    record = existingBookRecord,
                    message = if (isEnglish) {
                        "Merge into \"${bookIdentity.bookTitle}\"?"
                    } else {
                        "要合并到同一本《${bookIdentity.bookTitle}》里吗？"
                    },
                )
            }
            if (savedPref) {
                return@withContext appendToExistingBook(
                    context = context,
                    existingBook = existingBookRecord,
                    bookIdentity = bookIdentity,
                    chapterUrl = normalizedUrl,
                    cleanBody = cleanBody,
                    readProgressPercent = readProgressPercent,
                    downloadDao = downloadDao,
                    smartFolders = smartFolders,
                    knowledgeDao = knowledgeDao,
                    isEnglish = isEnglish,
                    now = now,
                )
            }
        }

        // 2. 普通单篇或首次建书卡：同 URL 重复检查
        val existingRecord = downloadDao.findLatestDoneByUrl(normalizedUrl)
        if (existingRecord != null && existingRecord.isOfflineAvailable && !overwriteDuplicate) {
            return@withContext BrowserSaveResult(
                ok = false,
                isDuplicate = true,
                record = existingRecord,
                message = if (isEnglish) "This page is already saved in your library" else "这页已经存过啦",
            )
        }

        val matchedRule = smartFolders.getRule(detected.sourceKey)
        val safTree = smartFolders.getActiveSafTreeUri()
        val targetSubfolder = when {
            existingRecord != null && existingRecord.folderPath.isNotBlank() -> existingRecord.folderPath
            matchedRule != null -> SmartFolderEngine.resolveFinalSubfolder(matchedRule, "DOCUMENT")
            safTree != null -> if (isEnglish) "Inbox" else "收件箱"
            else -> ""
        }

        // 首次遇到连载书籍且尚未选择不合并时，默认以 `<书名>.md` 作为书卡文件名，写入规范章节结构（自动多章拆分与跳过纯目录/简介）
        val isNewBook = bookIdentity != null && mergeBookDecision != false
        val splitNewBookChapters = if (isNewBook) {
            MarkdownAutoFormatter.splitMultiChapterBody(bookIdentity!!.chapterTitle, normalizedUrl, cleanBody)
        } else {
            emptyList()
        }
        if (isNewBook && splitNewBookChapters.isEmpty()) {
            return@withContext BrowserSaveResult(
                ok = false,
                message = if (isEnglish) {
                    "This looks like a table of contents or intro page — open a chapter first"
                } else {
                    "这页像是书本简介或目录列表，先点进正文第一章再收存吧"
                },
            )
        }
        val fileStem = if (isNewBook) bookIdentity!!.bookTitle else buildArticleFileStem(title, headingH1, normalizedUrl)
        val desiredFileName = if (overwriteDuplicate && existingRecord != null && existingRecord.fileName.endsWith(".md", true)) {
            existingRecord.fileName
        } else {
            "$fileStem.md"
        }
        val markdown = if (isNewBook) {
            MarkdownAutoFormatter.formatBookMarkdown(
                bookTitle = bookIdentity!!.bookTitle,
                chapters = splitNewBookChapters,
                updatedAtMs = now,
            )
        } else {
            MarkdownAutoFormatter.formatSingleArticle(fileStem, normalizedUrl, cleanBody, now)
        }

        var createdSafUri: Uri? = null
        var createdLocalFile: File? = null
        try {
            bookWriteMutex.withLock {
                val (finalUriStr, finalName, finalFolder, byteCount) = writeMarkdownFile(
                    context = context,
                    safTree = safTree,
                    targetSubfolder = targetSubfolder,
                    desiredFileName = desiredFileName,
                    markdown = markdown,
                    overwrite = overwriteDuplicate && existingRecord != null,
                    writer = smartFolders.writer,
                    onCreatedSaf = { createdSafUri = it },
                    onCreatedLocal = { createdLocalFile = it },
                )

                val existingVocab = runCatching { downloadDao.listExistingTags() }.getOrDefault(emptyList())
                val defaultSeeds = buildList {
                    addAll(candidateTags)
                    add(if (isEnglish) "Web" else "网页")
                    extractNormalizedHost(normalizedUrl)?.let { add(it) }
                }
                val controlledTags = SidecarMetadataWriter.normalizeAndCapTags(defaultSeeds, existingVocab)
                val primaryTag = controlledTags.firstOrNull().orEmpty()

                val savedEntity = if (overwriteDuplicate && existingRecord != null) {
                    val updated = existingRecord.copy(
                        fileName = finalName,
                        totalBytes = byteCount,
                        downloadedBytes = byteCount,
                        contentUri = finalUriStr,
                        lastPlayedAt = now,
                        sourceKey = detected.sourceKey,
                        folderPath = finalFolder,
                        readProgressPercent = readProgressPercent.coerceIn(0, 100),
                        isOfflineAvailable = true,
                    )
                    downloadDao.update(updated)
                    updated
                } else {
                    val entity = DownloadEntity(
                        url = normalizedUrl,
                        fileName = finalName,
                        mimeType = "text/markdown",
                        kind = "DOCUMENT",
                        status = DownloadStatus.DONE,
                        totalBytes = byteCount,
                        downloadedBytes = byteCount,
                        contentUri = finalUriStr,
                        createdAt = now,
                        referer = normalizedUrl,
                        tag = primaryTag,
                        lastPlayedAt = now,
                        sourceKey = detected.sourceKey,
                        folderPath = finalFolder,
                        readProgressPercent = readProgressPercent.coerceIn(0, 100),
                        isOfflineAvailable = true,
                    )
                    val insertedId = downloadDao.insert(entity)
                    entity.copy(id = insertedId)
                }

                // 在同一互斥锁内串行写入 .meta.md（与 .md 共享完全一致的章数、时间戳与完整章节目录）
                val finalBookChapters = if (isNewBook) MarkdownAutoFormatter.parseBookChapters(markdown) else emptyList()
                val extractive = SidecarMetadataWriter.buildExtractiveSummary(fileStem, cleanBody)
                val metaOneLiner = if (finalBookChapters.isNotEmpty()) {
                    if (isEnglish) "$fileStem (${finalBookChapters.size} chapters)"
                    else "《$fileStem》已收 ${finalBookChapters.size} 章"
                } else {
                    extractive.oneLiner
                }
                val metaBullets = if (finalBookChapters.isNotEmpty()) {
                    finalBookChapters.mapIndexed { idx, ch -> "${idx + 1}. ${ch.title}" }
                } else {
                    extractive.bullets
                }
                val sidecarUri = SidecarMetadataWriter.writeSidecarForRecord(
                    record = savedEntity,
                    meta = SidecarMetaDocument(
                        sourceFileName = finalName,
                        sourceUrl = normalizedUrl,
                        sourceKey = detected.sourceKey,
                        folderPath = finalFolder,
                        tags = controlledTags,
                        summaryMode = "extractive",
                        oneLiner = metaOneLiner,
                        bullets = metaBullets,
                        updatedAtMs = now,
                    ),
                    smartFolders = smartFolders,
                )

                runCatching {
                    knowledgeDao?.upsert(
                        MediaKnowledgeEntity(
                            downloadId = savedEntity.id,
                            transcript = markdown,
                            sourceType = "web_markdown",
                            updatedAt = now,
                        ),
                    )
                }

                if (finalBookChapters.isNotEmpty() && bookIdentity != null) {
                    emitChapterCountUpdate(
                        bookKey = bookIdentity.bookKey,
                        sourceKey = detected.sourceKey,
                        bookTitle = fileStem,
                        chapterCount = finalBookChapters.size,
                        updatedAtMs = now,
                    )
                }

                val receipt = if (overwriteDuplicate && existingRecord != null) {
                    if (isEnglish) "Updated offline copy in your library" else "已帮你更新这一页的离线正文啦"
                } else {
                    buildSuccessReceipt(finalFolder, isEnglish)
                }
                BrowserSaveResult(
                    ok = true,
                    message = receipt,
                    record = savedEntity,
                    sidecarUri = sidecarUri,
                    canUndo = !(overwriteDuplicate && existingRecord != null),
                    mergeCandidateBook = bookIdentity,
                    savedMarkdown = markdown,
                )
            }
        } catch (t: Throwable) {
            createdSafUri?.let { runCatching { smartFolders.writer.deleteDocumentUri(it) } }
            createdLocalFile?.let { runCatching { it.delete() } }
            BrowserSaveResult(
                ok = false,
                message = buildFailureReceipt(t, isEnglish),
                canUndo = false,
            )
        }
    }

    /**
     * 免费书下载直通（仅限站方直接提供的 `.txt` / `.epub` / `.md` 单文件）：
     * 经 [SafFolderWriter] 落入澄镜真实文件夹，自动建 1 张书卡并生成同目录 `<原件完整文件名>.meta.md`。
     */
    suspend fun downloadDirectBookToSaf(
        context: Context,
        http: OkHttpClient,
        fileUrl: String,
        fileName: String,
        mimeType: String,
        pageUrl: String?,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        knowledgeDao: MediaKnowledgeDao?,
        isEnglish: Boolean,
    ): BrowserSaveResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val safeName = SmartFolderEngine.sanitizeFileName(fileName)
        val (resolvedMime, resolvedKind) = SmartFolderEngine.resolveMimeAndKind(mimeType, safeName)
        val detected = detectWebSource(pageUrl ?: fileUrl)
        val matchedRule = smartFolders.getRule(detected.sourceKey)
        val safTree = smartFolders.getActiveSafTreeUri()
        val targetSubfolder = when {
            matchedRule != null -> SmartFolderEngine.resolveFinalSubfolder(matchedRule, resolvedKind)
            safTree != null -> if (isEnglish) "Books" else "书籍"
            else -> ""
        }

        val tempFile = File(context.cacheDir, "book_dl_${now}_${safeName.take(40)}")
        try {
            val req = Request.Builder()
                .url(fileUrl)
                .apply {
                    if (!pageUrl.isNullOrBlank()) header("Referer", pageUrl)
                }
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                val body = resp.body ?: error("空响应")
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                }
            }
            if (tempFile.length() <= 0L) error("文件为空")

            val (finalUriStr, finalName, finalFolder, byteCount) = if (safTree != null && targetSubfolder.isNotBlank()) {
                val copied = smartFolders.writer.copyUriToSubfolder(
                    treeUri = safTree,
                    relativeSubfolder = targetSubfolder,
                    desiredName = safeName,
                    mimeType = resolvedMime,
                    sourceUri = Uri.fromFile(tempFile),
                ) ?: error("SAF 写入失败")
                Quad(copied.uri.toString(), copied.finalFileName, copied.folderPath, copied.copiedBytes)
            } else {
                val dir = File(context.filesDir, "books").apply { mkdirs() }
                val existing = dir.list()?.toSet().orEmpty()
                val uniqueName = SmartFolderEngine.nextUniqueFileName(existing, safeName)
                val dst = File(dir, uniqueName)
                tempFile.copyTo(dst, overwrite = true)
                Quad(Uri.fromFile(dst).toString(), uniqueName, "", dst.length())
            }

            // 对 .txt / .md 读取前 256KB 自动识别 UTF-8/GB18030 生成抽取式摘要（不阻塞超大书）
            val previewText = if (finalName.endsWith(".txt", true) || finalName.endsWith(".md", true)) {
                runCatching {
                    val sampleBytes = tempFile.inputStream().use {
                        TxtBookReaderSupport.readUpToBytes(it, minOf(tempFile.length().toInt(), 256 * 1024))
                    }
                    TxtBookReaderSupport.decodeBytesSmart(sampleBytes).first
                }.getOrDefault("")
            } else {
                ""
            }

            val existingVocab = runCatching { downloadDao.listExistingTags() }.getOrDefault(emptyList())
            val controlledTags = SidecarMetadataWriter.normalizeAndCapTags(
                listOf(if (isEnglish) "Books" else "书籍", detected.displayLabel(isEnglish)),
                existingVocab,
            )

            val entity = DownloadEntity(
                url = fileUrl,
                fileName = finalName,
                mimeType = resolvedMime,
                kind = "DOCUMENT",
                status = DownloadStatus.DONE,
                totalBytes = byteCount,
                downloadedBytes = byteCount,
                contentUri = finalUriStr,
                createdAt = now,
                referer = pageUrl,
                tag = controlledTags.firstOrNull().orEmpty(),
                lastPlayedAt = now,
                sourceKey = detected.sourceKey,
                folderPath = finalFolder,
                isOfflineAvailable = true,
            )
            val id = downloadDao.insert(entity)
            val savedEntity = entity.copy(id = id)

            if (previewText.isNotBlank()) {
                runCatching {
                    knowledgeDao?.upsert(
                        MediaKnowledgeEntity(
                            downloadId = id,
                            transcript = previewText.take(60_000),
                            sourceType = "book_download",
                            updatedAt = now,
                        ),
                    )
                }
            }

            val extractive = SidecarMetadataWriter.buildExtractiveSummary(finalName, previewText)
            val sidecarUri = SidecarMetadataWriter.writeSidecarForRecord(
                record = savedEntity,
                meta = SidecarMetaDocument(
                    sourceFileName = finalName,
                    sourceUrl = fileUrl,
                    sourceKey = detected.sourceKey,
                    folderPath = finalFolder,
                    tags = controlledTags,
                    summaryMode = "extractive",
                    oneLiner = extractive.oneLiner,
                    bullets = extractive.bullets,
                    updatedAtMs = now,
                ),
                smartFolders = smartFolders,
            )

            BrowserSaveResult(
                ok = true,
                message = buildSuccessReceipt(finalFolder, isEnglish),
                record = savedEntity,
                sidecarUri = sidecarUri,
                canUndo = true,
            )
        } catch (t: Throwable) {
            BrowserSaveResult(
                ok = false,
                message = buildFailureReceipt(t, isEnglish),
                canUndo = false,
            )
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    /** 撤销刚刚存入的网页正文及其同目录伴生 `.meta.md` */
    suspend fun undoSavedArticle(
        result: BrowserSaveResult,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
    ): Boolean = withContext(Dispatchers.IO) {
        val rec = result.record ?: return@withContext false
        runCatching { downloadDao.delete(rec.id) }
        deleteStoredUri(rec.contentUri, smartFolders.writer)
        deleteStoredUri(result.sidecarUri, smartFolders.writer)
        true
    }

    /** 家人语气成功回执 */
    fun buildSuccessReceipt(folderPath: String, isEnglish: Boolean): String = when {
        folderPath.isNotBlank() && isEnglish -> "Saved to \"$folderPath\" — ready offline anytime"
        folderPath.isNotBlank() -> "帮你收进「$folderPath」啦，断网也能随时翻看"
        isEnglish -> "Saved to your Siftkeep library — ready offline anytime"
        else -> "帮你收进澄镜库啦，断网也能随时翻看"
    }

    /** 人话失败回执（不暴露英文堆栈） */
    fun buildFailureReceipt(error: Throwable?, isEnglish: Boolean): String {
        val raw = error?.message.orEmpty()
        val isPerm = raw.contains("permission", true) || raw.contains("SecurityException", true)
        return when {
            isPerm && isEnglish -> "Folder permission expired. Re-select your Siftkeep folder in Settings and try again."
            isPerm -> "文件夹授权好像过期了，去设置里重新选一下澄镜目录再试就行"
            isEnglish -> "Couldn't save this page right now. Nothing was changed — feel free to try again."
            else -> "这次没存下来，原文件没有受影响，你可以稍后再试一次"
        }
    }

    private suspend fun appendToExistingBook(
        context: Context,
        existingBook: DownloadEntity,
        bookIdentity: BookIdentity,
        chapterUrl: String,
        cleanBody: String,
        readProgressPercent: Int,
        downloadDao: DownloadDao,
        smartFolders: SmartFolderRepository,
        knowledgeDao: MediaKnowledgeDao?,
        isEnglish: Boolean,
        now: Long,
    ): BrowserSaveResult = bookWriteMutex.withLock {
        val latestBook = downloadDao.getById(existingBook.id) ?: existingBook
        val existingMd = readExistingText(context, latestBook, knowledgeDao)
        // 严格保留已有书本 H1 或文件名中的书名，严禁用单章标题覆盖整本书名与标签
        val canonicalBookTitle = MarkdownAutoFormatter.resolveCanonicalBookTitle(
            existingMarkdown = existingMd,
            existingFileName = latestBook.fileName,
            fallbackBookTitle = bookIdentity.bookTitle,
        )
        val appendRes = MarkdownAutoFormatter.appendChapterIfAbsent(
            existingMarkdown = existingMd,
            bookTitle = canonicalBookTitle,
            newChapter = BookChapter(
                title = bookIdentity.chapterTitle,
                sourceUrl = chapterUrl,
                body = cleanBody,
            ),
            updatedAtMs = now,
        )
        if (appendRes.alreadyExists) {
            return@withLock BrowserSaveResult(
                ok = false,
                isDuplicate = !appendRes.isDuplicateBody,
                record = latestBook,
                message = when {
                    appendRes.isDuplicateBody && isEnglish ->
                        "Page text hasn't updated yet — wait a moment and try saving again"
                    appendRes.isDuplicateBody ->
                        "页面正文还没刷新，稍后再收存试试"
                    isEnglish ->
                        "This chapter is already saved in \"$canonicalBookTitle\""
                    else ->
                        "这一章已经收过啦"
                },
            )
        }

        val safTree = smartFolders.getActiveSafTreeUri()
        return@withLock try {
            val (finalUriStr, finalName, finalFolder, byteCount) = writeMarkdownFile(
                context = context,
                safTree = safTree,
                targetSubfolder = latestBook.folderPath,
                desiredFileName = latestBook.fileName,
                markdown = appendRes.markdown,
                overwrite = true,
                writer = smartFolders.writer,
                onCreatedSaf = {},
                onCreatedLocal = {},
            )
            val updated = latestBook.copy(
                fileName = finalName,
                totalBytes = byteCount,
                downloadedBytes = byteCount,
                contentUri = finalUriStr,
                lastPlayedAt = now,
                folderPath = finalFolder,
                readProgressPercent = readProgressPercent.coerceIn(0, 100),
                isOfflineAvailable = true,
            )
            downloadDao.update(updated)

            runCatching {
                knowledgeDao?.upsert(
                    MediaKnowledgeEntity(
                        downloadId = updated.id,
                        transcript = appendRes.markdown,
                        sourceType = "web_markdown",
                        updatedAt = now,
                    ),
                )
            }

            // 原子同步 .meta.md：使用同一时间戳、同一权威书名、同一章数与完整章节目录
            val finalChapters = MarkdownAutoFormatter.parseBookChapters(appendRes.markdown)
            val existingVocab = runCatching { downloadDao.listExistingTags() }.getOrDefault(emptyList())
            val controlledTags = SidecarMetadataWriter.normalizeAndCapTags(
                listOf(updated.tag.ifBlank { if (isEnglish) "Web" else "网页" }, canonicalBookTitle),
                existingVocab,
            )
            val sidecarUri = SidecarMetadataWriter.writeSidecarForRecord(
                record = updated,
                meta = SidecarMetaDocument(
                    sourceFileName = finalName,
                    sourceUrl = chapterUrl,
                    sourceKey = updated.sourceKey,
                    folderPath = finalFolder,
                    tags = controlledTags,
                    summaryMode = "extractive",
                    oneLiner = if (isEnglish) {
                        "$canonicalBookTitle (${finalChapters.size} chapters)"
                    } else {
                        "《$canonicalBookTitle》已收 ${finalChapters.size} 章"
                    },
                    bullets = finalChapters.mapIndexed { idx, ch -> "${idx + 1}. ${ch.title}" },
                    updatedAtMs = now,
                ),
                smartFolders = smartFolders,
            )

            // 落盘完成后立即广播最新章数，确保阅读页顶部胶囊实时刷新
            emitChapterCountUpdate(
                bookKey = bookIdentity.bookKey,
                sourceKey = updated.sourceKey,
                bookTitle = canonicalBookTitle,
                chapterCount = finalChapters.size,
                updatedAtMs = now,
            )

            BrowserSaveResult(
                ok = true,
                message = if (isEnglish) {
                    "Appended to \"$canonicalBookTitle\" (${finalChapters.size} chapters)"
                } else {
                    "已追加到《$canonicalBookTitle》（共 ${finalChapters.size} 章）"
                },
                record = updated,
                sidecarUri = sidecarUri,
                canUndo = false,
                mergeCandidateBook = bookIdentity.copy(bookTitle = canonicalBookTitle),
                savedMarkdown = appendRes.markdown,
            )
        } catch (t: Throwable) {
            BrowserSaveResult(
                ok = false,
                message = buildFailureReceipt(t, isEnglish),
                canUndo = false,
            )
        }
    }

    private suspend fun readExistingText(
        context: Context,
        rec: DownloadEntity,
        knowledgeDao: MediaKnowledgeDao?,
    ): String {
        val uriStr = rec.contentUri?.takeIf { it.isNotBlank() }
        if (uriStr != null) {
            val fromFile = runCatching {
                val uri = Uri.parse(uriStr)
                val input = if (uri.scheme.equals("file", ignoreCase = true)) {
                    uri.path?.let { File(it).takeIf { f -> f.exists() }?.inputStream() }
                } else {
                    context.contentResolver.openInputStream(uri)
                }
                val isMd = rec.fileName.endsWith(".md", ignoreCase = true) ||
                    rec.mimeType.equals("text/markdown", ignoreCase = true)
                input?.use { stream ->
                    val bytes = stream.readBytes()
                    // 本应用落盘的 .md 强制按 UTF-8 读取，严禁误判 GB18030 导致二次转码乱码
                    if (isMd) {
                        val offset = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
                        String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
                    } else {
                        TxtBookReaderSupport.decodeBytesSmart(bytes).first
                    }
                }.orEmpty()
            }.getOrDefault("")
            if (fromFile.isNotBlank()) return fromFile
        }
        return runCatching { knowledgeDao?.getByDownloadId(rec.id)?.transcript.orEmpty() }.getOrDefault("")
    }

    private suspend fun writeMarkdownFile(
        context: Context,
        safTree: Uri?,
        targetSubfolder: String,
        desiredFileName: String,
        markdown: String,
        overwrite: Boolean,
        writer: SafFolderWriter,
        onCreatedSaf: (Uri) -> Unit,
        onCreatedLocal: (File) -> Unit,
    ): Quad {
        return if (safTree != null && targetSubfolder.isNotBlank()) {
            val safRes = writer.writeUtf8TextToSubfolder(
                treeUri = safTree,
                relativeSubfolder = targetSubfolder,
                desiredName = desiredFileName,
                mimeType = "text/markdown",
                content = markdown,
                overwriteExisting = overwrite,
            ) ?: error("SAF 文件夹写入未返回文件地址")
            if (!overwrite) onCreatedSaf(safRes.uri)
            Quad(safRes.uri.toString(), safRes.finalFileName, safRes.folderPath, safRes.copiedBytes)
        } else {
            val dir = File(context.filesDir, "web_articles").apply { mkdirs() }
            val targetName = if (overwrite) {
                desiredFileName
            } else {
                val existingNames = dir.list()?.toSet().orEmpty()
                SmartFolderEngine.nextUniqueFileName(existingNames, desiredFileName)
            }
            val outFile = File(dir, targetName)
            outFile.writeText(markdown, Charsets.UTF_8)
            if (!overwrite) onCreatedLocal(outFile)
            Quad(Uri.fromFile(outFile).toString(), targetName, "", outFile.length())
        }
    }

    private suspend fun deleteStoredUri(uriStr: String?, writer: SafFolderWriter) {
        val raw = uriStr?.trim().orEmpty()
        if (raw.isEmpty()) return
        val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return
        if (uri.scheme.equals("file", ignoreCase = true)) {
            uri.path?.let { runCatching { File(it).delete() } }
        } else {
            writer.deleteDocumentUri(uri)
        }
    }

    private data class Quad(
        val uri: String,
        val name: String,
        val folder: String,
        val bytes: Long,
    )
}
