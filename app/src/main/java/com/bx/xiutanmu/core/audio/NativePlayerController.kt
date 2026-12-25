package com.bx.xiutanmu.core.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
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

/** 播放队列循环模式 */
enum class PlayMode(val label: String) {
    SEQUENTIAL("顺序"),
    SHUFFLE("随机"),
    REPEAT_ALL("列表循环"),
    REPEAT_ONE("单曲循环"),
}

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
    val playMode: PlayMode = PlayMode.SEQUENTIAL,
    val queue: List<DownloadEntity> = emptyList(),
    val queueIndex: Int = -1,
    val sleepRemainingMin: Int = 0,
    val sleepRemainingSec: Int = 0,
    val sleepAfterCurrent: Boolean = false,
    val firstFrameRendered: Boolean = false,
    val previewBlackoutHint: String? = null,
    val missingTrackHint: String? = null,
    val previewHeaders: Map<String, String> = emptyMap(),
    val minimized: Boolean = false,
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
    private val onItemOpened: ((DownloadEntity) -> Unit)? = null,
) {
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var companionAudioPlayer: MediaPlayer? = null
    @Volatile
    private var currentSurface: Surface? = null
    @Volatile
    private var currentHolder: SurfaceHolder? = null
    private var tickJob: Job? = null
    private var sleepJob: Job? = null
    private var firstFrameGuardJob: Job? = null
    private var queue: List<DownloadEntity> = emptyList()
    private var queueIndex: Int = -1

    /** 按场景/播单连播多条本地媒体 */
    fun openQueue(items: List<DownloadEntity>, defaultSpeed: Float = 1.0f, startIndex: Int = 0) {
        if (items.isEmpty()) return
        queue = items.toList()
        queueIndex = startIndex.coerceIn(0, queue.lastIndex)
        openInternal(queue[queueIndex], defaultSpeed, keepQueue = true)
    }

    /** 打开条目并直接跳转到指定秒数（用于 FTS 全文搜索命中带时间戳逐字稿） */
    fun openAtPosition(item: DownloadEntity, positionMs: Long, defaultSpeed: Float = 1.0f) {
        val patched = item.copy(lastPositionMs = positionMs.coerceAtLeast(0L))
        openInternal(patched, defaultSpeed, keepQueue = false)
    }

    /** 将条目追加到当前播放队列（若当前无队列则自动以当前项为起点建队） */
    fun appendToQueue(item: DownloadEntity): Boolean {
        val currentList = if (queue.isNotEmpty()) queue.toMutableList() else listOfNotNull(_state.value.activeItem).toMutableList()
        if (currentList.any { it.id == item.id }) return false
        currentList += item
        queue = currentList
        if (queueIndex < 0 && _state.value.activeItem != null) queueIndex = 0
        _state.update { it.copy(queue = queue, queueIndex = queueIndex) }
        return true
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices) return
        val list = queue.toMutableList()
        list.removeAt(index)
        queue = list
        if (queue.isEmpty()) {
            queueIndex = -1
        } else if (index < queueIndex) {
            queueIndex--
        } else if (index == queueIndex) {
            queueIndex = queueIndex.coerceAtMost(queue.lastIndex)
        }
        _state.update { it.copy(queue = queue, queueIndex = queueIndex) }
    }

    fun moveQueueItem(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices || from == to) return
        val list = queue.toMutableList()
        val moved = list.removeAt(from)
        list.add(to, moved)
        queue = list
        queueIndex = when {
            queueIndex == from -> to
            from < queueIndex && to >= queueIndex -> queueIndex - 1
            from > queueIndex && to <= queueIndex -> queueIndex + 1
            else -> queueIndex
        }
        _state.update { it.copy(queue = queue, queueIndex = queueIndex) }
    }

    fun playAtQueueIndex(index: Int) {
        if (index !in queue.indices) return
        queueIndex = index
        openInternal(queue[index], _state.value.speed, keepQueue = true)
    }

    /** 四态循环切换：顺序 → 随机 → 列表循环 → 单曲循环 */
    fun togglePlayMode(): PlayMode {
        val modes = PlayMode.entries
        val nextMode = modes[(modes.indexOf(_state.value.playMode) + 1) % modes.size]
        val isSingleLoop = nextMode == PlayMode.REPEAT_ONE
        runCatching { player?.isLooping = isSingleLoop }
        _state.update { it.copy(playMode = nextMode, looping = isSingleLoop) }
        return nextMode
    }

    fun next(): Boolean {
        if (queue.isEmpty()) return false
        val nextIdx = computeNextIndex(queue.size, queueIndex, _state.value.playMode)
        if (nextIdx < 0) return false
        queueIndex = nextIdx
        openInternal(queue[queueIndex], _state.value.speed, keepQueue = true)
        return true
    }

    fun prev(): Boolean {
        if (queue.isEmpty()) return false
        val prevIdx = when {
            queueIndex > 0 -> queueIndex - 1
            _state.value.playMode == PlayMode.REPEAT_ALL -> queue.lastIndex
            else -> -1
        }
        if (prevIdx < 0) return false
        queueIndex = prevIdx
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

    /** 快进/快退指定毫秒数（如 +15_000L / -15_000L），供锁屏与蓝牙播控调用 */
    fun seekBy(deltaMs: Long) {
        val cur = _state.value
        val base = runCatching { player?.currentPosition?.toLong() }.getOrNull() ?: cur.positionMs
        val maxDur = cur.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (base + deltaMs).coerceIn(0L, maxDur)
        seekTo(target)
    }

    /** 响应系统 AudioFocus 临时压低音量（如导航播报）或恢复正常音量 */
    fun setDuckVolume(ducked: Boolean) {
        val vol = if (ducked) 0.25f else 1.0f
        runCatching { player?.setVolume(vol, vol) }
        runCatching { companionAudioPlayer?.setVolume(vol, vol) }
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
                bindCurrentOutputSurface(this)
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
        if (item.id > 0L) onItemOpened?.invoke(item)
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
        val prevMode = _state.value.playMode
        if (!keepQueue) {
            queue = listOf(item)
            queueIndex = 0
        }
        _state.value = PlayerState(
            activeItem = item,
            positionMs = item.lastPositionMs,
            durationMs = item.durationMs,
            speed = defaultSpeed,
            looping = prevMode == PlayMode.REPEAT_ONE,
            playMode = prevMode,
            queue = queue,
            queueIndex = queueIndex,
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
                bindCurrentOutputSurface(this)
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
                    runCatching { ready.isLooping = _state.value.playMode == PlayMode.REPEAT_ONE }
                    ready.start()
                    AudioPlaybackService.start(
                        context = context,
                        title = item.fileName,
                        isPlaying = true,
                        positionMs = ready.currentPosition.toLong(),
                        durationMs = dur,
                        speed = defaultSpeed,
                    )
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

    private fun bindCurrentOutputSurface(mp: MediaPlayer) {
        val s = currentSurface
        val h = currentHolder
        when {
            s != null && s.isValid -> runCatching { mp.setSurface(s) }
            h != null -> runCatching { mp.setDisplay(h) }
        }
    }

    /** 绑定 TextureView 的 Surface，切集时自动重绑到新 MediaPlayer，彻底根治第 2/3 条无画面卡死 */
    fun attachOutputSurface(surface: Surface?) {
        currentSurface = surface
        currentHolder = null
        runCatching { player?.setSurface(surface) }
    }

    fun attachSurface(holder: SurfaceHolder?) {
        currentHolder = holder
        currentSurface = null
        runCatching { player?.setDisplay(holder) }
    }

    fun togglePlayPause() {
        val mp = player ?: return
        val item = _state.value.activeItem ?: return
        if (mp.isPlaying) {
            mp.pause()
            runCatching { companionAudioPlayer?.pause() }
            val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
            _state.update { it.copy(isPlaying = false, positionMs = pos) }
            AudioPlaybackService.start(context, item.fileName, isPlaying = false, positionMs = pos, durationMs = _state.value.durationMs, speed = _state.value.speed)
            saveProgressNow(pos)
        } else {
            mp.start()
            runCatching { companionAudioPlayer?.start() }
            val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
            _state.update { it.copy(isPlaying = true, positionMs = pos) }
            AudioPlaybackService.start(context, item.fileName, isPlaying = true, positionMs = pos, durationMs = _state.value.durationMs, speed = _state.value.speed)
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

    /** 收起为底部迷你续播条：音频保持继续播放，视频暂停并保存进度以便随时续播 */
    fun minimize() {
        val cur = _state.value.activeItem ?: return
        val isAudio = cur.kind == "AUDIO" || cur.mimeType.startsWith("audio/")
        val pos = runCatching { player?.currentPosition?.toLong() }.getOrNull() ?: _state.value.positionMs
        saveProgressNow(pos)
        if (!isAudio) {
            pause()
        }
        _state.update { it.copy(minimized = true, positionMs = pos) }
    }

    /** 从迷你续播条展开回全屏播放器 */
    fun expand() {
        if (_state.value.activeItem == null) return
        _state.update { it.copy(minimized = false) }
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

    companion object {
        /** 纯 Kotlin 可单测：按播放模式计算下一曲索引（-1 表示队列播放结束） */
        internal fun computeNextIndex(size: Int, currentIndex: Int, mode: PlayMode): Int {
            if (size <= 0) return -1
            return when (mode) {
                PlayMode.REPEAT_ONE -> currentIndex.coerceIn(0, size - 1)
                PlayMode.SEQUENTIAL -> if (currentIndex + 1 < size) currentIndex + 1 else -1
                PlayMode.REPEAT_ALL -> (currentIndex + 1) % size
                PlayMode.SHUFFLE -> {
                    if (size == 1) 0
                    else {
                        val candidates = (0 until size).filter { it != currentIndex }
                        candidates.random()
                    }
                }
            }
        }
    }
}
