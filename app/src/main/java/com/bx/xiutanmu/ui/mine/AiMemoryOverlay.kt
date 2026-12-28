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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.res.stringResource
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

    fun categoryLabelRes(cat: MemoryCategory): Int = when (cat) {
        MemoryCategory.PREFERENCE -> R.string.aim_cat_preference
        MemoryCategory.RULE -> R.string.aim_cat_rule
        MemoryCategory.CORRECTION -> R.string.aim_cat_correction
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
                CircleIconButton(R.drawable.ic_back, stringResource(R.string.aim_back), onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.aim_memory_title), color = p.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        stringResource(R.string.aim_memory_subtitle),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                CircleIconButton(R.drawable.ic_add, stringResource(R.string.aim_memory_add_cd)) {
                    SiftkeepHaptics.tick(view)
                    editingItem = null
                    showEditor = true
                }
                Spacer(Modifier.width(4.dp))
                CircleIconButton(R.drawable.ic_share, stringResource(R.string.aim_memory_backup_title)) {
                    SiftkeepHaptics.tick(view)
                    showBackupSheet = true
                }
                if (memories.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    CircleIconButton(R.drawable.ic_trash, stringResource(R.string.aim_memory_clear_cd)) {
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
                    stringResource(R.string.aim_cat_all) to null,
                    stringResource(R.string.aim_cat_preference) to MemoryCategory.PREFERENCE,
                    stringResource(R.string.aim_cat_rule) to MemoryCategory.RULE,
                    stringResource(R.string.aim_cat_correction) to MemoryCategory.CORRECTION,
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
                    stringResource(R.string.aim_memory_token_budget, enabledTokens, AiMemoryRepository.MAX_MEMORY_TOKENS),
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
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 28.dp, end = 28.dp, top = 76.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.mascot_memory),
                            contentDescription = null,
                            modifier = Modifier.size(92.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.aim_memory_empty_title),
                            color = p.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.aim_memory_empty_desc),
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                            lineHeight = 19.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        Spacer(Modifier.height(16.dp))
                        PillButton(stringResource(R.string.aim_memory_create_first), filled = true) {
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
                                    stringResource(categoryLabelRes(cat)),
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
            title = stringResource(if (init == null) R.string.aim_memory_create_title else R.string.aim_memory_edit_title),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MemoryCategory.entries.forEach { c ->
                    PillButton(stringResource(categoryLabelRes(c)), filled = cat == c, modifier = Modifier.weight(1f)) { cat = c }
                }
            }
            Spacer(Modifier.height(10.dp))
            XiuTextField(title, { title = it }, stringResource(R.string.aim_memory_field_title))
            Spacer(Modifier.height(8.dp))
            androidx.compose.material3.OutlinedTextField(
                value = content,
                onValueChange = { content = it },
                placeholder = {
                    Text(
                        stringResource(R.string.aim_memory_field_content),
                        color = p.inkMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                },
                singleLine = false,
                minLines = 3,
                maxLines = 6,
                textStyle = androidx.compose.ui.text.TextStyle(color = p.ink, fontSize = 13.5.sp, lineHeight = 20.sp),
                shape = RoundedCornerShape(14.dp),
                colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = p.ink,
                    unfocusedBorderColor = p.hairline,
                    focusedContainerColor = p.surfaceMuted,
                    unfocusedContainerColor = p.surfaceMuted,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (init != null) {
                    PillButton(stringResource(R.string.aim_delete), modifier = Modifier.weight(0.8f)) {
                        scope.launch {
                            container.aiMemories.delete(init.id)
                            showEditor = false
                            context.toast(context.getString(R.string.aim_memory_deleted))
                        }
                    }
                }
                PillButton(stringResource(R.string.aim_save), filled = true, modifier = Modifier.weight(1.2f)) {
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
                                context.toast(context.getString(R.string.aim_memory_saved))
                            },
                            onFailure = { context.toast(it.message ?: context.getString(R.string.aim_save_failed)) },
                        )
                    }
                }
            }
        }
    }

    if (showBackupSheet) {
        var importDraft by remember { mutableStateOf("") }
        XiuBottomSheet(onDismiss = { showBackupSheet = false }, title = stringResource(R.string.aim_memory_backup_title)) {
            Text(
                stringResource(R.string.aim_memory_backup_privacy),
                color = p.inkSecondary,
                fontSize = 11.5.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.aim_copy_markdown), modifier = Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(AiMemoryRepository.exportToMarkdown(memories)))
                    context.toast(context.getString(R.string.aim_copied_markdown_backup))
                }
                PillButton(stringResource(R.string.aim_copy_json), modifier = Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(AiMemoryRepository.exportToJson(memories)))
                    context.toast(context.getString(R.string.aim_copied_json_backup))
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    stringResource(if (webDavBusy) R.string.aim_processing else R.string.aim_webdav_backup_nas),
                    enabled = !webDavBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    if (nasProtocol != NasProtocol.WEBDAV || nasEndpoint.isBlank()) {
                        context.toast(context.getString(R.string.aim_webdav_not_configured))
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
                            onSuccess = { context.toast(context.getString(R.string.aim_webdav_backup_done, memories.size)) },
                            onFailure = { context.toast(it.message ?: context.getString(R.string.aim_webdav_backup_failed)) },
                        )
                        webDavBusy = false
                    }
                }
                PillButton(
                    stringResource(if (webDavBusy) R.string.aim_processing else R.string.aim_webdav_restore_nas),
                    enabled = !webDavBusy,
                    modifier = Modifier.weight(1f),
                ) {
                    if (nasProtocol != NasProtocol.WEBDAV || nasEndpoint.isBlank()) {
                        context.toast(context.getString(R.string.aim_webdav_not_configured))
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
                                    onSuccess = { n -> context.toast(context.getString(R.string.aim_webdav_restore_done, n)) },
                                    onFailure = { context.toast(context.getString(R.string.aim_webdav_parse_failed, it.message.orEmpty())) },
                                )
                            },
                            onFailure = { context.toast(it.message ?: context.getString(R.string.aim_webdav_restore_failed)) },
                        )
                        webDavBusy = false
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            XiuTextField(importDraft, { importDraft = it }, stringResource(R.string.aim_memory_import_placeholder))
            Spacer(Modifier.height(8.dp))
            PillButton(stringResource(R.string.aim_memory_import_btn), filled = true, enabled = importDraft.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                scope.launch {
                    container.aiMemories.importJson(importDraft).fold(
                        onSuccess = { n ->
                            importDraft = ""
                            showBackupSheet = false
                            context.toast(context.getString(R.string.aim_memory_import_done, n))
                        },
                        onFailure = { context.toast(context.getString(R.string.aim_memory_import_json_error, it.message.orEmpty())) },
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        XiuBottomSheet(onDismiss = { showClearConfirm = false }, title = stringResource(R.string.aim_memory_clear_title)) {
            Text(stringResource(R.string.aim_memory_clear_desc, memories.size), color = p.inkSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.aim_cancel), modifier = Modifier.weight(1f)) { showClearConfirm = false }
                PillButton(stringResource(R.string.aim_confirm_clear), filled = true, modifier = Modifier.weight(1f)) {
                    scope.launch {
                        container.aiMemories.clearAll()
                        showClearConfirm = false
                        context.toast(context.getString(R.string.aim_memory_cleared))
                    }
                }
            }
        }
    }
}
