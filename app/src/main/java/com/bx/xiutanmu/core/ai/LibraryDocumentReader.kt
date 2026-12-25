package com.bx.xiutanmu.core.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.util.Base64
import com.bx.xiutanmu.core.database.DownloadEntity
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream

/** 文档读取结果（统一支持 PDF / TXT / MD / 笔记 / DOCX） */
data class DocumentReadResult(
    val ok: Boolean,
    val format: String,
    val totalPages: Int,
    val pageStart: Int,
    val pageEnd: Int,
    val text: String,
    val isScannedPdf: Boolean = false,
    val error: String? = null,
)

/**
 * 本地「库」全格式文档读取器（严格排除保险箱，绝不扫描其他目录）：
 * - `.txt` / `.md` / 短笔记：直读全文并按逻辑页分页；
 * - `.pdf`：使用开源 `pdfbox-android` 按页提取文字层并标注 `[第 N 页]`；
 *   若文字层为空（扫描件），明确标注 `isScannedPdf = true`，并支持在用户授权后通过系统原生 `PdfRenderer` 渲染为压缩图供云端 VLM 识别；
 * - `.docx`：使用标准 `ZipInputStream` 读取 `word/document.xml` 纯文本。
 */
object LibraryDocumentReader {

    @Volatile
    private var pdfBoxInitialized = false

    fun isReadableDocument(item: DownloadEntity): Boolean {
        val ext = item.fileName.substringAfterLast('.', "").lowercase()
        val mime = item.mimeType.lowercase()
        val kind = item.kind.uppercase()
        return kind == "DOCUMENT" || kind == "NOTE" ||
            ext in setOf("pdf", "txt", "md", "markdown", "docx", "xlsx", "csv", "tsv", "json", "log") ||
            mime.contains("pdf") || mime.startsWith("text/") ||
            mime.contains("wordprocessingml") || mime.contains("spreadsheetml")
    }

    fun isPdf(item: DownloadEntity): Boolean {
        val ext = item.fileName.substringAfterLast('.', "").lowercase()
        return ext == "pdf" || item.mimeType.contains("pdf", ignoreCase = true)
    }

    suspend fun readDocument(
        context: Context,
        item: DownloadEntity,
        pageStart: Int = 1,
        pageEnd: Int = 5,
    ): DocumentReadResult = withContext(Dispatchers.IO) {
        val uriStr = item.contentUri.orEmpty()
        if (uriStr.isBlank()) {
            return@withContext DocumentReadResult(
                ok = false,
                format = "unknown",
                totalPages = 0,
                pageStart = pageStart,
                pageEnd = pageEnd,
                text = "",
                error = "该文档尚未保存本地文件索引",
            )
        }
        // 物理隔离：绝不读取保险箱目录
        if (uriStr.contains("/vault/", ignoreCase = true)) {
            return@withContext DocumentReadResult(
                ok = false,
                format = "restricted",
                totalPages = 0,
                pageStart = pageStart,
                pageEnd = pageEnd,
                text = "",
                error = "无法访问受保护路径",
            )
        }
        val uri = Uri.parse(uriStr)
        val ext = item.fileName.substringAfterLast('.', "").lowercase()
        return@withContext when {
            isPdf(item) -> readPdfTextLayer(context, uri, pageStart, pageEnd)
            ext == "docx" || item.mimeType.contains("wordprocessingml", true) -> readDocxText(context, uri, pageStart, pageEnd)
            ext == "xlsx" || item.mimeType.contains("spreadsheetml", true) -> readXlsxSummary(context, uri)
            ext == "csv" || ext == "tsv" || item.mimeType.equals("text/csv", true) -> readCsvSummary(context, uri, item.fileName)
            else -> readPlainText(context, uri, ext.ifBlank { "txt" }, pageStart, pageEnd)
        }
    }

    /** 使用 pdfbox-android 按页提取 PDF 文字层 */
    private fun readPdfTextLayer(
        context: Context,
        uri: Uri,
        reqStart: Int,
        reqEnd: Int,
    ): DocumentReadResult {
        if (!pdfBoxInitialized) {
            runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
            pdfBoxInitialized = true
        }
        return runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: return DocumentReadResult(false, "pdf", 0, reqStart, reqEnd, "", error = "无法打开该 PDF 文件，可能已被外部移动或删除")
            stream.use { input ->
                PDDocument.load(input).use { doc ->
                    val total = doc.numberOfPages.coerceAtLeast(1)
                    val s = reqStart.coerceIn(1, total)
                    val e = reqEnd.coerceIn(s, (s + 19).coerceAtMost(total))
                    val stripper = PDFTextStripper()
                    val sb = StringBuilder()
                    var nonWhitespaceChars = 0
                    for (page in s..e) {
                        stripper.startPage = page
                        stripper.endPage = page
                        val pageText = stripper.getText(doc).trim()
                        if (pageText.isNotEmpty()) {
                            nonWhitespaceChars += pageText.count { !it.isWhitespace() }
                            if (sb.isNotEmpty()) sb.append("\n\n")
                            sb.append("[第 ").append(page).append(" 页]\n").append(pageText)
                        }
                    }
                    if (nonWhitespaceChars < 10) {
                        // 检查整本前 3 页确认是否为扫描件
                        var sampleChars = nonWhitespaceChars
                        if (s > 1) {
                            stripper.startPage = 1
                            stripper.endPage = minOf(3, total)
                            sampleChars += stripper.getText(doc).count { !it.isWhitespace() }
                        }
                        if (sampleChars < 10) {
                            return DocumentReadResult(
                                ok = true,
                                format = "pdf",
                                totalPages = total,
                                pageStart = s,
                                pageEnd = e,
                                text = "",
                                isScannedPdf = true,
                                error = "该 PDF 无文字层（扫描件），请先外部 OCR 或等待离线 OCR 插件支持",
                            )
                        }
                    }
                    DocumentReadResult(
                        ok = true,
                        format = "pdf",
                        totalPages = total,
                        pageStart = s,
                        pageEnd = e,
                        text = sb.toString().take(18_000),
                        isScannedPdf = false,
                    )
                }
            }
        }.getOrElse { err ->
            DocumentReadResult(
                ok = false,
                format = "pdf",
                totalPages = 0,
                pageStart = reqStart,
                pageEnd = reqEnd,
                text = "",
                error = "读取 PDF 失败：${err.message?.take(120) ?: err.javaClass.simpleName}",
            )
        }
    }

    /** 使用 Android 原生 PdfRenderer 将扫描件 PDF 的前几页渲染为压缩 JPEG Base64，供用户授权后发送给云端 VLM */
    suspend fun renderPdfPagesForVision(
        context: Context,
        uri: Uri,
        startPage: Int = 1,
        maxPages: Int = 3,
    ): Result<List<ExtractedVideoFrame>> = withContext(Dispatchers.IO) {
        runCatching {
            val tempFile = File(context.cacheDir, "pdf_vlm_${System.currentTimeMillis()}.pdf")
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { out -> input.copyTo(out) }
                } ?: throw IllegalStateException("无法读取 PDF 文件")
                val pfd = android.os.ParcelFileDescriptor.open(tempFile, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
                pfd.use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        val total = renderer.pageCount
                        if (total <= 0) throw IllegalStateException("PDF 页数为 0")
                        val fromIdx = (startPage - 1).coerceIn(0, total - 1)
                        val toIdx = (fromIdx + maxPages.coerceIn(1, 4) - 1).coerceAtMost(total - 1)
                        val frames = mutableListOf<ExtractedVideoFrame>()
                        for (idx in fromIdx..toIdx) {
                            renderer.openPage(idx).use { page ->
                                val scale = (1024f / maxOf(page.width, page.height).coerceAtLeast(1)).coerceIn(0.5f, 2f)
                                val w = (page.width * scale).toInt().coerceIn(320, 1024)
                                val h = (page.height * scale).toInt().coerceIn(320, 1440)
                                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                Canvas(bmp).drawColor(Color.WHITE)
                                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val baos = ByteArrayOutputStream()
                                bmp.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                                bmp.recycle()
                                val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                                frames += ExtractedVideoFrame(
                                    timeSec = idx + 1,
                                    timestamp = "第 ${idx + 1} 页",
                                    dataUrl = "data:image/jpeg;base64,$b64",
                                )
                            }
                        }
                        frames
                    }
                }
            } finally {
                tempFile.delete()
            }
        }
    }

    /** 轻量解析 `.xlsx` 工作簿（标准 ZIP + XML，零 Apache POI 依赖） */
    private fun readXlsxSummary(context: Context, uri: Uri): DocumentReadResult = runCatching {
        val stream = context.contentResolver.openInputStream(uri)
            ?: return DocumentReadResult(false, "xlsx", 0, 1, 1, "", error = "无法打开 Excel 文件")
        val sheets = stream.use { SpreadsheetEngine.parseXlsxStream(it, maxSampleRows = 40) }
        val formatted = SpreadsheetEngine.formatSheetsForAi(sheets, maxRowsPerSheet = 30)
        DocumentReadResult(
            ok = true,
            format = "xlsx",
            totalPages = sheets.size.coerceAtLeast(1),
            pageStart = 1,
            pageEnd = sheets.size.coerceAtLeast(1),
            text = formatted.take(18_000),
        )
    }.getOrElse { err ->
        DocumentReadResult(false, "xlsx", 0, 1, 1, "", error = "读取 Excel 失败：${err.message?.take(120)}")
    }

    /** 轻量流式解析 `.csv` / `.tsv`（自动兼容 UTF-8 / UTF-8 BOM / GBK 与逗号/制表符） */
    private fun readCsvSummary(context: Context, uri: Uri, fileName: String): DocumentReadResult = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: return DocumentReadResult(false, "csv", 0, 1, 1, "", error = "无法打开 CSV 文件")
        val sheet = SpreadsheetEngine.parseCsvBytes(bytes, sheetName = fileName.substringBeforeLast('.'), maxSampleRows = 40)
        val formatted = SpreadsheetEngine.formatSheetsForAi(listOf(sheet), maxRowsPerSheet = 30)
        DocumentReadResult(
            ok = true,
            format = "csv",
            totalPages = 1,
            pageStart = 1,
            pageEnd = 1,
            text = formatted.take(18_000),
        )
    }.getOrElse { err ->
        DocumentReadResult(false, "csv", 0, 1, 1, "", error = "读取 CSV 失败：${err.message?.take(120)}")
    }

    /** 读取 `.docx` 压缩包内的 `word/document.xml` 纯文本（零外部依赖） */
    private fun readDocxText(
        context: Context,
        uri: Uri,
        reqStart: Int,
        reqEnd: Int,
    ): DocumentReadResult = runCatching {
        val stream = context.contentResolver.openInputStream(uri)
            ?: return DocumentReadResult(false, "docx", 0, reqStart, reqEnd, "", error = "无法打开 DOCX 文件")
        var xmlText = ""
        stream.use { input ->
            ZipInputStream(input).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.name.equals("word/document.xml", ignoreCase = true)) {
                        xmlText = zis.readBytes().toString(Charsets.UTF_8)
                        break
                    }
                }
            }
        }
        val plain = extractPlainTextFromDocxXml(xmlText)
        paginatePlainText(plain, "docx", reqStart, reqEnd)
    }.getOrElse { err ->
        DocumentReadResult(false, "docx", 0, reqStart, reqEnd, "", error = "读取 DOCX 失败：${err.message?.take(120)}")
    }

    /** 从 DOCX `word/document.xml` 提取纯文本（纯 Kotlin 可单测） */
    fun extractPlainTextFromDocxXml(xml: String): String {
        if (xml.isBlank()) return ""
        return xml
            .replace(Regex("""</w:p>"""), "\n")
            .replace(Regex("""<w:tab\s*/>"""), "\t")
            .replace(Regex("""<w:br\s*/>"""), "\n")
            .replace(Regex("""<[^>]+>"""), "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    private fun readPlainText(
        context: Context,
        uri: Uri,
        format: String,
        reqStart: Int,
        reqEnd: Int,
    ): DocumentReadResult = runCatching {
        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: return DocumentReadResult(false, format, 0, reqStart, reqEnd, "", error = "无法读取文本文件内容")
        paginatePlainText(raw, format, reqStart, reqEnd)
    }.getOrElse { err ->
        DocumentReadResult(false, format, 0, reqStart, reqEnd, "", error = "读取文档失败：${err.message?.take(120)}")
    }

    /** 将纯文本按每页约 2500 字分页并标注 `[第 N 页]` */
    fun paginatePlainText(raw: String, format: String, reqStart: Int, reqEnd: Int): DocumentReadResult {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return DocumentReadResult(true, format, 1, 1, 1, "", error = null)
        }
        val pageSize = 2500
        val chunks = trimmed.chunked(pageSize)
        val total = chunks.size
        val s = reqStart.coerceIn(1, total)
        val e = reqEnd.coerceIn(s, total)
        val text = (s..e).joinToString("\n\n") { p -> "[第 $p 页]\n${chunks[p - 1]}" }
        return DocumentReadResult(
            ok = true,
            format = format,
            totalPages = total,
            pageStart = s,
            pageEnd = e,
            text = text.take(18_000),
        )
    }
}
