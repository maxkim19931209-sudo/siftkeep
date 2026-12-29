package com.bx.xiutanmu.ui.mine

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.BuildConfig
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.diagnostics.DiagnosticsReport
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.download.LibraryIndexJson
import com.bx.xiutanmu.ui.library.stripMediaExtension
import com.bx.xiutanmu.core.nas.NasPusher
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.core.resolver.AuthorWorkItem
import com.bx.xiutanmu.core.resolver.ResolvedLink
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.settings.AppLanguage
import com.bx.xiutanmu.core.settings.NasProtocol
import com.bx.xiutanmu.core.settings.SearchEngine
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import com.bx.xiutanmu.ui.common.BatchWorksDialog
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuSecretField
import com.bx.xiutanmu.ui.common.XiuSwitch
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FEEDBACK_EMAIL: String get() = BuildConfig.FEEDBACK_EMAIL

/**
 * 「我的」Tab（0.5.1）：
 * - 去账号化纯数字统计（已存 / 收藏 / 历史）；
 * - 圆角列表直达：观看历史、我的收藏、黑白域名管理、作者主页批量查看作品、书签导入导出、意见反馈、设置、关于；
 * - 设置改为全高可滑动面板（固定顶栏 + 固定底部「完成」按钮），6 组设置全部可见不截断。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MineScreen(
    container: AppContainer,
    controller: BrowserController,
    bottomReserve: Dp,
    taskBadge: Int = 0,
    onOpenTasks: () -> Unit = {},
    onJumpLibraryFavorites: () -> Unit,
    onPlayItem: (DownloadEntity) -> Unit,
    onOpenInBrowser: (String) -> Unit = {},
    onSwitchToBrowse: () -> Unit = {},
    onSecondaryPageChanged: (Boolean) -> Unit = {},
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current

    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
    val searchEngine by container.settings.searchEngine.collectAsStateWithLifecycle(initialValue = SearchEngine.BING)
    val defaultSpeed by container.settings.defaultPlaybackSpeed.collectAsStateWithLifecycle(initialValue = 1.0f)
    val nasProtocol by container.settings.nasProtocol.collectAsStateWithLifecycle(initialValue = NasProtocol.WEBHOOK)
    val nasWebhookEndpoint by container.settings.nasWebhookEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasAria2Endpoint by container.settings.nasAria2Endpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasWebDavEndpoint by container.settings.nasWebDavEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasWebDavUsername by container.settings.nasWebDavUsername.collectAsStateWithLifecycle(initialValue = "")
    val nasEndpoint by container.settings.nasEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasWifiOnly by container.settings.nasWifiOnly.collectAsStateWithLifecycle(initialValue = false)
    val libLock by container.settings.libraryBiometricLock.collectAsStateWithLifecycle(initialValue = false)
    val desktopUa by container.settings.desktopUa.collectAsStateWithLifecycle(initialValue = false)
    val silentNotice by container.settings.silentInterceptNotice.collectAsStateWithLifecycle(initialValue = true)
    val wifiOnlyDl by container.settings.wifiOnlyDownload.collectAsStateWithLifecycle(initialValue = false)
    val dlThreads by container.settings.downloadThreads.collectAsStateWithLifecycle(initialValue = 3)
    val dedupPrompt by container.settings.dedupDownloadPrompt.collectAsStateWithLifecycle(initialValue = true)
    val autoExtract by container.settings.autoExtractAudio.collectAsStateWithLifecycle(initialValue = false)
    val namingRule by container.settings.namingRule.collectAsStateWithLifecycle(initialValue = "{title}")
    val customStorageLabel by container.settings.customStorageLabel.collectAsStateWithLifecycle(initialValue = "")
    val smartFolderRules by container.smartFolders.rules.collectAsStateWithLifecycle(initialValue = emptyList())
    var showSmartFolderRulesSheet by remember { mutableStateOf(false) }
    var showReadingRulesSheet by remember { mutableStateOf(false) }
    var readingAutoRules by remember { mutableStateOf(com.bx.xiutanmu.core.storage.ReadingRulesStore.loadAutoAppendRules(context)) }
    var showAddGeneralRuleDialog by remember { mutableStateOf(false) }
    var editingRuleSource by remember { mutableStateOf<com.bx.xiutanmu.core.database.FolderRuleEntity?>(null) }
    val aiEnabled by container.settings.aiEnabled.collectAsStateWithLifecycle(initialValue = false)
    val aiAutoOrganize by container.settings.aiAutoOrganize.collectAsStateWithLifecycle(initialValue = false)
    val aiSuggestionsEnabled by container.settings.aiSuggestionsEnabled.collectAsStateWithLifecycle(initialValue = true)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsStateWithLifecycle(initialValue = "https://api.openai.com/v1")
    val aiModel by container.settings.aiModel.collectAsStateWithLifecycle(initialValue = "gpt-4o-mini")
    val asrBaseUrl by container.settings.asrBaseUrl.collectAsStateWithLifecycle(initialValue = "https://api.siliconflow.cn/v1")
    val asrModel by container.settings.asrModel.collectAsStateWithLifecycle(initialValue = "FunAudioLLM/SenseVoiceSmall")
    val vlmReuseLlm by container.settings.vlmReuseLlm.collectAsStateWithLifecycle(initialValue = true)
    val vlmBaseUrl by container.settings.vlmBaseUrl.collectAsStateWithLifecycle(initialValue = "https://open.bigmodel.cn/api/paas/v4")
    val vlmModel by container.settings.vlmModel.collectAsStateWithLifecycle(initialValue = "glm-4v-flash")
    val hapticsEnabled by container.settings.hapticsEnabled.collectAsStateWithLifecycle(initialValue = true)
    val firstLaunchAt by container.settings.firstLaunchAt.collectAsStateWithLifecycle(initialValue = 0L)
    val totalMutedCount by container.settings.totalMutedCount.collectAsStateWithLifecycle(initialValue = 0L)
    val lastWebDavSyncSummary by container.settings.lastWebDavSyncSummary.collectAsStateWithLifecycle(initialValue = "")
    val usedPluginBytes by container.plugins.usedPluginBytes.collectAsStateWithLifecycle()
    val orphanPluginBytes by container.plugins.orphanCacheBytes.collectAsStateWithLifecycle()
    val clipAutoPreview by container.clipboardSettings.autoPreview.collectAsStateWithLifecycle(initialValue = false)

    val allowedHosts by container.adBlocker.allowedHosts.collectAsStateWithLifecycle()
    val userBlockHosts by container.adBlocker.userBlockHosts.collectAsStateWithLifecycle()
    val nasPending by container.nasPusher.pendingQueue.collectAsStateWithLifecycle()

    val saved = remember(records) { records.filter { it.status == DownloadStatus.DONE } }
    val history = remember(saved) { saved.filter { it.lastPlayedAt > 0L }.sortedByDescending { it.lastPlayedAt } }
    val packageFirstInstallMs = remember(context) {
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime
        }.getOrDefault(0L)
    }
    LaunchedEffect(packageFirstInstallMs) {
        if (packageFirstInstallMs > 0L) {
            container.settings.ensureFirstLaunchRecorded(packageFirstInstallMs)
        }
        container.plugins.loadCatalog()
    }
    val guardDays = remember(firstLaunchAt, packageFirstInstallMs) {
        com.bx.xiutanmu.core.echo.DailyEchoRepository.computeCompanionDays(
            firstLaunchMs = firstLaunchAt,
            packageFirstInstallMs = packageFirstInstallMs,
        )
    }
    val yesterdayEcho by remember {
        container.dailyEcho.observeStats(com.bx.xiutanmu.core.echo.EchoRange.YESTERDAY)
    }.collectAsStateWithLifecycle(
        initialValue = com.bx.xiutanmu.core.echo.EchoStats(
            range = com.bx.xiutanmu.core.echo.EchoRange.YESTERDAY,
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

    var showDailyEcho by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showAiAssistant by remember { mutableStateOf(false) }
    var showAiMemory by remember { mutableStateOf(false) }
    var showVault by remember { mutableStateOf(false) }
    var showPluginCenter by remember { mutableStateOf(false) }
    var showClearUsageConfirm by remember { mutableStateOf(false) }
    val aiMemoryList by container.aiMemories.memories.collectAsStateWithLifecycle(initialValue = emptyList())
    val aiUsageLogs by container.aiUsage.logs.collectAsStateWithLifecycle(initialValue = emptyList())
    val aiUsageSummary = remember(aiUsageLogs) { com.bx.xiutanmu.core.ai.AiUsageTracker.aggregate(aiUsageLogs) }
    var showFeedback by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showChangelog by remember { mutableStateOf(false) }
    var showUserGuide by remember { mutableStateOf(false) }
    var showStorageAudit by remember { mutableStateOf(false) }
    var showThemeSheet by remember { mutableStateOf(false) }
    var showBookmarkSheet by remember { mutableStateOf(false) }
    var showBackupSheet by remember { mutableStateOf(false) }
    var pendingRestoreBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingRestoreSummary by remember { mutableStateOf<com.bx.xiutanmu.core.backup.BackupInspectSummary?>(null) }
    var pendingSkVaultSummary by remember { mutableStateOf<com.bx.xiutanmu.core.backup.SkVaultInspectSummary?>(null) }
    var showDomainManager by remember { mutableStateOf(false) }
    var showAuthorBatch by remember { mutableStateOf(false) }
    var feedbackText by remember { mutableStateOf("") }
    var checkingLibrary by remember { mutableStateOf(false) }
    var brokenLibraryIds by remember { mutableStateOf<List<Long>>(emptyList()) }

    // 任意二级页/抽屉打开时自动隐藏悬浮底栏，避免遮挡设置底部与 AI 输入框
    val anySecondary = showDailyEcho || showSettings || showAiAssistant || showAiMemory || showVault || showPluginCenter || showDomainManager || showChangelog || showUserGuide || showStorageAudit ||
        showAbout || showFeedback || showAuthorBatch || showHistory || showBookmarkSheet || showThemeSheet
    LaunchedEffect(anySecondary) { onSecondaryPageChanged(anySecondary) }
    LaunchedEffect(showVault) { container.inVaultSession.value = showVault }
    DisposableEffect(Unit) {
        onDispose {
            container.inVaultSession.value = false
            onSecondaryPageChanged(false)
        }
    }

    // 跨页联动：自动打开 AI 指令页或设置页
    val pendingAiPrompt by container.pendingAiPrompt.collectAsStateWithLifecycle()
    val pendingOpenSettings by container.pendingOpenSettings.collectAsStateWithLifecycle()
    val pendingOpenPlugins by container.pendingOpenPlugins.collectAsStateWithLifecycle()
    val pendingOpenEcho by container.pendingOpenEcho.collectAsStateWithLifecycle()
    LaunchedEffect(pendingAiPrompt) {
        if (!pendingAiPrompt.isNullOrBlank()) showAiAssistant = true
    }
    LaunchedEffect(pendingOpenSettings) {
        if (pendingOpenSettings) {
            showSettings = true
            container.pendingOpenSettings.value = false
        }
    }
    LaunchedEffect(pendingOpenPlugins) {
        if (pendingOpenPlugins) {
            showPluginCenter = true
            container.pendingOpenPlugins.value = false
        }
    }
    LaunchedEffect(pendingOpenEcho) {
        if (pendingOpenEcho) {
            showDailyEcho = true
            container.pendingOpenEcho.value = false
        }
    }

    val pickStorageDir = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(uri, flags)
            val docId = DocumentsContract.getTreeDocumentId(uri)
            val label = docId.substringAfterLast(':', docId).substringAfterLast('/', docId).ifBlank { context.getString(R.string.fin_mine_custom_dir) }
            container.appScope.launch { container.settings.setCustomStorage(uri.toString(), label) }
            context.toast(context.getString(R.string.fin_mine_storage_set, label))
        }.onFailure {
            context.toast(context.getString(R.string.fin_mine_storage_failed, it.message.orEmpty()))
        }
    }

    val exportBookmarks = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val json = container.bookmarks.exportJson()
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                    ?: error(context.getString(R.string.fin_mine_cannot_write))
            }.fold({ context.getString(R.string.fin_mine_bookmarks_exported) }, { context.getString(R.string.fin_mine_export_failed, it.message.orEmpty()) })
            context.toastOnMain(msg)
        }
    }
    val importBookmarks = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error(context.getString(R.string.fin_mine_cannot_read))
                container.bookmarks.importJson(text, overwrite = false)
            }.fold({ context.getString(R.string.fin_mine_bookmarks_imported, it) }, { context.getString(R.string.fin_mine_import_failed, it.message.orEmpty()) })
            context.toastOnMain(msg)
        }
    }
    val exportLocalBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val bytes = com.bx.xiutanmu.core.backup.SkVaultBackupManager.exportSkVault(context, container)
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
                    ?: error(context.getString(R.string.fin_mine_cannot_write_backup))
                container.settings.recordLocalBackup()
            }.fold({ context.getString(R.string.v11_skvault_exported) }, { context.getString(R.string.fin_mine_export_failed, it.message.orEmpty()) })
            context.toastOnMain(msg)
        }
    }
    val pickLocalBackupRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val bytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            if (bytes == null) {
                context.toastOnMain(context.getString(R.string.fin_mine_cannot_read_backup))
                return@launch
            }
            val skInspect = com.bx.xiutanmu.core.backup.SkVaultBackupManager.inspectSkVault(bytes)
            if (skInspect.isSuccess) {
                pendingRestoreBytes = bytes
                pendingSkVaultSummary = skInspect.getOrThrow()
            } else {
                // 向下兼容旧版 .zip 备份包
                com.bx.xiutanmu.core.backup.LocalBackupEngine.inspectBackupZip(bytes).fold(
                    onSuccess = { summary ->
                        pendingRestoreBytes = bytes
                        pendingRestoreSummary = summary
                    },
                    onFailure = { _ ->
                        val reason = skInspect.exceptionOrNull()?.message.orEmpty()
                        context.toastOnMain(context.getString(R.string.fin_mine_backup_verify_failed, reason))
                    },
                )
            }
        }
    }
    val exportRuleTemplate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val rules = container.database.folderRuleDao().getAll().map { r ->
                    com.bx.xiutanmu.core.storage.DeclarativeRuleTemplateItem(
                        sourceKey = r.sourceKey,
                        sourceLabel = r.sourceLabel,
                        targetSubfolder = r.targetSubfolder,
                        autoAppendEnabled = false,
                    )
                }
                val json = com.bx.xiutanmu.core.storage.ReadingRuleTemplateCodec.exportJson(rules)
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                    ?: error(context.getString(R.string.fin_mine_cannot_write))
            }.fold(
                { context.getString(R.string.v13_rules_tpl_exported) },
                { context.getString(R.string.fin_mine_export_failed, it.message.orEmpty()) },
            )
            context.toastOnMain(msg)
        }
    }
    val importRuleTemplate = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val raw = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            if (raw.isNullOrBlank()) {
                context.toastOnMain(context.getString(R.string.fin_mine_cannot_read_backup))
                return@launch
            }
            com.bx.xiutanmu.core.storage.ReadingRuleTemplateCodec.importAndValidateJson(raw).fold(
                onSuccess = { incoming ->
                    val existingKeys = container.database.folderRuleDao().getAll().map { it.sourceKey }.toSet()
                    val toInsert = com.bx.xiutanmu.core.storage.ReadingRuleTemplateCodec.mergeWithExisting(existingKeys, incoming)
                    toInsert.forEach { item ->
                        container.database.folderRuleDao().upsert(
                            com.bx.xiutanmu.core.database.FolderRuleEntity(
                                sourceKey = item.sourceKey,
                                sourceLabel = item.sourceLabel,
                                strategy = "SOURCE_FOLDER",
                                targetSubfolder = item.targetSubfolder,
                                updatedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    context.toastOnMain(context.getString(R.string.v13_rules_tpl_imported, toInsert.size))
                },
                onFailure = { e ->
                    context.toastOnMain(context.getString(R.string.v13_rules_tpl_failed, e.message.orEmpty()))
                },
            )
        }
    }
    val exportLibraryIndex = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val json = LibraryIndexJson.encode(saved)
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                    ?: error(context.getString(R.string.fin_mine_cannot_write))
            }.fold({ context.getString(R.string.fin_mine_index_exported, saved.size) }, { context.getString(R.string.fin_mine_export_failed, it.message.orEmpty()) })
            context.toastOnMain(msg)
        }
    }
    val importLibraryIndex = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error(context.getString(R.string.fin_mine_cannot_read))
                LibraryIndexJson.decode(text).size
            }.fold({ context.getString(R.string.fin_mine_index_verified, it) }, { context.getString(R.string.fin_mine_import_failed, it.message.orEmpty()) })
            context.toastOnMain(msg)
        }
    }
    val importRules = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error(context.getString(R.string.fin_mine_cannot_read))
                container.adBlocker.importCustomRules(text)
            }.fold(
                { context.getString(R.string.fin_mine_rules_imported, it.domains.size, it.cssSelectors.size) },
                { context.getString(R.string.fin_mine_rules_failed, it.message.orEmpty()) },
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

    fun runLibrarySelfCheck() {
        if (checkingLibrary) return
        checkingLibrary = true
        container.appScope.launch(Dispatchers.IO) {
            val broken = saved.filter { rec ->
                val u = rec.contentUri ?: return@filter true
                val missing = !ExternalShare.fileExists(context, Uri.parse(u))
                val fakeMp4 = (rec.kind == "VIDEO" || rec.mimeType.startsWith("video/")) &&
                    rec.durationMs <= 0L && rec.totalBytes in 1L..262_144L
                missing || fakeMp4
            }.map { it.id }
            checkingLibrary = false
            if (broken.isEmpty()) {
                context.toastOnMain(context.getString(R.string.library_all_intact))
            } else {
                brokenLibraryIds = broken
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        val themeLabel = when (themeMode) {
            ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
            ThemeMode.PAPER -> stringResource(R.string.theme_chalk)
            ThemeMode.DARKROOM -> stringResource(R.string.theme_obsidian)
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = maxOf(bottomReserve + 48.dp, 148.dp)),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 顶部大标题「守护第 X 天」+ 单行副标题 + 右上角 46dp 虹彩玻璃框用户自设头像（零相册读取权限 Photo Picker）
            item {
                var showAvatarSheet by remember { mutableStateOf(false) }
                val avatarPicker = rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(),
                ) { uri: Uri? ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    container.appScope.launch {
                        val ok = com.bx.xiutanmu.ui.components.UserAvatarStore.saveFromUri(context, uri)
                        context.toastOnMain(
                            context.getString(if (ok) R.string.avatar_updated_toast else R.string.aim_image_read_failed),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.fin_mine_guard_days, guardDays),
                            color = p.ink,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.4).sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = stringResource(R.string.fin_mine_muted_count, totalMutedCount),
                            color = p.inkSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Normal,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    com.bx.xiutanmu.ui.components.UserAvatarView(
                        size = 72.dp,
                        onClick = {
                            SiftkeepHaptics.tick(view)
                            showAvatarSheet = true
                        },
                    )
                    Spacer(Modifier.width(28.dp))
                }
                if (showAvatarSheet) {
                    val hasCustom = remember(showAvatarSheet) {
                        com.bx.xiutanmu.ui.components.UserAvatarStore.hasCustomAvatar(context)
                    }
                    XiuBottomSheet(
                        onDismiss = { showAvatarSheet = false },
                        title = stringResource(R.string.avatar_sheet_title),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.avatar_pick_photo), filled = true, modifier = Modifier.fillMaxWidth()) {
                                showAvatarSheet = false
                                avatarPicker.launch(
                                    androidx.activity.result.PickVisualMediaRequest(
                                        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly,
                                    ),
                                )
                            }
                            if (hasCustom) {
                                PillButton(stringResource(R.string.avatar_reset_default), modifier = Modifier.fillMaxWidth()) {
                                    showAvatarSheet = false
                                    container.appScope.launch {
                                        com.bx.xiutanmu.ui.components.UserAvatarStore.resetToDefault(context)
                                        context.toastOnMain(context.getString(R.string.avatar_reset_toast))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 顶部 3 个可点击实时状态瓷砖（AI 连通与今日用量 / WebDAV 归档状态 / 插件空间含残留提示）
            item {
                val aiReady = aiEnabled && container.aiKeyStore.hasApiKey()
                val aiPrimaryText = if (aiReady) {
                    com.bx.xiutanmu.core.ai.AiUsageTracker.formatTokenCount(
                        aiUsageSummary.todayTokens,
                        aiUsageSummary.todayEstimated,
                    )
                } else {
                    stringResource(R.string.fin_mine_not_configured)
                }
                val aiSubText = stringResource(if (aiReady) R.string.fin_mine_today_tokens else R.string.fin_mine_go_setup)

                val webDavConfigured = nasWebDavEndpoint.isNotBlank()
                val webDavPrimary = when {
                    !webDavConfigured -> stringResource(R.string.fin_mine_not_configured)
                    nasPending.isNotEmpty() -> stringResource(R.string.fin_mine_pending_push, nasPending.size)
                    lastWebDavSyncSummary.isNotBlank() -> stringResource(R.string.fin_mine_synced)
                    else -> stringResource(R.string.fin_mine_ready)
                }
                val webDavSub = if (webDavConfigured) stringResource(R.string.fin_mine_cloud_backup_sub) else stringResource(R.string.fin_mine_go_setup)

                val usedMb = usedPluginBytes / (1024L * 1024L)
                val orphanMb = ((orphanPluginBytes + 524_288L) / (1024L * 1024L)).toInt()
                val freeStorageGb = remember(usedPluginBytes, orphanPluginBytes) { container.plugins.inspectHardware().freeStorageGb }
                val pluginPrimary = "${usedMb} MB"
                val pluginSub = if (orphanPluginBytes > 0L) {
                    stringResource(R.string.fin_mine_orphan_mb, orphanMb.coerceAtLeast(1))
                } else {
                    stringResource(R.string.fin_mine_free_gb, freeStorageGb)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatusTileCard(
                        title = stringResource(R.string.fin_mine_card_ai),
                        value = aiPrimaryText,
                        subtitle = aiSubText,
                        active = aiReady,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (aiReady) showAiAssistant = true else showSettings = true
                        },
                    )
                    StatusTileCard(
                        title = stringResource(R.string.fin_mine_card_sync),
                        value = webDavPrimary,
                        subtitle = webDavSub,
                        active = webDavConfigured,
                        modifier = Modifier.weight(1f),
                        onClick = { showSettings = true },
                    )
                    StatusTileCard(
                        title = stringResource(R.string.fin_mine_card_plugins),
                        value = pluginPrimary,
                        subtitle = pluginSub,
                        active = usedMb > 0L,
                        modifier = Modifier.weight(1f),
                        onClick = { showPluginCenter = true },
                    )
                }
            }

            // 轻量冷雾风「昨日回响」入口卡（有昨日记录时自动浮现摘要，无记录时折叠为“昨天很安静”）
            item {
                val hasYesterday = !yesterdayEcho.isQuiet
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 3.dp)
                        .clip(RoundedCornerShape(XiuRadius.Card))
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            showDailyEcho = true
                        }
                        .padding(horizontal = 16.dp, vertical = if (hasYesterday) 14.dp else 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (hasYesterday) 6.dp else 0.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.fin_mine_echo_title),
                                color = p.ink,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (!hasYesterday) {
                                Text(
                                    text = stringResource(R.string.fin_mine_echo_quiet),
                                    color = p.inkSecondary,
                                    fontSize = 12.5.sp,
                                )
                            }
                        }
                        Text(
                            text = stringResource(if (hasYesterday) R.string.fin_mine_echo_view else R.string.fin_mine_echo_short),
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                        )
                    }
                    if (hasYesterday) {
                        val durText = formatEchoDuration(yesterdayEcho.totalDurationSeconds)
                        val detailParts = buildList {
                            if (yesterdayEcho.totalDurationSeconds > 0L) add(stringResource(R.string.fin_mine_echo_focus, durText))
                            if (yesterdayEcho.totalEvents > 0) add(stringResource(R.string.fin_mine_echo_events, yesterdayEcho.totalEvents))
                            if (yesterdayEcho.mutedPopupsCount > 0) add(stringResource(R.string.fin_mine_echo_muted, yesterdayEcho.mutedPopupsCount))
                        }.joinToString(" · ")
                        Text(
                            text = detailParts.ifBlank { stringResource(R.string.fin_mine_echo_fallback) },
                            color = p.inkSecondary,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }

            // 组一：工作台与隐私（4 项短卡）
            item {
                val aiStatusLabel = stringResource(
                    if (aiEnabled && container.aiKeyStore.hasApiKey()) R.string.mine_ai_status_on else R.string.mine_ai_status_off,
                )
                MineGroupCard(stringResource(R.string.fin_mine_group_workspace)) {
                    MineIconRow(R.drawable.icon_chat, stringResource(R.string.mine_ai_command), aiStatusLabel, fullColor = true, hasOwnTile = true) { showAiAssistant = true }
                    MineIconRow(R.drawable.icon_memory, stringResource(R.string.fin_mine_ai_memory), stringResource(R.string.fin_mine_items_count, aiMemoryList.size), fullColor = true, hasOwnTile = true) { showAiMemory = true }
                    MineIconRow(R.drawable.icon_vault, stringResource(R.string.fin_mine_vault_title), stringResource(R.string.fin_mine_vault_sub), fullColor = true, hasOwnTile = true) { showVault = true }
                    MineIconRow(R.drawable.icon_plugin_center, stringResource(R.string.fin_mine_plugins_title), stringResource(R.string.fin_mine_plugins_sub), fullColor = true) { showPluginCenter = true }
                }
            }

            // 组二：记录与数据（常驻「下载任务」入口，确保三主 Tab 均可随时查看队列与失败记录）
            item {
                val taskHint = if (taskBadge > 0) stringResource(R.string.fin_mine_task_pending, taskBadge) else stringResource(R.string.fin_mine_task_history)
                MineGroupCard(stringResource(R.string.fin_mine_group_data)) {
                    MineIconRow(R.drawable.icon_video_save, stringResource(R.string.fin_mine_tasks_title), taskHint, fullColor = true, hasOwnTile = true) { onOpenTasks() }
                    if (BuildConfig.IS_FULL) {
                        MineIconRow(R.drawable.icon_collections, stringResource(R.string.mine_author_batch), "", fullColor = true) { showAuthorBatch = true }
                    }
                    MineIconRow(R.drawable.icon_backup, stringResource(R.string.fin_mine_backup_title), stringResource(R.string.fin_mine_backup_sub), fullColor = true) { showBackupSheet = true }
                    MineIconRow(
                        R.drawable.icon_collections,
                        stringResource(R.string.v12_rules_entry_title),
                        stringResource(R.string.v12_rules_entry_sub, smartFolderRules.size + readingAutoRules.size),
                        fullColor = true,
                    ) {
                        readingAutoRules = com.bx.xiutanmu.core.storage.ReadingRulesStore.loadAutoAppendRules(context)
                        showReadingRulesSheet = true
                    }
                    MineIconRow(R.drawable.icon_bookmarks, stringResource(R.string.fin_mine_bookmarks_title), "", fullColor = true) { showBookmarkSheet = true }
                }
            }

            // 偏好设置分组
            item {
                MineGroupCard(stringResource(R.string.mine_group_preferences)) {
                    MineIconRow(R.drawable.icon_theme, stringResource(R.string.mine_theme_setting), themeLabel, fullColor = true) { showThemeSheet = true }
                    Row(
                        Modifier.fillMaxWidth().height(52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MineGlassIconBadge(icon = R.drawable.icon_haptic, hasOwnTile = false)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(R.string.mine_haptics),
                            color = p.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        XiuSwitch(
                            checked = hapticsEnabled,
                            onCheckedChange = { v -> container.appScope.launch { container.settings.setHapticsEnabled(v) } },
                        )
                    }
                    MineIconRow(R.drawable.icon_settings_all, stringResource(R.string.mine_all_settings), "", fullColor = true) { showSettings = true }
                }
            }

            // 建议反馈分组（含两级空间体检、库文件自检与问题/许愿）
            item {
                MineGroupCard(stringResource(R.string.mine_group_feedback)) {
                    MineIconRow(R.drawable.icon_storage_audit, stringResource(R.string.fin_mine_audit_title), stringResource(R.string.fin_mine_audit_sub), fullColor = true) {
                        showStorageAudit = true
                    }
                    MineIconRow(
                        R.drawable.icon_shield,
                        stringResource(R.string.mine_self_check),
                        if (checkingLibrary) stringResource(R.string.library_checking) else "",
                        fullColor = true,
                        hasOwnTile = true,
                    ) { runLibrarySelfCheck() }
                    MineIconRow(R.drawable.icon_wishes, stringResource(R.string.mine_issues_wish), "", fullColor = true) { openFeedback() }
                }
            }

            // 支持与关于分组
            item {
                MineGroupCard(stringResource(R.string.mine_group_support)) {
                    MineIconRow(R.drawable.icon_guide, stringResource(R.string.fin_mine_guide_title), "", fullColor = true) { showUserGuide = true }
                    MineIconRow(R.drawable.icon_share, stringResource(R.string.mine_share_app), "", fullColor = true) {
                        val ver = SiftkeepToolExecutor.formatAppVersion(BuildConfig.VERSION_NAME, BuildConfig.IS_FULL)
                        val repoUrl = BuildConfig.REPO_URL.takeIf { it.startsWith("http") }
                            ?: "https://github.com/maxkim19931209-sudo/siftkeep"
                        val repoLine = context.getString(R.string.fin_mine_share_source_line, repoUrl)
                        val shareText = context.getString(R.string.fin_mine_share_body, ver, repoLine)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, shareText)
                        }
                        runCatching { context.startActivity(Intent.createChooser(intent, context.getString(R.string.fin_mine_share_text_chooser))) }
                    }
                    MineIconRow(R.drawable.icon_changelog, stringResource(R.string.mine_changelog), "v${BuildConfig.VERSION_NAME}", fullColor = true) { showChangelog = true }
                    MineIconRow(R.drawable.icon_check_update, stringResource(R.string.mine_check_update), "", fullColor = true) {
                        context.toast(context.getString(R.string.mine_latest_version_toast, BuildConfig.VERSION_NAME))
                    }
                    MineIconRow(R.drawable.icon_about, stringResource(R.string.mine_about_brand), "", fullColor = true) { showAbout = true }
                }
            }
        }

        // 全高可滑动设置面板（铺满弥散底图 + 彻底避免小屏 Dialog 截断）
        if (showSettings) {
            var nasExpanded by remember { mutableStateOf(false) }
            val savedEndpointForProto = when (nasProtocol) {
                NasProtocol.WEBHOOK -> nasWebhookEndpoint
                NasProtocol.ARIA2 -> nasAria2Endpoint
                NasProtocol.WEBDAV -> nasWebDavEndpoint
            }
            var nasInput by remember(nasProtocol, savedEndpointForProto) { mutableStateOf(savedEndpointForProto) }
            var nasWebDavUserInput by remember(nasProtocol, nasWebDavUsername) { mutableStateOf(nasWebDavUsername) }
            var nasSecret by remember(nasProtocol) { mutableStateOf("") }
            var nasTesting by remember { mutableStateOf(false) }
            var namingInput by remember(namingRule) { mutableStateOf(namingRule) }

            BackHandler { showSettings = false }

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
                    CircleIconButton(R.drawable.ic_back, stringResource(R.string.fin_back)) {
                        container.appScope.launch { container.settings.setNamingRule(namingInput) }
                        showSettings = false
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.settings_title), color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    PillButton(stringResource(R.string.settings_done), filled = true) {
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
                    SettingsCard(stringResource(R.string.settings_group_appearance)) {
                        Row(Modifier.fillMaxWidth().clip(CircleShape).background(p.surfaceMuted).padding(3.dp)) {
                            ThemeMode.entries.forEach { m ->
                                val active = m == themeMode
                                val label = when (m) {
                                    ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                                    ThemeMode.PAPER -> stringResource(R.string.theme_chalk)
                                    ThemeMode.DARKROOM -> stringResource(R.string.theme_obsidian)
                                }
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(32.dp)
                                        .clip(CircleShape)
                                        .background(if (active) p.ink else p.surfaceMuted)
                                        .clickable {
                                            SiftkeepHaptics.tick(view)
                                            container.appScope.launch { container.settings.setThemeMode(m) }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(label, color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        // 语言单行切换胶囊：跟随系统 / 中文 / English（同步系统应用语言）
                        val currentLocaleTag = remember(showSettings) {
                            AppCompatDelegate.getApplicationLocales().toLanguageTags()
                        }
                        val activeLang = when {
                            currentLocaleTag.startsWith("zh", ignoreCase = true) -> AppLanguage.ZH_CN
                            currentLocaleTag.startsWith("en", ignoreCase = true) -> AppLanguage.EN
                            else -> AppLanguage.SYSTEM
                        }
                        Row(Modifier.fillMaxWidth().clip(CircleShape).background(p.surfaceMuted).padding(3.dp)) {
                            listOf(
                                AppLanguage.SYSTEM to R.string.lang_system,
                                AppLanguage.ZH_CN to R.string.lang_zh,
                                AppLanguage.EN to R.string.lang_en,
                            ).forEach { (lang, resId) ->
                                val active = lang == activeLang
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .height(32.dp)
                                        .clip(CircleShape)
                                        .background(if (active) p.ink else p.surfaceMuted)
                                        .clickable {
                                            SiftkeepHaptics.tick(view)
                                            val locales = if (lang.tag.isEmpty()) {
                                                LocaleListCompat.getEmptyLocaleList()
                                            } else {
                                                LocaleListCompat.forLanguageTags(lang.tag)
                                            }
                                            AppCompatDelegate.setApplicationLocales(locales)
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(stringResource(resId), color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        // 4 个搜索引擎压回单行紧凑排列，英文下显示 Baidu
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SearchEngine.entries.forEach { se ->
                                val labelRes = when (se) {
                                    SearchEngine.BING -> R.string.search_engine_bing
                                    SearchEngine.DUCKDUCKGO -> R.string.search_engine_ddg
                                    SearchEngine.BAIDU -> R.string.search_engine_baidu
                                    SearchEngine.GOOGLE -> R.string.search_engine_google
                                }
                                CompactOptionPill(
                                    text = stringResource(labelRes),
                                    selected = se == searchEngine,
                                    modifier = Modifier.weight(if (se == SearchEngine.DUCKDUCKGO) 1.35f else 1f),
                                ) {
                                    SiftkeepHaptics.tick(view)
                                    container.appScope.launch { container.settings.setSearchEngine(se) }
                                }
                            }
                        }
                        SettingSwitch(
                            stringResource(R.string.setting_desktop_ua_title),
                            stringResource(R.string.setting_desktop_ua_desc),
                            desktopUa,
                        ) { v ->
                            container.appScope.launch { container.settings.setDesktopUa(v) }
                        }
                        SettingSwitch(
                            stringResource(R.string.setting_clipboard_title),
                            stringResource(R.string.setting_clipboard_desc),
                            clipAutoPreview,
                        ) { v ->
                            container.appScope.launch { container.clipboardSettings.setAutoPreview(v) }
                        }
                    }

                    // 2. 隐私与拦截
                    SettingsCard(stringResource(R.string.settings_group_privacy)) {
                        SettingSwitch(
                            stringResource(R.string.setting_silent_shield_title),
                            stringResource(R.string.setting_silent_shield_desc),
                            silentNotice,
                        ) { v ->
                            container.appScope.launch { container.settings.setSilentInterceptNotice(v) }
                        }
                        Text(stringResource(R.string.ownership_line_3), color = p.inkMuted, fontSize = 11.sp, lineHeight = 16.sp)
                        Text(stringResource(R.string.setting_rules_builtin_hint), color = p.inkSecondary, fontSize = 11.sp)
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PillButton(
                                    text = stringResource(R.string.setting_domain_manager),
                                    modifier = Modifier.weight(1f),
                                ) { showDomainManager = true }
                                PillButton(
                                    text = stringResource(R.string.setting_import_rules),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    importRules.launch(arrayOf("text/plain", "application/octet-stream"))
                                }
                            }
                            if (BuildConfig.ALLOW_RULE_UPDATE) {
                                var updatingRules by remember { mutableStateOf(false) }
                                PillButton(
                                    text = if (updatingRules) stringResource(R.string.setting_updating_rules) else stringResource(R.string.setting_check_rules),
                                    enabled = !updatingRules,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    updatingRules = true
                                    container.appScope.launch {
                                        val res = container.adBlocker.checkAndUpdateOnlineRules(container.http)
                                        updatingRules = false
                                        val msg = res.fold(
                                            { (count, _) -> "Rules updated: $count" },
                                            { ErrorFormatter.toUserMessage(it) },
                                        )
                                        context.toastOnMain(msg)
                                    }
                                }
                            }
                        }
                    }

                    // 3. 下载与存储
                    SettingsCard(stringResource(R.string.settings_group_download)) {
                        SettingSwitch(
                            stringResource(R.string.setting_wifi_only_title),
                            stringResource(R.string.setting_wifi_only_desc),
                            wifiOnlyDl,
                        ) { v ->
                            container.appScope.launch { container.settings.setWifiOnlyDownload(v) }
                        }
                        SettingSwitch(
                            stringResource(R.string.setting_dedup_title),
                            stringResource(R.string.setting_dedup_desc),
                            dedupPrompt,
                        ) { v ->
                            container.appScope.launch { container.settings.setDedupDownloadPrompt(v) }
                        }
                        SettingSwitch(
                            stringResource(R.string.setting_auto_extract_title),
                            stringResource(R.string.setting_auto_extract_desc),
                            autoExtract,
                        ) { v ->
                            container.appScope.launch { container.settings.setAutoExtractAudio(v) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.setting_threads_label), color = p.inkSecondary, fontSize = 12.sp)
                            listOf(1, 3, 5).forEach { n ->
                                PillButton("$n", filled = dlThreads == n) {
                                    SiftkeepHaptics.tick(view)
                                    container.appScope.launch { container.settings.setDownloadThreads(n) }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.setting_storage_title), color = p.ink, fontSize = 13.sp)
                                Text(
                                    if (customStorageLabel.isBlank()) stringResource(R.string.setting_storage_default) else customStorageLabel,
                                    color = p.inkSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PillButton(stringResource(R.string.setting_storage_change)) { pickStorageDir.launch(null) }
                            if (customStorageLabel.isNotBlank()) {
                                PillButton(stringResource(R.string.setting_storage_reset), textOnly = true) {
                                    container.appScope.launch { container.settings.clearCustomStorage() }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.sf_rules_entry_title), color = p.ink, fontSize = 13.sp)
                                Text(
                                    stringResource(R.string.sf_rules_entry_sub, smartFolderRules.size),
                                    color = p.inkSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            PillButton(stringResource(R.string.sf_rules_manage_btn)) { showSmartFolderRulesSheet = true }
                        }
                    }

                    // 4. 库与播放
                    SettingsCard(stringResource(R.string.settings_group_library)) {
                        SettingSwitch(
                            stringResource(R.string.setting_biometric_title),
                            stringResource(R.string.setting_biometric_desc),
                            libLock,
                        ) { v ->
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
                                    SiftkeepHaptics.tick(view)
                                    container.appScope.launch { container.settings.setDefaultPlaybackSpeed(sp) }
                                }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PillButton(stringResource(R.string.setting_export_index)) {
                                val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                exportLibraryIndex.launch("siftkeep-library-$date.json")
                            }
                            PillButton(stringResource(R.string.setting_import_index)) {
                                importLibraryIndex.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                            }
                        }
                        Text(stringResource(R.string.ownership_line_1), color = p.inkMuted, fontSize = 11.sp, lineHeight = 16.sp)
                        Text(stringResource(R.string.ownership_line_2), color = p.inkMuted, fontSize = 11.sp, lineHeight = 16.sp)
                    }

                    // 5. NAS 与远程推送（默认折叠）
                    SettingsCard(stringResource(R.string.settings_group_nas)) {
                        Row(
                            Modifier.fillMaxWidth().clickable { nasExpanded = !nasExpanded }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (nasEndpoint.isBlank()) stringResource(R.string.setting_nas_unconfigured) else nasEndpoint,
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                stringResource(if (nasExpanded) R.string.setting_collapse else R.string.setting_expand),
                                color = p.ink,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (nasExpanded) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                NasProtocol.entries.forEach { proto ->
                                    PillButton(proto.label, filled = proto == nasProtocol) {
                                        container.appScope.launch { container.settings.setNasProtocol(proto) }
                                    }
                                }
                            }
                            val endpointHint = when (nasProtocol) {
                                NasProtocol.WEBHOOK -> stringResource(R.string.setting_nas_webhook_endpoint_hint)
                                NasProtocol.ARIA2 -> stringResource(R.string.setting_nas_aria2_endpoint_hint)
                                NasProtocol.WEBDAV -> stringResource(R.string.setting_nas_webdav_endpoint_hint)
                            }
                            val secretHint = when (nasProtocol) {
                                NasProtocol.WEBHOOK -> stringResource(R.string.setting_nas_webhook_secret_hint)
                                NasProtocol.ARIA2 -> stringResource(R.string.setting_nas_aria2_secret_hint)
                                NasProtocol.WEBDAV -> stringResource(R.string.setting_nas_webdav_pass_hint)
                            }
                            XiuTextField(nasInput, { nasInput = it }, endpointHint)
                            if (nasProtocol == NasProtocol.WEBDAV) {
                                XiuTextField(nasWebDavUserInput, { nasWebDavUserInput = it }, stringResource(R.string.setting_nas_webdav_user_hint))
                            }
                            XiuSecretField(
                                value = nasSecret,
                                onValueChange = { nasSecret = it },
                                placeholder = if (container.nasCredentials.hasSecret(nasProtocol)) {
                                    stringResource(R.string.setting_ai_key_saved)
                                } else {
                                    secretHint
                                },
                            )
                            SettingSwitch(
                                stringResource(R.string.setting_nas_wifi_title),
                                stringResource(R.string.setting_nas_wifi_desc),
                                nasWifiOnly,
                            ) { v ->
                                container.appScope.launch { container.settings.setNasWifiOnly(v) }
                            }
                            FlowRow(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PillButton(stringResource(R.string.setting_nas_save), filled = true) {
                                    val err = NasPusher.validateEndpointPolicy(nasInput)
                                    if (nasInput.isNotBlank() && err != null) {
                                        context.toast(err)
                                    } else {
                                        container.appScope.launch {
                                            container.settings.setNasEndpointFor(nasProtocol, nasInput)
                                            if (nasProtocol == NasProtocol.WEBDAV) {
                                                container.settings.setNasWebDavUsername(nasWebDavUserInput)
                                            }
                                            if (nasSecret.isNotBlank()) {
                                                container.nasCredentials.saveSecret(nasSecret, nasProtocol)
                                                nasSecret = ""
                                            }
                                        }
                                        context.toast(context.getString(R.string.fin_set_nas_saved, nasProtocol.label))
                                    }
                                }
                                PillButton(
                                    if (nasTesting) stringResource(R.string.setting_ai_testing) else stringResource(R.string.setting_ai_test),
                                    enabled = !nasTesting,
                                ) {
                                    val err = NasPusher.validateEndpointPolicy(nasInput)
                                    if (err != null) {
                                        context.toast(err)
                                        return@PillButton
                                    }
                                    nasTesting = true
                                    container.allowTemporaryNasHost(nasInput)
                                    container.appScope.launch {
                                        val res = container.nasPusher.testConnection(
                                            protocol = nasProtocol,
                                            endpoint = nasInput,
                                            overrideSecret = nasSecret.ifBlank { null },
                                            webDavUsername = nasWebDavUserInput,
                                        )
                                        nasTesting = false
                                        // 直接展示 NAS / WebDAV 真实状态码与原因，不走下载器的 404 泛化文案映射
                                        context.toastOnMain(
                                            res.fold(
                                                onSuccess = { it },
                                                onFailure = { err ->
                                                    val msg = err.message?.takeIf { m -> m.isNotBlank() }
                                                    if (msg != null) ErrorFormatter.stripHtmlError(msg) else ErrorFormatter.toUserMessage(err)
                                                },
                                            ),
                                        )
                                    }
                                }
                                if (nasPending.isNotEmpty()) {
                                    PillButton(stringResource(R.string.setting_nas_retry, nasPending.size)) {
                                        container.appScope.launch {
                                            val ok = container.nasPusher.retryOfflineQueue(nasProtocol, nasEndpoint, nasWifiOnly, nasWebDavUsername)
                                            context.toastOnMain(context.getString(R.string.fin_set_nas_pushed, ok))
                                        }
                                    }
                                }
                            }
                            Text(stringResource(R.string.setting_nas_footer), color = p.inkSecondary, fontSize = 11.sp)
                        }
                    }

                    // 6. AI 助手（BYOK + Function Calling，默认关闭）
                    SettingsCard(stringResource(R.string.settings_group_ai)) {
                        var aiUrlInput by remember(aiBaseUrl) { mutableStateOf(aiBaseUrl) }
                        var aiModelInput by remember(aiModel) { mutableStateOf(aiModel) }
                        var aiKeyInput by remember { mutableStateOf("") }
                        var aiTesting by remember { mutableStateOf(false) }
                        val hasKey = remember(aiKeyInput, aiEnabled) { container.aiKeyStore.hasApiKey() }

                        SettingSwitch(
                            stringResource(R.string.setting_ai_enable_title),
                            stringResource(R.string.setting_ai_enable_desc),
                            aiEnabled,
                        ) { v ->
                            container.appScope.launch { container.settings.setAiEnabled(v) }
                        }
                        val voiceGreetingOnOpen by container.settings.voiceGreetingOnOpen.collectAsStateWithLifecycle(initialValue = false)
                        SettingSwitch(
                            stringResource(R.string.setting_ai_suggestions_title),
                            stringResource(R.string.setting_ai_suggestions_desc),
                            aiSuggestionsEnabled,
                        ) { v ->
                            container.appScope.launch { container.settings.setAiSuggestionsEnabled(v) }
                        }
                        SettingSwitch(
                            stringResource(R.string.setting_voice_greeting_title),
                            stringResource(R.string.setting_voice_greeting_desc),
                            voiceGreetingOnOpen,
                        ) { v ->
                            container.appScope.launch { container.settings.setVoiceGreetingOnOpen(v) }
                        }
                        if (aiEnabled) {
                            SettingSwitch(
                                stringResource(R.string.setting_ai_auto_organize_title),
                                stringResource(R.string.setting_ai_auto_organize_desc),
                                aiAutoOrganize,
                            ) { v ->
                                container.appScope.launch { container.settings.setAiAutoOrganize(v) }
                            }
                            XiuTextField(aiUrlInput, { aiUrlInput = it }, stringResource(R.string.setting_ai_url_hint))
                            XiuSecretField(
                                value = aiKeyInput,
                                onValueChange = { aiKeyInput = it },
                                placeholder = stringResource(if (hasKey) R.string.setting_ai_key_saved else R.string.setting_ai_key_hint),
                            )
                            XiuTextField(aiModelInput, { aiModelInput = it }, stringResource(R.string.setting_ai_model_hint))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PillButton(stringResource(R.string.setting_ai_save), filled = true) {
                                    container.appScope.launch {
                                        container.settings.setAiBaseUrl(aiUrlInput)
                                        container.settings.setAiModel(aiModelInput)
                                        if (aiKeyInput.isNotBlank()) {
                                            container.aiKeyStore.saveApiKey(aiKeyInput)
                                            aiKeyInput = ""
                                        }
                                    }
                                    context.toast(context.getString(R.string.fin_set_ai_saved))
                                }
                                PillButton(
                                    if (aiTesting) stringResource(R.string.setting_ai_testing) else stringResource(R.string.setting_ai_test),
                                    enabled = !aiTesting,
                                ) {
                                    aiTesting = true
                                    container.appScope.launch {
                                        container.settings.setAiBaseUrl(aiUrlInput)
                                        container.settings.setAiModel(aiModelInput)
                                        if (aiKeyInput.isNotBlank()) {
                                            container.aiKeyStore.saveApiKey(aiKeyInput)
                                        }
                                        val res = container.aiClient.testConnection(
                                            baseUrl = aiUrlInput,
                                            model = aiModelInput,
                                            overrideKey = aiKeyInput.ifBlank { null },
                                        )
                                        aiTesting = false
                                        context.toastOnMain(res.fold({ it }, { ErrorFormatter.toUserMessage(it) }))
                                    }
                                }
                            }
                            HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                            var asrExpanded by remember { mutableStateOf(false) }
                            var asrUrlInput by remember(asrBaseUrl) { mutableStateOf(asrBaseUrl) }
                            var asrModelInput by remember(asrModel) { mutableStateOf(asrModel) }
                            var asrKeyInput by remember { mutableStateOf("") }
                            val hasAsrKey = remember(asrKeyInput, asrExpanded) { container.aiKeyStore.hasAsrApiKey() }
                            Row(
                                Modifier.fillMaxWidth().clickable { asrExpanded = !asrExpanded }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.fin_set_asr_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (hasAsrKey) stringResource(R.string.fin_set_asr_configured, asrModel) else stringResource(R.string.fin_set_asr_desc),
                                        color = p.inkSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                    )
                                }
                                Text(
                                    stringResource(if (asrExpanded) R.string.setting_collapse else R.string.setting_expand),
                                    color = p.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (asrExpanded) {
                                XiuTextField(asrUrlInput, { asrUrlInput = it }, stringResource(R.string.fin_set_asr_url_hint))
                                XiuTextField(asrModelInput, { asrModelInput = it }, stringResource(R.string.fin_set_asr_model_hint))
                                XiuSecretField(
                                    value = asrKeyInput,
                                    onValueChange = { asrKeyInput = it },
                                    placeholder = stringResource(if (hasAsrKey) R.string.fin_set_asr_key_saved else R.string.fin_set_asr_key_hint),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton(stringResource(R.string.fin_set_asr_save), filled = true) {
                                        container.appScope.launch {
                                            container.settings.setAsrBaseUrl(asrUrlInput)
                                            container.settings.setAsrModel(asrModelInput)
                                            if (asrKeyInput.isNotBlank()) {
                                                container.aiKeyStore.saveAsrApiKey(asrKeyInput)
                                                asrKeyInput = ""
                                            }
                                        }
                                        context.toast(context.getString(R.string.fin_set_asr_saved))
                                    }
                                }
                            }
                            HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                            var vlmExpanded by remember { mutableStateOf(false) }
                            var vlmUrlInput by remember(vlmBaseUrl) { mutableStateOf(vlmBaseUrl) }
                            var vlmModelInput by remember(vlmModel) { mutableStateOf(vlmModel) }
                            var vlmKeyInput by remember { mutableStateOf("") }
                            val hasVlmKey = remember(vlmKeyInput, vlmExpanded) { container.aiKeyStore.hasVlmApiKey() }
                            Row(
                                Modifier.fillMaxWidth().clickable { vlmExpanded = !vlmExpanded }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.fin_set_vlm_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        stringResource(if (vlmReuseLlm) R.string.fin_set_vlm_reuse_tag else R.string.fin_set_vlm_custom_tag, vlmModel),
                                        color = p.inkSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    stringResource(if (vlmExpanded) R.string.setting_collapse else R.string.setting_expand),
                                    color = p.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (vlmExpanded) {
                                SettingSwitch(
                                    stringResource(R.string.fin_set_vlm_reuse_title),
                                    stringResource(R.string.fin_set_vlm_reuse_desc),
                                    vlmReuseLlm,
                                ) { v ->
                                    container.appScope.launch { container.settings.setVlmReuseLlm(v) }
                                }
                                if (!vlmReuseLlm) {
                                    XiuTextField(vlmUrlInput, { vlmUrlInput = it }, stringResource(R.string.fin_set_vlm_url_hint))
                                    XiuSecretField(
                                        value = vlmKeyInput,
                                        onValueChange = { vlmKeyInput = it },
                                        placeholder = stringResource(if (hasVlmKey) R.string.fin_set_vlm_key_saved else R.string.fin_set_vlm_key_hint),
                                    )
                                }
                                XiuTextField(vlmModelInput, { vlmModelInput = it }, stringResource(R.string.fin_set_vlm_model_hint))
                                Text(
                                    stringResource(R.string.fin_set_vlm_preset_note),
                                    color = p.inkMuted,
                                    fontSize = 11.sp,
                                )
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    PillButton(stringResource(R.string.fin_set_vlm_fill_preset)) {
                                        vlmUrlInput = "https://open.bigmodel.cn/api/paas/v4"
                                        vlmModelInput = "glm-4v-flash"
                                        container.appScope.launch {
                                            container.settings.setVlmBaseUrl(vlmUrlInput)
                                            container.settings.setVlmModel(vlmModelInput)
                                        }
                                        context.toast(context.getString(R.string.fin_set_vlm_preset_toast))
                                    }
                                    PillButton(stringResource(R.string.fin_set_vlm_save), filled = true) {
                                        container.appScope.launch {
                                            container.settings.setVlmBaseUrl(vlmUrlInput)
                                            container.settings.setVlmModel(vlmModelInput)
                                            if (vlmKeyInput.isNotBlank()) {
                                                container.aiKeyStore.saveVlmApiKey(vlmKeyInput)
                                                vlmKeyInput = ""
                                            }
                                        }
                                        context.toast(context.getString(R.string.fin_set_vlm_saved))
                                    }
                                }
                            }
                            HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                            val ttsMode by container.settings.ttsMode.collectAsStateWithLifecycle(initialValue = "system")
                            val ttsBaseUrl by container.settings.ttsBaseUrl.collectAsStateWithLifecycle(initialValue = "")
                            val ttsModel by container.settings.ttsModel.collectAsStateWithLifecycle(initialValue = "tts-1")
                            val ttsVoice by container.settings.ttsVoice.collectAsStateWithLifecycle(initialValue = "alloy")
                            var ttsExpanded by remember { mutableStateOf(false) }
                            var ttsUrlInput by remember(ttsBaseUrl) { mutableStateOf(ttsBaseUrl) }
                            var ttsModelInput by remember(ttsModel) { mutableStateOf(ttsModel) }
                            var ttsVoiceInput by remember(ttsVoice) { mutableStateOf(ttsVoice) }
                            var ttsKeyInput by remember { mutableStateOf("") }
                            val hasTtsKey = remember(ttsKeyInput, ttsExpanded) { container.aiKeyStore.hasTtsApiKey() }
                            Row(
                                Modifier.fillMaxWidth().clickable { ttsExpanded = !ttsExpanded }.padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.fin_set_tts_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (ttsMode == "custom_api" && hasTtsKey) stringResource(R.string.fin_set_tts_custom_tag, ttsVoice) else stringResource(R.string.fin_set_tts_system_tag),
                                        color = p.inkSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                    )
                                }
                                Text(
                                    stringResource(if (ttsExpanded) R.string.setting_collapse else R.string.setting_expand),
                                    color = p.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (ttsExpanded) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    PillButton(stringResource(R.string.fin_set_tts_system_btn), filled = ttsMode != "custom_api", modifier = Modifier.weight(1f)) {
                                        container.appScope.launch { container.settings.setTtsMode("system") }
                                    }
                                    PillButton(stringResource(R.string.fin_set_tts_custom_btn), filled = ttsMode == "custom_api", modifier = Modifier.weight(1f)) {
                                        container.appScope.launch { container.settings.setTtsMode("custom_api") }
                                    }
                                }
                                if (ttsMode == "custom_api") {
                                    var ttsTesting by remember { mutableStateOf(false) }
                                    val testVoiceHelper = remember(context) { com.bx.xiutanmu.core.ai.NativeVoiceHelper(context) }
                                    DisposableEffect(testVoiceHelper) { onDispose { testVoiceHelper.release() } }
                                    XiuTextField(ttsUrlInput, { ttsUrlInput = it }, stringResource(R.string.fin_set_tts_url_hint))
                                    XiuSecretField(
                                        value = ttsKeyInput,
                                        onValueChange = { ttsKeyInput = it },
                                        placeholder = stringResource(if (hasTtsKey) R.string.fin_set_tts_key_saved else R.string.fin_set_tts_key_hint),
                                    )
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(Modifier.weight(1f)) {
                                            XiuTextField(ttsModelInput, { ttsModelInput = it }, stringResource(R.string.fin_set_tts_model_hint))
                                        }
                                        Box(Modifier.weight(1f)) {
                                            XiuTextField(ttsVoiceInput, { ttsVoiceInput = it }, "Voice / reference_id")
                                        }
                                    }
                                    var ttsTestStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PillButton(stringResource(R.string.fin_set_tts_save), filled = true) {
                                            val urlSnap = ttsUrlInput.trim()
                                            val modelSnap = ttsModelInput.trim()
                                            val voiceSnap = ttsVoiceInput.trim()
                                            val cleanKeySnap = com.bx.xiutanmu.core.ai.AiKeyStore.normalizeApiKey(ttsKeyInput)
                                            if (cleanKeySnap.isNotEmpty()) {
                                                // 立即同步覆盖 Keystore 密文文件，杜绝刚点保存就点「测试发音」读到旧 Key 的竞态
                                                container.aiKeyStore.saveTtsApiKey(cleanKeySnap)
                                                ttsKeyInput = ""
                                            }
                                            container.appScope.launch {
                                                container.settings.setTtsBaseUrl(urlSnap)
                                                container.settings.setTtsModel(modelSnap)
                                                container.settings.setTtsVoice(voiceSnap)
                                            }
                                            context.toast(context.getString(R.string.fin_set_tts_saved))
                                        }
                                        PillButton(stringResource(if (ttsTesting) R.string.fin_set_tts_testing else R.string.fin_set_tts_test_btn), enabled = !ttsTesting) {
                                            ttsTesting = true
                                            ttsTestStatus = null
                                            val isMiMoTts = com.bx.xiutanmu.core.ai.NativeVoiceHelper.isMiMoTts(ttsModelInput, ttsUrlInput)
                                            val urlToUse = ttsUrlInput.trim().ifEmpty {
                                                if (isMiMoTts) asrBaseUrl.trim().ifEmpty { "https://api.xiaomimimo.com/v1" } else ""
                                            }
                                            val keyToUse = container.aiKeyStore.resolveTtsApiKey(
                                                isMiMoTts = isMiMoTts,
                                                inputOverride = ttsKeyInput,
                                            )
                                            container.appScope.launch {
                                                val res = testVoiceHelper.speakReply(
                                                    raw = context.getString(R.string.fin_set_tts_sample_text),
                                                    http = container.http,
                                                    useCustomApi = true,
                                                    baseUrl = urlToUse,
                                                    model = ttsModelInput,
                                                    voice = ttsVoiceInput,
                                                    apiKey = keyToUse,
                                                    fallbackApiKey = if (isMiMoTts) container.aiKeyStore.loadAsrApiKey() else null,
                                                    usageTracker = container.aiUsage,
                                                    onFallbackToLocal = { reason ->
                                                        context.toast(context.getString(R.string.fin_set_tts_fallback_toast, reason))
                                                    },
                                                )
                                                ttsTestStatus = if (res.usedCloud) {
                                                    true to context.getString(R.string.fin_set_tts_test_ok, res.provider, res.elapsedMs)
                                                } else {
                                                    false to context.getString(R.string.fin_set_tts_test_fail, res.errorSummary ?: context.getString(R.string.fin_set_tts_unknown_err))
                                                }
                                                ttsTesting = false
                                            }
                                        }
                                    }
                                    ttsTestStatus?.let { (ok, statusText) ->
                                        Text(
                                            text = statusText,
                                            color = if (ok) {
                                                if (p.isDark) androidx.compose.ui.graphics.Color(0xFF64D28A) else androidx.compose.ui.graphics.Color(0xFF1B7A43)
                                            } else {
                                                if (p.isDark) androidx.compose.ui.graphics.Color(0xFFE0866B) else androidx.compose.ui.graphics.Color(0xFFB83A3A)
                                            },
                                            fontSize = 11.5.sp,
                                            lineHeight = 16.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                    }
                                }
                                Text(
                                    stringResource(R.string.fin_set_tts_note),
                                    color = p.inkMuted,
                                    fontSize = 11.sp,
                                    lineHeight = 16.sp,
                                )
                                HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                                // 轻量本地 AI 用量看板（纯 SQLite 本地统计，零上报）
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.fin_set_usage_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                    if (aiUsageLogs.isNotEmpty()) {
                                        Text(
                                            stringResource(R.string.fin_set_usage_reset),
                                            color = p.inkSecondary,
                                            fontSize = 11.5.sp,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { showClearUsageConfirm = true }
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(p.surfaceMuted)
                                            .padding(10.dp),
                                    ) {
                                        Text(stringResource(R.string.fin_set_usage_today), color = p.inkMuted, fontSize = 11.sp)
                                        Text(
                                            stringResource(R.string.fin_set_usage_calls, aiUsageSummary.todayCalls),
                                            color = p.ink,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                        Text(
                                            com.bx.xiutanmu.core.ai.AiUsageTracker.formatTokenCount(aiUsageSummary.todayTokens, aiUsageSummary.todayEstimated) + " tok",
                                            color = p.inkSecondary,
                                            fontSize = 11.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                    }
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(p.surfaceMuted)
                                            .padding(10.dp),
                                    ) {
                                        Text(stringResource(R.string.fin_set_usage_month), color = p.inkMuted, fontSize = 11.sp)
                                        Text(
                                            stringResource(R.string.fin_set_usage_calls, aiUsageSummary.monthCalls),
                                            color = p.ink,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                        Text(
                                            com.bx.xiutanmu.core.ai.AiUsageTracker.formatTokenCount(aiUsageSummary.monthTokens, aiUsageSummary.monthEstimated) + " tok",
                                            color = p.inkSecondary,
                                            fontSize = 11.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                        )
                                    }
                                }
                                if (aiUsageSummary.byModel.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        aiUsageSummary.byModel.take(5).forEach { m ->
                                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    m.model,
                                                    color = p.inkSecondary,
                                                    fontSize = 11.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                Text(
                                                    stringResource(R.string.fin_set_usage_model_stat, m.calls, com.bx.xiutanmu.core.ai.AiUsageTracker.formatTokenCount(m.totalTokens, m.hasEstimated)),
                                                    color = p.inkMuted,
                                                    fontSize = 11.sp,
                                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(28.dp))
                }
            }
            }
        }

        if (showAiAssistant) {
            AiAssistantOverlay(
                container = container,
                controller = controller,
                onSwitchToBrowse = onSwitchToBrowse,
                onOpenSettings = { showSettings = true },
                onOpenMemories = { showAiMemory = true },
                onClose = { showAiAssistant = false },
            )
        }

        if (showAiMemory) {
            AiMemoryOverlay(
                container = container,
                onClose = { showAiMemory = false },
            )
        }

        if (showVault) {
            com.bx.xiutanmu.ui.vault.VaultOverlay(
                container = container,
                onClose = { showVault = false },
            )
        }

        if (showPluginCenter) {
            PluginCenterOverlay(
                container = container,
                onOpenStorageAudit = {
                    showPluginCenter = false
                    showStorageAudit = true
                },
                onOpenSettings = {
                    showPluginCenter = false
                    showSettings = true
                },
                onClose = { showPluginCenter = false },
            )
        }

        if (showClearUsageConfirm) {
            XiuBottomSheet(onDismiss = { showClearUsageConfirm = false }, title = stringResource(R.string.fin_set_usage_clear_title)) {
                Text(stringResource(R.string.fin_set_usage_clear_desc), color = p.inkSecondary, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.fin_cancel), modifier = Modifier.weight(1f)) { showClearUsageConfirm = false }
                    PillButton(stringResource(R.string.fin_set_usage_clear_confirm), filled = true, modifier = Modifier.weight(1f)) {
                        container.appScope.launch { container.aiUsage.clearAll() }
                        showClearUsageConfirm = false
                        context.toast(context.getString(R.string.fin_set_usage_cleared))
                    }
                }
            }
        }

        if (showSmartFolderRulesSheet) {
        com.bx.xiutanmu.ui.common.SmartFolderRulesSheet(
            container = container,
            customStorageLabel = customStorageLabel,
            onPickStorageDir = { pickStorageDir.launch(null) },
            onDismiss = { showSmartFolderRulesSheet = false },
        )
    }

    if (showChangelog) {
            ChangelogOverlay(onClose = { showChangelog = false })
        }

        if (showStorageAudit) {
            StorageAuditOverlay(
                container = container,
                onClose = { showStorageAudit = false },
            )
        }

        if (showUserGuide) {
            UserGuideOverlay(
                container = container,
                onClose = { showUserGuide = false },
                onGoBrowse = onSwitchToBrowse,
                onGoLibrary = onJumpLibraryFavorites,
                onOpenUrl = { url -> onOpenInBrowser(url) },
                onOpenSettings = { showSettings = true },
            )
        }
    }

    // 黑白域名管理弹窗
    if (showDomainManager) {
        var hostInput by remember { mutableStateOf("") }
        XiuDialog(onDismiss = { showDomainManager = false }, title = stringResource(R.string.fin_set_domain_title)) {
            XiuTextField(hostInput, { hostInput = it }, stringResource(R.string.fin_set_domain_hint))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.fin_set_domain_allow_btn), filled = true) {
                    container.appScope.launch { container.adBlocker.addAllowedHost(hostInput) }
                    hostInput = ""
                }
                PillButton(stringResource(R.string.fin_set_domain_block_btn)) {
                    container.appScope.launch { container.adBlocker.addUserBlockHost(hostInput) }
                    hostInput = ""
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.fin_set_domain_allowed, allowedHosts.size), color = p.inkSecondary, fontSize = 12.sp)
                allowedHosts.sorted().forEach { h ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(h, color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.fin_remove), color = p.inkSecondary, fontSize = 12.sp, modifier = Modifier.clickable {
                            container.appScope.launch { container.adBlocker.removeAllowedHost(h) }
                        }.padding(6.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.fin_set_domain_blocked, userBlockHosts.size), color = p.inkSecondary, fontSize = 12.sp)
                userBlockHosts.sorted().forEach { h ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(h, color = p.ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.fin_remove), color = p.inkSecondary, fontSize = 12.sp, modifier = Modifier.clickable {
                            container.appScope.launch { container.adBlocker.removeUserBlockHost(h) }
                        }.padding(6.dp))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton(stringResource(R.string.fin_close), filled = true) { showDomainManager = false }
            }
        }
    }

    // 作者主页批量查看作品（短链 302 预解析 + 抖音桌面版改写 + 通道 A 统一可勾选弹窗）
    if (showAuthorBatch) {
        var works by remember { mutableStateOf<List<AuthorWorkItem>>(emptyList()) }
        var showBatchList by remember { mutableStateOf(false) }
        var authorUrl by remember { mutableStateOf("") }
        var resolvedUrl by remember { mutableStateOf("") }
        var nextPageStart by remember { mutableStateOf(1) }
        var fetching by remember { mutableStateOf(false) }
        var statusHint by remember { mutableStateOf("") }

        fun fetchBatch(loadMore: Boolean) {
            val cleaned = AuthorFeedFetcher.cleanSharedUrl(authorUrl)
            if (cleaned == null) {
                context.toast(context.getString(R.string.fin_mine_invalid_link))
                return
            }
            authorUrl = cleaned
            fetching = true
            statusHint = context.getString(R.string.fin_mine_resolving)
            container.appScope.launch(Dispatchers.IO) {
                val resolved = if (loadMore && resolvedUrl.isNotBlank()) {
                    ResolvedLink(resolvedUrl, 200)
                } else {
                    AuthorFeedFetcher.resolveShortUrlWithInfo(container.http, cleaned)
                }
                val normalized = AuthorFeedFetcher.normalizeAuthorUrl(resolved.finalUrl)
                resolvedUrl = normalized
                if (AuthorFeedFetcher.isDouyinUserPage(normalized)) {
                    statusHint = context.getString(R.string.fin_mine_douyin_channel_b)
                    fetching = false
                    return@launch
                }
                val start = if (loadMore) nextPageStart else 1
                val end = start + 24
                val res = AuthorFeedFetcher.fetchViaChannelA(context, normalized, start, end)
                val list = res.getOrDefault(emptyList())
                if (list.isNotEmpty()) {
                    works = if (loadMore) (works + list).distinctBy { it.id } else list
                    nextPageStart = end + 1
                    statusHint = context.getString(R.string.fin_mine_channel_a_ok, works.size)
                    showBatchList = true
                } else {
                    val userErr = ErrorFormatter.toUserMessage(res.exceptionOrNull()?.message ?: resolved.error)
                    statusHint = context.getString(R.string.fin_mine_channel_a_fallback, userErr)
                }
                fetching = false
            }
        }

        if (showBatchList && works.isNotEmpty()) {
            BatchWorksDialog(
                title = stringResource(R.string.fin_mine_author_works, works.size),
                items = works,
                http = container.http,
                referer = resolvedUrl.ifBlank { authorUrl },
                onDismiss = {
                    showBatchList = false
                    showAuthorBatch = false
                },
                onOpenItem = { w ->
                    showBatchList = false
                    showAuthorBatch = false
                    onOpenInBrowser(w.url)
                },
                onLoadMore = { fetchBatch(true) },
                loadingMore = fetching,
                onDownloadSelected = { chosen ->
                    showBatchList = false
                    showAuthorBatch = false
                    context.toast(context.getString(R.string.fin_mine_batch_queue_start, chosen.size))
                    val ua = controller.currentUserAgent()
                    container.appScope.launch(Dispatchers.IO) {
                        var okCount = 0
                        chosen.forEachIndexed { idx, w ->
                            if (idx > 0) delay(1_000L)
                            val direct = YtDlpBridge.resolveDirectMedia(context, w.url, audioOnly = false).getOrNull()
                            if (direct != null) {
                                val fileName = TitleCleaner.toFileName(w.title.ifBlank { direct.title }, "mp4", "${w.id}.mp4")
                                val ref = if (w.url.contains("douyin.com", true)) "https://www.douyin.com/" else w.url
                                val headers = container.webHeaders.forUrl(direct.directUrl, ref).toMutableMap().apply {
                                    put("User-Agent", ua)
                                }
                                container.downloads.enqueue(
                                    DownloadRequest(
                                        url = direct.directUrl,
                                        fileName = fileName,
                                        mimeType = direct.mimeType,
                                        kind = MediaKind.VIDEO,
                                        referer = ref,
                                        coverUrl = w.coverUrl ?: direct.coverUrl,
                                        headers = headers,
                                    ),
                                )
                                okCount++
                            } else {
                                val fallback = controller.resolvePlayableStreamInSession(w.url, timeoutMs = 10_000L)
                                if (fallback != null) {
                                    val (streamUrl, streamCover) = fallback
                                    val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
                                    val fileName = TitleCleaner.toFileName(
                                        w.title,
                                        if (isHls) "m3u8" else "mp4",
                                        "${w.id}.mp4",
                                    )
                                    val ref = if (w.url.contains("douyin.com", true)) "https://www.douyin.com/" else w.url
                                    val headers = container.webHeaders.forUrl(streamUrl, ref).toMutableMap().apply {
                                        put("User-Agent", ua)
                                    }
                                    container.downloads.enqueue(
                                        DownloadRequest(
                                            url = streamUrl,
                                            fileName = fileName,
                                            mimeType = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
                                            kind = MediaKind.VIDEO,
                                            referer = ref,
                                            coverUrl = w.coverUrl ?: streamCover,
                                            headers = headers,
                                        ),
                                    )
                                    okCount++
                                }
                            }
                        }
                        context.toastOnMain(
                            if (okCount > 0) context.getString(R.string.fin_mine_batch_queue_ok, okCount, chosen.size)
                            else context.getString(R.string.fin_mine_batch_queue_fail),
                        )
                    }
                },
            )
        } else {
            XiuBottomSheet(onDismiss = { showAuthorBatch = false }, title = stringResource(R.string.mine_author_batch)) {
                XiuTextField(authorUrl, { authorUrl = it }, stringResource(R.string.author_url_hint))
                if (statusHint.isNotEmpty()) {
                    Text(statusHint, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                    Spacer(Modifier.height(8.dp))
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(
                        if (fetching) stringResource(R.string.author_fetching) else stringResource(R.string.author_fetch_first),
                        filled = true,
                        enabled = !fetching,
                    ) { fetchBatch(false) }
                    PillButton(stringResource(R.string.author_open_browser), outlined = true) {
                        val raw = AuthorFeedFetcher.cleanSharedUrl(authorUrl)
                            ?: resolvedUrl.takeIf { it.startsWith("http") }
                        if (raw == null) {
                            context.toast("Invalid link")
                        } else {
                            showAuthorBatch = false
                            onOpenInBrowser(AuthorFeedFetcher.normalizeAuthorUrl(raw))
                        }
                    }
                    if (works.isNotEmpty()) {
                        PillButton(stringResource(R.string.author_view_list, works.size)) { showBatchList = true }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PillButton(stringResource(R.string.action_close), textOnly = true) { showAuthorBatch = false }
                }
            }
        }
    }

    if (showHistory) {
        XiuBottomSheet(onDismiss = { showHistory = false }, title = "${stringResource(R.string.mine_history)} (${history.size})") {
            if (history.isEmpty()) {
                Text(stringResource(R.string.mine_no_history), color = p.inkSecondary, fontSize = 13.sp)
            } else {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                    history.take(30).forEach { rec ->
                        SheetAction(stripMediaExtension(rec.fileName)) {
                            showHistory = false
                            onPlayItem(rec)
                        }
                    }
                }
            }
            SheetAction(stringResource(R.string.action_close), secondary = true) { showHistory = false }
        }
    }

    if (showBookmarkSheet) {
        XiuBottomSheet(onDismiss = { showBookmarkSheet = false }, title = stringResource(R.string.mine_bookmarks_json)) {
            SheetAction(stringResource(R.string.mine_export_bookmarks)) {
                showBookmarkSheet = false
                val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportBookmarks.launch("siftkeep-bookmarks-$date.json")
            }
            SheetAction(stringResource(R.string.mine_import_bookmarks)) {
                showBookmarkSheet = false
                importBookmarks.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            Text(
                stringResource(R.string.mine_bookmarks_backup_hint),
                color = p.inkMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
            )
            SheetAction(stringResource(R.string.action_cancel), secondary = true) { showBookmarkSheet = false }
        }
    }

    if (showReadingRulesSheet) {
        val savedToast = stringResource(R.string.v12_rules_saved_toast)
        val deletedToast = stringResource(R.string.v12_rules_deleted_toast)
        XiuBottomSheet(
            onDismiss = { showReadingRulesSheet = false },
            title = stringResource(R.string.v12_rules_sheet_title),
        ) {
            Text(
                stringResource(R.string.v12_rules_sheet_hint),
                color = p.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.v12_rules_sec_auto_append),
                    color = p.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                if (readingAutoRules.isEmpty()) {
                    Text(
                        stringResource(R.string.v12_rules_auto_empty),
                        color = p.inkMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                } else {
                    readingAutoRules.forEach { rule ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Control))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    rule.displayTitle,
                                    color = p.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (rule.host.isNotBlank()) {
                                    Text(
                                        rule.host,
                                        color = p.inkMuted,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            PillButton(
                                stringResource(if (rule.autoAppendEnabled) R.string.v12_rules_status_on else R.string.v12_rules_status_off),
                                filled = rule.autoAppendEnabled,
                            ) {
                                val next = !rule.autoAppendEnabled
                                com.bx.xiutanmu.core.storage.ReadingRulesStore.setAutoAppend(context, rule, next)
                                readingAutoRules = com.bx.xiutanmu.core.storage.ReadingRuleLogic.toggleRule(readingAutoRules, rule.bookKey, next)
                            }
                            Spacer(Modifier.width(4.dp))
                            PillButton(stringResource(R.string.fin_remove), textOnly = true) {
                                com.bx.xiutanmu.core.storage.ReadingRulesStore.deleteAutoAppendRule(context, rule)
                                readingAutoRules = com.bx.xiutanmu.core.storage.ReadingRuleLogic.deleteRule(readingAutoRules, rule.bookKey)
                                context.toast(deletedToast)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.v12_rules_sec_folder),
                        color = p.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(stringResource(R.string.v12_rules_add_btn)) {
                        editingRuleSource = null
                        showAddGeneralRuleDialog = true
                    }
                }
                if (smartFolderRules.isEmpty()) {
                    Text(
                        stringResource(R.string.v12_rules_folder_empty),
                        color = p.inkMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                } else {
                    smartFolderRules.forEach { rule ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Control))
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    rule.sourceLabel.ifBlank { rule.sourceKey },
                                    color = p.ink,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    rule.targetSubfolder,
                                    color = p.inkMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            PillButton(stringResource(R.string.v12_rules_edit)) {
                                editingRuleSource = rule
                                showAddGeneralRuleDialog = true
                            }
                            Spacer(Modifier.width(4.dp))
                            PillButton(stringResource(R.string.fin_remove), textOnly = true) {
                                container.appScope.launch(Dispatchers.IO) {
                                    container.database.folderRuleDao().deleteBySourceKey(rule.sourceKey)
                                }
                                context.toast(deletedToast)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.v13_rules_export_tpl), modifier = Modifier.weight(1f)) {
                    val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                    exportRuleTemplate.launch("Siftkeep-Rules-$date.json")
                }
                PillButton(stringResource(R.string.v13_rules_import_tpl), modifier = Modifier.weight(1f)) {
                    importRuleTemplate.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            }
            Spacer(Modifier.height(8.dp))
            SheetAction(stringResource(R.string.action_close), secondary = true) { showReadingRulesSheet = false }
        }
    }

    if (showAddGeneralRuleDialog) {
        val editing = editingRuleSource
        var hostInput by remember(editing) { mutableStateOf(editing?.sourceKey.orEmpty()) }
        var pathInput by remember(editing) { mutableStateOf(editing?.targetSubfolder.orEmpty()) }
        val savedToast = stringResource(R.string.v12_rules_saved_toast)
        XiuDialog(
            onDismiss = { showAddGeneralRuleDialog = false },
            title = stringResource(R.string.v12_rules_add_title),
        ) {
            XiuTextField(hostInput, { hostInput = it }, stringResource(R.string.v12_rules_host_hint))
            Spacer(Modifier.height(8.dp))
            XiuTextField(pathInput, { pathInput = it }, stringResource(R.string.v12_rules_path_hint))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) {
                    showAddGeneralRuleDialog = false
                }
                PillButton(stringResource(R.string.action_save), filled = true) {
                    val normSource = com.bx.xiutanmu.core.storage.ReadingRuleLogic.normalizeSourceOrHost(hostInput)
                    val normPath = com.bx.xiutanmu.core.storage.ReadingRuleLogic.normalizeSubfolder(pathInput)
                    if (normSource.isNotEmpty() && normPath.isNotEmpty()) {
                        container.appScope.launch(Dispatchers.IO) {
                            container.database.folderRuleDao().upsert(
                                com.bx.xiutanmu.core.database.FolderRuleEntity(
                                    sourceKey = normSource,
                                    sourceLabel = editing?.sourceLabel?.takeIf { it.isNotBlank() } ?: normSource,
                                    strategy = "SOURCE_FOLDER",
                                    targetSubfolder = normPath,
                                    updatedAt = System.currentTimeMillis(),
                                ),
                            )
                        }
                        showAddGeneralRuleDialog = false
                        context.toast(savedToast)
                    }
                }
            }
        }
    }

    if (showBackupSheet) {
        XiuBottomSheet(onDismiss = { showBackupSheet = false }, title = stringResource(R.string.fin_mine_backup_sheet_title)) {
            Text(
                stringResource(R.string.v11_skvault_sheet_desc),
                color = p.inkSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Spacer(Modifier.height(6.dp))
            SheetAction(stringResource(R.string.v11_skvault_export_btn)) {
                showBackupSheet = false
                val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                exportLocalBackup.launch("Siftkeep-Backup-$date.skvault")
            }
            SheetAction(stringResource(R.string.v11_skvault_restore_btn)) {
                showBackupSheet = false
                pickLocalBackupRestore.launch(arrayOf("*/*"))
            }
            SheetAction(stringResource(R.string.action_cancel), secondary = true) { showBackupSheet = false }
        }
    }

    pendingSkVaultSummary?.let { summary ->
        val rawBytes = pendingRestoreBytes
        XiuDialog(
            onDismiss = {
                pendingSkVaultSummary = null
                pendingRestoreBytes = null
            },
            title = stringResource(R.string.v11_skvault_restore_title),
        ) {
            Text(
                stringResource(
                    R.string.v11_skvault_restore_desc,
                    summary.schemaVersion,
                    summary.recordCount,
                    summary.ruleCount,
                    summary.knowledgeCount,
                    summary.prefCount,
                ),
                color = p.inkSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) {
                    pendingSkVaultSummary = null
                    pendingRestoreBytes = null
                }
                PillButton(stringResource(R.string.fin_mine_restore_confirm), filled = true) {
                    val bytesToUse = rawBytes
                    pendingSkVaultSummary = null
                    pendingRestoreBytes = null
                    if (bytesToUse != null) {
                        container.appScope.launch(Dispatchers.IO) {
                            com.bx.xiutanmu.core.backup.SkVaultBackupManager.restoreSkVault(context, container, bytesToUse).fold(
                                onSuccess = { res ->
                                    context.toastOnMain(
                                        context.getString(
                                            R.string.v11_skvault_restore_result,
                                            res.restoredRecords,
                                            res.updatedRecords,
                                            res.restoredRules,
                                            res.restoredProgressCount,
                                        ),
                                    )
                                },
                                onFailure = { e -> context.toastOnMain(context.getString(R.string.fin_mine_restore_fail, e.message.orEmpty())) },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingRestoreSummary?.let { summary ->
        val rawBytes = pendingRestoreBytes
        XiuDialog(
            onDismiss = {
                pendingRestoreSummary = null
                pendingRestoreBytes = null
            },
            title = stringResource(R.string.fin_mine_restore_title),
        ) {
            Text(
                stringResource(
                    R.string.fin_mine_restore_desc,
                    summary.libraryCount,
                    summary.playlistCount,
                    summary.memoryCount,
                    summary.bookmarkCount,
                    summary.activityCount,
                ),
                color = p.inkSecondary,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) {
                    pendingRestoreSummary = null
                    pendingRestoreBytes = null
                }
                PillButton(stringResource(R.string.fin_mine_restore_confirm), filled = true) {
                    val bytesToUse = rawBytes
                    pendingRestoreSummary = null
                    pendingRestoreBytes = null
                    if (bytesToUse != null) {
                        container.appScope.launch(Dispatchers.IO) {
                            com.bx.xiutanmu.core.backup.LocalBackupEngine.restoreBackupZip(container, bytesToUse).fold(
                                onSuccess = { context.toastOnMain(context.getString(R.string.fin_mine_restore_ok)) },
                                onFailure = { e -> context.toastOnMain(context.getString(R.string.fin_mine_restore_fail, e.message.orEmpty())) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showFeedback) {
        XiuDialog(onDismiss = { showFeedback = false }, title = stringResource(R.string.mine_feedback)) {
            Text(stringResource(R.string.feedback_hint), color = p.inkSecondary, fontSize = 11.sp)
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
                PillButton(stringResource(R.string.feedback_copy), filled = true, modifier = Modifier.weight(1f)) {
                    clipboard.setText(AnnotatedString(feedbackText))
                    context.toast("Copied")
                }
                PillButton(stringResource(R.string.feedback_email)) {
                    val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$FEEDBACK_EMAIL")).apply {
                        putExtra(Intent.EXTRA_SUBJECT, "Siftkeep ${BuildConfig.VERSION_NAME} Feedback")
                        putExtra(Intent.EXTRA_TEXT, feedbackText)
                    }
                    runCatching { context.startActivity(Intent.createChooser(mail, "Email")) }
                        .onFailure { context.toast("No email app found") }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (BuildConfig.REPO_URL.startsWith("http")) {
                    stringResource(R.string.feedback_github_hint)
                } else {
                    stringResource(R.string.fin_mine_feedback_email_note, FEEDBACK_EMAIL)
                },
                color = p.inkSecondary,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }

    if (brokenLibraryIds.isNotEmpty()) {
        val removedToast = stringResource(R.string.library_removed_toast)
        XiuDialog(onDismiss = { brokenLibraryIds = emptyList() }, title = stringResource(R.string.mine_library_check)) {
            Text(stringResource(R.string.library_missing_banner, brokenLibraryIds.size), color = p.inkSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.action_cancel), textOnly = true) { brokenLibraryIds = emptyList() }
                PillButton(stringResource(R.string.library_clean_missing), filled = true) {
                    container.downloads.removeRecords(brokenLibraryIds)
                    brokenLibraryIds = emptyList()
                    context.toast(removedToast)
                }
            }
        }
    }

    if (showThemeSheet) {
        XiuBottomSheet(onDismiss = { showThemeSheet = false }, title = stringResource(R.string.mine_theme_setting)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    val label = when (m) {
                        ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                        ThemeMode.PAPER -> stringResource(R.string.theme_chalk)
                        ThemeMode.DARKROOM -> stringResource(R.string.theme_obsidian)
                    }
                    PillButton(label, filled = m == themeMode, modifier = Modifier.weight(1f)) {
                        container.appScope.launch { container.settings.setThemeMode(m) }
                        showThemeSheet = false
                    }
                }
            }
        }
    }

    if (showAbout) {
        var complianceExpanded by remember { mutableStateOf(false) }
        XiuBottomSheet(onDismiss = { showAbout = false }, title = null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(bottom = 24.dp),
            ) {
                Spacer(Modifier.height(6.dp))
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_brand_logo),
                        contentDescription = "Siftkeep",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(72.dp).clip(RoundedCornerShape(20.dp)),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        stringResource(R.string.about_brand_display),
                        color = p.ink,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Version ${SiftkeepToolExecutor.formatAppVersion(BuildConfig.VERSION_NAME, BuildConfig.IS_FULL)}",
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.height(18.dp))
                // 基础信息独立卡片（宽松间距）
                Column(
                    Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                        Text(stringResource(R.string.about_privacy), color = p.inkSecondary, fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.about_privacy_full),
                            color = p.ink,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                    HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                    AboutInfoRow(stringResource(R.string.about_license), "GPL-3.0")
                    HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                    AboutInfoRow(stringResource(R.string.about_engine), "yt-dlp · FFmpeg")
                    HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                    AboutInfoRow(stringResource(R.string.about_repo_support), stringResource(R.string.about_repo_placeholder))
                    if (BuildConfig.FEEDBACK_EMAIL.isNotBlank()) {
                        HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                        AboutInfoRow(stringResource(R.string.feedback_email), BuildConfig.FEEDBACK_EMAIL)
                    }
                }
                Spacer(Modifier.height(10.dp))
                // 合规声明与责任边界：默认折叠，展开后完整滚动至第 1–8 条
                Column(
                    Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { complianceExpanded = !complianceExpanded }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(if (complianceExpanded) R.string.fin_mine_compliance_open else R.string.fin_mine_compliance_closed),
                            color = p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(if (complianceExpanded) R.string.fin_collapse else R.string.fin_expand),
                            color = p.inkSecondary,
                            fontSize = 11.5.sp,
                        )
                    }
                    if (complianceExpanded) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ComplianceNotices.localizedShortSummary().lines().forEach { line ->
                                Text(
                                    line,
                                    color = p.inkSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 19.sp,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                PillButton(
                    text = stringResource(R.string.action_close),
                    filled = true,
                    modifier = Modifier.fillMaxWidth(),
                ) { showAbout = false }
            }
        }
    }

    if (showDailyEcho) {
        DailyEchoOverlay(
            container = container,
            companionDays = guardDays,
            onPlayItem = { rec ->
                showDailyEcho = false
                onPlayItem(rec)
            },
            onClose = { showDailyEcho = false },
        )
    }
}

@Composable
private fun StatusTileCard(
    title: String,
    value: String,
    subtitle: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val view = LocalView.current
    Column(
        modifier = modifier
            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 3.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable {
                SiftkeepHaptics.tick(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            color = p.inkSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            color = if (active) p.ink else p.inkSecondary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            color = p.inkMuted,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AboutInfoRow(label: String, value: String) {
    val p = Xiu.palette
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = p.inkSecondary,
            fontSize = 12.sp,
            modifier = Modifier.widthIn(min = 64.dp, max = 148.dp),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            color = p.ink,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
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
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = p.ink, fontSize = 13.sp)
            Text(subtitle, color = p.inkSecondary, fontSize = 11.sp)
        }
        XiuSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

@Composable
private fun MineGroupCard(title: String, content: @Composable () -> Unit) {
    val p = Xiu.palette
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = p.inkSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 4.dp)
                .padding(horizontal = 18.dp, vertical = 6.dp),
        ) {
            content()
        }
    }
}

/** 统一圆角玻璃小底衬：浅色用淡冰蓝微白高光提升对比度，深色用低透明深灰玻璃底 */
@Composable
private fun MineGlassIconBadge(
    @androidx.annotation.DrawableRes icon: Int,
    hasOwnTile: Boolean = false,
) {
    val p = Xiu.palette
    val tileShape = RoundedCornerShape(9.dp)
    val tileBg = if (p.isDark) Color(0xFF1F2735).copy(alpha = 0.82f) else Color(0xFFEEF5FD)
    val tileBorder = if (p.isDark) Color.White.copy(alpha = 0.10f) else Color(0xFFD5E4F6)
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(tileShape)
            .background(if (hasOwnTile && !p.isDark) Color.Transparent else tileBg)
            .border(if (hasOwnTile && !p.isDark) 0.dp else 0.75.dp, if (hasOwnTile && !p.isDark) Color.Transparent else tileBorder, tileShape),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(if (hasOwnTile) 28.dp else 21.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
    }
}

@Composable
private fun MineIconRow(
    @androidx.annotation.DrawableRes icon: Int,
    title: String,
    trailing: String,
    fullColor: Boolean = false,
    hasOwnTile: Boolean = false,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val view = LocalView.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clickable {
                SiftkeepHaptics.tick(view)
                onClick()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (fullColor) {
            MineGlassIconBadge(icon = icon, hasOwnTile = hasOwnTile)
            Spacer(Modifier.width(12.dp))
        } else {
            XiuIcon(icon, size = 20.dp, tint = p.inkSecondary, contentDescription = null)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            title,
            color = p.ink,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (trailing.isNotEmpty()) {
            Text(
                trailing,
                color = p.inkSecondary,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.width(6.dp))
        }
        Text("›", color = p.ink.copy(alpha = 0.35f), fontSize = 14.sp)
    }
}

@Composable
private fun StatCell(value: String, label: String, onClick: () -> Unit) {
    val p = Xiu.palette
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            value,
            color = p.ink,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Spacer(Modifier.height(2.dp))
        Text(label, color = p.inkSecondary, fontSize = 11.sp)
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
