package com.bx.xiutanmu.ui.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.storage.BrowserSaveBridge
import com.bx.xiutanmu.core.storage.HighlightEntry
import com.bx.xiutanmu.core.storage.HighlightTone
import com.bx.xiutanmu.core.storage.MarkdownAutoFormatter
import com.bx.xiutanmu.core.storage.SidecarMetadataWriter
import com.bx.xiutanmu.core.storage.TxtBookReaderSupport
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 全屏 Markdown / TXT 惰性渲染条目 */
sealed interface ReaderItem {
    data class H1(val text: String) : ReaderItem
    data class H2(val text: String, val chapterNo: Int) : ReaderItem
    data class MetaLink(val hostLabel: String, val url: String) : ReaderItem
    data class Quote(val text: String) : ReaderItem
    data class Paragraph(val text: String) : ReaderItem
}

/** 章节定位锚点（精确映射到 LazyColumn itemIndex） */
data class ReaderChapterAnchor(
    val chapterNo: Int,
    val title: String,
    val itemIndex: Int,
)

/** 阅读进度快照 */
data class ReaderProgressState(
    val chapterNo: Int,
    val totalChapters: Int,
    val percent: Int,
)

/**
 * 纯 Kotlin 文本分块与 LazyColumn 进度计算引擎（零 Android 依赖，可单测）。
 */
object TextBookLayoutEngine {

    private val TXT_CHAPTER_REGEX = Regex(
        """^(?:第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇](?:[\s　：:、.-].*)?|Chapter\s+\d+(?:[\s:.-].*)?|序章(?:[\s　：:].*)?|楔子(?:[\s　：:].*)?|尾声(?:[\s　：:].*)?)$""",
        RegexOption.IGNORE_CASE,
    )

    // 中文公文与常见文档小标题层级（如「一、总体要求」「（一）出台背景」「（二）起草过程」「第一章 总则」）
    private val CHINESE_SUBHEADING_REGEX = Regex(
        """^(?:第[一二三四五六七八九十百千万零〇○\d]{1,8}[章节回卷集部篇条款部分](?:[\s　：:、.-].*)?|[一二三四五六七八九十百]+、.+|（[一二三四五六七八九十百]+）.+|\([一二三四五六七八九十百]+\).+|Chapter\s+\d+(?:[\s:.-].*)?|序章(?:[\s　：:].*)?|楔子(?:[\s　：:].*)?|尾声(?:[\s　：:].*)?)$""",
        RegexOption.IGNORE_CASE,
    )

    /** 判断纯文本段落是否属于中文/常见文档小标题（如「（一）出台背景」「一、总体要求」） */
    fun isInlineHeadingText(rawText: String): Boolean {
        val text = rawText.replace(Regex("""^#{1,6}\s*"""), "").trim()
        if (text.isEmpty() || text.length > 36 || text.contains('\n')) return false
        val hasSentencePunctuation = text.any { it == '。' || it == '；' || it == '？' || it == '！' || it == ';' }
        if (hasSentencePunctuation) return false
        if (text.count { it == '，' || it == ',' } >= 2) return false
        return CHINESE_SUBHEADING_REGEX.matches(text)
    }

    /**
     * 向上回溯某段落所属的最近小标题：
     * - 倒序扫描 `targetItemIndex - 1` 至 `0`：
     *   优先命中 `ReaderItem.H2`，其次命中符合中文小标题规则的 `ReaderItem.Paragraph`（如「（一）出台背景」），
     *   兼容未挂 Word Heading 样式但文本层级清晰的小标题；
     * - 若确实无上级小标题，返回空字符串 `""`（绝不误拿全文 H1 当小标题）。
     */
    fun resolveSectionTitle(
        items: List<ReaderItem>,
        anchors: List<ReaderChapterAnchor>,
        targetItemIndex: Int,
    ): String {
        if (items.isEmpty() || targetItemIndex <= 0) return ""
        val upper = (targetItemIndex - 1).coerceAtMost(items.lastIndex)
        for (i in upper downTo 0) {
            when (val it = items[i]) {
                is ReaderItem.H2 -> {
                    val clean = it.text.replace(Regex("""^#{1,6}\s*"""), "").trim()
                    if (clean.isNotEmpty() && clean != "目录" && !clean.equals("Table of Contents", ignoreCase = true)) {
                        return clean
                    }
                }
                is ReaderItem.Paragraph -> {
                    if (isInlineHeadingText(it.text)) {
                        return it.text.replace(Regex("""^#{1,6}\s*"""), "").trim()
                    }
                }
                else -> {}
            }
        }
        return anchors.lastOrNull { it.itemIndex < targetItemIndex }?.title.orEmpty()
    }

    /** 将清洗后的 Markdown / TXT 拆分为 LazyColumn 惰性段落条目与精确章节锚点 */
    fun parseItems(rawText: String): Pair<List<ReaderItem>, List<ReaderChapterAnchor>> {
        if (rawText.isBlank()) return emptyList<ReaderItem>() to emptyList()
        val mdChapterCount = MarkdownAutoFormatter.extractChapterCount(rawText)
        val hasMdChapters = mdChapterCount > 0
        val clean = MarkdownAutoFormatter.cleanPreviewMarkdown(
            markdown = rawText,
            hideTocSection = mdChapterCount > 1,
        )
        if (clean.isBlank()) return emptyList<ReaderItem>() to emptyList()

        val items = ArrayList<ReaderItem>()
        val anchors = ArrayList<ReaderChapterAnchor>()

        // 逐行扫描：确保 `^##\s+` 章节头无论与前后正文间隔单换行还是双换行都能被 100% 精确识别，
        // 与 MarkdownAutoFormatter.extractChapterCount 保持严格一致
        val lines = clean.replace("\r\n", "\n").replace("\r", "\n").lines()
        val paraBuf = ArrayList<String>()
        val quoteBuf = ArrayList<String>()

        fun flushPara() {
            if (paraBuf.isEmpty()) return
            val text = paraBuf.joinToString("\n").trim()
            paraBuf.clear()
            if (text.isNotEmpty()) {
                items += ReaderItem.Paragraph(text)
            }
        }

        fun flushQuote() {
            if (quoteBuf.isEmpty()) return
            val text = quoteBuf.joinToString("\n").trim()
            quoteBuf.clear()
            if (text.isNotEmpty()) {
                items += ReaderItem.Quote(text)
            }
        }

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                flushPara()
                flushQuote()
                continue
            }
            when {
                line.startsWith("# ") -> {
                    flushPara()
                    flushQuote()
                    items += ReaderItem.H1(line.removePrefix("# ").trim())
                }
                line.startsWith("## ") -> {
                    flushPara()
                    flushQuote()
                    val title = line.removePrefix("## ").replace(Regex("""^#{1,6}\s*"""), "").trim()
                    if (title.isNotEmpty() && title != "目录" && !title.equals("Table of Contents", ignoreCase = true)) {
                        val no = anchors.size + 1
                        anchors += ReaderChapterAnchor(no, title, items.size)
                        items += ReaderItem.H2(title, no)
                    }
                }
                line.startsWith("- 原文链接：") || line.startsWith("> 原文链接：") -> {
                    flushPara()
                    flushQuote()
                    val url = line.substringAfter("：").trim()
                    val host = BrowserSaveBridge.extractNormalizedHost(url) ?: url
                    items += ReaderItem.MetaLink(host, url)
                }
                line.startsWith(">") -> {
                    flushPara()
                    val qLine = line.removePrefix(">").trim()
                    if (qLine.isNotEmpty()) quoteBuf += qLine
                }
                !hasMdChapters && line.length <= 64 && TXT_CHAPTER_REGEX.matches(line) -> {
                    flushPara()
                    flushQuote()
                    val no = anchors.size + 1
                    anchors += ReaderChapterAnchor(no, line, items.size)
                    items += ReaderItem.H2(line, no)
                }
                else -> {
                    flushQuote()
                    if (paraBuf.isNotEmpty() && paraBuf.sumOf { it.length } > 280) {
                        flushPara()
                    }
                    paraBuf += line
                }
            }
        }
        flushPara()
        flushQuote()
        return items to anchors
    }

    /** 基于 LazyColumn 的 firstVisibleItemIndex / 总 item 数计算稳定进度与当前章节号 */
    fun computeProgress(
        firstVisibleIndex: Int,
        totalItems: Int,
        anchors: List<ReaderChapterAnchor>,
    ): ReaderProgressState {
        val totalChapters = anchors.size
        val safeIdx = firstVisibleIndex.coerceAtLeast(0)
        val pct = if (totalItems <= 1 || safeIdx <= 0) {
            0
        } else {
            ((safeIdx.toFloat() / (totalItems - 1).toFloat()) * 100f).toInt().coerceIn(0, 100)
        }
        val chapterNo = if (totalChapters == 0) {
            0
        } else {
            anchors.lastOrNull { it.itemIndex <= safeIdx }?.chapterNo ?: 1
        }
        return ReaderProgressState(
            chapterNo = chapterNo,
            totalChapters = totalChapters,
            percent = pct,
        )
    }

    /** 根据上次保存的百分比反算 LazyColumn 恢复位置 */
    fun itemIndexForPercent(savedPercent: Int, totalItems: Int): Int {
        if (totalItems <= 1 || savedPercent <= 0) return 0
        val clamped = savedPercent.coerceIn(0, 100)
        return ((clamped / 100f) * (totalItems - 1)).toInt().coerceIn(0, totalItems - 1)
    }
}

/**
 * 全屏流畅 Markdown / TXT 阅读器（对齐 [DocxReaderOverlay] 体验）：
 * - 使用 LazyColumn 逐段惰性渲染，杜绝大长文卡顿与 BottomSheet 嵌套滚动冲突；
 * - 支持 UTF-8 / GB18030 自动解码、章节目录抽屉直跳、可选「用其他应用打开」；
 * - 打开加载完成后自动 `scrollToItem` 恢复上次位置，仅在用户主动滚动超过阈值后以 500ms 防抖保存进度。
 */
@Composable
fun TextBookReaderOverlay(
    record: DownloadEntity,
    cachedText: String,
    container: AppContainer,
    relatedItems: List<com.bx.xiutanmu.core.storage.LocalRelatedItem> = emptyList(),
    onOpenRelated: ((DownloadEntity) -> Unit)? = null,
    onSaveNote: ((title: String, body: String) -> Unit)? = null,
    onAskAi: ((extractedBody: String) -> Unit)? = null,
    onTimestampClick: ((timeSec: Int, itemIndex: Int) -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val p = Xiu.palette
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var loading by remember(record.id) { mutableStateOf(true) }
    var rawFullText by remember(record.id) { mutableStateOf(cachedText) }
    var readerItems by remember(record.id) { mutableStateOf<List<ReaderItem>>(emptyList()) }
    var chapterAnchors by remember(record.id) { mutableStateOf<List<ReaderChapterAnchor>>(emptyList()) }
    var showTocSheet by remember(record.id) { mutableStateOf(false) }
    var showStyleSheet by remember(record.id) { mutableStateOf(false) }
    var editMode by remember(record.id) { mutableStateOf(false) }
    var editTitle by remember(record.id) {
        mutableStateOf(record.fileName.removeSuffix(".md").removeSuffix(".MD").removeSuffix(".txt").removeSuffix(".TXT"))
    }
    var editBody by remember(record.id) { mutableStateOf(cachedText) }
    var selectedParaIndex by remember(record.id) { mutableStateOf<Int?>(null) }
    var showHighlightDialog by remember(record.id) { mutableStateOf(false) }
    var showHighlightsSheet by remember(record.id) { mutableStateOf(false) }
    var highlightNoteInput by remember(record.id) { mutableStateOf("") }
    var highlightToneInput by remember(record.id) { mutableStateOf(HighlightTone.AMBER) }
    var savedHighlights by remember(record.id) { mutableStateOf<List<HighlightEntry>>(emptyList()) }
    var initialRestored by remember(record.id) { mutableStateOf(false) }
    var restoredAnchorIndex by remember(record.id) { mutableStateOf(0) }
    var userScrolled by remember(record.id) { mutableStateOf(false) }
    var currentPageIdx by remember(record.id) { mutableStateOf(0) }
    var readerToastMessage by remember(record.id) { mutableStateOf<String?>(null) }

    LaunchedEffect(readerToastMessage) {
        if (readerToastMessage != null) {
            delay(2200L)
            readerToastMessage = null
        }
    }

    // 沉浸阅读器偏好（按本机全局记住字号、行距、纸张主题与滚动/翻页模式）
    val readerPrefs = remember { context.getSharedPreferences("siftkeep_reader_prefs", android.content.Context.MODE_PRIVATE) }
    var fontSizeSp by remember { mutableStateOf(readerPrefs.getFloat("font_size_sp", 16f)) }
    var lineSpacingMul by remember { mutableStateOf(readerPrefs.getFloat("line_spacing_mul", 1.65f)) }
    var paperTheme by remember { mutableStateOf(readerPrefs.getString("paper_theme", "SYSTEM") ?: "SYSTEM") }
    var pagedMode by remember { mutableStateOf(readerPrefs.getBoolean("paged_mode", false)) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current

    val readerBg = when (paperTheme) {
        "WHITE" -> androidx.compose.ui.graphics.Color(0xFFF9FAFB)
        "WARM" -> androidx.compose.ui.graphics.Color(0xFFF6F1E7)
        "DARK" -> androidx.compose.ui.graphics.Color(0xFF141821)
        else -> p.background
    }
    val isDarkPaper = paperTheme == "DARK" || (paperTheme == "SYSTEM" && p.background.red < 0.25f)
    val readerInk = when (paperTheme) {
        "WHITE" -> androidx.compose.ui.graphics.Color(0xFF1E293B)
        "WARM" -> androidx.compose.ui.graphics.Color(0xFF3B3126)
        "DARK" -> androidx.compose.ui.graphics.Color(0xFFE2E8F0)
        else -> p.ink
    }
    val readerInkMuted = when (paperTheme) {
        "WHITE" -> androidx.compose.ui.graphics.Color(0xFF64748B)
        "WARM" -> androidx.compose.ui.graphics.Color(0xFF7C6B57)
        "DARK" -> androidx.compose.ui.graphics.Color(0xFF94A3B8)
        else -> p.inkMuted
    }
    val readerHighlightBg = when (paperTheme) {
        "DARK" -> androidx.compose.ui.graphics.Color(0xFF253248)
        "WARM" -> androidx.compose.ui.graphics.Color(0xFFECE2CE)
        else -> p.surfaceMuted
    }

    // 段落序号映射（仅针对 ReaderItem.Paragraph，从 1 起编号），供高亮还原与批注跳转使用
    val paragraphNoByItemIndex = remember(readerItems) {
        buildMap {
            var no = 0
            readerItems.forEachIndexed { idx, item ->
                if (item is ReaderItem.Paragraph) {
                    no += 1
                    put(idx, no)
                }
            }
        }
    }
    val itemIndexByParagraphNo = remember(paragraphNoByItemIndex) {
        paragraphNoByItemIndex.entries.associate { (idx, no) -> no to idx }
    }
    val highlightByItemIndex = remember(savedHighlights, readerItems, itemIndexByParagraphNo) {
        buildMap<Int, HighlightEntry> {
            for (h in savedHighlights) {
                val directIdx = if (h.paragraphNo > 0) itemIndexByParagraphNo[h.paragraphNo] else null
                if (directIdx != null) {
                    put(directIdx, h)
                } else {
                    val normQ = h.quote.replace(Regex("""\s+"""), "").trim()
                    if (normQ.length >= 4) {
                        val fallbackIdx = readerItems.indexOfFirst { item ->
                            item is ReaderItem.Paragraph &&
                                item.text.replace(Regex("""\s+"""), "").contains(normQ.take(24))
                        }
                        if (fallbackIdx >= 0) put(fallbackIdx, h)
                    }
                }
            }
        }
    }

    LaunchedEffect(record.id, record.contentUri) {
        loading = true
        initialRestored = false
        userScrolled = false
        val fullText = withContext(Dispatchers.IO) {
            val fromFile = record.contentUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
                runCatching {
                    val uri = Uri.parse(uriStr)
                    val input = if (uri.scheme.equals("file", ignoreCase = true)) {
                        uri.path?.let { File(it).takeIf { f -> f.exists() }?.inputStream() }
                    } else {
                        context.contentResolver.openInputStream(uri)
                    }
                    input?.use { stream ->
                        val isDocx = record.fileName.endsWith(".docx", ignoreCase = true) ||
                            record.mimeType.contains("wordprocessingml", ignoreCase = true)
                        if (isDocx) {
                            DocxXmlParser.extractMarkdownFromStream(stream).getOrDefault("")
                        } else {
                            val bytes = TxtBookReaderSupport.readUpToBytes(stream, 2 * 1024 * 1024)
                            val isMd = record.fileName.endsWith(".md", ignoreCase = true) ||
                                record.mimeType.equals("text/markdown", ignoreCase = true)
                            if (isMd) {
                                val offset = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
                                String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
                            } else {
                                TxtBookReaderSupport.decodeBytesSmart(bytes).first
                            }
                        }
                    }.orEmpty()
                }.getOrDefault("")
            }.orEmpty()
            fromFile.ifBlank { cachedText }
        }
        rawFullText = fullText
        editBody = fullText
        val (parsedItems, parsedAnchors) = withContext(Dispatchers.Default) {
            TextBookLayoutEngine.parseItems(fullText)
        }
        readerItems = parsedItems
        chapterAnchors = parsedAnchors
        // 重进文档自动从同目录 .meta.md 还原已保存的高亮与批注，并同步至离线搜索索引
        savedHighlights = withContext(Dispatchers.IO) {
            runCatching {
                SidecarMetadataWriter.readHighlightsForRecord(
                    context = context,
                    record = record,
                    smartFolders = container.smartFolders,
                    knowledgeDao = container.database.mediaKnowledgeDao(),
                )
            }.getOrDefault(emptyList())
        }
        loading = false

        // 内容加载完成后自动恢复上次阅读位置，避免顶部显示错误百分比（同步兼容翻页与滚动模式）
        val targetIndex = TextBookLayoutEngine.itemIndexForPercent(record.readProgressPercent, parsedItems.size)
        restoredAnchorIndex = targetIndex
        val totalPages = ((parsedItems.size + 7) / 8).coerceAtLeast(1)
        currentPageIdx = (targetIndex / 8).coerceIn(0, totalPages - 1)
        if (!pagedMode && targetIndex > 0) {
            listState.scrollToItem(targetIndex)
        }
        initialRestored = true
    }

    val progressState by remember(readerItems.size, chapterAnchors, pagedMode, currentPageIdx) {
        derivedStateOf {
            val activeIdx = if (pagedMode) {
                (currentPageIdx * 8).coerceIn(0, (readerItems.size - 1).coerceAtLeast(0))
            } else {
                listState.firstVisibleItemIndex
            }
            TextBookLayoutEngine.computeProgress(
                firstVisibleIndex = activeIdx,
                totalItems = readerItems.size,
                anchors = chapterAnchors,
            )
        }
    }

    // 仅当用户主动滚动/翻页且离开初始位置后，以 500ms 防抖写库，防布局未稳误覆盖
    LaunchedEffect(initialRestored, readerItems.size, pagedMode) {
        if (!initialRestored || readerItems.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            if (pagedMode) {
                true to (currentPageIdx * 8).coerceIn(0, (readerItems.size - 1).coerceAtLeast(0))
            } else {
                listState.isScrollInProgress to listState.firstVisibleItemIndex
            }
        }
            .distinctUntilChanged()
            .collectLatest { (scrolling, idx) ->
                if (!pagedMode && scrolling && kotlin.math.abs(idx - restoredAnchorIndex) >= 1) {
                    userScrolled = true
                }
                if (userScrolled) {
                    delay(500L)
                    val pct = TextBookLayoutEngine.computeProgress(idx, readerItems.size, chapterAnchors).percent
                    withContext(Dispatchers.IO) {
                        runCatching {
                            container.database.downloadDao().updateReadProgress(
                                record.id,
                                pct,
                                System.currentTimeMillis(),
                            )
                        }
                    }
                }
            }
    }

    fun persistProgressAndClose() {
        if (initialRestored && userScrolled && readerItems.isNotEmpty()) {
            val pct = progressState.percent
            container.appScope.launch(Dispatchers.IO) {
                runCatching {
                    container.database.downloadDao().updateReadProgress(record.id, pct, System.currentTimeMillis())
                }
            }
        }
        onClose()
    }

    BackHandler(onBack = ::persistProgressAndClose)

    DisposableEffect(record.id) {
        onDispose {
            if (initialRestored && userScrolled && readerItems.isNotEmpty()) {
                val pct = progressState.percent
                container.appScope.launch(Dispatchers.IO) {
                    runCatching {
                        container.database.downloadDao().updateReadProgress(record.id, pct, System.currentTimeMillis())
                    }
                }
            }
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(readerBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
    Column(Modifier.fillMaxSize()) {
        // 主顶栏：返回 + 充裕宽度的标题与进度 + 至多 1 个核心按钮（编辑/保存），彻底告别标题被挤成单字
        val cleanDisplayTitle = record.fileName
            .removeSuffix(".docx").removeSuffix(".DOCX")
            .removeSuffix(".md").removeSuffix(".MD")
            .removeSuffix(".txt").removeSuffix(".TXT")
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.aim_back), onClick = ::persistProgressAndClose)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = cleanDisplayTitle,
                    color = readerInk,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    lineHeight = 20.sp,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!loading && readerItems.isNotEmpty() && !editMode) {
                    val progressLabel = if (progressState.totalChapters > 0) {
                        stringResource(
                            R.string.coreui_book_progress_chapter,
                            progressState.chapterNo,
                            progressState.totalChapters,
                            progressState.percent,
                        )
                    } else {
                        "${progressState.percent}%"
                    }
                    Text(
                        text = progressLabel,
                        color = readerInkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
            if (onSaveNote != null) {
                Spacer(Modifier.width(8.dp))
                PillButton(
                    stringResource(if (editMode) R.string.action_save else R.string.fin_edit),
                    filled = editMode,
                ) {
                    if (editMode) {
                        val cleanTitle = editTitle.trim().ifBlank { cleanDisplayTitle }
                        val updatedBody = editBody
                        onSaveNote(cleanTitle, updatedBody)
                        rawFullText = updatedBody
                        val (reparsed, reanchors) = TextBookLayoutEngine.parseItems(updatedBody)
                        readerItems = reparsed
                        chapterAnchors = reanchors
                        editMode = false
                    } else {
                        editTitle = cleanDisplayTitle
                        editBody = rawFullText
                        showTocSheet = false
                        showStyleSheet = false
                        editMode = true
                    }
                }
            }
        }
        // 次级轻量工具条：收纳「目录」「批注」「排版」「问澄镜」与「外部打开」，不占用标题空间
        if (!editMode) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (chapterAnchors.size > 1) {
                    PillButton(stringResource(R.string.coreui_book_toc_btn, chapterAnchors.size), filled = showTocSheet) {
                        showTocSheet = true
                    }
                }
                if (savedHighlights.isNotEmpty()) {
                    PillButton(
                        stringResource(R.string.v13_reader_highlights_btn, savedHighlights.size),
                        filled = showHighlightsSheet,
                    ) {
                        showHighlightsSheet = true
                    }
                }
                PillButton(stringResource(R.string.v13_reader_style_btn), filled = showStyleSheet) {
                    showStyleSheet = true
                }
                if (onAskAi != null && rawFullText.isNotBlank()) {
                    PillButton(stringResource(R.string.v13_action_ask_siftkeep)) {
                        onAskAi(rawFullText)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (onOpenExternal != null) {
                    CircleIconButton(R.drawable.ic_share, stringResource(R.string.aim_open_external_cd), size = 32.dp, iconSize = 16.dp, onClick = onOpenExternal)
                }
            }
        }

        if (editMode) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                com.bx.xiutanmu.ui.common.XiuTextField(
                    value = editTitle,
                    onValueChange = { editTitle = it },
                    label = stringResource(R.string.fin_lib_note_title_hint),
                )
                androidx.compose.material3.OutlinedTextField(
                    value = editBody,
                    onValueChange = { editBody = it },
                    singleLine = false,
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = readerInk,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * lineSpacingMul).sp,
                    ),
                    shape = RoundedCornerShape(14.dp),
                    colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = readerInk,
                        unfocusedBorderColor = p.hairline,
                        focusedContainerColor = readerHighlightBg,
                        unfocusedContainerColor = readerHighlightBg,
                    ),
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
        } else {

        val pageSize = 8
        val totalPages = ((readerItems.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        val safePageIdx = currentPageIdx.coerceIn(0, totalPages - 1)
        val visibleRange = if (pagedMode) {
            val start = safePageIdx * pageSize
            val end = (start + pageSize).coerceAtMost(readerItems.size)
            start until end
        } else {
            readerItems.indices
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                loading -> CircularProgressIndicator(color = readerInk, strokeWidth = 2.dp)
                readerItems.isEmpty() -> Text(
                    text = stringResource(R.string.fin_lib_empty_body),
                    color = readerInkMuted,
                    fontSize = 14.sp,
                )
                else -> SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val slice = visibleRange.map { i -> i to readerItems[i] }
                        items(slice.size, key = { pos -> slice[pos].first }) { pos ->
                            val (idx, item) = slice[pos]
                            val isSelected = selectedParaIndex == idx
                            val lineHeightSp = (fontSizeSp * lineSpacingMul).sp
                            when (item) {
                                is ReaderItem.H1 -> {
                                    val styled = buildInlineCodeAnnotatedString(item.text, readerHighlightBg, readerInk)
                                    androidx.compose.foundation.text.ClickableText(
                                        text = styled,
                                        style = androidx.compose.ui.text.TextStyle(
                                            color = readerInk,
                                            fontSize = (fontSizeSp + 4f).sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = ((fontSizeSp + 4f) * 1.4f).sp,
                                        ),
                                        modifier = Modifier.padding(bottom = 4.dp),
                                        onClick = { offset ->
                                            val ts = styled.getStringAnnotations("ts", offset, offset).firstOrNull()?.item?.toIntOrNull()
                                            if (ts != null) onTimestampClick?.invoke(ts, idx)
                                        },
                                    )
                                }
                                is ReaderItem.H2 -> {
                                    val styled = buildInlineCodeAnnotatedString(item.text, readerHighlightBg, readerInk)
                                    androidx.compose.foundation.text.ClickableText(
                                        text = styled,
                                        style = androidx.compose.ui.text.TextStyle(
                                            color = readerInk,
                                            fontSize = (fontSizeSp + 1.5f).sp,
                                            fontWeight = FontWeight.SemiBold,
                                            lineHeight = ((fontSizeSp + 1.5f) * 1.45f).sp,
                                        ),
                                        modifier = Modifier.padding(top = if (idx == 0) 0.dp else 10.dp, bottom = 2.dp),
                                        onClick = { offset ->
                                            val ts = styled.getStringAnnotations("ts", offset, offset).firstOrNull()?.item?.toIntOrNull()
                                            if (ts != null) {
                                                onTimestampClick?.invoke(ts, idx)
                                            }
                                        },
                                    )
                                }
                                is ReaderItem.MetaLink -> Text(
                                    text = "原文链接：${item.hostLabel}",
                                    color = readerInkMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                is ReaderItem.Quote -> {
                                    val styled = buildInlineCodeAnnotatedString(item.text, readerHighlightBg, readerInk)
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(readerHighlightBg)
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        Box(
                                            Modifier
                                                .width(3.dp)
                                                .height(18.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(readerInkMuted.copy(alpha = 0.65f)),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            text = styled,
                                            color = readerInkMuted,
                                            fontSize = (fontSizeSp - 1f).coerceAtLeast(12.5f).sp,
                                            lineHeight = ((fontSizeSp - 1f).coerceAtLeast(12.5f) * 1.5f).sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                is ReaderItem.Paragraph -> {
                                    val styled = buildInlineCodeAnnotatedString(item.text, readerHighlightBg, readerInk)
                                    val existingHighlight = highlightByItemIndex[idx]
                                    val toneColors = existingHighlight?.let {
                                        resolveHighlightPalette(it.tone, paperTheme, isDarkPaper)
                                    }
                                    val paraBg = when {
                                        toneColors != null -> toneColors.first
                                        isSelected -> readerHighlightBg
                                        else -> androidx.compose.ui.graphics.Color.Transparent
                                    }
                                    val padded = isSelected || toneColors != null
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(paraBg)
                                            .then(
                                                if (isSelected && toneColors != null) {
                                                    Modifier.border(1.dp, toneColors.second.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                                                } else {
                                                    Modifier
                                                },
                                            )
                                            .padding(horizontal = if (padded) 8.dp else 0.dp, vertical = if (padded) 6.dp else 0.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.Top) {
                                            if (toneColors != null) {
                                                Box(
                                                    Modifier
                                                        .padding(top = 4.dp)
                                                        .width(3.dp)
                                                        .height(18.dp)
                                                        .clip(RoundedCornerShape(2.dp))
                                                        .background(toneColors.second),
                                                )
                                                Spacer(Modifier.width(8.dp))
                                            }
                                            androidx.compose.foundation.text.ClickableText(
                                                text = styled,
                                                style = androidx.compose.ui.text.TextStyle(
                                                    color = readerInk,
                                                    fontSize = fontSizeSp.sp,
                                                    lineHeight = lineHeightSp,
                                                ),
                                                modifier = Modifier.weight(1f),
                                                onClick = { offset ->
                                                    val ts = styled.getStringAnnotations("ts", offset, offset).firstOrNull()?.item?.toIntOrNull()
                                                    if (ts != null) {
                                                        onTimestampClick?.invoke(ts, idx)
                                                    } else {
                                                        selectedParaIndex = if (isSelected) null else idx
                                                    }
                                                },
                                            )
                                        }
                                        if (existingHighlight != null && existingHighlight.note.isNotBlank()) {
                                            Spacer(Modifier.height(5.dp))
                                            Text(
                                                text = stringResource(R.string.v13_reader_note_prefix, existingHighlight.note),
                                                color = readerInkMuted,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 11.dp)
                                                    .clickable {
                                                        selectedParaIndex = idx
                                                        highlightToneInput = existingHighlight.tone
                                                        highlightNoteInput = existingHighlight.note
                                                        showHighlightDialog = true
                                                    },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!pagedMode && relatedItems.isNotEmpty() && onOpenRelated != null) {
                            item(key = "related_section_header") {
                                Column(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 4.dp)) {
                                    Box(Modifier.fillMaxWidth().height(1.dp).background(p.hairline))
                                    Spacer(Modifier.height(14.dp))
                                    Text(
                                        text = stringResource(R.string.v12_related_title),
                                        color = p.inkSecondary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            items(relatedItems.size, key = { i -> "related_${relatedItems[i].record.id}" }) { i ->
                                val rel = relatedItems[i]
                                val reasonText = when (rel.reasonKind) {
                                    com.bx.xiutanmu.core.storage.RelatedReasonKind.TAG ->
                                        stringResource(R.string.v12_related_reason_tag, rel.reasonDetail)
                                    com.bx.xiutanmu.core.storage.RelatedReasonKind.DOMAIN ->
                                        stringResource(R.string.v12_related_reason_domain, rel.reasonDetail)
                                    com.bx.xiutanmu.core.storage.RelatedReasonKind.CONTENT ->
                                        stringResource(R.string.v12_related_reason_content)
                                }
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(p.surfaceMuted)
                                        .clickable { onOpenRelated(rel.record) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = rel.record.fileName.substringBeforeLast('.', rel.record.fileName),
                                            color = p.ink,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = reasonText,
                                            color = p.inkMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text("›", color = p.inkMuted, fontSize = 16.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 底部阅读工具栏：翻页控制 + 选中段轻高亮色点条 + 单按钮复制 + 批注入口
        if (!loading && readerItems.isNotEmpty()) {
            val selIdx = selectedParaIndex
            val selParaNo = selIdx?.let { paragraphNoByItemIndex[it] }
            val selExistingHighlight = selIdx?.let { highlightByItemIndex[it] }
            val copiedToast = stringResource(R.string.v13_reader_copied)
            val savedToast = stringResource(R.string.v13_reader_note_saved)
            val removedToast = stringResource(R.string.v13_reader_highlight_removed)
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
                if (selIdx != null && selParaNo != null) {
                    val quoteText = (readerItems.getOrNull(selIdx) as? ReaderItem.Paragraph)?.text.orEmpty()
                    val chapterName = remember(selIdx, readerItems, chapterAnchors) {
                        TextBookLayoutEngine.resolveSectionTitle(readerItems, chapterAnchors, selIdx)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(readerHighlightBg)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.v13_reader_quick_highlight),
                            color = readerInkMuted,
                            fontSize = 11.5.sp,
                        )
                        HighlightTone.entries.forEach { tone ->
                            val (swatchBg, swatchBorder) = resolveHighlightPalette(tone, paperTheme, isDarkPaper)
                            val active = selExistingHighlight?.tone == tone
                            val toneLabel = stringResource(
                                when (tone) {
                                    HighlightTone.AMBER -> R.string.v13_reader_tone_amber
                                    HighlightTone.SAGE -> R.string.v13_reader_tone_sage
                                    HighlightTone.SLATE -> R.string.v13_reader_tone_slate
                                },
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(swatchBg)
                                    .border(
                                        width = if (active) 1.5.dp else 0.75.dp,
                                        color = if (active) swatchBorder else swatchBorder.copy(alpha = 0.45f),
                                        shape = RoundedCornerShape(999.dp),
                                    )
                                    .clickable {
                                        val entry = HighlightEntry(
                                            quote = quoteText,
                                            chapterTitle = chapterName,
                                            paragraphNo = selParaNo,
                                            note = selExistingHighlight?.note.orEmpty(),
                                            tone = tone,
                                        )
                                        scope.launch(Dispatchers.IO) {
                                            val (_, latest) = SidecarMetadataWriter.upsertHighlightForRecord(
                                                context = context,
                                                record = record,
                                                entry = entry,
                                                smartFolders = container.smartFolders,
                                                knowledgeDao = container.database.mediaKnowledgeDao(),
                                            )
                                            withContext(Dispatchers.Main) {
                                                savedHighlights = latest
                                                readerToastMessage = savedToast
                                            }
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(swatchBorder),
                                )
                                Text(
                                    text = toneLabel,
                                    color = readerInk,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (selExistingHighlight != null) {
                            Text(
                                text = stringResource(R.string.v13_reader_highlight_remove),
                                color = readerInkMuted,
                                fontSize = 11.5.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        scope.launch(Dispatchers.IO) {
                                            val (_, latest) = SidecarMetadataWriter.removeHighlightForRecord(
                                                context = context,
                                                record = record,
                                                paragraphNo = selParaNo,
                                                quote = quoteText,
                                                smartFolders = container.smartFolders,
                                                knowledgeDao = container.database.mediaKnowledgeDao(),
                                            )
                                            withContext(Dispatchers.Main) {
                                                savedHighlights = latest
                                                selectedParaIndex = null
                                                readerToastMessage = removedToast
                                            }
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                if (pagedMode) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        PillButton(stringResource(R.string.v13_reader_prev_page), enabled = safePageIdx > 0) {
                            currentPageIdx = (safePageIdx - 1).coerceAtLeast(0)
                            userScrolled = true
                        }
                        Text(
                            "${safePageIdx + 1} / $totalPages",
                            color = readerInkMuted,
                            fontSize = 12.sp,
                        )
                        PillButton(stringResource(R.string.v13_reader_next_page), enabled = safePageIdx < totalPages - 1) {
                            currentPageIdx = (safePageIdx + 1).coerceAtMost(totalPages - 1)
                            userScrolled = true
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val copyLabel = if (selParaNo != null) {
                        stringResource(R.string.v13_reader_copy_para, selParaNo)
                    } else {
                        stringResource(R.string.v13_reader_copy_all)
                    }
                    PillButton(copyLabel, modifier = Modifier.weight(1f)) {
                        val copyText = if (selIdx != null && selIdx in readerItems.indices) {
                            when (val it = readerItems[selIdx]) {
                                is ReaderItem.Paragraph -> it.text
                                is ReaderItem.Quote -> it.text
                                is ReaderItem.H1 -> it.text
                                is ReaderItem.H2 -> it.text
                                is ReaderItem.MetaLink -> it.hostLabel
                            }
                        } else {
                            readerItems.joinToString("\n\n") {
                                when (it) {
                                    is ReaderItem.H1 -> it.text
                                    is ReaderItem.H2 -> it.text
                                    is ReaderItem.Quote -> it.text
                                    is ReaderItem.Paragraph -> it.text
                                    is ReaderItem.MetaLink -> it.hostLabel
                                }
                            }
                        }
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(copyText))
                        readerToastMessage = copiedToast
                    }
                    if (selIdx != null && selParaNo != null) {
                        val noteBtnLabel = if (selExistingHighlight != null) {
                            stringResource(R.string.v13_reader_highlight_edit_btn)
                        } else {
                            stringResource(R.string.v13_reader_note_btn)
                        }
                        PillButton(noteBtnLabel, filled = true, modifier = Modifier.weight(1f)) {
                            highlightToneInput = selExistingHighlight?.tone ?: HighlightTone.AMBER
                            highlightNoteInput = selExistingHighlight?.note.orEmpty()
                            showHighlightDialog = true
                        }
                    }
                }
            }
        }
        }
    }

    // 应用内底部轻提示胶囊：图标与文本明确保持 10dp 水平间距与充裕内边距，避免 ROM 原生 Toast 头像遮挡文字
    androidx.compose.animation.AnimatedVisibility(
        visible = readerToastMessage != null,
        enter = androidx.compose.animation.fadeIn(),
        exit = androidx.compose.animation.fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(start = 20.dp, end = 20.dp, bottom = 78.dp),
    ) {
        val msg = readerToastMessage.orEmpty()
        val toastBg = if (isDarkPaper) androidx.compose.ui.graphics.Color(0xFF253041) else androidx.compose.ui.graphics.Color(0xFF1F242D)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(toastBg)
                .border(0.5.dp, androidx.compose.ui.graphics.Color(0x33FFFFFF), RoundedCornerShape(999.dp))
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_sparkles),
                contentDescription = null,
                tint = androidx.compose.ui.graphics.Color(0xFFE2E8F0),
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = msg,
                color = androidx.compose.ui.graphics.Color(0xFFF8FAFC),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    }

    if (showStyleSheet) {
        XiuBottomSheet(
            onDismiss = { showStyleSheet = false },
            title = stringResource(R.string.v13_reader_style_btn),
        ) {
            Text(stringResource(R.string.v13_reader_font_size), color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(14f to "14", 16f to "16", 18f to "18", 20f to "20").forEach { (sz, label) ->
                    PillButton(label, filled = fontSizeSp == sz, modifier = Modifier.weight(1f)) {
                        fontSizeSp = sz
                        readerPrefs.edit().putFloat("font_size_sp", sz).apply()
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.v13_reader_line_height), color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1.45f to "1.45×", 1.65f to "1.65×", 1.85f to "1.85×").forEach { (lh, label) ->
                    PillButton(label, filled = lineSpacingMul == lh, modifier = Modifier.weight(1f)) {
                        lineSpacingMul = lh
                        readerPrefs.edit().putFloat("line_spacing_mul", lh).apply()
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.v13_reader_paper_theme), color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.v13_reader_paper_white), filled = paperTheme == "WHITE", modifier = Modifier.weight(1f)) {
                    paperTheme = "WHITE"
                    readerPrefs.edit().putString("paper_theme", "WHITE").apply()
                }
                PillButton(stringResource(R.string.v13_reader_paper_warm), filled = paperTheme == "WARM", modifier = Modifier.weight(1f)) {
                    paperTheme = "WARM"
                    readerPrefs.edit().putString("paper_theme", "WARM").apply()
                }
                PillButton(stringResource(R.string.v13_reader_paper_dark), filled = paperTheme == "DARK", modifier = Modifier.weight(1f)) {
                    paperTheme = "DARK"
                    readerPrefs.edit().putString("paper_theme", "DARK").apply()
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.v13_reader_mode_scroll), filled = !pagedMode, modifier = Modifier.weight(1f)) {
                    pagedMode = false
                    readerPrefs.edit().putBoolean("paged_mode", false).apply()
                }
                PillButton(stringResource(R.string.v13_reader_mode_paged), filled = pagedMode, modifier = Modifier.weight(1f)) {
                    pagedMode = true
                    readerPrefs.edit().putBoolean("paged_mode", true).apply()
                }
            }
            Spacer(Modifier.height(10.dp))
            com.bx.xiutanmu.ui.common.SheetAction(stringResource(R.string.action_close), secondary = true) { showStyleSheet = false }
        }
    }

    if (showHighlightDialog) {
        val selIdx = selectedParaIndex
        val quoteText = selIdx?.let { readerItems.getOrNull(it) as? ReaderItem.Paragraph }?.text.orEmpty()
        val paraNo = selIdx?.let { paragraphNoByItemIndex[it] } ?: 1
        val existingEntry = selIdx?.let { highlightByItemIndex[it] }
        val chapterName = remember(selIdx, readerItems, chapterAnchors) {
            if (selIdx == null) "" else TextBookLayoutEngine.resolveSectionTitle(readerItems, chapterAnchors, selIdx)
        }
        val savedToast = stringResource(R.string.v13_reader_note_saved)
        val removedToast = stringResource(R.string.v13_reader_highlight_removed)
        com.bx.xiutanmu.ui.common.XiuDialog(
            onDismiss = { showHighlightDialog = false },
            title = stringResource(R.string.v13_reader_note_dialog_title),
        ) {
            Text(
                quoteText.take(140),
                color = p.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HighlightTone.entries.forEach { tone ->
                    val (swatchBg, swatchBorder) = resolveHighlightPalette(tone, paperTheme, isDarkPaper)
                    val active = highlightToneInput == tone
                    val toneLabel = stringResource(
                        when (tone) {
                            HighlightTone.AMBER -> R.string.v13_reader_tone_amber
                            HighlightTone.SAGE -> R.string.v13_reader_tone_sage
                            HighlightTone.SLATE -> R.string.v13_reader_tone_slate
                        },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(swatchBg)
                            .border(
                                width = if (active) 1.5.dp else 0.75.dp,
                                color = if (active) swatchBorder else p.hairline,
                                shape = RoundedCornerShape(10.dp),
                            )
                            .clickable { highlightToneInput = tone }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(swatchBorder))
                        Text(
                            text = toneLabel,
                            color = readerInk,
                            fontSize = 12.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.OutlinedTextField(
                value = highlightNoteInput,
                onValueChange = { highlightNoteInput = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.v13_reader_note_hint),
                        color = p.inkMuted,
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                    )
                },
                singleLine = false,
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(12.dp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.ink,
                    unfocusedBorderColor = p.hairline,
                    focusedTextColor = p.ink,
                    unfocusedTextColor = p.ink,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (existingEntry != null) {
                    PillButton(stringResource(R.string.v13_reader_highlight_remove), textOnly = true) {
                        showHighlightDialog = false
                        selectedParaIndex = null
                        scope.launch(Dispatchers.IO) {
                            val (_, latest) = SidecarMetadataWriter.removeHighlightForRecord(
                                context = context,
                                record = record,
                                paragraphNo = paraNo,
                                quote = quoteText,
                                smartFolders = container.smartFolders,
                                knowledgeDao = container.database.mediaKnowledgeDao(),
                            )
                            withContext(Dispatchers.Main) {
                                savedHighlights = latest
                                readerToastMessage = removedToast
                            }
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) { showHighlightDialog = false }
                PillButton(stringResource(R.string.action_save), filled = true) {
                    val noteText = highlightNoteInput.trim()
                    val chosenTone = highlightToneInput
                    showHighlightDialog = false
                    selectedParaIndex = null
                    scope.launch(Dispatchers.IO) {
                        val (_, latest) = SidecarMetadataWriter.upsertHighlightForRecord(
                            context = context,
                            record = record,
                            entry = HighlightEntry(
                                quote = quoteText,
                                chapterTitle = chapterName,
                                paragraphNo = paraNo,
                                note = noteText,
                                tone = chosenTone,
                            ),
                            smartFolders = container.smartFolders,
                            knowledgeDao = container.database.mediaKnowledgeDao(),
                        )
                        withContext(Dispatchers.Main) {
                            savedHighlights = latest
                            readerToastMessage = savedToast
                        }
                    }
                }
            }
        }
    }

    if (showHighlightsSheet && savedHighlights.isNotEmpty()) {
        XiuBottomSheet(
            onDismiss = { showHighlightsSheet = false },
            title = stringResource(R.string.v13_reader_highlights_sheet_title, savedHighlights.size),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                savedHighlights.forEach { entry ->
                    val (cardBg, barColor) = resolveHighlightPalette(entry.tone, paperTheme, isDarkPaper)
                    val targetIdx = if (entry.paragraphNo > 0) {
                        itemIndexByParagraphNo[entry.paragraphNo]
                    } else {
                        val normQ = entry.quote.replace(Regex("""\s+"""), "").trim()
                        readerItems.indexOfFirst {
                            it is ReaderItem.Paragraph && it.text.replace(Regex("""\s+"""), "").contains(normQ.take(24))
                        }.takeIf { it >= 0 }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(cardBg)
                            .clickable {
                                showHighlightsSheet = false
                                if (targetIdx != null) {
                                    selectedParaIndex = targetIdx
                                    userScrolled = true
                                    if (pagedMode) {
                                        val totalPages = ((readerItems.size + 7) / 8).coerceAtLeast(1)
                                        currentPageIdx = (targetIdx / 8).coerceIn(0, totalPages - 1)
                                    } else {
                                        scope.launch { listState.animateScrollToItem(targetIdx) }
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(
                            Modifier
                                .padding(top = 3.dp)
                                .width(3.dp)
                                .height(20.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(barColor),
                        )
                        Spacer(Modifier.width(9.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            val fallbackChapter = targetIdx?.let {
                                TextBookLayoutEngine.resolveSectionTitle(readerItems, chapterAnchors, it)
                            }.orEmpty()
                            val chapterLabel = entry.chapterTitle.trim().ifBlank { fallbackChapter }
                            val paraLabel = if (entry.paragraphNo > 0) {
                                stringResource(R.string.v13_reader_para_label, entry.paragraphNo)
                            } else {
                                ""
                            }
                            val loc = listOf(chapterLabel, paraLabel).filter { it.isNotEmpty() }.joinToString(" · ")
                            if (loc.isNotBlank()) {
                                Text(loc, color = readerInkMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                text = entry.quote,
                                color = readerInk,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (entry.note.isNotBlank()) {
                                Text(
                                    text = stringResource(R.string.v13_reader_note_prefix, entry.note),
                                    color = readerInkMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            com.bx.xiutanmu.ui.common.SheetAction(stringResource(R.string.action_close), secondary = true) {
                showHighlightsSheet = false
            }
        }
    }

    if (showTocSheet && chapterAnchors.isNotEmpty()) {
        XiuBottomSheet(
            onDismiss = { showTocSheet = false },
            title = stringResource(R.string.coreui_book_toc_btn, chapterAnchors.size),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                chapterAnchors.forEach { anchor ->
                    val isCurrent = anchor.chapterNo == progressState.chapterNo
                    Text(
                        text = "${anchor.chapterNo}. ${anchor.title}",
                        color = if (isCurrent) p.ink else p.inkSecondary,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isCurrent) p.surfaceMuted else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable {
                                showTocSheet = false
                                userScrolled = true
                                scope.launch {
                                    listState.scrollToItem(anchor.itemIndex)
                                    val pct = TextBookLayoutEngine.computeProgress(
                                        anchor.itemIndex,
                                        readerItems.size,
                                        chapterAnchors,
                                    ).percent
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            container.database.downloadDao().updateReadProgress(
                                                record.id,
                                                pct,
                                                System.currentTimeMillis(),
                                            )
                                        }
                                    }
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                    )
                }
            }
        }
    }
}

/** 解析沉浸阅读器 3 种柔和纸白/暗房高亮配色（返回：柔和底色 to 左侧竖条色） */
internal fun resolveHighlightPalette(
    tone: HighlightTone,
    paperTheme: String,
    isDarkPaper: Boolean,
): Pair<androidx.compose.ui.graphics.Color, androidx.compose.ui.graphics.Color> = when {
    isDarkPaper -> when (tone) {
        HighlightTone.AMBER -> androidx.compose.ui.graphics.Color(0xFF332919) to androidx.compose.ui.graphics.Color(0xFFC29543)
        HighlightTone.SAGE -> androidx.compose.ui.graphics.Color(0xFF1E2E26) to androidx.compose.ui.graphics.Color(0xFF6B9B7B)
        HighlightTone.SLATE -> androidx.compose.ui.graphics.Color(0xFF1E2B3B) to androidx.compose.ui.graphics.Color(0xFF6F95BD)
    }
    paperTheme == "WARM" -> when (tone) {
        HighlightTone.AMBER -> androidx.compose.ui.graphics.Color(0xFFF1E3BC) to androidx.compose.ui.graphics.Color(0xFFC5963D)
        HighlightTone.SAGE -> androidx.compose.ui.graphics.Color(0xFFDFE9D8) to androidx.compose.ui.graphics.Color(0xFF678E6F)
        HighlightTone.SLATE -> androidx.compose.ui.graphics.Color(0xFFDEE8EE) to androidx.compose.ui.graphics.Color(0xFF6585A6)
    }
    else -> when (tone) {
        HighlightTone.AMBER -> androidx.compose.ui.graphics.Color(0xFFFFF4D6) to androidx.compose.ui.graphics.Color(0xFFD0A042)
        HighlightTone.SAGE -> androidx.compose.ui.graphics.Color(0xFFE7F3EA) to androidx.compose.ui.graphics.Color(0xFF6B9A77)
        HighlightTone.SLATE -> androidx.compose.ui.graphics.Color(0xFFE8F0F8) to androidx.compose.ui.graphics.Color(0xFF6A8BB0)
    }
}

/** 解析 `MM:SS` 或 `HH:MM:SS` 时间戳为秒数，非时间戳返回 null */
internal fun parseTimestampSeconds(token: String): Int? {
    val clean = token.trim()
    val parts = clean.split(':')
    if (parts.size == 2) {
        val m = parts[0].toIntOrNull() ?: return null
        val s = parts[1].toIntOrNull() ?: return null
        if (m >= 0 && s in 0..59) return m * 60 + s
    } else if (parts.size == 3) {
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = parts[2].toIntOrNull() ?: return null
        if (h >= 0 && m in 0..59 && s in 0..59) return h * 3600 + m * 60 + s
    }
    return null
}

/** 为步骤卡/笔记查找本地库内关联的源音视频（无关联返回 null） */
internal fun findLinkedMediaForNote(
    note: DownloadEntity,
    allRecords: List<DownloadEntity>,
): DownloadEntity? {
    val baseTitle = note.fileName
        .substringBeforeLast('.', note.fileName)
        .substringBefore(" · ")
        .trim()
        .lowercase(java.util.Locale.US)
    if (baseTitle.isBlank()) return null
    return allRecords.firstOrNull { cand ->
        cand.id != note.id &&
            cand.deletedAtMs == 0L &&
            (cand.kind == "VIDEO" || cand.kind == "AUDIO" || cand.mimeType.startsWith("video/") || cand.mimeType.startsWith("audio/")) &&
            cand.fileName.substringBeforeLast('.', cand.fileName).trim().lowercase(java.util.Locale.US) == baseTitle
    }
}

/**
 * 将 Markdown 行内反引号（如 ``步骤 1 · `00:21` ``）与行内加粗（`**加粗**`）渲染为干净的富文本样式：
 * - 反引号片段渲染为等宽微底胶囊（若是时间戳则附带 `"ts"` 点击注解），不露出反引号；
 * - 双星号片段渲染为 `FontWeight.Bold`，不露出 `**`。
 */
internal fun buildInlineCodeAnnotatedString(
    raw: String,
    codeBg: androidx.compose.ui.graphics.Color,
    codeColor: androidx.compose.ui.graphics.Color,
): androidx.compose.ui.text.AnnotatedString {
    if (!raw.contains('`') && !raw.contains("**")) return androidx.compose.ui.text.AnnotatedString(raw)
    val regex = Regex("""`([^`\n]+)`|\*\*([^*\n]+)\*\*""")
    val builder = androidx.compose.ui.text.AnnotatedString.Builder()
    var last = 0
    for (m in regex.findAll(raw)) {
        if (m.range.first > last) {
            builder.append(raw.substring(last, m.range.first))
        }
        val codeInner = m.groups[1]?.value?.trim()
        val boldInner = m.groups[2]?.value
        if (codeInner != null) {
            val tsSec = parseTimestampSeconds(codeInner)
            val start = builder.length
            if (tsSec != null) builder.pushStringAnnotation("ts", tsSec.toString())
            builder.append(" $codeInner ")
            builder.addStyle(
                androidx.compose.ui.text.SpanStyle(
                    background = codeBg,
                    color = codeColor,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    fontSize = 12.5.sp,
                ),
                start = start,
                end = builder.length,
            )
            if (tsSec != null) builder.pop()
        } else if (boldInner != null) {
            val start = builder.length
            builder.append(boldInner)
            builder.addStyle(
                androidx.compose.ui.text.SpanStyle(
                    fontWeight = FontWeight.Bold,
                ),
                start = start,
                end = builder.length,
            )
        }
        last = m.range.last + 1
    }
    if (last < raw.length) {
        builder.append(raw.substring(last))
    }
    return builder.toAnnotatedString()
}
