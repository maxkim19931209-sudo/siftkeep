package com.bx.xiutanmu.ui.browse

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.asImageBitmap
import com.bx.xiutanmu.core.bookmarks.FaviconCache
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.download.DownloadAutoClassifier
import com.bx.xiutanmu.core.download.DownloadCategory
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.resolver.LinkResolver
import com.bx.xiutanmu.core.resources.NavError
import com.bx.xiutanmu.core.resources.RecentVisit
import com.bx.xiutanmu.core.resources.ResourceArchive
import com.bx.xiutanmu.core.resources.ResourceCategories
import com.bx.xiutanmu.core.resources.ResourceSite
import com.bx.xiutanmu.core.resources.SiteUrlPolicy
import com.bx.xiutanmu.core.settings.SearchEngine
import com.bx.xiutanmu.core.sniffer.FileNames
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuSwitch
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** 导航页支持的无追踪搜索引擎顺序 */
private val NAV_ENGINES = listOf(
    SearchEngine.DUCKDUCKGO,
    SearchEngine.BING,
    SearchEngine.GOOGLE,
    SearchEngine.BILIBILI,
)

private const val FILTER_ALL = "__all__"

/** 站点新增/编辑弹窗状态 */
private data class SiteEditorTarget(
    val existing: ResourceSite? = null,
    val prefillUrl: String = "",
)

/**
 * 「浏览」Tab 极简资源导航页（BrowseStartPage）：
 * - 极简顶栏：左侧轻量品牌标识（无痕态显无痕标题），右侧仅「无痕眼睛」与「⋮ 菜单」；
 * - 单行万能搜索胶囊：左侧引擎切换下拉（DuckDuckGo / Bing / Google / Bilibili）+ 中间输入 + 右侧粘贴直链图标与前往箭头；
 * - 1 行紧凑分类筛选胶囊（全部 / 影视 / 电子书 / 图片 / 音频 / 软件 + 自建分类）+ 4 列经典图标宫格（52dp 圆角语义图标 + 1 行短名）+ 末尾虚线「+ 添加」格子；
 * - 轻量「最近访问」一行（最多 6 条，无痕会话强制隐藏且不记录）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BrowseStartPage(
    container: AppContainer,
    controller: BrowserController,
    bottomReserve: Dp,
    onOpenUrl: (String) -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
    val browserState by controller.state.collectAsStateWithLifecycle()
    val navState by container.resourceNav.state.collectAsStateWithLifecycle()
    val searchEngine by container.settings.searchEngine.collectAsStateWithLifecycle(initialValue = SearchEngine.DUCKDUCKGO)

    var input by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(FILTER_ALL) }
    var showEngineMenu by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<SiteEditorTarget?>(null) }
    var menuSite by remember { mutableStateOf<ResourceSite?>(null) }
    var showManageSheet by remember { mutableStateOf(false) }
    var showPasteDialog by remember { mutableStateOf(false) }
    var pendingImportJson by remember { mutableStateOf<String?>(null) }

    val exportSitesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val json = container.resourceNav.exportJson()
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    ?: error("openOutputStream null")
            }.isSuccess
            context.toastOnMain(
                context.getString(if (ok) R.string.nav_export_ok else R.string.nav_export_failed),
            )
        }
    }

    val importSitesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                context.toastOnMain(context.getString(R.string.nav_import_invalid))
            } else {
                pendingImportJson = text
            }
        }
    }

    fun submitSearch() {
        val target = LinkResolver.resolveInput(input, searchEngine.template)
        if (target != null) {
            input = ""
            onOpenUrl(target)
        }
    }

    fun enqueueDirectLinkDownload(rawUrl: String) {
        val normalized = SiteUrlPolicy.normalize(rawUrl)
        if (normalized == null) {
            context.toast(context.getString(R.string.nav_err_invalid_url))
            return
        }
        val pathName = FileNames.fromUrl(normalized, fallbackExt = null, prefix = "siftkeep")
        val cat = DownloadAutoClassifier.classify(pathName, null, null)
        val mime = DownloadAutoClassifier.canonicalMime(pathName, null)
        val kind = when (cat) {
            DownloadCategory.VIDEO -> MediaKind.VIDEO
            DownloadCategory.AUDIO -> MediaKind.AUDIO
            DownloadCategory.IMAGE -> MediaKind.IMAGE
            else -> MediaKind.FILE
        }
        container.downloads.enqueue(
            DownloadRequest(
                url = normalized,
                fileName = pathName,
                mimeType = mime,
                kind = kind,
                referer = normalized,
                headers = container.webHeaders.forUrl(normalized, normalized),
            ),
        )
        context.toast(context.getString(R.string.nav_paste_dl_queued, pathName))
    }

    val groups = remember(navState.sites) { navState.groups() }
    val customCats = remember(navState.sites) { navState.customCategories() }
    val validFilter = remember(selectedFilter, customCats) {
        if (selectedFilter == FILTER_ALL ||
            ResourceCategories.isPreset(selectedFilter) ||
            customCats.any { it.first == selectedFilter }
        ) {
            selectedFilter
        } else {
            FILTER_ALL
        }
    }
    val visibleSites = remember(groups, validFilter) {
        if (validFilter == FILTER_ALL) {
            groups.flatMap { it.sites }
        } else {
            groups.firstOrNull { it.id == validFilter }?.sites.orEmpty()
        }
    }
    val showRecentsRow = !browserState.incognito && navState.showRecents && navState.recents.isNotEmpty()

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(14.dp))

        // 1. 极简顶栏：左侧轻量品牌标识，右侧仅「无痕眼睛」与「⋮ 菜单」
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (browserState.incognito) {
                Text(
                    text = stringResource(R.string.browse_incognito_title),
                    color = p.ink,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.mascot_chat_hero_seamless),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "Siftkeep",
                        color = p.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.3).sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            CircleIconButton(
                icon = if (browserState.incognito) R.drawable.ic_eye_off else R.drawable.ic_eye,
                contentDescription = stringResource(R.string.coreui_browse_incognito_toggle),
                filledBackground = browserState.incognito,
                size = 36.dp,
                iconSize = 18.dp,
            ) {
                val turningOn = !browserState.incognito
                controller.setIncognitoSession(turningOn)
                context.toast(
                    context.getString(
                        if (turningOn) R.string.coreui_browse_incognito_on_toast else R.string.coreui_browse_incognito_cleared_toast,
                    ),
                )
            }
            CircleIconButton(
                icon = R.drawable.ic_more_vert,
                contentDescription = stringResource(R.string.nav_manage_cd),
                size = 36.dp,
                iconSize = 18.dp,
            ) {
                showManageSheet = true
            }
        }

        Spacer(Modifier.height(22.dp))

        // 2. 万能单行搜索胶囊（左：引擎切换下拉 · 中：输入网址/关键词 · 右：粘贴直链 + 前往箭头）
        Box(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .xiuSurface(p, RoundedCornerShape(27.dp), elevation = 4.dp)
                    .padding(start = 8.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左侧当前搜索引擎小图标按钮（点击弹出下拉菜单切换）
                Box {
                    Row(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(p.surfaceMuted)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                showEngineMenu = true
                            }
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = engineShortCode(searchEngine),
                            color = p.ink,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.width(2.dp))
                        XiuIcon(R.drawable.ic_chevron_down, size = 12.dp, tint = p.inkSecondary)
                    }
                    DropdownMenu(
                        expanded = showEngineMenu,
                        onDismissRequest = { showEngineMenu = false },
                        containerColor = p.surface,
                    ) {
                        NAV_ENGINES.forEach { engine ->
                            val selected = engine == searchEngine
                            DropdownMenuItem(
                                text = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = engine.label,
                                            color = p.ink,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        )
                                        if (selected) {
                                            Spacer(Modifier.width(8.dp))
                                            Text("•", color = p.ink, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                },
                                onClick = {
                                    showEngineMenu = false
                                    SiftkeepHaptics.tick(view)
                                    container.appScope.launch { container.settings.setSearchEngine(engine) }
                                },
                            )
                        }
                    }
                }

                Spacer(Modifier.width(10.dp))

                // 中间输入区
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    textStyle = TextStyle(color = p.ink, fontSize = 14.5.sp),
                    cursorBrush = SolidColor(p.ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submitSearch() }),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (input.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.browse_address_placeholder),
                                    color = p.inkSecondary.copy(alpha = 0.65f),
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            inner()
                        }
                    },
                )

                // 右侧：清空 / 粘贴链接按钮 + 前往箭头
                if (input.isNotEmpty()) {
                    CircleIconButton(
                        icon = R.drawable.ic_close,
                        contentDescription = stringResource(R.string.coreui_cd_clear),
                        size = 34.dp,
                        iconSize = 14.dp,
                    ) {
                        input = ""
                    }
                } else {
                    CircleIconButton(
                        icon = R.drawable.ic_copy,
                        contentDescription = stringResource(R.string.nav_paste_card_title),
                        size = 36.dp,
                        iconSize = 16.dp,
                    ) {
                        SiftkeepHaptics.tick(view)
                        showPasteDialog = true
                    }
                }
                Spacer(Modifier.width(2.dp))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(if (input.isNotBlank()) p.ink else p.surfaceMuted)
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            if (input.isNotBlank()) {
                                submitSearch()
                            } else {
                                showPasteDialog = true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    XiuIcon(
                        res = R.drawable.ic_arrow_right,
                        size = 16.dp,
                        tint = if (input.isNotBlank()) p.onInk else p.inkSecondary,
                        contentDescription = stringResource(R.string.nav_paste_open_web),
                    )
                }
            }
        }

        // 无痕会话轻量提示条
        if (browserState.incognito) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 1.dp)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.nav_incognito_notice),
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f),
                )
                PillButton(stringResource(R.string.coreui_browse_incognito_exit), textOnly = true) {
                    controller.setIncognitoSession(false)
                    context.toast(context.getString(R.string.coreui_browse_incognito_cleared_toast))
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // 3. 单行紧凑横滑分类筛选胶囊：全部 / 影视 / 电子书 / 图片 / 音频 / 软件 (+ 用户自建分类)
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavFilterChip(
                label = stringResource(R.string.nav_filter_all),
                active = validFilter == FILTER_ALL,
            ) {
                SiftkeepHaptics.tick(view)
                selectedFilter = FILTER_ALL
            }
            ResourceCategories.PRESET_ORDER.forEach { catId ->
                NavFilterChip(
                    label = categoryShortFilterTitle(catId, null),
                    active = validFilter == catId,
                ) {
                    SiftkeepHaptics.tick(view)
                    selectedFilter = catId
                }
            }
            customCats.forEach { (cid, label) ->
                NavFilterChip(
                    label = label,
                    active = validFilter == cid,
                ) {
                    SiftkeepHaptics.tick(view)
                    selectedFilter = cid
                }
            }
        }

        // 轻量「最近访问」一行（最多 6 条，无痕会话强制隐藏）
        if (showRecentsRow) {
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.nav_recents_title),
                    color = p.inkSecondary.copy(alpha = 0.72f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = stringResource(R.string.nav_recents_clear),
                    color = p.inkSecondary.copy(alpha = 0.72f),
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { container.appScope.launch { container.resourceNav.clearRecents() } }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                navState.recents.forEach { visit ->
                    RecentVisitChip(visit = visit) {
                        SiftkeepHaptics.tick(view)
                        onOpenUrl(visit.url)
                    }
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // 4. 经典 4 列紧凑图标宫格（52dp 圆角语义图标 + 下方 1 行居中短名 + 末尾固定虚线「+ 添加」格子）
        val gridSlots: List<ResourceSite?> = visibleSites + listOf(null)
        val rows = gridSlots.chunked(4)
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            rows.forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    rowItems.forEach { siteOrAdd ->
                        if (siteOrAdd != null) {
                            CompactSiteTile(
                                site = siteOrAdd,
                                shortName = compactSiteTitle(siteOrAdd),
                                favicons = container.favicons,
                                incognito = browserState.incognito,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    SiftkeepHaptics.tick(view)
                                    onOpenUrl(siteOrAdd.url)
                                },
                                onLongClick = {
                                    SiftkeepHaptics.confirm(view)
                                    menuSite = siteOrAdd
                                },
                            )
                        } else {
                            AddSiteDashedTile(
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    SiftkeepHaptics.tick(view)
                                    editorTarget = SiteEditorTarget()
                                },
                            )
                        }
                    }
                    repeat(4 - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }

        // 若全部被清空，提供轻量一键恢复默认入口
        if (navState.sites.isEmpty()) {
            Spacer(Modifier.height(22.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                PillButton(stringResource(R.string.nav_restore_defaults), outlined = true) {
                    container.appScope.launch {
                        container.resourceNav.restoreDefaults()
                        context.toastOnMain(context.getString(R.string.nav_restored_toast))
                    }
                }
            }
        }

        // 底部安全留白（足额 96dp + 底部悬浮胶囊导航栏高度）
        Spacer(Modifier.height(bottomReserve + 96.dp))
    }

    // 「粘贴链接打开/下载」弹窗
    if (showPasteDialog) {
        PasteLinkDialog(
            initialUrl = LinkResolver.detectLink(clipboard.getText()?.text).orEmpty(),
            onDismiss = { showPasteDialog = false },
            onOpenWeb = { url ->
                showPasteDialog = false
                val normalized = SiteUrlPolicy.normalize(url)
                if (normalized == null) {
                    context.toast(context.getString(R.string.nav_err_invalid_url))
                } else {
                    onOpenUrl(normalized)
                }
            },
            onDirectDownload = { url ->
                showPasteDialog = false
                enqueueDirectLinkDownload(url)
            },
        )
    }

    // 新增 / 编辑站点弹窗
    editorTarget?.let { target ->
        SiteEditDialog(
            target = target,
            customCategories = customCats,
            onDismiss = { editorTarget = null },
            onSave = { name, url, catId, customLabel ->
                container.appScope.launch {
                    val op = if (target.existing == null) {
                        container.resourceNav.addSite(name, url, catId, customLabel)
                    } else {
                        container.resourceNav.editSite(target.existing.id, name, url, catId, customLabel)
                    }
                    if (op.ok) {
                        editorTarget = null
                        context.toastOnMain(
                            context.getString(if (target.existing == null) R.string.nav_site_added else R.string.nav_site_saved),
                        )
                    } else {
                        val errRes = when (op.error) {
                            NavError.DUPLICATE_URL -> R.string.nav_err_duplicate_url
                            NavError.INVALID_CATEGORY -> R.string.nav_err_invalid_category
                            else -> R.string.nav_err_invalid_url
                        }
                        context.toastOnMain(context.getString(errRes))
                    }
                }
            },
        )
    }

    // 长按站点操作菜单（预设与自建平权，副标题归类路径在此展示）
    menuSite?.let { site ->
        val archivePath = ResourceArchive.folderFor(site.archiveKey, isEnglish)
        XiuBottomSheet(
            onDismiss = { menuSite = null },
            title = compactSiteTitle(site),
        ) {
            Text(
                text = if (archivePath != null) "${site.url}\n$archivePath" else site.url,
                color = p.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            SheetAction(stringResource(if (site.pinned) R.string.coreui_bookmark_unpin else R.string.coreui_bookmark_pin)) {
                menuSite = null
                container.appScope.launch { container.resourceNav.togglePin(site.id) }
            }
            SheetAction(stringResource(R.string.nav_move_up)) {
                menuSite = null
                container.appScope.launch { container.resourceNav.move(site.id, -1) }
            }
            SheetAction(stringResource(R.string.nav_move_down)) {
                menuSite = null
                container.appScope.launch { container.resourceNav.move(site.id, 1) }
            }
            SheetAction(stringResource(R.string.coreui_bookmark_edit_action)) {
                menuSite = null
                editorTarget = SiteEditorTarget(existing = site)
            }
            SheetAction(stringResource(R.string.coreui_action_delete)) {
                menuSite = null
                container.appScope.launch {
                    container.resourceNav.deleteSite(site.id)
                    context.toastOnMain(context.getString(R.string.nav_site_deleted))
                }
            }
            SheetAction(stringResource(R.string.coreui_action_cancel), secondary = true) { menuSite = null }
        }
    }

    // 导航页管理菜单（新增站点 / 最近访问开关 / 导入导出 / 恢复默认 / 一键清空预设）
    if (showManageSheet) {
        XiuBottomSheet(
            onDismiss = { showManageSheet = false },
            title = stringResource(R.string.nav_manage_title),
        ) {
            SheetAction(stringResource(R.string.nav_add_site_title)) {
                showManageSheet = false
                editorTarget = SiteEditorTarget()
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.nav_recents_toggle_title), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(stringResource(R.string.nav_recents_toggle_sub), color = p.inkSecondary, fontSize = 11.5.sp)
                }
                XiuSwitch(
                    checked = navState.showRecents,
                    onCheckedChange = { checked ->
                        container.appScope.launch { container.resourceNav.setShowRecents(checked) }
                    },
                )
            }
            Spacer(Modifier.height(4.dp))
            SheetAction(stringResource(R.string.nav_export_json)) {
                showManageSheet = false
                exportSitesLauncher.launch("siftkeep_sites.json")
            }
            SheetAction(stringResource(R.string.nav_import_json)) {
                showManageSheet = false
                importSitesLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
            SheetAction(stringResource(R.string.nav_restore_defaults)) {
                showManageSheet = false
                container.appScope.launch {
                    container.resourceNav.restoreDefaults()
                    context.toastOnMain(context.getString(R.string.nav_restored_toast))
                }
            }
            SheetAction(stringResource(R.string.nav_clear_presets)) {
                showManageSheet = false
                container.appScope.launch {
                    container.resourceNav.clearPresets()
                    context.toastOnMain(context.getString(R.string.nav_cleared_presets_toast))
                }
            }
            SheetAction(stringResource(R.string.coreui_action_cancel), secondary = true) { showManageSheet = false }
        }
    }

    // 导入 JSON 模式确认（合并去重 / 覆盖替换）
    pendingImportJson?.let { rawJson ->
        XiuDialog(
            onDismiss = { pendingImportJson = null },
            title = stringResource(R.string.nav_import_confirm_title),
        ) {
            Text(
                stringResource(R.string.nav_import_confirm_desc),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.nav_import_replace), textOnly = true) {
                    pendingImportJson = null
                    container.appScope.launch {
                        val op = container.resourceNav.importJson(rawJson, replace = true)
                        context.toastOnMain(
                            if (op.ok) context.getString(R.string.nav_import_ok, op.added) else context.getString(R.string.nav_import_invalid),
                        )
                    }
                }
                PillButton(stringResource(R.string.nav_import_merge), filled = true) {
                    pendingImportJson = null
                    container.appScope.launch {
                        val op = container.resourceNav.importJson(rawJson, replace = false)
                        context.toastOnMain(
                            if (op.ok) context.getString(R.string.nav_import_ok, op.added) else context.getString(R.string.nav_import_invalid),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NavFilterChip(label: String, active: Boolean, onClick: () -> Unit) {
    val p = Xiu.palette
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (active) p.ink else p.surfaceMuted)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (active) p.onInk else p.inkSecondary,
            fontSize = 12.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun RecentVisitChip(visit: RecentVisit, onClick: () -> Unit) {
    val p = Xiu.palette
    val label = visit.title.ifBlank { SiteUrlPolicy.hostOf(visit.url) }.take(14)
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(p.surface)
            .border(1.dp, p.glassBorder, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = p.ink,
            fontSize = 11.5.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 4 列紧凑宫格单项：统一纯白 / 深钛灰实底圆角卡片 + 官方高清原彩图标 + 下方居中 1 行短名 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactSiteTile(
    site: ResourceSite,
    shortName: String,
    favicons: FaviconCache,
    incognito: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val p = Xiu.palette
    val tileBg = if (p.isDark) Color(0xFF23252A) else Color(0xFFFFFFFF)
    val tileBorder = if (p.isDark) Color(0x1FFFFFFF) else Color(0x14000000)
    val presetIconRes = presetOfficialIconRes(site.presetKey)
    val isGithub = site.presetKey == "github_releases"
    val archiveBadgeColor = when (site.presetKey) {
        "archive_movies" -> Color(0xFF2563EB) // 影片小圆标
        "archive_audio" -> Color(0xFFE11D48)  // 音频小圆标
        else -> null
    }

    // 用户自建站点：仅在非无痕模式从同源拉取并缓存；无痕模式下严禁网络请求或读写缓存
    var customFavicon by remember(site.url, incognito, presetIconRes) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(site.url, incognito, presetIconRes) {
        if (presetIconRes == null && !incognito) {
            customFavicon = favicons.load(site.url, incognito = false)
        } else {
            customFavicon = null
        }
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val tileShape = RoundedCornerShape(16.dp)
        Box(
            modifier = Modifier
                .size(54.dp)
                .then(
                    if (!p.isDark) {
                        Modifier.shadow(
                            elevation = 2.dp,
                            shape = tileShape,
                            clip = false,
                            ambientColor = Color(0x1A000000),
                            spotColor = Color(0x14000000),
                        )
                    } else {
                        Modifier
                    },
                )
                .clip(tileShape)
                .background(tileBg)
                .border(0.8.dp, tileBorder, tileShape),
            contentAlignment = Alignment.Center,
        ) {
            when {
                isGithub -> {
                    // GitHub 官方 Octocat：素白模式纯黑，曜黑模式反白适配
                    XiuIcon(
                        res = R.drawable.ic_brand_github,
                        size = 30.dp,
                        tint = if (p.isDark) Color(0xFFF4F5F7) else Color(0xFF181717),
                    )
                }
                presetIconRes != null -> {
                    Image(
                        painter = painterResource(presetIconRes),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                }
                customFavicon != null -> {
                    Image(
                        bitmap = customFavicon!!.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp)),
                    )
                }
                else -> {
                    SiteFallbackGlobeGlyph(tint = p.inkSecondary)
                }
            }

            // Archive.org 影 / 音共用官方神庙图标，仅用右下角精致小圆标区分
            if (archiveBadgeColor != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(5.dp)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(archiveBadgeColor)
                        .border(1.4.dp, tileBg, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(7.dp)) {
                        if (site.presetKey == "archive_movies") {
                            val tri = Path().apply {
                                moveTo(size.width * 0.28f, size.height * 0.16f)
                                lineTo(size.width * 0.84f, size.height * 0.5f)
                                lineTo(size.width * 0.28f, size.height * 0.84f)
                                close()
                            }
                            drawPath(tri, Color.White)
                        } else {
                            drawCircle(Color.White, radius = size.width * 0.26f, center = Offset(size.width * 0.5f, size.height * 0.5f))
                        }
                    }
                }
            }

            if (site.pinned) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(p.ink.copy(alpha = 0.65f)),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = shortName,
            color = p.ink,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}

/** 11 个内置预设的官方原版高清本地资源（零网络请求秒开） */
private fun presetOfficialIconRes(presetKey: String?): Int? = when (presetKey) {
    "archive_movies", "archive_audio" -> R.drawable.icon_site_archive
    "blender_movies" -> R.drawable.icon_site_blender
    "commons_video" -> R.drawable.icon_site_wikimedia
    "standard_ebooks" -> R.drawable.icon_site_standard_ebooks
    "gutenberg" -> R.drawable.icon_site_gutenberg
    "pexels" -> R.drawable.icon_site_pexels
    "openverse" -> R.drawable.icon_site_openverse
    "fma" -> R.drawable.icon_site_fma
    "fdroid" -> R.drawable.icon_site_fdroid
    "github_releases" -> R.drawable.icon_site_github
    else -> null
}

/** 用户自建站点在无痕模式或无 favicon 时的克制地球兜底图标 */
@Composable
private fun SiteFallbackGlobeGlyph(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.75.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(tint, radius = w * 0.36f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
        drawOval(tint, Offset(w * 0.32f, h * 0.14f), Size(w * 0.36f, h * 0.72f), style = stroke)
        drawLine(tint, Offset(w * 0.15f, h * 0.5f), Offset(w * 0.85f, h * 0.5f), sw, StrokeCap.Round)
    }
}

/** 网格末尾克制的虚线框「+ 添加」格子 */
@Composable
private fun AddSiteDashedTile(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val dashColor = p.inkSecondary.copy(alpha = 0.45f)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(54.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = Stroke(
                    width = 1.4.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
                )
                drawRoundRect(
                    color = dashColor,
                    cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                    style = stroke,
                )
            }
            XiuIcon(R.drawable.ic_add, size = 20.dp, tint = p.inkSecondary)
        }
        Spacer(Modifier.height(7.dp))
        Text(
            text = stringResource(R.string.nav_add_short),
            color = p.inkSecondary,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun PasteLinkDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onOpenWeb: (String) -> Unit,
    onDirectDownload: (String) -> Unit,
) {
    val p = Xiu.palette
    var url by remember { mutableStateOf(initialUrl) }
    XiuDialog(onDismiss = onDismiss, title = stringResource(R.string.nav_paste_dialog_title)) {
        Text(
            text = stringResource(R.string.nav_paste_dialog_desc),
            color = p.inkSecondary,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
        )
        Spacer(Modifier.height(12.dp))
        XiuTextField(
            value = url,
            onValueChange = { url = it },
            label = stringResource(R.string.coreui_bookmark_field_url),
            keyboardType = KeyboardType.Uri,
        )
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            PillButton(stringResource(R.string.nav_paste_open_web), outlined = true) {
                onOpenWeb(LinkResolver.detectLink(url) ?: url)
            }
            PillButton(stringResource(R.string.nav_paste_direct_dl), filled = true) {
                onDirectDownload(LinkResolver.detectLink(url) ?: url)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SiteEditDialog(
    target: SiteEditorTarget,
    customCategories: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, categoryId: String, customLabel: String?) -> Unit,
) {
    val p = Xiu.palette
    val existing = target.existing
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var url by remember { mutableStateOf(existing?.url ?: target.prefillUrl) }
    var selectedCat by remember { mutableStateOf(existing?.categoryId ?: ResourceCategories.VIDEO) }
    var creatingCustom by remember { mutableStateOf(false) }
    var customCatInput by remember { mutableStateOf(existing?.categoryLabel.orEmpty()) }

    XiuDialog(
        onDismiss = onDismiss,
        title = stringResource(if (existing == null) R.string.nav_add_site_title else R.string.nav_edit_site_title),
    ) {
        XiuTextField(name, { name = it }, stringResource(R.string.coreui_bookmark_field_name))
        Spacer(Modifier.height(10.dp))
        XiuTextField(url, { url = it }, stringResource(R.string.coreui_bookmark_field_url), KeyboardType.Uri)
        Spacer(Modifier.height(14.dp))
        Text(
            text = stringResource(R.string.nav_category_label),
            color = p.inkSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ResourceCategories.PRESET_ORDER.forEach { catId ->
                val active = !creatingCustom && selectedCat == catId
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (active) p.ink else p.surfaceMuted)
                        .clickable {
                            creatingCustom = false
                            selectedCat = catId
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = categoryShortFilterTitle(catId, null),
                        color = if (active) p.onInk else p.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            customCategories.forEach { (cid, label) ->
                val active = !creatingCustom && selectedCat == cid
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (active) p.ink else p.surfaceMuted)
                        .clickable {
                            creatingCustom = false
                            selectedCat = cid
                            customCatInput = label
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = label,
                        color = if (active) p.onInk else p.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (creatingCustom) p.ink else p.surfaceMuted)
                    .clickable { creatingCustom = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = stringResource(R.string.nav_category_new),
                    color = if (creatingCustom) p.onInk else p.inkSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (creatingCustom) {
            Spacer(Modifier.height(10.dp))
            XiuTextField(
                value = customCatInput,
                onValueChange = { customCatInput = it },
                label = stringResource(R.string.nav_category_custom_hint),
            )
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            PillButton(stringResource(R.string.coreui_action_cancel), textOnly = true, onClick = onDismiss)
            PillButton(stringResource(R.string.coreui_action_save), filled = true) {
                val catId = if (creatingCustom) ResourceCategories.CUSTOM_PREFIX else selectedCat
                val customLabel = if (creatingCustom) customCatInput else customCategories.firstOrNull { it.first == selectedCat }?.second
                onSave(name, LinkResolver.detectLink(url) ?: url, catId, customLabel)
            }
        }
    }
}

private fun engineShortCode(engine: SearchEngine): String = when (engine) {
    SearchEngine.DUCKDUCKGO -> "DDG"
    SearchEngine.BING -> "Bing"
    SearchEngine.GOOGLE -> "G"
    SearchEngine.BILIBILI -> "Bili"
    SearchEngine.BAIDU -> "BD"
}

@Composable
private fun categoryShortFilterTitle(categoryId: String, customLabel: String?): String = when (categoryId) {
    ResourceCategories.VIDEO -> stringResource(R.string.nav_cat_video)
    ResourceCategories.EBOOK -> stringResource(R.string.nav_cat_ebook)
    ResourceCategories.IMAGE -> stringResource(R.string.nav_cat_image_short)
    ResourceCategories.AUDIO -> stringResource(R.string.nav_cat_audio_short)
    ResourceCategories.SOFTWARE -> stringResource(R.string.nav_cat_software)
    else -> customLabel?.takeIf { it.isNotBlank() } ?: categoryId.removePrefix(ResourceCategories.CUSTOM_PREFIX)
}

/** 4 列紧凑网格清晰短名（最多 8-10 字符，零 `...` 截断） */
@Composable
private fun compactSiteTitle(site: ResourceSite): String = when (site.presetKey) {
    "archive_movies" -> stringResource(R.string.nav_short_archive_movies)
    "blender_movies" -> "Blender"
    "commons_video" -> "Wikimedia"
    "standard_ebooks" -> "Standard"
    "gutenberg" -> "Gutenberg"
    "pexels" -> "Pexels"
    "openverse" -> "Openverse"
    "fma" -> "FMA"
    "archive_audio" -> stringResource(R.string.nav_short_archive_audio)
    "fdroid" -> "F-Droid"
    "github_releases" -> "GitHub"
    else -> site.name.trim().take(9)
}
