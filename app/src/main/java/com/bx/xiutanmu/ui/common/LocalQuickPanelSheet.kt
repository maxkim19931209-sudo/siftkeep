package com.bx.xiutanmu.ui.common

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.LibraryFtsIndex
import com.bx.xiutanmu.core.echo.EchoRange
import com.bx.xiutanmu.core.echo.EchoStats
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 未接 AI 纯本地快捷面板（点击悬浮球直接呼出，零假输入框、零大卡片推销）：
 * - 6 个纯本地原地秒执行动作：记一句 / 找资料 / 睡眠定时 / 昨日回响 / 导入文件 / 一键清缓存；
 * - 6 个按钮正下方仅保留一行克制小字链接：「想开启澄镜对话？接入 AI ›」。
 */
@Composable
fun LocalQuickPanelSheet(
    container: AppContainer,
    controller: BrowserController,
    isBrowseTabActive: Boolean,
    hasAiKey: Boolean = false,
    detectedMediaCount: Int = 0,
    onOpenEcho: () -> Unit,
    onJumpLibrarySearch: () -> Unit,
    onOpenPluginClean: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenCompanionChat: () -> Unit = {},
    onSummarizeCurrentPage: () -> Unit = {},
    onOpenProcessDetect: () -> Unit,
    onSwitchToBrowse: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val playerState by container.player.state.collectAsStateWithLifecycle()
    val browserState by controller.state.collectAsStateWithLifecycle()
    val adEnabled by container.adBlocker.enabled.collectAsStateWithLifecycle()
    val blockedCount by container.adBlocker.blockedOnPage.collectAsStateWithLifecycle()
    val interceptedCount by container.adBlocker.interceptedOnPage.collectAsStateWithLifecycle()
    val overlayBlockedCount by container.adBlocker.overlayBlockedOnPage.collectAsStateWithLifecycle()
    val strictPurify by container.adBlocker.strictPurify.collectAsStateWithLifecycle()
    val allowedHosts by container.adBlocker.allowedHosts.collectAsStateWithLifecycle()
    val totalPageBlocked = blockedCount + interceptedCount + overlayBlockedCount
    val currentHost = remember(browserState.url) {
        com.bx.xiutanmu.core.adblock.AdBlocker.normalizeHost(
            runCatching { android.net.Uri.parse(browserState.url).host }.getOrNull(),
        )
    }
    val isCurrentAllowed = currentHost != null && currentHost in allowedHosts
    var showShieldExpand by remember { mutableStateOf(false) }
    val orphanBytes by container.plugins.orphanCacheBytes.collectAsStateWithLifecycle()
    val yesterdayEcho by remember {
        container.dailyEcho.observeStats(EchoRange.YESTERDAY)
    }.collectAsStateWithLifecycle(
        initialValue = EchoStats(
            range = EchoRange.YESTERDAY,
            startDate = "",
            endDate = "",
            totalDurationSeconds = 0L,
            totalEvents = 0,
            videoCount = 0,
            audioCount = 0,
            documentCount = 0,
            noteCount = 0,
            aiActionCount = 0,
            mutedPopupsCount = 0,
            topReplayedTitle = null,
            topReplayedCount = 0,
            latestActiveTime = null,
            activeDaysCount = 0,
        ),
    )

    var showQuickNote by remember { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }
    var showSleepPicker by remember { mutableStateOf(false) }
    var showEchoPreview by remember { mutableStateOf(false) }
    var cleaningCache by remember { mutableStateOf(false) }
    var savingWebArticle by remember { mutableStateOf(false) }
    var pendingWebSource by remember { mutableStateOf<com.bx.xiutanmu.core.storage.DetectedSource?>(null) }
    var pendingWebPayload by remember { mutableStateOf<Array<String>?>(null) }
    var pendingMergeBook by remember { mutableStateOf<com.bx.xiutanmu.core.storage.BookIdentity?>(null) }
    var pendingMergePayload by remember { mutableStateOf<Array<String>?>(null) }
    var duplicateWebReceipt by remember { mutableStateOf<com.bx.xiutanmu.core.storage.BrowserSaveResult?>(null) }

    fun runPanelWebSave(
        pageUrl: String,
        pageTitle: String,
        headingH1: String,
        pageBody: String,
        pct: Int,
        overwriteDuplicate: Boolean = false,
        mergeBookDecision: Boolean? = null,
    ) {
        if (savingWebArticle) return
        savingWebArticle = true
        container.appScope.launch(Dispatchers.IO) {
            val res = com.bx.xiutanmu.core.storage.BrowserSaveBridge.saveWebArticle(
                context = context,
                sourceUrl = pageUrl,
                title = pageTitle,
                headingH1 = headingH1,
                bodyText = pageBody,
                readProgressPercent = pct,
                downloadDao = container.database.downloadDao(),
                smartFolders = container.smartFolders,
                isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                knowledgeDao = container.database.mediaKnowledgeDao(),
                overwriteDuplicate = overwriteDuplicate,
                mergeBookDecision = mergeBookDecision,
            )
            withContext(Dispatchers.Main) {
                savingWebArticle = false
                if (res.needsMergeConfirm && res.mergeCandidateBook != null) {
                    pendingMergePayload = arrayOf(pageTitle, headingH1, pageBody, pct.toString())
                    pendingMergeBook = res.mergeCandidateBook
                } else if (res.isDuplicate) {
                    duplicateWebReceipt = res
                    context.toast(res.message)
                } else {
                    duplicateWebReceipt = null
                    context.toast(res.message)
                    if (res.ok) onDismiss()
                }
            }
        }
    }

    fun triggerPanelWebSave(overwriteDuplicate: Boolean = false) {
        val pageUrl = browserState.url
        if (savingWebArticle) return
        controller.extractArticleForSave { pageTitle, headingH1, pageBody, pct ->
            scope.launch {
                val detected = com.bx.xiutanmu.core.storage.BrowserSaveBridge.detectWebSource(pageUrl)
                val hasSaf = container.smartFolders.getActiveSafTreeUri() != null
                val existingRule = container.smartFolders.getRule(detected.sourceKey)
                if (!overwriteDuplicate && hasSaf && existingRule == null) {
                    pendingWebPayload = arrayOf(pageTitle, headingH1, pageBody, pct.toString())
                    pendingWebSource = detected
                } else {
                    runPanelWebSave(pageUrl, pageTitle, headingH1, pageBody, pct, overwriteDuplicate)
                }
            }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNullOrEmpty()) return@rememberLauncherForActivityResult
        onDismiss()
        container.appScope.launch(Dispatchers.IO) {
            val imported = container.downloads.importLocalMedia(uris)
            withContext(Dispatchers.Main) {
                val msg = if (imported.isNotEmpty()) {
                    context.getString(R.string.local_panel_import_done, imported.size)
                } else {
                    context.getString(R.string.local_panel_import_none)
                }
                context.toast(msg)
            }
        }
    }

    XiuBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部极简招呼行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                com.bx.xiutanmu.ui.components.SiftkeepMascot(
                    state = if (playerState.isPlaying) {
                        com.bx.xiutanmu.ui.components.MascotState.SPEAKING
                    } else {
                        com.bx.xiutanmu.ui.components.MascotState.IDLE
                    },
                    size = 36.dp,
                    enableTouchLook = false,
                    compact = true,
                )
                Text(
                    text = stringResource(R.string.aim_local_panel_title),
                    color = p.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.aim_close), size = 32.dp, iconSize = 16.dp, onClick = onDismiss)
            }

            // 网页浏览态顶置「当前页主动卡片」：正文收存 + 媒体发现 + 纯净护航（可展开开关）+ 接 AI 后「3 句总结当前页」
            if (isBrowseTabActive && browserState.active) {
                val isNormalWeb = browserState.url.startsWith("http://", ignoreCase = true) ||
                    browserState.url.startsWith("https://", ignoreCase = true)
                val mediaFound = detectedMediaCount > 0
                val highlightBg = if (mediaFound) {
                    if (p.isDark) androidx.compose.ui.graphics.Color(0xFF17273A) else androidx.compose.ui.graphics.Color(0xFFEAF4FF)
                } else {
                    p.surface
                }
                val highlightBorder = if (mediaFound) {
                    androidx.compose.ui.graphics.Color(0xFF60B6FF).copy(alpha = if (p.isDark) 0.55f else 0.72f)
                } else {
                    p.hairline
                }
                // 有检测到音视频时优先展示媒体卡片；无音视频（文章/小说页）时直接置顶「收存本页正文」
                if (mediaFound) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(highlightBg)
                            .border(1.dp, highlightBorder, RoundedCornerShape(16.dp))
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                onDismiss()
                                onOpenProcessDetect()
                            }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.icon_video_save),
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                        Text(
                            text = stringResource(R.string.local_panel_found_media, detectedMediaCount),
                            color = p.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("›", color = p.inkSecondary, fontSize = 16.sp)
                    }
                }
                if (isNormalWeb) {
                    val articleBg = if (!mediaFound) {
                        if (p.isDark) androidx.compose.ui.graphics.Color(0xFF17273A) else androidx.compose.ui.graphics.Color(0xFFEAF4FF)
                    } else {
                        p.surface
                    }
                    val articleBorder = if (!mediaFound) {
                        androidx.compose.ui.graphics.Color(0xFF60B6FF).copy(alpha = if (p.isDark) 0.55f else 0.72f)
                    } else {
                        p.hairline
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(articleBg)
                            .border(if (!mediaFound) 1.dp else 0.5.dp, articleBorder, RoundedCornerShape(16.dp))
                            .clickable(enabled = !savingWebArticle) {
                                SiftkeepHaptics.tick(view)
                                triggerPanelWebSave()
                            }
                            .padding(horizontal = 13.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        XiuIcon(
                            R.drawable.ic_article,
                            size = 22.dp,
                            tint = p.ink,
                            contentDescription = null,
                        )
                        Text(
                            text = if (savingWebArticle) {
                                stringResource(R.string.coreui_browse_saving_short)
                            } else {
                                stringResource(R.string.coreui_browse_save_article)
                            },
                            color = p.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text("›", color = p.inkSecondary, fontSize = 16.sp)
                    }
                    if (duplicateWebReceipt != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(p.surfaceMuted)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = duplicateWebReceipt!!.message,
                                color = p.ink,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            PillButton(stringResource(R.string.coreui_browse_save_view)) {
                                duplicateWebReceipt = null
                                onDismiss()
                                onJumpLibrarySearch()
                            }
                            PillButton(stringResource(R.string.coreui_browse_save_update), filled = true) {
                                duplicateWebReceipt = null
                                triggerPanelWebSave(overwriteDuplicate = true)
                            }
                        }
                    }
                }

                // 卡片 2：纯净护航 · 本页已拦 Y 次（点击展开纯净护航 / 强力净化 / 单站放行并刷新）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 1.dp)
                        .border(0.5.dp, p.hairline, RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                showShieldExpand = !showShieldExpand
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.icon_shield),
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                        Text(
                            text = stringResource(R.string.local_panel_shield_summary, totalPageBlocked),
                            color = p.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(if (showShieldExpand) "▾" else "▸", color = p.inkSecondary, fontSize = 13.sp)
                    }
                    if (showShieldExpand) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.coreui_shield_master_switch), color = p.ink, fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                            XiuSwitch(checked = adEnabled, onCheckedChange = { v -> scope.launch { container.adBlocker.setEnabled(v) } })
                        }
                        if (adEnabled && currentHost != null) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.coreui_shield_strict_title), color = p.ink, fontSize = 12.5.sp)
                                    Text(stringResource(R.string.coreui_shield_strict_desc), color = p.inkSecondary, fontSize = 11.sp)
                                }
                                XiuSwitch(
                                    checked = strictPurify,
                                    onCheckedChange = { v ->
                                        container.adBlocker.setStrictPurify(v)
                                        controller.reload()
                                    },
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                PillButton(
                                    text = if (isCurrentAllowed) {
                                        stringResource(R.string.coreui_shield_resume_host, currentHost)
                                    } else {
                                        stringResource(R.string.coreui_shield_allow_host)
                                    },
                                ) {
                                    scope.launch {
                                        if (isCurrentAllowed) container.adBlocker.removeAllowedHost(currentHost)
                                        else container.adBlocker.addAllowedHost(currentHost)
                                        controller.reload()
                                    }
                                }
                            }
                        }
                    }
                }

                // 接 AI 后增加「3 句总结当前页」快捷入口
                if (hasAiKey) {
                    PillButton(
                        text = stringResource(R.string.local_panel_summarize_page_btn),
                        filled = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SiftkeepHaptics.tick(view)
                        onDismiss()
                        onSummarizeCurrentPage()
                    }
                }
            } else if (playerState.activeItem != null) {
                val activeMedia = playerState.activeItem!!
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 1.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(if (playerState.isPlaying) R.string.aim_now_playing else R.string.aim_paused),
                            color = p.inkSecondary,
                            fontSize = 11.sp,
                        )
                        Text(
                            text = activeMedia.fileName,
                            color = p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    PillButton(stringResource(if (playerState.isPlaying) R.string.aim_pause else R.string.aim_resume), filled = true) {
                        SiftkeepHaptics.tick(view)
                        container.player.togglePlayPause()
                    }
                    PillButton(stringResource(R.string.aim_forward_15s)) {
                        SiftkeepHaptics.tick(view)
                        container.player.seekBy(15_000L)
                    }
                }
            }

            // 6 个纯本地原地秒执行动作（2 列 × 3 行）
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickGridTile(
                        icon = R.drawable.ic_book,
                        title = stringResource(R.string.aim_tile_note),
                        subtitle = stringResource(R.string.aim_tile_note_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        showSleepPicker = false
                        showEchoPreview = false
                        showQuickNote = !showQuickNote
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_search,
                        title = stringResource(R.string.aim_tile_search),
                        subtitle = stringResource(R.string.aim_tile_search_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onJumpLibrarySearch()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickGridTile(
                        icon = R.drawable.ic_volume,
                        title = stringResource(R.string.aim_tile_sleep),
                        subtitle = if (playerState.sleepRemainingMin > 0) {
                            stringResource(R.string.aim_sleep_remaining_min, playerState.sleepRemainingMin)
                        } else {
                            stringResource(R.string.aim_tile_sleep_sub)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        showQuickNote = false
                        showEchoPreview = false
                        showSleepPicker = !showSleepPicker
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_sparkles,
                        title = stringResource(R.string.aim_tile_echo),
                        subtitle = stringResource(R.string.aim_tile_echo_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        showQuickNote = false
                        showSleepPicker = false
                        showEchoPreview = !showEchoPreview
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickGridTile(
                        icon = R.drawable.ic_file,
                        title = stringResource(R.string.local_panel_import_title),
                        subtitle = stringResource(R.string.local_panel_import_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        importPicker.launch(arrayOf("*/*"))
                    }
                    QuickGridTile(
                        icon = R.drawable.icon_theme,
                        title = stringResource(R.string.local_panel_theme_title),
                        subtitle = stringResource(if (p.isDark) R.string.local_panel_theme_to_light else R.string.local_panel_theme_to_dark),
                        fullColor = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        val nextTheme = if (p.isDark) {
                            com.bx.xiutanmu.core.settings.ThemeMode.PAPER
                        } else {
                            com.bx.xiutanmu.core.settings.ThemeMode.DARKROOM
                        }
                        container.appScope.launch { container.settings.setThemeMode(nextTheme) }
                    }
                }
            }

            // 原地极简速记框（「记一句」）
            if (showQuickNote) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.surfaceMuted)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (noteDraft.isEmpty()) {
                            Text(stringResource(R.string.aim_quick_note_placeholder), color = p.inkMuted, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = noteDraft,
                            onValueChange = { noteDraft = it },
                            textStyle = TextStyle(color = p.ink, fontSize = 13.sp, lineHeight = 19.sp),
                            cursorBrush = SolidColor(p.ink),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PillButton(stringResource(R.string.aim_save_to_library), filled = true, enabled = noteDraft.isNotBlank()) {
                            val body = noteDraft.trim()
                            if (body.isEmpty()) return@PillButton
                            noteDraft = ""
                            showQuickNote = false
                            onDismiss()
                            scope.launch(Dispatchers.IO) {
                                val defaultTitle = context.getString(R.string.aim_quick_note_default_title)
                                val noteTag = context.getString(R.string.aim_tag_note)
                                val title = body.lineSequence().firstOrNull { it.isNotBlank() }?.take(22) ?: defaultTitle
                                val saved = container.downloads.saveQuickNote(title = title, body = body, tag = noteTag)
                                runCatching { LibraryFtsIndex.upsert(container.database, saved.id, title, noteTag, body) }
                                container.dailyEcho.recordActivity(itemId = saved.id, itemType = "note", title = title, action = "note_created")
                                withContext(Dispatchers.Main) {
                                    context.toast(context.getString(R.string.aim_quick_note_saved, title))
                                }
                            }
                        }
                    }
                }
            }

            // 原地睡眠定时选择器（15 / 30 / 60 分钟 / 关闭）
            if (showSleepPicker) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(15, 30, 60).forEach { mins ->
                        PillButton(stringResource(R.string.aim_minutes_short, mins), modifier = Modifier.weight(1f)) {
                            SiftkeepHaptics.tick(view)
                            container.player.setSleepTimer(mins)
                            showSleepPicker = false
                            context.toast(context.getString(R.string.aim_sleep_set_minutes, mins))
                        }
                    }
                    PillButton(stringResource(R.string.local_panel_sleep_off), modifier = Modifier.weight(1f)) {
                        SiftkeepHaptics.tick(view)
                        container.player.setSleepTimer(0)
                        showSleepPicker = false
                        context.toast(context.getString(R.string.local_panel_sleep_off_toast))
                    }
                }
            }

            // 原地昨日回响摘要（有记录展示摘要，无记录展示「昨天很安静」）
            if (showEchoPreview) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (yesterdayEcho.isQuiet) {
                        Text(
                            text = stringResource(R.string.local_panel_echo_quiet),
                            color = p.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    } else {
                        val mins = (yesterdayEcho.totalDurationSeconds / 60L).coerceAtLeast(1L)
                        Text(
                            text = stringResource(
                                R.string.local_panel_echo_summary,
                                yesterdayEcho.totalEvents,
                                mins,
                            ),
                            color = p.ink,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                }
            }

            // 6 个按钮正下方：已接 AI 时提供「进入澄镜对话 ›」，未接 AI 时提供「想开启澄镜对话？接入 AI ›」
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 2.dp, bottom = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(if (hasAiKey) R.string.local_panel_open_chat_link else R.string.local_panel_connect_ai_link),
                    color = p.inkSecondary,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            onDismiss()
                            if (hasAiKey) onOpenCompanionChat() else onOpenAiSettings()
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }

    pendingWebSource?.let { src ->
        SmartFolderAskSourceSheet(
            source = src,
            remainingCount = 1,
            onSelect = { strategy ->
                val payload = pendingWebPayload
                pendingWebSource = null
                pendingWebPayload = null
                scope.launch {
                    container.smartFolders.saveRule(
                        source = src,
                        strategy = strategy,
                        isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                    )
                    if (payload != null && payload.size >= 4) {
                        runPanelWebSave(
                            pageUrl = browserState.url,
                            pageTitle = payload[0],
                            headingH1 = payload[1],
                            pageBody = payload[2],
                            pct = payload[3].toIntOrNull() ?: 0,
                        )
                    }
                }
            },
            onDismiss = {
                pendingWebSource = null
                pendingWebPayload = null
            },
        )
    }

    pendingMergeBook?.let { book ->
        var enableAutoAppendOnMerge by remember(book.bookKey) { mutableStateOf(false) }
        XiuBottomSheet(
            onDismiss = {
                pendingMergeBook = null
                pendingMergePayload = null
            },
            title = stringResource(R.string.coreui_browse_merge_book_title),
        ) {
            Text(
                text = stringResource(R.string.coreui_browse_merge_book_desc, book.bookTitle),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.surfaceMuted)
                    .clickable { enableAutoAppendOnMerge = !enableAutoAppendOnMerge }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (enableAutoAppendOnMerge) "☑" else "☐",
                    color = p.ink,
                    fontSize = 14.sp,
                )
                Text(
                    text = stringResource(R.string.coreui_browse_merge_auto_append_opt),
                    color = p.ink,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = stringResource(R.string.coreui_browse_merge_separate),
                    modifier = Modifier.weight(1f),
                ) {
                    val payload = pendingMergePayload
                    pendingMergeBook = null
                    pendingMergePayload = null
                    if (payload != null && payload.size >= 4) {
                        runPanelWebSave(browserState.url, payload[0], payload[1], payload[2], payload[3].toIntOrNull() ?: 0, mergeBookDecision = false)
                    }
                }
                PillButton(
                    text = stringResource(R.string.coreui_browse_merge_confirm),
                    filled = true,
                    modifier = Modifier.weight(1.2f),
                ) {
                    val payload = pendingMergePayload
                    if (enableAutoAppendOnMerge) {
                        com.bx.xiutanmu.core.storage.BrowserSaveBridge.setAutoAppendEnabled(context, book.bookKey, true)
                    }
                    pendingMergeBook = null
                    pendingMergePayload = null
                    if (payload != null && payload.size >= 4) {
                        runPanelWebSave(browserState.url, payload[0], payload[1], payload[2], payload[3].toIntOrNull() ?: 0, mergeBookDecision = true)
                    }
                }
            }
        }
    }
}

private fun dirSizeBytes(file: java.io.File): Long {
    if (!file.exists()) return 0L
    if (file.isFile) return file.length()
    return file.listFiles()?.sumOf { dirSizeBytes(it) } ?: 0L
}

@Composable
private fun QuickGridTile(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    fullColor: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val view = LocalView.current
    Row(
        modifier = modifier
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.dp)
            .border(0.5.dp, p.hairline, RoundedCornerShape(XiuRadius.Card))
            .clip(RoundedCornerShape(XiuRadius.Card))
            .clickable {
                SiftkeepHaptics.tick(view)
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .clip(CircleShape)
                .background(p.surfaceMuted)
                .padding(if (fullColor) 6.dp else 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (fullColor) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
            } else {
                XiuIcon(icon, size = 18.dp, tint = p.ink, contentDescription = null)
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.inkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
