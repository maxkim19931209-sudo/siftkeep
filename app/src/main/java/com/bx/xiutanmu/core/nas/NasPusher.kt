package com.bx.xiutanmu.core.nas

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.OpenableColumns
import com.bx.xiutanmu.core.browser.NetworkGuard
import com.bx.xiutanmu.core.settings.NasProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Base64

/** 离线重试队列条目 */
data class NasPendingTask(
    val id: Long = System.currentTimeMillis(),
    val mediaUrl: String,
    val title: String,
)

/**
 * NAS 推送器（Webhook / Aria2 RPC / WebDAV，零私有网盘 SDK）：
 * - 仅私网地址允许 HTTP，公网端点强制 HTTPS；
 * - 凭证由 [NasCredentialStore] 经 Android Keystore AES-GCM 分模式加密存储；
 * - 支持三模式真实连接测试、WebDAV 流式 HTTP PUT 文件上传（带进度回调）与仅 Wi-Fi 推送。
 */
class NasPusher(
    private val context: Context,
    private val http: OkHttpClient,
    private val credentialStore: NasCredentialStore,
) {
    private val _pendingQueue = MutableStateFlow<List<NasPendingTask>>(emptyList())
    val pendingQueue: StateFlow<List<NasPendingTask>> = _pendingQueue.asStateFlow()

    /**
     * 测试三模式连接：
     * - WebDAV：发 OPTIONS（若 405 则回退 PROPFIND），区分 200/207 成功、401/403 鉴权失败与其他网络错误；
     * - Aria2 RPC：发 aria2.getVersion；
     * - Webhook：发轻量 JSON 测试请求。
     */
    suspend fun testConnection(
        protocol: NasProtocol,
        endpoint: String,
        overrideSecret: String? = null,
        webDavUsername: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        val policyErr = validateEndpointPolicy(endpoint)
        if (policyErr != null) return@withContext Result.failure(IOException(policyErr))

        val secret = overrideSecret?.takeIf { it.isNotBlank() } ?: credentialStore.loadSecret(protocol).orEmpty()
        runCatching {
            when (protocol) {
                NasProtocol.WEBDAV -> testWebDav(endpoint.trim(), webDavUsername.trim(), secret)
                NasProtocol.ARIA2 -> testAria2(endpoint.trim(), secret)
                NasProtocol.WEBHOOK -> testWebhook(endpoint.trim(), secret)
            }
        }
    }

    /** 推送远程链接（直播流 / 媒体 URL）至 NAS */
    suspend fun push(
        protocol: NasProtocol,
        endpoint: String,
        mediaUrl: String,
        title: String,
        wifiOnly: Boolean,
        webDavUsername: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        val policyErr = validateEndpointPolicy(endpoint)
        if (policyErr != null) return@withContext Result.failure(IOException(policyErr))

        if (wifiOnly && !isWifiConnected()) {
            enqueueOffline(mediaUrl, title)
            return@withContext Result.failure(IOException("当前非 Wi-Fi，已加入离线重试队列"))
        }

        val secret = credentialStore.loadSecret(protocol).orEmpty()
        runCatching {
            val req = when (protocol) {
                NasProtocol.WEBHOOK -> buildWebhookRequest(endpoint, mediaUrl, title, secret)
                NasProtocol.ARIA2 -> buildAria2Request(endpoint, mediaUrl, secret)
                NasProtocol.WEBDAV -> buildWebDavUrlShortcutRequest(endpoint, mediaUrl, title, webDavUsername, secret)
            }
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw IOException("鉴权失败（HTTP ${resp.code}）")
                if (!resp.isSuccessful) throw IOException("NAS 返回 HTTP ${resp.code}")
                "已推送至 ${protocol.label}"
            }
        }.onFailure {
            enqueueOffline(mediaUrl, title)
        }
    }

    /**
     * 推送本地「库」文件至 NAS：
     * - WebDAV：流式 HTTP PUT 上传真实媒体文件到端点目录，回调上传进度 0..100；
     * - Webhook / Aria2 RPC：推送该条目的源链接与文件名；
     * 严格遵守「仅 Wi-Fi 推送」开关。
     */
    suspend fun pushLocalFile(
        protocol: NasProtocol,
        endpoint: String,
        fileUri: Uri,
        fileName: String,
        mimeType: String,
        sourceUrl: String,
        wifiOnly: Boolean,
        webDavUsername: String = "",
        onProgress: (percent: Int) -> Unit = {},
    ): Result<String> = withContext(Dispatchers.IO) {
        val policyErr = validateEndpointPolicy(endpoint)
        if (policyErr != null) return@withContext Result.failure(IOException(policyErr))

        if (wifiOnly && !isWifiConnected()) {
            return@withContext Result.failure(IOException("已按设置跳过（仅 Wi-Fi）"))
        }

        if (protocol != NasProtocol.WEBDAV) {
            if (sourceUrl.isBlank()) {
                return@withContext Result.failure(IOException("${protocol.label} 模式需条目包含远程链接"))
            }
            return@withContext push(protocol, endpoint, sourceUrl, fileName, wifiOnly, webDavUsername)
        }

        val password = credentialStore.loadSecret(NasProtocol.WEBDAV).orEmpty()
        runCatching {
            val totalSize = queryFileSize(fileUri)
            val targetUrl = buildWebDavTargetUrl(endpoint, fileName)
            val contentType = (mimeType.ifBlank { "application/octet-stream" }).toMediaTypeOrNull()
                ?: "application/octet-stream".toMediaType()
            val body = object : RequestBody() {
                override fun contentType(): MediaType = contentType
                override fun contentLength(): Long = totalSize
                override fun writeTo(sink: BufferedSink) {
                    val input = context.contentResolver.openInputStream(fileUri)
                        ?: throw IOException("无法读取本地文件")
                    input.use { stream ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        var lastPct = -1
                        while (true) {
                            val read = stream.read(buf)
                            if (read <= 0) break
                            sink.write(buf, 0, read)
                            sent += read
                            if (totalSize > 0L) {
                                val pct = ((sent * 100L) / totalSize).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        onProgress(100)
                    }
                }
            }
            val retryDelaysMs = longArrayOf(1_500L, 3_000L)
            var attempt = 0
            while (true) {
                val b = Request.Builder().url(targetUrl).put(body)
                applyBasicAuth(b, webDavUsername, password)
                val code = http.newCall(b.build()).execute().use { resp -> resp.code }
                when (code) {
                    in 200..299 -> return@runCatching "已上传至 WebDAV：$fileName"
                    423 -> {
                        if (attempt < retryDelaysMs.size) {
                            kotlinx.coroutines.delay(retryDelaysMs[attempt])
                            attempt++
                            continue
                        }
                        throw IOException("远端文件暂时被锁定（HTTP 423），请稍后重试或确认 NAS 未占用该文件")
                    }
                    401, 403 -> throw IOException("WebDAV 鉴权失败（HTTP $code）")
                    404, 409 -> throw IOException("WebDAV 目标目录不存在（HTTP $code）")
                    else -> throw IOException("WebDAV 上传失败（HTTP $code）")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            ""
        }
    }

    suspend fun retryOfflineQueue(
        protocol: NasProtocol,
        endpoint: String,
        wifiOnly: Boolean,
        webDavUsername: String = "",
    ): Int {
        val snapshot = _pendingQueue.value
        var ok = 0
        for (task in snapshot) {
            val res = push(protocol, endpoint, task.mediaUrl, task.title, wifiOnly, webDavUsername)
            if (res.isSuccess) {
                ok++
                _pendingQueue.update { list -> list.filterNot { it.id == task.id } }
            }
        }
        return ok
    }

    /**
     * WebDAV 测试连接：
     * - 显式携带 `Depth: 0`、`Connection: close` 与 `Content-Length: 0`，避免绿联等原生 WebDAV 提前断开 keep-alive 连接；
     * - 自动兼容目录末尾有无 `/`；
     * - 将 `unexpected end of stream` 转为可读中文，明确区分网络断开与 401/403/404/405。
     */
    private fun testWebDav(endpoint: String, username: String, password: String): String {
        val primary = try {
            sendWebDavPropfind(endpoint, username, password)
        } catch (e: IOException) {
            throw translateWebDavIoError(e)
        }
        if (primary.code == 200 || primary.code == 204 || primary.code == 207) {
            return "WebDAV 连接成功（HTTP ${primary.code}）"
        }
        if (primary.code == 401) throw IOException("WebDAV 鉴权失败（HTTP 401），请检查用户名与密码")
        if (primary.code == 403) throw IOException("WebDAV 无权访问该目录（HTTP 403），请检查账号权限")

        // 兼容目录末尾有无 `/`（部分 NAS 如群晖/绿联/飞牛对无尾斜杠目录返回 404/301/405）
        val altUrl = if (endpoint.endsWith("/")) endpoint.trimEnd('/') else "$endpoint/"
        if (altUrl != endpoint && primary.code in setOf(301, 302, 307, 308, 404, 405)) {
            val retry = try {
                sendWebDavPropfind(altUrl, username, password)
            } catch (e: IOException) {
                throw translateWebDavIoError(e)
            }
            if (retry.code == 200 || retry.code == 204 || retry.code == 207) {
                return "WebDAV 连接成功（HTTP ${retry.code}）"
            }
            if (retry.code == 401) throw IOException("WebDAV 鉴权失败（HTTP 401），请检查用户名与密码")
            if (retry.code == 403) throw IOException("WebDAV 无权访问该目录（HTTP 403），请检查账号权限")
        }

        // 若服务端禁用 PROPFIND（405），回退 OPTIONS 探测
        if (primary.code == 405) {
            val optReq = Request.Builder()
                .url(endpoint)
                .header("Connection", "close")
                .method("OPTIONS", null)
                .also { applyBasicAuth(it, username, password) }
                .build()
            try {
                http.newCall(optReq).execute().use { resp ->
                    return when (resp.code) {
                        200, 204, 207 -> "WebDAV 连接成功（HTTP ${resp.code}）"
                        401 -> throw IOException("WebDAV 鉴权失败（HTTP 401），请检查用户名与密码")
                        403 -> throw IOException("WebDAV 无权访问该目录（HTTP 403），请检查账号权限")
                        404 -> throw IOException("WebDAV 目录不存在（HTTP 404），请检查路径拼写与大小写")
                        405 -> throw IOException("服务端不支持 PROPFIND/OPTIONS（HTTP 405），请确认端口为 WebDAV 服务")
                        else -> throw IOException("WebDAV 连接失败（HTTP ${resp.code}）")
                    }
                }
            } catch (e: IOException) {
                throw translateWebDavIoError(e)
            }
        }

        return when (primary.code) {
            404 -> throw IOException("WebDAV 目录不存在（HTTP 404），请检查路径拼写、大小写及目录是否已创建")
            else -> throw IOException("WebDAV 连接失败（HTTP ${primary.code}）")
        }
    }

    private data class PropfindResult(val code: Int)

    private fun sendWebDavPropfind(url: String, username: String, password: String): PropfindResult {
        val propReq = Request.Builder()
            .url(url)
            .header("Depth", "0")
            .header("Connection", "close")
            .header("Content-Length", "0")
            .method("PROPFIND", ByteArray(0).toRequestBody(null))
            .also { applyBasicAuth(it, username, password) }
            .build()
        return http.newCall(propReq).execute().use { resp -> PropfindResult(resp.code) }
    }

    private fun translateWebDavIoError(e: IOException): IOException {
        val m = e.message.orEmpty().lowercase()
        return when {
            m.contains("unexpected end of stream") || m.contains("eof") || m.contains("connection reset") ->
                IOException("服务端提前断开连接，请核对 HTTP/HTTPS 协议与端口号是否正确", e)
            m.contains("handshake") || m.contains("ssl") || m.contains("cleartext") ->
                IOException("安全协议不匹配，请核对是否应使用 HTTP 或 HTTPS 端口", e)
            m.contains("timeout") || m.contains("timed out") ->
                IOException("连接超时，请确认手机与 NAS 在同一网络且端口已放行", e)
            m.contains("failed to connect") || m.contains("refused") ->
                IOException("无法连接到目标端口，请确认 NAS 已开启 WebDAV 服务", e)
            else -> e
        }
    }

    private fun testAria2(endpoint: String, rpcSecret: String): String {
        val params = JSONArray()
        if (rpcSecret.isNotBlank()) params.put("token:$rpcSecret")
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", "siftkeep_test")
            .put("method", "aria2.getVersion")
            .put("params", params)
            .toString()
        val req = Request.Builder()
            .url(endpoint)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code == 401 || resp.code == 403) throw IOException("Aria2 鉴权失败（HTTP ${resp.code}）")
            if (!resp.isSuccessful) throw IOException("Aria2 返回 HTTP ${resp.code}")
            val json = runCatching { JSONObject(raw) }.getOrNull()
            val errMsg = json?.optJSONObject("error")?.optString("message")
            if (!errMsg.isNullOrBlank()) throw IOException("Aria2 错误：$errMsg")
            val ver = json?.optJSONObject("result")?.optString("version").orEmpty()
            return if (ver.isNotBlank()) "Aria2 连接成功（v$ver）" else "Aria2 连接成功"
        }
    }

    private fun testWebhook(endpoint: String, token: String): String {
        val payload = JSONObject()
            .put("event", "siftkeep_test")
            .put("ping", true)
            .toString()
        val b = Request.Builder()
            .url(endpoint)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        http.newCall(b.build()).execute().use { resp ->
            if (resp.code == 401 || resp.code == 403) throw IOException("Webhook 鉴权失败（HTTP ${resp.code}）")
            if (!resp.isSuccessful) throw IOException("Webhook 返回 HTTP ${resp.code}")
            return "Webhook 连接成功（HTTP ${resp.code}）"
        }
    }

    private fun enqueueOffline(mediaUrl: String, title: String) {
        _pendingQueue.update { list ->
            if (list.any { it.mediaUrl == mediaUrl }) list else (list + NasPendingTask(mediaUrl = mediaUrl, title = title)).takeLast(30)
        }
    }

    private fun buildWebhookRequest(endpoint: String, mediaUrl: String, title: String, token: String): Request {
        val json = JSONObject().put("url", mediaUrl).put("title", title).toString()
        val b = Request.Builder()
            .url(endpoint)
            .post(json.toRequestBody("application/json; charset=utf-8".toMediaType()))
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b.build()
    }

    private fun buildAria2Request(endpoint: String, mediaUrl: String, rpcSecret: String): Request {
        val params = JSONArray()
        if (rpcSecret.isNotBlank()) params.put("token:$rpcSecret")
        params.put(JSONArray().put(mediaUrl))
        val body = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", "siftkeep")
            .put("method", "aria2.addUri")
            .put("params", params)
            .toString()
        return Request.Builder()
            .url(endpoint)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    private fun buildWebDavUrlShortcutRequest(
        endpoint: String,
        mediaUrl: String,
        title: String,
        username: String,
        password: String,
    ): Request {
        val target = buildWebDavTargetUrl(endpoint, "siftkeep_${System.currentTimeMillis()}.url")
        val body = "[InternetShortcut]\nURL=$mediaUrl\n# $title\n"
        val b = Request.Builder()
            .url(target)
            .put(body.toRequestBody("text/plain; charset=utf-8".toMediaType()))
        applyBasicAuth(b, username, password)
        return b.build()
    }

    /** WebDAV 上传纯文本/JSON 备份文件（用于 AI 记忆一键备份，严格排除 Key 与保险箱数据） */
    suspend fun uploadWebDavText(
        endpoint: String,
        fileName: String,
        content: String,
        webDavUsername: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        val policyErr = validateEndpointPolicy(endpoint)
        if (policyErr != null) return@withContext Result.failure(IOException(policyErr))
        val secret = credentialStore.loadSecret(NasProtocol.WEBDAV).orEmpty()
        runCatching {
            val target = buildWebDavTargetUrl(endpoint, fileName)
            val req = Request.Builder()
                .url(target)
                .header("Connection", "close")
                .put(content.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .also { applyBasicAuth(it, webDavUsername.trim(), secret) }
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw IOException("WebDAV 鉴权失败（HTTP ${resp.code}）")
                if (!resp.isSuccessful) throw IOException("WebDAV 备份失败（HTTP ${resp.code}）")
                "已备份至 WebDAV"
            }
        }
    }

    /** WebDAV 下载纯文本/JSON 备份文件（用于 AI 记忆一键恢复） */
    suspend fun downloadWebDavText(
        endpoint: String,
        fileName: String,
        webDavUsername: String = "",
    ): Result<String> = withContext(Dispatchers.IO) {
        val policyErr = validateEndpointPolicy(endpoint)
        if (policyErr != null) return@withContext Result.failure(IOException(policyErr))
        val secret = credentialStore.loadSecret(NasProtocol.WEBDAV).orEmpty()
        runCatching {
            val target = buildWebDavTargetUrl(endpoint, fileName)
            val req = Request.Builder()
                .url(target)
                .header("Connection", "close")
                .get()
                .also { applyBasicAuth(it, webDavUsername.trim(), secret) }
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) throw IOException("WebDAV 鉴权失败（HTTP ${resp.code}）")
                if (resp.code == 404) throw IOException("WebDAV 上未找到记忆备份文件")
                if (!resp.isSuccessful) throw IOException("WebDAV 拉取失败（HTTP ${resp.code}）")
                resp.body?.string() ?: throw IOException("备份文件为空")
            }
        }
    }

    private fun applyBasicAuth(builder: Request.Builder, username: String, password: String) {
        if (username.isBlank() && password.isBlank()) return
        val raw = if (username.isNotBlank()) "$username:$password" else password
        val encoded = Base64.getEncoder().encodeToString(raw.toByteArray(Charsets.UTF_8))
        builder.header("Authorization", "Basic $encoded")
    }

    private fun queryFileSize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else -1L
        } ?: -1L
    }.getOrDefault(-1L)

    private fun isWifiConnected(): Boolean = try {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    } catch (_: SecurityException) {
        false
    } catch (_: Throwable) {
        false
    }

    companion object {
        /**
         * 端点协议安全策略（纯 Kotlin 可单测）：
         * - 仅私网地址允许 HTTP；
         * - 公网地址强制 HTTPS；
         * 返回 null 表示校验通过，否则返回错误原因。
         */
        fun validateEndpointPolicy(endpoint: String): String? {
            val trimmed = endpoint.trim()
            if (trimmed.isEmpty()) return "请先填写 NAS 端点地址"
            val uri = runCatching { URI(trimmed) }.getOrNull() ?: return "端点地址格式无效"
            val scheme = uri.scheme?.lowercase()
            val host = uri.host ?: return "缺少主机名"
            if (scheme != "http" && scheme != "https") return "仅支持 http 或 https 协议"
            if (scheme == "http" && !NetworkGuard.isPrivateLiteralHost(host)) {
                return "公网 NAS 端点强制使用 HTTPS，仅私网允许 HTTP"
            }
            return null
        }

        fun buildWebDavTargetUrl(endpoint: String, fileName: String): String {
            val safeName = fileName.trim().ifEmpty { "media.mp4" }
                .replace('/', '_')
                .replace('\\', '_')
            val encoded = URLEncoder.encode(safeName, "UTF-8").replace("+", "%20")
            return endpoint.trimEnd('/') + "/" + encoded
        }

        fun extractHost(endpoint: String): String? =
            runCatching { URI(endpoint.trim()).host?.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
