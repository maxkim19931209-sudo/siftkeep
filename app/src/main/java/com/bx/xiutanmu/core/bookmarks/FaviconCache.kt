package com.bx.xiutanmu.core.bookmarks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

/**
 * 书签网站图标（Favicon）缓存：
 * - 优先复用 WebView onReceivedIcon 捕获的图标；
 * - 未命中时异步解析页面 <link rel="...icon...">（优先 apple-touch-icon），兜底 https://<host>/favicon.ico；
 * - 内存 LruCache + 磁盘 cacheDir/favicons/<host>.png，彻底失败时返回 null 由 UI 回退首字占位。
 */
class FaviconCache(
    context: Context,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
) {
    private val dir = File(context.cacheDir, "favicons")
    private val mem = LruCache<String, Bitmap>(64)

    fun saveBitmap(urlOrHost: String, bitmap: Bitmap) {
        val host = extractHost(urlOrHost) ?: return
        if (bitmap.width < 12 || bitmap.height < 12) return
        mem.put(host, bitmap)
        scope.launch(Dispatchers.IO) {
            runCatching {
                dir.mkdirs()
                FileOutputStream(fileFor(host)).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 92, out)
                }
            }
        }
    }

    suspend fun load(url: String): Bitmap? = withContext(Dispatchers.IO) {
        val host = extractHost(url) ?: return@withContext null
        mem.get(host)?.let { return@withContext it }

        val cachedFile = fileFor(host)
        if (cachedFile.exists() && cachedFile.length() > 64L) {
            val bmp = runCatching { BitmapFactory.decodeFile(cachedFile.absolutePath) }.getOrNull()
            if (bmp != null) {
                mem.put(host, bmp)
                return@withContext bmp
            }
        }

        // 1. 尝试解析页面 <link rel="...icon...">
        val pageIconUrl = runCatching { discoverIconUrl(url) }.getOrNull()
        val candidates = listOfNotNull(
            pageIconUrl,
            "https://$host/apple-touch-icon.png",
            "https://$host/favicon.ico",
        ).distinct()

        for (iconUrl in candidates) {
            val bmp = fetchBitmap(iconUrl)
            if (bmp != null) {
                mem.put(host, bmp)
                runCatching {
                    dir.mkdirs()
                    FileOutputStream(cachedFile).use { out ->
                        bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
                    }
                }
                return@withContext bmp
            }
        }
        null
    }

    private fun discoverIconUrl(pageUrl: String): String? {
        val base = pageUrl.toHttpUrlOrNull() ?: return null
        val req = Request.Builder()
            .url(base)
            .header("Accept", "text/html")
            .build()
        val html = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            val bytes = body.source().let { src ->
                src.request(32_768L)
                src.buffer.clone().readByteArray(minOf(src.buffer.size, 32_768L))
            }
            bytes.toString(Charsets.UTF_8)
        }
        val linkRegex = Regex("""<link\b[^>]*rel=["']([^"']*icon[^"']*)["'][^>]*>""", RegexOption.IGNORE_CASE)
        val hrefRegex = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        var bestHref: String? = null
        var bestScore = -1
        for (m in linkRegex.findAll(html)) {
            val rel = m.groupValues[1].lowercase()
            val href = hrefRegex.find(m.value)?.groupValues?.get(1)?.trim() ?: continue
            if (href.startsWith("data:", true) || href.endsWith(".svg", true)) continue
            val score = when {
                "apple-touch-icon" in rel -> 3
                "shortcut icon" in rel -> 2
                else -> 1
            }
            if (score > bestScore) {
                bestScore = score
                bestHref = href
            }
        }
        return bestHref?.let { base.resolve(it)?.toString() }
    }

    private fun fetchBitmap(iconUrl: String): Bitmap? = runCatching {
        val req = Request.Builder().url(iconUrl).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val bytes = resp.body?.bytes() ?: return@use null
            if (bytes.size < 64 || bytes.size > 512_000) return@use null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.takeIf { it.width >= 16 && it.height >= 16 }
        }
    }.getOrNull()

    private fun fileFor(host: String): File {
        val safe = host.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(dir, "$safe.png")
    }

    companion object {
        fun extractHost(urlOrHost: String): String? {
            val s = urlOrHost.trim()
            if (s.isEmpty()) return null
            val parsed = s.toHttpUrlOrNull()?.host
                ?: "https://$s".toHttpUrlOrNull()?.host
            return parsed?.lowercase()?.removePrefix("www.")?.takeIf { it.contains('.') }
        }
    }
}
