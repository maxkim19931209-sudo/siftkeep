package com.bx.xiutanmu.core.download

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

/**
 * 「分享到外部工具」入口：把直链或已下载文件交给用户自选的外部 App
 * （下载器、播放器、转码工具等），本应用不内嵌 yt-dlp / ffmpeg。
 */
object ExternalShare {

    /** 以纯文本分享链接（适合交给下载器、笔记等） */
    fun shareLink(context: Context, url: String, title: String? = null) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
            title?.let { putExtra(Intent.EXTRA_SUBJECT, it) }
        }
        start(context, Intent.createChooser(send, "分享链接到"))
    }

    /** 用外部播放器/工具直接打开直链 */
    fun openLinkWith(context: Context, url: String, mimeType: String?) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), mimeType ?: "video/*")
        }
        start(context, Intent.createChooser(view, "用外部应用打开"))
    }

    /** 分享已保存到媒体库的文件 */
    fun shareFile(context: Context, contentUri: Uri, mimeType: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        start(context, Intent.createChooser(send, "分享文件到"))
    }

    /** 打开已保存的文件 */
    fun openFile(context: Context, contentUri: Uri, mimeType: String) {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        start(context, Intent.createChooser(view, "打开方式"))
    }

    private fun start(context: Context, intent: Intent) {
        try {
            if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "没有可处理的应用", Toast.LENGTH_SHORT).show()
        }
    }
}
