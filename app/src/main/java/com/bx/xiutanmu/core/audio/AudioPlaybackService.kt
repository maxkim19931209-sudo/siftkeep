package com.bx.xiutanmu.core.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.bx.xiutanmu.MainActivity
import com.bx.xiutanmu.R
import com.bx.xiutanmu.XiutanmuApp
import java.io.File

/**
 * 轻量后台播放前台服务（`foregroundServiceType="mediaPlayback"`）：
 * - 接入系统原生 [MediaSession] 与 [Notification.MediaStyle]，零第三方依赖；
 * - 锁屏与通知栏支持：标题、封面缩略图、快退 15 秒 / 播放暂停 / 快进 15 秒 / 进度拖动；
 * - 监听 [AudioManager.ACTION_AUDIO_BECOMING_NOISY]：蓝牙耳机断开或耳机拔出时自动暂停；
 * - 完整处理 [AudioManager] 音频焦点：来电/导航临时失去焦点自动暂停或压低音量，焦点恢复后自动恢复。
 */
class AudioPlaybackService : Service() {

    private var mediaSession: MediaSession? = null
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var resumeOnFocusGain: Boolean = false
    private var noisyReceiverRegistered: Boolean = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                resumeOnFocusGain = false
                controllerOrNull()?.pause()
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        val ctrl = controllerOrNull() ?: return@OnAudioFocusChangeListener
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                ctrl.setDuckVolume(false)
                ctrl.pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (ctrl.state.value.isPlaying) {
                    resumeOnFocusGain = true
                    ctrl.pause()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ctrl.setDuckVolume(true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                ctrl.setDuckVolume(false)
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    ctrl.play()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AudioManager::class.java)
        ensureChannel()
        initMediaSession()
        registerNoisyReceiver()
    }

    private fun registerNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(becomingNoisyReceiver, filter, RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(becomingNoisyReceiver, filter)
            }
            noisyReceiverRegistered = true
        }
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        if (audioFocusRequest == null) {
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
        }
        audioFocusRequest?.let { runCatching { am.requestAudioFocus(it) } }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        audioFocusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "SiftkeepMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    requestAudioFocus()
                    controllerOrNull()?.play()
                }

                override fun onPause() {
                    resumeOnFocusGain = false
                    controllerOrNull()?.pause()
                }

                override fun onFastForward() {
                    controllerOrNull()?.seekBy(SEEK_STEP_MS)
                }

                override fun onRewind() {
                    controllerOrNull()?.seekBy(-SEEK_STEP_MS)
                }

                override fun onSkipToNext() {
                    controllerOrNull()?.next()
                }

                override fun onSkipToPrevious() {
                    controllerOrNull()?.prev()
                }

                override fun onSeekTo(pos: Long) {
                    controllerOrNull()?.seekTo(pos)
                }

                override fun onStop() {
                    resumeOnFocusGain = false
                    abandonAudioFocus()
                    controllerOrNull()?.pause()
                }
            })
            isActive = true
        }
        mediaSession = session
    }

    private fun controllerOrNull(): NativePlayerController? =
        runCatching { (application as XiutanmuApp).container.player }.getOrNull()

    private fun loadActiveCoverBitmap(): Bitmap? {
        val itemId = controllerOrNull()?.state?.value?.activeItem?.id ?: return null
        if (itemId <= 0L) return null
        val thumbFile = File(cacheDir, "thumbs_v2/$itemId.jpg")
        if (!thumbFile.exists()) return null
        return runCatching { BitmapFactory.decodeFile(thumbFile.absolutePath) }.getOrNull()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                resumeOnFocusGain = false
                abandonAudioFocus()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REWIND -> {
                controllerOrNull()?.seekBy(-SEEK_STEP_MS)
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                val ctrl = controllerOrNull()
                if (ctrl?.state?.value?.isPlaying != true) requestAudioFocus() else resumeOnFocusGain = false
                ctrl?.togglePlayPause()
                return START_NOT_STICKY
            }
            ACTION_FORWARD -> {
                controllerOrNull()?.seekBy(SEEK_STEP_MS)
                return START_NOT_STICKY
            }
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "正在后台播放"
        val isPlaying = intent?.getBooleanExtra(EXTRA_PLAYING, true) ?: true
        val posMs = intent?.getLongExtra(EXTRA_POSITION_MS, 0L) ?: 0L
        val durMs = intent?.getLongExtra(EXTRA_DURATION_MS, 0L) ?: 0L
        val speed = intent?.getFloatExtra(EXTRA_SPEED, 1.0f) ?: 1.0f
        if (isPlaying) requestAudioFocus()

        val coverBmp = loadActiveCoverBitmap()
        updateSessionMetadata(title, isPlaying, posMs, durMs, speed, coverBmp)
        val notification = buildMediaNotification(title, isPlaying, coverBmp)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun updateSessionMetadata(
        title: String,
        isPlaying: Boolean,
        posMs: Long,
        durMs: Long,
        speed: Float,
        coverBmp: Bitmap?,
    ) {
        val session = mediaSession ?: return
        val metaBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "澄镜 · Siftkeep")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durMs.coerceAtLeast(0L))
        if (coverBmp != null) {
            metaBuilder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, coverBmp)
        }
        session.setMetadata(metaBuilder.build())
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SEEK_TO
        val pbState = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(pbState, posMs.coerceAtLeast(0L), if (isPlaying) speed else 0f)
                .build(),
        )
    }

    private fun buildMediaNotification(title: String, isPlaying: Boolean, coverBmp: Bitmap?): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val rewindPi = serviceActionPi(1, ACTION_REWIND)
        val togglePi = serviceActionPi(2, ACTION_TOGGLE)
        val forwardPi = serviceActionPi(3, ACTION_FORWARD)

        @Suppress("DEPRECATION")
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_aperture)
            .setContentTitle(title)
            .setContentText(if (isPlaying) "熄屏播放中 · 锁屏可快进/快退 15s" else "已暂停 · 点击继续")
            .setOngoing(isPlaying)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_rew, "快退 15 秒", rewindPi).build())
            .addAction(
                Notification.Action.Builder(
                    if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (isPlaying) "暂停" else "播放",
                    togglePi,
                ).build(),
            )
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_ff, "快进 15 秒", forwardPi).build())

        if (coverBmp != null) {
            builder.setLargeIcon(coverBmp)
        }
        mediaSession?.sessionToken?.let { token ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1, 2),
            )
        }
        return builder.build()
    }

    private fun serviceActionPi(reqCode: Int, action: String): PendingIntent {
        val i = Intent(this, AudioPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this,
            reqCode,
            i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onDestroy() {
        abandonAudioFocus()
        if (noisyReceiverRegistered) {
            runCatching { unregisterReceiver(becomingNoisyReceiver) }
            noisyReceiverRegistered = false
        }
        runCatching {
            mediaSession?.isActive = false
            mediaSession?.release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val ch = NotificationChannel(CHANNEL_ID, "后台播放与媒体控制", NotificationManager.IMPORTANCE_LOW).apply {
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    companion object {
        const val SEEK_STEP_MS = 15_000L
        private const val CHANNEL_ID = "audio_playback"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_STOP = "com.bx.xiutanmu.action.AUDIO_STOP"
        private const val ACTION_REWIND = "com.bx.xiutanmu.action.AUDIO_REWIND"
        private const val ACTION_TOGGLE = "com.bx.xiutanmu.action.AUDIO_TOGGLE"
        private const val ACTION_FORWARD = "com.bx.xiutanmu.action.AUDIO_FORWARD"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_PLAYING = "playing"
        private const val EXTRA_POSITION_MS = "pos_ms"
        private const val EXTRA_DURATION_MS = "dur_ms"
        private const val EXTRA_SPEED = "speed"

        fun start(
            context: Context,
            title: String,
            isPlaying: Boolean = true,
            positionMs: Long = 0L,
            durationMs: Long = 0L,
            speed: Float = 1.0f,
        ) {
            runCatching {
                val i = Intent(context, AudioPlaybackService::class.java)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_PLAYING, isPlaying)
                    .putExtra(EXTRA_POSITION_MS, positionMs)
                    .putExtra(EXTRA_DURATION_MS, durationMs)
                    .putExtra(EXTRA_SPEED, speed)
                ContextCompat.startForegroundService(context, i)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.startService(Intent(context, AudioPlaybackService::class.java).setAction(ACTION_STOP))
            }
        }
    }
}
