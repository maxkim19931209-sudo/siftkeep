package com.bx.xiutanmu.core.ai

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** 单个工作表解析结果 */
data class SheetData(
    val name: String,
    val headers: List<String>,
    val rows: List<List<String>>,
    val totalRowCount: Int,
)

/** 数值列基础统计 */
data class NumericColumnStat(
    val columnName: String,
    val count: Int,
    val sum: Double,
    val avg: Double,
    val min: Double,
    val max: Double,
)

/** 可选公式定义（例如 cell = "B5", formula = "SUM(B2:B4)"） */
data class CellFormula(
    val cell: String,
    val formula: String,
)

/**
 * 零重型依赖的轻量 Excel（`.xlsx`）与 CSV 读写引擎（严禁引入 Apache POI）：
 * - 读取 `.csv`/`.tsv`：自动识别 UTF-8 / UTF-8 BOM / GBK 编码与 `,` / `\t` 分隔符；
 * - 读取 `.xlsx`：纯标准 `ZipInputStream` + XML 解析 `workbook.xml`、`sharedStrings.xml` 与 `sheet*.xml`；
 * - 生成 `.csv`：带 UTF-8 BOM 防止 Excel 打开中文乱码；
 * - 生成 `.xlsx`：纯标准 `ZipOutputStream` 生成合法 OOXML 包，区分数字与字符串并支持可选公式。
 */
object SpreadsheetEngine {

    /** 解析 CSV / TSV 字节流（兼容 UTF-8 / UTF-8 BOM / GBK） */
    fun parseCsvBytes(bytes: ByteArray, sheetName: String = "CSV", maxSampleRows: Int = 50): SheetData {
        if (bytes.isEmpty()) return SheetData(sheetName, emptyList(), emptyList(), 0)
        val text = decodeTextSmart(bytes)
        val lines = splitCsvRecords(text).filter { it.isNotBlank() }
        if (lines.isEmpty()) return SheetData(sheetName, emptyList(), emptyList(), 0)
        val delimiter = detectDelimiter(lines.first())
        val parsedAll = lines.map { parseCsvLine(it, delimiter) }
        val headers = parsedAll.first().mapIndexed { idx, h -> h.trim().ifBlank { "列${idx + 1}" } }
        val dataRows = parsedAll.drop(1)
        return SheetData(
            name = sheetName,
            headers = headers,
            rows = dataRows.take(maxSampleRows),
            totalRowCount = dataRows.size,
        )
    }

    /** 解析 `.xlsx` 标准 ZIP + XML（提取所有 Sheet 名、表头、行数据与基础单元格值） */
    fun parseXlsxStream(input: InputStream, maxSampleRows: Int = 50): List<SheetData> {
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(input).use { zis ->
            while (true) {
                val e = zis.nextEntry ?: break
                if (!e.isDirectory && (
                        e.name.equals("xl/workbook.xml", true) ||
                            e.name.equals("xl/sharedStrings.xml", true) ||
                            e.name.matches(Regex("""xl/worksheets/sheet\d+\.xml""", RegexOption.IGNORE_CASE))
                        )
                ) {
                    entries[e.name.lowercase()] = zis.readBytes()
                }
            }
        }
        val sharedStrings = entries["xl/sharedstrings.xml"]
            ?.toString(Charsets.UTF_8)
            ?.let { parseSharedStringsXml(it) }
            .orEmpty()
        val sheetNames = entries["xl/workbook.xml"]
            ?.toString(Charsets.UTF_8)
            ?.let { parseWorkbookSheetNames(it) }
            .orEmpty()

        val sheetKeys = entries.keys
            .filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
            .sortedBy { k -> Regex("""sheet(\d+)\.xml""").find(k)?.groupValues?.get(1)?.toIntOrNull() ?: 999 }

        return sheetKeys.mapIndexed { idx, key ->
            val xml = entries[key]?.toString(Charsets.UTF_8).orEmpty()
            val allRows = parseWorksheetXml(xml, sharedStrings)
            val name = sheetNames.getOrNull(idx)?.ifBlank { null } ?: "Sheet${idx + 1}"
            if (allRows.isEmpty()) {
                SheetData(name, emptyList(), emptyList(), 0)
            } else {
                val colCount = allRows.maxOfOrNull { it.size } ?: 0
                val rawHeaders = allRows.first()
                val headers = (0 until colCount).map { c ->
                    rawHeaders.getOrNull(c)?.trim().orEmpty().ifBlank { "列${c + 1}" }
                }
                val dataRows = allRows.drop(1).map { r ->
                    (0 until colCount).map { c -> r.getOrNull(c).orEmpty() }
                }
                SheetData(
                    name = name,
                    headers = headers,
                    rows = dataRows.take(maxSampleRows),
                    totalRowCount = dataRows.size,
                )
            }
        }
    }

    /** 计算表格中各数值列的基础统计（计数 / 求和 / 均值 / 最小 / 最大） */
    fun computeNumericStats(sheet: SheetData): List<NumericColumnStat> {
        if (sheet.headers.isEmpty() || sheet.rows.isEmpty()) return emptyList()
        val result = mutableListOf<NumericColumnStat>()
        sheet.headers.forEachIndexed { colIdx, colName ->
            val nums = sheet.rows.mapNotNull { r ->
                val raw = r.getOrNull(colIdx)?.trim()?.replace(",", "")?.removeSuffix("%") ?: return@mapNotNull null
                raw.toDoubleOrNull()
            }
            if (nums.size >= 2) {
                val sum = nums.sum()
                result += NumericColumnStat(
                    columnName = colName,
                    count = nums.size,
                    sum = sum,
                    avg = sum / nums.size,
                    min = nums.min(),
                    max = nums.max(),
                )
            }
        }
        return result
    }

    /** 将解析出的表格格式化为供 AI 阅读的结构化摘要（含 Sheet 名、列名、总行数、前 N 行采样与数值统计） */
    fun formatSheetsForAi(sheets: List<SheetData>, maxRowsPerSheet: Int = 25): String = buildString {
        if (sheets.isEmpty()) return "（未解析到有效工作表）"
        sheets.forEachIndexed { sIdx, sheet ->
            if (sIdx > 0) append("\n\n")
            append("[第 ").append(sIdx + 1).append(" 页] 工作表：").append(sheet.name)
                .append("（共 ").append(sheet.totalRowCount).append(" 行，").append(sheet.headers.size).append(" 列）\n")
            if (sheet.headers.isNotEmpty()) {
                append("列名：").append(sheet.headers.joinToString(" | ")).append('\n')
            }
            val stats = computeNumericStats(sheet)
            if (stats.isNotEmpty()) {
                append("数值列基础统计：\n")
                stats.take(8).forEach { st ->
                    append("- ").append(st.columnName)
                        .append("：计数=").append(st.count)
                        .append("，求和=").append(formatNum(st.sum))
                        .append("，均值=").append(formatNum(st.avg))
                        .append("，最小=").append(formatNum(st.min))
                        .append("，最大=").append(formatNum(st.max))
                        .append('\n')
                }
            }
            if (sheet.rows.isNotEmpty()) {
                val sample = sheet.rows.take(maxRowsPerSheet)
                append("前 ").append(sample.size).append(" 行数据采样：\n")
                sample.forEachIndexed { rIdx, row ->
                    append(rIdx + 1).append(". ").append(row.joinToString(" | ")).append('\n')
                }
            }
        }
    }.trim()

    /** 生成带 UTF-8 BOM 的标准 CSV 字节数组（Excel 打开中文无乱码） */
    fun generateCsvBytes(headers: List<String>, rows: List<List<String>>): ByteArray {
        val sb = StringBuilder()
        if (headers.isNotEmpty()) {
            sb.append(headers.joinToString(",") { escapeCsvCell(it) }).append("\r\n")
        }
        rows.forEach { row ->
            sb.append(row.joinToString(",") { escapeCsvCell(it) }).append("\r\n")
        }
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        return bom + sb.toString().toByteArray(Charsets.UTF_8)
    }

    /**
     * 使用纯标准 `ZipOutputStream` 生成合法 `.xlsx`（OOXML）文件字节数组：
     * - 自动区分数值单元格与文本单元格；
     * - 支持以 `=` 开头的单元格公式或显式传入 [formulas]（如 `SUM(B2:B10)`），Excel/WPS 打开自动计算。
     */
    fun generateXlsxBytes(
        headers: List<String>,
        rows: List<List<String>>,
        sheetName: String = "Sheet1",
        formulas: List<CellFormula> = emptyList(),
    ): ByteArray {
        val baos = ByteArrayOutputStream()
        writeXlsxTo(baos, headers, rows, sheetName, formulas)
        return baos.toByteArray()
    }

    fun writeXlsxTo(
        out: OutputStream,
        headers: List<String>,
        rows: List<List<String>>,
        sheetName: String = "Sheet1",
        formulas: List<CellFormula> = emptyList(),
    ) {
        val safeSheetName = sheetName.replace(Regex("""[:\\/?*\[\]]"""), "").trim().take(31).ifBlank { "Sheet1" }
        val formulaMap = formulas.associate { it.cell.trim().uppercase() to it.formula.trim().removePrefix("=") }

        // 自动估算每列展示宽度（中文/全角字符按 2 个宽度单位、ASCII 按 1 个，范围 10..42）
        val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
        val colWidths = IntArray(colCount) { 10 }
        fun measureVisualWidth(s: String): Int {
            var w = 0
            s.forEach { ch -> w += if (ch.code > 0x7F) 2 else 1 }
            return (w + 4).coerceIn(10, 42)
        }
        headers.forEachIndexed { idx, h ->
            if (idx < colWidths.size) colWidths[idx] = maxOf(colWidths[idx], measureVisualWidth(h))
        }
        rows.take(200).forEach { r ->
            r.forEachIndexed { idx, v ->
                if (idx < colWidths.size) colWidths[idx] = maxOf(colWidths[idx], measureVisualWidth(v))
            }
        }

        val sheetXml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            if (colWidths.isNotEmpty()) {
                append("<cols>")
                colWidths.forEachIndexed { idx, w ->
                    val colNum = idx + 1
                    append("""<col min="$colNum" max="$colNum" width="$w" customWidth="1"/>""")
                }
                append("</cols>")
            }
            append("<sheetData>")
            var rowIndex = 1
            if (headers.isNotEmpty()) {
                append("""<row r="$rowIndex">""")
                headers.forEachIndexed { cIdx, h ->
                    val ref = "${columnIndexToLetters(cIdx)}$rowIndex"
                    // s="1" 对应 styles.xml 中的加粗表头样式
                    append("""<c r="$ref" s="1" t="inlineStr"><is><t>${escapeXml(h)}</t></is></c>""")
                }
                append("</row>")
                rowIndex++
            }
            rows.forEach { row ->
                append("""<row r="$rowIndex">""")
                row.forEachIndexed { cIdx, cellVal ->
                    val ref = "${columnIndexToLetters(cIdx)}$rowIndex"
                    val trimmed = cellVal.trim()
                    val explicitFormula = formulaMap[ref]
                    when {
                        explicitFormula != null -> {
                            append("""<c r="$ref"><f>${escapeXml(explicitFormula)}</f></c>""")
                        }
                        trimmed.startsWith("=") && trimmed.length > 1 -> {
                            append("""<c r="$ref"><f>${escapeXml(trimmed.substring(1))}</f></c>""")
                        }
                        trimmed.toDoubleOrNull() != null && !trimmed.startsWith("0") || trimmed == "0" -> {
                            append("""<c r="$ref"><v>$trimmed</v></c>""")
                        }
                        else -> {
                            append("""<c r="$ref" t="inlineStr"><is><t>${escapeXml(cellVal)}</t></is></c>""")
                        }
                    }
                }
                append("</row>")
                rowIndex++
            }
            // 若公式落在现有数据行之后（如底部的合计行），补充写入对应行
            val extraFormulaRows = formulaMap.entries
                .mapNotNull { (ref, f) ->
                    val m = Regex("""^([A-Z]+)(\d+)$""").matchEntire(ref) ?: return@mapNotNull null
                    val rNum = m.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                    if (rNum >= rowIndex) Triple(rNum, ref, f) else null
                }
                .groupBy { it.first }
                .toSortedMap()
            extraFormulaRows.forEach { (rNum, cells) ->
                append("""<row r="$rNum">""")
                cells.forEach { (_, ref, f) ->
                    append("""<c r="$ref"><f>${escapeXml(f)}</f></c>""")
                }
                append("</row>")
            }
            append("</sheetData></worksheet>")
        }

        val contentTypesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
</Types>""".trimIndent()

        val rootRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""".trimIndent()

        val workbookXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
  <sheets><sheet name="${escapeXml(safeSheetName)}" sheetId="1" r:id="rId1"/></sheets>
</workbook>""".trimIndent()

        val workbookRelsXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
</Relationships>""".trimIndent()

        val stylesXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
  <fonts count="2">
    <font><sz val="11"/><name val="Calibri"/></font>
    <font><b/><sz val="11"/><name val="Calibri"/></font>
  </fonts>
  <fills count="1"><fill><patternFill patternType="none"/></fill></fills>
  <borders count="1"><border/></borders>
  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
  <cellXfs count="2">
    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
    <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>
  </cellXfs>
</styleSheet>""".trimIndent()

        ZipOutputStream(out).use { zos ->
            fun putEntry(path: String, xml: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(xml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            putEntry("[Content_Types].xml", contentTypesXml)
            putEntry("_rels/.rels", rootRelsXml)
            putEntry("xl/workbook.xml", workbookXml)
            putEntry("xl/_rels/workbook.xml.rels", workbookRelsXml)
            putEntry("xl/styles.xml", stylesXml)
            putEntry("xl/worksheets/sheet1.xml", sheetXml)
        }
    }

    // ---------- 内部解析辅助 ----------

    internal fun decodeTextSmart(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        // 若出现大量 UTF-8 替换字符 U+FFFD，则回退 GBK 解码（兼容 Windows Excel 导出的 GBK CSV）
        if (utf8.contains('\uFFFD')) {
            return runCatching { String(bytes, Charset.forName("GBK")) }.getOrDefault(utf8)
        }
        return utf8
    }

    private fun detectDelimiter(firstLine: String): Char {
        val tabs = firstLine.count { it == '\t' }
        val commas = firstLine.count { it == ',' }
        return if (tabs > commas) '\t' else ','
    }

    private fun splitCsvRecords(text: String): List<String> =
        text.replace("\r\n", "\n").replace('\r', '\n').split('\n')

    private fun parseCsvLine(line: String, delimiter: Char): List<String> {
        val cells = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    cells += cur.toString().trim()
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
            i++
        }
        cells += cur.toString().trim()
        return cells
    }

    private fun parseSharedStringsXml(xml: String): List<String> {
        val siRegex = Regex("""<si\b[^>]*>(.*?)</si>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val tRegex = Regex("""<t\b[^>]*>(.*?)</t>""", setOf(RegexOption.DOT_MATCHES_ALL))
        return siRegex.findAll(xml).map { m ->
            tRegex.findAll(m.groupValues[1]).joinToString("") { unescapeXml(it.groupValues[1]) }
        }.toList()
    }

    private fun parseWorkbookSheetNames(xml: String): List<String> {
        val sheetRegex = Regex("""<sheet\b[^>]*\bname="([^"]*)"[^>]*/?>""", RegexOption.IGNORE_CASE)
        return sheetRegex.findAll(xml).map { unescapeXml(it.groupValues[1]) }.toList()
    }

    private fun parseWorksheetXml(xml: String, sharedStrings: List<String>): List<List<String>> {
        val rowRegex = Regex("""<row\b[^>]*>(.*?)</row>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val cellRegex = Regex("""<c\b([^>]*)>(.*?)</c>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val refRegex = Regex("""\br="([A-Z]+)\d+"""", RegexOption.IGNORE_CASE)
        val typeRegex = Regex("""\bt="([^"]+)"""", RegexOption.IGNORE_CASE)
        val valRegex = Regex("""<v\b[^>]*>(.*?)</v>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val tRegex = Regex("""<t\b[^>]*>(.*?)</t>""", setOf(RegexOption.DOT_MATCHES_ALL))

        val rows = mutableListOf<List<String>>()
        rowRegex.findAll(xml).forEach { rm ->
            val cellMap = LinkedHashMap<Int, String>()
            var seqCol = 0
            cellRegex.findAll(rm.groupValues[1]).forEach { cm ->
                val attrs = cm.groupValues[1]
                val inner = cm.groupValues[2]
                val colIdx = refRegex.find(attrs)?.groupValues?.get(1)?.let { lettersToColumnIndex(it) } ?: seqCol
                seqCol = colIdx + 1
                val cellType = typeRegex.find(attrs)?.groupValues?.get(1).orEmpty()
                val value = when (cellType) {
                    "s" -> {
                        val idx = valRegex.find(inner)?.groupValues?.get(1)?.trim()?.toIntOrNull() ?: -1
                        sharedStrings.getOrNull(idx).orEmpty()
                    }
                    "inlineStr" -> tRegex.findAll(inner).joinToString("") { unescapeXml(it.groupValues[1]) }
                    "str" -> unescapeXml(valRegex.find(inner)?.groupValues?.get(1).orEmpty())
                    else -> unescapeXml(valRegex.find(inner)?.groupValues?.get(1).orEmpty())
                }
                cellMap[colIdx] = value.trim()
            }
            if (cellMap.isNotEmpty()) {
                val maxCol = cellMap.keys.max()
                val rowList = (0..maxCol).map { c -> cellMap[c].orEmpty() }
                if (rowList.any { it.isNotBlank() }) rows += rowList
            }
        }
        return rows
    }

    internal fun columnIndexToLetters(index: Int): String {
        var n = index + 1
        val sb = StringBuilder()
        while (n > 0) {
            val rem = (n - 1) % 26
            sb.append(('A'.code + rem).toChar())
            n = (n - 1) / 26
        }
        return sb.reverse().toString()
    }

    internal fun lettersToColumnIndex(letters: String): Int {
        var acc = 0
        letters.uppercase().forEach { ch ->
            if (ch in 'A'..'Z') acc = acc * 26 + (ch - 'A' + 1)
        }
        return (acc - 1).coerceAtLeast(0)
    }

    private fun escapeCsvCell(s: String): String {
        val needQuote = s.contains(',') || s.contains('"') || s.contains('\n') || s.contains('\r')
        return if (needQuote) "\"${s.replace("\"", "\"\"")}\"" else s
    }

    private fun escapeXml(s: String): String =
        s.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private fun unescapeXml(s: String): String =
        s.replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")

    private fun formatNum(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else "%.2f".format(v)
}
