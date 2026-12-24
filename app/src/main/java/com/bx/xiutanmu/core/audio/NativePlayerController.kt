package com.bx.xiutanmu.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 播放器状态 */
data class PlayerState(
    val activeItem: DownloadEntity? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val coverUrl: String? = null,
    val speed: Float = 1.0f,
    val looping: Boolean = false,
    val sleepRemainingMin: Int = 0,
    val sleepRemainingSec: Int = 0,
    val sleepAfterCurrent: Boolean = false,
    val firstFrameRendered: Boolean = false,
    val previewBlackoutHint: String? = null,
    val missingTrackHint: String? = null,
    val previewHeaders: Map<String, String> = emptyMap(),
    val error: String? = null,
)

/**
 * 基于系统原生 [MediaPlayer] 的轻量播放器控制器（零 Media3/ffmpeg 依赖）。
 *
 * 支持：倍速、记住播放进度、单条循环、熄屏纯音频继续播放（挂 [AudioPlaybackService]）、睡眠定时关闭。
 */
class NativePlayerController(
    private val context: Context,
    private val dao: DownloadDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var companionAudioPlayer: MediaPlayer? = null
    private var tickJob: Job? = null
    private var sleepJob: Job? = null
    private var firstFrameGuardJob: Job? = null
    private var queue: List<DownloadEntity> = emptyList()
    private var queueIndex: Int = -1

    /** 按场景连播多条本地媒体 */
    fun openQueue(items: List<DownloadEntity>, defaultSpeed: Float = 1.0f) {
        if (items.isEmpty()) return
        queue = items
        queueIndex = 0
        openInternal(items[0], defaultSpeed, keepQueue = true)
    }

    fun next(): Boolean {
        if (queue.isEmpty() || queueIndex + 1 >= queue.size) return false
        queueIndex++
        openInternal(queue[queueIndex], _state.value.speed, keepQueue = true)
        return true
    }

    fun prev(): Boolean {
        if (queue.isEmpty() || queueIndex - 1 < 0) return false
        queueIndex--
        openInternal(queue[queueIndex], _state.value.speed, keepQueue = true)
        return true
    }

    private fun attachCompanionAudio(audioUrl: String, headers: Map<String, String>, speed: Float) {
        runCatching {
            companionAudioPlayer?.stop()
            companionAudioPlayer?.release()
        }
        companionAudioPlayer = null
        runCatching {
            val amp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                setDataSource(context, Uri.parse(audioUrl), headers)
                setOnPreparedListener { readyAudio ->
                    runCatching { readyAudio.playbackParams = readyAudio.playbackParams.setSpeed(speed) }
                    val mainPos = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
                    if (mainPos > 300) runCatching { readyAudio.seekTo(mainPos) }
                    if (runCatching { player?.isPlaying == true }.getOrDefault(false)) {
                        runCatching { readyAudio.start() }
                    }
                }
                setOnErrorListener { _, _, _ -> true }
                prepareAsync()
            }
            companionAudioPlayer = amp
        }
    }

    fun play() {
        val mp = player ?: return
        if (!mp.isPlaying) {
            runCatching { mp.start() }
            runCatching { companionAudioPlayer?.start() }
            _state.update { it.copy(isPlaying = true) }
        }
    }

    fun pause() {
        val mp = player ?: return
        if (mp.isPlaying) {
            runCatching { mp.pause() }
            runCatching { companionAudioPlayer?.pause() }
            _state.update { it.copy(isPlaying = false) }
        }
    }

    /** 直接带请求头预览已识别的网络流/直链；若页面含分离的互补音频轨，自动双轨同步播放实现有声有画 */
    fun openRemoteStream(
        url: String,
        title: String,
        mimeType: String,
        headers: Map<String, String>,
        coverUrl: String? = null,
        defaultSpeed: Float = 1.0f,
        companionAudioUrl: String? = null,
    ) {
        releasePlayer(saveProgress = true)
        val previewEntity = DownloadEntity(
            id = -1L,
            url = url,
            fileName = title,
            mimeType = mimeType,
            kind = if (mimeType.startsWith("audio/")) "AUDIO" else "VIDEO",
            status = "PREVIEW",
            contentUri = url,
        )
        _state.value = PlayerState(
            activeItem = previewEntity,
            coverUrl = coverUrl,
            speed = defaultSpeed,
            previewHeaders = headers,
        )
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                setDataSource(context, Uri.parse(url), headers)
                setOnVideoSizeChangedListener { _, w, h ->
                    if (w > 0 && h > 0) _state.update { it.copy(videoWidth = w, videoHeight = h, previewBlackoutHint = null) }
                }
                setOnInfoListener { _, what, _ ->
                    if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                        firstFrameGuardJob?.cancel()
                        _state.update { it.copy(firstFrameRendered = true, previewBlackoutHint = null) }
                    }
                    false
                }
                setOnPreparedListener { ready ->
                    val dur = ready.duration.toLong().coerceAtLeast(0L)
                    val vw = ready.videoWidth
                    val vh = ready.videoHeight
                    runCatching { ready.playbackParams = ready.playbackParams.setSpeed(defaultSpeed) }
                    ready.start()
                    AudioPlaybackService.start(context, title)
                    val isAudioOnlyTrack = !mimeType.startsWith("audio/") && (vw <= 0 || vh <= 0)
                    val trackHint = detectMissingTrackHint(ready, isAudioExpected = mimeType.startsWith("audio/"), vw = vw, vh = vh, isPreview = true)
                    val attachedCompanion = if (!companionAudioUrl.isNullOrBlank() && trackHint != null && trackHint.contains("缺少音轨")) {
                        attachCompanionAudio(companionAudioUrl, headers, defaultSpeed)
                        true
                    } else {
                        false
                    }
                    _state.update {
                        it.copy(
                            isPlaying = true,
                            durationMs = dur,
                            videoWidth = if (vw > 0) vw else it.videoWidth,
                            videoHeight = if (vh > 0) vh else it.videoHeight,
                            previewBlackoutHint = if (isAudioOnlyTrack) "当前为纯音频轨或视频编码不支持，建议保存后合并播放" else null,
                            missingTrackHint = if (attachedCompanion) null else trackHint,
                            error = null,
                        )
                    }
                    startTicker()
                    if (!mimeType.startsWith("audio/")) {
                        firstFrameGuardJob?.cancel()
                        firstFrameGuardJob = scope.launch {
                            delay(3_000L)
                            val cur = _state.value
                            if (cur.activeItem?.id == -1L && !cur.firstFrameRendered && cur.error == null) {
                                _state.update {
                                    it.copy(previewBlackoutHint = "首帧超 3 秒未出画面，此流需先保存至本地播放")
                                }
                            }
                        }
                    }
                }
                setOnCompletionListener {
                    if (_state.value.sleepAfterCurrent || !_state.value.looping) {
                        _state.update { it.copy(isPlaying = false, positionMs = it.durationMs, sleepAfterCurrent = false) }
                        AudioPlaybackService.stop(context)
                    }
                }
                setOnErrorListener { _, what, extra ->
                    com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError(
                        "player",
                        url,
                        "MediaPlayer preview error $what/$extra",
                    )
                    _state.update { it.copy(isPlaying = false, error = "预览失败（$what/$extra），建议下载后在「库」里播放") }
                    AudioPlaybackService.stop(context)
                    true
                }
                prepareAsync()
            }
            player = mp
        } catch (e: Throwable) {
            _state.update { it.copy(error = "无法预览：${e.message ?: e.javaClass.simpleName}") }
        }
    }

    /** 检测 MediaPlayer 当前音视频轨是否缺轨，返回简洁顶栏提示（正常双轨返回 null） */
    private fun detectMissingTrackHint(
        mp: MediaPlayer,
        isAudioExpected: Boolean,
        vw: Int,
        vh: Int,
        isPreview: Boolean,
    ): String? {
        if (isAudioExpected) return null
        val tracks = runCatching { mp.trackInfo }.getOrNull().orEmpty()
        if (tracks.isEmpty()) {
            return if (vw <= 0 || vh <= 0) {
                if (isPreview) "当前流仅含音频轨，保存时将尝试自动合并" else "该视频缺少画面轨"
            } else null
        }
        val hasVideo = (vw > 0 && vh > 0) || tracks.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO }
        val hasAudio = tracks.any { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO }
        return when {
            !hasVideo && hasAudio -> if (isPreview) "当前流缺少视频画面轨，保存时将自动合并" else "当前文件仅含音频轨"
            hasVideo && !hasAudio -> if (isPreview) "当前流缺少音轨，保存时将尝试自动合并" else "当前视频无音轨（静音流）"
            else -> null
        }
    }

    fun open(item: DownloadEntity, defaultSpeed: Float = 1.0f) {
        openInternal(item, defaultSpeed, keepQueue = false)
    }

    private fun openInternal(item: DownloadEntity, defaultSpeed: Float, keepQueue: Boolean) {
        if (!keepQueue) {
            queue = emptyList()
            queueIndex = -1
        }
        releasePlayer(saveProgress = true)
        val uriStr = item.contentUri ?: run {
            _state.value = PlayerState(activeItem = item, error = "找不到本地文件")
            return
        }
        val prevSleepAfter = _state.value.sleepAfterCurrent
        val prevSleepSec = _state.value.sleepRemainingSec
        val prevSleepMin = _state.value.sleepRemainingMin
        _state.value = PlayerState(
            activeItem = item,
            positionMs = item.lastPositionMs,
            durationMs = item.durationMs,
            speed = defaultSpeed,
            sleepAfterCurrent = prevSleepAfter,
            sleepRemainingSec = prevSleepSec,
            sleepRemainingMin = prevSleepMin,
        )
        try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                setDataSource(context, Uri.parse(uriStr))
                setOnVideoSizeChangedListener { _, w, h ->
                    if (w > 0 && h > 0) _state.update { it.copy(videoWidth = w, videoHeight = h) }
                }
                setOnPreparedListener { ready ->
                    val dur = ready.duration.toLong().coerceAtLeast(0L)
                    val vw = ready.videoWidth
                    val vh = ready.videoHeight
                    if (dur > 0L) scope.launch(Dispatchers.IO) { dao.updateDurationIfMissing(item.id, dur) }
                    if (item.lastPositionMs in 1_000L until (dur - 2_000L).coerceAtLeast(1_000L)) {
                        runCatching { ready.seekTo(item.lastPositionMs.toInt()) }
                    }
                    runCatching { ready.playbackParams = ready.playbackParams.setSpeed(defaultSpeed) }
                    ready.start()
                    AudioPlaybackService.start(context, item.fileName)
                    val localAudio = item.mimeType.startsWith("audio/") || item.kind == "AUDIO"
                    val trackHint = detectMissingTrackHint(ready, isAudioExpected = localAudio, vw = vw, vh = vh, isPreview = false)
                    _state.update {
                        it.copy(
                            isPlaying = true,
                            missingTrackHint = trackHint,
                            durationMs = dur,
                            videoWidth = if (vw > 0) vw else it.videoWidth,
                            videoHeight = if (vh > 0) vh else it.videoHeight,
                            error = null,
                        )
                    }
                    startTicker()
                }
                setOnCompletionListener {
                    if (_state.value.sleepAfterCurrent) {
                        _state.update { it.copy(isPlaying = false, positionMs = it.durationMs, sleepAfterCurrent = false) }
                        AudioPlaybackService.stop(context)
                        saveProgressNow(0L)
                    } else if (!_state.value.looping) {
                        saveProgressNow(0L)
                        if (!next()) {
                            _state.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
                            AudioPlaybackService.stop(context)
                        }
                    }
                }
                setOnErrorListener { _, what, extra ->
                    com.bx.xiutanmu.core.diagnostics.DiagnosticsLog.recordRuntimeError(
                        "player",
                        item.url,
                        "MediaPlayer error $what/$extra",
                    )
                    _state.update { it.copy(isPlaying = false, error = "系统原生播放器不支持此编码（$what/$extra），可点右上角用外部播放器打开") }
                    AudioPlaybackService.stop(context)
                    true
                }
                prepareAsync()
            }
            player = mp
        } catch (e: Throwable) {
            _state.update { it.copy(error = "无法播放：${e.message ?: e.javaClass.simpleName}") }
        }
    }

    fun attachSurface(holder: SurfaceHolder?) {
        runCatching { player?.setDisplay(holder) }
    }

    fun togglePlayPause() {
        val mp = player ?: return
        val item = _state.value.activeItem ?: return
        if (mp.isPlaying) {
            mp.pause()
            runCatching { companionAudioPlayer?.pause() }
            _state.update { it.copy(isPlaying = false) }
            AudioPlaybackService.stop(context)
            saveProgressNow(mp.currentPosition.toLong())
        } else {
            mp.start()
            runCatching { companionAudioPlayer?.start() }
            _state.update { it.copy(isPlaying = true) }
            AudioPlaybackService.start(context, item.fileName)
        }
    }

    fun seekTo(ms: Long) {
        val mp = player ?: return
        val clamped = ms.coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
        runCatching { mp.seekTo(clamped.toInt()) }
        runCatching { companionAudioPlayer?.seekTo(clamped.toInt()) }
        _state.update { it.copy(positionMs = clamped) }
    }

    fun setSpeed(speed: Float) {
        val mp = player
        if (mp != null) {
            runCatching { mp.playbackParams = mp.playbackParams.setSpeed(speed) }
        }
        runCatching { companionAudioPlayer?.let { it.playbackParams = it.playbackParams.setSpeed(speed) } }
        _state.update { it.copy(speed = speed) }
    }

    fun toggleLooping() {
        val next = !_state.value.looping
        runCatching { player?.isLooping = next }
        _state.update { it.copy(looping = next) }
    }

    /** 设置睡眠定时：播完当前条自动停 */
    fun setSleepAfterCurrent() {
        sleepJob?.cancel()
        runCatching { player?.isLooping = false }
        _state.update { it.copy(sleepRemainingMin = 0, sleepRemainingSec = 0, sleepAfterCurrent = true, looping = false) }
    }

    /** 设置睡眠定时关闭（0 表示关闭定时；每秒实时递减倒计时） */
    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        if (minutes <= 0) {
            _state.update { it.copy(sleepRemainingMin = 0, sleepRemainingSec = 0, sleepAfterCurrent = false) }
            return
        }
        val totalSec = minutes * 60
        _state.update { it.copy(sleepRemainingMin = minutes, sleepRemainingSec = totalSec, sleepAfterCurrent = false) }
        sleepJob = scope.launch {
            var leftSec = totalSec
            while (leftSec > 0 && isActive) {
                delay(1_000L)
                leftSec--
                _state.update { it.copy(sleepRemainingSec = leftSec, sleepRemainingMin = (leftSec + 59) / 60) }
            }
            if (leftSec == 0) {
                val mp = player
                if (mp != null && mp.isPlaying) {
                    mp.pause()
                    _state.update { it.copy(isPlaying = false) }
                    AudioPlaybackService.stop(context)
                    saveProgressNow(mp.currentPosition.toLong())
                }
            }
        }
    }

    fun close() {
        releasePlayer(saveProgress = true)
        _state.value = PlayerState()
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            var tick = 0
            while (isActive) {
                delay(500L)
                val mp = player ?: break
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
                _state.update { it.copy(positionMs = pos) }
                if (++tick % 10 == 0 && runCatching { mp.isPlaying }.getOrDefault(false)) {
                    saveProgressNow(pos)
                }
            }
        }
    }

    private fun saveProgressNow(posMs: Long) {
        val item = _state.value.activeItem ?: return
        if (item.id <= 0L) return // 在线预览条目不写库
        scope.launch(Dispatchers.IO) {
            dao.updatePlayback(item.id, posMs.coerceAtLeast(0L), System.currentTimeMillis())
        }
    }

    private fun releasePlayer(saveProgress: Boolean) {
        tickJob?.cancel()
        sleepJob?.cancel()
        val mp = player
        if (mp != null) {
            if (saveProgress) {
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
                saveProgressNow(pos)
            }
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        runCatching { companionAudioPlayer?.stop() }
        runCatching { companionAudioPlayer?.release() }
        companionAudioPlayer = null
        player = null
        AudioPlaybackService.stop(context)
    }
}
