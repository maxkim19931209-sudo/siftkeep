package com.bx.xiutanmu.core.ai

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * 原生语音识别（SpeechRecognizer）与原生语音播报（TextToSpeech）封装（零第三方 SDK）。
 * 录音权限由调用方在用户首次点击麦克风时按需申请。
 */
class NativeVoiceHelper(private val context: Context) {

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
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

    /** 朗读简短最终回复（自动跳过长列表与 JSON） */
    fun speakShortReply(raw: String) {
        val clean = sanitizeForTts(raw) ?: return
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) {
                    runCatching { tts?.language = Locale.getDefault() }
                    runCatching { tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "siftkeep_ai") }
                }
            }
        } else if (ttsReady) {
            runCatching { tts?.language = Locale.getDefault() }
            runCatching { tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "siftkeep_ai") }
        }
    }

    fun stopSpeaking() {
        runCatching { tts?.stop() }
    }

    fun release() {
        stopListening()
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        ttsReady = false
    }

    companion object {
        /** 过滤 JSON、Markdown 符号与过长列表，仅保留适合播报的简短正文 */
        fun sanitizeForTts(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("{") || trimmed.startsWith("[")) return null
            val lines = trimmed.lines().filter { it.isNotBlank() }
            // 超过 6 行的长列表不强制朗读全文，只取前 2 句摘要
            val candidate = if (lines.size > 6) lines.take(2).joinToString(" ") else trimmed
            val cleaned = candidate
                .replace("**", "")
                .replace("`", "")
                .replace(Regex("https?://\\S+"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(160)
            return cleaned.ifEmpty { null }
        }
    }
}
