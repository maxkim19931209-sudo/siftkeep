package com.bx.xiutanmu.ui.mine

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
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
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.download.LibraryIndexJson
import com.bx.xiutanmu.core.nas.NasPusher
import com.bx.xiutanmu.core.resolver.AuthorFeedQueue
import com.bx.xiutanmu.core.resolver.AuthorWorkItem
import com.bx.xiutanmu.core.resolver.WorkStatus
import com.bx.xiutanmu.core.settings.NasProtocol
import com.bx.xiutanmu.core.settings.SearchEngine
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.core.sniffer.FileNames
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.ui.common.CircleIconButton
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
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FEEDBACK_EMAIL: String get() = BuildConfig.FEEDBACK_EMAIL

/**
 * 「我的」Tab（0.5.1）：
 * - 去账号化纯数字统计（已存 / 收藏 / 历史）；
 * - 圆角列表直达：观看历史、我的收藏、黑白域名管理、作者主页批量拉取（Full）、书签 JSON、意见反馈、设置、关于；
 * - 设置改为全高可滑动面板（固定顶栏 + 固定底部「完成」按钮），6 组设置全部可见不截断。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MineScreen(
    container: AppContainer,
    bottomReserve: Dp,
    onJumpLibraryFavorites: () -> Unit,
    onPlayItem: (DownloadEntity) -> Unit,
    onOpenInBrowser: (String) -> Unit = {},
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    val searchEngine by container.settings.searchEngine.collectAsStateWithLifecycle(initialValue = SearchEngine.BING)
    val defaultSpeed by container.settings.defaultPlaybackSpeed.collectAsStateWithLifecycle(initialValue = 1.0f)
    val nasProtocol by container.settings.nasProtocol.collectAsStateWithLifecycle(initialValue = NasProtocol.WEBHOOK)
    val nasEndpoint by container.settings.nasEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasWifiOnly by container.settings.nasWifiOnly.collectAsStateWithLifecycle(initialValue = true)
    val libLock by container.settings.libraryBiometricLock.collectAsStateWithLifecycle(initialValue = false)
    val desktopUa by container.settings.desktopUa.collectAsStateWithLifecycle(initialValue = false)
    val silentNotice by container.settings.silentInterceptNotice.collectAsStateWithLifecycle(initialValue = true)
    val wifiOnlyDl by container.settings.wifiOnlyDownload.collectAsStateWithLifecycle(initialValue = false)
    val dlThreads by container.settings.downloadThreads.collectAsStateWithLifecycle(initialValue = 3)
    val dedupPrompt by container.settings.dedupDownloadPrompt.collectAsStateWithLifecycle(initialValue = true)
    val autoExtract by container.settings.autoExtractAudio.collectAsStateWithLifecycle(initialValue = false)
    val namingRule by container.settings.namingRule.collectAsStateWithLifecycle(initialValue = "{title}")
    val clipAutoPreview by container.clipboardSettings.autoPreview.collectAsStateWithLifecycle(initialValue = false)

    val allowedHosts by container.adBlocker.allowedHosts.collectAsStateWithLifecycle()
    val userBlockHosts by container.adBlocker.userBlockHosts.collectAsStateWithLifecycle()
    val nasPending by container.nasPusher.pendingQueue.collectAsStateWithLifecycle()

    val saved = remember(records) { records.filter { it.status == DownloadStatus.DONE } }
    val favorites = remember(saved) { saved.filter { it.isFavorite } }
    val history = remember(saved) { saved.filter { it.lastPlayedAt > 0L }.sortedByDescending { it.lastPlayedAt } }

    var showHistory by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showBookmarkSheet by remember { mutableStateOf(false) }
    var showDomainManager by remember { mutableStateOf(false) }
    var showAuthorBatch by remember { mutableStateOf(false) }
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
                container.bookmarks.importJson(text, overwrite = false)
            }.fold({ "已合并导入 $it 个书签（已自动本地备份）" }, { "导入失败：${it.message}" })
            context.toastOnMain(msg)
        }
    }
    val exportLibraryIndex = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val json = LibraryIndexJson.encode(saved)
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                    ?: error("无法写入文件")
            }.fold({ "库元数据索引已导出（${saved.size} 条）" }, { "导出失败：${it.message}" })
            context.toastOnMain(msg)
        }
    }
    val importLibraryIndex = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("无法读取文件")
                LibraryIndexJson.decode(text).size
            }.fold({ "已校验库元数据索引（共 $it 条，不含视频本体）" }, { "导入失败：${it.message}" })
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

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 22.dp, bottom = bottomReserve + 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Text("我的", color = p.ink, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
            }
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
                    if (BuildConfig.IS_FULL) {
                        HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                        MineRow("作者主页批量拉取", "Full") { showAuthorBatch = true }
                    }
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

        // 全高可滑动设置面板（彻底避免小屏 Dialog 截断）
        if (showSettings) {
            var nasExpanded by remember { mutableStateOf(false) }
            var nasInput by remember(nasEndpoint) { mutableStateOf(nasEndpoint) }
            var nasSecret by remember { mutableStateOf("") }
            var namingInput by remember(namingRule) { mutableStateOf(namingRule) }

            BackHandler { showSettings = false }

            Column(
                Modifier
                    .fillMaxSize()
                    .background(p.background)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircleIconButton(R.drawable.ic_back, "返回") {
                        container.appScope.launch { container.settings.setNamingRule(namingInput) }
                        showSettings = false
                    }
                    Spacer(Modifier.width(8.dp))
                    Text("设置", color = p.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    PillButton("完成", filled = true) {
                        container.appScope.launch { container.settings.setNamingRule(namingInput) }
                        showSettings = false
                    }
                }

                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // 1. 外观与浏览
                    SettingsCard("1. 外观与浏览") {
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
                        Spacer(Modifier.height(6.dp))
                        // 4 个搜索引擎压回单行紧凑排列，绝不掉第二行
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SearchEngine.entries.forEach { se ->
                                CompactOptionPill(
                                    text = se.label,
                                    selected = se == searchEngine,
                                    modifier = Modifier.weight(if (se == SearchEngine.DUCKDUCKGO) 1.35f else 1f),
                                ) {
                                    container.appScope.launch { container.settings.setSearchEngine(se) }
                                }
                            }
                        }
                        SettingSwitch("默认桌面版 UA", "新页面优先请求桌面版排版", desktopUa) { v ->
                            container.appScope.launch { container.settings.setDesktopUa(v) }
                        }
                        SettingSwitch("自动预览剪贴板链接", "默认关闭，仅本地读取不上传", clipAutoPreview) { v ->
                            container.appScope.launch { container.clipboardSettings.setAutoPreview(v) }
                        }
                    }

                    // 2. 隐私与拦截
                    SettingsCard("2. 隐私与拦截") {
                        SettingSwitch("拦截提示静音", "外跳/弹窗仅闪烁盾牌角标", silentNotice) { v ->
                            container.appScope.launch { container.settings.setSilentInterceptNotice(v) }
                        }
                        Text("内置离线规则默认生效，以下为可选高级项：", color = p.inkSecondary, fontSize = 11.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton("黑白域名管理") { showDomainManager = true }
                            PillButton("导入补充规则（可选）") {
                                importRules.launch(arrayOf("text/plain", "application/octet-stream"))
                            }
                        }
                        if (BuildConfig.ALLOW_RULE_UPDATE) {
                            var updatingRules by remember { mutableStateOf(false) }
                            PillButton(if (updatingRules) "更新中…" else "检查规则更新（可选）", enabled = !updatingRules) {
                                updatingRules = true
                                container.appScope.launch {
                                    val res = container.adBlocker.checkAndUpdateOnlineRules(container.http)
                                    updatingRules = false
                                    val msg = res.fold(
                                        { (count, _) -> "规则已更新，当前生效 $count 条" },
                                        { "更新失败（已保留现有快照）：${it.message}" },
                                    )
                                    context.toastOnMain(msg)
                                }
                            }
                        }
                    }

                    // 3. 下载与嗅探
                    SettingsCard("3. 下载与嗅探") {
                        SettingSwitch("仅 Wi-Fi 下载", "移动网络下暂停自动拉流", wifiOnlyDl) { v ->
                            container.appScope.launch { container.settings.setWifiOnlyDownload(v) }
                        }
                        SettingSwitch("自动防重复提示", "默认开启，避免重复下载", dedupPrompt) { v ->
                            container.appScope.launch { container.settings.setDedupDownloadPrompt(v) }
                        }
                        SettingSwitch("下载后自动抽纯音频 (.m4a)", "原生无损封装，存至 Music/Xiutanmu", autoExtract) { v ->
                            container.appScope.launch { container.settings.setAutoExtractAudio(v) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("并发线程：", color = p.inkSecondary, fontSize = 12.sp)
                            listOf(1, 3, 5).forEach { n ->
                                PillButton("$n", filled = dlThreads == n) {
                                    container.appScope.launch { container.settings.setDownloadThreads(n) }
                                }
                            }
                        }
                        Text("存储目录：Movies / Music / Pictures / Download 下的 Xiutanmu（自动按清洗后标题命名，重名补序号）", color = p.inkSecondary, fontSize = 11.sp)
                    }

                    // 4. 库与播放
                    SettingsCard("4. 库与播放") {
                        SettingSwitch("生物识别 / 锁屏保护「库」", "默认关闭，进入「库」需系统验证", libLock) { v ->
                            container.appScope.launch { container.settings.setLibraryBiometricLock(v) }
                        }
                        // 5 个倍速单行等宽排列，不让 2.0x 掉第二行
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { sp ->
                                CompactOptionPill(
                                    text = "${sp}x",
                                    selected = defaultSpeed == sp,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    container.appScope.launch { container.settings.setDefaultPlaybackSpeed(sp) }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PillButton("导出库索引 JSON") {
                                val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                exportLibraryIndex.launch("xiutanmu-library-$date.json")
                            }
                            PillButton("导入库索引 JSON") {
                                importLibraryIndex.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            }
                        }
                        Text("原生播放器支持记住进度、PiP 小窗、熄屏纯音频续播与睡眠定时。", color = p.inkSecondary, fontSize = 11.sp)
                    }

                    // 5. NAS 与远程推送（默认折叠）
                    SettingsCard("5. NAS 与远程推送") {
                        Row(
                            Modifier.fillMaxWidth().clickable { nasExpanded = !nasExpanded }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(if (nasEndpoint.isBlank()) "未配置（默认折叠）" else nasEndpoint, color = p.inkSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (nasExpanded) "收起" else "展开", color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        }
                        if (nasExpanded) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                NasProtocol.entries.forEach { proto ->
                                    PillButton(proto.label, filled = proto == nasProtocol) {
                                        container.appScope.launch { container.settings.setNasProtocol(proto) }
                                    }
                                }
                            }
                            XiuTextField(nasInput, { nasInput = it }, "端点（私网可 HTTP，公网强制 HTTPS）")
                            XiuTextField(nasSecret, { nasSecret = it }, "Token / 凭证（Keystore 加密）")
                            SettingSwitch("仅 Wi-Fi 推送", "非 Wi-Fi 时自动进入离线重试队列", nasWifiOnly) { v ->
                                container.appScope.launch { container.settings.setNasWifiOnly(v) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton("保存 NAS 配置", filled = true) {
                                    val err = NasPusher.validateEndpointPolicy(nasInput)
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
                                if (nasPending.isNotEmpty()) {
                                    PillButton("重试离线队列 (${nasPending.size})") {
                                        container.appScope.launch {
                                            val ok = container.nasPusher.retryOfflineQueue(nasProtocol, nasEndpoint, nasWifiOnly)
                                            context.toastOnMain("已重推成功 $ok 条")
                                        }
                                    }
                                }
                            }
                            Text("支持 Webhook / Aria2 RPC / WebDAV；仅私网允许 HTTP，公网强制 HTTPS。", color = p.inkSecondary, fontSize = 11.sp)
                        }
                    }

                    // 底部留足底栏避让高度，避免被悬浮导航栏遮挡或露黑角
                    Spacer(Modifier.height(bottomReserve + 24.dp))
                }
            }
        }
    }

    // 黑白域名管理弹窗
    if (showDomainManager) {
        var hostInput by remember { mutableStateOf("") }
        XiuDialog(onDismiss = { showDomainManager = false }, title = "黑白域名管理") {
            XiuTextField(hostInput, { hostInput = it }, "输入域名（如 example.com）")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("加入白名单", filled = true) {
                    container.appScope.launch { container.adBlocker.addAllowedHost(hostInput) }
                    hostInput = ""
                }
                PillButton("加入黑名单") {
                    container.appScope.launch { container.adBlocker.addUserBlockHost(hostInput) }
                    hostInput = ""
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                Text("白名单放行 (${allowedHosts.size})", color = p.inkSecondary, fontSize = 12.sp)
                allowedHosts.sorted().forEach { h ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(h, color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("移除", color = p.inkSecondary, fontSize = 12.sp, modifier = Modifier.clickable {
                            container.appScope.launch { container.adBlocker.removeAllowedHost(h) }
                        }.padding(6.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("黑名单强拦 (${userBlockHosts.size})", color = p.inkSecondary, fontSize = 12.sp)
                userBlockHosts.sorted().forEach { h ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(h, color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text("移除", color = p.inkSecondary, fontSize = 12.sp, modifier = Modifier.clickable {
                            container.appScope.launch { container.adBlocker.removeUserBlockHost(h) }
                        }.padding(6.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton("关闭", filled = true) { showDomainManager = false }
            }
        }
    }

    // Full 专属：作者主页批量拉取弹窗（短链 302 预解析 + 通道 A yt-dlp + 通道 B 兜底提示）
    if (showAuthorBatch) {
        val queue = remember { AuthorFeedQueue(container.appScope) }
        val works by queue.items.collectAsStateWithLifecycle()
        val running by queue.running.collectAsStateWithLifecycle()
        var authorUrl by remember { mutableStateOf("") }
        var resolvedUrl by remember { mutableStateOf("") }
        var nextPageStart by remember { mutableStateOf(1) }
        var fetching by remember { mutableStateOf(false) }
        var statusHint by remember { mutableStateOf("") }

        fun fetchBatch(loadMore: Boolean) {
            val cleaned = com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.cleanSharedUrl(authorUrl)
            if (cleaned == null) {
                context.toast("未识别到有效链接，请粘贴主页/播放列表/短链")
                return
            }
            authorUrl = cleaned
            fetching = true
            statusHint = "正在预解析短链并拉取元数据…"
            container.appScope.launch(Dispatchers.IO) {
                val resolved = if (loadMore && resolvedUrl.isNotBlank()) {
                    com.bx.xiutanmu.core.resolver.ResolvedLink(resolvedUrl, 200)
                } else {
                    com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.resolveShortUrlWithInfo(container.http, cleaned)
                }
                resolvedUrl = resolved.finalUrl
                val start = if (loadMore) nextPageStart else 1
                val end = start + 24
                val res = com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.fetchViaChannelA(context, resolved.finalUrl, start, end)
                val list = res.getOrDefault(emptyList())
                if (list.isNotEmpty()) {
                    if (loadMore) queue.appendItems(list) else queue.setItems(list)
                    nextPageStart = end + 1
                    statusHint = "通道 A（yt-dlp）已拉取 ${queue.items.value.size} 条公开作品"
                } else {
                    val codeStr = resolved.httpCode?.let { "HTTP $it" } ?: (resolved.error ?: "网络异常")
                    val errDetail = res.exceptionOrNull()?.message?.take(220) ?: "无可用条目"
                    statusHint = "跳转后：${resolved.finalUrl.take(72)}（$codeStr）\n原因：$errDetail\n可点「在浏览中打开」登录后用通道 B 提取"
                }
                fetching = false
            }
        }

        XiuDialog(onDismiss = { showAuthorBatch = false }, title = "作者主页批量拉取") {
            XiuTextField(authorUrl, { authorUrl = it }, "粘贴主页 / 播放列表 / 短链")
            if (statusHint.isNotEmpty()) {
                Text(statusHint, color = p.inkSecondary, fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(6.dp))
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PillButton(if (fetching) "拉取中…" else "拉取第一页", filled = true, enabled = !fetching) { fetchBatch(false) }
                PillButton("在浏览中打开", filled = true) {
                    val target = com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.cleanSharedUrl(authorUrl)
                        ?: resolvedUrl.takeIf { it.startsWith("http") }
                    if (target == null) {
                        context.toast("请先粘贴有效链接")
                    } else {
                        showAuthorBatch = false
                        onOpenInBrowser(target)
                    }
                }
                if (works.isNotEmpty() && !fetching) {
                    PillButton("加载更多") { fetchBatch(true) }
                    PillButton("全选") { queue.selectAll(true) }
                    PillButton("反选") { queue.invertSelection() }
                    PillButton("仅未下载") {
                        queue.selectOnlyNotDownloaded(records.map { it.url }.toSet())
                    }
                }
                if (running) {
                    PillButton("取消队列") { queue.cancelAll() }
                } else if (works.any { it.selected }) {
                    PillButton("限速入队", filled = true) {
                        queue.startSelected { item ->
                            container.downloads.enqueue(
                                DownloadRequest(
                                    url = item.url,
                                    fileName = FileNames.sanitize("${item.title}.mp4"),
                                    mimeType = "video/mp4",
                                    kind = MediaKind.VIDEO,
                                    referer = resolvedUrl.ifBlank { authorUrl },
                                    headers = container.webHeaders.forUrl(item.url, resolvedUrl.ifBlank { authorUrl }),
                                ),
                            )
                        }
                        context.toast("已按限速间隔逐条加入下载队列")
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                works.forEach { w ->
                    val prefix = if (w.selected) "[✓] " else "[ ] "
                    val dur = w.durationSec?.let { " · ${it / 60}:${"%02d".format(it % 60)}" }.orEmpty()
                    val statusTag = when (w.status) {
                        WorkStatus.IDLE -> ""
                        WorkStatus.QUEUED -> " · 排队"
                        WorkStatus.RUNNING -> " · 入队中"
                        WorkStatus.DONE -> " · 已入队"
                        WorkStatus.FAILED -> " · 失败(点重试)"
                    }
                    Text(
                        "$prefix${w.title}$dur$statusTag",
                        color = p.ink,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (w.status == WorkStatus.FAILED) {
                                queue.retryOne(w.id) { item ->
                                    container.downloads.enqueue(
                                        DownloadRequest(item.url, FileNames.sanitize("${item.title}.mp4"), "video/mp4", MediaKind.VIDEO, resolvedUrl, headers = container.webHeaders.forUrl(item.url, resolvedUrl)),
                                    )
                                }
                            } else {
                                queue.toggleSelect(w.id)
                            }
                        }.padding(vertical = 6.dp),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton("关闭") { showAuthorBatch = false }
            }
        }
    }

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

    if (showBookmarkSheet) {
        XiuDialog(onDismiss = { showBookmarkSheet = false }, title = "书签数据") {
            SheetAction("导出书签 JSON") {
                showBookmarkSheet = false
                val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportBookmarks.launch("xiutanmu-bookmarks-$date.json")
            }
            SheetAction("导入书签 JSON") {
                showBookmarkSheet = false
                importBookmarks.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            Text("导入前自动备份，默认合并去重", color = p.inkSecondary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
            SheetAction("取消", secondary = true) { showBookmarkSheet = false }
        }
    }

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

    if (showAbout) {
        XiuDialog(onDismiss = { showAbout = false }, title = "关于 Siftkeep") {
            val licenseLine = if (BuildConfig.IS_FULL) "GPL-3.0 开源（内置 yt-dlp / ffmpeg）· 独立实现" else "Apache-2.0 开源 · 独立实现"
            Text(
                "Siftkeep ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）\n" +
                    "$licenseLine\n" +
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
private fun CompactOptionPill(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    Box(
        modifier = modifier
            .height(32.dp)
            .clip(CircleShape)
            .background(if (selected) p.ink else p.background)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) p.onInk else p.ink,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable () -> Unit) {
    val p = Xiu.palette
    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(20.dp), elevation = 3.dp)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = p.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val p = Xiu.palette
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.ink, fontSize = 13.sp)
            Text(subtitle, color = p.inkSecondary, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
