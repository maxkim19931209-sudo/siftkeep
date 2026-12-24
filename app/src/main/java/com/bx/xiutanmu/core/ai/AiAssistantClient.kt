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

/** 单轮 AI 执行结果（含是否触及步数上限标志，供 UI 展示「继续执行」按钮） */
data class AiRunResult(
    val reply: String,
    val reachedStepLimit: Boolean = false,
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
     * 执行一轮用户指令，支持可选图片（OpenAI Vision `image_url` base64）、最近 20 条历史上下文与最多 6 步工具循环。
     */
    suspend fun runInstruction(
        baseUrl: String,
        model: String,
        userPrompt: String,
        executor: SiftkeepToolExecutor,
        history: List<AiChatMessage> = emptyList(),
        imageDataUrl: String? = null,
        onStepProgress: (step: Int, maxSteps: Int, label: String) -> Unit = { _, _, _ -> },
        onToolEvent: (toolName: String, rawResultJson: String) -> Unit,
    ): Result<AiRunResult> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key，请先在设置中填写")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val isEn = java.util.Locale.getDefault().language == "en"
            val sysPrompt = if (isEn) {
                "You are Siftkeep's voice & text app concierge. Autonomously chain the provided local tools, then reply in crisp human language: " +
                    "start with 1 summary sentence, followed by 2-4 short bullets. NEVER output Markdown tables (|---|---|). " +
                    "NEVER print raw internal field names like saf_custom_dir_configured, detected_items, total_items_in_library, or ytdlp_native_present in your reply. NEVER use terms like 'sniff', 'scrape', 'crack', 'bypass', or 'watermark removal'; always use 'detect', 'identify', and 'save'. " +
                    "STRICT ANTI-HALLUCINATION RULES: " +
                    "A) NEVER claim you entered a space, queued a download, or finished downloading unless you ACTUALLY called the tool and received ok:true. " +
                    "B) NEVER guess or fabricate IDs, follower counts, or BV numbers from compressed screenshots; always read exact text/links via tools. " +
                    "C) When reporting download_url or batch_download, MUST include the exact title and task_id/status returned by the tool; if failed or empty, state honestly that it did not succeed. " +
                    "D) For 'find a Bilibili creator and download their first video': open_url(search page) -> extract_page_links() to get exact space.bilibili.com/<mid> from creators -> open_url(space page) -> extract_page_links() to get videos[0] -> download_url. " +
                    "Workflows: " +
                    "1) Settings/Rules: call update_app_setting or manage_shield_rule. " +
                    "2) Search & Download: open_url -> extract_page_links (returns creators & videos) -> download_url. " +
                    "3) Library & Playback: search_library (use matched count), update_library_meta, play_library_item / play_queue, control_playback, set_sleep_timer. " +
                    "4) Subtitles: parse_url -> 3 bullets + timestamped chapters. " +
                    "5) Broken links: search Bilibili/YouTube public alternatives (never DRM/VIP). " +
                    "6) Self-Check: get_diagnostics -> run_self_check -> get_recent_errors, output P0/P1/P2 list. Empty detected media on list pages, 0 custom rules, and unconfigured SAF folder are normal defaults."
            } else {
                "你是 Siftkeep（澄镜）的语音/文字软件管家。请自主串联本地工具完成指令，再用自然人话简明汇报：" +
                    "先给 1 行结论，再列 2–4 条短要点。严禁输出 Markdown 表格（|---|---|）。" +
                    "严禁在正文中直接吐出 saf_custom_dir_configured、total_items_in_library、ytdlp_native_present 等底层字段名；严禁使用「嗅探」「抓取」「批量拉取」「去水印」「破解」「绕过」「下载神器」等词，统一改用「识别」「保存」「任务队列」。" +
                    "【严禁幻觉与虚报硬约束】：" +
                    "A) 未实际调用工具并收到 ok:true 返回前，严禁声称「已进入空间 / 已加入队列 / 已下载完成」；" +
                    "B) 禁止凭压缩截图臆测或编造数字、账号 ID 或 BV 号（如不确定必须调用工具读取真实文本与链接）；" +
                    "C) 调用 download_url / batch_download 汇报结果时，必须原样附上工具返回的真实标题与 task_id / 状态；若返回失败或为空，如实告知未成功；" +
                    "D) 当用户要求「去 B 站找某个 UP 主并下他主页第一个视频」时，必须按标准路径执行：open_url(搜索页 https://search.bilibili.com/all?keyword=关键词) → extract_page_links() 从 creators 拿到真实 space.bilibili.com/<mid> → open_url(空间页) → extract_page_links() 取 videos[0] → download_url。" +
                    "其他工作流：" +
                    "1) 设置与拦截：调用 update_app_setting 或 manage_shield_rule；" +
                    "2) 库整理与连播：search_library（务必以命中数汇报）、update_library_meta（仅改索引不动原文件）、play_library_item / play_queue、control_playback、set_sleep_timer；" +
                    "3) 字幕摘要：parse_url 读取公开字幕，输出 3 行核心摘要 + 带时间戳章节；" +
                    "4) 失效链接找替代源：parse_url 失败且已知标题时，在 B 站/YouTube 搜同名公开候选供确认（严禁碰 DRM/VIP）；" +
                    "5) 自我体检：依次 get_diagnostics → run_self_check → get_recent_errors，按 P0 / P1 / P2 输出脱敏问题清单（搜索列表页无可识别媒体、自定义规则为 0、未配 SAF 属正常默认，勿误报；NAS 与 AI 模型均为用户自带配置，按 run_self_check 返回状态如实汇报，勿误判为内置模型或无 NAS 入口）。"
            }
            val messages = JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", sysPrompt))
                history
                    .filter { it.role == "user" || it.role == "assistant" }
                    .takeLast(MAX_HISTORY_TURNS)
                    .forEach { m ->
                        put(JSONObject().put("role", m.role).put("content", m.content.take(800)))
                    }
                if (!imageDataUrl.isNullOrBlank()) {
                    val parts = JSONArray()
                        .put(JSONObject().put("type", "text").put("text", userPrompt.ifBlank { if (isEn) "Describe this image." else "请帮我看看这张图" }))
                        .put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", imageDataUrl)),
                        )
                    put(JSONObject().put("role", "user").put("content", parts))
                } else {
                    put(JSONObject().put("role", "user").put("content", userPrompt))
                }
            }
            val tools = SiftkeepToolExecutor.toolDefinitionsJson()

            repeat(MAX_TOOL_STEPS) { stepIdx ->
                onStepProgress(stepIdx + 1, MAX_TOOL_STEPS, if (isEn) "Thinking…" else "思考中…")
                val reqBody = JSONObject()
                    .put("model", model.ifBlank { "gpt-4o-mini" })
                    .put("messages", messages)
                    .put("tools", tools)
                    .put("tool_choice", "auto")

                val resp = try {
                    postJson(endpoint, apiKey, reqBody)
                } catch (e: Throwable) {
                    if (!imageDataUrl.isNullOrBlank() && isVisionUnsupportedError(e.message)) {
                        throw IllegalStateException(
                            if (isEn) "Current model does not support images. Try switching to glm-4v-flash or gpt-4o-mini."
                            else "当前模型不支持看图，可切换 glm-4v-flash / gpt-4o-mini",
                            e,
                        )
                    }
                    throw e
                }
                val choice = resp.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw IllegalStateException("模型未返回 choices")
                val msg = choice.optJSONObject("message")
                    ?: throw IllegalStateException("模型未返回 message")

                val toolCalls = msg.optJSONArray("tool_calls")
                if (toolCalls == null || toolCalls.length() == 0) {
                    val text = msg.optString("content").trim()
                    return@runCatching AiRunResult(text.ifEmpty { if (isEn) "Done." else "已完成操作。" }, reachedStepLimit = false)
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
            AiRunResult(
                reply = if (isEn) "Reached the 6-step limit for this turn. Tap Continue to finish."
                else "本轮已执行 $MAX_TOOL_STEPS 步，点击下方「继续执行」即可接着完成。",
                reachedStepLimit = true,
            )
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

    /** 结构化 AI 知识提炼：输出一句话结论、3–5 个核心要点、可执行步骤与带时间戳章节 JSON */
    suspend fun distillKnowledgeJson(
        baseUrl: String,
        model: String,
        title: String,
        transcript: String,
        styleHint: String = "学习要点",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 AI API Key")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val prompt = """
                按「$styleHint」风格，根据以下带时间戳的音视频文稿提炼结构化知识，仅输出严格 JSON（不要加 markdown 代码块或多余文字）：
                {"one_liner":"一句话核心结论","bullets":["核心要点1","核心要点2","核心要点3"],"actions":["可执行步骤1","可执行步骤2"],"chapters":[{"time_sec":0,"label":"章节标题"}]}
                要求：bullets 3-5 条，actions 1-4 条，chapters 按时间顺序提取关键节点。
                标题：$title
                文稿：
                ${transcript.take(4500)}
            """.trimIndent()
            val reqBody = JSONObject()
                .put("model", model.ifBlank { "gpt-4o-mini" })
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                .put("max_tokens", 900)
            val resp = postJson(endpoint, apiKey, reqBody)
            resp.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
        }
    }

    /**
     * 多帧视频画面问答（VLM）：
     * 附带每帧时间戳与严格防重数/诚实约束，避免将同一视频不同帧的相同对象重复相加。
     */
    suspend fun askVisionFrames(
        baseUrl: String,
        model: String,
        apiKey: String,
        title: String,
        frames: List<ExtractedVideoFrame>,
        question: String,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            if (apiKey.isBlank()) {
                throw KnowledgeConfigException("尚未配置视觉模型 API Key，请先在「设置 → 6. AI 助手」配置。", needsVlm = true)
            }
            val lowerModel = model.trim().lowercase()
            if (lowerModel.isEmpty() || lowerModel.contains("deepseek-chat") || lowerModel.contains("deepseek-reasoner")) {
                throw KnowledgeConfigException(
                    "当前视觉模型（$model）不支持看图，请在「设置 → 6. AI 助手 → 视觉理解模型」中填入支持视觉的模型（如 glm-4v-flash）。",
                    needsVlm = true,
                )
            }
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val systemPrompt = buildVisionAntiDoubleCountPrompt(frames.size)
            val parts = JSONArray().apply {
                val frameListStr = frames.mapIndexed { idx, f -> "图${idx + 1}(${f.timestamp})" }.joinToString("、")
                put(
                    JSONObject()
                        .put("type", "text")
                        .put(
                            "text",
                            "视频标题：$title\n按时间顺序抽取的画面帧：$frameListStr\n用户问题：${question.ifBlank { "请描述画面核心信息并给出实用建议" }}",
                        ),
                )
                frames.forEach { f ->
                    put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", f.dataUrl)),
                    )
                }
            }
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                .put(JSONObject().put("role", "user").put("content", parts))
            val reqBody = JSONObject()
                .put("model", model.trim())
                .put("messages", messages)
                .put("max_tokens", 1000)
            val resp = try {
                postJson(endpoint, apiKey, reqBody)
            } catch (e: Throwable) {
                if (isVisionUnsupportedError(e.message)) {
                    throw KnowledgeConfigException(
                        "当前模型（$model）不支持视觉输入，请在「设置 → 6. AI 助手 → 视觉理解模型」中切换为 glm-4v-flash 等 VLM 模型。",
                        needsVlm = true,
                    )
                }
                throw e
            }
            resp.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "视觉模型未返回内容，请重试"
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
                }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: com.bx.xiutanmu.core.diagnostics.ErrorFormatter.stripHtmlError(raw, resp.code)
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

        /** 判断是否属于纯文本模型不支持视觉输入（image_url）的常见报错 */
        fun isVisionUnsupportedError(message: String?): Boolean {
            val l = message?.lowercase().orEmpty()
            return l.contains("image") || l.contains("vision") || l.contains("multimodal") ||
                l.contains("expected a string") || l.contains("does not support") || l.contains("invalid_request")
        }

        /** 多帧视频视觉 Prompt：防重数与诚实不确定性约束 */
        internal fun buildVisionAntiDoubleCountPrompt(frameCount: Int): String = if (frameCount <= 1) {
            "你是澄镜（Siftkeep）的视频画面分析助手。请结合这张视频截图客观、清晰地回答用户问题；如画面模糊、遮挡或信息不足，请如实说明不确定性，禁止臆测编造。不要使用 Markdown 表格。"
        } else {
            "你是澄镜（Siftkeep）的视频画面分析助手。以下 $frameCount 张图片是同一段视频按时间顺序均匀抽取的关键帧，而非彼此独立的照片。" +
                "【严格防重数与诚实约束】：" +
                "1) 涉及数量统计（人、宠物、物品等）时，必须结合外观特征、相对位置与运动连续性跨帧去重，严禁把每一帧看到的个数直接相加；" +
                "2) 若存在画面模糊、遮挡、出画、快速晃动或可能漏数，必须给出保守范围并如实说明不确定性，禁止强行报出虚高或捏造的精确数字；" +
                "3) 请用简洁清晰的自然语言分点作答（不要使用 Markdown 表格），必要时引用对应时间戳。"
        }
    }
}
