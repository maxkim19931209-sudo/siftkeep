package com.bx.xiutanmu.core.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.bx.xiutanmu.MainActivity
import com.bx.xiutanmu.R
import com.bx.xiutanmu.XiutanmuApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 下载前台服务（`foregroundServiceType="dataSync"`）。
 *
 * 仅在存在活跃下载任务时运行，持续更新低打扰进度通知；
 * 所有任务完成、暂停、取消或失败后自动退出前台并销毁自身。
 */
class DownloadForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val initial = buildNotification("正在准备下载…", "", 0, 0, indeterminate = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }
        observeDownloads()
        return START_NOT_STICKY
    }

    private var observing = false

    private fun observeDownloads() {
        if (observing) return
        observing = true
        val repo = (application as XiutanmuApp).container.downloads
        val nm = getSystemService(NotificationManager::class.java)

        scope.launch {
            combine(repo.activeCount, repo.progress) { active, map -> active to map }.collect { (active, map) ->
                if (active <= 0) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                val first = map.values.firstOrNull()
                val title = if (active == 1) "正在下载" else "正在下载 $active 个任务"
                val (text, cur, max, indeterminate) = when {
                    first == null -> Quad("连接中…", 0, 0, true)
                    first.isHls && first.totalSegments > 0 -> {
                        val pct = (first.completedSegments * 100 / first.totalSegments).coerceIn(0, 100)
                        Quad(
                            "分片 ${first.completedSegments}/${first.totalSegments} · ${formatSpeed(first.bytesPerSecond)}",
                            pct,
                            100,
                            false,
                        )
                    }
                    first.total > 0 -> {
                        val pct = ((first.downloaded * 100L) / first.total).toInt().coerceIn(0, 100)
                        Quad(
                            "$pct% · ${formatSpeed(first.bytesPerSecond)} · ${first.threads} 线程",
                            pct,
                            100,
                            false,
                        )
                    }
                    else -> Quad(formatSpeed(first.bytesPerSecond), 0, 0, true)
                }
                nm.notify(NOTIFICATION_ID, buildNotification(title, text, cur, max, indeterminate))
            }
        }
    }

    private fun buildNotification(
        title: String,
        text: String,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
    ): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_aperture)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp)
            .setProgress(max, progress, indeterminate)
            .build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "下载进度", NotificationManager.IMPORTANCE_LOW).apply {
            description = "显示音视频与流媒体下载进度"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private data class Quad(val text: String, val cur: Int, val max: Int, val indeterminate: Boolean)

    private fun formatSpeed(bps: Long): String {
        if (bps < 1024) return "$bps B/s"
        val kb = bps / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.0f KB/s", kb)
        return String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
    }

    companion object {
        private const val CHANNEL_ID = "download_progress"
        private const val RESULT_CHANNEL_ID = "download_result"
        private const val NOTIFICATION_ID = 1001
        const val EXTRA_OPEN_LIBRARY = "open_library"

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, DownloadForegroundService::class.java))
            }
        }

        /** 下载完成 / 失败系统通知（Android 13+ 未授通知权时静默跳过，不影响 App 内轻提示） */
        fun notifyResult(context: Context, recordId: Long, fileName: String, success: Boolean, error: String?) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            runCatching {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(RESULT_CHANNEL_ID) == null) {
                    val ch = NotificationChannel(RESULT_CHANNEL_ID, "下载结果通知", NotificationManager.IMPORTANCE_DEFAULT).apply {
                        description = "下载完成或失败时提醒"
                    }
                    nm.createNotificationChannel(ch)
                }
                val openIntent = Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(EXTRA_OPEN_LIBRARY, true)
                val pi = PendingIntent.getActivity(
                    context,
                    recordId.toInt(),
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val friendlyError = if (success) null else com.bx.xiutanmu.core.diagnostics.ErrorFormatter.toUserMessage(error, isEnglish = false)
                val n = NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_aperture)
                    .setContentTitle(if (success) "已存入库" else "下载失败")
                    .setContentText(if (success) fileName else "$fileName · ${friendlyError ?: "请重试"}")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build()
                nm.notify(2000 + (recordId.toInt() and 0x7FFF), n)
            }
        }
    }
}
