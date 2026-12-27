package com.bx.xiutanmu.core.ai

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.MediaKnowledgeEntity
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Base64

/** AI 整理风格（用于本地录音/视频提炼） */
enum class DistillStyle(val label: String, val promptHint: String) {
    STUDY("学习要点", "侧重知识结构、核心概念、原理归纳与复盘复习要点"),
    MEETING("会议纪要", "侧重会议议题、关键结论、分歧点、待办事项与负责人/行动项"),
    IDEA("灵感速记", "侧重核心灵感提炼、金句摘录、延伸想法与下一步最小实验动作"),
}

/** 结构化 AI 知识提炼结果 */
data class MediaKnowledgeSummary(
    val oneLiner: String = "",
    val bullets: List<String> = emptyList(),
    val actions: List<String> = emptyList(),
    val chapters: List<SubtitleChapter> = emptyList(),
    val transcript: String = "",
    val sourceType: String = "",
)

/** 逐字稿全文搜索命中片段（含可直跳秒数） */
data class TranscriptMatch(
    val snippet: String,
    val timeSec: Int,
)

/** 明确告知需要去 AI 设置配置 ASR / LLM 或插件中心下载离线插件的引导异常（携带脱敏诊断原因码） */
class KnowledgeConfigException(
    message: String,
    val needsAsr: Boolean = false,
    val needsLlm: Boolean = false,
    val needsVlm: Boolean = false,
    val needsPluginCenter: Boolean = false,
    val reasonCode: String = "",
) : IOException(message)

/**
 * 三段式视频文稿提取与 AI 知识提炼引擎（含本地 Room 缓存，不重复扣额度）：
 * 1) 优先读取平台外挂字幕轨（.srt / .vtt / B站/YouTube JSON）；
 * 2) 无字幕时抽取轻量音频并调用兼容 OpenAI `/v1/audio/transcriptions` 的 ASR 接口转写带时间戳逐字稿；
 * 3) 既无字幕又未配 ASR 时抛出明确可操作的 [KnowledgeConfigException] 引导去设置。
 */
object MediaKnowledgeEngine {

    const val REASON_OFFLINE_NO_PLUGIN = "OFFLINE_NO_PLUGIN"
    const val REASON_LOCAL_ASR_ERROR = "LOCAL_ASR_ERROR"
    const val REASON_NETWORK_ERROR = "NETWORK_ERROR"
    const val REASON_EMPTY_SPEECH = "EMPTY_SPEECH"

    /** 判断逐字稿是否为有效缓存（有效字符 >= 5 字，严禁把旧版仅含“嗯”的脏缓存当作已转写） */
    fun hasValidTranscript(transcript: String?, durationSec: Long): Boolean {
        if (transcript.isNullOrBlank()) return false
        return !isLowQualityTranscript(transcript, durationSec)
    }

    /**
     * 仅获取或转写纯净逐字稿并缓存（不调用 LLM 提炼），供「逐字稿」标签独立展示。
     * 仅当有效字符 >= 5 字时才允许写入缓存；遇到旧版脏缓存自动清空重跑。
     */
    suspend fun getOrExtractTranscriptOnly(
        context: Context,
        container: AppContainer,
        item: DownloadEntity,
        forceRefresh: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val dao = container.database.mediaKnowledgeDao()
            val durSec = (item.durationMs / 1000L).coerceAtLeast(0L)
            val cached = if (item.id > 0L) dao.getByDownloadId(item.id) else null
            if (!forceRefresh && cached != null && hasValidTranscript(cached.transcript, durSec)) {
                return@runCatching cached.transcript to cached.sourceType
            }
            // 自动清理旧版本遗留的“仅含 嗯 / <5 字”脏缓存，防止顶部误标「已转写」
            if (item.id > 0L && cached != null && cached.transcript.isNotBlank() && !hasValidTranscript(cached.transcript, durSec)) {
                dao.upsert(cached.copy(transcript = "", summaryJson = "", updatedAt = System.currentTimeMillis()))
            }
            extractTranscriptThreeStage(context, container, item, onProgress).also { (tr, src) ->
                if (item.id > 0L && hasValidTranscript(tr, durSec)) {
                    dao.upsert(
                        MediaKnowledgeEntity(
                            downloadId = item.id,
                            transcript = tr,
                            summaryJson = if (forceRefresh) "" else cached?.summaryJson.orEmpty(),
                            sourceType = src,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                    runCatching {
                        com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                            container.database,
                            item.id,
                            item.fileName,
                            item.tag,
                            tr,
                            sourceType = src,
                        )
                    }
                }
            }
        }
    }

    /**
     * 获取或生成结构化提炼结果（严格先复用有效缓存逐字稿，切换提炼风格绝不重复调 ASR；点重试时强制跳缓存重跑）。
     */
    suspend fun getOrDistill(
        context: Context,
        container: AppContainer,
        item: DownloadEntity,
        forceRefresh: Boolean = false,
        style: DistillStyle = DistillStyle.STUDY,
        onProgress: (String) -> Unit = {},
        forceReExtractTranscript: Boolean = false,
    ): Result<MediaKnowledgeSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val dao = container.database.mediaKnowledgeDao()
            val durSec = (item.durationMs / 1000L).coerceAtLeast(0L)
            val cached = if (item.id > 0L) dao.getByDownloadId(item.id) else null
            val hasGoodCachedTranscript = cached != null && hasValidTranscript(cached.transcript, durSec)
            if (item.id > 0L && cached != null && cached.transcript.isNotBlank() && !hasGoodCachedTranscript) {
                dao.upsert(cached.copy(transcript = "", summaryJson = "", updatedAt = System.currentTimeMillis()))
            }
            if (!forceRefresh && !forceReExtractTranscript && hasGoodCachedTranscript && cached!!.summaryJson.isNotBlank()) {
                parseSummaryJson(cached.summaryJson, cached.transcript, cached.sourceType)?.let {
                    return@runCatching it
                }
            }

            // 阶段 1：获取文稿（先判环境与缓存有效性，切换风格时复用有效缓存，点重试时强制跳过缓存）
            val (transcript, sourceType) = if (!forceReExtractTranscript && hasGoodCachedTranscript) {
                cached!!.transcript to cached.sourceType
            } else {
                getOrExtractTranscriptOnly(context, container, item, forceRefresh = true, onProgress = onProgress).getOrThrow()
            }

            // 离线提炼边界：断网时诚实提示，禁止瞎编总结
            if (!isNetworkAvailable(context)) {
                throw KnowledgeConfigException(
                    "离线原文已就绪，联网或连接桌面算力节点后可继续提炼要点。",
                    needsLlm = false,
                    reasonCode = REASON_OFFLINE_NO_PLUGIN,
                )
            }

            // 阶段 2：调用 LLM 提炼结构化知识（超长逐字稿先分段摘要再汇总）
            val aiEnabled = container.settings.aiEnabled.first()
            if (!aiEnabled || !container.aiKeyStore.hasApiKey()) {
                throw KnowledgeConfigException(
                    "已获取文稿，但 AI 助手未开启或未配置 API Key，请先在设置中配置。",
                    needsLlm = true,
                )
            }
            val aiBaseUrl = container.settings.aiBaseUrl.first()
            val aiModel = container.settings.aiModel.first()
            val condensedTranscript = if (transcript.length > 4_800) {
                val parts = transcript.chunked(4_200).take(6)
                val partials = mutableListOf<String>()
                parts.forEachIndexed { idx, part ->
                    onProgress("汇总长文稿 ${idx + 1}/${parts.size}…")
                    val sub = container.aiClient.distillKnowledgeJson(
                        baseUrl = aiBaseUrl,
                        model = aiModel,
                        title = "${item.fileName}（第 ${idx + 1}/${parts.size} 段）",
                        transcript = part,
                        styleHint = style.label,
                    ).getOrNull()
                    val parsedSub = sub?.let { parseSummaryJson(it, part, sourceType) }
                    if (parsedSub != null) {
                        partials += buildString {
                            append("【第 ").append(idx + 1).append(" 段】").append(parsedSub.oneLiner).append('\n')
                            parsedSub.bullets.forEach { append("- ").append(it).append('\n') }
                            parsedSub.chapters.forEach { ch ->
                                append("[%02d:%02d] ".format(ch.timeSec / 60, ch.timeSec % 60)).append(ch.label).append('\n')
                            }
                        }
                    } else {
                        partials += part.take(900)
                    }
                }
                partials.joinToString("\n")
            } else {
                transcript
            }
            onProgress("生成结构化要点与章节…")
            val summaryJson = container.aiClient.distillKnowledgeJson(
                baseUrl = aiBaseUrl,
                model = aiModel,
                title = item.fileName,
                transcript = condensedTranscript,
                styleHint = "${style.label}（${style.promptHint}）",
            ).getOrThrow()

            val parsed = parseSummaryJson(summaryJson, transcript, sourceType)
                ?: throw IOException("AI 返回格式异常，请点重试")

            if (item.id > 0L) {
                dao.upsert(
                    MediaKnowledgeEntity(
                        downloadId = item.id,
                        transcript = transcript,
                        summaryJson = summaryJson,
                        sourceType = sourceType,
                        updatedAt = System.currentTimeMillis(),
                    ),
                )
                runCatching {
                    val ftsDao = container.database.mediaFtsDao()
                    ftsDao.deleteByDownloadId(item.id)
                    ftsDao.insert(
                        com.bx.xiutanmu.core.database.MediaFtsEntity(
                            downloadId = item.id,
                            title = item.fileName,
                            tag = item.tag,
                            body = "$transcript\n$summaryJson",
                        ),
                    )
                    com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                        container.database,
                        item.id,
                        item.fileName,
                        item.tag,
                        "$transcript\n$summaryJson",
                    )
                }
                // 同步写入同目录可见 .meta.md 伴生层（防标签爆炸：优先复用库内已有词表，单篇上限 5；绝不修改原件）
                runCatching {
                    val existingVocab = container.database.downloadDao().listExistingTags()
                    val jsonTags = runCatching {
                        val obj = org.json.JSONObject(summaryJson)
                        val arr = obj.optJSONArray("tags") ?: obj.optJSONArray("keywords")
                        if (arr != null) (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
                        else emptyList()
                    }.getOrDefault(emptyList())
                    val candidateTags = buildList {
                        if (item.tag.isNotBlank()) add(item.tag)
                        addAll(jsonTags)
                        add(style.label)
                    }
                    val controlledTags = com.bx.xiutanmu.core.storage.SidecarMetadataWriter.normalizeAndCapTags(
                        candidateTags = candidateTags,
                        existingVocabulary = existingVocab,
                    )
                    com.bx.xiutanmu.core.storage.SidecarMetadataWriter.writeSidecarForRecord(
                        record = item,
                        meta = com.bx.xiutanmu.core.storage.SidecarMetaDocument(
                            sourceFileName = item.fileName,
                            sourceUrl = item.url,
                            sourceKey = item.sourceKey,
                            folderPath = item.folderPath,
                            tags = controlledTags,
                            summaryMode = "llm",
                            oneLiner = parsed.oneLiner,
                            bullets = parsed.bullets,
                        ),
                        smartFolders = container.smartFolders,
                    )
                }
            }
            parsed
        }
    }

    /** 三段式文稿提取：1. 外挂字幕 -> 2. FFmpeg 轻量压缩 + >240s 自动切片串行 ASR -> 3. 明确引导原因 */
    private suspend fun extractTranscriptThreeStage(
        context: Context,
        container: AppContainer,
        item: DownloadEntity,
        onProgress: (String) -> Unit = {},
    ): Pair<String, String> {
        // 第 1 优先：读取平台外挂字幕轨
        if (item.url.startsWith("http", ignoreCase = true)) {
            onProgress("检查平台字幕轨…")
            val direct = YtDlpBridge.resolveDirectMedia(context, item.url, audioOnly = false).getOrNull()
            val trackUrl = direct?.subtitleTrackUrl
            if (!trackUrl.isNullOrBlank()) {
                val sub = SubtitleSummaryHelper.fetchAndFormatSubtitles(container.http, trackUrl)
                if (!sub.isNullOrBlank()) {
                    return sub to "subtitle"
                }
            }
        }

        // 第 2 优先：先判网络环境与离线语音插件状态，再执行转写，严禁断网/缺插件误报无人声
        val online = isNetworkAvailable(context)
        if (!online) {
            throwOfflineAsrGuidance(container)
        }

        val asrKey = container.aiKeyStore.loadAsrApiKey()
        if (asrKey.isNullOrBlank()) {
            throw KnowledgeConfigException(
                "该音视频无外挂字幕，需在「设置 → 6. AI 助手」中配置语音转写接口（ASR）才能听写总结。",
                needsAsr = true,
                reasonCode = "ASR_NOT_CONFIGURED",
            )
        }
        val uriStr = item.contentUri
            ?: throw IOException("本地媒体文件尚未保存，请先保存至「库」后再语音转写。")
        val asrBaseUrl = container.settings.asrBaseUrl.first()
        val asrModel = container.settings.asrModel.first()
        val isMiMo = isMiMoAsrEndpoint(asrBaseUrl, asrModel)

        val ts = System.currentTimeMillis()
        val tempAudio = File(context.cacheDir, "asr_$ts.m4a")
        val tempMp3 = File(context.cacheDir, "asr_$ts.mp3")
        val segDir = File(context.cacheDir, "asr_seg_$ts")
        try {
            onProgress("抽取音频并做温和人声增强预处理…")
            extractAudioTrackToTempFile(context, Uri.parse(uriStr), tempAudio)

            val durationSec = (item.durationMs / 1000L).coerceAtLeast(0L)
            // 按 28 秒分段、相邻保留 1 秒重叠（104 秒音频精确切 4 段），避免远场/轻声段落被跳过或截断
            val needSegment = durationSec > 32L || tempAudio.length() > 800_000L
            var segCount = 1
            var httpSuccessCount = 0
            var firstNetError: Throwable? = null
            val segDiagDetails = mutableListOf<String>()

            val transcript = if (needSegment) {
                onProgress("正在按 28 秒（1 秒重叠）温和增强切片…")
                val ranges = YtDlpBridge.computeSegmentRanges(durationSec, SEGMENT_SECONDS, SEGMENT_OVERLAP_SECONDS)
                val chunks = YtDlpBridge.segmentAudioToLightMp3(
                    context = context,
                    inputFile = tempAudio,
                    outDir = segDir,
                    segmentSeconds = SEGMENT_SECONDS,
                    overlapSeconds = SEGMENT_OVERLAP_SECONDS,
                    totalDurationSec = durationSec,
                ).getOrElse { err ->
                    throw IOException("音频分段预处理失败：${err.message.orEmpty()}", err)
                }
                segCount = chunks.size
                val segResults = mutableListOf<Pair<Int, String>>()
                chunks.forEachIndexed { idx, chunkFile ->
                    if (chunkFile.length() < 2048L) return@forEachIndexed
                    onProgress("转写分段 ${idx + 1}/${chunks.size}…")
                    val segStartedAt = System.currentTimeMillis()
                    var chunkText: String? = null
                    var lastErr: Throwable? = null
                    repeat(2) { attempt ->
                        if (chunkText == null) {
                            runCatching {
                                if (isMiMo) {
                                    callMiMoChatAsr(container, asrBaseUrl, asrModel, asrKey, chunkFile, format = "mp3")
                                } else {
                                    callAsrTranscription(container, asrBaseUrl, asrModel, asrKey, chunkFile)
                                }
                            }.onSuccess {
                                httpSuccessCount++
                                chunkText = it
                            }.onFailure { lastErr = it }
                            if (chunkText == null && attempt == 0) kotlinx.coroutines.delay(1_200L)
                        }
                    }
                    val segElapsedMs = System.currentTimeMillis() - segStartedAt
                    if (chunkText == null && lastErr != null && firstNetError == null) {
                        firstNetError = lastErr
                    }
                    val okText = chunkText?.trim().orEmpty()
                    val kb = (chunkFile.length() / 1024L).coerceAtLeast(1L)
                    val startOffsetSec = ranges.getOrNull(idx)?.first ?: (idx * SEGMENT_STEP_SECONDS)
                    val segSec = ranges.getOrNull(idx)?.second?.toLong() ?: SEGMENT_SECONDS.toLong()
                    val rawPreview = okText.replace(Regex("""[\r\n]+"""), " ").take(60)
                    segDiagDetails += "SEG${idx + 1}[${startOffsetSec}s+${segSec}s]=${kb}KB/${segElapsedMs}ms/RAW=\"$rawPreview\""
                    if (okText.isNotEmpty()) {
                        segResults += startOffsetSec to okText
                    }
                }
                if (segDiagDetails.isNotEmpty()) {
                    com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError(
                        "asr_segments",
                        item.fileName,
                        segDiagDetails.joinToString(" | ").take(480),
                    )
                }
                mergeOverlappingTranscriptChunks(segResults)
            } else {
                val lightMp3 = YtDlpBridge.transcodeToLightMp3(context, tempAudio, tempMp3).getOrNull()
                onProgress("正在语音转写…")
                try {
                    val targetFile = lightMp3 ?: tempAudio
                    val out = if (isMiMo) {
                        val mp3File = lightMp3 ?: throw IOException("导出轻量 MP3 失败，请重试")
                        callMiMoChatAsr(container, asrBaseUrl, asrModel, asrKey, mp3File, format = "mp3")
                    } else {
                        callAsrTranscription(container, asrBaseUrl, asrModel, asrKey, targetFile)
                    }
                    httpSuccessCount = 1
                    val kb = (targetFile.length() / 1024L).coerceAtLeast(1L)
                    val rawPreview = out.replace(Regex("""[\r\n]+"""), " ").take(60)
                    segDiagDetails += "SEG1=${kb}KB/${durationSec}s/RAW=\"$rawPreview\""
                    out
                } catch (e: Throwable) {
                    firstNetError = e
                    ""
                }
            }

            // 严格区分离线断网（含连着无外网 Wi-Fi 抛 UnknownHostException/ConnectException）、普通接口错误与有效人声为空
            if (httpSuccessCount == 0 && firstNetError != null) {
                if (isOfflineNetworkError(firstNetError)) {
                    throwOfflineAsrGuidance(container)
                }
                val cleanErr = firstNetError?.message?.take(120) ?: "转写请求失败"
                val code = "$REASON_NETWORK_ERROR · SEGMENT_COUNT=$segCount"
                com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError("asr", asrBaseUrl, "$code: $cleanErr")
                throw KnowledgeConfigException("语音转写请求失败：$cleanErr", reasonCode = code)
            }
            if (transcript.isBlank() || isLowQualityTranscript(transcript, durationSec)) {
                val detailSuffix = segDiagDetails.joinToString(" | ")
                val code = "$REASON_EMPTY_SPEECH · SEGMENT_COUNT=$segCount" +
                    if (detailSuffix.isNotBlank()) " · $detailSuffix" else ""
                com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError("asr", "speech", code)
                throw KnowledgeConfigException("未识别到有效人声，请检查录音音量或重试", reasonCode = code)
            }
            return transcript to "asr"
        } finally {
            tempAudio.delete()
            tempMp3.delete()
            segDir.deleteRecursively()
        }
    }

    private const val SEGMENT_SECONDS = 28
    private const val SEGMENT_OVERLAP_SECONDS = 1
    private const val SEGMENT_STEP_SECONDS = SEGMENT_SECONDS - SEGMENT_OVERLAP_SECONDS

    /**
     * 合并带 1 秒重叠区的分段逐字稿：
     * 1) 按段起始秒偏移时间戳并保证时间戳严格不倒退；
     * 2) 去除相邻段首尾 2–12 字的重叠重复短语（纯 Kotlin 可单测）。
     */
    internal fun mergeOverlappingTranscriptChunks(chunks: List<Pair<Int, String>>): String {
        if (chunks.isEmpty()) return ""
        val stampRegex = Regex("""^\[(\d{1,2}):(\d{2})(?::(\d{2}))?]\s*""")
        val lines = mutableListOf<String>()
        var lastTimestampSec = -1
        var prevPlainTail = ""
        for ((offsetSec, raw) in chunks) {
            val shifted = shiftTranscriptTimestamps(raw, offsetSec)
            shifted.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEachIndexed { lineIdx, line ->
                val m = stampRegex.find(line)
                var stampSec = if (m != null) {
                    val a = m.groupValues[1].toIntOrNull() ?: 0
                    val b = m.groupValues[2].toIntOrNull() ?: 0
                    val c = m.groupValues[3].toIntOrNull()
                    if (c != null) a * 3600 + b * 60 + c else a * 60 + b
                } else {
                    offsetSec
                }
                if (stampSec < lastTimestampSec) stampSec = lastTimestampSec
                lastTimestampSec = stampSec
                var body = if (m != null) line.substring(m.range.last + 1).trim() else line
                if (lineIdx == 0 && prevPlainTail.isNotEmpty() && body.length >= 2) {
                    body = stripOverlapPrefix(prevPlainTail, body)
                }
                if (body.isNotEmpty()) {
                    val stamp = if (stampSec >= 3600) {
                        "[%d:%02d:%02d]".format(stampSec / 3600, (stampSec % 3600) / 60, stampSec % 60)
                    } else {
                        "[%02d:%02d]".format(stampSec / 60, stampSec % 60)
                    }
                    lines += "$stamp $body"
                    prevPlainTail = body.takeLast(18)
                }
            }
        }
        return lines.joinToString("\n")
    }

    /** 去除相邻分段 1 秒重叠区导致的 2–12 字重复前缀 */
    private fun stripOverlapPrefix(prevTail: String, currentBody: String): String {
        val cleanPrev = prevTail.trimEnd('。', '，', '！', '？', '、', ',', '.', '!', '?', ' ')
        val cleanCur = currentBody.trimStart('。', '，', '！', '？', '、', ',', '.', '!', '?', ' ')
        val maxLen = minOf(12, cleanPrev.length, cleanCur.length)
        for (len in maxLen downTo 2) {
            val suffix = cleanPrev.takeLast(len)
            if (cleanCur.startsWith(suffix)) {
                return cleanCur.substring(len).trimStart('。', '，', '！', '？', '、', ',', '.', '!', '?', ' ')
            }
        }
        return currentBody
    }

    /**
     * 质量守卫：若音视频总时长 > 15 秒但转写出的有效字符（去除时间戳、标点与空白）< 5 字，
     * 视为无效短废稿（例如仅识别出 `[00:00] 嗯`），严禁送入提炼流程瞎总结（纯 Kotlin 可单测）。
     */
    internal fun isLowQualityTranscript(transcript: String, durationSec: Long): Boolean {
        val withoutStamps = transcript.replace(Regex("""\[\d{1,2}:\d{2}(?::\d{2})?]"""), "")
        val effective = withoutStamps.replace(Regex("""[\s，。！？、,.!?；;：:「」『』《》"'()（）\[\]\-—…·]+"""), "")
        if (effective.isEmpty()) return true
        return durationSec > 15L && effective.length < 5
    }

    /** 统一离线 ASR 引导分支（同时服务于离线预检与 UnknownHostException/ConnectException 兜底） */
    private fun throwOfflineAsrGuidance(container: AppContainer): Nothing {
        val hasOfflineAsr = "sherpa-onnx-asr-zh" in container.plugins.installedIds.value
        if (!hasOfflineAsr) {
            com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError("asr", "offline", REASON_OFFLINE_NO_PLUGIN)
            throw KnowledgeConfigException(
                "当前离线，尚未下载离线语音插件。可前往插件中心查看「Sherpa-ONNX 离线中文语音转写（推理引擎接入中）」。",
                needsPluginCenter = true,
                reasonCode = REASON_OFFLINE_NO_PLUGIN,
            )
        }
        com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError("asr", "local", "$REASON_LOCAL_ASR_ERROR: runtime_pending")
        throw KnowledgeConfigException(
            "离线语音模型包已就绪（本地 sherpa-onnx 原生推理引擎接入中）；恢复外网连接后可自动走云端转写。",
            needsPluginCenter = false,
            reasonCode = REASON_LOCAL_ASR_ERROR,
        )
    }

    /** 判断异常链中是否属于断网/无外网连通异常（UnknownHostException / ConnectException） */
    internal fun isOfflineNetworkError(error: Throwable?): Boolean {
        var cur = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is java.net.UnknownHostException || cur is java.net.ConnectException) return true
            cur = cur.cause
            depth++
        }
        return false
    }

    /** 检测当前是否具备有效外网连通性（同时要求 INTERNET 与 VALIDATED，避免无外网 Wi-Fi 误判在线） */
    internal fun isNetworkAvailable(context: Context): Boolean = try {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        if (cm == null) {
            true
        } else {
            val net = cm.activeNetwork
            val caps = if (net != null) cm.getNetworkCapabilities(net) else null
            caps != null &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
    } catch (_: SecurityException) {
        true
    } catch (_: Throwable) {
        true
    }

    /** 将分段转写文本中的 `[MM:SS]` 时间戳整体累加偏移秒数（无时间戳时在段首补 `[MM:SS]`，纯 Kotlin 可单测） */
    internal fun shiftTranscriptTimestamps(raw: String, offsetSec: Int): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val regex = Regex("""\[(\d{1,2}):(\d{2})(?::(\d{2}))?]""")
        if (!regex.containsMatchIn(trimmed)) {
            val mm = offsetSec / 60
            val ss = offsetSec % 60
            return "[%02d:%02d] %s".format(mm, ss, trimmed)
        }
        if (offsetSec <= 0) return trimmed
        return regex.replace(trimmed) { m ->
            val a = m.groupValues[1].toIntOrNull() ?: 0
            val b = m.groupValues[2].toIntOrNull() ?: 0
            val c = m.groupValues[3].toIntOrNull()
            val baseSec = if (c != null) a * 3600 + b * 60 + c else a * 60 + b
            val total = baseSec + offsetSec
            if (total >= 3600) {
                "[%d:%02d:%02d]".format(total / 3600, (total % 3600) / 60, total % 60)
            } else {
                "[%02d:%02d]".format(total / 60, total % 60)
            }
        }
    }

    /** 使用原生 MediaExtractor + MediaMuxer 无损抽取轻量纯音频 .m4a（若失败则尝试内置 ffmpeg 16kHz 单声道） */
    private fun extractAudioTrackToTempFile(context: Context, sourceUri: Uri, outFile: File) {
        val extracted = runCatching {
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, sourceUri, null)
                var audioTrack = -1
                var audioFormat: MediaFormat? = null
                for (i in 0 until extractor.trackCount) {
                    val fmt = extractor.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                    if (mime.startsWith("audio/")) {
                        audioTrack = i
                        audioFormat = fmt
                        break
                    }
                }
                if (audioTrack < 0 || audioFormat == null) error("未找到音轨")
                extractor.selectTrack(audioTrack)
                val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                try {
                    val dstTrack = muxer.addTrack(audioFormat)
                    muxer.start()
                    val buf = ByteBuffer.allocate(256 * 1024)
                    val info = android.media.MediaCodec.BufferInfo()
                    while (true) {
                        val size = extractor.readSampleData(buf, 0)
                        if (size < 0) break
                        info.offset = 0
                        info.size = size
                        info.presentationTimeUs = extractor.sampleTime
                        info.flags = extractor.sampleFlags
                        muxer.writeSampleData(dstTrack, buf, info)
                        extractor.advance()
                    }
                    muxer.stop()
                } finally {
                    muxer.release()
                }
            } finally {
                extractor.release()
            }
            outFile.exists() && outFile.length() > 1024L
        }.getOrDefault(false)

        if (extracted) return

        // 兜底：若原生提取失败，尝试直接拷贝音频流给 ASR
        val copied = runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            }
            outFile.exists() && outFile.length() > 1024L
        }.getOrDefault(false)
        if (!copied) throw IOException("无法提取该视频的音频轨用于语音转写")
    }

    /** 判断是否为小米 MiMo ASR（需走 `/v1/chat/completions` + `input_audio` Base64） */
    internal fun isMiMoAsrEndpoint(baseUrl: String, model: String): Boolean {
        val b = baseUrl.trim().lowercase()
        val m = model.trim().lowercase()
        return b.contains("xiaomimimo.com") || m.contains("mimo-v2.5-asr") || (m.contains("mimo") && m.contains("asr"))
    }

    /** 构造小米 MiMo `/v1/chat/completions` 音频转写端点 */
    internal fun normalizeMiMoAsrUrl(baseUrl: String): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        return when {
            cleanBase.endsWith("/chat/completions") -> cleanBase
            cleanBase.endsWith("/v1") -> "$cleanBase/chat/completions"
            else -> "$cleanBase/v1/chat/completions"
        }
    }

    /** 构造小米 MiMo ASR 官方精简请求体（严禁包含 `type="text"`，仅保留 `input_audio` 音频块） */
    internal fun buildMiMoAsrPayload(model: String, audioBase64: String, format: String = "mp3"): JSONObject {
        val mime = when (format.lowercase()) {
            "wav" -> "audio/wav"
            "m4a", "mp4" -> "audio/mp4"
            else -> "audio/mpeg"
        }
        val dataUri = if (audioBase64.startsWith("data:", ignoreCase = true)) {
            audioBase64
        } else {
            "data:$mime;base64,$audioBase64"
        }
        val contentParts = JSONArray().put(
            JSONObject()
                .put("type", "input_audio")
                .put(
                    "input_audio",
                    JSONObject()
                        .put("data", dataUri)
                        .put("format", format),
                ),
        )
        return JSONObject()
            .put("model", model.ifBlank { "mimo-v2.5-asr" })
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", contentParts),
                ),
            )
    }

    /** 小米 MiMo ASR：通过 `POST /v1/chat/completions` + `input_audio` Base64（轻量单声道 MP3 <= 10 MB） */
    private fun callMiMoChatAsr(
        container: AppContainer,
        baseUrl: String,
        model: String,
        apiKey: String,
        mp3File: File,
        format: String = "mp3",
    ): String {
        val endpoint = normalizeMiMoAsrUrl(baseUrl)
        val audioBytes = mp3File.readBytes()
        if (audioBytes.size > 10 * 1024 * 1024) {
            throw IOException("音频体积超过 10 MB，暂不支持 MiMo 单次转写")
        }
        val b64 = Base64.getEncoder().encodeToString(audioBytes)
        val payload = buildMiMoAsrPayload(model, b64, format)
        val req = AiKeyStore.applyAuthHeader(
            Request.Builder().url(endpoint),
            endpoint,
            apiKey,
        )
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        container.http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                throw KnowledgeConfigException("MiMo ASR 鉴权失败（HTTP ${resp.code}），请检查 API Key。", needsAsr = true)
            }
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    val errObj = JSONObject(raw).optJSONObject("error")
                    val msg = errObj?.optString("message")?.trim().orEmpty()
                    val param = errObj?.optString("param")?.trim().orEmpty()
                    when {
                        msg.isNotEmpty() && param.isNotEmpty() && param != "null" -> "$msg (param: $param)"
                        msg.isNotEmpty() -> msg
                        else -> null
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: ErrorFormatter.stripHtmlError(raw, resp.code)
                throw IOException("语音转写接口返回 HTTP ${resp.code}：$errMsg")
            }
            val text = runCatching {
                JSONObject(raw).optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.trim()
            }.getOrNull().orEmpty()
            return if (text.isBlank()) "" else if (text.startsWith("[")) text else "[00:00] $text"
        }
    }

    private fun callAsrTranscription(
        container: AppContainer,
        baseUrl: String,
        model: String,
        apiKey: String,
        audioFile: File,
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/')
        val endpoint = when {
            cleanBase.endsWith("/audio/transcriptions") -> cleanBase
            cleanBase.endsWith("/v1") -> "$cleanBase/audio/transcriptions"
            else -> "$cleanBase/v1/audio/transcriptions"
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", model.ifBlank { "FunAudioLLM/SenseVoiceSmall" })
            .addFormDataPart("response_format", "verbose_json")
            .addFormDataPart("file", audioFile.name, audioFile.asRequestBody("audio/mp4".toMediaType()))
            .build()
        val req = AiKeyStore.applyAuthHeader(
            Request.Builder().url(endpoint),
            endpoint,
            apiKey,
        )
            .post(body)
            .build()
        container.http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) {
                throw KnowledgeConfigException("ASR 接口鉴权失败（HTTP ${resp.code}），请检查 ASR API Key。", needsAsr = true)
            }
            if (!resp.isSuccessful) {
                val errMsg = runCatching {
                    val errObj = JSONObject(raw).optJSONObject("error")
                    val msg = errObj?.optString("message")?.trim().orEmpty()
                    val param = errObj?.optString("param")?.trim().orEmpty()
                    when {
                        msg.isNotEmpty() && param.isNotEmpty() && param != "null" -> "$msg (param: $param)"
                        msg.isNotEmpty() -> msg
                        else -> null
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: ErrorFormatter.stripHtmlError(raw, resp.code)
                throw IOException("语音转写接口返回 HTTP ${resp.code}：$errMsg")
            }
            return parseAsrResponseToTimestamped(raw)
        }
    }

    /** 将 OpenAI / 硅基流动 ASR 返回解析为带 `[mm:ss]` 时间戳的逐字稿 */
    internal fun parseAsrResponseToTimestamped(raw: String): String {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return raw.trim()
        val segs = obj.optJSONArray("segments")
        if (segs != null && segs.length() > 0) {
            val sb = StringBuilder()
            for (i in 0 until segs.length()) {
                val s = segs.optJSONObject(i) ?: continue
                val startSec = s.optDouble("start", 0.0).toInt().coerceAtLeast(0)
                val txt = s.optString("text").trim()
                if (txt.isNotEmpty()) {
                    sb.append("[%02d:%02d] %s\n".format(startSec / 60, startSec % 60, txt))
                }
            }
            if (sb.isNotEmpty()) return sb.toString().trim()
        }
        val plain = obj.optString("text").trim()
        return if (plain.isNotEmpty()) "[00:00] $plain" else ""
    }

    internal fun parseSummaryJson(raw: String, transcript: String, sourceType: String): MediaKnowledgeSummary? = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = JSONObject(raw.substring(start, end + 1))
        val oneLiner = obj.optString("one_liner").trim()
        val bullets = jsonStringList(obj.optJSONArray("bullets"))
        val actions = jsonStringList(obj.optJSONArray("actions"))
        val chapters = mutableListOf<SubtitleChapter>()
        val chArr = obj.optJSONArray("chapters") ?: JSONArray()
        for (i in 0 until chArr.length()) {
            val c = chArr.optJSONObject(i) ?: continue
            val sec = c.optInt("time_sec", -1)
            val label = c.optString("label").trim()
            if (sec >= 0 && label.isNotEmpty()) chapters += SubtitleChapter(sec, label)
        }
        if (oneLiner.isEmpty() && bullets.isEmpty() && chapters.isEmpty()) return null
        MediaKnowledgeSummary(
            oneLiner = oneLiner,
            bullets = bullets.take(5),
            actions = actions.take(5),
            chapters = chapters.take(12),
            transcript = transcript,
            sourceType = sourceType,
        )
    }.getOrNull()

    /** 本地逐字稿全文搜索：返回首处命中片段及最近的 `[mm:ss]` 秒数 */
    fun findTranscriptMatch(transcript: String, query: String): TranscriptMatch? {
        val q = query.trim()
        if (q.isEmpty() || transcript.isBlank()) return null
        val stampRx = Regex("""\[(\d{1,3}):(\d{2})]""")
        var lastSec = 0
        for (line in transcript.lineSequence()) {
            val m = stampRx.find(line)
            if (m != null) {
                val min = m.groupValues[1].toIntOrNull() ?: 0
                val sec = m.groupValues[2].toIntOrNull() ?: 0
                lastSec = min * 60 + sec
            }
            val cleanLine = line.replace(stampRx, "").trim()
            val idx = cleanLine.indexOf(q, ignoreCase = true)
            if (idx >= 0) {
                val from = (idx - 14).coerceAtLeast(0)
                val to = (idx + q.length + 26).coerceAtMost(cleanLine.length)
                val prefix = if (from > 0) "…" else ""
                val suffix = if (to < cleanLine.length) "…" else ""
                return TranscriptMatch(
                    snippet = "$prefix${cleanLine.substring(from, to)}$suffix",
                    timeSec = lastSec,
                )
            }
        }
        return null
    }

    private fun jsonStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf { s -> s.isNotEmpty() } }
    }
}
