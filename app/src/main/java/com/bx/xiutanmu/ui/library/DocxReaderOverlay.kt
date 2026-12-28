package com.bx.xiutanmu.ui.library

import android.app.Activity
import android.net.Uri
import android.view.WindowManager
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Word（.docx）轻量结构化阅读块 */
sealed interface DocxBlock {
    data class Heading(val level: Int, val text: String) : DocxBlock
    data class Paragraph(val text: String) : DocxBlock
    data class Table(val rows: List<List<String>>) : DocxBlock
}

/**
 * 纯标准 ZIP + XML 轻量 Word（`.docx`）结构化解析器（零重型 Office 依赖，纯 Kotlin 可单测）。
 * 解析 `word/document.xml` 中的标题层级、正文段落与表格纯文本。
 */
object DocxXmlParser {

    /** 防 zip bomb：单 document.xml 上限 10 MB，最多扫描 256 个 ZIP 条目 */
    const val MAX_DOCUMENT_XML_BYTES = 10 * 1024 * 1024
    private const val MAX_ZIP_ENTRIES = 256

    fun parseFromStream(input: InputStream): List<DocxBlock> {
        var xml = ""
        runCatching {
            ZipInputStream(input).use { zis ->
                var entries = 0
                while (entries < MAX_ZIP_ENTRIES) {
                    val entry = zis.nextEntry ?: break
                    entries++
                    if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                        val out = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            val toWrite = n.coerceAtMost(MAX_DOCUMENT_XML_BYTES - total)
                            if (toWrite > 0) {
                                out.write(buf, 0, toWrite)
                                total += toWrite
                            }
                            if (total >= MAX_DOCUMENT_XML_BYTES) break
                        }
                        xml = out.toString(Charsets.UTF_8.name())
                        break
                    }
                }
            }
        }
        return parseDocumentXml(xml)
    }

    /** 将 `.docx` 输入流安全提取为干净 Markdown 文本（含标题、段落与表格），损坏文件返回空串不抛崩溃 */
    fun extractMarkdownFromStream(input: InputStream): Result<String> = runCatching {
        val blocks = parseFromStream(input)
        toMarkdown(blocks)
    }

    /** 将结构化块渲染为干净 Markdown（供 TextBookReaderOverlay 页内阅读与「问澄镜 / AI 整理」） */
    fun toMarkdown(blocks: List<DocxBlock>): String = buildString {
        blocks.forEach { b ->
            when (b) {
                is DocxBlock.Heading -> {
                    val hashes = "#".repeat(b.level.coerceIn(1, 3))
                    appendLine("$hashes ${b.text.trim()}")
                    appendLine()
                }
                is DocxBlock.Paragraph -> {
                    appendLine(b.text.trim())
                    appendLine()
                }
                is DocxBlock.Table -> {
                    if (b.rows.isNotEmpty()) {
                        b.rows.forEachIndexed { idx, row ->
                            appendLine("| ${row.joinToString(" | ") { it.replace("\n", " ").trim() }} |")
                            if (idx == 0) {
                                appendLine("| ${row.joinToString(" | ") { "---" }} |")
                            }
                        }
                        appendLine()
                    }
                }
            }
        }
    }.trim()

    fun parseDocumentXml(xml: String): List<DocxBlock> {
        if (xml.isBlank()) return emptyList()
        val bodyMatch = Regex("""<w:body[^>]*>(.*)</w:body>""", setOf(RegexOption.DOT_MATCHES_ALL)).find(xml)
        val body = bodyMatch?.groupValues?.getOrNull(1) ?: xml
        val blocks = mutableListOf<DocxBlock>()

        // 按出现顺序提取顶层表格 <w:tbl> 与段落 <w:p>
        val tokenRegex = Regex("""<w:tbl\b[^>]*>.*?</w:tbl>|<w:p\b[^>]*>.*?</w:p>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val trRegex = Regex("""<w:tr\b[^>]*>(.*?)</w:tr>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val tcRegex = Regex("""<w:tc\b[^>]*>(.*?)</w:tc>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val headingRegex = Regex("""<w:pStyle\b[^>]*w:val="([^"]*)"[^>]*/>""", RegexOption.IGNORE_CASE)

        tokenRegex.findAll(body).forEach { m ->
            val frag = m.value
            if (frag.startsWith("<w:tbl")) {
                val rows = mutableListOf<List<String>>()
                trRegex.findAll(frag).forEach { tr ->
                    val cells = tcRegex.findAll(tr.groupValues[1]).map { tc ->
                        extractRunText(tc.groupValues[1])
                    }.toList()
                    if (cells.any { it.isNotBlank() }) rows += cells
                }
                if (rows.isNotEmpty()) blocks += DocxBlock.Table(rows)
            } else {
                val text = extractRunText(frag)
                if (text.isNotBlank()) {
                    val styleVal = headingRegex.find(frag)?.groupValues?.getOrNull(1).orEmpty()
                    val rawHeadingLevel = when {
                        styleVal.contains("Heading1", true) || styleVal == "1" || styleVal.contains("标题 1") -> 1
                        styleVal.contains("Heading2", true) || styleVal == "2" || styleVal.contains("标题 2") -> 2
                        styleVal.contains("Heading", true) || styleVal.contains("Title", true) -> 3
                        else -> 0
                    }
                    val headingLevel = DocxHeadingSanitizer.sanitizeHeadingLevel(rawHeadingLevel, text)
                    if (headingLevel > 0) {
                        blocks += DocxBlock.Heading(headingLevel, text)
                    } else {
                        blocks += DocxBlock.Paragraph(text)
                    }
                }
            }
        }
        return blocks
    }

    /** 导出带章节/段落编号锚点的纯净原文（供四标签 AI 提炼与划词/全文复制） */
    fun toAnchoredPlainText(
        blocks: List<DocxBlock>,
        isEn: Boolean = java.util.Locale.getDefault().language.equals("en", true),
    ): String = buildString {
        val tableHeader = if (isEn) "[Table]\n" else "【表格】\n"
        blocks.forEachIndexed { idx, b ->
            val tag = "[§${idx + 1}] "
            when (b) {
                is DocxBlock.Heading -> append(tag).append(b.text).append("\n\n")
                is DocxBlock.Paragraph -> append(tag).append(b.text).append("\n\n")
                is DocxBlock.Table -> {
                    append(tag).append(tableHeader)
                    b.rows.forEach { r -> append(r.joinToString(" | ")).append('\n') }
                    append('\n')
                }
            }
        }
    }.trim()

    private fun extractRunText(xmlFragment: String): String =
        xmlFragment
            .replace(Regex("""<w:tab\s*/>"""), "\t")
            .replace(Regex("""<w:br\s*/>"""), "\n")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace(Regex("""[ \t]+"""), " ")
            .trim()
}

/**
 * 内置轻量 Word（`.docx`）阅读器（零重型 Office 依赖，支持自由划词复制与保险箱 `FLAG_SECURE` 隔离）。
 */
@Composable
fun DocxReaderOverlay(
    title: String,
    contentUri: Uri? = null,
    sourceFile: File? = null,
    isVault: Boolean = false,
    container: AppContainer? = null,
    recordId: Long? = null,
    initialProgressPercent: Int = 0,
    relatedItems: List<com.bx.xiutanmu.core.storage.LocalRelatedItem> = emptyList(),
    onOpenRelated: ((DownloadEntity) -> Unit)? = null,
    onAskAi: ((extractedBody: String) -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onOpenPluginCenter: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val p = Xiu.palette
    val scope = rememberCoroutineScope()

    var blocks by remember { mutableStateOf<List<DocxBlock>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showDistillSheet by remember { mutableStateOf(false) }
    var initialRestored by remember(recordId) { mutableStateOf(false) }
    var restoredAnchorIndex by remember(recordId) { mutableStateOf(0) }
    var userScrolled by remember(recordId) { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun computeDocxProgressPercent(firstIdx: Int): Int {
        if (blocks.size <= 1) return if (blocks.isEmpty()) 0 else 100
        return ((firstIdx.coerceIn(0, blocks.lastIndex) * 100.0) / blocks.lastIndex)
            .toInt()
            .coerceIn(0, 100)
    }

    fun persistDocxProgressAndClose() {
        if (!isVault && container != null && recordId != null && initialRestored && userScrolled && blocks.isNotEmpty()) {
            val pct = computeDocxProgressPercent(listState.firstVisibleItemIndex)
            container.appScope.launch(Dispatchers.IO) {
                runCatching {
                    container.database.downloadDao().updateReadProgress(recordId, pct, System.currentTimeMillis())
                }
            }
        }
        onClose()
    }

    BackHandler(onBack = ::persistDocxProgressAndClose)

    if (isVault) {
        DisposableEffect(Unit) {
            val window = (context as? Activity)?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
    }

    LaunchedEffect(contentUri, sourceFile) {
        loading = true
        errorMsg = null
        initialRestored = false
        userScrolled = false
        val res = withContext(Dispatchers.IO) {
            runCatching {
                val stream = when {
                    sourceFile != null && sourceFile.exists() -> sourceFile.inputStream()
                    contentUri != null -> context.contentResolver.openInputStream(contentUri)
                        ?: error(context.getString(R.string.aim_docx_open_failed))
                    else -> error(context.getString(R.string.aim_docx_invalid_file))
                }
                stream.use { DocxXmlParser.parseFromStream(it) }
            }
        }
        loading = false
        res.fold(
            onSuccess = { list ->
                blocks = list
                if (list.isEmpty()) {
                    errorMsg = context.getString(R.string.aim_docx_no_readable_text)
                } else if (!isVault && initialProgressPercent > 0) {
                    val targetIdx = com.bx.xiutanmu.core.storage.LibrarySearchEngine.resolveResumeIndex(
                        initialProgressPercent,
                        list.size,
                    )
                    restoredAnchorIndex = targetIdx
                    if (targetIdx > 0) listState.scrollToItem(targetIdx)
                }
                initialRestored = true
            },
            onFailure = { err ->
                errorMsg = context.getString(R.string.aim_docx_read_failed, err.message?.take(80).orEmpty())
                initialRestored = true
            },
        )
    }

    // 滚动防抖持久化 .docx 阅读进度（仅非保险箱模式）
    LaunchedEffect(initialRestored, blocks.size, recordId) {
        if (isVault || container == null || recordId == null || !initialRestored || blocks.isEmpty()) return@LaunchedEffect
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collectLatest { (scrolling, idx) ->
                if (scrolling && kotlin.math.abs(idx - restoredAnchorIndex) >= 1) {
                    userScrolled = true
                }
                if (userScrolled) {
                    delay(500L)
                    val pct = computeDocxProgressPercent(idx)
                    withContext(Dispatchers.IO) {
                        runCatching {
                            container.database.downloadDao().updateReadProgress(recordId, pct, System.currentTimeMillis())
                        }
                    }
                }
            }
    }

    val anchoredText = remember(blocks) { DocxXmlParser.toAnchoredPlainText(blocks) }
    val markdownBody = remember(blocks) { DocxXmlParser.toMarkdown(blocks) }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.aim_back), onClick = ::persistDocxProgressAndClose)
            Spacer(Modifier.width(8.dp))
            Text(
                text = title.removeSuffix(".docx").removeSuffix(".DOCX"),
                color = p.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!isVault && onAskAi != null && markdownBody.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.v13_action_ask_siftkeep), filled = true) { onAskAi(markdownBody) }
            } else if (!isVault && container != null && blocks.isNotEmpty()) {
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.aim_ai_distill_title), filled = true) { showDistillSheet = true }
            }
            if (!isVault && onOpenExternal != null) {
                Spacer(Modifier.width(6.dp))
                CircleIconButton(R.drawable.ic_share, stringResource(R.string.aim_open_external_cd), onClick = onOpenExternal)
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when {
                loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = p.ink, strokeWidth = 2.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.aim_docx_parsing), color = p.inkSecondary, fontSize = 12.5.sp)
                }
                errorMsg != null -> Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(errorMsg!!, color = p.ink, fontSize = 13.5.sp)
                    if (!isVault && onOpenExternal != null) {
                        Spacer(Modifier.height(14.dp))
                        PillButton(stringResource(R.string.aim_open_with_external_app), filled = true) { onOpenExternal() }
                    }
                }
                else -> SelectionContainer {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(blocks) { idx, block ->
                            when (block) {
                                is DocxBlock.Heading -> Text(
                                    text = block.text,
                                    color = p.ink,
                                    fontSize = when (block.level) {
                                        1 -> 19.sp
                                        2 -> 16.5.sp
                                        else -> 15.sp
                                    },
                                    fontWeight = FontWeight.SemiBold,
                                    lineHeight = 26.sp,
                                    modifier = Modifier.padding(top = if (idx == 0) 0.dp else 8.dp),
                                )
                                is DocxBlock.Paragraph -> Text(
                                    text = block.text,
                                    color = p.ink,
                                    fontSize = 14.sp,
                                    lineHeight = 23.sp,
                                )
                                is DocxBlock.Table -> Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(p.surfaceMuted)
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    block.rows.forEach { row ->
                                        Text(
                                            text = row.joinToString("  |  "),
                                            color = p.ink,
                                            fontSize = 12.5.sp,
                                            lineHeight = 19.sp,
                                        )
                                    }
                                }
                            }
                        }
                        if (!isVault && relatedItems.isNotEmpty() && onOpenRelated != null) {
                            item(key = "docx_related_header") {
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
                            items(relatedItems.size, key = { i -> "docx_related_${relatedItems[i].record.id}" }) { i ->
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

    if (showDistillSheet && !isVault && container != null) {
        val curIdx = listState.firstVisibleItemIndex.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
        val curBlockText = blocks.getOrNull(curIdx)?.let { DocxXmlParser.toAnchoredPlainText(listOf(it)) }.orEmpty()
        DocumentDistillSheet(
            title = title,
            sourceText = anchoredText,
            currentSectionText = curBlockText,
            currentSectionLabel = stringResource(R.string.aim_current_section),
            isScannedPdf = false,
            container = container,
            onJumpAnchor = { idx1Based ->
                scope.launch { listState.animateScrollToItem((idx1Based - 1).coerceIn(0, (blocks.size - 1).coerceAtLeast(0))) }
            },
            onOpenPluginCenter = onOpenPluginCenter,
            onDismiss = { showDistillSheet = false },
        )
    }
}
