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
     * 支持最多 [MAX_TOOL_STEPS] 步 OpenAI `tool_calls` 自动循环，并回调当前步骤供 UI 展示与停止。
     */
    suspend fun runInstruction(
        baseUrl: String,
        model: String,
        userPrompt: String,
        executor: SiftkeepToolExecutor,
        history: List<AiChatMessage> = emptyList(),
        onStepProgress: (step: Int, maxSteps: Int, label: String) -> Unit = { _, _, _ -> },
        onToolEvent: (toolName: String, rawResultJson: String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key，请先在设置中填写")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val isEn = java.util.Locale.getDefault().language == "en"
            val sysPrompt = if (isEn) {
                "You are Siftkeep's voice & text app concierge. Autonomously chain the provided local tools to fulfill user requests, then report concisely. " +
                    "Reply in plain English with short bullet lists. NEVER output Markdown tables (|---|---|). " +
                    "Workflows: " +
                    "1) Settings/Rules: call update_app_setting (theme/language/search_engine/wifi_only_download/shield_mute/default_desktop_ua/clipboard_preview) or manage_shield_rule. " +
                    "2) Search & Download: call open_url (e.g. https://search.bilibili.com/all?keyword=...) -> extract_page_links -> download_url on the Nth real video URL. " +
                    "3) Library & Playback: use search_library (report `matched`, never confuse with `total_items_in_library`), update_library_meta, play_library_item / play_queue, control_playback, set_sleep_timer. " +
                    "4) Subtitles: call parse_url to read public subtitles and summarize in 3 bullets + timestamped chapters. " +
                    "5) Broken links: if parse_url fails and a title is known, search Bilibili/YouTube via open_url + extract_page_links to suggest 1-3 public alternatives (never DRM/VIP). " +
                    "6) Self-Check: when asked to test/audit/check issues, call get_diagnostics -> run_self_check -> get_recent_errors (and inspect_current_page if active), then output a sanitized developer issue list grouped by P0/P1/P2. " +
                    "NOTE: empty sniffed_items on search/list pages, 0 custom shield rules, and unconfigured optional SAF folder are NORMAL defaults — do NOT flag them as bugs."
            } else {
                "你是 Siftkeep 的语音/文字软件管家。请自主串联提供的本地工具完成指令，并用简洁简体中文与短列表简短汇报结果。" +
                    "严禁输出 Markdown 表格（|---|---|）。" +
                    "核心工作流：" +
                    "1) 设置与拦截：收到切曜黑/换英语/开仅 Wi-Fi 下载/拦掉域名等指令，调用 update_app_setting 或 manage_shield_rule；" +
                    "2) 搜索并下载：收到「去某站搜 XX 下载第 N 个」时，依次调用 open_url（如 https://search.bilibili.com/all?keyword=关键词）→ extract_page_links → download_url；" +
                    "3) 库整理与连播：调用 search_library（务必用 matched 汇报命中数，绝不与 total_items_in_library 混淆）、update_library_meta（仅改索引不动原文件）、play_library_item / play_queue、control_playback、set_sleep_timer；" +
                    "4) 字幕摘要：调用 parse_url 读取公开字幕并输出 3 行核心摘要 + 带时间戳章节；" +
                    "5) 失效链接找替代源：若 parse_url 失败且已知标题，自动用 open_url + extract_page_links 在 B 站/YouTube 搜同名公开视频，列出 1–3 个候选供用户确认（严禁碰 DRM/VIP）；" +
                    "6) 自我体检：收到「帮我测试 / 体检 / 还有哪些要修的」时，依次调用 get_diagnostics → run_self_check → get_recent_errors（若当前打开了网页可顺带 inspect_current_page），最后按 P0 / P1 / P2 优先级输出一段可直接复制给开发者的脱敏问题清单。" +
                    "注意：搜索列表页 sniffed_items 为空、自定义黑白名单为 0、未配置可选 SAF 目录均属正常默认状态，切勿误报为 Bug。"
            }
            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", sysPrompt))
                history
                    .filter { it.role == "user" || it.role == "assistant" }
                    .takeLast(MAX_HISTORY_TURNS)
                    .forEach { m ->
                        put(JSONObject().put("role", m.role).put("content", m.content.take(800)))
                    }
                put(JSONObject().put("role", "user").put("content", userPrompt))
            }
            val tools = SiftkeepToolExecutor.toolDefinitionsJson()

            repeat(MAX_TOOL_STEPS) { stepIdx ->
                onStepProgress(stepIdx + 1, MAX_TOOL_STEPS, if (isEn) "Thinking…" else "思考中…")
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

                messages.put(msg)

                for (i in 0 until toolCalls.length()) {
                    val call = toolCalls.optJSONObject(i) ?: continue
                    val callId = call.optString("id")
                    val fn = call.optJSONObject("function") ?: continue
                    val fnName = fn.optString("name")
                    val fnArgs = fn.optString("arguments")
                    onStepProgress(stepIdx + 1, MAX_TOOL_STEPS, fnName)
                    onToolEvent(fnName, TOOL_RUNNING_MARKER)
                    val resultJson = runCatching { executor.execute(fnName, fnArgs) }
                        .getOrElse { e -> JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName).toString() }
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

    /** 针对公开字幕文本生成「3 行核心摘要 + 带时间戳章节」结构化 JSON */
    suspend fun summarizeSubtitles(
        baseUrl: String,
        model: String,
        title: String,
        subtitleExcerpt: String,
    ): Result<SubtitleSummaryResult> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val prompt = """
                根据以下带时间戳的公开字幕，输出严格 JSON（不要加多余文字）：
                {"bullets":["核心要点1","核心要点2","核心要点3"],"chapters":[{"time_sec":0,"label":"章节标题"}]}
                视频标题：$title
                字幕：
                ${subtitleExcerpt.take(3000)}
            """.trimIndent()
            val reqBody = JSONObject()
                .put("model", model.ifBlank { "gpt-4o-mini" })
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                .put("max_tokens", 500)
            val resp = postJson(endpoint, apiKey, reqBody)
            val text = resp.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
            SubtitleSummaryHelper.parseSummaryJson(text)
                ?: throw IllegalStateException("未能解析出摘要章节")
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
