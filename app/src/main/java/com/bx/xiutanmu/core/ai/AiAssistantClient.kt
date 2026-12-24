package com.bx.xiutanmu.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 对话条目：用于 UI 展示用户指令、工具执行卡片、AI 结论及本地持久化 */
data class AiChatMessage(
    val id: Long = System.nanoTime(),
    val role: String, // "user" | "tool" | "assistant" | "error"
    val content: String,
    val toolName: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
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
     * 执行一轮用户指令，自动携带最近 [MAX_HISTORY_TURNS] 条历史对话作为上下文，
     * 支持最多 [MAX_TOOL_STEPS] 步 OpenAI `tool_calls` 自动循环。
     */
    suspend fun runInstruction(
        baseUrl: String,
        model: String,
        userPrompt: String,
        executor: SiftkeepToolExecutor,
        history: List<AiChatMessage> = emptyList(),
        onToolEvent: (toolName: String, rawResultJson: String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key，请先在设置中填写")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val isEn = java.util.Locale.getDefault().language == "en"
            val sysPrompt = if (isEn) {
                "You are Siftkeep's minimal local assistant. Prefer calling the provided local tools to fulfill requests. " +
                    "Reply in concise plain English with short bullet lists. NEVER output Markdown tables (|---|---|). " +
                    "When the user asks to search a site for a topic and download the Nth video (e.g. Bilibili), follow this workflow: " +
                    "1) call open_url with the search URL (e.g. https://search.bilibili.com/all?keyword=...), " +
                    "2) call extract_page_links to get real visible video URLs, " +
                    "3) call download_url on the Nth real video URL and report its title. " +
                    "Never invent files or counts: for search_library, use `matched` as the filtered count and `total_items_in_library` as total items."
            } else {
                "你是 Siftkeep 内置的极简本地助手。请优先调用提供的工具完成用户指令，使用简洁简体中文与短列表作答。" +
                    "严禁输出 Markdown 表格（|---|---|）。" +
                    "当用户要求「去某站搜 XX 并下载第 N 个视频」时，请严格依次执行：" +
                    "1) 调用 open_url 打开对应搜索页（如 B 站用 https://search.bilibili.com/all?keyword=关键词）；" +
                    "2) 调用 extract_page_links 读取当前页可见视频列表；" +
                    "3) 对第 N 个真实视频链接调用 download_url 发起下载并汇报标题。" +
                    "严禁编造数据：汇报 search_library 结果时，务必以 matched 表示当前筛选命中数，不要把 total_items_in_library（库内全部媒体总数）误说成音频或视频数。"
            }
            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", sysPrompt))
                // 携带最近 N 条 user/assistant 历史对话，支持多轮指代（“下第一个”“刚才那个页”）
                history
                    .filter { it.role == "user" || it.role == "assistant" }
                    .takeLast(MAX_HISTORY_TURNS)
                    .forEach { m ->
                        put(JSONObject().put("role", m.role).put("content", m.content.take(800)))
                    }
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
                    onToolEvent(fnName, TOOL_RUNNING_MARKER)
                    val resultJson = runCatching { executor.execute(fnName, fnArgs) }
                        .getOrElse { e -> JSONObject().put("error", e.message ?: e.javaClass.simpleName).toString() }
                    // 传递完整 JSON 以便 UI 正确解析单行中文/英文摘要，点击后可展开查看
                    onToolEvent(fnName, resultJson)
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
        private const val MAX_TOOL_STEPS = 6
        private const val MAX_HISTORY_TURNS = 20
        const val TOOL_RUNNING_MARKER = "__RUNNING__"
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
