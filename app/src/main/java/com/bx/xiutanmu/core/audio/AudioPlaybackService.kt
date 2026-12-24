package com.bx.xiutanmu.core.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.bx.xiutanmu.MainActivity
import com.bx.xiutanmu.R
import com.bx.xiutanmu.XiutanmuApp

/**
 * 轻量后台播放前台服务（`foregroundServiceType="mediaPlayback"`）：
 * - 接入系统原生 [MediaSession] 与 [Notification.MediaStyle]，零第三方依赖；
 * - 支持熄屏后台播放以及系统通知栏/锁屏的「上一曲 / 播放暂停 / 下一曲 / 进度拖动」媒体控制。
 */
class AudioPlaybackService : Service() {

    private var mediaSession: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        initMediaSession()
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "SiftkeepMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    controllerOrNull()?.play()
                }

                override fun onPause() {
                    controllerOrNull()?.pause()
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
                    controllerOrNull()?.pause()
                }
            })
            isActive = true
        }
        mediaSession = session
    }

    private fun controllerOrNull(): NativePlayerController? =
        runCatching { (application as XiutanmuApp).container.player }.getOrNull()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PREV -> {
                controllerOrNull()?.prev()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE -> {
                controllerOrNull()?.togglePlayPause()
                return START_NOT_STICKY
            }
            ACTION_NEXT -> {
                controllerOrNull()?.next()
                return START_NOT_STICKY
            }
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "正在后台播放"
        val isPlaying = intent?.getBooleanExtra(EXTRA_PLAYING, true) ?: true
        val posMs = intent?.getLongExtra(EXTRA_POSITION_MS, 0L) ?: 0L
        val durMs = intent?.getLongExtra(EXTRA_DURATION_MS, 0L) ?: 0L
        val speed = intent?.getFloatExtra(EXTRA_SPEED, 1.0f) ?: 1.0f

        updateSessionMetadata(title, isPlaying, posMs, durMs, speed)
        val notification = buildMediaNotification(title, isPlaying)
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
    ) {
        val session = mediaSession ?: return
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "澄镜 · Siftkeep")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durMs.coerceAtLeast(0L))
                .build(),
        )
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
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

    private fun buildMediaNotification(title: String, isPlaying: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val prevPi = serviceActionPi(1, ACTION_PREV)
        val togglePi = serviceActionPi(2, ACTION_TOGGLE)
        val nextPi = serviceActionPi(3, ACTION_NEXT)

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_aperture)
            .setContentTitle(title)
            .setContentText(if (isPlaying) "后台播放中 · 锁屏可切歌" else "已暂停 · 点击继续")
            .setOngoing(isPlaying)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_previous, "上一条", prevPi).build())
            .addAction(
                Notification.Action.Builder(
                    if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (isPlaying) "暂停" else "播放",
                    togglePi,
                ).build(),
            )
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_next, "下一条", nextPi).build())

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
        private const val CHANNEL_ID = "audio_playback"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_STOP = "com.bx.xiutanmu.action.AUDIO_STOP"
        private const val ACTION_PREV = "com.bx.xiutanmu.action.AUDIO_PREV"
        private const val ACTION_TOGGLE = "com.bx.xiutanmu.action.AUDIO_TOGGLE"
        private const val ACTION_NEXT = "com.bx.xiutanmu.action.AUDIO_NEXT"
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
