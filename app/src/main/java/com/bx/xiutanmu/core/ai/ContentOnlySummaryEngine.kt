package com.bx.xiutanmu.core.ai

import android.content.Context
import android.net.Uri
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.download.DownloadNetworkPolicy
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * 轻路径「只看内容不存视频」结果：
 * 仅提取音频/字幕用于预览或摘要整理，绝不将完整视频文件写入本地媒体库。
 */
data class ContentOnlySummaryResult(
    val title: String,
    val oneLiner: String,
    val bullets: List<String>,
    val transcript: String,
    val sourceType: String,
    val cleanedTempBytes: Long,
)

/**
 * 轻路径「只看内容不存视频」引擎：
 * - 在独立临时目录 `cacheDir/content_only_<uuid>` 内仅拉取音频轨或字幕；
 * - 复用 [MediaKnowledgeEngine] 生成结构化摘要或纯文本逐字稿（使用虚拟 id = -1L，不入库）；
 * - 无论成功、用户取消或异常失败，都在 `finally` 中彻底删除临时音频/字幕缓存，零空间残留。
 */
object ContentOnlySummaryEngine {

    private const val TEMP_DIR_PREFIX = "content_only_"
    private const val MAX_DIRECT_AUDIO_BYTES = 45L * 1024 * 1024

    /** 启动或空闲时清理异常退出遗留的旧轻路径临时目录 */
    fun cleanupStaleTempDirs(cacheDir: File): Int {
        var removed = 0
        cacheDir.listFiles()?.forEach { f ->
            if (f.isDirectory && f.name.startsWith(TEMP_DIR_PREFIX)) {
                if (f.deleteRecursively()) removed++
            }
        }
        return removed
    }

    /**
     * 对网页视频或直链音视频执行「只看内容不存视频」提取：
     * 优先尝试轻量音频/字幕下载，提取逐字稿并在已配 LLM 时进一步整理要点，最后立即销毁临时目录。
     */
    suspend fun extractContentOnly(
        context: Context,
        container: AppContainer,
        sourceUrl: String,
        titleHint: String,
        pageUrl: String?,
        isAudioDirect: Boolean,
        headers: Map<String, String>,
        onProgress: (String) -> Unit = {},
    ): Result<ContentOnlySummaryResult> = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "$TEMP_DIR_PREFIX${UUID.randomUUID().toString().take(8)}").apply {
            mkdirs()
        }
        var tempBytes = 0L
        try {
            coroutineContext.ensureActive()
            onProgress(if (AiLocale.isEnglish()) "Fetching audio/subtitles only..." else "正在仅提取音频/字幕，不保存视频…")

            val tempMediaFile: File? = fetchAudioOrSubtitleToTemp(
                context = context,
                container = container,
                sourceUrl = sourceUrl,
                pageUrl = pageUrl,
                isAudioDirect = isAudioDirect,
                headers = headers,
                workDir = workDir,
            )
            coroutineContext.ensureActive()
            tempBytes = workDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

            val cleanTitle = titleHint.substringBeforeLast('.').ifBlank {
                if (AiLocale.isEnglish()) "Content preview" else "内容速览"
            }
            val virtualItem = DownloadEntity(
                id = -1L,
                url = pageUrl?.takeIf { it.startsWith("http") } ?: sourceUrl,
                fileName = tempMediaFile?.name ?: "$cleanTitle.m4a",
                mimeType = "audio/mp4",
                kind = "AUDIO",
                status = DownloadStatus.DONE,
                contentUri = tempMediaFile?.let { Uri.fromFile(it).toString() },
                referer = pageUrl,
            )

            // 优先走三段式提炼（若未配 LLM，自动降级为仅返回逐字稿）
            val distillRes = MediaKnowledgeEngine.getOrDistill(
                context = context,
                container = container,
                item = virtualItem,
                forceRefresh = true,
                onProgress = onProgress,
                forceReExtractTranscript = true,
            )
            if (distillRes.isSuccess) {
                val s = distillRes.getOrThrow()
                return@withContext Result.success(
                    ContentOnlySummaryResult(
                        title = cleanTitle,
                        oneLiner = s.oneLiner,
                        bullets = s.bullets,
                        transcript = s.transcript,
                        sourceType = s.sourceType,
                        cleanedTempBytes = tempBytes,
                    ),
                )
            }

            // 若仅因未配置 LLM 失败，回退提取纯逐字稿展示
            val distillErr = distillRes.exceptionOrNull()
            if (distillErr is KnowledgeConfigException && distillErr.needsLlm && !distillErr.needsAsr) {
                val trRes = MediaKnowledgeEngine.getOrExtractTranscriptOnly(
                    context = context,
                    container = container,
                    item = virtualItem,
                    forceRefresh = true,
                    onProgress = onProgress,
                )
                if (trRes.isSuccess) {
                    val (tr, src) = trRes.getOrThrow()
                    return@withContext Result.success(
                        ContentOnlySummaryResult(
                            title = cleanTitle,
                            oneLiner = if (AiLocale.isEnglish()) {
                                "Transcript extracted without saving video."
                            } else {
                                "已仅提取文字内容，未保存视频文件。"
                            },
                            bullets = emptyList(),
                            transcript = tr,
                            sourceType = src,
                            cleanedTempBytes = tempBytes,
                        ),
                    )
                }
            }
            Result.failure(distillErr ?: IOException("Content extraction failed"))
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            DiagnosticsLog.recordRuntimeError(
                "content_only_summary",
                DownloadNetworkPolicy.sanitizeUrlForLog(sourceUrl),
                t.message ?: t.javaClass.simpleName,
            )
            Result.failure(t)
        } finally {
            // 无论完成、取消或失败，强制清理全部临时音频/字幕缓存文件
            runCatching { workDir.deleteRecursively() }
        }
    }

    private fun fetchAudioOrSubtitleToTemp(
        context: Context,
        container: AppContainer,
        sourceUrl: String,
        pageUrl: String?,
        isAudioDirect: Boolean,
        headers: Map<String, String>,
        workDir: File,
    ): File? {
        // 1. 网页视频链接优先通过 yt-dlp 仅拉取轻量纯音频轨（不下载视频画面）
        val targetForYtDlp = pageUrl?.takeIf { it.startsWith("http") } ?: sourceUrl
        if (!isAudioDirect) {
            val ytRes = runCatching {
                YtDlpBridge.downloadMediaToFile(
                    context = context,
                    url = targetForYtDlp,
                    workDir = workDir,
                    audioOnly = true,
                    userAgent = headers["User-Agent"],
                )
            }.getOrNull()
            val ytFile = ytRes?.getOrNull()?.file
            if (ytFile != null && ytFile.exists() && ytFile.length() > 0L) {
                return ytFile
            }
        }

        // 2. 直链音频或轻媒体：受上限保护地流式下载到临时目录
        val normalizedUrl = DownloadNetworkPolicy.normalizeDownloadUrl(sourceUrl)
        val req = Request.Builder().url(normalizedUrl).apply {
            headers.forEach { (k, v) -> header(k, v) }
            header("Accept-Encoding", "identity")
        }.build()
        return runCatching {
            container.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val outFile = File(workDir, "preview_audio.tmp")
                var written = 0L
                resp.body?.byteStream()?.use { input ->
                    outFile.outputStream().use { out ->
                        val buf = ByteArray(32 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            if (written > MAX_DIRECT_AUDIO_BYTES) break
                            out.write(buf, 0, n)
                        }
                    }
                }
                outFile.takeIf { it.exists() && it.length() > 0L }
            }
        }.getOrNull()
    }
}
