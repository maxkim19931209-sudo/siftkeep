package com.bx.xiutanmu.ui.common

import android.Manifest
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.bx.xiutanmu.core.download.MediaStoreWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 存储写入前置检查：API 29+ 直接执行；API 26–28 首次使用时申请旧版写存储权限。
 * 返回值用法：`gate { 保存操作() }`
 */
@Composable
fun rememberStorageGate(): (() -> Unit) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pending?.invoke() else context.toast("未授予存储权限，无法保存到相册")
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

fun Context.toast(message: String) {
    Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}

/** 在任意线程安全地弹出 Toast */
suspend fun Context.toastOnMain(message: String) = withContext(Dispatchers.Main) { toast(message) }

/** 字节数格式化（配合 tnum 等宽数字显示） */
fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes < 0) return "未知大小"
    val kb = 1024.0
    return when {
        bytes < kb -> "$bytes B"
        bytes < kb * kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        bytes < kb * kb * kb -> String.format(Locale.US, "%.1f MB", bytes / kb / kb)
        else -> String.format(Locale.US, "%.2f GB", bytes / kb / kb / kb)
    }
}

/** 取 URL 主机名用于展示 */
fun hostOf(url: String?): String =
    url?.substringAfter("://")?.substringBefore('/')?.substringBefore('?')?.removePrefix("www.").orEmpty()
