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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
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
    var selectedBlockIndex by remember(sourceText) { mutableStateOf<Int?>(null) }
    val sanitizedSourceBlocks = remember(sourceText) {
        sourceText
            .split(Regex("""\n{2,}"""))
            .map { DocxHeadingSanitizer.stripSpuriousHeadingPrefix(it) }
            .filter { it.isNotBlank() }
    }
    val sanitizedFullText = remember(sanitizedSourceBlocks) {
        sanitizedSourceBlocks.joinToString("\n\n")
    }
    val styleCache = remember(title, sourceText.hashCode()) { mutableStateMapOf<DistillStyle, MediaKnowledgeSummary>() }
    var loadingStyle by remember { mutableStateOf<DistillStyle?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    fun styleLabelRes(style: DistillStyle): Int = when (style) {
        DistillStyle.STUDY -> R.string.aim_style_study
        DistillStyle.MEETING -> R.string.aim_style_meeting
        DistillStyle.IDEA -> R.string.aim_style_idea
    }

    fun loadStyle(style: DistillStyle, force: Boolean = false) {
        if (!force && styleCache[style] != null) {
            errorMsg = null
            return
        }
        if (isScannedPdf || sourceText.isBlank()) {
            errorMsg = context.getString(R.string.aim_doc_scanned_pdf_no_ocr)
            return
        }
        if (!MediaKnowledgeEngine.isNetworkAvailable(context)) {
            errorMsg = context.getString(R.string.aim_doc_offline_ready)
            return
        }
        loadingStyle = style
        errorMsg = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val aiEnabled = container.settings.aiEnabled.first()
                    if (!aiEnabled || !container.aiKeyStore.hasApiKey()) {
                        error(context.getString(R.string.aim_doc_need_ai_key))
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
                        ?: error(context.getString(R.string.aim_doc_invalid_ai_format))
                }
            }
            loadingStyle = null
            res.fold(
                onSuccess = { styleCache[style] = it },
                onFailure = { err -> errorMsg = err.message ?: context.getString(R.string.aim_doc_distill_failed) },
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

    val tabLabels = listOf(
        stringResource(R.string.aim_tab_source_text),
        stringResource(R.string.aim_style_study),
        stringResource(R.string.aim_style_meeting),
        stringResource(R.string.aim_style_idea),
    )
    val selectedStyle = when (activeTab) {
        1 -> DistillStyle.STUDY
        2 -> DistillStyle.MEETING
        3 -> DistillStyle.IDEA
        else -> null
    }

    XiuBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.aim_ai_distill_title)) {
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
                    stringResource(
                        if (hasOcr) R.string.aim_doc_scanned_pdf_has_ocr else R.string.aim_doc_scanned_pdf_no_ocr,
                    ),
                    color = p.ink,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                )
                if (!hasOcr && onOpenPluginCenter != null) {
                    Spacer(Modifier.height(12.dp))
                    PillButton(stringResource(R.string.aim_go_plugin_download_ocr), filled = true) {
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
                        sanitizedSourceBlocks.forEachIndexed { idx, cleanBlock ->
                            val isSelected = selectedBlockIndex == idx
                            val anchorNum = Regex("""^\[(?:P|第\s*)(\d+)(?:\s*页)?]""").find(cleanBlock)
                                ?.groupValues?.getOrNull(1)?.toIntOrNull()
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) p.surfaceMuted else androidx.compose.ui.graphics.Color.Transparent)
                                    .clickable {
                                        SiftkeepHaptics.tick(view)
                                        selectedBlockIndex = if (isSelected) null else idx
                                    }
                                    .padding(horizontal = if (isSelected) 8.dp else 2.dp, vertical = 4.dp),
                            ) {
                                Text(cleanBlock, color = p.ink, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                // 单按钮语义去重：未选段「复制全部原文」，选段切换为「复制第 §N 段」
                val activeSelIdx = selectedBlockIndex
                val selectedText = activeSelIdx?.let { sanitizedSourceBlocks.getOrNull(it) }
                val selectedSectionNum = selectedText?.let { blk ->
                    Regex("""^\[(?:§|P|第\s*)(\d+)(?:\s*页)?]""").find(blk)?.groupValues?.getOrNull(1)?.toIntOrNull()
                } ?: activeSelIdx?.plus(1)
                val copyButtonLabel = if (selectedText != null && selectedSectionNum != null) {
                    stringResource(R.string.aim_copy_paragraph_n, selectedSectionNum)
                } else {
                    stringResource(R.string.aim_copy_all_source)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(copyButtonLabel, filled = true, modifier = Modifier.weight(1f)) {
                        SiftkeepHaptics.tick(view)
                        if (selectedText != null && selectedSectionNum != null) {
                            clipboard.setText(AnnotatedString(selectedText))
                            context.toast(context.getString(R.string.aim_copied_paragraph_n, selectedSectionNum))
                        } else {
                            clipboard.setText(AnnotatedString(sanitizedFullText))
                            context.toast(context.getString(R.string.aim_copied_full_doc))
                        }
                    }
                }
            }
        } else if (selectedStyle != null) {
            val summary = styleCache[selectedStyle]
            val selectedStyleLabel = stringResource(styleLabelRes(selectedStyle))
            when {
                loadingStyle == selectedStyle -> {
                    Text(
                        stringResource(R.string.aim_doc_distilling_style, selectedStyleLabel),
                        color = p.inkSecondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                }
                errorMsg != null && summary == null -> {
                    Text(errorMsg!!, color = p.ink, fontSize = 13.sp, lineHeight = 20.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (isScannedPdf && onOpenPluginCenter != null) {
                            PillButton(stringResource(R.string.aim_go_plugin_center), filled = true) {
                                onDismiss()
                                onOpenPluginCenter()
                            }
                        } else {
                            PillButton(stringResource(R.string.aim_retry), filled = true) { loadStyle(selectedStyle, force = true) }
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
                                Text(stringResource(R.string.aim_section_one_liner), color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(3.dp))
                                Text(summary.oneLiner, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, lineHeight = 20.sp)
                                Spacer(Modifier.height(10.dp))
                            }
                            if (summary.bullets.isNotEmpty()) {
                                Text(stringResource(R.string.aim_section_bullets), color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Spacer(Modifier.height(4.dp))
                                summary.bullets.forEach { b ->
                                    Text("· $b", color = p.ink, fontSize = 13.sp, lineHeight = 19.sp)
                                    Spacer(Modifier.height(3.dp))
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            if (summary.actions.isNotEmpty()) {
                                Text(stringResource(R.string.aim_section_actions), color = p.inkSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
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
                        PillButton(stringResource(R.string.aim_redistill)) { loadStyle(selectedStyle, force = true) }
                        Spacer(Modifier.weight(1f))
                        PillButton(stringResource(R.string.aim_copy_full_text), filled = true) {
                            SiftkeepHaptics.tick(view)
                            val copyText = buildString {
                                append("$title · $selectedStyleLabel\n\n")
                                if (summary.oneLiner.isNotBlank()) {
                                    append(context.getString(R.string.aim_copy_label_conclusion))
                                    append(summary.oneLiner)
                                    append("\n\n")
                                }
                                if (summary.bullets.isNotEmpty()) {
                                    append(context.getString(R.string.aim_copy_label_bullets))
                                    summary.bullets.forEach { append("• $it\n") }
                                    append('\n')
                                }
                                if (summary.actions.isNotEmpty()) {
                                    append(context.getString(R.string.aim_copy_label_actions))
                                    summary.actions.forEachIndexed { i, a -> append("${i + 1}. $a\n") }
                                }
                            }.trim()
                            clipboard.setText(AnnotatedString(copyText))
                            context.toast(context.getString(R.string.aim_copied_distill_result))
                        }
                    }
                }
            }
        }
    }
}
