package com.bx.xiutanmu.core.ai

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * 原生语音识别（SpeechRecognizer）与情感/系统语音播报封装（零第三方 SDK）：
 * - 录音权限仅首次点击麦克风时按需申请；
 * - 朗读前经 [ttsSanitizer] 过滤 Markdown 符号与 URL，按自然标点切分为短句队列播报，句间插入轻量停顿；
 * - 系统 TTS 默认语速 0.96f、音调 1.02f；可选接入 OpenAI 兼容 `/v1/audio/speech` 拟真语音接口，失败时平滑回落系统 TTS。
 */
class NativeVoiceHelper(private val context: Context) {

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var apiAudioPlayer: MediaPlayer? = null
    private var apiTempFile: File? = null

    @Volatile
    private var sessionActive = false
    private var sessionToken = 0L

    fun isSpeechAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun startListening(
        onPartial: (String) -> Unit,
        onRmsChanged: (Float) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onEnded: () -> Unit,
    ) {
        stopListening()
        if (!isSpeechAvailable()) {
            onError("当前设备未安装系统语音识别服务")
            onEnded()
            return
        }
        val token = ++sessionToken
        sessionActive = true
        val sr = SpeechRecognizer.createSpeechRecognizer(context)
        recognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                if (!sessionActive || token != sessionToken) return
                val norm = ((rmsdB + 2f) / 12f).coerceIn(0.1f, 1f)
                onRmsChanged(norm)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onError(error: Int) {
                if (!sessionActive || token != sessionToken) return
                sessionActive = false
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ""
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "语音识别网络超时"
                    else -> "语音识别暂不可用"
                }
                if (msg.isNotEmpty()) onError(msg)
                onEnded()
            }
            override fun onResults(results: Bundle?) {
                if (!sessionActive || token != sessionToken) return
                sessionActive = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) onResult(text)
                onEnded()
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (!sessionActive || token != sessionToken) return
                val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (text.isNotEmpty()) onPartial(text)
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val localeTag = Locale.getDefault().toLanguageTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            sessionActive = false
            onError("启动语音识别失败")
            onEnded()
        }
    }

    fun stopListening() {
        sessionActive = false
        sessionToken++
        runCatching {
            recognizer?.stopListening()
            recognizer?.destroy()
        }
        recognizer = null
    }

    /** 云端/本地 TTS 播报结果（严格脱敏，绝不含 API Key 或完整请求头） */
    data class TtsPlaybackResult(
        val usedCloud: Boolean,
        val provider: String,
        val elapsedMs: Long,
        val errorSummary: String? = null,
    )

    /**
     * 播报最终回复：
     * - 当 Base URL 包含 `api.fish.audio` 时走 Fish Audio 原生 `/v1/tts` 协议；
     * - 否则保持 OpenAI 兼容 `/v1/audio/speech` 格式；
     * - 非 2xx / 断网 / 超时 / Key 错误时回落至清洗后的系统本地 TTS，并通过 [onFallbackToLocal] 返回脱敏错误摘要。
     */
    suspend fun speakReply(
        raw: String,
        http: OkHttpClient? = null,
        useCustomApi: Boolean = false,
        baseUrl: String = "",
        model: String = "tts-1",
        voice: String = "alloy",
        apiKey: String? = null,
        usageTracker: AiUsageTracker? = null,
        onFallbackToLocal: ((String) -> Unit)? = null,
    ): TtsPlaybackResult {
        val clean = ttsSanitizer(raw) ?: return TtsPlaybackResult(false, "本地语音", 0L, "文本为空")
        val trimmedKey = AiKeyStore.normalizeApiKey(apiKey)
        val provider = if (isFishAudioUrl(baseUrl)) "Fish Audio" else "云端语音"
        if (useCustomApi) {
            if (http == null || baseUrl.isBlank()) {
                val err = "未填写接口地址"
                withContext(Dispatchers.Main) { onFallbackToLocal?.invoke(err) }
                withContext(Dispatchers.Main) { speakShortReply(clean) }
                return TtsPlaybackResult(false, provider, 0L, err)
            }
            if (trimmedKey.isEmpty()) {
                val err = "未填写 API Key"
                withContext(Dispatchers.Main) { onFallbackToLocal?.invoke(err) }
                withContext(Dispatchers.Main) { speakShortReply(clean) }
                return TtsPlaybackResult(false, provider, 0L, err)
            }
            val result = trySpeakViaCustomApi(http, baseUrl, model, voice, trimmedKey, clean)
            usageTracker?.record(
                model = model.trim().ifEmpty { if (isFishAudioUrl(baseUrl)) "s3-pro" else "tts-1" },
                callType = AiUsageTracker.TYPE_TTS,
                inputTokens = AiMemoryRepository.estimateTokens(clean),
                outputTokens = 0,
                estimated = true,
                success = result.usedCloud,
                latencyMs = result.elapsedMs,
            )
            if (result.usedCloud) return result
            val err = result.errorSummary ?: "请求失败"
            withContext(Dispatchers.Main) { onFallbackToLocal?.invoke(err) }
            withContext(Dispatchers.Main) { speakShortReply(clean) }
            return result
        }
        withContext(Dispatchers.Main) {
            speakShortReply(clean)
        }
        return TtsPlaybackResult(false, "本地语音", 0L, null)
    }

    private suspend fun trySpeakViaCustomApi(
        http: OkHttpClient,
        baseUrl: String,
        model: String,
        voice: String,
        apiKey: String,
        cleanText: String,
    ): TtsPlaybackResult = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val isFish = isFishAudioUrl(baseUrl)
        val provider = if (isFish) "Fish Audio" else "云端语音"
        try {
            val cleanKey = AiKeyStore.normalizeApiKey(apiKey)
            val req = if (isFish) {
                val endpoint = normalizeFishAudioUrl(baseUrl)
                val payload = buildFishAudioPayload(cleanText.take(600), voice.trim())
                Request.Builder()
                    .url(endpoint)
                    .header("Authorization", "Bearer $cleanKey")
                    .header("Content-Type", "application/json")
                    .header("model", model.trim().ifEmpty { "s3-pro" })
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            } else {
                val endpoint = normalizeSpeechUrl(baseUrl)
                val payload = JSONObject()
                    .put("model", model.trim().ifBlank { "tts-1" })
                    .put("voice", voice.trim().ifBlank { "alloy" })
                    .put("input", cleanText.take(600))
                    .put("response_format", "mp3")
                Request.Builder()
                    .url(endpoint)
                    .header("Authorization", "Bearer $cleanKey")
                    .header("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
            }
            // Fish Audio / 云端 TTS 读超时放宽至 25s；严禁打印任何请求头或 Key
            val ttsClient = http.newBuilder()
                .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            val bytes = ttsClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val rawSnippet = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                    val cleanSnippet = sanitizeTtsError(rawSnippet, apiKey)
                    val msg = if (cleanSnippet.isNotBlank()) "HTTP ${resp.code}：$cleanSnippet" else "HTTP ${resp.code}"
                    return@withContext TtsPlaybackResult(false, provider, System.currentTimeMillis() - startedAt, msg)
                }
                resp.body?.bytes()
            }
            if (bytes == null || bytes.size < 256) {
                return@withContext TtsPlaybackResult(false, provider, System.currentTimeMillis() - startedAt, "空音频流")
            }
            val tmp = File(context.cacheDir, "tts_${System.currentTimeMillis()}.mp3")
            tmp.writeBytes(bytes)
            try {
                withContext(Dispatchers.Main) {
                    stopSpeaking()
                    apiTempFile = tmp
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        setDataSource(tmp.absolutePath)
                        setOnCompletionListener {
                            runCatching { it.release() }
                            if (apiAudioPlayer === it) apiAudioPlayer = null
                            runCatching { tmp.delete() }
                        }
                        setOnErrorListener { p, _, _ ->
                            runCatching { p.release() }
                            if (apiAudioPlayer === p) apiAudioPlayer = null
                            runCatching { tmp.delete() }
                            true
                        }
                        prepare()
                        start()
                    }
                    apiAudioPlayer = mp
                }
            } catch (_: Throwable) {
                runCatching { tmp.delete() }
                return@withContext TtsPlaybackResult(false, provider, System.currentTimeMillis() - startedAt, "解码失败")
            }
            TtsPlaybackResult(true, provider, System.currentTimeMillis() - startedAt, null)
        } catch (t: Throwable) {
            val summary = mapTtsThrowable(t, apiKey)
            TtsPlaybackResult(false, provider, System.currentTimeMillis() - startedAt, summary)
        }
    }

    /** 清洗后按自然标点短句队列朗读（默认语速 0.96f、音调 1.02f，句间停顿 180ms） */
    fun speakShortReply(raw: String) {
        val clean = ttsSanitizer(raw) ?: return
        val chunks = splitIntoNaturalSentences(clean)
        if (chunks.isEmpty()) return
        stopApiAudio()
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    enqueueSystemChunks(chunks)
                }
            }
        } else if (ttsReady) {
            enqueueSystemChunks(chunks)
        }
    }

    private fun enqueueSystemChunks(chunks: List<String>) {
        val engine = tts ?: return
        runCatching {
            engine.language = Locale.getDefault()
            engine.setSpeechRate(SYSTEM_SPEECH_RATE)
            engine.setPitch(SYSTEM_PITCH)
            chunks.forEachIndexed { idx, sentence ->
                val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(sentence, mode, null, "siftkeep_ai_$idx")
                if (idx < chunks.lastIndex) {
                    engine.playSilentUtterance(INTER_SENTENCE_PAUSE_MS, TextToSpeech.QUEUE_ADD, "siftkeep_pause_$idx")
                }
            }
        }
    }

    private fun stopApiAudio() {
        runCatching {
            apiAudioPlayer?.stop()
            apiAudioPlayer?.release()
        }
        apiAudioPlayer = null
        runCatching { apiTempFile?.delete() }
        apiTempFile = null
    }

    fun stopSpeaking() {
        stopApiAudio()
        runCatching { tts?.stop() }
    }

    fun release() {
        stopListening()
        stopApiAudio()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
    }

    companion object {
        const val SYSTEM_SPEECH_RATE = 0.96f
        const val SYSTEM_PITCH = 1.02f
        const val INTER_SENTENCE_PAUSE_MS = 180L

        internal fun isFishAudioUrl(baseUrl: String): Boolean =
            baseUrl.trim().lowercase(Locale.ROOT).contains("api.fish.audio")

        internal fun normalizeFishAudioUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/v1/tts") -> clean
                clean.endsWith("/v1") -> "$clean/tts"
                else -> "$clean/v1/tts"
            }
        }

        /** 构造 Fish Audio `/v1/tts` 请求体：`reference_id` 仅在非空时写入 */
        internal fun buildFishAudioPayload(cleanText: String, voiceRefId: String): JSONObject {
            val obj = JSONObject()
                .put("text", cleanText)
                .put("format", "mp3")
                .put("prosody", JSONObject().put("speed", 0.95))
            val trimmedVoice = voiceRefId.trim()
            if (trimmedVoice.isNotEmpty()) {
                obj.put("reference_id", trimmedVoice)
            }
            return obj
        }

        internal fun normalizeSpeechUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/audio/speech") -> clean
                clean.endsWith("/v1") -> "$clean/audio/speech"
                else -> "$clean/v1/audio/speech"
            }
        }

        /** 朗读前文本清洗管线：过滤 Markdown 符号（** / ## / `` / []() / - / ·）与 URL */
        fun ttsSanitizer(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("{") || trimmed.startsWith("[")) return null
            val cleaned = trimmed
                // 还原 Markdown 链接 [文本](url) -> 文本
                .replace(Regex("""\[([^]]+)]\([^)]+\)"""), "$1")
                // 去除裸 URL
                .replace(Regex("""https?://\S+"""), "")
                // 去除代码块与行内反引号、标题井号、加粗/斜体星号、引用符号、无序列表符号
                .replace(Regex("""```[\s\S]*?```"""), " ")
                .replace(Regex("""(?m)^\s*#{1,6}\s*"""), "")
                .replace(Regex("""(?m)^\s*[-*•·>]\s+"""), "")
                .replace("**", "")
                .replace("__", "")
                .replace("`", "")
                .replace("·", "，")
                .replace(Regex("""[ \t]+"""), " ")
                .replace(Regex("""\n{2,}"""), "\n")
                .trim()
                .take(420)
            return cleaned.ifEmpty { null }
        }

        /** 兼容旧单测别名 */
        fun sanitizeForTts(raw: String): String? = ttsSanitizer(raw)

        /** 按中英文句末标点自然切分为短句队列（避免长句一口气机读） */
        fun splitIntoNaturalSentences(clean: String): List<String> {
            return clean
                .split(Regex("""(?<=[。！？!?；;\n])"""))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .take(8)
        }

        /** 脱敏 TTS 响应体错误片段（剥离 HTML 标签、疑似 Key/Token，并截断至 60 字符） */
        internal fun sanitizeTtsError(raw: String, apiKey: String? = null): String {
            var s = raw
                .replace(Regex("""<[^>]+>"""), " ")
                .replace(Regex("""[\r\n\t]+"""), " ")
                .replace(Regex("""(?i)bearer\s+[A-Za-z0-9._\-]+"""), "Bearer ***")
                .replace(Regex("""\b(sk-[A-Za-z0-9_\-]{8,}|[A-Fa-f0-9]{24,}|[A-Za-z0-9_\-]{28,})\b"""), "***")
            val trimmedKey = apiKey?.trim().orEmpty()
            if (trimmedKey.length >= 6) {
                s = s.replace(trimmedKey, "***")
            }
            return s.replace(Regex("""\s{2,}"""), " ").trim().take(60)
        }

        /** 将网络/TLS/解析异常映射为简短脱敏中文诊断 */
        internal fun mapTtsThrowable(t: Throwable, apiKey: String? = null): String {
            return when (t) {
                is java.net.SocketTimeoutException -> "连接超时 (25s)"
                is java.net.UnknownHostException -> "无法解析域名"
                is javax.net.ssl.SSLException -> "TLS 握手失败"
                is java.net.ConnectException -> "无法连接服务器"
                else -> {
                    val detail = sanitizeTtsError(t.message.orEmpty(), apiKey)
                    if (detail.isNotBlank()) "${t.javaClass.simpleName}: $detail".take(60)
                    else t.javaClass.simpleName
                }
            }
        }
    }
}
