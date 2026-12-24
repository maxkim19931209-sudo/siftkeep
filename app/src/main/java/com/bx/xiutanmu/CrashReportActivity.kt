package com.bx.xiutanmu

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.bx.xiutanmu.core.diagnostics.CrashReporter

/**
 * 独立进程极简崩溃报告页（零 Compose / 零 Room / 零 DataStore / 零 WebView 依赖）：
 * 当主进程冷启动或运行期发生未捕获异常时立即拉起，展示完整堆栈并支持「一键复制」与「重启应用」，
 * 确保即使 MainActivity 无法启动也能直接截图或复制堆栈定位根因。
 */
class CrashReportActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = intent.getStringExtra(EXTRA_CRASH_REPORT)
            ?: CrashReporter.readPendingCrash(this)
            ?: "未读取到具体崩溃堆栈"

        val dp = { v: Int ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0C0D10"))
            setPadding(dp(20), dp(48), dp(20), dp(28))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val title = TextView(this).apply {
            text = "澄镜 · 异常崩溃捕获"
            setTextColor(Color.parseColor("#F4F3EF"))
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
        }
        val subtitle = TextView(this).apply {
            text = "以下日志仅存本机，可一键复制或截图反馈排查："
            setTextColor(Color.parseColor("#9A9DA4"))
            textSize = 13f
            setPadding(0, dp(6), 0, dp(14))
        }

        val stackView = TextView(this).apply {
            text = report
            setTextColor(Color.parseColor("#E2E5EA"))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(Color.parseColor("#16181D"))
        }

        val scroll = ScrollView(this).apply {
            addView(stackView)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        }

        val copyBtn = Button(this).apply {
            text = "一键复制堆栈"
            setTextColor(Color.parseColor("#0C0D10"))
            setBackgroundColor(Color.parseColor("#F4F3EF"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(10)
            }
            setOnClickListener {
                val cm = getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Siftkeep Crash", report))
                Toast.makeText(this@CrashReportActivity, "已复制崩溃堆栈", Toast.LENGTH_SHORT).show()
            }
        }

        val restartBtn = Button(this).apply {
            text = "重启应用"
            setTextColor(Color.parseColor("#F4F3EF"))
            setBackgroundColor(Color.parseColor("#262A32"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                CrashReporter.clearPendingCrash(this@CrashReportActivity)
                val launch = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }
                if (launch != null) startActivity(launch)
                finish()
            }
        }

        btnRow.addView(copyBtn)
        btnRow.addView(restartBtn)

        root.addView(title)
        root.addView(subtitle)
        root.addView(scroll)
        root.addView(btnRow)
        setContentView(root)
    }

    companion object {
        const val EXTRA_CRASH_REPORT = "extra_crash_report"
    }
}
