package com.bx.xiutanmu.core.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import com.bx.xiutanmu.BuildConfig
import com.bx.xiutanmu.CrashReportActivity
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 轻量本地崩溃捕捉器：
 * 将未捕获异常写入应用私有 `cache/last_crash.txt`（零隐私字段、零联网上报），
 * 并立即拉起独立进程 [CrashReportActivity] 展示完整堆栈与「一键复制」按钮。
 */
object CrashReporter {
    private const val FILE_NAME = "last_crash.txt"
    private const val MAX_CHARS = 12_000

    fun install(context: Context) {
        val appCtx = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val report = runCatching { writeCrash(appCtx, thread, throwable) }.getOrNull()
            val launched = if (report != null) {
                runCatching {
                    val intent = Intent(appCtx, CrashReportActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                        putExtra(CrashReportActivity.EXTRA_CRASH_REPORT, report)
                    }
                    appCtx.startActivity(intent)
                    true
                }.getOrDefault(false)
            } else {
                false
            }
            if (launched) {
                Process.killProcess(Process.myPid())
                System.exit(10)
            } else {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    private fun writeCrash(context: Context, thread: Thread, throwable: Throwable): String {
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val abis = Build.SUPPORTED_ABIS.joinToString(",")
        val report = buildString {
            appendLine("=== Siftkeep Crash Report ===")
            appendLine("Time: $time")
            appendLine("Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("ABIs: $abis")
            appendLine("Thread: ${thread.name}")
            appendLine("--- Stacktrace ---")
            append(sw.toString())
        }.take(MAX_CHARS)
        crashFile(context).writeText(report, Charsets.UTF_8)
        return report
    }

    fun readPendingCrash(context: Context): String? = runCatching {
        val f = crashFile(context)
        if (!f.exists() || f.length() <= 0L) null else f.readText(Charsets.UTF_8).trim().ifEmpty { null }
    }.getOrNull()

    fun clearPendingCrash(context: Context) {
        runCatching { crashFile(context).delete() }
    }

    private fun crashFile(context: Context): File = File(context.cacheDir, FILE_NAME)
}
