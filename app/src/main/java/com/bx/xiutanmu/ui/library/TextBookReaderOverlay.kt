package com.bx.xiutanmu.ui.library

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import com.bx.xiutanmu.core.storage.MarkdownAutoFormatter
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

        fun flushPara() {
            if (paraBuf.isEmpty()) return
            val text = paraBuf.joinToString("\n").trim()
            paraBuf.clear()
            if (text.isNotEmpty()) {
                items += ReaderItem.Paragraph(text)
            }
        }

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                flushPara()
                continue
            }
            when {
                line.startsWith("# ") -> {
                    flushPara()
                    items += ReaderItem.H1(line.removePrefix("# ").trim())
                }
                line.startsWith("## ") -> {
                    flushPara()
                    val title = line.removePrefix("## ").replace(Regex("""^#{1,6}\s*"""), "").trim()
                    if (title.isNotEmpty() && title != "目录" && !title.equals("Table of Contents", ignoreCase = true)) {
                        val no = anchors.size + 1
                        anchors += ReaderChapterAnchor(no, title, items.size)
                        items += ReaderItem.H2(title, no)
                    }
                }
                line.startsWith("- 原文链接：") || line.startsWith("> 原文链接：") -> {
                    flushPara()
                    val url = line.substringAfter("：").trim()
                    val host = BrowserSaveBridge.extractNormalizedHost(url) ?: url
                    items += ReaderItem.MetaLink(host, url)
                }
                !hasMdChapters && line.length <= 64 && TXT_CHAPTER_REGEX.matches(line) -> {
                    flushPara()
                    val no = anchors.size + 1
                    anchors += ReaderChapterAnchor(no, line, items.size)
                    items += ReaderItem.H2(line, no)
                }
                else -> {
                    if (paraBuf.isNotEmpty() && paraBuf.sumOf { it.length } > 280) {
                        flushPara()
                    }
                    paraBuf += line
                }
            }
        }
        flushPara()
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
    onOpenExternal: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val p = Xiu.palette
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var loading by remember(record.id) { mutableStateOf(true) }
    var readerItems by remember(record.id) { mutableStateOf<List<ReaderItem>>(emptyList()) }
    var chapterAnchors by remember(record.id) { mutableStateOf<List<ReaderChapterAnchor>>(emptyList()) }
    var showTocSheet by remember(record.id) { mutableStateOf(false) }
    var initialRestored by remember(record.id) { mutableStateOf(false) }
    var restoredAnchorIndex by remember(record.id) { mutableStateOf(0) }
    var userScrolled by remember(record.id) { mutableStateOf(false) }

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
                        val bytes = TxtBookReaderSupport.readUpToBytes(stream, 2 * 1024 * 1024)
                        val isMd = record.fileName.endsWith(".md", ignoreCase = true) ||
                            record.mimeType.equals("text/markdown", ignoreCase = true)
                        if (isMd) {
                            val offset = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
                            String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
                        } else {
                            TxtBookReaderSupport.decodeBytesSmart(bytes).first
                        }
                    }.orEmpty()
                }.getOrDefault("")
            }.orEmpty()
            fromFile.ifBlank { cachedText }
        }
        val (parsedItems, parsedAnchors) = withContext(Dispatchers.Default) {
            TextBookLayoutEngine.parseItems(fullText)
        }
        readerItems = parsedItems
        chapterAnchors = parsedAnchors
        loading = false

        // 内容加载完成后自动恢复上次阅读位置，避免顶部显示错误百分比
        val targetIndex = TextBookLayoutEngine.itemIndexForPercent(record.readProgressPercent, parsedItems.size)
        restoredAnchorIndex = targetIndex
        if (targetIndex > 0) {
            listState.scrollToItem(targetIndex)
        }
        initialRestored = true
    }

    val progressState by remember(readerItems.size, chapterAnchors) {
        derivedStateOf {
            TextBookLayoutEngine.computeProgress(
                firstVisibleIndex = listState.firstVisibleItemIndex,
                totalItems = readerItems.size,
                anchors = chapterAnchors,
            )
        }
    }

    // 仅当用户主动滚动且离开初始位置达到阈值后，以 500ms 防抖写库，防布局未稳误覆盖
    LaunchedEffect(initialRestored, readerItems.size) {
        if (!initialRestored || readerItems.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collectLatest { (scrolling, idx) ->
                if (scrolling && kotlin.math.abs(idx - restoredAnchorIndex) >= 1) {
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

    Column(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 顶部阅读栏（返回 + 书名 + 目录 + 用其他应用打开）
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.aim_back), onClick = ::persistProgressAndClose)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = record.fileName.removeSuffix(".md").removeSuffix(".MD").removeSuffix(".txt").removeSuffix(".TXT"),
                    color = p.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!loading && readerItems.isNotEmpty()) {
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
                        color = p.inkSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            }
            if (chapterAnchors.size > 1) {
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.coreui_book_toc_btn, chapterAnchors.size), filled = showTocSheet) {
                    showTocSheet = true
                }
            }
            if (onOpenExternal != null) {
                Spacer(Modifier.width(6.dp))
                CircleIconButton(R.drawable.ic_share, stringResource(R.string.aim_open_external_cd), onClick = onOpenExternal)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                loading -> CircularProgressIndicator(color = p.ink, strokeWidth = 2.dp)
                readerItems.isEmpty() -> Text(
                    text = stringResource(R.string.fin_lib_empty_body),
                    color = p.inkSecondary,
                    fontSize = 14.sp,
                )
                else -> SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(readerItems, key = { idx, _ -> idx }) { idx, item ->
                            when (item) {
                                is ReaderItem.H1 -> Text(
                                    text = item.text,
                                    color = p.ink,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 27.sp,
                                    modifier = Modifier.padding(bottom = 4.dp),
                                )
                                is ReaderItem.H2 -> Text(
                                    text = item.text,
                                    color = p.ink,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 24.sp,
                                    modifier = Modifier.padding(top = if (idx == 0) 0.dp else 10.dp, bottom = 2.dp),
                                )
                                is ReaderItem.MetaLink -> Text(
                                    text = "原文链接：${item.hostLabel}",
                                    color = p.inkMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                is ReaderItem.Paragraph -> Text(
                                    text = item.text,
                                    color = p.ink,
                                    fontSize = 15.sp,
                                    lineHeight = 25.sp,
                                )
                            }
                        }
                        if (relatedItems.isNotEmpty() && onOpenRelated != null) {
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
