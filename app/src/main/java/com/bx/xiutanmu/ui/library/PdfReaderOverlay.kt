package com.bx.xiutanmu.ui.library

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 内置轻量 PDF 阅读器（基于 Android 原生 `PdfRenderer`，零新增依赖体积）。
 *
 * - `LazyColumn` 垂直连续滚动 + 异步按需渲染可见页 + 轻量 LRU 缓存（最多缓存 6 页防 OOM）；
 * - 支持双指缩放与双击 1x ↔ 2.2x 放大，顶部极简工具栏含页码胶囊、`AI 总结` 与 `外部打开`；
 * - 兼容加密保险箱（`isVault = true`）：强制 `FLAG_SECURE`、隐藏外跳与 AI 入口、退出即回收 `PdfRenderer` 与临时副本。
 */
@Composable
fun PdfReaderOverlay(
    title: String,
    contentUri: Uri? = null,
    sourceFile: File? = null,
    isVault: Boolean = false,
    container: com.bx.xiutanmu.AppContainer? = null,
    item: com.bx.xiutanmu.core.database.DownloadEntity? = null,
    onAiSummarize: (() -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val p = Xiu.palette

    BackHandler(onBack = onClose)

    // 保险箱模式强制确保防截屏标志生效（退出时由外层 VaultOverlay 统一管理恢复）
    if (isVault) {
        DisposableEffect(Unit) {
            val window = (context as? Activity)?.window
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            onDispose { }
        }
    }

    var pageCount by remember { mutableIntStateOf(0) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }

    val renderMutex = remember { Mutex() }
    val pageCache = remember { object : LruCache<Int, Bitmap>(MAX_CACHED_PAGES) {} }
    var rendererRef by remember { mutableStateOf<PdfRenderer?>(null) }
    var pfdRef by remember { mutableStateOf<ParcelFileDescriptor?>(null) }
    var ownedTempFile by remember { mutableStateOf<File?>(null) }

    // 缩放与平移手势状态（支持双指缩放与双击 1x ↔ 2.2x）
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var panOffset by remember { mutableStateOf(Offset.Zero) }

    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var showDistillSheet by remember { mutableStateOf(false) }
    var extractedPdfText by remember { mutableStateOf<String?>(null) }
    var extractedIsScanned by remember { mutableStateOf(false) }
    var extractingText by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val currentPage by remember(pageCount) {
        derivedStateOf {
            if (pageCount <= 0) 0
            else (listState.firstVisibleItemIndex + 1).coerceIn(1, pageCount)
        }
    }

    LaunchedEffect(contentUri, sourceFile) {
        loading = true
        loadError = null
        val opened = withContext(Dispatchers.IO) {
            runCatching {
                val targetFile = when {
                    sourceFile != null && sourceFile.exists() -> sourceFile
                    contentUri != null -> {
                        val dir = File(context.cacheDir, "pdf_view").apply { mkdirs() }
                        val tmp = File(dir, "doc_${System.nanoTime()}.pdf")
                        val stream = context.contentResolver.openInputStream(contentUri)
                            ?: error(context.getString(R.string.aim_pdf_open_failed))
                        stream.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
                        ownedTempFile = tmp
                        tmp
                    }
                    else -> error(context.getString(R.string.aim_pdf_invalid_file))
                }
                val pfd = ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                Triple(pfd, renderer, renderer.pageCount)
            }
        }
        loading = false
        opened.fold(
            onSuccess = { (pfd, renderer, count) ->
                if (count <= 0) {
                    runCatching { renderer.close() }
                    runCatching { pfd.close() }
                    loadError = context.getString(R.string.aim_pdf_empty_or_unsupported)
                } else {
                    pfdRef = pfd
                    rendererRef = renderer
                    pageCount = count
                    if (!isVault && item != null && item.readProgressPercent > 0) {
                        val targetIdx = com.bx.xiutanmu.core.storage.LibrarySearchEngine.resolveResumeIndex(
                            item.readProgressPercent,
                            count,
                        )
                        if (targetIdx > 0) listState.scrollToItem(targetIdx)
                    }
                }
            },
            onFailure = { err ->
                loadError = context.getString(R.string.aim_pdf_preview_failed, err.message?.take(80) ?: err.javaClass.simpleName)
            },
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { rendererRef?.close() }
            runCatching { pfdRef?.close() }
            rendererRef = null
            pfdRef = null
            pageCache.evictAll()
            runCatching { ownedTempFile?.delete() }
            ownedTempFile = null
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 顶部极简工具栏：返回 + 单行省略标题 + 等宽页码胶囊 + AI 总结 / 外部打开
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.aim_back), onClick = onClose)
            Spacer(Modifier.width(8.dp))
            Text(
                text = title.removeSuffix(".pdf").removeSuffix(".PDF"),
                color = p.ink,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (pageCount > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$currentPage / $pageCount",
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            if (!isVault && (container != null && item != null || onAiSummarize != null)) {
                Spacer(Modifier.width(6.dp))
                PillButton(
                    stringResource(if (extractingText) R.string.aim_extracting else R.string.aim_ai_distill_title),
                    filled = true,
                    enabled = !extractingText,
                ) {
                    if (container != null && item != null) {
                        if (extractedPdfText != null) {
                            showDistillSheet = true
                        } else {
                            extractingText = true
                            scope.launch {
                                val read = com.bx.xiutanmu.core.ai.LibraryDocumentReader.readDocument(context, item, pageStart = 1, pageEnd = 20)
                                extractingText = false
                                extractedIsScanned = read.isScannedPdf
                                // 统一将 [第 N 页] 规范为 [PN] 页码锚点便于跳转与复制
                                extractedPdfText = read.text.replace(Regex("""\[第\s*(\d+)\s*页]"""), "[P$1]")
                                showDistillSheet = true
                            }
                        }
                    } else {
                        onAiSummarize?.invoke()
                    }
                }
            }
            if (!isVault && onOpenExternal != null) {
                Spacer(Modifier.width(6.dp))
                CircleIconButton(R.drawable.ic_share, stringResource(R.string.aim_open_external_cd), onClick = onOpenExternal)
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            if (zoomScale > 1.1f) {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                            } else {
                                zoomScale = 2.2f
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val next = (zoomScale * zoom).coerceIn(1f, 3.5f)
                        zoomScale = next
                        panOffset = if (next <= 1.02f) {
                            Offset.Zero
                        } else {
                            val maxPan = (next - 1f) * 480f
                            Offset(
                                x = (panOffset.x + pan.x).coerceIn(-maxPan, maxPan),
                                y = (panOffset.y + pan.y).coerceIn(-maxPan, maxPan),
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = p.ink, strokeWidth = 2.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.aim_pdf_opening), color = p.inkSecondary, fontSize = 12.5.sp)
                }
                loadError != null -> Column(
                    Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(loadError!!, color = p.ink, fontSize = 13.5.sp)
                    if (!isVault && onOpenExternal != null) {
                        Spacer(Modifier.height(14.dp))
                        PillButton(stringResource(R.string.aim_open_with_external_app), filled = true) { onOpenExternal() }
                    }
                }
                else -> {
                    val renderer = rendererRef
                    if (renderer != null && pageCount > 0) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    scaleX = zoomScale
                                    scaleY = zoomScale
                                    translationX = panOffset.x
                                    translationY = panOffset.y
                                },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(count = pageCount, key = { it }) { pageIdx ->
                                PdfPageCard(
                                    pageIndex = pageIdx,
                                    renderer = renderer,
                                    renderMutex = renderMutex,
                                    pageCache = pageCache,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDistillSheet && !isVault && container != null) {
        val fullText = extractedPdfText.orEmpty()
        val curPageTag = "[P$currentPage]"
        val curPageText = remember(fullText, currentPage) {
            val startIdx = fullText.indexOf(curPageTag)
            if (startIdx < 0) ""
            else {
                val nextIdx = fullText.indexOf("[P${currentPage + 1}]", startIdx + curPageTag.length)
                if (nextIdx > startIdx) fullText.substring(startIdx, nextIdx).trim()
                else fullText.substring(startIdx).trim()
            }
        }
        DocumentDistillSheet(
            title = title,
            sourceText = fullText,
            currentSectionText = curPageText,
            currentSectionLabel = stringResource(R.string.aim_current_page),
            isScannedPdf = extractedIsScanned,
            container = container,
            onJumpAnchor = { page1Based ->
                scope.launch {
                    listState.animateScrollToItem((page1Based - 1).coerceIn(0, (pageCount - 1).coerceAtLeast(0)))
                }
            },
            onDismiss = { showDistillSheet = false },
        )
    }
}

@Composable
private fun PdfPageCard(
    pageIndex: Int,
    renderer: PdfRenderer,
    renderMutex: Mutex,
    pageCache: LruCache<Int, Bitmap>,
) {
    val p = Xiu.palette
    var bmp by remember(pageIndex) { mutableStateOf(pageCache.get(pageIndex)) }
    var aspectRatio by remember(pageIndex) { mutableFloatStateOf(0.707f) } // A4 默认比例

    LaunchedEffect(pageIndex, renderer) {
        if (bmp != null) {
            aspectRatio = (bmp!!.width.toFloat() / bmp!!.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)
            return@LaunchedEffect
        }
        val rendered = withContext(Dispatchers.IO) {
            renderMutex.withLock {
                pageCache.get(pageIndex)?.let { return@withLock it }
                runCatching {
                    renderer.openPage(pageIndex).use { page ->
                        val ratio = (MAX_RENDER_WIDTH.toFloat() / page.width.coerceAtLeast(1)).coerceIn(0.8f, 2.5f)
                        val w = (page.width * ratio).toInt().coerceIn(480, MAX_RENDER_WIDTH)
                        val h = (page.height * ratio).toInt().coerceIn(480, MAX_RENDER_HEIGHT)
                        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(out).drawColor(AndroidColor.WHITE)
                        page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        pageCache.put(pageIndex, out)
                        out
                    }
                }.getOrNull()
            }
        }
        if (rendered != null) {
            aspectRatio = (rendered.width.toFloat() / rendered.height.coerceAtLeast(1)).coerceIn(0.4f, 2.5f)
            bmp = rendered
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White),
        contentAlignment = Alignment.Center,
    ) {
        val current = bmp
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = stringResource(R.string.aim_pdf_page_cd, pageIndex + 1),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                stringResource(R.string.aim_pdf_page_loading, pageIndex + 1),
                color = p.inkMuted,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
    }
}

private const val MAX_CACHED_PAGES = 6
private const val MAX_RENDER_WIDTH = 1320
private const val MAX_RENDER_HEIGHT = 2200
