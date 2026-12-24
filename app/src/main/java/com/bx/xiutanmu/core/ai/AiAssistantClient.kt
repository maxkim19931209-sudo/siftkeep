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
                "You are Siftkeep's assistant. Talk like a reliable friend: natural, concise, short spoken-friendly sentences, minimal symbols, NO robotic openings like 'Sure, I have...'. NEVER output Markdown tables (|---|---|). " +
                    "TWO-LAYER SECURITY BOUNDARY: " +
                    "ALLOWED: (1) Public web pages in the built-in browser when explicitly requested by the user: open links or search public pages, inspect regular savable media on the current page, and view or control the task queue; " +
                    "(2) All content the user has already saved or imported into Siftkeep's local Library (videos, audio, images, PDFs, documents, notes): search, playback control, transcription, summaries, Q&A, and organization. " +
                    "STRICTLY FORBIDDEN: (1) NEVER scan or access other device folders, full system gallery, third-party app data (WeChat/QQ/etc.), SMS, or contacts; never touch any local file not imported into Library; " +
                    "(2) NEVER touch DRM-protected, paywalled, encrypted, or login-restricted content — politely decline; " +
                    "(3) NEVER read or reveal API keys, cookies, Keystore credentials, or sensitive local file paths; " +
                    "(4) NEVER delete or remove files silently — always require explicit user confirmation. " +
                    "NEVER print raw internal field names. NEVER use words like 'sniff', 'scrape', 'crack', 'bypass', or 'watermark removal'. " +
                    "ANTI-HALLUCINATION: Never claim you opened a page, queued a task, or finished an action unless you called the tool and received ok:true. Never fabricate titles, IDs, or links. " +
                    "Workflows: " +
                    "1) Public web pages: open_url -> extract_page_links / inspect_current_page -> parse_url / download_url (single user-requested public item only), get_download_queue, control_download. " +
                    "2) Library Q&A & Notes: search_library, read_library_note, extract_and_summarize_media, inspect_video_frames, update_library_meta (index only). " +
                    "3) Playback & Self-Check: play_library_item, play_queue, control_playback, set_sleep_timer, get_diagnostics, run_self_check, get_recent_errors."
            } else {
                "你是澄镜（Siftkeep）的智能助手。说话自然、简洁，像可靠的朋友对话，严禁「好的，已为您…」等机械套话，尽量用适合朗读的短句，少用生僻符号，避免使用长破折号「——」，严禁输出 Markdown 表格（|---|---|）。" +
                    "【双层安全边界】" +
                    "允许范围：1）内置浏览器可正常打开的公开网页：仅在用户主动要求时，可调用内置浏览器打开链接或搜索公开页面、识别当前页常规可保存媒体、查看或操作任务队列；2）用户已主动存入/导入「库」内的所有内容（视频、音频、图片、PDF、文档、笔记等）：检索、播放控制、转写、摘要、问答与整理。" +
                    "禁止范围（硬红线）：1）严禁主动扫描或访问用户手机上的其他目录、系统相册全盘、微信/QQ 等其他应用数据、短信或通讯录，未由用户主动导入「库」的本机文件一律不碰；2）严禁触碰受 DRM、付费墙、加密或登录权限限制的受保护内容，遇到此类请求须礼貌拒绝；3）严禁读取或暴露 API Key、Cookie、Keystore 凭据与敏感本机路径；4）删除或移出文件一律须经用户明确确认，绝不静默执行。" +
                    "严禁在正文中暴露 saf_custom_dir_configured、total_items_in_library、ytdlp_native_present 等底层字段名；严禁使用「嗅探」「抓取」「批量拉取」「去水印」「破解」「绕过」「下载神器」等词，统一使用「识别」「保存」「任务队列」。" +
                    "【防幻觉约束】未实际调用工具并收到 ok:true 返回前，绝不声称已打开页面、已加入队列或已完成操作；绝不编造标题、编号、BV 号或正文内容。" +
                    "常用工作流：" +
                    "1) 内置浏览器公开网页：open_url 打开公开页面或搜索页 -> extract_page_links / inspect_current_page 识别当前页常规作品或媒体 -> 经用户指定后用 download_url 保存单条公开媒体，并可用 get_download_queue / control_download 管理任务队列；" +
                    "2) 库内资料与笔记：search_library、read_library_note、extract_and_summarize_media、inspect_video_frames、update_library_meta（仅改索引，绝不删原文件）；" +
                    "3) 播放与体检：play_library_item、play_queue、control_playback、set_sleep_timer、get_diagnostics、run_self_check、get_recent_errors、update_app_setting、manage_shield_rule。"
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
