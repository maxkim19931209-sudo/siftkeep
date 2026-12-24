package com.bx.xiutanmu.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 对话条目：用于 UI 展示用户指令、工具执行卡片、AI 结论 */
data class AiChatMessage(
    val id: Long = System.nanoTime(),
    val role: String, // "user" | "tool" | "assistant" | "error"
    val content: String,
    val toolName: String? = null,
)

/**
 * 极简 OpenAI 兼容客户端（BYOK + Function Calling，零第三方 AI SDK）。
 * 仅在用户主动触发测试连接或发送指令时发起请求，默认关闭时零后台网络活动。
 */
class AiAssistantClient(
    private val http: OkHttpClient,
    private val keyStore: AiKeyStore,
) {
    /** 测试连接：发送极简 1-token 对话，返回成功或真实 HTTP 状态码/错误原因 */
    suspend fun testConnection(baseUrl: String, model: String, overrideKey: String? = null): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val apiKey = overrideKey?.trim()?.ifBlank { null } ?: keyStore.loadApiKey()
                    ?: throw IllegalStateException("请先填写 API Key")
                val endpoint = normalizeCompletionsUrl(baseUrl)
                val bodyJson = JSONObject()
                    .put("model", model.ifBlank { "gpt-4o-mini" })
                    .put(
                        "messages",
                        JSONArray().put(JSONObject().put("role", "user").put("content", "ping")),
                    )
                    .put("max_tokens", 8)
                val respObj = postJson(endpoint, apiKey, bodyJson)
                val reply = respObj.optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("message")
                    ?.optString("content")
                    ?.trim()
                    .orEmpty()
                if (reply.isNotEmpty()) "连接成功（模型回复：$reply）" else "连接成功"
            }
        }

    /**
     * 执行一轮用户指令，支持最多 [MAX_TOOL_STEPS] 步 OpenAI `tool_calls` 自动循环。
     * 每一步工具执行会通过 [onToolEvent] 回调通知 UI 渲染工具执行卡片。
     */
    suspend fun runInstruction(
        baseUrl: String,
        model: String,
        userPrompt: String,
        executor: SiftkeepToolExecutor,
        onToolEvent: (toolName: String, summary: String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key，请先在设置中填写")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val isEn = java.util.Locale.getDefault().language == "en"
            val sysPrompt = if (isEn) {
                "You are Siftkeep's minimal local assistant. Prefer calling the provided local tools to fulfill requests. " +
                    "Reply in concise plain English with short bullet lists. NEVER output Markdown tables (|---|---|). " +
                    "Never invent files or counts: when reporting search_library results, use `matched` as the filtered count and `total_items_in_library` as total items."
            } else {
                "你是 Siftkeep 内置的极简本地助手。请优先调用提供的工具完成用户指令，使用简洁简体中文与短列表作答。" +
                    "严禁输出 Markdown 表格（|---|---|）。" +
                    "严禁编造数据：汇报 search_library 结果时，务必以 matched 表示当前筛选命中数，不要把 total_items_in_library（库内全部媒体总数）误说成音频或视频数。"
            }
            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", sysPrompt))
                put(JSONObject().put("role", "user").put("content", userPrompt))
            }
            val tools = SiftkeepToolExecutor.toolDefinitionsJson()

            repeat(MAX_TOOL_STEPS) {
                val reqBody = JSONObject()
                    .put("model", model.ifBlank { "gpt-4o-mini" })
                    .put("messages", messages)
                    .put("tools", tools)
                    .put("tool_choice", "auto")

                val resp = postJson(endpoint, apiKey, reqBody)
                val choice = resp.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw IllegalStateException("模型未返回 choices")
                val msg = choice.optJSONObject("message")
                    ?: throw IllegalStateException("模型未返回 message")

                val toolCalls = msg.optJSONArray("tool_calls")
                if (toolCalls == null || toolCalls.length() == 0) {
                    val text = msg.optString("content").trim()
                    return@runCatching text.ifEmpty { "已完成操作。" }
                }

                // 将 assistant 的 tool_calls 消息回填到上下文
                messages.put(msg)

                for (i in 0 until toolCalls.length()) {
                    val call = toolCalls.optJSONObject(i) ?: continue
                    val callId = call.optString("id")
                    val fn = call.optJSONObject("function") ?: continue
                    val fnName = fn.optString("name")
                    val fnArgs = fn.optString("arguments")
                    onToolEvent(fnName, "执行中...")
                    val resultJson = runCatching { executor.execute(fnName, fnArgs) }
                        .getOrElse { e -> JSONObject().put("error", e.message ?: e.javaClass.simpleName).toString() }
                    onToolEvent(fnName, resultJson.take(120))
                    messages.put(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", callId)
                            .put("name", fnName)
                            .put("content", resultJson),
                    )
                }
            }
            "已达到单轮工具调用步数上限（$MAX_TOOL_STEPS 步），请查看上方工具执行结果。"
        }
    }

    private fun postJson(endpoint: String, apiKey: String, payload: JSONObject): JSONObject {
        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errDetail = runCatching {
                    JSONObject(raw).optJSONObject("error")?.optString("message")
                }.getOrNull()?.takeIf { it.isNotBlank() } ?: raw.take(200)
                throw IllegalStateException("HTTP ${resp.code}: $errDetail")
            }
            return JSONObject(raw)
        }
    }

    companion object {
        private const val MAX_TOOL_STEPS = 4
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun normalizeCompletionsUrl(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                "API Base URL 必须以 http:// 或 https:// 开头"
            }
            return if (trimmed.endsWith("/chat/completions")) trimmed else "$trimmed/chat/completions"
        }
    }
}
