package com.bx.xiutanmu.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.ai.DistillStyle
import com.bx.xiutanmu.core.ai.MediaKnowledgeEngine
import com.bx.xiutanmu.core.ai.MediaKnowledgeSummary
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文档（PDF / Word）统一两段式「原文 → 提炼」面板：
 * - 四标签：`原文 | 学习要点 | 会议纪要 | 灵感速记`；
 * - 严格先缓存纯净原文（PDF 保留 `[P1]` 页码，Word 保留 `[§1]` 段落锚点），切 3 个提炼模式不重解析原文件；
 * - 外层统一 `SelectionContainer` 支持长按自由划词，并提供「复制当前页/段」与「复制全文」；
 * - 扫描件 PDF 或断网时诚实提示，禁止瞎编总结。
 */
@Composable
fun DocumentDistillSheet(
    title: String,
    sourceText: String,
    currentSectionText: String,
    currentSectionLabel: String,
    isScannedPdf: Boolean,
    container: AppContainer,
    onJumpAnchor: ((Int) -> Unit)? = null,
    onOpenPluginCenter: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val p = Xiu.palette

    // 0 = 原文，1 = 学习要点，2 = 会议纪要，3 = 灵感速记
    var activeTab by remember { mutableStateOf(0) }
    val styleCache = remember(title, sourceText.hashCode()) { mutableStateMapOf<DistillStyle, MediaKnowledgeSummary>() }
    var loadingStyle by remember { mutableStateOf<DistillStyle?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun loadStyle(style: DistillStyle, force: Boolean = false) {
        if (!force && styleCache[style] != null) {
            errorMsg = null
            return
        }
        if (isScannedPdf || sourceText.isBlank()) {
            errorMsg = "该 PDF 为扫描件/纯图片，可前往插件中心下载离线 OCR 后识别。"
            return
        }
        if (!MediaKnowledgeEngine.isNetworkAvailable(context)) {
            errorMsg = "离线原文已就绪，联网或连接桌面算力节点后可继续提炼要点。"
            return
        }
        loadingStyle = style
        errorMsg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val aiEnabled = container.settings.aiEnabled.first()
                    if (!aiEnabled || !container.aiKeyStore.hasApiKey()) {
                        error("请先在「设置 → 6. AI 助手」开启并配置 API Key")
                    }
                    val baseUrl = container.settings.aiBaseUrl.first()
                    val model = container.settings.aiModel.first()
                    val rawJson = container.aiClient.distillKnowledgeJson(
                        baseUrl = baseUrl,
                        model = model,
                        title = title,
                        transcript = sourceText.take(6_000),
                        styleHint = "${style.label}（${style.promptHint}）",
                    ).getOrThrow()
                    MediaKnowledgeEngine.parseSummaryJson(rawJson, sourceText, "document")
                        ?: error("AI 返回格式异常，请重试")
                }
            }
            loadingStyle = null
            res.fold(
                onSuccess = { styleCache[style] = it },
                onFailure = { err -> errorMsg = err.message ?: "提炼失败，请重试" },
            )
        }
    }

    LaunchedEffect(activeTab) {
        when (activeTab) {
            1 -> loadStyle(DistillStyle.STUDY)
            2 -> loadStyle(DistillStyle.MEETING)
            3 -> loadStyle(DistillStyle.IDEA)
        }
    }

    val tabLabels = listOf("原文", DistillStyle.STUDY.label, DistillStyle.MEETING.label, DistillStyle.IDEA.label)
    val selectedStyle = when (activeTab) {
        1 -> DistillStyle.STUDY
        2 -> DistillStyle.MEETING
        3 -> DistillStyle.IDEA
        else -> null
    }

    XiuBottomSheet(onDismiss = onDismiss, title = "AI 提炼") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabLabels.forEachIndexed { idx, label ->
                PillButton(label, filled = activeTab == idx, modifier = Modifier.weight(1f)) {
                    SiftkeepHaptics.tick(view)
                    activeTab = idx
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        if (activeTab == 0) {
            if (isScannedPdf || sourceText.isBlank()) {
                val hasOcr = "rapidocr-zh-lite" in container.plugins.installedIds.value
                Text(
                    if (hasOcr) {
                        "该 PDF 为扫描件/纯图片。已检测到离线 OCR 模型包，当前版本可在 AI 对话中授权视觉识图或等待离线推理引擎接入。"
                    } else {
                        "该 PDF 为扫描件/纯图片，可前往插件中心下载离线 OCR 后识别。"
                    },
                    color = p.ink,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                if (!hasOcr && onOpenPluginCenter != null) {
                    Spacer(Modifier.height(12.dp))
                    PillButton("前往插件中心下载离线 OCR", filled = true) {
                        onDismiss()
                        onOpenPluginCenter()
                    }
                }
            } else {
                SelectionContainer {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        sourceText.split(Regex("""\n{2,}""")).forEach { block ->
                            val anchorNum = Regex("""^\[(?:P|第\s*)(\d+)(?:\s*页)?]""").find(block.trim())
                                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .then(
                                        if (anchorNum != null && onJumpAnchor != null) {
                                            Modifier.clickable {
                                                SiftkeepHaptics.tick(view)
                                                onJumpAnchor(anchorNum)
                                                onDismiss()
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                Text(block.trim(), color = p.ink, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (currentSectionText.isNotBlank()) {
                        PillButton("复制$currentSectionLabel", modifier = Modifier.weight(1f)) {
                            SiftkeepHaptics.tick(view)
                            clipboard.setText(AnnotatedString(currentSectionText))
                            context.toast("已复制$currentSectionLabel")
                        }
                    }
                    PillButton("复制全文", filled = true, modifier = Modifier.weight(1f)) {
                        SiftkeepHaptics.tick(view)
                        clipboard.setText(AnnotatedString(sourceText))
                        context.toast("已复制全文（保留页码/章节锚点）")
                    }
                }
            }
        } else if (selectedStyle != null) {
            val summary = styleCache[selectedStyle]
            when {
                loadingStyle == selectedStyle -> {
                    Text("正在基于缓存原文提炼「${selectedStyle.label}」…", color = p.inkSecondary, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                }
                errorMsg != null && summary == null -> {
                    Text(errorMsg!!, color = p.ink, fontSize = 13.sp, lineHeight = 20.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isScannedPdf && onOpenPluginCenter != null) {
                            PillButton("前往插件中心", filled = true) {
                                onDismiss()
                                onOpenPluginCenter()
                            }
                        } else {
                            PillButton("重试", filled = true) { loadStyle(selectedStyle, force = true) }
                        }
                    }
                }
                summary != null -> {
                    SelectionContainer {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState()),
                        ) {
                            if (summary.oneLiner.isNotBlank()) {
                                Text("一句话结论", color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(3.dp))
                                Text(summary.oneLiner, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                                Spacer(Modifier.height(10.dp))
                            }
                            if (summary.bullets.isNotEmpty()) {
                                Text("核心要点", color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                summary.bullets.forEach { b ->
                                    Text("· $b", color = p.ink, fontSize = 13.sp, lineHeight = 19.sp)
                                    Spacer(Modifier.height(3.dp))
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (summary.actions.isNotEmpty()) {
                                Text("可执行步骤", color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                summary.actions.forEachIndexed { idx, a ->
                                    Text("${idx + 1}. $a", color = p.ink, fontSize = 13.sp, lineHeight = 19.sp)
                                    Spacer(Modifier.height(3.dp))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("重新提炼") { loadStyle(selectedStyle, force = true) }
                        Spacer(Modifier.weight(1f))
                        PillButton("复制全文", filled = true) {
                            SiftkeepHaptics.tick(view)
                            val copyText = buildString {
                                append("$title · ${selectedStyle.label}\n\n")
                                if (summary.oneLiner.isNotBlank()) append("结论：${summary.oneLiner}\n\n")
                                if (summary.bullets.isNotEmpty()) {
                                    append("核心要点：\n")
                                    summary.bullets.forEach { append("• $it\n") }
                                    append('\n')
                                }
                                if (summary.actions.isNotEmpty()) {
                                    append("可执行步骤：\n")
                                    summary.actions.forEachIndexed { i, a -> append("${i + 1}. $a\n") }
                                }
                            }.trim()
                            clipboard.setText(AnnotatedString(copyText))
                            context.toast("已复制提炼结果")
                        }
                    }
                }
            }
        }
    }
}
