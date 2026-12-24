package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.AiMemoryRepository
import com.bx.xiutanmu.core.ai.MemoryCategory
import com.bx.xiutanmu.core.database.AiMemoryEntity
import com.bx.xiutanmu.core.settings.NasProtocol
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuSwitch
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.launch

/**
 * 「模型是租的，记忆是你的」本地 AI 记忆管理页：
 * - 增删改查、分类筛选（偏好/规则/纠错）、单条开关、一键清空；
 * - 本地导出 Markdown/JSON、粘贴 JSON 导入；
 * - 一键 WebDAV 备份/恢复到 NAS（严格排除 API Key、密码与保险箱数据）。
 */
@Composable
fun AiMemoryOverlay(
    container: AppContainer,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    val memories by container.aiMemories.memories.collectAsStateWithLifecycle(initialValue = emptyList())
    val nasProtocol by container.settings.nasProtocol.collectAsStateWithLifecycle(initialValue = NasProtocol.WEBHOOK)
    val nasEndpoint by container.settings.nasEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasWebDavUser by container.settings.nasWebDavUsername.collectAsStateWithLifecycle(initialValue = "")

    var filterCat by remember { mutableStateOf<MemoryCategory?>(null) }
    var editingItem by remember { mutableStateOf<AiMemoryEntity?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }
    var webDavBusy by remember { mutableStateOf(false) }

    val filtered = remember(memories, filterCat) {
        if (filterCat == null) memories else memories.filter { it.category == filterCat!!.code }
    }
    val enabledTokens = remember(memories) {
        val block = AiMemoryRepository.buildPromptMemoryBlock(memories)
        if (block == null) 0 else AiMemoryRepository.estimateTokens(block)
    }

    BackHandler { onClose() }

    Box(Modifier.fillMaxSize()) {
        MistBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, "返回", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("AI 记忆", color = p.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "模型是租的，记忆是你的",
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                CircleIconButton(R.drawable.ic_add, "新增记忆") {
                    SiftkeepHaptics.tick(view)
                    editingItem = null
                    showEditor = true
                }
                Spacer(Modifier.width(4.dp))
                CircleIconButton(R.drawable.ic_share, "导出与 WebDAV 备份") {
                    SiftkeepHaptics.tick(view)
                    showBackupSheet = true
                }
                if (memories.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    CircleIconButton(R.drawable.ic_trash, "清空记忆") {
                        SiftkeepHaptics.tick(view)
                        showClearConfirm = true
                    }
                }
            }

            // 分类筛选胶囊 + 最右侧 token 预算轻灰胶囊（零截断）
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val cats: List<Pair<String, MemoryCategory?>> = listOf(
                    "全部" to null,
                    "偏好" to MemoryCategory.PREFERENCE,
                    "规则" to MemoryCategory.RULE,
                    "纠错" to MemoryCategory.CORRECTION,
                )
                cats.forEach { (label, cat) ->
                    val active = filterCat == cat
                    Box(
                        Modifier
                            .clip(CircleShape)
                            .background(if (active) p.ink else p.surface)
                            .clickable { filterCat = cat }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(label, color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, maxLines = 1, softWrap = false)
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "约 $enabledTokens/${AiMemoryRepository.MAX_MEMORY_TOKENS}",
                    color = p.inkMuted,
                    fontSize = 10.5.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(p.surfaceMuted)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (filtered.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有本地 AI 记忆", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "记下你的回答偏好、总结规则或常用纠错。\n更换 DeepSeek / MiMo / Gemini 或本地模型时自动生效，严禁存 Key 与保险箱信息。",
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                        Spacer(Modifier.height(14.dp))
                        PillButton("+ 新建一条记忆", filled = true) {
                            editingItem = null
                            showEditor = true
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { m ->
                        val cat = MemoryCategory.fromCode(m.category)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.5.dp)
                                .clickable {
                                    editingItem = m
                                    showEditor = true
                                }
                                .padding(14.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    cat.label,
                                    color = p.inkSecondary,
                                    fontSize = 10.5.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(p.surfaceMuted)
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    m.title,
                                    color = p.ink,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                XiuSwitch(
                                    checked = m.enabled,
                                    onCheckedChange = { on ->
                                        scope.launch { container.aiMemories.setEnabled(m.id, on) }
                                    },
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                m.content,
                                color = p.inkSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showEditor) {
        val init = editingItem
        var cat by remember(init) { mutableStateOf(MemoryCategory.fromCode(init?.category)) }
        var title by remember(init) { mutableStateOf(init?.title.orEmpty()) }
        var content by remember(init) { mutableStateOf(init?.content.orEmpty()) }

        XiuBottomSheet(
            onDismiss = { showEditor = false },
            title = if (init == null) "新建 AI 记忆" else "编辑 AI 记忆",
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MemoryCategory.entries.forEach { c ->
                    PillButton(c.label, filled = cat == c, modifier = Modifier.weight(1f)) { cat = c }
                }
            }
            Spacer(Modifier.height(10.dp))
            XiuTextField(title, { title = it }, "简短标题（如：摘要风格 / 回答语调）")
            Spacer(Modifier.height(8.dp))
            XiuTextField(content, { content = it }, "具体规则或偏好（严禁填写 API Key、密码或保险箱信息）")
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (init != null) {
                    PillButton("删除", modifier = Modifier.weight(0.8f)) {
                        scope.launch {
                            container.aiMemories.delete(init.id)
                            showEditor = false
                            context.toast("已删除记忆")
                        }
                    }
                }
                PillButton("保存", filled = true, modifier = Modifier.weight(1.2f)) {
                    scope.launch {
                        container.aiMemories.upsert(
                            id = init?.id ?: 0L,
                            category = cat,
                            title = title,
                            content = content,
                            enabled = init?.enabled ?: true,
                        ).fold(
                            onSuccess = {
                                showEditor = false
                                context.toast("已保存本地 AI 记忆")
                            },
                            onFailure = { context.toast(it.message ?: "保存失败") },
                        )
                    }
                }
            }
        }
    }

    if (showBackupSheet) {
        var importDraft by remember { mutableStateOf("") }
        XiuBottomSheet(onDismiss = { showBackupSheet = false }, title = "导出与 WebDAV 备份") {
            Text(
                "所有导出与备份均严格排除 API Key、WebDAV 密码与保险箱数据。",
                color = p.inkSecondary,
                fontSize = 11.5.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("复制 Markdown", modifier = Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(AiMemoryRepository.exportToMarkdown(memories)))
                    context.toast("已复制 Markdown 记忆备份")
                }
                PillButton("复制 JSON", modifier = Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(AiMemoryRepository.exportToJson(memories)))
                    context.toast("已复制 JSON 记忆备份")
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(if (webDavBusy) "处理中…" else "WebDAV 备份到 NAS", enabled = !webDavBusy, modifier = Modifier.weight(1f)) {
                    if (nasProtocol != NasProtocol.WEBDAV || nasEndpoint.isBlank()) {
                        context.toast("请先在「设置 → NAS 与远程推送」配置 WebDAV")
                        return@PillButton
                    }
                    webDavBusy = true
                    scope.launch {
                        val json = AiMemoryRepository.exportToJson(memories)
                        container.nasPusher.uploadWebDavText(
                            endpoint = nasEndpoint,
                            fileName = AiMemoryRepository.WEBDAV_BACKUP_FILENAME,
                            content = json,
                            webDavUsername = nasWebDavUser,
                        ).fold(
                            onSuccess = { context.toast("已备份 ${memories.size} 条记忆至 NAS WebDAV") },
                            onFailure = { context.toast(it.message ?: "WebDAV 备份失败") },
                        )
                        webDavBusy = false
                    }
                }
                PillButton(if (webDavBusy) "处理中…" else "从 NAS 恢复", enabled = !webDavBusy, modifier = Modifier.weight(1f)) {
                    if (nasProtocol != NasProtocol.WEBDAV || nasEndpoint.isBlank()) {
                        context.toast("请先在「设置 → NAS 与远程推送」配置 WebDAV")
                        return@PillButton
                    }
                    webDavBusy = true
                    scope.launch {
                        container.nasPusher.downloadWebDavText(
                            endpoint = nasEndpoint,
                            fileName = AiMemoryRepository.WEBDAV_BACKUP_FILENAME,
                            webDavUsername = nasWebDavUser,
                        ).fold(
                            onSuccess = { json ->
                                container.aiMemories.importJson(json).fold(
                                    onSuccess = { n -> context.toast("已从 NAS 恢复 $n 条新记忆") },
                                    onFailure = { context.toast("解析备份失败：${it.message}") },
                                )
                            },
                            onFailure = { context.toast(it.message ?: "WebDAV 恢复失败") },
                        )
                        webDavBusy = false
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            XiuTextField(importDraft, { importDraft = it }, "粘贴 JSON 备份文本进行本地导入")
            Spacer(Modifier.height(8.dp))
            PillButton("从上方 JSON 导入", filled = true, enabled = importDraft.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                scope.launch {
                    container.aiMemories.importJson(importDraft).fold(
                        onSuccess = { n ->
                            importDraft = ""
                            showBackupSheet = false
                            context.toast("已导入 $n 条记忆（自动跳过重复与敏感项）")
                        },
                        onFailure = { context.toast("JSON 格式错误：${it.message}") },
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        XiuBottomSheet(onDismiss = { showClearConfirm = false }, title = "清空全部 AI 记忆") {
            Text("确认清空本机保存的 ${memories.size} 条 AI 记忆？此操作不可撤销。", color = p.inkSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("取消", modifier = Modifier.weight(1f)) { showClearConfirm = false }
                PillButton("确认清空", filled = true, modifier = Modifier.weight(1f)) {
                    scope.launch {
                        container.aiMemories.clearAll()
                        showClearConfirm = false
                        context.toast("已清空全部 AI 记忆")
                    }
                }
            }
        }
    }
}
