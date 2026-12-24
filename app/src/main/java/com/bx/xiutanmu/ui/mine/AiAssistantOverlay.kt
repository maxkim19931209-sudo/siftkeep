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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.AiChatMessage
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.launch

/**
 * 极简「AI 指令」对话覆盖层（BYOK + Function Calling，默认关闭）。
 * 仅在当前会话调用本机受控工具，API Key 仅存本地 Keystore。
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
    val scope = rememberCoroutineScope()

    val aiEnabled by container.settings.aiEnabled.collectAsStateWithLifecycle(initialValue = false)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsStateWithLifecycle(initialValue = "https://api.openai.com/v1")
    val aiModel by container.settings.aiModel.collectAsStateWithLifecycle(initialValue = "gpt-4o-mini")

    val messages = remember { mutableStateListOf<AiChatMessage>() }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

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

    fun send(prompt: String) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty() || busy) return
        if (!aiEnabled) {
            messages += AiChatMessage(role = "error", content = "AI 助手当前处于关闭状态，请先在「设置 → AI 助手」中开启并配置 API Key。")
            return
        }
        if (!container.aiKeyStore.hasApiKey()) {
            messages += AiChatMessage(role = "error", content = "尚未配置 API Key，请先在「设置 → AI 助手」中填写并测试连接。")
            return
        }
        input = ""
        messages += AiChatMessage(role = "user", content = trimmed)
        busy = true
        scope.launch {
            val res = container.aiClient.runInstruction(
                baseUrl = aiBaseUrl,
                model = aiModel,
                userPrompt = trimmed,
                executor = executor,
                onToolEvent = { toolName, summary ->
                    scope.launch {
                        val existingIdx = messages.indexOfLast { it.role == "tool" && it.toolName == toolName && it.content == "执行中..." }
                        if (existingIdx >= 0 && summary != "执行中...") {
                            messages[existingIdx] = messages[existingIdx].copy(content = summary)
                        } else {
                            messages += AiChatMessage(role = "tool", content = summary, toolName = toolName)
                        }
                    }
                },
            )
            busy = false
            res.fold(
                onSuccess = { reply -> messages += AiChatMessage(role = "assistant", content = reply) },
                onFailure = { err -> messages += AiChatMessage(role = "error", content = ErrorFormatter.toUserMessage(err)) },
            )
        }
    }

    BackHandler { onClose() }

    Column(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, "返回", onClick = onClose)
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
            }
        }

        // 快捷示例胶囊
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(
                stringResource(R.string.ai_chip_audio) to "看看我库里存了哪些音频",
                stringResource(R.string.ai_chip_diag) to "诊断一下刚才的页面",
                stringResource(R.string.ai_chip_fetch) to "帮我解析一个公开视频或主页链接，先告诉我需要提供什么",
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
                            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 2.dp)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("可用本机能力", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "· 查询本地「库」中的视频/音频（不暴露敏感路径）\n" +
                                "· 获取当前页脱敏诊断与盾牌拦截域名\n" +
                                "· 在内置浏览器打开链接、解析元数据或加入下载队列",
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
                    "tool" -> Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 1.dp)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(
                            "工具执行 · ${m.toolName.orEmpty()}",
                            color = p.ink,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            m.content,
                            color = p.inkSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 15.sp,
                        )
                    }
                    "error" -> Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 1.dp)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Text("提示", color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        Text(m.content, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    }
                    else -> Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 2.dp)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        Text(m.content, color = p.ink, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                XiuTextField(input, { input = it }, stringResource(R.string.ai_input_hint))
            }
            PillButton(
                text = if (busy) stringResource(R.string.ai_thinking) else stringResource(R.string.ai_send),
                filled = true,
                enabled = !busy && input.isNotBlank(),
            ) {
                send(input)
            }
        }
    }
}
