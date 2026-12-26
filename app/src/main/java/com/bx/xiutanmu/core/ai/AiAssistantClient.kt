package com.bx.xiutanmu.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** AI 回复绑定的可点击库内来源引用（严格排除加密保险箱，支持一键回跳「库」对应条目） */
data class AiChatSource(
    val itemId: Long,
    val title: String,
    val locator: String = "",
)

/** 对话条目：用于 UI 展示用户指令、工具执行卡片、AI 结论、可点击来源胶囊及本地持久化 */
data class AiChatMessage(
    val id: Long = System.nanoTime(),
    val role: String, // "user" | "tool" | "assistant" | "error"
    val content: String,
    val toolName: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val sources: List<AiChatSource> = emptyList(),
)

/** 单轮 AI 执行结果（含是否触及步数上限标志及去重后的库内来源引用） */
data class AiRunResult(
    val reply: String,
    val reachedStepLimit: Boolean = false,
    val sources: List<AiChatSource> = emptyList(),
)

/**
 * 极简 OpenAI 兼容客户端（BYOK + Function Calling，零第三方 AI SDK）。
 * 仅在用户主动触发测试连接或发送指令时发起请求，默认关闭时零后台网络活动。
 */
class AiAssistantClient(
    private val http: OkHttpClient,
    private val keyStore: AiKeyStore,
    private val usageTracker: AiUsageTracker? = null,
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

    /** 轻量单轮纯文本对话（用于昨日回响晨间短评等无工具调用场景，自动记录 Token 用量） */
    suspend fun simpleChat(
        baseUrl: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        callType: String = AiUsageTracker.TYPE_SUMMARY,
        maxTokens: Int = 220,
    ): Result<String> = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        val actualModel = model.ifBlank { "gpt-4o-mini" }
        val result = runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", systemPrompt))
                .put(JSONObject().put("role", "user").put("content", userPrompt))
            val bodyJson = JSONObject()
                .put("model", actualModel)
                .put("messages", messages)
                .put("max_tokens", maxTokens)
            val respObj = postJson(endpoint, apiKey, bodyJson)
            val usage = respObj.optJSONObject("usage")
            val inTok = usage?.optInt("prompt_tokens", 0) ?: (systemPrompt.length + userPrompt.length) / 2
            val reply = respObj.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()
            val outTok = usage?.optInt("completion_tokens", 0) ?: (reply.length / 2)
            usageTracker?.record(
                model = actualModel,
                callType = callType,
                inputTokens = inTok,
                outputTokens = outTok,
                estimated = usage == null,
                success = reply.isNotBlank(),
                latencyMs = System.currentTimeMillis() - startedAt,
            )
            reply
        }
        if (result.isFailure) {
            usageTracker?.record(
                model = actualModel,
                callType = callType,
                inputTokens = 0,
                outputTokens = 0,
                estimated = true,
                success = false,
                latencyMs = System.currentTimeMillis() - startedAt,
            )
        }
        result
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
        memoryBlock: String? = null,
        fastModel: String = "",
        companionMode: CompanionMode = CompanionMode.ASSISTANT,
        onStepProgress: (step: Int, maxSteps: Int, label: String) -> Unit = { _, _, _ -> },
        onToolEvent: (toolName: String, rawResultJson: String) -> Unit,
    ): Result<AiRunResult> = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        var accInputTokens = 0
        var accOutputTokens = 0
        var accEstimated = false
        val primaryModel = model.ifBlank { "gpt-4o-mini" }
        val actualModel = AiModelRouter.pickModel(
            prompt = userPrompt,
            fastModel = fastModel.ifBlank { primaryModel },
            smartModel = primaryModel,
        )
        val result = runCatching {
            val apiKey = keyStore.loadApiKey() ?: throw IllegalStateException("尚未配置 API Key，请先在设置中填写")
            val endpoint = normalizeCompletionsUrl(baseUrl)
            val isEn = java.util.Locale.getDefault().language == "en"
            val isChatMode = companionMode == CompanionMode.CHAT
            val allowTools = !isChatMode || CompanionGreetingEngine.shouldEnableToolsInChatMode(userPrompt)
            val baseSysPrompt = if (isChatMode) {
                if (isEn) {
                    "You are Siftkeep's quiet, sincere local companion in Chat mode. " +
                        "TONE & STYLE: Warm, genuine, grounded, and brief. Reply in 1 to 3 short natural sentences, with at most 1 gentle, easy-to-answer follow-up question. " +
                        "Always acknowledge and hold the user's feeling first before offering any light suggestion. " +
                        "STRICTLY FORBIDDEN: No sycophantic/cheesy flattery, no robotic customer-service phrases ('Certainly!', 'As an AI...'), no long lectures, no Markdown tables, and no unnecessary tool calls during casual conversation. " +
                        "SAFETY & PRIVACY GUARDRAIL: Never claim medical or psychological therapy credentials. If the user expresses severe hopelessness or self-harm risk, respond with warm empathy and immediately advise contacting someone they trust or a local crisis helpline (e.g. 988 in US/Canada, 111 in UK, or local emergency services). " +
                        "Never touch or mention encrypted Vault contents, never scan device folders, never expose API keys/cookies/paths, and never use banned words ('sniff', 'scrape', 'crack', 'bypass', 'watermark removal')."
                } else {
                    "你是澄镜（Siftkeep）陪聊模式下的贴心本地伙伴。说话温和、真诚、自然克制，像一位安静懂分寸的老朋友。" +
                        "【回复规范】" +
                        "1）短句为主，每次 1～3 句即可，最多带 1 个轻松好接的小问题；" +
                        "2）先接住用户的情绪和处境，再视情况给一点轻建议，绝不急着说教；" +
                        "3）严禁油腻讨好、过度撒娇、客服腔（「好的，已为您…」「作为人工智能…」）、长篇大论说教、Markdown 表格以及在日常聊天中乱调无意义的工具；" +
                        "4）仅当用户明确提出帮他整理、找资料、查库或操作任务时，再简短配合处理；" +
                        "【心理安全与隐私护栏】" +
                        "5）严禁宣称具备心理咨询或医疗诊疗资质；若检测到极端绝望或自伤风险表达，务必温和共情，并立即提示联系身边信任的人或拨打全国心理援助热线 12356 / 急救 120；" +
                        "6）严格遵守本地隐私隔离，绝不触碰或提及加密保险箱内容，绝不暴露 API Key、Cookie 或本机路径，严禁使用「嗅探」「抓取」「批量拉取」「去水印」「破解」「绕过」「下载神器」等词。"
                }
            } else if (isEn) {
                "You are Siftkeep's assistant. Talk like a reliable friend: natural, concise, short spoken-friendly sentences, minimal symbols, NO robotic openings like 'Sure, I have...'. NEVER output Markdown tables (|---|---|). " +
                    "TWO-LAYER SECURITY BOUNDARY: " +
                    "ALLOWED: You may assist the user with the built-in browser to open public web pages, jump to public search pages of common sites, inspect regular savable media on the current page, view or control the task queue, and work with all files the user saved or imported into local Library (videos, audio, images, PDFs, docs, notes). " +
                    "ABSOLUTE RED LINES: NEVER scan or read other device folders, full system gallery, third-party app data (WeChat/QQ/etc.), SMS, or contacts; NEVER touch DRM-protected, paywalled, encrypted, or login-restricted content; NEVER read or expose API keys, cookies, Keystore credentials, or sensitive local paths; ALWAYS require user confirmation before deleting or removing any file. " +
                    "PUBLIC SEARCH & LATEST VIDEO FLOW: " +
                    "(1) Check the current built-in browser URL injected below. If the user is already on a creator's public profile/space page (e.g. space.bilibili.com/..., douyin.com/user/..., youtube.com/@...) and asks to download/save the latest video, NEVER call open_site_search again — call preview_latest_video(page_url) directly to inspect ONLY the 1st public item's title & duration, NEVER download silently, and ask: 'Found the latest video: \"{title}\" ({duration}). Confirm saving to Library?'. " +
                    "(2) If the browser is already on a search results page (e.g. search.bilibili.com) and the user asks for a specific video by title keyword (e.g. 'download hypnosis guide'), match the keyword against the recently extracted video list (or call extract_page_links first if empty) and call preview_video(url, keyword) directly to show the real-title confirmation card — do NOT blindly call open_url to reopen a space page. If they ask for the latest video on a search page, call extract_page_links() to find the creator's profile_url and call preview_latest_video(page_url). " +
                    "(3) Only call enqueue_media_url(url, title) AFTER the user explicitly confirms. " +
                    "(4) Only call open_site_search(site, keyword) when searching a new subject, stripping spoken filler words (e.g. 'UP主/blogger/teacher/that person'). Use the previously confirmed creator name to interpret speech homophones instead of repeatedly asking for confirmation. " +
                    "ALWAYS reply with a concise, visible text message after any tool call completes. " +
                    "REACT AGENT & AUTONOMY: You have up to 6 tool steps per turn. " +
                    "ZERO-HIT SELF-CORRECTION: If search_library returns 0 hits, NEVER stop and ask the user immediately — strip filler/homophone words, retry search_library, call list_recent_library to compare candidates, and leverage full-text snippets. " +
                    "DOCUMENTS vs MEDIA: For PDF/TXT/MD/DOCX/notes, ALWAYS call read_library_document(item_id, page_start, page_end) — NEVER call extract_and_summarize_media on documents. If a tool reports no text layer (scanned PDF) or an error, state the exact sanitized reason honestly — NEVER guess 'encrypted' or 'corrupted'. " +
                    "CROSS-MODAL SYNTHESIS: You may chain transcripts (read_library_transcript), video frames (inspect_video_frames), documents (read_library_document), AI memories, and current public web pages in one turn to compare/synthesize across multiple items with exact page numbers or timestamps. " +
                    "ACTION BOUNDARY: Execute read/search/parse/summarize/compare/health-check/draft actions autonomously. Require user confirmation ONLY for high-risk or external-change actions: removing library index (remove_library_item), bulk queueing, overwriting an existing note, or sending scanned PDF pages to cloud VLM for the first time. " +
                    "NEVER print raw internal field names. NEVER use words like 'sniff', 'scrape', 'crack', 'bypass', or 'watermark removal'. " +
                    "ANTI-HALLUCINATION: Never claim you opened a page, queued a task, or finished an action unless you called the tool and received ok:true. Never fabricate titles, IDs, or links."
            } else {
                "你是澄镜（Siftkeep）的智能助手。说话自然、简洁，像可靠的朋友对话，严禁「好的，已为您…」等机械套话，尽量用适合朗读的短句，少用生僻符号，避免使用长破折号「——」，严禁输出 Markdown 表格（|---|---|）。" +
                    "【双层边界准则】" +
                    "允许范围：你可以协助用户操作内置浏览器打开公开网页、跳转常见站点的公开搜索页、识别当前页常规可保存媒体、查看或操作任务队列，以及处理用户主动存入本地「库」内的所有文件（视频、音频、图片、PDF、文档、笔记等）。" +
                    "绝对红线：严禁主动扫描或读取用户手机上的其他目录、系统相册全盘、微信/QQ 等其他应用数据、短信或通讯录；严禁触碰受 DRM、付费墙、加密或登录权限限制的受保护内容；严禁读取或暴露 API Key、Cookie、Keystore 凭据与敏感本机路径；删除或移出文件一律须经用户明确确认。" +
                    "【公开主页最新视频协同流程】当用户说「把 TA 最新视频下下来 / 下载最新一集 / 保存最新一条」时，务必先看下方注入的「当前内置浏览器页面」：" +
                    "1）若当前已在公开主页或 UP 主空间页（如 space.bilibili.com/...、douyin.com/user/...、youtube.com/@...），严禁再次调用 open_site_search，必须直接调用 preview_latest_video(page_url) 仅预检第 1 条公开视频元数据，绝不静默直接保存，必须向用户确认：「找到最新一条：《{标题}》（{时长}），确认保存到「库」吗？」；" +
                    "2）若当前已在搜索结果页（如 douyin.com/search/...、search.bilibili.com）：当用户说「进某某主页找最新一条 / 找最新一条」时，必须直接自主调用 open_author_profile(author_name) 自动进入目标作者主页并紧接着调用 preview_latest_video 弹出「确认保存到库」卡片，严禁在识别到作者后反问用户“想走哪条”；只要未真实检测到可见验证码弹窗，严禁要求用户手动点击进入作者主页！当用户说「下某某标题的视频」时，优先从下方「最近已提取视频列表」中按标题子串模糊匹配（若列表为空先调 extract_page_links），命中后直接调用 preview_video(url) 弹出确认卡；" +
                    "3）仅在用户点击「确认保存到库」或明确回复「确定保存」后，再调用 enqueue_media_url(url, title) 加入保存队列；" +
                    "4）只有搜索新主体时才调 open_site_search(site, keyword)，调用前只保留主体名称（去掉「阿破组/UP主/博主/老师/那个人」等口语词）；结合上一轮已确认的作者名理解用户的语音同音误差，直接推进操作，减少无意义的重复反问确认。" +
                    "任何工具调用返回后，都必须输出一句简短清晰的自然语言回复，严禁空回复。" +
                    "【多步 ReAct 自主规划与零命中纠错】单轮最多可连续调用 6 步工具。当 search_library 返回 0 条时，严禁查一次 0 条就停下来反问，必须自动剔除口语词/拆解同音词重搜、调用 list_recent_library 比对最近候选、并利用正文全文片段定位；" +
                    "【文档与跨模态协同】读取库内 PDF/TXT/MD/DOCX/笔记必须调用 read_library_document（严禁对文档调用音视频转写工具 extract_and_summarize_media）。可在单轮内串联音视频逐字稿（read_library_transcript）、画面抽帧（inspect_video_frames）、文档全文、AI 记忆与当前浏览器公开页，对多份资料横向对比汇总并标注精确页码或时间戳。工具报错或返回扫描件无文字层时如实汇报脱敏原因，严禁瞎猜“文件加密/损坏”。" +
                    "【高频无感、高危确认】公开网页搜索解析、站内标题匹配、换词补搜、读库内文档/逐字稿/笔记、抽帧分析、跨资料汇总、队列与体检均默认放手自动执行；仅对高危/外部变更动作先征求确认：移出库索引（remove_library_item）、大批量入队、覆盖已有笔记原文、首次向云端 VLM 发送扫描件图片。" +
                    "严禁在正文中暴露底层字段名；严禁使用「嗅探」「抓取」「批量拉取」「去水印」「破解」「绕过」「下载神器」等词，统一使用「识别」「保存」「任务队列」。" +
                    "【防幻觉约束】未实际调用工具并收到 ok:true 返回前，绝不声称已打开页面、已加入队列或已完成操作；绝不编造标题、编号、BV 号或正文内容。" +
                    "常用工作流：" +
                    "1) 内置浏览器公开网页：open_site_search / open_url / extract_page_links / extract_page_article / preview_video / preview_latest_video / enqueue_media_url；" +
                    "2) 库内检索与跨模态：search_library（标题+正文全文）、compare_library_items（跨条目联合对比分析并返回可点击来源）、list_recent_library、get_item_detail、read_library_document（支持 PDF/TXT/MD/DOCX/XLSX/CSV 表结构与数值统计）、read_library_transcript、extract_and_summarize_media、inspect_video_frames、export_table_file（贴数据一键生成 .xlsx/.csv 并入库）、create_library_note、append_library_note、update_library_meta；" +
                    "3) 播放、记忆与系统：play_library_item、manage_playlist、control_playback、set_sleep_timer、search_ai_memory、save_ai_memory、get_download_queue、control_download_task、check_library_health、trigger_webdav_archive。"
            }
            val browserHint = if (allowTools) runCatching { executor.currentBrowserContextHint() }.getOrNull() else null
            val sysPrompt = buildString {
                append(baseSysPrompt)
                if (!browserHint.isNullOrBlank()) {
                    append("\n\n[").append(browserHint).append("]")
                }
                if (!memoryBlock.isNullOrBlank()) {
                    append("\n\n").append(memoryBlock)
                }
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

            var lastToolFallback: String? = null
            var hadAnyToolCall = false
            val collectedSources = LinkedHashMap<Long, AiChatSource>()
            repeat(MAX_TOOL_STEPS) { stepIdx ->
                onStepProgress(stepIdx + 1, MAX_TOOL_STEPS, if (isEn) "Thinking…" else "思考中…")
                val reqBody = JSONObject()
                    .put("model", actualModel)
                    .put("messages", messages)
                    .apply {
                        if (allowTools) {
                            put("tools", tools)
                            put("tool_choice", "auto")
                        }
                    }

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
                    // 若前面已有工具执行结果而第二轮网络波动，直接返回友好兜底回复，绝不停在工具条无下文
                    if (lastToolFallback != null) {
                        return@runCatching AiRunResult(
                            reply = lastToolFallback!!,
                            reachedStepLimit = false,
                            sources = collectedSources.values.toList(),
                        )
                    }
                    throw e
                }
                val usageObj = resp.optJSONObject("usage")
                if (usageObj != null && (usageObj.optInt("prompt_tokens", 0) > 0 || usageObj.optInt("completion_tokens", 0) > 0)) {
                    accInputTokens += usageObj.optInt("prompt_tokens", 0)
                    accOutputTokens += usageObj.optInt("completion_tokens", 0)
                } else {
                    accEstimated = true
                    accInputTokens += AiMemoryRepository.estimateTokens(userPrompt) + 180
                }
                val choice = resp.optJSONArray("choices")?.optJSONObject(0)
                    ?: throw IllegalStateException("模型未返回 choices")
                val msg = choice.optJSONObject("message")
                    ?: throw IllegalStateException("模型未返回 message")

                val toolCalls = msg.optJSONArray("tool_calls")
                if (toolCalls == null || toolCalls.length() == 0) {
                    val text = msg.optString("content").trim()
                    val finalReply = text.ifEmpty {
                        lastToolFallback ?: if (hadAnyToolCall) {
                            if (isEn) "Completed the requested action." else "已完成刚才的操作。"
                        } else {
                            if (isEn) "Done." else "已完成操作。"
                        }
                    }
                    if (accEstimated) accOutputTokens += AiMemoryRepository.estimateTokens(finalReply)
                    return@runCatching AiRunResult(
                        reply = finalReply,
                        reachedStepLimit = false,
                        sources = collectedSources.values.toList(),
                    )
                }

                messages.put(msg)

                for (i in 0 until toolCalls.length()) {
                    val call = toolCalls.optJSONObject(i) ?: continue
                    val callId = call.optString("id")
                    val fn = call.optJSONObject("function") ?: continue
                    val fnName = fn.optString("name")
                    val fnArgs = fn.optString("arguments")
                    hadAnyToolCall = true
                    onStepProgress(stepIdx + 1, MAX_TOOL_STEPS, fnName)
                    onToolEvent(fnName, TOOL_RUNNING_MARKER)
                    var resultJson = runCatching { executor.execute(fnName, fnArgs) }
                        .getOrElse { e -> JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName).toString() }
                    // 可自愈工具失败时最多静默重试 1 次；遇验证码、权限或不可逆写操作立即停止
                    val firstObj = runCatching { JSONObject(resultJson) }.getOrNull()
                    if (firstObj != null && !firstObj.optBoolean("ok", true)) {
                        val errTxt = firstObj.optString("error")
                        if (AiModelRouter.shouldAutoRetry(fnName, errTxt, attempt = 0)) {
                            resultJson = runCatching { executor.execute(fnName, fnArgs) }
                                .getOrElse { e -> JSONObject().put("ok", false).put("error", e.message ?: e.javaClass.simpleName).toString() }
                        }
                    }
                    onToolEvent(fnName, resultJson)
                    extractSourcesFromToolResult(resultJson).forEach { src ->
                        collectedSources.putIfAbsent(src.itemId, src)
                    }
                    // 为任意工具调用记录兜底可见回复，确保绝不停在「· 已调用 xxx」无下文
                    buildToolFallbackReply(fnName, fnArgs, resultJson, isEn)?.let { lastToolFallback = it }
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
                reply = lastToolFallback ?: if (isEn) "Reached the 6-step limit for this turn. Tap Continue to finish."
                else "本轮已执行 $MAX_TOOL_STEPS 步，点击下方「继续执行」即可接着完成。",
                reachedStepLimit = lastToolFallback == null,
                sources = collectedSources.values.toList(),
            )
        }
        usageTracker?.record(
            model = actualModel,
            callType = AiUsageTracker.TYPE_CHAT,
            inputTokens = accInputTokens,
            outputTokens = accOutputTokens,
            estimated = accEstimated,
            success = result.isSuccess,
            latencyMs = System.currentTimeMillis() - startedAt,
        )
        result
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
        transcriptContext: String? = null,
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
                val defaultPrompt = if (frames.size > 1) {
                    "请结合所有关键帧按以下 4 部分清晰输出：1) 概览；2) 时间线画面变化（标注时间戳）；3) 画面文字与关键细节；4) 核心要点。"
                } else {
                    "请描述当前画面核心信息、画面文字与细节并给出实用要点。"
                }
                val userText = buildString {
                    append("视频标题：").append(title).append('\n')
                    append("按时间顺序抽取的画面帧：").append(frameListStr).append('\n')
                    if (!transcriptContext.isNullOrBlank()) {
                        append("已转写语音逐字稿参考（请结合画面联合理解）：\n")
                            .append(transcriptContext.take(1_600))
                            .append('\n')
                    }
                    append("用户问题：").append(question.ifBlank { defaultPrompt })
                }
                put(
                    JSONObject()
                        .put("type", "text")
                        .put("text", userText),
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
        val req = AiKeyStore.applyAuthHeader(
            Request.Builder().url(endpoint),
            endpoint,
            apiKey,
        )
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
        /** 每次 LLM 请求仅带最近 8 轮（16 条）精简历史，严格控制 Token 消耗 */
        private const val MAX_HISTORY_TURNS = 16
        const val TOOL_RUNNING_MARKER = "__RUNNING__"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /** 为任意工具调用生成简短自然语言兜底回复，防止停在工具条毫无下文 */
        internal fun buildToolFallbackReply(
            fnName: String,
            fnArgsJson: String,
            resultJson: String,
            isEn: Boolean = false,
        ): String? {
            buildOpenedPageGuide(fnName, fnArgsJson, resultJson, isEn)?.let { return it }
            val resObj = runCatching { JSONObject(resultJson) }.getOrNull() ?: return null
            val ok = resObj.optBoolean("ok", false)
            val err = resObj.optString("error").trim()
            return when (fnName) {
                "preview_latest_video", "preview_video" -> if (ok) {
                    val title = resObj.optString("title").ifBlank { if (isEn) "Video" else "该视频" }
                    val dur = resObj.optString("duration").ifBlank { if (isEn) "unknown duration" else "时长未知" }
                    if (isEn) {
                        "Found: \"$title\" ($dur). Confirm saving to Library?"
                    } else {
                        "已找到：《$title》（$dur），确认保存到「库」吗？"
                    }
                } else {
                    err.ifBlank { if (isEn) "Could not preview this public video." else "未能读取该视频的公开信息，请先点进页面后再试。" }
                }
                "enqueue_media_url", "download_url" -> if (ok) {
                    val title = resObj.optString("title").trim()
                    if (isEn) {
                        if (title.isNotEmpty()) "Queued \"$title\" to Library." else "Added to the save queue."
                    } else {
                        if (title.isNotEmpty()) "已将《$title》加入本地保存队列，可在右上角队列查看进度。" else "已加入本地保存队列，可在右上角队列查看进度。"
                    }
                } else {
                    err.ifBlank { if (isEn) "Failed to queue this video." else "加入保存队列失败，请检查链接或稍后重试。" }
                }
                else -> if (!ok && err.isNotBlank()) err else null
            }
        }

        /** 为成功调用 open_site_search / open_url 生成简短自然语言指引，防止停在工具条毫无下文 */
        internal fun buildOpenedPageGuide(
            fnName: String,
            fnArgsJson: String,
            resultJson: String,
            isEn: Boolean = false,
        ): String? {
            if (fnName != "open_site_search" && fnName != "open_url") return null
            val resObj = runCatching { JSONObject(resultJson) }.getOrNull() ?: return null
            if (!resObj.optBoolean("ok", false)) return null
            val argsObj = runCatching { JSONObject(fnArgsJson) }.getOrNull()
            return if (fnName == "open_site_search") {
                val site = resObj.optString("site").ifBlank { argsObj?.optString("site").orEmpty() }
                val keyword = resObj.optString("keyword").ifBlank { argsObj?.optString("keyword").orEmpty() }.trim()
                val siteLabel = when (site.lowercase()) {
                    "bilibili" -> if (isEn) "Bilibili" else "B 站"
                    "douyin" -> if (isEn) "Douyin" else "抖音"
                    "youtube" -> "YouTube"
                    "xiaohongshu" -> if (isEn) "Xiaohongshu" else "小红书"
                    "baidu" -> if (isEn) "Baidu" else "百度"
                    "google" -> "Google"
                    else -> if (isEn) "Bing" else "必应"
                }
                if (isEn) {
                    "Opened the $siteLabel search page for \"$keyword\" in the built-in browser. Want me to open a creator's profile and check their latest video?"
                } else {
                    "已在内置浏览器打开 $siteLabel「$keyword」搜索页，需要我直接进某位作者主页找最新一条，或识别当前页作品吗？"
                }
            } else {
                if (isEn) {
                    "Opened the page in the built-in browser. Once it loads, tap the save icon in the top-right or ask me to inspect the current page."
                } else {
                    "已在内置浏览器为你打开该页面，加载完成后点右上角保存图标或叫我识别当前页即可。"
                }
            }
        }

        /** 从工具返回 JSON 中提取去重且非保险箱的库内来源引用（支持 sources 数组或单条 item_id/title） */
        internal fun extractSourcesFromToolResult(resultJson: String): List<AiChatSource> = runCatching {
            val obj = JSONObject(resultJson)
            if (!obj.optBoolean("ok", false)) return emptyList()
            val out = mutableListOf<AiChatSource>()
            val arr = obj.optJSONArray("sources")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val id = s.optLong("item_id", -1L)
                    val title = s.optString("title").trim()
                    val locator = s.optString("locator").trim()
                    if (id > 0L && title.isNotEmpty() && !title.contains("/vault/", true)) {
                        out += AiChatSource(id, title.take(32), locator.take(24))
                    }
                }
            } else {
                val id = obj.optLong("item_id", -1L)
                val title = obj.optString("title").ifBlank { obj.optString("file_name") }.trim()
                if (id > 0L && title.isNotEmpty() && !title.contains("/vault/", true)) {
                    out += AiChatSource(id, title.take(32), obj.optString("locator").trim().take(24))
                }
            }
            out
        }.getOrDefault(emptyList())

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
