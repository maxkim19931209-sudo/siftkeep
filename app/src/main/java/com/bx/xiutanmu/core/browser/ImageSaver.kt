package com.bx.xiutanmu.core.browser

import com.bx.xiutanmu.core.download.MediaStoreWriter
import com.bx.xiutanmu.core.sniffer.FileNames
import com.bx.xiutanmu.core.sniffer.MediaClassifier
import com.bx.xiutanmu.core.sniffer.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLDecoder
import java.util.Base64

/**
 * 网页长按图片「保存原图到相册」：直接下载图片原始字节（不经 WebView 缓存重新编码），
 * 写入 `Pictures/Xiutanmu/` 并触发 `scanFile()`。复用现有 OkHttp，零新增依赖。
 */
class ImageSaver(
    private val http: OkHttpClient,
    private val writer: MediaStoreWriter,
    private val headers: WebHeaders,
) {
    suspend fun save(imageUrl: String, pageUrl: String?): MediaStoreWriter.Published =
        withContext(Dispatchers.IO) {
            if (imageUrl.startsWith("data:", ignoreCase = true)) saveDataUri(imageUrl) else saveRemote(imageUrl, pageUrl)
        }

    private suspend fun saveRemote(url: String, pageUrl: String?): MediaStoreWriter.Published {
        val builder = Request.Builder().url(url)
        headers.forUrl(url, pageUrl).forEach { (k, v) -> builder.header(k, v) }
        builder.header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
        http.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("响应体为空")
            val headerType = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase()
            val urlExt = url.substringBefore('?').substringAfterLast('.', "").lowercase().take(5)
            val mime = headerType?.takeIf { it.startsWith("image/") }
                ?: guessMimeFromExt(urlExt)
                ?: "image/jpeg"
            val ext = MediaClassifier.extensionForMime(mime) ?: "jpg"
            val name = normalizeName(FileNames.fromUrl(url, ext, prefix = "IMG"), ext)
            return writer.publish(name, mime, MediaKind.IMAGE) { out -> body.byteStream().copyTo(out) }
        }
    }

    private suspend fun saveDataUri(dataUri: String): MediaStoreWriter.Published {
        // data:[<mime>][;base64],<data>
        val meta = dataUri.substringAfter(':').substringBefore(',')
        val payload = dataUri.substringAfter(',')
        val mime = meta.substringBefore(';').ifBlank { "image/png" }.lowercase()
        if (!mime.startsWith("image/")) throw IOException("不是图片数据")
        val bytes = if (meta.contains(";base64", ignoreCase = true)) {
            Base64.getMimeDecoder().decode(payload)
        } else {
            URLDecoder.decode(payload, "UTF-8").toByteArray()
        }
        val ext = MediaClassifier.extensionForMime(mime) ?: "png"
        return writer.publish("IMG_${System.currentTimeMillis()}.$ext", mime, MediaKind.IMAGE) { it.write(bytes) }
    }

    /** 确保扩展名与真实 MIME 一致，避免相册无法识别 */
    private fun normalizeName(name: String, ext: String): String {
        val current = name.substringAfterLast('.', "").lowercase()
        val ok = current == ext || (ext == "jpg" && current == "jpeg")
        return if (ok) name else "${name.substringBeforeLast('.')}.$ext"
    }

    private fun guessMimeFromExt(ext: String): String? = when (ext) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "avif" -> "image/avif"
        "heic" -> "image/heic"
        "bmp" -> "image/bmp"
        else -> null
    }
}
