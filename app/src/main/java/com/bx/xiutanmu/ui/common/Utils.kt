package com.bx.xiutanmu.ui.common

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.bx.xiutanmu.core.download.MediaStoreWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToLong

/**
 * 存储写入前置检查：API 29+ 直接执行；API 26–28 首次使用时申请旧版写存储权限。
 * 返回值用法：`gate { 保存操作() }`
 */
@Composable
fun rememberStorageGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending?.invoke() else context.toast(context.getString(com.bx.xiutanmu.R.string.fin_storage_perm_denied))
        pending = null
    }
    return remember(launcher) {
        { action ->
            if (!MediaStoreWriter.needsLegacyPermission(context)) {
                action()
            } else {
                pending = action
                launcher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }
}

/**
 * Android 13+ 下载通知权限引导：无论授权与否均继续执行下载，不阻塞核心功能。
 */
@Composable
fun rememberNotificationGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var askedOnce by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        pending?.invoke()
        pending = null
    }
    return remember(launcher) {
        { action ->
            val needAsk = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !askedOnce &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            if (needAsk) {
                askedOnce = true
                pending = action
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                action()
            }
        }
    }
}

fun Context.toast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

/** 在任意线程安全地弹出 Toast */
suspend fun Context.toastOnMain(message: String) = withContext(Dispatchers.Main) { toast(message) }

/** 字节数格式化（配合 tnum 等宽数字显示） */
fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes < 0) return if (Locale.getDefault().language.equals("en", true)) "Unknown size" else "未知大小"
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes B"
        bytes < kb * kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < kb * kb * kb -> String.format(Locale.US, "%.1f MB", bytes / kb / kb)
        else -> String.format(Locale.US, "%.2f GB", bytes / kb / kb / kb)
    }
}

/** 时长格式化（秒 → `mm:ss` 或 `h:mm:ss`） */
fun formatDuration(seconds: Double?): String? {
    if (seconds == null || seconds <= 0.0) return null
    val total = seconds.roundToLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}

/** 取 URL 主机名用于展示 */
fun hostOf(url: String?): String =
    url?.substringAfter("://")?.substringBefore('/')?.substringBefore('?')?.removePrefix("www.").orEmpty()

/**
 * 按本地自然日计算守护天数（跨午夜自动 +1，覆盖安装不归零）。
 * 取 [firstLaunchMs] 与 [packageFirstInstallMs] 中有效的更早值。
 */
fun computeCompanionDays(
    firstLaunchMs: Long,
    packageFirstInstallMs: Long,
    today: java.time.LocalDate = java.time.LocalDate.now(),
    zoneId: java.time.ZoneId = java.time.ZoneId.systemDefault(),
): Long {
    val candidates = listOf(firstLaunchMs, packageFirstInstallMs).filter { it > 0L }
    val earliestMs = candidates.minOrNull() ?: return 1L
    val startDate = java.time.Instant.ofEpochMilli(earliestMs).atZone(zoneId).toLocalDate()
    val diff = java.time.temporal.ChronoUnit.DAYS.between(startDate, today)
    return (diff + 1L).coerceAtLeast(1L)
}
