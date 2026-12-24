package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.AiChatMessage
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 极简「AI 指令」对话覆盖层（BYOK + Function Calling，默认关闭）。
 * - 底部输入栏独立 `navigationBarsPadding().imePadding()`，软键盘弹出时自动顶起；
 * - 工具执行卡片默认折叠为单行状态条，点击展开原始 JSON；
 * - AI 回复支持轻量富文本（渲染 `**粗体**` 并剥离行内反引号）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAssistantOverlay(
    container: AppContainer,
    controller: BrowserController,
    onSwitchToBrowse: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val aiEnabled by container.settings.aiEnabled.collectAsStateWithLifecycle(initialValue = false)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsStateWithLifecycle(initialValue = "https://api.openai.com/v1")
    val aiModel by container.settings.aiModel.collectAsStateWithLifecycle(initialValue = "gpt-4o-mini")

    val messages = remember { mutableStateListOf<AiChatMessage>() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    // 启动或重进时自动恢复本地持久化对话历史
    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) { container.aiChatStore.load() }
        if (messages.isEmpty() && saved.isNotEmpty()) {
            messages.addAll(saved)
        }
    }

    fun persistMessages() {
        val snapshot = messages.toList()
        container.appScope.launch(Dispatchers.IO) {
            container.aiChatStore.save(snapshot)
        }
    }

    val executor = remember(container, controller) {
        SiftkeepToolExecutor(
            context = context,
            container = container,
            controller = controller,
            onSwitchToBrowse = {
                onClose()
                onSwitchToBrowse()
            },
        )
    }

    val disabledErr = stringResource(R.string.ai_disabled_error)
    val noKeyErr = stringResource(R.string.ai_no_key_error)
    val clearedToast = stringResource(R.string.ai_cleared_toast)

    fun send(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || busy) return
        if (!aiEnabled) {
            messages += AiChatMessage(role = "error", content = disabledErr)
            persistMessages()
            return
        }
        if (!container.aiKeyStore.hasApiKey()) {
            messages += AiChatMessage(role = "error", content = noKeyErr)
            persistMessages()
            return
        }
        val priorHistory = messages.toList()
        input = ""
        messages += AiChatMessage(role = "user", content = trimmed)
        persistMessages()
        busy = true
        scope.launch {
            val res = container.aiClient.runInstruction(
                baseUrl = aiBaseUrl,
                model = aiModel,
                userPrompt = trimmed,
                executor = executor,
                history = priorHistory,
                onToolEvent = { toolName, rawJson ->
                    scope.launch {
                        val existingIdx = messages.indexOfLast {
                            it.role == "tool" && it.toolName == toolName && it.content == AiAssistantClient.TOOL_RUNNING_MARKER
                        }
                        if (existingIdx >= 0 && rawJson != AiAssistantClient.TOOL_RUNNING_MARKER) {
                            messages[existingIdx] = messages[existingIdx].copy(content = rawJson)
                        } else {
                            messages += AiChatMessage(role = "tool", content = rawJson, toolName = toolName)
                        }
                        persistMessages()
                    }
                },
            )
            busy = false
            res.fold(
                onSuccess = { reply -> messages += AiChatMessage(role = "assistant", content = reply) },
                onFailure = { err -> messages += AiChatMessage(role = "error", content = ErrorFormatter.toUserMessage(err)) },
            )
            persistMessages()
        }
    }

    BackHandler { onClose() }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.action_close), onClick = onClose)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mine_ai_command), color = p.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.ai_subtitle), color = p.inkSecondary, fontSize = 11.sp)
            }
            if (!aiEnabled || !container.aiKeyStore.hasApiKey()) {
                PillButton(stringResource(R.string.mine_settings)) {
                    onClose()
                    onOpenSettings()
                }
            } else if (messages.isNotEmpty() && !busy) {
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.ai_clear_chat)) {
                    SiftkeepHaptics.tick(view)
                    messages.clear()
                    container.appScope.launch(Dispatchers.IO) { container.aiChatStore.clear() }
                    context.toast(clearedToast)
                }
            }
        }

        // 快捷示例胶囊（严格走双语资源）
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                stringResource(R.string.ai_chip_audio) to stringResource(R.string.ai_chip_audio_prompt),
                stringResource(R.string.ai_chip_diag) to stringResource(R.string.ai_chip_diag_prompt),
                stringResource(R.string.ai_chip_fetch) to stringResource(R.string.ai_chip_fetch_prompt),
            ).forEach { (label, prompt) ->
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(p.surface)
                        .clickable { send(prompt) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(label, color = p.ink, fontSize = 12.sp)
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            stringResource(R.string.ai_capabilities_title),
                            color = p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            stringResource(R.string.ai_capabilities_body),
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
            items(messages, key = { it.id }) { m ->
                when (m.role) {
                    "user" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(p.ink)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(m.content, color = p.onInk, fontSize = 13.sp, lineHeight = 19.sp)
                        }
                    }

                    "tool" -> CollapsibleToolCard(
                        toolName = m.toolName.orEmpty(),
                        rawResult = m.content,
                    )

                    "error" -> Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(XiuRadius.Control), elevation = 1.dp)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text(
                            stringResource(R.string.ai_notice_title),
                            color = p.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(m.content, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }

                    else -> Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 2.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(
                            text = remember(m.content) { parseSimpleMarkdown(m.content) },
                            color = p.ink,
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                        )
                    }
                }
            }
        }

        // 底部输入栏：独立 navigationBarsPadding + imePadding，软键盘弹出自动顶起
        Row(
            Modifier
                .fillMaxWidth()
                .background(p.surface)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                XiuTextField(input, { input = it }, stringResource(R.string.ai_input_hint))
            }
            val canSend = !busy && input.isNotBlank()
            PillButton(
                text = if (busy) stringResource(R.string.ai_thinking) else stringResource(R.string.ai_send),
                filled = canSend,
                enabled = canSend,
            ) {
                send(input)
            }
        }
    }
}

/** 默认折叠为单行状态条的工具执行卡片，点击展开/收起原始脱敏 JSON */
@Composable
private fun CollapsibleToolCard(toolName: String, rawResult: String) {
    val p = Xiu.palette
    var expanded by remember { mutableStateOf(false) }
    val running = rawResult == AiAssistantClient.TOOL_RUNNING_MARKER || rawResult == "执行中..."
    val summary = if (running) {
        stringResource(R.string.ai_tool_running)
    } else {
        summarizeToolJson(toolName, rawResult)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Control), elevation = 1.dp)
            .clickable(enabled = !running) { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.ai_tool_called, toolName, summary),
                color = p.inkSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (!running) {
                Text(
                    if (expanded) "▴" else "▾",
                    color = p.inkMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.height(6.dp))
            Text(
                rawResult,
                color = p.inkMuted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 14.sp,
            )
        }
    }
}

/** 将工具原始 JSON 彻底去 JSON 化为干净的中/英文短状态，绝不截断暴露原始大括号 */
internal fun summarizeToolJson(toolName: String, raw: String): String {
    val isEn = java.util.Locale.getDefault().language == "en"
    val obj = runCatching { JSONObject(raw) }.getOrNull()
    val failed = obj == null || obj.has("error") || (obj.has("ok") && !obj.optBoolean("ok", true))
    return when (toolName) {
        "search_library" -> {
            if (failed) return if (isEn) "query failed" else "查询失败"
            val matched = obj!!.optInt("matched", 0)
            if (isEn) "$matched matched" else "命中 $matched 条"
        }
        "get_diagnostics" -> {
            if (failed) return if (isEn) "diagnostics failed" else "诊断失败"
            if (isEn) "diagnostics ready" else "已获取诊断"
        }
        "extract_page_links" -> {
            if (failed) return if (isEn) "extract failed" else "提取失败"
            val count = obj!!.optInt("count", 0)
            if (count > 0) (if (isEn) "$count works found" else "找到 $count 条作品")
            else (if (isEn) "no works found" else "未找到作品")
        }
        "parse_url" -> {
            if (failed) return if (isEn) "parse failed" else "解析失败"
            val count = obj!!.optInt("count", 0)
            if (count > 0) (if (isEn) "$count items parsed" else "解析 $count 条")
            else (if (isEn) "parsed" else "已解析")
        }
        "download_url" -> {
            if (failed) (if (isEn) "queue failed" else "入队失败")
            else (if (isEn) "queued" else "已入队")
        }
        "open_url" -> {
            if (failed) (if (isEn) "open failed" else "打开失败")
            else (if (isEn) "opened" else "已打开")
        }
        else -> {
            if (failed) (if (isEn) "failed" else "未完成")
            else (if (isEn) "done" else "已完成")
        }
    }
}

/** 轻量富文本解析：渲染 `**粗体**` 并剥离行内反引号 `` ` ``，避免原样暴露 Markdown 符号 */
internal fun parseSimpleMarkdown(raw: String): AnnotatedString {
    val cleaned = raw.replace("`", "")
    return buildAnnotatedString {
        var idx = 0
        while (idx < cleaned.length) {
            val start = cleaned.indexOf("**", idx)
            if (start < 0) {
                append(cleaned.substring(idx))
                break
            }
            val end = cleaned.indexOf("**", start + 2)
            if (end < 0) {
                append(cleaned.substring(idx))
                break
            }
            if (start > idx) append(cleaned.substring(idx, start))
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(cleaned.substring(start + 2, end))
            }
            idx = end + 2
        }
    }
}
