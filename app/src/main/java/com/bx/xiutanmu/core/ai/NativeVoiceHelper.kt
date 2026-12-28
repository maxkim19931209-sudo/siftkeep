package com.bx.xiutanmu.core.ai

import android.content.Context
import android.content.Intent
import android.os.Build
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * 原生语音识别（SpeechRecognizer）与情感/系统语音播报封装（零第三方 SDK）：
 * - 录音权限仅首次点击麦克风时按需申请；
 * - 朗读前经 [ttsSanitizer] 过滤 Markdown 符号与 URL，按自然标点切分为短句队列播报，句间插入轻量停顿；
 * - 系统 TTS 默认语速 0.96f、音调 1.02f；可选接入 OpenAI 兼容 `/v1/audio/speech` 拟真语音接口，失败时平滑回落系统 TTS。
 */
class NativeVoiceHelper(private val context: Context) {

    /** 语音朗读实时状态（供 UI 展示「合成中 / 朗读中」并支持随时打断） */
    enum class TtsState { IDLE, SYNTHESIZING, SPEAKING }

    private val _ttsState = MutableStateFlow(TtsState.IDLE)
    val ttsState: StateFlow<TtsState> = _ttsState.asStateFlow()

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var apiAudioPlayer: MediaPlayer? = null
    private var apiTempFile: File? = null
    private val playGeneration = AtomicLong(0L)
    private val activeCalls = CopyOnWriteArrayList<Call>()
    private val activeTempFiles = CopyOnWriteArrayList<File>()
    private val released = AtomicBoolean(false)

    @Volatile
    private var activeTtsJob: Job? = null

    @Volatile
    private var voiceEnabledProvider: () -> Boolean = { true }

    @Volatile
    private var pageVisibleProvider: () -> Boolean = { true }

    /** 绑定外部声音开关与对话页可见态守卫，供开播前双校验防延迟回调“诈尸”出声 */
    fun attachPlaybackGuard(
        isVoiceEnabled: () -> Boolean,
        isPageVisible: () -> Boolean,
    ) {
        voiceEnabledProvider = isVoiceEnabled
        pageVisibleProvider = isPageVisible
    }

    /** 登记外部协程 Job，便于 stopAndCancelAll() 立即取消 */
    fun trackPlaybackJob(job: Job?) {
        activeTtsJob = job
    }

    fun currentGeneration(): Long = playGeneration.get()

    private fun canPlayForGeneration(expectedGen: Long): Boolean {
        return !released.get() && canStartPlayback(
            currentGeneration = playGeneration.get(),
            expectedGeneration = expectedGen,
            voiceEnabled = runCatching { voiceEnabledProvider() }.getOrDefault(false),
            pageVisible = runCatching { pageVisibleProvider() }.getOrDefault(false),
        )
    }

    @Volatile
    private var sessionActive = false
    private var sessionToken = 0L

    fun isSpeechAvailable(): Boolean {
        val onDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        } else {
            false
        }
        return onDevice || SpeechRecognizer.isRecognitionAvailable(context)
    }

    fun startListening(
        onPartial: (String) -> Unit,
        onRmsChanged: (Float) -> Unit,
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onEnded: () -> Unit,
    ) {
        stopListening()
        val useOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        if (!useOnDevice && !SpeechRecognizer.isRecognitionAvailable(context)) {
            onError(
                if (AiLocale.isEnglish()) {
                    "Offline speech service unavailable. Use your keyboard's mic button, download an offline voice pack, or enable local ASR in Plugin Center."
                } else {
                    "本机暂未就绪离线语音服务，可点输入法自带麦克风，或在系统设置下载离线语音包 / 插件中心启用本地 ASR"
                },
            )
            onEnded()
            return
        }
        val token = ++sessionToken
        sessionActive = true
        val sr = if (useOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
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
                val isEn = AiLocale.isEnglish()
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> ""
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        if (isEn) "Microphone permission required" else "缺少录音权限"
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                    SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                    -> if (isEn) {
                        "Offline speech pack unavailable or timed out. Tap your keyboard's mic button, install an offline voice pack, or enable local ASR."
                    } else {
                        "本机离线语音包未就绪或网络超时：建议直接点键盘自带语音按钮，或在系统设置下载离线语音包 / 插件中心启用本地 ASR"
                    }
                    else -> if (isEn) "Voice recognition unavailable right now" else "语音识别暂不可用"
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
            // 优先使用本机离线识别，贴合「所有倾诉仅保存在本机」承诺
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            sessionActive = false
            onError(
                if (AiLocale.isEnglish()) "Failed to start offline speech recognition" else "启动本地语音识别失败",
            )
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
        fallbackApiKey: String? = null,
        usageTracker: AiUsageTracker? = null,
        onFallbackToLocal: ((String) -> Unit)? = null,
    ): TtsPlaybackResult {
        val clean = ttsSanitizer(raw) ?: return TtsPlaybackResult(false, "本地语音", 0L, "文本为空")
        // 开播前先做门禁校验：若声音开关已关或对话页已不可见，直接放弃，绝不发请求或出声
        val initialGen = playGeneration.get()
        if (!canPlayForGeneration(initialGen)) {
            return TtsPlaybackResult(false, "本地语音", 0L, null)
        }
        val trimmedKey = AiKeyStore.normalizeApiKey(apiKey)
        val trimmedFallbackKey = AiKeyStore.normalizeApiKey(fallbackApiKey)
        val isMiMo = isMiMoTts(model, baseUrl)
        val provider = when {
            isMiMo -> "MiMo TTS"
            isFishAudioUrl(baseUrl) -> "Fish Audio"
            else -> "云端语音"
        }
        if (useCustomApi) {
            if (http == null || baseUrl.isBlank()) {
                val err = "未填写接口地址"
                if (canPlayForGeneration(initialGen)) {
                    withContext(Dispatchers.Main) { onFallbackToLocal?.invoke(err) }
                    withContext(Dispatchers.Main) { speakShortReply(clean) }
                }
                return TtsPlaybackResult(false, provider, 0L, err)
            }
            val primaryKey = trimmedKey.ifEmpty { trimmedFallbackKey }
            if (primaryKey.isEmpty()) {
                val err = "未填写 API Key"
                if (canPlayForGeneration(initialGen)) {
                    withContext(Dispatchers.Main) { onFallbackToLocal?.invoke(err) }
                    withContext(Dispatchers.Main) { speakShortReply(clean) }
                }
                return TtsPlaybackResult(false, provider, 0L, err)
            }
            var (myGen, result) = trySpeakViaCustomApi(http, baseUrl, model, voice, primaryKey, clean, forceBearer = false)
            // 若为 MiMo TTS 报 401：先尝试用 ASR Key + api-key；若仍 401（如国内 Token Plan 集群要求 Bearer），自动切换 Bearer 重试
            if (!result.usedCloud && isMiMo && result.errorSummary?.contains("401") == true && canPlayForGeneration(myGen)) {
                val candidateKeys = buildList {
                    if (trimmedFallbackKey.isNotEmpty() && trimmedFallbackKey != primaryKey) add(trimmedFallbackKey)
                    add(primaryKey)
                }
                for (candKey in candidateKeys) {
                    if (!canPlayForGeneration(myGen)) break
                    if (candKey != primaryKey) {
                        val r1 = trySpeakViaCustomApi(http, baseUrl, model, voice, candKey, clean, forceBearer = false)
                        myGen = r1.first
                        result = r1.second
                        if (result.usedCloud || result.errorSummary?.contains("401") != true) break
                    }
                    val r2 = trySpeakViaCustomApi(http, baseUrl, model, voice, candKey, clean, forceBearer = true)
                    myGen = r2.first
                    result = r2.second
                    if (result.usedCloud || result.errorSummary?.contains("401") != true) break
                }
            }
            // 若已被 stopAndCancelAll() 打断或用户已关声音/退页面，严禁回落系统 TTS 或弹提示
            if (!canPlayForGeneration(myGen)) {
                return TtsPlaybackResult(false, provider, result.elapsedMs, null)
            }
            usageTracker?.record(
                model = model.trim().ifEmpty {
                    when {
                        isMiMo -> DEFAULT_MIMO_TTS_MODEL
                        isFishAudioUrl(baseUrl) -> "s3-pro"
                        else -> "tts-1"
                    }
                },
                callType = AiUsageTracker.TYPE_TTS,
                inputTokens = AiMemoryRepository.estimateTokens(clean),
                outputTokens = 0,
                estimated = true,
                success = result.usedCloud,
                latencyMs = result.elapsedMs,
            )
            if (result.usedCloud) return result
            val err = result.errorSummary ?: "请求失败"
            if (canPlayForGeneration(myGen)) {
                withContext(Dispatchers.Main) { onFallbackToLocal?.invoke(err) }
                withContext(Dispatchers.Main) { speakShortReply(clean) }
            }
            return result
        }
        if (canPlayForGeneration(initialGen)) {
            withContext(Dispatchers.Main) {
                speakShortReply(clean)
            }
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
        forceBearer: Boolean = false,
    ): Pair<Long, TtsPlaybackResult> = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val isMiMo = isMiMoTts(model, baseUrl)
        val isFish = !isMiMo && isFishAudioUrl(baseUrl)
        val provider = when {
            isMiMo -> "MiMo TTS"
            isFish -> "Fish Audio"
            else -> "云端语音"
        }
        val audioExt = "mp3"
        val chunks = splitForFastFirstAudio(cleanText)
        if (chunks.isEmpty()) {
            return@withContext playGeneration.get() to TtsPlaybackResult(false, provider, 0L, "文本为空")
        }
        withContext(Dispatchers.Main) { stopMediaAndCallsOnly() }
        val myGen = playGeneration.incrementAndGet()
        if (!canPlayForGeneration(myGen)) {
            _ttsState.value = TtsState.IDLE
            return@withContext myGen to TtsPlaybackResult(false, provider, 0L, null)
        }
        _ttsState.value = TtsState.SYNTHESIZING

        val cleanKey = AiKeyStore.normalizeApiKey(apiKey)
        val ttsClient = http.newBuilder()
            .readTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .build()

        fun synthesizeChunk(text: String): Result<ByteArray> = runCatching {
            if (!canPlayForGeneration(myGen)) throw IllegalStateException("CANCELED")
            val req = when {
                isMiMo -> {
                    val endpoint = normalizeMiMoChatCompletionsUrl(baseUrl)
                    val payload = buildMiMoTtsPayload(
                        cleanText = text,
                        model = model,
                        voice = voice,
                        stream = false,
                    )
                    val b = Request.Builder().url(endpoint)
                    if (forceBearer) {
                        b.header("Authorization", "Bearer $cleanKey")
                    } else {
                        AiKeyStore.applyAuthHeader(b, endpoint, cleanKey)
                    }
                    b.header("Content-Type", "application/json")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
                isFish -> {
                    val endpoint = normalizeFishAudioUrl(baseUrl)
                    val payload = buildFishAudioPayload(text, voice.trim())
                    AiKeyStore.applyAuthHeader(
                        Request.Builder().url(endpoint),
                        endpoint,
                        cleanKey,
                    )
                        .header("Content-Type", "application/json")
                        .header("model", model.trim().ifEmpty { "s3-pro" })
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
                else -> {
                    val endpoint = normalizeSpeechUrl(baseUrl)
                    val payload = JSONObject()
                        .put("model", model.trim().ifBlank { "tts-1" })
                        .put("voice", voice.trim().ifBlank { "alloy" })
                        .put("input", text)
                        .put("response_format", "mp3")
                    val b = Request.Builder().url(endpoint)
                    if (forceBearer) {
                        b.header("Authorization", "Bearer $cleanKey")
                    } else {
                        AiKeyStore.applyAuthHeader(b, endpoint, cleanKey)
                    }
                    b.header("Content-Type", "application/json")
                        .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()
                }
            }
            val call = ttsClient.newCall(req)
            activeCalls.add(call)
            try {
                call.execute().use { resp ->
                    if (!canPlayForGeneration(myGen)) throw IllegalStateException("CANCELED")
                    if (!resp.isSuccessful) {
                        val rawSnippet = runCatching { resp.body?.string().orEmpty() }.getOrDefault("")
                        val cleanSnippet = sanitizeTtsError(rawSnippet, apiKey)
                        _ttsState.value = TtsState.IDLE
                        com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError(
                            source = "tts",
                            urlOrHost = when {
                                isMiMo -> "mimo"
                                isFish -> "fish"
                                else -> "openai"
                            },
                            detail = "HTTP ${resp.code}: $cleanSnippet",
                            httpStatus = resp.code,
                        )
                        throw IllegalStateException(formatHttpTtsError(resp.code, cleanSnippet))
                    }
                    if (isMiMo) {
                        val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                        if (contentType.startsWith("audio/")) {
                            val bytes = resp.body?.bytes()
                            if (bytes == null || bytes.size < 256) throw IllegalStateException("空音频流")
                            bytes
                        } else {
                            val bodyStr = resp.body?.string().orEmpty()
                            val b64 = extractMiMoAudioBase64(bodyStr)
                                ?: throw IllegalStateException("未解析到 MiMo 音频数据")
                            val decoded = runCatching { Base64.getDecoder().decode(b64) }.getOrNull()
                            if (decoded == null || decoded.size < 256) throw IllegalStateException("MiMo 音频解码失败")
                            decoded
                        }
                    } else {
                        val bytes = resp.body?.bytes()
                        if (bytes == null || bytes.size < 256) throw IllegalStateException("空音频流")
                        bytes
                    }
                }
            } finally {
                activeCalls.remove(call)
            }
        }

        try {
            var firstAudioLatencyMs = 0L
            val res = coroutineScope {
                // 首句（25–45 字）优先请求抢播，播放同时并发预取下一句
                var currentDeferred: Deferred<Result<ByteArray>> = async(Dispatchers.IO) { synthesizeChunk(chunks[0]) }
                for (i in chunks.indices) {
                    if (!canPlayForGeneration(myGen)) {
                        currentDeferred.cancel()
                        break
                    }
                    val audioRes = currentDeferred.await()
                    if (!canPlayForGeneration(myGen)) break
                    if (audioRes.isFailure) {
                        val err = audioRes.exceptionOrNull()
                        if (i == 0) {
                            if (playGeneration.get() == myGen) _ttsState.value = TtsState.IDLE
                            val summary = if (err is IllegalStateException && !err.message.isNullOrBlank() && err.message != "CANCELED") {
                                err.message!!
                            } else {
                                mapTtsThrowable(err ?: IllegalStateException("请求失败"), apiKey)
                            }
                            return@coroutineScope TtsPlaybackResult(false, provider, System.currentTimeMillis() - startedAt, summary)
                        }
                        break
                    }
                    val nextDeferred: Deferred<Result<ByteArray>>? = if (i + 1 < chunks.size && canPlayForGeneration(myGen)) {
                        async(Dispatchers.IO) { synthesizeChunk(chunks[i + 1]) }
                    } else {
                        null
                    }
                    val tmp = File(context.cacheDir, "tts_${myGen}_$i.$audioExt")
                    tmp.writeBytes(audioRes.getOrThrow())
                    activeTempFiles.add(tmp)
                    if (i == 0) {
                        firstAudioLatencyMs = System.currentTimeMillis() - startedAt
                    }
                    // 播放前双校验：不满足直接丢弃音频，严禁开播
                    val playedOk = if (canPlayForGeneration(myGen)) {
                        playAudioFileBlocking(tmp, myGen)
                    } else {
                        false
                    }
                    runCatching { tmp.delete() }
                    activeTempFiles.remove(tmp)
                    if (!playedOk || !canPlayForGeneration(myGen)) {
                        nextDeferred?.cancel()
                        break
                    }
                    if (nextDeferred != null) {
                        currentDeferred = nextDeferred
                    }
                }
                if (playGeneration.get() == myGen) {
                    _ttsState.value = TtsState.IDLE
                }
                TtsPlaybackResult(true, provider, firstAudioLatencyMs.takeIf { it > 0L } ?: (System.currentTimeMillis() - startedAt), null)
            }
            myGen to res
        } catch (t: Throwable) {
            if (playGeneration.get() == myGen) _ttsState.value = TtsState.IDLE
            val summary = mapTtsThrowable(t, apiKey)
            myGen to TtsPlaybackResult(false, provider, System.currentTimeMillis() - startedAt, summary)
        }
    }

    /** 播放单个临时音频文件直至播放结束或被打断（开播前强制双校验） */
    private suspend fun playAudioFileBlocking(file: File, expectedGen: Long): Boolean {
        if (!canPlayForGeneration(expectedGen)) return false
        return withContext(Dispatchers.Main) {
            if (!canPlayForGeneration(expectedGen)) return@withContext false
            suspendCancellableCoroutine<Boolean> { cont ->
                try {
                    stopApiAudioOnly()
                    apiTempFile = file
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build(),
                        )
                        setDataSource(file.absolutePath)
                        setOnCompletionListener { player ->
                            runCatching { player.release() }
                            if (apiAudioPlayer === player) apiAudioPlayer = null
                            if (cont.isActive) cont.resume(true)
                        }
                        setOnErrorListener { player, _, _ ->
                            runCatching { player.release() }
                            if (apiAudioPlayer === player) apiAudioPlayer = null
                            if (cont.isActive) cont.resume(false)
                            true
                        }
                        prepare()
                        if (!canPlayForGeneration(expectedGen)) {
                            release()
                            if (cont.isActive) cont.resume(false)
                            return@apply
                        }
                        _ttsState.value = TtsState.SPEAKING
                        start()
                    }
                    apiAudioPlayer = mp
                    cont.invokeOnCancellation {
                        runCatching {
                            if (apiAudioPlayer === mp) {
                                mp.stop()
                                mp.release()
                                apiAudioPlayer = null
                            }
                        }
                    }
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(false)
                }
            }
        }
    }

    /** 清洗后按自然标点短句队列朗读（默认语速 0.96f、音调 1.02f，句间停顿 180ms；0 MB 系统兜底） */
    fun speakShortReply(raw: String) {
        val clean = ttsSanitizer(raw) ?: return
        val chunks = splitIntoNaturalSentences(clean)
        if (chunks.isEmpty()) return
        stopMediaAndCallsOnly()
        val myGen = playGeneration.incrementAndGet()
        if (!canPlayForGeneration(myGen)) {
            _ttsState.value = TtsState.IDLE
            return
        }
        _ttsState.value = TtsState.SYNTHESIZING
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady && canPlayForGeneration(myGen)) {
                    enqueueSystemChunks(chunks, myGen)
                } else if (playGeneration.get() == myGen) {
                    _ttsState.value = TtsState.IDLE
                }
            }
        } else if (ttsReady) {
            if (canPlayForGeneration(myGen)) {
                enqueueSystemChunks(chunks, myGen)
            } else {
                _ttsState.value = TtsState.IDLE
            }
        } else {
            _ttsState.value = TtsState.IDLE
        }
    }

    private fun enqueueSystemChunks(chunks: List<String>, myGen: Long) {
        if (!canPlayForGeneration(myGen)) {
            _ttsState.value = TtsState.IDLE
            return
        }
        val engine = tts ?: return
        val lastUtteranceId = "siftkeep_ai_${myGen}_${chunks.lastIndex}"
        runCatching {
            engine.setOnUtteranceProgressListener(
                object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (canPlayForGeneration(myGen)) {
                            _ttsState.value = TtsState.SPEAKING
                        } else {
                            runCatching { engine.stop() }
                            _ttsState.value = TtsState.IDLE
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId == lastUtteranceId && playGeneration.get() == myGen) {
                            _ttsState.value = TtsState.IDLE
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (playGeneration.get() == myGen) _ttsState.value = TtsState.IDLE
                    }
                },
            )
            engine.language = Locale.getDefault()
            engine.setSpeechRate(SYSTEM_SPEECH_RATE)
            engine.setPitch(SYSTEM_PITCH)
            chunks.forEachIndexed { idx, sentence ->
                val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
                engine.speak(sentence, mode, null, "siftkeep_ai_${myGen}_$idx")
                if (idx < chunks.lastIndex) {
                    engine.playSilentUtterance(INTER_SENTENCE_PAUSE_MS, TextToSpeech.QUEUE_ADD, "siftkeep_pause_${myGen}_$idx")
                }
            }
        }
    }

    private fun stopApiAudioOnly() {
        runCatching {
            apiAudioPlayer?.stop()
            apiAudioPlayer?.release()
        }
        apiAudioPlayer = null
    }

    private fun stopMediaAndCallsOnly() {
        stopApiAudioOnly()
        activeCalls.forEach { runCatching { it.cancel() } }
        activeCalls.clear()
        runCatching { apiTempFile?.delete() }
        apiTempFile = null
        activeTempFiles.forEach { runCatching { it.delete() } }
        activeTempFiles.clear()
        runCatching { tts?.stop() }
    }

    /**
     * 统一彻底打断入口：
     * 1) 立刻递增 playGeneration（使一切在途回调/预取/延迟音频立即失效）；
     * 2) 取消外层朗读协程 Job 与所有在途 HTTP 请求；
     * 3) 停止并释放 MediaPlayer 与系统 TextToSpeech；
     * 4) 清理临时文件并将 UI 状态复位为 IDLE。
     */
    fun stopAndCancelAll() {
        playGeneration.incrementAndGet()
        activeTtsJob?.cancel()
        activeTtsJob = null
        stopMediaAndCallsOnly()
        _ttsState.value = TtsState.IDLE
    }

    fun stopSpeaking() = stopAndCancelAll()

    fun release() {
        released.set(true)
        stopListening()
        stopAndCancelAll()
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
        const val DEFAULT_MIMO_TTS_MODEL = "mimo-v2.5-tts"
        const val DEFAULT_MIMO_TTS_VOICE = "mimo_default"
        const val DEFAULT_MIMO_TTS_STYLE = "语气温和简洁"

        /**
         * 播放前双校验（纯 Kotlin 可单测）：
         * 必须同时满足声音开关开启、AI 对话页可见、且会话版本号一致，任一不满足严禁开播。
         */
        internal fun canStartPlayback(
            currentGeneration: Long,
            expectedGeneration: Long,
            voiceEnabled: Boolean,
            pageVisible: Boolean,
        ): Boolean = voiceEnabled && pageVisible && currentGeneration == expectedGeneration

        /** 判断是否启用小米 MiMo-V2.5-TTS 原生分支（模型含 mimo-*-tts，或 Base URL 为 xiaomimimo.com 且模型含 tts/为空） */
        fun isMiMoTts(model: String, baseUrl: String = ""): Boolean {
            val m = model.trim().lowercase(Locale.ROOT)
            if (m.contains("mimo") && m.contains("tts")) return true
            val u = baseUrl.trim().lowercase(Locale.ROOT)
            return u.contains("xiaomimimo.com") && (m.isEmpty() || m.contains("tts"))
        }

        /** 规范化小米 MiMo Chat Completions 端点，兼容国内 Token Plan 与国际 api.xiaomimimo.com */
        internal fun normalizeMiMoChatCompletionsUrl(baseUrl: String): String {
            val clean = baseUrl.trim().trimEnd('/')
            return when {
                clean.endsWith("/chat/completions") -> clean
                clean.endsWith("/v1") -> "$clean/chat/completions"
                else -> "$clean/v1/chat/completions"
            }
        }

        /** 规范化 MiMo 音色名：留空或默认 OpenAI 音色 alloy 时回落 mimo_default，其余支持 冰糖/茉莉/苏打/白桦/Mia/Chloe/Milo/Dean 等原样透传 */
        internal fun normalizeMiMoVoice(voice: String): String {
            val trimmed = voice.trim()
            if (trimmed.isEmpty() || trimmed.equals("alloy", ignoreCase = true)) {
                return DEFAULT_MIMO_TTS_VOICE
            }
            return trimmed
        }

        /**
         * 构造小米 MiMo-V2.5-TTS 请求体：
         * - 可选 user 消息承载语气风格指令（不会被读出）；
         * - 必填 assistant 消息承载待朗读目标文本；
         * - audio 指定 format（非流式 wav，流式 pcm16）与 voice。
         */
        internal fun buildMiMoTtsPayload(
            cleanText: String,
            model: String = DEFAULT_MIMO_TTS_MODEL,
            voice: String = DEFAULT_MIMO_TTS_VOICE,
            stream: Boolean = false,
            stylePrompt: String = "",
        ): JSONObject {
            val messages = JSONArray()
            val trimmedStyle = stylePrompt.trim()
            if (trimmedStyle.isNotEmpty()) {
                messages.put(JSONObject().put("role", "user").put("content", trimmedStyle))
            }
            messages.put(JSONObject().put("role", "assistant").put("content", cleanText))
            val obj = JSONObject()
                .put("model", model.trim().ifEmpty { DEFAULT_MIMO_TTS_MODEL })
                .put("messages", messages)
                .put(
                    "audio",
                    JSONObject()
                        .put("format", if (stream) "pcm16" else "mp3")
                        .put("voice", normalizeMiMoVoice(voice)),
                )
            if (stream) {
                obj.put("stream", true)
            }
            return obj
        }

        /**
         * 从 MiMo TTS 响应体提取音频 Base64（兼容非流式 choices[0].message.audio.data 与流式 SSE choices[0].delta.audio.data）。
         */
        internal fun extractMiMoAudioBase64(bodyText: String): String? {
            val trimmed = bodyText.trim()
            if (trimmed.isEmpty()) return null
            // 1) 标准 JSON 响应
            if (trimmed.startsWith("{")) {
                val data = runCatching {
                    val root = JSONObject(trimmed)
                    val choice = root.optJSONArray("choices")?.optJSONObject(0)
                    val msgData = choice?.optJSONObject("message")?.optJSONObject("audio")?.optString("data").orEmpty()
                    val deltaData = choice?.optJSONObject("delta")?.optJSONObject("audio")?.optString("data").orEmpty()
                    msgData.ifBlank { deltaData }.trim()
                }.getOrNull()
                if (!data.isNullOrBlank()) return data
            }
            // 2) SSE 流式响应：拼接所有 data: {...} 帧里的 delta.audio.data
            val sb = StringBuilder()
            trimmed.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (!line.startsWith("data:")) return@forEach
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") return@forEach
                runCatching {
                    val root = JSONObject(payload)
                    val choice = root.optJSONArray("choices")?.optJSONObject(0)
                    val part = choice?.optJSONObject("delta")?.optJSONObject("audio")?.optString("data").orEmpty()
                        .ifBlank { choice?.optJSONObject("message")?.optJSONObject("audio")?.optString("data").orEmpty() }
                        .trim()
                    if (part.isNotEmpty()) sb.append(part)
                }
            }
            return sb.toString().ifBlank { null }
        }

        /** 将云端 TTS 非 2xx HTTP 状态码映射为简洁友好双语提示（绝不截断暴露原始 JSON） */
        internal fun formatHttpTtsError(
            code: Int,
            cleanSnippet: String,
            isEn: Boolean = AiLocale.isEnglish(),
        ): String = if (isEn) {
            when (code) {
                402 -> "Insufficient API credit"
                401 -> "Invalid or expired API Key (401)"
                403 -> "Access denied (403)"
                404 -> "Endpoint or model not found (404)"
                429 -> "Rate limit or quota exceeded (429)"
                else -> if (cleanSnippet.isNotBlank()) "HTTP $code: $cleanSnippet" else "HTTP $code"
            }
        } else {
            when (code) {
                402 -> "API 余额不足"
                401 -> "API Key 无效或已过期 (401)"
                403 -> "接口无访问权限 (403)"
                404 -> "接口地址或模型不存在 (404)"
                429 -> "请求过于频繁或额度受限 (429)"
                else -> if (cleanSnippet.isNotBlank()) "HTTP $code：$cleanSnippet" else "HTTP $code"
            }
        }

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

        /**
         * 云端 TTS 首句抢播切分器（纯 Kotlin 可单测）：
         * - 首句严格控制在 25–45 字以内优先合成开播（首音降至数秒内）；
         * - 后续短句适当聚合至 55–85 字并由后台并发预取，兼顾连贯与低延迟。
         */
        fun splitForFastFirstAudio(clean: String): List<String> {
            val raw = clean.trim()
            if (raw.isEmpty()) return emptyList()
            val sentences = raw.split(Regex("""(?<=[。！？!?；;\n])"""))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (sentences.isEmpty()) return listOf(raw.take(45))

            val chunks = mutableListOf<String>()
            val queue = ArrayDeque(sentences)

            // 构造首句：控制在 25–45 字以内，优先在句末标点或逗号处断句
            val firstBuf = StringBuilder()
            while (queue.isNotEmpty()) {
                val next = queue.first()
                if (firstBuf.isEmpty()) {
                    if (next.length <= 45) {
                        firstBuf.append(queue.removeFirst())
                        if (firstBuf.length >= 25) break
                    } else {
                        // 单句超 45 字：优先在 20..45 区间的逗号/顿号/冒号处切分
                        val cutIdx = (45 downTo 20).firstOrNull { idx ->
                            idx < next.length && next[idx] in charArrayOf('，', '、', ',', '：', ':')
                        }?.plus(1) ?: 42
                        firstBuf.append(next.substring(0, cutIdx).trim())
                        val rest = next.substring(cutIdx).trim()
                        queue.removeFirst()
                        if (rest.isNotEmpty()) queue.addFirst(rest)
                        break
                    }
                } else if (firstBuf.length + next.length <= 45) {
                    firstBuf.append(queue.removeFirst())
                    if (firstBuf.length >= 25) break
                } else {
                    break
                }
            }
            if (firstBuf.isNotEmpty()) chunks += firstBuf.toString()

            // 后续句子合并为 55–85 字的中短块，配合并发预取实现零停顿接播
            val buf = StringBuilder()
            while (queue.isNotEmpty()) {
                val s = queue.removeFirst()
                if (buf.isNotEmpty() && buf.length + s.length > 85) {
                    chunks += buf.toString()
                    buf.clear()
                }
                if (s.length > 100) {
                    if (buf.isNotEmpty()) {
                        chunks += buf.toString()
                        buf.clear()
                    }
                    s.chunked(80).forEach { chunks += it }
                } else {
                    buf.append(s)
                    if (buf.length >= 55) {
                        chunks += buf.toString()
                        buf.clear()
                    }
                }
            }
            if (buf.isNotEmpty()) chunks += buf.toString()
            return chunks.take(12)
        }

        /** 脱敏 TTS 响应体错误片段（剥离 HTML 标签、疑似 Key/Token，并截断至 60 字符） */
        internal fun sanitizeTtsError(raw: String, apiKey: String? = null): String {
            var s = raw
                .replace(Regex("""<[^>]+>"""), " ")
                .replace(Regex("""[\r\n\t]+"""), " ")
                .replace(Regex("""(?i)bearer\s+[A-Za-z0-9._\-]+"""), "Bearer ***")
                .replace(Regex("""(?i)api-key\s*[:=]\s*[A-Za-z0-9._\-]+"""), "api-key: ***")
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
