package com.bx.xiutanmu.core.download

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale

/**
 * 外部交互入口，分享语义拆分为两类：
 * - 「分享链接」：嗅探列表中尚未下载的条目，只分享 URL 文本；
 * - 「分享文件」：库中已下载的真实文件，content:// 直接授权，file://（Android 8–9）经 [FileProvider] 转换。
 *
 * 所有 startActivity 均有兜底，任何异常只提示不闪退。本应用不内嵌 yt-dlp / ffmpeg。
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

    /**
     * 用外部播放器/工具直接打开直链，尽量透传 Referer / User-Agent / Cookie（适配 MX Player / mpv 等）。
     */
    fun openLinkWith(
        context: Context,
        url: String,
        mimeType: String?,
        headers: Map<String, String> = emptyMap(),
    ) {
        val merged = LinkedHashMap<String, String>(headers)
        if ("Cookie" !in merged) {
            runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { merged["Cookie"] = it }
        }
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), mimeType ?: "video/*")
            if (merged.isNotEmpty()) {
                // MX Player / mpv 通用格式：String[] 交替键值
                val flat = ArrayList<String>(merged.size * 2)
                val bundle = Bundle()
                merged.forEach { (k, v) ->
                    flat.add(k)
                    flat.add(v)
                    bundle.putString(k, v)
                }
                putExtra("headers", flat.toTypedArray())
                putExtra("android.media.intent.extra.HTTP_HEADERS", bundle)
            }
        }
        start(context, Intent.createChooser(view, "用外部应用打开"))
    }

    /** 是否属于通常必须携带 Referer/UA 才能播放的站点（用于卡片明确提示） */
    fun requiresHeadersForPlayback(url: String, pageUrl: String? = null): Boolean {
        val u = url.lowercase(Locale.US)
        val p = pageUrl?.lowercase(Locale.US).orEmpty()
        return HEADER_REQUIRED_HOSTS.any { u.contains(it) || p.contains(it) }
    }

    private val HEADER_REQUIRED_HOSTS = listOf(
        "douyin.com",
        "iesdouyin.com",
        "douyinvod.com",
        "douyincdn.com",
        "amemv.com",
        "snssdk.com",
        "bilivideo.com",
        "hdslb.com",
    )

    /** 分享已保存的真实文件（图片默认先走零解码 EXIF 剥离生成临时副本，不改动 SAF 原图） */
    fun shareFile(
        context: Context,
        fileUri: Uri,
        mimeType: String,
        displayNameHint: String? = null,
        stripExifForImages: Boolean = true,
    ): Boolean {
        val effectiveUri = if (stripExifForImages && ExifStripper.isSupportedImage(mimeType, displayNameHint)) {
            val cleanFile = ExifStripper.stripUriToTempFile(context, fileUri, mimeType, displayNameHint)
            if (cleanFile != null) Uri.fromFile(cleanFile) else fileUri
        } else {
            fileUri
        }
        val uri = shareableUri(context, effectiveUri) ?: return fail(context)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return start(context, Intent.createChooser(send, "分享文件到").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** 打开已保存的文件 */
    fun openFile(context: Context, fileUri: Uri, mimeType: String): Boolean {
        val uri = shareableUri(context, fileUri) ?: return fail(context)
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            clipData = ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return start(context, Intent.createChooser(view, "打开方式").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /**
     * 校验本地文件是否真实存在（文件可能已被相册/文件管理器删除或移动）。需在 IO 线程调用。
     */
    fun fileExists(context: Context, fileUri: Uri): Boolean = runCatching {
        when (fileUri.scheme) {
            "file" -> fileUri.path?.let { File(it).isFile } ?: false
            "content" -> context.contentResolver.openFileDescriptor(fileUri, "r")?.use { it.statSize != 0L } ?: false
            else -> false
        }
    }.getOrDefault(false)

    /** file:// 不能跨应用传递（会触发 FileUriExposedException），统一转为 FileProvider Uri */
    private fun shareableUri(context: Context, fileUri: Uri): Uri? = runCatching {
        if (fileUri.scheme == "file") {
            val path = fileUri.path ?: return null
            FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))
        } else {
            fileUri
        }
    }.getOrNull()

    private fun fail(context: Context): Boolean {
        Toast.makeText(context, "文件已删除或移动", Toast.LENGTH_SHORT).show()
        return false
    }

    private fun start(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (e: Exception) {
        // ActivityNotFound / SecurityException / FileUriExposed 等一律兜底，绝不闪退
        val msg = if (e is android.content.ActivityNotFoundException) "没有可处理的应用" else "无法打开：${e.javaClass.simpleName}"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        false
    }
}
