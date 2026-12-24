package com.bx.xiutanmu.core.nas

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.bx.xiutanmu.core.browser.NetworkGuard
import com.bx.xiutanmu.core.settings.NasProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.Base64

/** 离线重试队列条目 */
data class NasPendingTask(
    val id: Long = System.currentTimeMillis(),
    val mediaUrl: String,
    val title: String,
)

/**
 * NAS 最小可用推送器（默认带 Token Webhook，可选 Aria2 RPC / WebDAV，零私有网盘 SDK）。
 *
 * 安全策略：
 * - 仅私网地址允许 HTTP，公网端点强制 HTTPS；
 * - 凭证由 [NasCredentialStore] 经 Android Keystore AES-GCM 加密存储；
 * - 支持仅 Wi-Fi 推送与离线重试队列；
 * - 静态纯文本引导：`naspicks.com`（零追踪、不自动联网）。
 */
class NasPusher(
    private val context: Context,
    private val http: OkHttpClient,
    private val credentialStore: NasCredentialStore,
) {
    private val _pendingQueue = MutableStateFlow<List<NasPendingTask>>(emptyList())
    val pendingQueue: StateFlow<List<NasPendingTask>> = _pendingQueue.asStateFlow()

    suspend fun push(
        protocol: NasProtocol,
        endpoint: String,
        mediaUrl: String,
        title: String,
        wifiOnly: Boolean,
    ): Result<String> = withContext(Dispatchers.IO) {
        val policyErr = validateEndpointPolicy(endpoint)
        if (policyErr != null) return@withContext Result.failure(IOException(policyErr))

        if (wifiOnly && !isWifiConnected()) {
            enqueueOffline(mediaUrl, title)
            return@withContext Result.failure(IOException("当前非 Wi-Fi，已加入离线重试队列"))
        }

        val secret = credentialStore.loadSecret().orEmpty()
        runCatching {
            val req = when (protocol) {
                NasProtocol.WEBHOOK -> buildWebhookRequest(endpoint, mediaUrl, title, secret)
                NasProtocol.ARIA2 -> buildAria2Request(endpoint, mediaUrl, secret)
                NasProtocol.WEBDAV -> buildWebDavRequest(endpoint, mediaUrl, title, secret)
            }
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("NAS 返回 HTTP ${resp.code}")
                "已推送至 ${protocol.label}"
            }
        }.onFailure {
            enqueueOffline(mediaUrl, title)
        }
    }

    suspend fun retryOfflineQueue(protocol: NasProtocol, endpoint: String, wifiOnly: Boolean): Int {
        val snapshot = _pendingQueue.value
        var ok = 0
        for (task in snapshot) {
            val res = push(protocol, endpoint, task.mediaUrl, task.title, wifiOnly)
            if (res.isSuccess) {
                ok++
                _pendingQueue.update { list -> list.filterNot { it.id == task.id } }
            }
        }
        return ok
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
            .put("id", "xiutanmu")
            .put("method", "aria2.addUri")
            .put("params", params)
            .toString()
        return Request.Builder()
            .url(endpoint)
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
    }

    private fun buildWebDavRequest(endpoint: String, mediaUrl: String, title: String, basicCred: String): Request {
        val target = endpoint.trimEnd('/') + "/xiutanmu_${System.currentTimeMillis()}.url"
        val body = "[InternetShortcut]\nURL=$mediaUrl\n# $title\n"
        val b = Request.Builder()
            .url(target)
            .put(body.toRequestBody("text/plain; charset=utf-8".toMediaType()))
        if (basicCred.isNotBlank()) {
            val encoded = Base64.getEncoder().encodeToString(basicCred.toByteArray(Charsets.UTF_8))
            b.header("Authorization", "Basic $encoded")
        }
        return b.build()
    }

    private fun isWifiConnected(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    companion object {
        const val GUIDE_URL_TEXT = "naspicks.com"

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

        fun extractHost(endpoint: String): String? =
            runCatching { URI(endpoint.trim()).host?.lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }
    }
}
