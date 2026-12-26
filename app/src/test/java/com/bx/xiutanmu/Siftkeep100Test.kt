package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.CellFormula
import com.bx.xiutanmu.core.ai.ContextSuggestionResolver
import com.bx.xiutanmu.core.ai.GeminiAdapterConfig
import com.bx.xiutanmu.core.ai.GeminiCapability
import com.bx.xiutanmu.core.ai.LibraryDocumentReader
import com.bx.xiutanmu.core.ai.MediaKnowledgeEngine
import com.bx.xiutanmu.core.ai.MediaStudioEngine
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.ai.SpreadsheetEngine
import com.bx.xiutanmu.core.ai.SuggestionActionStats
import com.bx.xiutanmu.core.ai.SuggestionUsageStore
import com.bx.xiutanmu.core.ai.SynthesisMode
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.LibraryFtsIndex
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.plugin.PluginCategory
import com.bx.xiutanmu.core.plugin.PluginRepository
import com.bx.xiutanmu.core.resolver.AuthorWorkItem
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.ui.library.DocxBlock
import com.bx.xiutanmu.ui.library.DocxXmlParser
import com.bx.xiutanmu.ui.mine.parseSimpleMarkdown
import com.bx.xiutanmu.ui.mine.sanitizeArchiveError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v1.0 核心模块纯 Kotlin 单元测试：带图步骤卡、跨库二次创作引用回跳、零服务器插件清单与 SHA-256 校验、Gemini 扩展位 */
class Siftkeep100Test {

    @Test
    fun videoStepCardAlignsFramesWithTranscriptAndExportsMarkdown() {
        val transcript = """
            [00:05] 第一步先准备所需材料并核对尺寸。
            [00:20] 第二步固定支架并检查水平仪。
            [00:45] 第三步通电测试运行效果。
        """.trimIndent()
        val steps = MediaStudioEngine.alignFramesWithTranscript(listOf(4, 18, 42), transcript)
        assertEquals(3, steps.size)
        assertTrue(steps[0].caption.contains("准备所需材料"))
        assertTrue(steps[1].caption.contains("固定支架"))
        assertTrue(steps[2].caption.contains("通电测试"))

        val md = MediaStudioEngine.exportStepCardMarkdown("家居改造.mp4", steps)
        assertTrue(md.contains("# 家居改造 · 带图步骤卡"))
        assertTrue(md.contains("`00:04`"))
        assertTrue(md.contains("`00:42`"))
    }

    @Test
    fun crossMediaSynthesisExtractsClickableVideoCitations() {
        val items = listOf(
            DownloadEntity(id = 12L, url = "", fileName = "架构复盘.mp4", mimeType = "video/mp4", kind = "VIDEO", status = "DONE"),
            DownloadEntity(id = 15L, url = "", fileName = "工具对比.mp4", mimeType = "video/mp4", kind = "VIDEO", status = "DONE"),
        )
        val kMap = mapOf(
            12L to MediaKnowledgeEntity(downloadId = 12L, transcript = "[01:25] 本地优先是核心原则。"),
            15L to MediaKnowledgeEntity(downloadId = 15L, transcript = "[02:10] 插件按需直连零服务器成本。"),
        )
        val prompt = MediaStudioEngine.buildCrossMediaPrompt(SynthesisMode.CSV_LEDGER, items, kMap)
        assertTrue(prompt.contains("CSV 台账"))
        assertTrue(prompt.contains("素材#12"))

        val aiOut = "核心共识是本地优先 [12@01:25]，并通过静态清单直连下载模型 [素材#15@02:10]。"
        val anchors = MediaStudioEngine.extractCitations(aiOut, items)
        assertEquals(2, anchors.size)
        assertEquals(12L, anchors[0].downloadId)
        assertEquals(85, anchors[0].timeSec)
        assertEquals(15L, anchors[1].downloadId)
        assertEquals(130, anchors[1].timeSec)
    }

    @Test
    fun staticPluginManifestParsesThreeCategoriesAndValidatesSha256() {
        val manifestFile = File("src/main/assets/plugins.json").takeIf { it.exists() }
            ?: File("app/src/main/assets/plugins.json")
        assertTrue("plugins.json must exist", manifestFile.exists())
        val specs = PluginRepository.parseManifestJson(manifestFile.readText(Charsets.UTF_8))
        val hands = specs.filter { it.category == PluginCategory.HANDS }
        val localAi = specs.filter { it.category == PluginCategory.LOCAL_AI }
        val cloud = specs.filter { it.category == PluginCategory.CLOUD }

        assertEquals(5, hands.size)
        assertEquals(12, localAi.size)
        assertTrue(cloud.any { it.id == "cloud_gemini_native" })

        val lightIds = localAi.filter { it.group == "LIGHT" }.map { it.id }.toSet()
        val advancedIds = localAi.filter { it.group == "ADVANCED" }.map { it.id }.toSet()
        val expectedLightIds = setOf(
            "silero-vad", "rapidocr-zh-lite", "sherpa-onnx-asr-zh",
            "bge-small-zh-embedding", "sherpa-onnx-tts-zh", "zh-text-normalizer",
        )
        assertEquals(expectedLightIds, lightIds)
        assertTrue(advancedIds.containsAll(setOf("local_whisper_tiny", "local_llm_3b_q4", "local_vlm_2b_flagship", "local_llm_7b_flagship", "local_llm_14b_ultra")))
        val expectedIds = lightIds + advancedIds

        // 动态剩余空间判定：71.7 GB 可用时任意插件（含 8.2 GB 进阶大模型）全部放行（无 1.0 GB 固定上限）
        val free71GbMb = 71_700L
        assertTrue(localAi.all { PluginRepository.checkDynamicStorage(free71GbMb, it.sizeMb).allowed })
        assertTrue(PluginRepository.checkDynamicStorage(free71GbMb, 8200).allowed)

        // 可用空间 < 插件包大小 × 2 + 500 MB 时精准拦截并计算差额
        val tightCheck = PluginRepository.checkDynamicStorage(freeStorageMb = 600L, pluginSizeMb = 180)
        assertFalse(tightCheck.allowed)
        assertEquals(860L, tightCheck.requiredMb)
        assertEquals(260L, tightCheck.deficitMb)
        assertTrue(tightCheck.errorMessage().contains("260 MB"))

        // 统计拆分：未安装插件时占用为 0 MB，旧版孤儿目录逐条可见且可一键清理
        val tempRoot = java.nio.file.Files.createTempDirectory("siftkeep_plugin_test").toFile()
        try {
            val orphanDir = File(tempRoot, "legacy-huge-llm").apply { mkdirs() }
            File(orphanDir, "model.gguf").writeBytes(ByteArray(4096))
            val partialDir = File(tempRoot, "silero-vad").apply { mkdirs() }
            File(partialDir, "silero.onnx.part").writeBytes(ByteArray(1024))
            val statsBefore = PluginRepository.computePluginStorageStats(tempRoot, expectedIds)
            assertEquals(0L, statsBefore.installedBytes)
            assertEquals(5120L, statsBefore.orphanCacheBytes)

            val orphans = PluginRepository.scanOrphanEntries(tempRoot, expectedIds)
            assertEquals(2, orphans.size)
            assertEquals("legacy-huge-llm", orphans[0].id)

            val freed = PluginRepository.deleteOrphanFiles(tempRoot, expectedIds)
            assertEquals(5120L, freed)
            val statsAfter = PluginRepository.computePluginStorageStats(tempRoot, expectedIds)
            assertEquals(0L, statsAfter.installedBytes)
            assertEquals(0L, statsAfter.orphanCacheBytes)
            assertTrue(PluginRepository.scanOrphanEntries(tempRoot, expectedIds).isEmpty())
        } finally {
            tempRoot.deleteRecursively()
        }

        assertTrue(PluginRepository.tierLabelForRam(8).contains("6–8 GB"))
        assertTrue(PluginRepository.tierLabelForRam(12).contains("12 GB+"))
        assertTrue(PluginRepository.tierLabelForRam(16).contains("16–24 GB"))
        assertEquals(12, PluginRepository.effectiveTierGbForRawRam(10.8))
        assertEquals(12, PluginRepository.effectiveTierGbForRawRam(11.1))
        assertEquals(16, PluginRepository.effectiveTierGbForRawRam(14.8))
        assertEquals(6, PluginRepository.effectiveTierGbForRawRam(7.2))
        assertTrue(localAi.filter { it.ready && !it.builtin }.all { it.downloadUrl.startsWith("https://") })
        assertEquals("内置工具", PluginCategory.HANDS.label)
        assertEquals("离线模型", PluginCategory.LOCAL_AI.label)
        assertEquals("云端服务", PluginCategory.CLOUD.label)
        assertTrue(PluginRepository.sanitizeUrlForDiagnostic("https://hf-mirror.com/csukuangfj/vad/resolve/main/silero_vad.onnx?token=abc").endsWith("silero_vad.onnx"))
        assertEquals(8, com.bx.xiutanmu.ui.mine.ComplianceNotices.FULL_CLAUSES.size)

        val fakeHash = "a".repeat(64)
        assertTrue(PluginRepository.verifySha256(fakeHash, fakeHash.uppercase()))
        assertFalse(PluginRepository.verifySha256(fakeHash, "b".repeat(64)))
        assertFalse(PluginRepository.verifySha256("verify_on_download", fakeHash))
        assertTrue(PluginRepository.verifySha256("builtin", fakeHash))

        // 大模型断点续传：Content-Range 总长解析与提前断流截断检测
        assertEquals(1117320736L, PluginRepository.parseTotalBytesFromContentRange("bytes 1024-2047/1117320736"))
        assertEquals(1117320736L, PluginRepository.parseTotalBytesFromContentRange("bytes */1117320736"))
        assertEquals(-1L, PluginRepository.parseTotalBytesFromContentRange(null))
        assertTrue(PluginRepository.isTruncatedTransfer(writtenBytes = 1110000000L, expectedTotalBytes = 1117320736L))
        assertFalse(PluginRepository.isTruncatedTransfer(writtenBytes = 1117320736L, expectedTotalBytes = 1117320736L))
        assertFalse(PluginRepository.isTruncatedTransfer(writtenBytes = 1024L, expectedTotalBytes = -1L))

        // 足迹页与分享长图去扩展名校验
        assertEquals("语音 261225_104227", com.bx.xiutanmu.core.echo.DailyEchoRepository.stripFileExtension("语音 261225_104227.m4a"))
        assertEquals("示例视频", com.bx.xiutanmu.core.echo.DailyEchoRepository.stripFileExtension("示例视频.MP4"))
        assertEquals("研究报告 v1.0", com.bx.xiutanmu.core.echo.DailyEchoRepository.stripFileExtension("研究报告 v1.0.pdf"))
        assertEquals("纯标题无后缀", com.bx.xiutanmu.core.echo.DailyEchoRepository.stripFileExtension("纯标题无后缀"))
    }

    @Test
    fun geminiNativeAdapterSlotBuildsEndpoint() {
        assertEquals(5, GeminiCapability.entries.size)
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent",
            GeminiAdapterConfig.buildGenerateContentUrl(),
        )
    }

    @Test
    fun aiToolDefinitionsExposeLatestVideoPreviewAndEnqueue() {
        val defs = SiftkeepToolExecutor.toolDefinitionsJson()
        val names = (0 until defs.length()).mapNotNull { idx ->
            defs.optJSONObject(idx)?.optJSONObject("function")?.optString("name")
        }.toSet()
        assertTrue(names.contains("open_site_search"))
        assertTrue(names.contains("preview_latest_video"))
        assertTrue(names.contains("preview_video"))
        assertTrue(names.contains("enqueue_media_url"))
    }

    @Test
    fun searchKeywordCleanerAndFuzzyMatcherWorkAsExpected() {
        assertEquals("弹簧会长", SiftkeepToolExecutor.cleanSearchKeyword("弹簧会长 阿破组"))
        assertEquals("弹簧会长", SiftkeepToolExecutor.cleanSearchKeyword("帮我搜一下弹簧会长 UP主 的主页"))
        assertEquals("影视飓风", SiftkeepToolExecutor.cleanSearchKeyword("那个人 影视飓风 博主 老师"))

        val videos = listOf(
            AuthorWorkItem(id = "BV1a", title = "深度放松：睡前催眠引导 30 分钟", url = "https://www.bilibili.com/video/BV1a"),
            AuthorWorkItem(id = "BV1b", title = "日常杂谈与问答", url = "https://www.bilibili.com/video/BV1b"),
        )
        val matched = SiftkeepToolExecutor.matchVideoByKeyword(videos, "催眠引导")
        assertNotNull(matched)
        assertEquals("BV1a", matched!!.id)

        assertTrue(YtDlpBridge.isBareVideoIdTitle("BV1Va411579s"))
        assertTrue(YtDlpBridge.isBareVideoIdTitle("BV1Va411579s.mp4"))
        assertTrue(YtDlpBridge.isBareVideoIdTitle(""))
        assertFalse(YtDlpBridge.isBareVideoIdTitle("深度放松：睡前催眠引导"))
    }

    @Test
    fun aiToolFallbackReplyCoversPreviewEnqueueAndSearch() {
        val previewOk = AiAssistantClient.buildToolFallbackReply(
            fnName = "preview_latest_video",
            fnArgsJson = "{}",
            resultJson = """{"ok":true,"title":"第 12 期复盘","duration":"08:32","url":"https://www.bilibili.com/video/BV1xx"}""",
            isEn = false,
        )
        assertNotNull(previewOk)
        assertTrue(previewOk!!.contains("第 12 期复盘"))
        assertTrue(previewOk.contains("08:32"))
        assertTrue(previewOk.contains("确认保存"))

        val enqueueOk = AiAssistantClient.buildToolFallbackReply(
            fnName = "enqueue_media_url",
            fnArgsJson = """{"url":"https://www.bilibili.com/video/BV1xx","title":"第 12 期复盘"}""",
            resultJson = """{"ok":true,"title":"第 12 期复盘"}""",
            isEn = false,
        )
        assertNotNull(enqueueOk)
        assertTrue(enqueueOk!!.contains("第 12 期复盘"))

        val searchOk = AiAssistantClient.buildToolFallbackReply(
            fnName = "open_site_search",
            fnArgsJson = """{"site":"bilibili","keyword":"测试作者"}""",
            resultJson = """{"ok":true,"site":"bilibili"}""",
            isEn = false,
        )
        assertNotNull(searchOk)
        assertTrue(searchOk!!.contains("测试作者"))
    }

    @Test
    fun webDavArchiveErrorSanitizerDistinguishesWifiSkipFromRealErrors() {
        assertEquals("已按设置跳过（仅 Wi-Fi）", sanitizeArchiveError("已按设置跳过（仅 Wi-Fi）"))
        assertEquals(
            "远端文件暂时被锁定（HTTP 423），请稍后重试或确认 NAS 未占用该文件",
            sanitizeArchiveError("WebDAV 上传失败（HTTP 423）"),
        )
        assertTrue(sanitizeArchiveError("WebDAV 鉴权失败（HTTP 401）").contains("401/403"))
        assertTrue(sanitizeArchiveError("WebDAV 目标目录不存在（HTTP 404）").contains("404/409"))
        assertTrue(sanitizeArchiveError("SocketTimeoutException: timeout").contains("超时"))
        val sanitized = sanitizeArchiveError("Failed to connect with Basic dXNlcjpwYXNz")
        assertFalse(sanitized.contains("dXNlcjpwYXNz"))
        assertFalse(sanitized.contains("Wi-Fi"))
    }

    @Test
    fun librarySearchIndexUsesStandardTableAndExtractsLocations() {
        // 严禁依赖系统 SQLite 可选扩展模块，确保全机型 v6 -> v7 迁移永不崩溃
        assertFalse(LibraryFtsIndex.CREATE_TABLE_SQL.contains("fts5", ignoreCase = true))
        assertTrue(LibraryFtsIndex.CREATE_TABLE_SQL.contains("library_search_index"))
        assertTrue(LibraryFtsIndex.CREATE_TABLE_SQL.contains("item_id"))
        assertTrue(LibraryFtsIndex.CREATE_TABLE_SQL.contains("body_text"))
        assertTrue(LibraryFtsIndex.CREATE_TABLE_SQL.contains("locator"))

        val terms = LibraryFtsIndex.tokenizeQueryTerms("架构复盘 关键步骤")
        assertTrue(terms.contains("架构复盘"))
        val likePatterns = LibraryFtsIndex.buildLikePatterns(terms)
        assertTrue(likePatterns.any { it == "%架构复盘%" })

        val pdfBody = "[第 1 页]\n前言说明\n\n[第 3 页]\n这里是架构复盘的核心步骤总结。"
        val (pdfSnippet, pdfLoc) = LibraryFtsIndex.extractSnippetWithLocation(pdfBody, listOf("架构复盘"))
        assertTrue(pdfSnippet.contains("架构复盘"))
        assertEquals("第 3 页", pdfLoc)

        val transcriptBody = "[00:10] 开场\n[04:15] 这里讲解关键步骤的落地方法。"
        val (trSnippet, trLoc) = LibraryFtsIndex.extractSnippetWithLocation(transcriptBody, listOf("关键步骤"))
        assertTrue(trSnippet.contains("关键步骤"))
        assertEquals("04:15", trLoc)
    }

    @Test
    fun libraryDocumentReaderExtractsDocxAndPaginatesPlainText() {
        val xml = "<w:document><w:body><w:p><w:r><w:t>第一段正文</w:t></w:r></w:p><w:p><w:r><w:t>第二段要点 &amp; 结论</w:t></w:r></w:p></w:body></w:document>"
        val plain = LibraryDocumentReader.extractPlainTextFromDocxXml(xml)
        assertTrue(plain.contains("第一段正文"))
        assertTrue(plain.contains("第二段要点 & 结论"))

        val paged = LibraryDocumentReader.paginatePlainText("A".repeat(5200), "txt", 1, 2)
        assertEquals(3, paged.totalPages)
        assertTrue(paged.text.contains("[第 1 页]"))
        assertTrue(paged.text.contains("[第 2 页]"))
    }

    @Test
    fun longAudioTranscriptTimestampShifterAccumulatesChunkOffsets() {
        val shifted = MediaKnowledgeEngine.shiftTranscriptTimestamps("[00:35] 第二段开始讲解\n[02:10] 总结要点", 240)
        assertTrue(shifted.contains("[04:35]"))
        assertTrue(shifted.contains("[06:10]"))

        val noStamp = MediaKnowledgeEngine.shiftTranscriptTimestamps("没有自带时间戳的纯文本", 480)
        assertTrue(noStamp.startsWith("[08:00]"))
    }

    @Test
    fun simpleMarkdownRendererStripsHeadingHashesAndSilentShieldProtectsMedia() {
        val rendered = parseSimpleMarkdown("### 核心要点\n- **重点**内容")
        assertFalse(rendered.text.contains("###"))
        assertFalse(rendered.text.contains("**"))
        assertTrue(rendered.text.contains("核心要点"))

        assertTrue(BrowserController.SILENT_SHIELD_OBSERVER_JS.contains("overflow"))
        assertTrue(BrowserController.SILENT_SHIELD_OBSERVER_JS.contains("input[type=\"password\"]"))
        assertTrue(BrowserController.SILENT_SHIELD_OBSERVER_JS.contains("video"))
    }

    @Test
    fun transcriptQualityGuardAndDocxStructuredParserWork() {
        // 1:44 (104s) 录音只转出 "[00:00] 嗯" 必须被质量守卫拦截且不得判为有效已转写缓存
        assertTrue(MediaKnowledgeEngine.isLowQualityTranscript("[00:00] 嗯", 104L))
        assertFalse(MediaKnowledgeEngine.hasValidTranscript("[00:00] 嗯", 104L))
        assertTrue(MediaKnowledgeEngine.isLowQualityTranscript("   [00:00] 啊，嗯。 ", 60L))
        assertFalse(MediaKnowledgeEngine.isLowQualityTranscript("[00:05] 今天我们来复盘整个项目的核心架构设计。", 104L))
        assertTrue(MediaKnowledgeEngine.hasValidTranscript("[00:05] 今天我们来复盘整个项目的核心架构设计。", 104L))
        assertEquals("OFFLINE_NO_PLUGIN", MediaKnowledgeEngine.REASON_OFFLINE_NO_PLUGIN)
        assertEquals("EMPTY_SPEECH", MediaKnowledgeEngine.REASON_EMPTY_SPEECH)

        val docxXml = """
            <w:document><w:body>
              <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>第一章 概览</w:t></w:r></w:p>
              <w:p><w:r><w:t>这是正文段落内容。</w:t></w:r></w:p>
              <w:tbl><w:tr><w:tc><w:p><w:r><w:t>项目</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>状态</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
            </w:body></w:document>
        """.trimIndent()
        val blocks = DocxXmlParser.parseDocumentXml(docxXml)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is DocxBlock.Heading)
        assertTrue(blocks[1] is DocxBlock.Paragraph)
        assertTrue(blocks[2] is DocxBlock.Table)
        val anchored = DocxXmlParser.toAnchoredPlainText(blocks)
        assertTrue(anchored.contains("[§1]"))
        assertTrue(anchored.contains("项目 | 状态"))
    }

    @Test
    fun spreadsheetEngineGeneratesAndParsesXlsxAndCsvRoundTrip() {
        val headers = listOf("品项", "单价", "数量")
        val rows = listOf(
            listOf("苹果", "12.5", "4"),
            listOf("香蕉", "8", "6"),
            listOf("橙子", "15", "2"),
        )
        val xlsxBytes = SpreadsheetEngine.generateXlsxBytes(
            headers = headers,
            rows = rows,
            sheetName = "采购清单",
            formulas = listOf(CellFormula("B5", "SUM(B2:B4)")),
        )
        assertTrue(xlsxBytes.size > 200)
        val parsedSheets = SpreadsheetEngine.parseXlsxStream(xlsxBytes.inputStream())
        assertEquals(1, parsedSheets.size)
        assertEquals("采购清单", parsedSheets[0].name)
        assertEquals(headers, parsedSheets[0].headers)
        assertEquals("苹果", parsedSheets[0].rows[0][0])
        assertEquals("12.5", parsedSheets[0].rows[0][1])

        val stats = SpreadsheetEngine.computeNumericStats(parsedSheets[0])
        assertTrue(stats.any { it.columnName == "单价" && it.count == 3 && it.max == 15.0 })

        val csvBytes = SpreadsheetEngine.generateCsvBytes(headers, rows)
        val csvSheet = SpreadsheetEngine.parseCsvBytes(csvBytes, sheetName = "清单")
        assertEquals(headers, csvSheet.headers)
        assertEquals(3, csvSheet.totalRowCount)
        assertEquals("香蕉", csvSheet.rows[1][0])

        val aiText = SpreadsheetEngine.formatSheetsForAi(parsedSheets)
        assertTrue(aiText.contains("采购清单"))
        assertTrue(aiText.contains("数值列基础统计"))
    }

    @Test
    fun companionDaysIncrementsAcrossMidnightAndFallsBackToInstallTime() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        // 2026-12-24 23:55:00 安装，次日 2026-12-25 即使不足 24 小时也应算第 2 天
        val installMs = java.time.ZonedDateTime.of(2026, 12, 24, 23, 55, 0, 0, zone).toInstant().toEpochMilli()
        val today = java.time.LocalDate.of(2026, 12, 25)

        val daysAcrossMidnight = com.bx.xiutanmu.core.echo.DailyEchoRepository.computeCompanionDays(
            firstLaunchMs = installMs,
            packageFirstInstallMs = 0L,
            today = today,
            zoneId = zone,
        )
        assertEquals(2L, daysAcrossMidnight)

        // 覆盖安装导致 firstLaunchMs 晚于真实安装时间时，应以更早的 packageFirstInstallMs 兜底不归零
        val earlierInstallMs = java.time.ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, zone).toInstant().toEpochMilli()
        val daysWithFallback = com.bx.xiutanmu.core.echo.DailyEchoRepository.computeCompanionDays(
            firstLaunchMs = installMs,
            packageFirstInstallMs = earlierInstallMs,
            today = today,
            zoneId = zone,
        )
        assertEquals(6L, daysWithFallback)
    }

    @Test
    fun dailyEchoAggregatesLocalStatsAccurately() {
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val ts1 = java.time.ZonedDateTime.of(2026, 12, 24, 9, 30, 0, 0, zone).toInstant().toEpochMilli()
        val ts2 = java.time.ZonedDateTime.of(2026, 12, 24, 22, 45, 0, 0, zone).toInstant().toEpochMilli()
        val logs = listOf(
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 1L, itemType = "video", title = "架构设计课",
                action = "play", durationSeconds = 1200, activeHour = 9, timestamp = ts1,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 1L, itemType = "video", title = "架构设计课",
                action = "play", durationSeconds = 600, activeHour = 22, timestamp = ts2,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 2L, itemType = "audio", title = "播客录音",
                action = "summary", durationSeconds = 300, activeHour = 14, timestamp = ts1,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 3L, itemType = "note", title = "会议纪要",
                action = "note_created", durationSeconds = 0, activeHour = 15, timestamp = ts1,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 0L, itemType = "shield", title = "",
                action = "muted", durationSeconds = 0, activeHour = 16, timestamp = ts1, mutedPopupsCount = 7,
            ),
        )
        val stats = com.bx.xiutanmu.core.echo.DailyEchoRepository.aggregateStats(
            range = com.bx.xiutanmu.core.echo.EchoRange.YESTERDAY,
            startDate = "2026-12-24",
            endDate = "2026-12-24",
            records = logs,
            zoneId = zone,
        )
        assertEquals(2100L, stats.totalDurationSeconds)
        assertEquals(2, stats.videoCount)
        assertEquals(1, stats.audioCount)
        assertEquals(1, stats.noteCount)
        assertEquals(1, stats.aiActionCount)
        assertEquals(7, stats.mutedPopupsCount)
        assertEquals("架构设计课", stats.topReplayedTitle)
        assertEquals(2, stats.topReplayedCount)
        assertEquals("22:45", stats.latestActiveTime)
    }

    @Test
    fun xlsxExportIncludesBoldHeaderStyleAndAutoCols() {
        val bytes = SpreadsheetEngine.generateXlsxBytes(
            headers = listOf("项目名称", "预算金额"),
            rows = listOf(listOf("核心架构升级", "12800")),
            sheetName = "预算",
        )
        var sheetXml = ""
        var stylesXml = ""
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val text = zis.readBytes().toString(Charsets.UTF_8)
                if (entry.name == "xl/worksheets/sheet1.xml") sheetXml = text
                if (entry.name == "xl/styles.xml") stylesXml = text
            }
        }
        assertTrue(sheetXml.contains("<cols>"))
        assertTrue(sheetXml.contains("customWidth=\"1\""))
        assertTrue(sheetXml.contains("s=\"1\""))
        assertTrue(stylesXml.contains("<b/>"))
    }

    @Test
    fun mirrorSpiritStatePriorityAndAppearanceDefaults() {
        // 加密保险箱硬红线：无论其他状态为何，保险箱内永远完全静默暗态
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.VAULT_SILENT,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(
                inVault = true,
                listening = true,
                thinking = true,
                happyPulse = true,
                playing = true,
            ),
        )
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.LISTENING,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(listening = true, playing = true),
        )
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.THINKING,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(thinking = true, playing = true),
        )
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.HAPPY,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(happyPulse = true, playing = true),
        )
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.OFFLINE_QUIET,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(offlineOrQuiet = true),
        )
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.PLAYING,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(playing = true),
        )
        assertEquals(
            com.bx.xiutanmu.ui.common.MirrorSpiritMood.IDLE,
            com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.resolve(),
        )
        assertEquals(6, com.bx.xiutanmu.ui.components.MascotState.entries.size)
    }

    @Test
    fun localBackupZipRoundTripRejectsSensitiveKeysAndValidatesSchema() {
        val sampleJson = """
            {
              "schema": "siftkeep_backup_v1",
              "exportedAt": 1766640000000,
              "library": [{"id": 1, "fileName": "复盘笔记.md"}],
              "playlists": [{"id": 1, "name": "通勤听单"}],
              "aiMemories": [{"category": "偏好", "title": "风格", "content": "简洁直接"}],
              "bookmarks": [{"title": "示例", "url": "https://example.com"}],
              "dailyActivities": [{"date": "2026-12-24", "title": "复盘笔记.md", "action": "read"}]
            }
        """.trimIndent()
        val zipBytes = com.bx.xiutanmu.core.backup.LocalBackupEngine.packJsonToZip(sampleJson)
        val summary = com.bx.xiutanmu.core.backup.LocalBackupEngine.inspectBackupZip(zipBytes).getOrThrow()
        assertEquals(1, summary.libraryCount)
        assertEquals(1, summary.playlistCount)
        assertEquals(1, summary.memoryCount)
        assertEquals(1, summary.bookmarkCount)
        assertEquals(1, summary.activityCount)

        // 含明文敏感字段（apiKey / cookies）的非法备份必须拒绝导入
        val dirtyJson = """{"schema":"siftkeep_backup_v1","apiKey":"sk-secret"}"""
        val dirtyZip = com.bx.xiutanmu.core.backup.LocalBackupEngine.packJsonToZip(dirtyJson)
        assertTrue(com.bx.xiutanmu.core.backup.LocalBackupEngine.inspectBackupZip(dirtyZip).isFailure)

        // 锁屏快进/快退步长应锁定为 15 秒
        assertEquals(15_000L, com.bx.xiutanmu.core.audio.AudioPlaybackService.SEEK_STEP_MS)
    }

    @Test
    fun codeReviewHardeningAssertionsPass() {
        // 1. PluginRepository.verifySha256 严禁静默放行空期望值、verify_on_download 占位符或非 64 位十六进制摘要
        val validHex = "a".repeat(64)
        assertFalse(PluginRepository.verifySha256("", validHex))
        assertFalse(PluginRepository.verifySha256("   ", validHex))
        assertFalse(PluginRepository.verifySha256("verify_on_download", "z".repeat(64)))
        assertFalse(PluginRepository.verifySha256("verify_on_download", validHex))
        assertTrue(PluginRepository.verifySha256("builtin", validHex))
        val pluginsRaw = java.io.File("src/main/assets/plugins.json").readText(Charsets.UTF_8)
        assertFalse("plugins.json 不得残留 verify_on_download 占位符", pluginsRaw.contains("verify_on_download"))

        // 2. MediaKnowledgeEngine 断网异常识别（UnknownHostException / ConnectException）
        assertTrue(MediaKnowledgeEngine.isOfflineNetworkError(java.net.UnknownHostException("no dns")))
        assertTrue(MediaKnowledgeEngine.isOfflineNetworkError(RuntimeException(java.net.ConnectException("refused"))))
        assertFalse(MediaKnowledgeEngine.isOfflineNetworkError(IllegalStateException("http 500")))

        // 3. 澄镜小灵深夜静音时段判定
        assertTrue(com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.isQuietHour(23))
        assertTrue(com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.isQuietHour(6))
        assertFalse(com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver.isQuietHour(10))

        // 4. DailyEchoRepository 按 itemId 聚合回放：同一 itemId 改名仍合并计数，不同 itemId 重名不误合并
        val logs = listOf(
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 10L, itemType = "audio", title = "旧标题",
                action = "play", durationSeconds = 120, activeHour = 9, timestamp = 1000L,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 10L, itemType = "audio", title = "改名后新标题",
                action = "play", durationSeconds = 120, activeHour = 10, timestamp = 2000L,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 20L, itemType = "audio", title = "同名录音",
                action = "play", durationSeconds = 60, activeHour = 11, timestamp = 3000L,
            ),
            com.bx.xiutanmu.core.database.DailyActivityEntity(
                date = "2026-12-24", itemId = 21L, itemType = "audio", title = "同名录音",
                action = "play", durationSeconds = 60, activeHour = 12, timestamp = 4000L,
            ),
        )
        val stats = com.bx.xiutanmu.core.echo.DailyEchoRepository.aggregateStats(
            range = com.bx.xiutanmu.core.echo.EchoRange.YESTERDAY,
            startDate = "2026-12-24",
            endDate = "2026-12-24",
            records = logs,
        )
        assertEquals(2, stats.topReplayedCount)
        assertEquals("改名后新标题", stats.topReplayedTitle)
    }

    @Test
    fun proactiveBubbleCooldownAndEdgeSnapBoundsWork() {
        val tracker = com.bx.xiutanmu.ui.common.ProactiveBubbleTracker(cooldownMs = 24L * 3600_000L)
        val t0 = 1_766_640_000_000L

        // 保险箱硬隔离：任何时候绝不弹出主动气泡
        assertFalse(tracker.canShow("download_done", 99L, inVault = true, nowMs = t0))
        // 正常首次允许弹出，同屏弹出一次后不再重复打扰
        assertTrue(tracker.canShow("download_done", 99L, inVault = false, nowMs = t0))
        tracker.markShown()
        assertFalse(tracker.canShow("download_done", 100L, inVault = false, nowMs = t0))

        // 切屏重置单屏计数，但被关闭过的 (triggerType, itemId) 24 小时内不再重复弹出
        tracker.markDismissed("download_done", 99L, nowMs = t0)
        tracker.onScreenChanged()
        assertFalse(tracker.canShow("download_done", 99L, inVault = false, nowMs = t0 + 3_600_000L))
        assertTrue(tracker.canShow("download_done", 99L, inVault = false, nowMs = t0 + 25L * 3_600_000L))

        // 边缘磁吸：安全边距 >= 10dp（12dp）
        assertTrue(com.bx.xiutanmu.ui.common.FloatingOrbPhysics.EDGE_MARGIN_DP >= 10f)
        val (leftX, isRight1) = com.bx.xiutanmu.ui.common.FloatingOrbPhysics.snapTargetX(
            currentX = 120f, orbPx = 156f, containerWidthPx = 1080f, marginPx = 36f,
        )
        assertFalse(isRight1)
        assertEquals(36f, leftX)
        val (rightX, isRight2) = com.bx.xiutanmu.ui.common.FloatingOrbPhysics.snapTargetX(
            currentX = 720f, orbPx = 156f, containerWidthPx = 1080f, marginPx = 36f,
        )
        assertTrue(isRight2)
        assertEquals(1080f - 156f - 36f, rightX)
    }

    @Test
    fun localSpiritEngineProactiveRulesAndZeroAiIntentsWork() {
        val nowMs = java.time.ZonedDateTime.of(2026, 12, 25, 23, 10, 0, 0, java.time.ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val tracker = com.bx.xiutanmu.ui.common.ProactiveBubbleTracker()

        // 1. 续看/续听接力：进度 50% 且距今 8 小时
        val resumeRec = DownloadEntity(
            id = 51L, url = "", fileName = "架构精讲.mp4", mimeType = "video/mp4",
            kind = "VIDEO", status = "DONE", durationMs = 600_000L, lastPositionMs = 171_000L,
            lastPlayedAt = nowMs - 8L * 3600_000L,
        )
        // 保险箱会话态必须硬隔离返回 null
        val vaultBlocked = com.bx.xiutanmu.core.spirit.LocalSpiritEngine.selectBestProactiveBubble(
            records = listOf(resumeRec), memories = emptyList(), recentActivities = emptyList(),
            orphanCacheBytes = 10_000_000L, firstLaunchAtMs = 0L, lastBackupAtMs = 0L,
            inVault = true, tracker = tracker, nowMs = nowMs, zoneId = zone,
        )
        assertEquals(null, vaultBlocked)

        val resumeBubble = com.bx.xiutanmu.core.spirit.LocalSpiritEngine.selectBestProactiveBubble(
            records = listOf(resumeRec), memories = emptyList(), recentActivities = emptyList(),
            orphanCacheBytes = 0L, firstLaunchAtMs = 0L, lastBackupAtMs = 0L,
            inVault = false, tracker = tracker, nowMs = nowMs, zoneId = zone,
        )
        assertNotNull(resumeBubble)
        assertEquals("resume_relay", resumeBubble!!.triggerType)
        assertTrue(resumeBubble.message.contains("02:51"))

        // 2. 本地记忆关键词呼应（过滤停用词，命中项目名「澄镜」）
        val memories = listOf(
            com.bx.xiutanmu.core.database.AiMemoryEntity(category = "偏好", title = "澄镜发版", content = "重点关注离线体验", enabled = true),
        )
        val matched = com.bx.xiutanmu.core.spirit.LocalSpiritEngine.findMatchingMemoryKeyword("澄镜发版复盘记录.pdf", memories)
        assertEquals("澄镜发版", matched)

        // 3. 零 AI 确定性快捷意图解析（0 网络、0 Token）
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.SearchLibrary("蓝牙"),
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("搜 蓝牙"),
        )
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.SeekBy(15),
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("快进 15 秒"),
        )
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.SleepTimer(30),
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("睡眠定时 30 分钟"),
        )
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.SaveNote("今晚整理备份"),
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("存笔记：今晚整理备份"),
        )
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.ShowYesterdayEcho,
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("昨日回响"),
        )
        assertEquals(
            "学习离线语音转写",
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.convertTraditionalToSimplified("學習離線語音轉寫"),
        )
        assertEquals(
            "你好，世界！",
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.cleanPunctuationLocal("你好 ,  世界!!"),
        )
        // 明确要求保存/下载/总结的 URL 指令绝不被本地 OpenSharedUrl 截胡
        assertEquals(
            null,
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("确定保存：《黄山小桥》，链接：https://www.douyin.com/video/123456"),
        )
        assertEquals(
            null,
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("帮我总结一下 https://example.com/article"),
        )
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.OpenSharedUrl("https://www.douyin.com/video/123456"),
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent("看看这条分享 https://www.douyin.com/video/123456"),
        )
    }

    @Test
    fun browserPageLinksParserExtractsCardDurationToSeconds() {
        assertEquals(10L, com.bx.xiutanmu.core.browser.BrowserController.parseDurationLabelToSec("00:10"))
        assertEquals(653L, com.bx.xiutanmu.core.browser.BrowserController.parseDurationLabelToSec("10:53"))
        assertEquals(3735L, com.bx.xiutanmu.core.browser.BrowserController.parseDurationLabelToSec("1:02:15"))
        assertEquals(null, com.bx.xiutanmu.core.browser.BrowserController.parseDurationLabelToSec("00:00"))
        assertEquals(null, com.bx.xiutanmu.core.browser.BrowserController.parseDurationLabelToSec("99:99"))

        val parsed = com.bx.xiutanmu.core.browser.BrowserController.parsePageLinksJson(
            """{"creators":[],"videos":[{"title":"开年春天还要来这座小桥","url":"https://www.douyin.com/video/7722751093252643835","cover":"https://example.com/c.jpg","duration":"00:10"}]}""",
        )
        assertEquals(1, parsed.videos.size)
        assertEquals(10L, parsed.videos[0].durationSec)
    }

    @Test
    fun contextSuggestionResolverEnforcesThreeSlotsZeroPersonaDecayAndVaultIsolation() {
        val nowMs = 1_798_000_000_000L

        // 1. 统计序列化往返无损，仅保存 actionId 与数值，无任何标题正文
        val rawStats = mapOf(
            ContextSuggestionResolver.ACTION_QUICK_NOTE to SuggestionActionStats(
                actionId = ContextSuggestionResolver.ACTION_QUICK_NOTE,
                clickCount = 4,
                impressionCount = 9,
                consecutiveSkips = 0,
                lastUsedAtMs = nowMs - 3600_000L,
            ),
        )
        val restored = SuggestionUsageStore.parseStatsJson(SuggestionUsageStore.serializeStatsJson(rawStats))
        assertEquals(4, restored[ContextSuggestionResolver.ACTION_QUICK_NOTE]?.clickCount)
        assertEquals(9, restored[ContextSuggestionResolver.ACTION_QUICK_NOTE]?.impressionCount)

        // 2. 零人设冷启动：夜间 23:00 无历史时严禁强塞睡眠定时或未用过的转写
        val (_, coldNight) = ContextSuggestionResolver.resolve(
            browserActive = false,
            browserUrl = "",
            browserTitle = "",
            recentItem = null,
            usageStats = emptyMap(),
            hasAiKey = false,
            nowMs = nowMs,
            currentHour = 23,
        )
        assertEquals(3, coldNight.size)
        assertEquals(3, coldNight.map { it.actionId }.toSet().size)
        assertFalse(coldNight.any { it.actionId == ContextSuggestionResolver.ACTION_SLEEP_TIMER })
        // 零 Key 模式下每一条建议均可被本地引擎直接解析执行
        coldNight.forEach { s ->
            assertNotNull("零 Key 建议应可本地执行: ${s.label} -> ${s.prompt}", com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent(s.prompt))
        }

        // 3. 失败任务最高优占槽位 1 + 用户真实用过睡眠定时后，夜间 23:00 才出现睡眠定时
        val failedRec = DownloadEntity(
            id = 88L, url = "https://example.com/a.mp4", fileName = "测试视频.mp4",
            mimeType = "video/mp4", kind = "VIDEO", status = "FAILED", createdAt = nowMs - 1000L,
        )
        val nightHabitStats = mapOf(
            ContextSuggestionResolver.ACTION_YESTERDAY_ECHO to SuggestionActionStats(
                actionId = ContextSuggestionResolver.ACTION_YESTERDAY_ECHO,
                clickCount = 6, impressionCount = 10, consecutiveSkips = 0, lastUsedAtMs = nowMs - 1000L,
            ),
            ContextSuggestionResolver.ACTION_SLEEP_TIMER to SuggestionActionStats(
                actionId = ContextSuggestionResolver.ACTION_SLEEP_TIMER,
                clickCount = 2, impressionCount = 3, consecutiveSkips = 0, lastUsedAtMs = nowMs - 86_400_000L,
            ),
        )
        val (failedKind, failedChips) = ContextSuggestionResolver.resolve(
            browserActive = false,
            browserUrl = "",
            browserTitle = "",
            recentItem = null,
            libraryRecords = listOf(failedRec),
            usageStats = nightHabitStats,
            hasAiKey = false,
            nowMs = nowMs,
            currentHour = 23,
        )
        assertEquals(ContextSuggestionResolver.SceneKind.FAILED_TASKS, failedKind)
        assertEquals(ContextSuggestionResolver.ACTION_FAILED_TASKS, failedChips[0].actionId)
        assertEquals(ContextSuggestionResolver.ACTION_YESTERDAY_ECHO, failedChips[1].actionId)
        assertEquals(ContextSuggestionResolver.ACTION_SLEEP_TIMER, failedChips[2].actionId)
        assertEquals(
            com.bx.xiutanmu.core.spirit.LocalQuickIntent.InspectFailedTasks,
            com.bx.xiutanmu.core.spirit.LocalSpiritEngine.parseQuickIntent(failedChips[0].prompt),
        )

        // 4. 连续 5 次未点击自动降权衰减
        val freshScore = ContextSuggestionResolver.computeHabitScore(
            SuggestionActionStats(ContextSuggestionResolver.ACTION_SLEEP_TIMER, clickCount = 3, consecutiveSkips = 0, lastUsedAtMs = nowMs),
            nowMs,
        )
        val decayedScore = ContextSuggestionResolver.computeHabitScore(
            SuggestionActionStats(ContextSuggestionResolver.ACTION_SLEEP_TIMER, clickCount = 3, consecutiveSkips = 5, lastUsedAtMs = nowMs),
            nowMs,
        )
        assertTrue(decayedScore <= freshScore * 0.26)
        assertTrue(
            ContextSuggestionResolver.isDecayed(
                ContextSuggestionResolver.ACTION_SLEEP_TIMER,
                mapOf(ContextSuggestionResolver.ACTION_SLEEP_TIMER to SuggestionActionStats(ContextSuggestionResolver.ACTION_SLEEP_TIMER, clickCount = 3, consecutiveSkips = 5)),
            ),
        )

        // 5. 保险箱物理隔离：路径含 /vault/ 的失败任务或未转写音频绝不参与生成
        val vaultAudio = DownloadEntity(
            id = 99L, url = "", fileName = "私密录音.m4a", mimeType = "audio/mp4",
            kind = "AUDIO", status = "FAILED", contentUri = "file:///data/user/0/com.bx.xiutanmu/files/vault/99.enc",
            createdAt = nowMs - 1000L,
        )
        val (vaultSafeKind, vaultSafeChips) = ContextSuggestionResolver.resolve(
            browserActive = false,
            browserUrl = "",
            browserTitle = "",
            recentItem = vaultAudio,
            libraryRecords = listOf(vaultAudio),
            inVault = false,
            usageStats = emptyMap(),
            nowMs = nowMs,
        )
        assertEquals(ContextSuggestionResolver.SceneKind.DEFAULT, vaultSafeKind)
        assertFalse(vaultSafeChips.any { it.actionId == ContextSuggestionResolver.ACTION_FAILED_TASKS })
        assertFalse(vaultSafeChips.any { it.prompt.contains("私密录音") })
    }

    @Test
    fun autoMemorySecretFilterAndAiModelRouterWorkAsExpected() {
        // 1. 扩展脱敏正则拦截健康/金融/证件号与密钥
        assertTrue(com.bx.xiutanmu.core.ai.AiMemoryRepository.containsForbiddenSecret("我的身份证号是 110101"))
        assertTrue(com.bx.xiutanmu.core.ai.AiMemoryRepository.containsForbiddenSecret("银行卡密码不要忘"))
        assertTrue(com.bx.xiutanmu.core.ai.AiMemoryRepository.containsForbiddenSecret("my passport number is E123456"))
        assertFalse(com.bx.xiutanmu.core.ai.AiMemoryRepository.containsForbiddenSecret("以后都用简洁条目总结视频要点"))

        // 2. 双模型路由：简单问答走 Fast，跨条目对比/导出表格/长指令走 Smart
        assertEquals(
            "gpt-4o-mini",
            com.bx.xiutanmu.core.ai.AiModelRouter.pickModel("你好", fastModel = "gpt-4o-mini", smartModel = "gpt-4o"),
        )
        assertEquals(
            "gpt-4o",
            com.bx.xiutanmu.core.ai.AiModelRouter.pickModel("帮我跨条目联合对比这两份资料并导出表格", fastModel = "gpt-4o-mini", smartModel = "gpt-4o"),
        )
        assertEquals(
            "deepseek-chat",
            com.bx.xiutanmu.core.ai.AiModelRouter.pickModel("简短总结", fastModel = "", smartModel = "deepseek-chat"),
        )

        // 3. 工具自愈重试判定：常规读取超时可重试，验证码/高危移出禁止自动重试
        assertTrue(com.bx.xiutanmu.core.ai.AiModelRouter.shouldAutoRetry("extract_page_links", "timeout", attempt = 0))
        assertFalse(com.bx.xiutanmu.core.ai.AiModelRouter.shouldAutoRetry("open_author_profile", "触发验证码拦截", attempt = 0))
        assertFalse(com.bx.xiutanmu.core.ai.AiModelRouter.shouldAutoRetry("remove_library_item", "timeout", attempt = 0))
        assertFalse(com.bx.xiutanmu.core.ai.AiModelRouter.shouldAutoRetry("extract_page_links", "timeout", attempt = 2))

        // 4. 紧凑上下文严格过滤 /vault/ 路径
        val packed = com.bx.xiutanmu.core.ai.AiModelRouter.packCompactContext(
            pageHint = "https://example.com",
            topItemsSummary = listOf("公开文档.pdf", "/vault/secret.mp4"),
            memoryBlock = "偏好：简洁",
        )
        assertTrue(packed.contains("公开文档.pdf"))
        assertFalse(packed.contains("/vault/"))
    }
}
