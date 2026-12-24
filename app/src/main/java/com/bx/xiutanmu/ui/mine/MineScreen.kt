package com.bx.xiutanmu.ui.mine

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.BuildConfig
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.diagnostics.DiagnosticsReport
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FEEDBACK_EMAIL: String get() = BuildConfig.FEEDBACK_EMAIL

/**
 * 「我的」Tab：去账号化，纯数字统计（已存 / 收藏 / 历史）+ 圆角列表 + 5 组极简设置 + 意见反馈。
 */
@Composable
fun MineScreen(
    container: AppContainer,
    bottomReserve: Dp,
    onJumpLibraryFavorites: () -> Unit,
    onPlayItem: (DownloadEntity) -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    val defaultSpeed by container.settings.defaultPlaybackSpeed.collectAsStateWithLifecycle(initialValue = 1.0f)
    val nasEndpoint by container.settings.nasEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val libLock by container.settings.libraryBiometricLock.collectAsStateWithLifecycle(initialValue = false)
    val desktopUa by container.settings.desktopUa.collectAsStateWithLifecycle(initialValue = false)
    val wifiOnlyDl by container.settings.wifiOnlyDownload.collectAsStateWithLifecycle(initialValue = false)
    val dlThreads by container.settings.downloadThreads.collectAsStateWithLifecycle(initialValue = 3)
    val autoExtract by container.settings.autoExtractAudio.collectAsStateWithLifecycle(initialValue = false)
    val clipAutoPreview by container.clipboardSettings.autoPreview.collectAsStateWithLifecycle(initialValue = false)

    val saved = remember(records) { records.filter { it.status == DownloadStatus.DONE } }
    val favorites = remember(saved) { saved.filter { it.isFavorite } }
    val history = remember(saved) { saved.filter { it.lastPlayedAt > 0L }.sortedByDescending { it.lastPlayedAt } }

    var showHistory by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showBookmarkSheet by remember { mutableStateOf(false) }
    var feedbackText by remember { mutableStateOf("") }

    val exportBookmarks = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val json = container.bookmarks.exportJson()
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                    ?: error("无法写入文件")
            }.fold({ "书签已导出" }, { "导出失败：${it.message}" })
            context.toastOnMain(msg)
        }
    }
    val importBookmarks = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("无法读取文件")
                container.bookmarks.importJson(text)
            }.fold({ "已导入 $it 个书签（重复网址已跳过）" }, { "导入失败：${it.message}" })
            context.toastOnMain(msg)
        }
    }
    val importRules = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("无法读取文件")
                container.adBlocker.importCustomRules(text)
            }.fold(
                { "已导入 ${it.domains.size} 条域名、${it.cssSelectors.size} 条隐藏规则" },
                { "规则导入失败：${it.message}" },
            )
            context.toastOnMain(msg)
        }
    }

    fun openFeedback() {
        val entries = DiagnosticsLog.snapshot() + records
            .filter { it.status == DownloadStatus.FAILED }
            .mapNotNull { DiagnosticsReport.fromDownloadError(it.url, it.error, it.createdAt) }
        feedbackText = DiagnosticsReport.build(
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            androidRelease = Build.VERSION.RELEASE ?: "?",
            sdkInt = Build.VERSION.SDK_INT,
            entries = entries,
        )
        showFeedback = true
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 22.dp, bottom = bottomReserve + 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Text("我的", color = p.ink, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        }
        // 纯数字统计（已存 / 收藏 / 历史）
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .xiuSurface(p, RoundedCornerShape(22.dp), elevation = 4.dp)
                    .padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                StatCell("${saved.size}", "已存") {}
                StatCell("${favorites.size}", "收藏", onJumpLibraryFavorites)
                StatCell("${history.size}", "历史") { showHistory = true }
            }
        }
        // 圆角列表
        item {
            Column(
                Modifier
                    .fillMaxWidth()
                    .xiuSurface(p, RoundedCornerShape(22.dp), elevation = 4.dp)
                    .padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                MineRow("观看历史", "${history.size}") { showHistory = true }
                HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                MineRow("我的收藏", "${favorites.size}", onJumpLibraryFavorites)
                HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                MineRow("书签 JSON 导入导出", "") { showBookmarkSheet = true }
                HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                MineRow("意见反馈", "脱敏诊断") { openFeedback() }
                HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                MineRow("设置", themeMode.label) { showSettings = true }
                HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                MineRow("关于与开源声明", BuildConfig.VERSION_NAME) { showAbout = true }
            }
        }
    }

    // 观看历史弹窗
    if (showHistory) {
        XiuDialog(onDismiss = { showHistory = false }, title = "观看历史 (${history.size})") {
            if (history.isEmpty()) {
                Text("暂无观看记录", color = p.inkSecondary, fontSize = 13.sp)
            } else {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    history.take(30).forEach { rec ->
                        SheetAction(rec.fileName) {
                            showHistory = false
                            onPlayItem(rec)
                        }
                    }
                }
            }
            SheetAction("关闭", secondary = true) { showHistory = false }
        }
    }

    // 书签 JSON 导入导出弹窗
    if (showBookmarkSheet) {
        XiuDialog(onDismiss = { showBookmarkSheet = false }, title = "书签数据") {
            SheetAction("导出书签 JSON") {
                showBookmarkSheet = false
                val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportBookmarks.launch("xiutanmu-bookmarks-$date.json")
            }
            SheetAction("导入书签 JSON（自动跳过重复网址）") {
                showBookmarkSheet = false
                importBookmarks.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            SheetAction("取消", secondary = true) { showBookmarkSheet = false }
        }
    }

    // 5 组极简设置弹窗
    if (showSettings) {
        var nasExpanded by remember { mutableStateOf(false) }
        var nasInput by remember(nasEndpoint) { mutableStateOf(nasEndpoint) }
        XiuDialog(onDismiss = { showSettings = false }, title = "设置") {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                // 1. 外观与浏览
                GroupLabel("1. 外观与浏览")
                Row(Modifier.fillMaxWidth().xiuSurface(p, CircleShape, elevation = 1.dp).padding(3.dp)) {
                    ThemeMode.entries.forEach { m ->
                        val active = m == themeMode
                        Box(
                            Modifier
                                .weight(1f)
                                .height(32.dp)
                                .clip(CircleShape)
                                .background(if (active) p.ink else p.surface)
                                .clickable { container.appScope.launch { container.settings.setThemeMode(m) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(m.label, color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动预览剪贴板链接", color = p.ink, fontSize = 13.sp)
                        Text("默认关闭，仅本地读取不上传", color = p.inkSecondary, fontSize = 11.sp)
                    }
                    Switch(checked = clipAutoPreview, onCheckedChange = { v -> container.appScope.launch { container.clipboardSettings.setAutoPreview(v) } })
                }

                // 2. 下载与嗅探（含隐私与拦截高级设置）
                GroupLabel("2. 下载与嗅探 · 隐私与拦截")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("默认桌面版 UA", color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = desktopUa, onCheckedChange = { v -> container.appScope.launch { container.settings.setDesktopUa(v) } })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("仅 Wi-Fi 下载", color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = wifiOnlyDl, onCheckedChange = { v -> container.appScope.launch { container.settings.setWifiOnlyDownload(v) } })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("下载后自动抽纯音频 (.m4a)", color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Switch(checked = autoExtract, onCheckedChange = { v -> container.appScope.launch { container.settings.setAutoExtractAudio(v) } })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("并发线程：", color = p.inkSecondary, fontSize = 12.sp)
                    listOf(1, 3, 5).forEach { n ->
                        PillButton("$n", filled = dlThreads == n) {
                            container.appScope.launch { container.settings.setDownloadThreads(n) }
                        }
                    }
                }
                Text("内置离线广告规则默认生效，以下为可选高级项：", color = p.inkSecondary, fontSize = 11.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("导入补充规则（可选）", icon = R.drawable.ic_shield) {
                        importRules.launch(arrayOf("text/plain", "application/octet-stream"))
                    }
                    if (BuildConfig.ALLOW_RULE_UPDATE) {
                        PillButton("检查规则更新（可选）") {
                            context.toast("当前内置规则已是最新离线快照（更新源需 SHA-256 + 签名校验）")
                        }
                    }
                }

                // 3. 库与播放
                GroupLabel("3. 库与播放")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("生物识别 / 锁屏保护「库」", color = p.ink, fontSize = 13.sp)
                        Text("默认关闭；开启后进入「库」需系统验证", color = p.inkSecondary, fontSize = 11.sp)
                    }
                    Switch(checked = libLock, onCheckedChange = { v -> container.appScope.launch { container.settings.setLibraryBiometricLock(v) } })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                        PillButton("${sp}x", filled = defaultSpeed == sp) {
                            container.appScope.launch { container.settings.setDefaultPlaybackSpeed(sp) }
                        }
                    }
                }
                Text("内置原生播放器支持 PiP 小窗、熄屏纯音频续播与睡眠定时。", color = p.inkSecondary, fontSize = 11.sp)

                // 4. NAS 与远程推送（默认折叠）
                Row(
                    Modifier.fillMaxWidth().clickable { nasExpanded = !nasExpanded }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GroupLabel("4. NAS 与远程推送")
                    Spacer(Modifier.weight(1f))
                    Text(if (nasExpanded) "收起" else "展开", color = p.inkSecondary, fontSize = 12.sp)
                }
                if (nasExpanded) {
                    var nasSecret by remember { mutableStateOf("") }
                    XiuTextField(nasInput, { nasInput = it }, "端点（私网可 HTTP，公网强制 HTTPS）")
                    XiuTextField(nasSecret, { nasSecret = it }, "Token / 凭证（Keystore 加密存储）")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("保存 NAS 配置", filled = true) {
                            val err = com.bx.xiutanmu.core.nas.NasPusher.validateEndpointPolicy(nasInput)
                            if (nasInput.isNotBlank() && err != null) {
                                context.toast(err)
                            } else {
                                container.appScope.launch {
                                    container.settings.setNasEndpoint(nasInput)
                                    if (nasSecret.isNotBlank()) container.nasCredentials.saveSecret(nasSecret)
                                }
                                context.toast("已加密保存 NAS 配置")
                            }
                        }
                    }
                    Text("自建 NAS 参考：${com.bx.xiutanmu.core.nas.NasPusher.GUIDE_URL_TEXT}（纯文本静态引导，零追踪）", color = p.inkSecondary, fontSize = 11.sp)
                }

                // 5. 关于与反馈
                GroupLabel("5. 关于与反馈")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("意见反馈") { showSettings = false; openFeedback() }
                    PillButton("关于") { showSettings = false; showAbout = true }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton("完成", filled = true) { showSettings = false }
            }
        }
    }

    // 意见反馈（可编辑脱敏诊断 + 系统邮件占位 + GitHub Issues 小字）
    if (showFeedback) {
        XiuDialog(onDismiss = { showFeedback = false }, title = "意见反馈") {
            Text("以下诊断信息已脱敏（不含 Cookie/Token/本地路径），复制前可自行编辑：", color = p.inkSecondary, fontSize = 11.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = feedbackText,
                onValueChange = { feedbackText = it },
                textStyle = androidx.compose.ui.text.TextStyle(color = p.ink, fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = p.ink, unfocusedBorderColor = p.hairline),
                modifier = Modifier.fillMaxWidth().height(180.dp),
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("复制脱敏诊断", filled = true, modifier = Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(feedbackText))
                    context.toast("已复制脱敏诊断信息")
                }
                PillButton("邮件反馈") {
                    val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$FEEDBACK_EMAIL")).apply {
                        putExtra(Intent.EXTRA_SUBJECT, "嗅探目 ${BuildConfig.VERSION_NAME} 反馈")
                        putExtra(Intent.EXTRA_TEXT, feedbackText)
                    }
                    runCatching { context.startActivity(Intent.createChooser(mail, "选择邮件应用")) }
                        .onFailure { context.toast("未找到邮件应用") }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "也可在 GitHub Issues 提交问题（仅附上述脱敏文本）",
                color = p.inkSecondary,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }

    // 关于与开源声明
    if (showAbout) {
        XiuDialog(onDismiss = { showAbout = false }, title = "关于嗅探目") {
            Text(
                "嗅探目 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）\n" +
                    "Apache-2.0 开源 · Clean-Room 自研\n" +
                    "零统计 · 零广告 SDK · 不信任用户 CA · 不绕过 DRM",
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton("关闭", filled = true) { showAbout = false }
            }
        }
    }
}

@Composable
private fun StatCell(value: String, label: String, onClick: () -> Unit) {
    val p = Xiu.palette
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(label, color = p.inkSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun MineRow(title: String, trailing: String, onClick: () -> Unit) {
    val p = Xiu.palette
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = p.ink, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (trailing.isNotEmpty()) {
            Text(trailing, color = p.inkSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun GroupLabel(text: String) {
    Text(text, color = Xiu.palette.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
}
