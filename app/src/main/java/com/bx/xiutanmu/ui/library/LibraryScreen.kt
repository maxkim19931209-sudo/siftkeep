package com.bx.xiutanmu.ui.library

import android.app.Activity
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.draw.alpha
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibraryFilter(val labelRes: Int, val fallbackLabel: String = "") {
    ALL(R.string.library_filter_all),
    VIDEO(R.string.library_filter_video),
    AUDIO(R.string.library_filter_audio),
    BOOK(R.string.library_filter_book),
    IMAGE(R.string.fin_lib_filter_image),
    DOC_NOTE(R.string.fin_lib_filter_doc_note),
    INSTALLER(R.string.library_filter_installer),
    FAVORITE(R.string.library_filter_fav),
}

enum class LibrarySort(val labelRes: Int) {
    TIME(R.string.library_sort_time),
    NAME(R.string.library_sort_name),
    DURATION(R.string.library_sort_duration),
    SIZE(R.string.library_sort_size),
}

/** 「库」多视角切换：按类型 / 按文件夹 / 按来源 / 按时间 */
enum class LibraryPerspective(@androidx.annotation.StringRes val labelRes: Int) {
    TYPE(R.string.sf_view_all_type),
    FOLDER(R.string.sf_view_folder),
    SOURCE(R.string.sf_view_source),
    TIME(R.string.sf_view_time),
}

/** 展示标题时剥离常见媒体文件扩展名（不改磁盘原文件名） */
internal fun stripMediaExtension(name: String): String {
    return name.replace(Regex("""(?i)\.(mp4|m4a|mp3|ts|webm|mkv|flv|aac|wav|ogg|mov|m3u8)$"""), "")
}

/** 合规标签规范化：剥离历史残留的「下载」后缀（如「抖音下载」→「抖音」） */
internal fun normalizeComplianceTag(tag: String): String {
    val t = tag.trim()
    if (t.isEmpty()) return ""
    return t.replace("下载", "").trim().ifEmpty { t }
}

/**
 * 「库」Tab（0.6.5 资产视图）：
 * 缩略图网格 + 顶部搜索 + 固定 5 项筛选（全部/视频/音频/收藏/标签抽屉）+ 排序 + 长按多选批量操作。
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    bottomReserve: Dp,
    initialFilter: LibraryFilter = LibraryFilter.ALL,
    processBadge: Int = 0,
    onOpenProcess: () -> Unit = {},
    onGoBrowse: () -> Unit = {},
    onPlayItem: (DownloadEntity) -> Unit = {},
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val uiScope = rememberCoroutineScope()
    val storageGate = rememberStorageGate()
    var pendingImportUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var showSafGuide by remember { mutableStateOf(false) }
    var safGuideSkippedThisSession by rememberSaveable { mutableStateOf(false) }
    var pendingUnknownSources by remember { mutableStateOf<List<com.bx.xiutanmu.core.storage.DetectedSource>>(emptyList()) }

    fun executePendingImport(uris: List<Uri>) {
        if (uris.isEmpty()) return
        uiScope.launch {
            val list = container.downloads.importLocalMedia(uris, fromSystemShare = false)
            val hasSaf = container.smartFolders.getActiveSafTreeUri() != null
            val msg = when {
                list.isEmpty() -> context.getString(R.string.fin_lib_import_failed)
                hasSaf -> context.getString(R.string.sf_imported_organized_toast, list.size)
                else -> context.getString(R.string.fin_lib_imported_count, list.size)
            }
            context.toast(msg)
        }
    }

    fun inspectAndRunImport(uris: List<Uri>) {
        if (uris.isEmpty()) return
        uiScope.launch {
            val unknown = container.smartFolders.findUnknownSources(uris, fromSystemShare = false)
            if (unknown.isNotEmpty()) {
                pendingImportUris = uris
                pendingUnknownSources = unknown
            } else {
                pendingImportUris = emptyList()
                executePendingImport(uris)
            }
        }
    }

    val pickSafRootLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        showSafGuide = false
        val urisToProcess = pendingImportUris
        if (uri != null) {
            runCatching {
                val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
                val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
                val label = docId.substringAfterLast(':', docId).substringAfterLast('/', docId)
                    .ifBlank { context.getString(R.string.fin_mine_custom_dir) }
                uiScope.launch {
                    container.settings.setCustomStorage(uri.toString(), label)
                    context.toast(context.getString(R.string.fin_mine_storage_set, label))
                    if (urisToProcess.isNotEmpty()) inspectAndRunImport(urisToProcess)
                }
            }.onFailure {
                context.toast(context.getString(R.string.fin_mine_storage_failed, it.message.orEmpty()))
                if (urisToProcess.isNotEmpty()) inspectAndRunImport(urisToProcess)
            }
        } else {
            safGuideSkippedThisSession = true
            if (urisToProcess.isNotEmpty()) inspectAndRunImport(urisToProcess)
        }
    }

    val importLocalLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uiScope.launch {
            val activeSaf = container.smartFolders.getActiveSafTreeUri()
            if (activeSaf == null && !safGuideSkippedThisSession) {
                pendingImportUris = uris
                showSafGuide = true
            } else {
                inspectAndRunImport(uris)
            }
        }
    }

    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val knowledgeList by container.database.mediaKnowledgeDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val knowledgeMap = remember(knowledgeList) { knowledgeList.associateBy { it.downloadId } }
    val playlists by container.playlists.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    val playlistAllItems by container.playlists.allItems.collectAsStateWithLifecycle(initialValue = emptyList())
    val doneItems = remember(records) {
        records.filter {
            it.status == DownloadStatus.DONE &&
                it.deletedAtMs == 0L &&
                !com.bx.xiutanmu.core.storage.SidecarMetadataWriter.isSidecarFileName(it.fileName)
        }
    }
    val trashedItems by container.downloads.trashedRecords.collectAsStateWithLifecycle(initialValue = emptyList())
    var showTrashSheet by remember { mutableStateOf(false) }
    var confirmEmptyTrash by remember { mutableStateOf(false) }
    var undoTrashIds by remember { mutableStateOf<List<Long>>(emptyList()) }
    LaunchedEffect(undoTrashIds) {
        if (undoTrashIds.isNotEmpty()) {
            kotlinx.coroutines.delay(6000L)
            undoTrashIds = emptyList()
        }
    }
    val tagCounts = remember(doneItems) {
        doneItems
            .map { normalizeComplianceTag(it.tag) }
            .filter { it.isNotBlank() }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    }

    var query by rememberSaveable { mutableStateOf("") }
    var ftsMatchedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    LaunchedEffect(query) {
        ftsMatchedIds = if (query.isBlank()) emptySet() else container.downloads.searchFullTextIds(query)
    }
    var filter by rememberSaveable(initialFilter) { mutableStateOf(initialFilter) }
    var perspective by rememberSaveable { mutableStateOf(LibraryPerspective.TYPE) }
    var selectedFolderGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSourceGroup by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.TIME) }
    val smartFolderRules by container.smartFolders.rules.collectAsStateWithLifecycle(initialValue = emptyList())
    val ruleLabelBySource = remember(smartFolderRules) { smartFolderRules.associate { it.sourceKey to it.sourceLabel } }
    val legacyGroupLabel = stringResource(R.string.sf_legacy_group)
    val isEnglishUi = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
    val folderGroups = remember(doneItems, legacyGroupLabel) {
        doneItems
            .groupingBy { com.bx.xiutanmu.core.storage.SmartFolderEngine.displayFolderGroup(it.folderPath, legacyGroupLabel) }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.key != legacyGroupLabel }.thenByDescending { it.value }.thenBy { it.key })
    }
    val sourceGroups = remember(doneItems, ruleLabelBySource, isEnglishUi, legacyGroupLabel) {
        doneItems
            .groupingBy { rec ->
                com.bx.xiutanmu.core.storage.SmartFolderEngine.displaySourceGroup(
                    sourceKey = rec.sourceKey,
                    knownRuleLabel = ruleLabelBySource[rec.sourceKey],
                    isEnglish = isEnglishUi,
                    legacyLabel = legacyGroupLabel,
                )
            }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.key != legacyGroupLabel }.thenByDescending { it.value }.thenBy { it.key })
    }
    val viewMode by container.settings.libraryViewMode.collectAsStateWithLifecycle(initialValue = "grid")
    var showSortSheet by remember { mutableStateOf(false) }
    var showTagsSheet by remember { mutableStateOf(false) }
    var showAddMenuSheet by remember { mutableStateOf(false) }
    var showPlaylistsSheet by remember { mutableStateOf(false) }
    var addToPlaylistIds by remember { mutableStateOf<List<Long>?>(null) }
    var confirmDeleteNote by remember { mutableStateOf<DownloadEntity?>(null) }
    var showNoteEditor by remember { mutableStateOf(false) }
    var editingNoteId by remember { mutableStateOf(0L) }
    var noteTitleDraft by remember { mutableStateOf("") }
    var noteBodyDraft by remember { mutableStateOf("") }
    var viewingNoteItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var viewingTextBookItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var viewingPdfItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var viewingDocxItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var viewingImageItem by remember { mutableStateOf<DownloadEntity?>(null) }

    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var manualMultiSelect by remember { mutableStateOf(false) }
    val multiSelect = manualMultiSelect || selectedIds.isNotEmpty()

    var actionItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var confirmVaultMoveItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var stepCardTarget by remember { mutableStateOf<DownloadEntity?>(null) }
    var showSynthesisSheet by remember { mutableStateOf(false) }
    var tagDialogIds by remember { mutableStateOf<List<Long>?>(null) }
    var missingRecord by remember { mutableStateOf<DownloadEntity?>(null) }
    var inTrashPromptRecord by remember { mutableStateOf<Pair<DownloadEntity, (Uri) -> Unit>?>(null) }
    var relocatingRecordId by remember { mutableStateOf<Long?>(null) }
    val relocatePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        val targetId = relocatingRecordId
        relocatingRecordId = null
        if (uri == null || targetId == null) return@rememberLauncherForActivityResult
        uiScope.launch {
            val ok = container.downloads.relocateRecordFile(targetId, uri)
            if (ok) {
                context.toast(context.getString(R.string.v13_missing_relocated_ok))
            }
        }
    }
    var extractingId by remember { mutableStateOf<Long?>(null) }
    var nasPushLabel by remember { mutableStateOf<String?>(null) }
    val nasProtocol by container.settings.nasProtocol.collectAsStateWithLifecycle(initialValue = com.bx.xiutanmu.core.settings.NasProtocol.WEBHOOK)
    val nasEndpoint by container.settings.nasEndpoint.collectAsStateWithLifecycle(initialValue = "")
    val nasWebDavUser by container.settings.nasWebDavUsername.collectAsStateWithLifecycle(initialValue = "")
    val nasWifiOnly by container.settings.nasWifiOnly.collectAsStateWithLifecycle(initialValue = false)
    // 批量/单条改标签短暂撤销快照（5 秒后自动消失，仅操作索引绝不动原文件）
    var undoTagSnapshot by remember { mutableStateOf<List<Pair<Long, String>>?>(null) }

    LaunchedEffect(undoTagSnapshot) {
        if (undoTagSnapshot != null) {
            kotlinx.coroutines.delay(5_000L)
            undoTagSnapshot = null
        }
    }

    val lockEnabled by container.settings.libraryBiometricLock.collectAsStateWithLifecycle(initialValue = false)
    var unlocked by rememberSaveable { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }

    val lockFailedMsg = stringResource(R.string.library_lock_failed)
    val lockNoSecureMsg = stringResource(R.string.library_lock_no_secure)
    val lockUnavailMsg = stringResource(R.string.library_lock_unavailable)
    val lockPromptTitle = stringResource(R.string.library_lock_prompt_title)
    val lockPromptDesc = stringResource(R.string.library_lock_prompt_desc)

    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            SiftkeepHaptics.confirm(view)
            unlocked = true
            authError = null
        } else {
            // 严格 fail-closed：取消或失败绝不解锁，并给轻拒绝触感
            SiftkeepHaptics.reject(view)
            unlocked = false
            authError = lockFailedMsg
        }
    }

    // 可选生物识别 / 锁屏保护「库」（严格 fail-closed：任何异常/未设锁屏/取消均禁止解锁）
    if (lockEnabled && !unlocked) {
        Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.Center) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 32.dp),
            ) {
                Text(stringResource(R.string.library_locked_title), color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.library_locked_subtitle), color = p.inkSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
                authError?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, color = p.ink, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(16.dp))
                PillButton(stringResource(R.string.library_unlock_btn), filled = true) {
                    val km = context.getSystemService(KeyguardManager::class.java)
                    if (km == null || !km.isDeviceSecure) {
                        SiftkeepHaptics.reject(view)
                        authError = lockNoSecureMsg
                        return@PillButton
                    }
                    @Suppress("DEPRECATION")
                    val intent = km.createConfirmDeviceCredentialIntent(lockPromptTitle, lockPromptDesc)
                    if (intent == null) {
                        SiftkeepHaptics.reject(view)
                        authError = lockUnavailMsg
                        return@PillButton
                    }
                    runCatching { authLauncher.launch(intent) }.onFailure {
                        SiftkeepHaptics.reject(view)
                        authError = lockUnavailMsg
                    }
                }
            }
        }
        return
    }

    val filtered = remember(
        doneItems,
        knowledgeMap,
        ftsMatchedIds,
        query,
        filter,
        perspective,
        selectedFolderGroup,
        selectedSourceGroup,
        ruleLabelBySource,
        isEnglishUi,
        legacyGroupLabel,
        selectedTag,
        sort,
    ) {
        val q = query.trim().lowercase()
        val list = doneItems.filter { rec ->
            val matchFilter = when (perspective) {
                LibraryPerspective.TYPE -> when (filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.VIDEO -> rec.kind == "VIDEO" || rec.mimeType.startsWith("video/")
                    LibraryFilter.AUDIO -> rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
                    LibraryFilter.BOOK -> com.bx.xiutanmu.core.download.DownloadAutoClassifier.classify(rec.fileName, rec.mimeType, rec.kind) == com.bx.xiutanmu.core.download.DownloadCategory.BOOK
                    LibraryFilter.IMAGE -> com.bx.xiutanmu.core.storage.SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)
                    LibraryFilter.DOC_NOTE -> rec.kind == "NOTE" || rec.kind == "DOCUMENT" || rec.mimeType == "application/pdf" || rec.mimeType.startsWith("text/")
                    LibraryFilter.INSTALLER -> com.bx.xiutanmu.core.download.DownloadAutoClassifier.isInstaller(rec.fileName, rec.mimeType)
                    LibraryFilter.FAVORITE -> rec.isFavorite
                }
                LibraryPerspective.FOLDER -> {
                    val g = com.bx.xiutanmu.core.storage.SmartFolderEngine.displayFolderGroup(rec.folderPath, legacyGroupLabel)
                    selectedFolderGroup == null || g == selectedFolderGroup
                }
                LibraryPerspective.SOURCE -> {
                    val g = com.bx.xiutanmu.core.storage.SmartFolderEngine.displaySourceGroup(
                        sourceKey = rec.sourceKey,
                        knownRuleLabel = ruleLabelBySource[rec.sourceKey],
                        isEnglish = isEnglishUi,
                        legacyLabel = legacyGroupLabel,
                    )
                    selectedSourceGroup == null || g == selectedSourceGroup
                }
                LibraryPerspective.TIME -> true
            }
            val matchTag = selectedTag == null || normalizeComplianceTag(rec.tag) == selectedTag
            val k = knowledgeMap[rec.id]
            val matchQuery = q.isEmpty() ||
                com.bx.xiutanmu.core.storage.LibrarySearchEngine.matchRecord(
                    record = rec,
                    knowledge = k,
                    query = query,
                    ftsMatched = rec.id in ftsMatchedIds,
                ) != null
            matchFilter && matchTag && matchQuery
        }
        val activeSort = if (perspective == LibraryPerspective.TIME) LibrarySort.TIME else sort
        when (activeSort) {
            LibrarySort.TIME -> list.sortedByDescending { it.createdAt }
            LibrarySort.NAME -> list.sortedBy { it.fileName.lowercase() }
            LibrarySort.DURATION -> list.sortedByDescending { it.durationMs }
            LibrarySort.SIZE -> list.sortedByDescending { it.totalBytes }
        }
    }

    fun withExistingFile(rec: DownloadEntity, action: (Uri) -> Unit) {
        if (rec.deletedAtMs > 0L) {
            inTrashPromptRecord = rec to action
            return
        }
        val uriStr = rec.contentUri
        if (uriStr == null) {
            missingRecord = rec
            return
        }
        uiScope.launch {
            val uri = Uri.parse(uriStr)
            val exists = withContext(Dispatchers.IO) { ExternalShare.fileExists(context, uri) }
            when (com.bx.xiutanmu.core.storage.IndependentCopyHelper.resolveAvailability(rec, exists)) {
                com.bx.xiutanmu.core.storage.LibraryFileAvailability.IN_TRASH -> {
                    inTrashPromptRecord = rec to action
                }
                com.bx.xiutanmu.core.storage.LibraryFileAvailability.AVAILABLE -> {
                    runCatching { action(uri) }.onFailure { context.toast(context.getString(R.string.fin_lib_op_failed, it.javaClass.simpleName)) }
                }
                com.bx.xiutanmu.core.storage.LibraryFileAvailability.MISSING_COPY -> {
                    missingRecord = rec
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // 顶栏（多选模式 vs 正常模式）
        if (multiSelect) {
            val removedToast = stringResource(R.string.library_removed_toast)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.action_close)) {
                    selectedIds = emptySet()
                    manualMultiSelect = false
                }
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.library_selected_count, selectedIds.size), color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                val playableSelectedIds = doneItems.filter {
                    it.id in selectedIds && (it.kind == "VIDEO" || it.kind == "AUDIO" || it.mimeType.startsWith("video/") || it.mimeType.startsWith("audio/"))
                }.map { it.id }
                if (playableSelectedIds.isNotEmpty()) {
                    PillButton(stringResource(R.string.fin_lib_add_to_playlist)) {
                        SiftkeepHaptics.tick(view)
                        addToPlaylistIds = playableSelectedIds
                    }
                    Spacer(Modifier.width(6.dp))
                }
                PillButton(stringResource(R.string.library_add_tag)) { tagDialogIds = selectedIds.toList() }
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.library_share)) {
                    val first = doneItems.firstOrNull { it.id in selectedIds }
                    if (first != null) withExistingFile(first) { ExternalShare.shareFile(context, it, resolvedExternalMime(first), displayNameHint = first.fileName) }
                    selectedIds = emptySet()
                    manualMultiSelect = false
                }
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.library_remove), filled = true) {
                    val idsToTrash = selectedIds.toList()
                    container.downloads.moveToTrash(idsToTrash)
                    undoTrashIds = idsToTrash
                    selectedIds = emptySet()
                    manualMultiSelect = false
                }
            }
            if (selectedIds.size in 2..5) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .xiuSurface(p, RoundedCornerShape(XiuRadius.Control), elevation = 1.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.fin_lib_selected_synthesis, selectedIds.size),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(stringResource(R.string.fin_lib_synthesis_btn), filled = true) {
                        showSynthesisSheet = true
                    }
                }
            }
        } else {
            var showMoreMenu by remember { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.library_title),
                    color = p.ink,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.3).sp,
                )
                Spacer(Modifier.weight(1f))
                CircleIconButton(R.drawable.ic_add, stringResource(R.string.fin_lib_cd_add_import), size = 36.dp, iconSize = 19.dp) {
                    SiftkeepHaptics.tick(view)
                    showAddMenuSheet = true
                }
                Spacer(Modifier.width(4.dp))
                CircleIconButton(R.drawable.ic_sort, stringResource(R.string.fin_lib_cd_sort), size = 36.dp, iconSize = 19.dp) {
                    SiftkeepHaptics.tick(view)
                    showSortSheet = true
                }
                Spacer(Modifier.width(4.dp))
                Box {
                    CircleIconButton(R.drawable.ic_more_vert, stringResource(R.string.fin_lib_cd_more), size = 36.dp, iconSize = 19.dp) {
                        SiftkeepHaptics.tick(view)
                        showMoreMenu = true
                    }
                    if (processBadge > 0) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 6.dp, end = 6.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(androidx.compose.ui.graphics.Color(0xFF60B6FF)),
                        )
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = showMoreMenu,
                        onDismissRequest = { showMoreMenu = false },
                        shape = RoundedCornerShape(16.dp),
                        containerColor = p.sheetSurface,
                    ) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                val taskLabel = if (processBadge > 0) {
                                    "${stringResource(R.string.fin_lib_menu_tasks)} ($processBadge)"
                                } else {
                                    stringResource(R.string.fin_lib_menu_tasks)
                                }
                                Text(taskLabel, color = p.ink, fontSize = 13.5.sp)
                            },
                            onClick = {
                                showMoreMenu = false
                                SiftkeepHaptics.tick(view)
                                onOpenProcess()
                            },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(stringResource(R.string.fin_lib_cd_multiselect), color = p.ink, fontSize = 13.5.sp) },
                            onClick = {
                                showMoreMenu = false
                                SiftkeepHaptics.tick(view)
                                manualMultiSelect = true
                            },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                val trashTitle = if (trashedItems.isNotEmpty()) {
                                    "${stringResource(R.string.v11_trash_menu_title)} (${trashedItems.size})"
                                } else {
                                    stringResource(R.string.v11_trash_menu_title)
                                }
                                Text(trashTitle, color = p.ink, fontSize = 13.5.sp)
                            },
                            onClick = {
                                showMoreMenu = false
                                SiftkeepHaptics.tick(view)
                                showTrashSheet = true
                            },
                        )
                    }
                }
            }
            undoTagSnapshot?.let { snapshot ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(XiuRadius.Control))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.fin_lib_tags_updated, snapshot.size), color = p.ink, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    PillButton(stringResource(R.string.fin_lib_undo), filled = true) {
                        SiftkeepHaptics.tick(view)
                        snapshot.forEach { (id, oldTag) -> container.downloads.setTag(listOf(id), oldTag) }
                        undoTagSnapshot = null
                    }
                }
            }
            nasPushLabel?.let { statusText ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp)
                        .xiuSurface(p, RoundedCornerShape(XiuRadius.Control), elevation = 1.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        statusText,
                        color = p.ink,
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 顶部搜索框
        Row(
            Modifier
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .fillMaxWidth()
                .height(42.dp)
                .xiuSurface(p, CircleShape, elevation = 3.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            XiuIcon(R.drawable.ic_search, size = 18.dp, tint = p.inkSecondary)
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(color = p.ink, fontSize = 14.sp),
                cursorBrush = SolidColor(p.ink),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (query.isEmpty()) Text(stringResource(R.string.library_search_hint), color = p.inkSecondary, fontSize = 14.sp)
                    inner()
                },
            )
            if (query.isNotEmpty()) {
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.action_close), size = 28.dp, iconSize = 14.dp) { query = "" }
            }
        }

        // 多视角切换条：按类型 / 按文件夹 / 按来源 / 按时间
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LibraryPerspective.entries.forEach { mode ->
                val active = perspective == mode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) p.ink else p.surfaceMuted)
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            perspective = mode
                            if (mode != LibraryPerspective.FOLDER) selectedFolderGroup = null
                            if (mode != LibraryPerspective.SOURCE) selectedSourceGroup = null
                        }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(mode.labelRes),
                        color = if (active) p.surface else p.inkSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 细分筛选胶囊（跟随当前视角展示：类型 / 真实文件夹 / 来源）
        when (perspective) {
            LibraryPerspective.TYPE -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LibraryFilter.entries.forEach { f ->
                        val active = filter == f && selectedTag == null
                        val label = f.fallbackLabel.ifEmpty { stringResource(f.labelRes) }
                        FilterChipPill(label, active) {
                            SiftkeepHaptics.tick(view)
                            filter = f
                            selectedTag = null
                        }
                    }
                    val curTag = selectedTag
                    if (curTag != null) {
                        FilterChipPill("#$curTag ×", active = true) {
                            SiftkeepHaptics.tick(view)
                            selectedTag = null
                        }
                    } else {
                        FilterChipPill(stringResource(R.string.library_tags_button), active = false) {
                            SiftkeepHaptics.tick(view)
                            showTagsSheet = true
                        }
                    }
                }
            }
            LibraryPerspective.FOLDER -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChipPill(stringResource(R.string.library_filter_all), selectedFolderGroup == null) {
                        SiftkeepHaptics.tick(view)
                        selectedFolderGroup = null
                    }
                    folderGroups.forEach { (groupName, count) ->
                        FilterChipPill("$groupName ($count)", selectedFolderGroup == groupName) {
                            SiftkeepHaptics.tick(view)
                            selectedFolderGroup = if (selectedFolderGroup == groupName) null else groupName
                        }
                    }
                }
            }
            LibraryPerspective.SOURCE -> {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChipPill(stringResource(R.string.library_filter_all), selectedSourceGroup == null) {
                        SiftkeepHaptics.tick(view)
                        selectedSourceGroup = null
                    }
                    sourceGroups.forEach { (groupName, count) ->
                        FilterChipPill("$groupName ($count)", selectedSourceGroup == groupName) {
                            SiftkeepHaptics.tick(view)
                            selectedSourceGroup = if (selectedSourceGroup == groupName) null else groupName
                        }
                    }
                }
            }
            LibraryPerspective.TIME -> Unit
        }

        // 独立轻量「播单」横栏：处于 全部 / 视频 / 音频 且已有播单时展示，暂无播单时不占高度
        val showPlaylistShelf = (filter == LibraryFilter.ALL || filter == LibraryFilter.VIDEO || filter == LibraryFilter.AUDIO) &&
            playlists.isNotEmpty() && query.isBlank() && selectedTag == null
        if (showPlaylistShelf) {
            Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.fin_lib_playlists_count, playlists.size),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(R.string.fin_lib_view_all),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable { showPlaylistsSheet = true }
                            .padding(vertical = 2.dp, horizontal = 4.dp),
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    playlists.forEach { pl ->
                        val cnt = playlistAllItems.count { it.playlistId == pl.id }
                        Column(
                            Modifier
                                .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 1.dp)
                                .clickable {
                                    SiftkeepHaptics.tick(view)
                                    if (cnt > 0) {
                                        uiScope.launch {
                                            val playable = container.playlists.resolvePlayableItems(pl.id)
                                            if (playable.isNotEmpty()) container.player.openQueue(playable)
                                            else showPlaylistsSheet = true
                                        }
                                    } else {
                                        showPlaylistsSheet = true
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Text(pl.name, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                stringResource(R.string.fin_lib_media_count, cnt),
                                color = p.inkMuted,
                                fontSize = 10.5.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                }
            }
        }

        // 切到「文档/笔记」筛选时，列表顶部提供轻量「+ 记笔记」胶囊按钮
        if (filter == LibraryFilter.DOC_NOTE) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PillButton(stringResource(R.string.fin_lib_add_note_btn), filled = true) {
                    SiftkeepHaptics.tick(view)
                    editingNoteId = 0L
                    noteTitleDraft = ""
                    noteBodyDraft = ""
                    showNoteEditor = true
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(horizontal = 32.dp, vertical = 24.dp).padding(bottom = bottomReserve), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.mascot_library),
                        contentDescription = null,
                        modifier = Modifier.size(96.dp),
                        contentScale = ContentScale.Fit,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (doneItems.isEmpty()) stringResource(R.string.library_empty_tagline) else stringResource(R.string.library_no_match),
                        color = p.ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                    if (doneItems.isEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.library_empty_hint),
                            color = p.inkSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(20.dp))
                        PillButton(stringResource(R.string.fin_lib_empty_import_btn), filled = true) {
                            SiftkeepHaptics.tick(view)
                            showAddMenuSheet = true
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.fin_lib_empty_go_browse),
                            color = p.inkSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier
                                .clickable {
                                    SiftkeepHaptics.tick(view)
                                    onGoBrowse()
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (viewMode == "list") 1 else 2),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = bottomReserve + 20.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(filtered, key = { it.id }) { rec ->
                    val checked = rec.id in selectedIds
                    val tMatch = remember(query, knowledgeMap[rec.id]?.transcript) {
                        val tr = knowledgeMap[rec.id]?.transcript.orEmpty()
                        if (query.isBlank() || tr.isBlank()) null
                        else com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.findTranscriptMatch(tr, query)
                    }
                    val searchHit = remember(query, rec, knowledgeMap[rec.id], ftsMatchedIds) {
                        if (query.isBlank()) null
                        else com.bx.xiutanmu.core.storage.LibrarySearchEngine.matchRecord(
                            record = rec,
                            knowledge = knowledgeMap[rec.id],
                            query = query,
                            ftsMatched = rec.id in ftsMatchedIds,
                        )
                    }
                    val openRecord: () -> Unit = {
                        val isLegacyDoc = rec.fileName.endsWith(".doc", true) && !rec.fileName.endsWith(".docx", true)
                        val isDocx = rec.fileName.endsWith(".docx", true) || rec.mimeType.contains("wordprocessingml", true)
                        val isImage = com.bx.xiutanmu.core.storage.SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)
                        if (isLegacyDoc) {
                            context.toast(context.getString(R.string.v13_doc_legacy_tip))
                            withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
                        } else if (rec.kind == "NOTE" || rec.mimeType.startsWith("text/") || rec.fileName.endsWith(".md", true) || rec.fileName.endsWith(".txt", true)) {
                            viewingTextBookItem = rec
                        } else if (isDocx) {
                            withExistingFile(rec) { viewingTextBookItem = rec }
                        } else if (rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)) {
                            withExistingFile(rec) { viewingPdfItem = rec }
                        } else if (isImage) {
                            withExistingFile(rec) { viewingImageItem = rec }
                        } else if (rec.kind == "DOCUMENT") {
                            withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
                        } else {
                            withExistingFile(rec) { onPlayItem(rec) }
                        }
                    }
                    if (viewMode == "list") {
                        AssetListRow(
                            rec = rec,
                            container = container,
                            selected = checked,
                            noteExcerpt = if (rec.kind == "NOTE" || rec.mimeType.startsWith("text/")) knowledgeMap[rec.id]?.transcript else null,
                            transcriptMatch = tMatch,
                            searchHit = searchHit,
                            onJumpSec = { sec ->
                                withExistingFile(rec) { onPlayItem(rec.copy(lastPositionMs = sec * 1000L)) }
                            },
                            onResumeRead = openRecord,
                            onClick = {
                                if (multiSelect) {
                                    selectedIds = if (checked) selectedIds - rec.id else selectedIds + rec.id
                                } else {
                                    openRecord()
                                }
                            },
                            onLongClick = {
                                selectedIds = if (checked) selectedIds - rec.id else selectedIds + rec.id
                            },
                            onMore = { actionItem = rec },
                        )
                    } else {
                        AssetGridCard(
                            rec = rec,
                            container = container,
                            selected = checked,
                            missing = false,
                            noteExcerpt = if (rec.kind == "NOTE" || rec.mimeType.startsWith("text/")) knowledgeMap[rec.id]?.transcript else null,
                            transcriptMatch = tMatch,
                            searchHit = searchHit,
                            onJumpSec = { sec ->
                                withExistingFile(rec) { onPlayItem(rec.copy(lastPositionMs = sec * 1000L)) }
                            },
                            onResumeRead = openRecord,
                            onClick = {
                                if (multiSelect) {
                                    selectedIds = if (checked) selectedIds - rec.id else selectedIds + rec.id
                                } else {
                                    openRecord()
                                }
                            },
                            onLongClick = {
                                selectedIds = if (checked) selectedIds - rec.id else selectedIds + rec.id
                            },
                            onMore = { actionItem = rec },
                        )
                    }
                }
            }
        }

        // 底部轻提示条：移入 30 天回收站 + 一键撤销
        if (undoTrashIds.isNotEmpty()) {
            val restoredToast = stringResource(R.string.v11_trash_restored)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .xiuSurface(p, RoundedCornerShape(XiuRadius.Control), elevation = 3.dp)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.v11_trash_moved_toast),
                    color = p.ink,
                    fontSize = 12.5.sp,
                    modifier = Modifier.weight(1f),
                )
                PillButton(stringResource(R.string.v11_trash_undo), filled = true) {
                    SiftkeepHaptics.confirm(view)
                    container.downloads.restoreFromTrash(undoTrashIds)
                    undoTrashIds = emptyList()
                    context.toast(restoredToast)
                }
            }
        }
    }

    // 单条操作底部抽屉（28dp 圆角 + 抓手条）
    actionItem?.let { rec ->
        val isMp4 = rec.fileName.endsWith(".mp4", ignoreCase = true) || rec.mimeType.equals("video/mp4", ignoreCase = true)
        val isPlayableMedia = rec.kind == "VIDEO" || rec.kind == "AUDIO" || rec.mimeType.startsWith("video/") || rec.mimeType.startsWith("audio/")
        val isNoteOrText = rec.kind == "NOTE" || rec.mimeType.startsWith("text/") || rec.fileName.endsWith(".md", true) || rec.fileName.endsWith(".txt", true)
        val isDocx = rec.fileName.endsWith(".docx", true) || rec.mimeType.contains("wordprocessingml", true)
        val isLegacyDoc = rec.fileName.endsWith(".doc", true) && !isDocx
        XiuBottomSheet(onDismiss = { actionItem = null }, title = stripMediaExtension(rec.fileName)) {
            Text("${formatBytes(rec.totalBytes)}" + if (rec.tag.isNotBlank()) " · #${rec.tag}" else "", color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            if (isNoteOrText || isDocx) {
                SheetAction(stringResource(if (rec.kind == "NOTE") R.string.fin_lib_action_view_edit_note else R.string.v13_action_in_app_read)) {
                    actionItem = null
                    if (isDocx) {
                        withExistingFile(rec) { viewingTextBookItem = rec }
                    } else {
                        viewingTextBookItem = rec
                    }
                }
                SheetAction(stringResource(R.string.v13_action_ask_siftkeep)) {
                    actionItem = null
                    uiScope.launch(Dispatchers.IO) {
                        val extracted = if (isDocx) {
                            rec.contentUri?.let { uriStr ->
                                runCatching {
                                    val u = Uri.parse(uriStr)
                                    val inp = if (u.scheme.equals("file", true)) {
                                        u.path?.let { java.io.File(it).takeIf { f -> f.exists() }?.inputStream() }
                                    } else {
                                        context.contentResolver.openInputStream(u)
                                    }
                                    inp?.use { DocxXmlParser.extractMarkdownFromStream(it).getOrDefault("") }.orEmpty()
                                }.getOrDefault("")
                            }.orEmpty()
                        } else {
                            knowledgeMap[rec.id]?.transcript?.takeIf { it.isNotBlank() }
                                ?: rec.contentUri?.let { uriStr ->
                                    runCatching {
                                        val u = Uri.parse(uriStr)
                                        val inp = if (u.scheme.equals("file", true)) {
                                            u.path?.let { java.io.File(it).takeIf { f -> f.exists() }?.inputStream() }
                                        } else {
                                            context.contentResolver.openInputStream(u)
                                        }
                                        inp?.use {
                                            val bytes = com.bx.xiutanmu.core.storage.TxtBookReaderSupport.readUpToBytes(it, 256 * 1024)
                                            com.bx.xiutanmu.core.storage.TxtBookReaderSupport.decodeBytesSmart(bytes).first
                                        }.orEmpty()
                                    }.getOrDefault("")
                                }.orEmpty()
                        }
                        val snippet = extracted.trim().take(4000)
                        val titleClean = stripMediaExtension(rec.fileName)
                        container.pendingAiPrompt.value = context.getString(R.string.v13_ask_doc_prompt, titleClean, snippet)
                    }
                }
            } else if (isPlayableMedia) {
                SheetAction(stringResource(R.string.library_action_play)) { actionItem = null; withExistingFile(rec) { onPlayItem(rec) } }
                SheetAction(stringResource(R.string.fin_lib_action_add_playlist)) {
                    SiftkeepHaptics.tick(view)
                    actionItem = null
                    addToPlaylistIds = listOf(rec.id)
                }
                SheetAction(stringResource(R.string.fin_lib_action_add_queue)) {
                    SiftkeepHaptics.confirm(view)
                    actionItem = null
                    val added = container.player.appendToQueue(rec)
                    context.toast(context.getString(if (added) R.string.fin_lib_added_queue else R.string.fin_lib_already_in_queue))
                }
            } else {
                val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
                val isImage = com.bx.xiutanmu.core.storage.SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)
                val isInstaller = com.bx.xiutanmu.core.download.DownloadAutoClassifier.isInstaller(rec.fileName, rec.mimeType)
                SheetAction(stringResource(if (isInstaller) R.string.library_action_open_in_files else R.string.fin_lib_action_preview_open)) {
                    actionItem = null
                    when {
                        isInstaller -> {
                            context.toast(context.getString(R.string.library_apk_archive_only_tip))
                            withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
                        }
                        isLegacyDoc -> {
                            context.toast(context.getString(R.string.v13_doc_legacy_tip))
                            withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
                        }
                        isPdf -> withExistingFile(rec) { viewingPdfItem = rec }
                        isImage -> withExistingFile(rec) { viewingImageItem = rec }
                        else -> withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
                    }
                }
            }
            SheetAction(stringResource(if (rec.isFavorite) R.string.library_action_unfav else R.string.library_action_fav)) {
                SiftkeepHaptics.tick(view)
                container.downloads.toggleFavorite(rec.id, !rec.isFavorite)
                actionItem = null
            }
            SheetAction(stringResource(R.string.library_action_set_tag)) {
                actionItem = null
                tagDialogIds = listOf(rec.id)
            }
            SheetAction(stringResource(R.string.library_action_open_external)) {
                actionItem = null
                withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
            }
            SheetAction(stringResource(R.string.library_action_share_file)) {
                actionItem = null
                withExistingFile(rec) { ExternalShare.shareFile(context, it, resolvedExternalMime(rec), displayNameHint = rec.fileName) }
            }
            if (!isNoteOrText) {
                if (rec.kind == "VIDEO" || rec.mimeType.startsWith("video/")) {
                    SheetAction(stringResource(R.string.fin_lib_action_step_card)) {
                        actionItem = null
                        stepCardTarget = rec
                    }
                }
                SheetAction(stringResource(R.string.fin_lib_action_move_vault)) {
                    actionItem = null
                    confirmVaultMoveItem = rec
                }
            }
            if (nasEndpoint.isNotBlank()) {
                SheetAction(stringResource(R.string.library_action_push_nas)) {
                    actionItem = null
                    withExistingFile(rec) { uri ->
                        val titleClean = stripMediaExtension(rec.fileName)
                        nasPushLabel = context.getString(R.string.fin_lib_pushing_nas, nasProtocol.label, titleClean)
                        container.appScope.launch {
                            val res = container.nasPusher.pushLocalFile(
                                protocol = nasProtocol,
                                endpoint = nasEndpoint,
                                fileUri = uri,
                                fileName = rec.fileName,
                                mimeType = rec.mimeType,
                                sourceUrl = rec.url,
                                wifiOnly = nasWifiOnly,
                                webDavUsername = nasWebDavUser,
                                onProgress = { pct ->
                                    nasPushLabel = context.getString(R.string.fin_lib_uploading_nas, nasProtocol.label, titleClean, pct)
                                },
                            )
                            nasPushLabel = null
                            // 直显真实 HTTP 状态码与原因，不复用下载器兜底文案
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
                }
            }
            if (isMp4) {
                SheetAction(stringResource(if (extractingId == rec.id) R.string.library_action_extracting else R.string.library_action_extract_audio)) {
                    actionItem = null
                    withExistingFile(rec) { uri ->
                        storageGate {
                            extractingId = rec.id
                            container.appScope.launch {
                                val msg = runCatching { container.audioExtractor.extractToM4a(uri, rec.fileName) }.fold(
                                    { "Music/Siftkeep" },
                                    { ErrorFormatter.toUserMessage(it) },
                                )
                                extractingId = null
                                context.toastOnMain(msg)
                            }
                        }
                    }
                }
            }
            if (rec.kind == "NOTE") {
                SheetAction(stringResource(R.string.fin_lib_action_delete_note)) {
                    actionItem = null
                    confirmDeleteNote = rec
                }
            } else {
                SheetAction(stringResource(R.string.library_action_remove)) {
                    container.downloads.moveToTrash(rec.id)
                    undoTrashIds = listOf(rec.id)
                    actionItem = null
                }
                Text(
                    stringResource(R.string.library_remove_keeps_file),
                    color = p.inkMuted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
            SheetAction(stringResource(R.string.action_cancel), secondary = true) { actionItem = null }
        }
    }

    // 视频转带图步骤卡抽屉（抽关键帧 + 对齐转写文本，导出长图 PNG 或 Markdown 教程）
    stepCardTarget?.let { rec ->
        var generating by remember(rec.id) { mutableStateOf(false) }
        var statusText by remember(rec.id) { mutableStateOf(context.getString(R.string.fin_lib_step_card_init)) }
        val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
        XiuBottomSheet(onDismiss = { stepCardTarget = null }, title = stringResource(R.string.fin_lib_step_card_title)) {
            Text(statusText, color = p.inkSecondary, fontSize = 12.5.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(if (generating) R.string.fin_lib_generating else R.string.fin_lib_export_md), enabled = !generating, modifier = Modifier.weight(1f)) {
                    generating = true
                    uiScope.launch {
                        val tr = knowledgeMap[rec.id]?.transcript?.takeIf { it.isNotBlank() }
                            ?: withContext(Dispatchers.IO) { container.database.mediaKnowledgeDao().getByDownloadId(rec.id)?.transcript }?.takeIf { it.isNotBlank() }
                            ?: runCatching {
                                com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.getOrExtractTranscriptOnly(
                                    context = context,
                                    container = container,
                                    item = rec,
                                ).getOrNull()?.first
                            }.getOrNull()
                        com.bx.xiutanmu.core.ai.MediaStudioEngine.buildVideoStepCard(context, rec, tr).fold(
                            onSuccess = { rawSteps ->
                                val aiOn = container.settings.aiEnabled.first() && container.aiKeyStore.hasApiKey()
                                val steps = if (aiOn) {
                                    val baseUrl = container.settings.aiBaseUrl.first()
                                    val model = container.settings.aiModel.first()
                                    com.bx.xiutanmu.core.ai.MediaStudioEngine.polishStepCardsWithAi(rawSteps, container.aiClient, baseUrl, model)
                                } else {
                                    rawSteps
                                }
                                val md = com.bx.xiutanmu.core.ai.MediaStudioEngine.exportStepCardMarkdown(rec.fileName, steps)
                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(md))
                                container.downloads.saveQuickNote("${stripMediaExtension(rec.fileName)} · ${context.getString(R.string.fin_lib_step_card_suffix)}", md)
                                statusText = context.getString(R.string.fin_lib_step_md_done, steps.size)
                                context.toast(context.getString(R.string.fin_lib_step_md_toast))
                            },
                            onFailure = { statusText = context.getString(R.string.fin_lib_gen_failed, it.message.orEmpty()) },
                        )
                        generating = false
                    }
                }
                PillButton(stringResource(if (generating) R.string.fin_lib_compositing else R.string.fin_lib_export_long_img), filled = true, enabled = !generating, modifier = Modifier.weight(1f)) {
                    generating = true
                    uiScope.launch {
                        val tr = knowledgeMap[rec.id]?.transcript?.takeIf { it.isNotBlank() }
                            ?: withContext(Dispatchers.IO) { container.database.mediaKnowledgeDao().getByDownloadId(rec.id)?.transcript }?.takeIf { it.isNotBlank() }
                            ?: runCatching {
                                com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.getOrExtractTranscriptOnly(
                                    context = context,
                                    container = container,
                                    item = rec,
                                ).getOrNull()?.first
                            }.getOrNull()
                        com.bx.xiutanmu.core.ai.MediaStudioEngine.buildVideoStepCard(context, rec, tr).fold(
                            onSuccess = { rawSteps ->
                                val aiOn = container.settings.aiEnabled.first() && container.aiKeyStore.hasApiKey()
                                val steps = if (aiOn) {
                                    val baseUrl = container.settings.aiBaseUrl.first()
                                    val model = container.settings.aiModel.first()
                                    com.bx.xiutanmu.core.ai.MediaStudioEngine.polishStepCardsWithAi(rawSteps, container.aiClient, baseUrl, model)
                                } else {
                                    rawSteps
                                }
                                com.bx.xiutanmu.core.ai.MediaStudioEngine.renderStepCardLongImage(context, rec.fileName, steps).fold(
                                    onSuccess = { pngFile ->
                                        val cleanName = "${stripMediaExtension(rec.fileName)}_stepcard.png"
                                        container.mediaStore.publishFile(pngFile, cleanName, "image/png", com.bx.xiutanmu.core.sniffer.MediaKind.IMAGE)
                                        runCatching { pngFile.delete() }
                                        statusText = context.getString(R.string.fin_lib_step_img_done, steps.size)
                                        context.toast(context.getString(R.string.fin_lib_step_img_toast))
                                    },
                                    onFailure = { statusText = context.getString(R.string.fin_lib_img_failed, it.message.orEmpty()) },
                                )
                            },
                            onFailure = { statusText = context.getString(R.string.fin_lib_frame_failed, it.message.orEmpty()) },
                        )
                        generating = false
                    }
                }
            }
        }
    }

    // 跨库素材二次创作模式选择（综述 / 研究报告 / 结构化大纲 / CSV 台账，带原视频时间戳引用）
    if (showSynthesisSheet) {
        val chosen = doneItems.filter { it.id in selectedIds }.take(5)
        XiuBottomSheet(onDismiss = { showSynthesisSheet = false }, title = stringResource(R.string.fin_lib_synthesis_title, chosen.size)) {
            Text(stringResource(R.string.fin_lib_synthesis_desc), color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(10.dp))
            com.bx.xiutanmu.core.ai.SynthesisMode.entries.forEach { mode ->
                SheetAction("${mode.label} · ${mode.formatHint.take(22)}…") {
                    val prompt = com.bx.xiutanmu.core.ai.MediaStudioEngine.buildCrossMediaPrompt(mode, chosen, knowledgeMap)
                    container.pendingAiPrompt.value = prompt
                    showSynthesisSheet = false
                    selectedIds = emptySet()
                    manualMultiSelect = false
                    context.toast(context.getString(R.string.fin_lib_synthesis_toast, chosen.size))
                }
            }
        }
    }

    // 移入本地加密保险箱二次确认弹窗（明确告知是否保留库记录，绝不静默删相册原件）
    confirmVaultMoveItem?.let { rec ->
        XiuBottomSheet(onDismiss = { confirmVaultMoveItem = null }, title = stringResource(R.string.fin_lib_vault_move_title)) {
            Text(
                stringResource(R.string.fin_lib_vault_move_desc, stripMediaExtension(rec.fileName)),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.fin_cancel), modifier = Modifier.weight(0.9f)) { confirmVaultMoveItem = null }
                PillButton(stringResource(R.string.fin_lib_keep_lib_record), modifier = Modifier.weight(1.1f)) {
                    val target = rec
                    confirmVaultMoveItem = null
                    withExistingFile(target) { uri ->
                        uiScope.launch {
                            container.vault.importFromUri(uri, target.fileName, target.mimeType, target.durationMs).fold(
                                onSuccess = { context.toast(context.getString(R.string.fin_lib_vault_kept_toast)) },
                                onFailure = { context.toast(context.getString(R.string.fin_lib_move_failed, it.message.orEmpty())) },
                            )
                        }
                    }
                }
                PillButton(stringResource(R.string.fin_lib_move_and_remove), filled = true, modifier = Modifier.weight(1.2f)) {
                    val target = rec
                    confirmVaultMoveItem = null
                    withExistingFile(target) { uri ->
                        uiScope.launch {
                            container.vault.importFromUri(uri, target.fileName, target.mimeType, target.durationMs).fold(
                                onSuccess = {
                                    container.downloads.removeRecords(listOf(target.id))
                                    context.toast(context.getString(R.string.fin_lib_vault_removed_toast))
                                },
                                onFailure = { context.toast(context.getString(R.string.fin_lib_move_failed, it.message.orEmpty())) },
                            )
                        }
                    }
                }
            }
        }
    }

    // 顶栏「+」新增/导入菜单
    if (showSafGuide) {
        com.bx.xiutanmu.ui.common.SafFolderGuideSheet(
            onChooseFolder = {
                showSafGuide = false
                pickSafRootLauncher.launch(null)
            },
            onSkipUseDefault = {
                showSafGuide = false
                safGuideSkippedThisSession = true
                val uris = pendingImportUris
                if (uris.isNotEmpty()) inspectAndRunImport(uris)
            },
            onDismiss = {
                showSafGuide = false
                safGuideSkippedThisSession = true
                val uris = pendingImportUris
                if (uris.isNotEmpty()) inspectAndRunImport(uris)
            },
        )
    }

    pendingUnknownSources.firstOrNull()?.let { nextSource ->
        com.bx.xiutanmu.ui.common.SmartFolderAskSourceSheet(
            source = nextSource,
            remainingCount = pendingUnknownSources.size,
            onSelect = { strategy ->
                val rest = pendingUnknownSources.drop(1)
                pendingUnknownSources = rest
                val uris = pendingImportUris
                uiScope.launch {
                    container.smartFolders.saveRule(
                        source = nextSource,
                        strategy = strategy,
                        isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                    )
                    if (rest.isEmpty() && uris.isNotEmpty()) {
                        pendingImportUris = emptyList()
                        executePendingImport(uris)
                    }
                }
            },
            onDismiss = {
                // 取消轻问时对该来源不写入规则，直接终止本批导入以免无提示落盘
                pendingUnknownSources = emptyList()
                pendingImportUris = emptyList()
            },
        )
    }

    if (showAddMenuSheet) {
        XiuBottomSheet(onDismiss = { showAddMenuSheet = false }, title = stringResource(R.string.fin_lib_add_menu_title)) {
            SheetAction(stringResource(R.string.fin_lib_menu_note)) {
                showAddMenuSheet = false
                editingNoteId = 0L
                noteTitleDraft = ""
                noteBodyDraft = ""
                showNoteEditor = true
            }
            SheetAction(stringResource(R.string.fin_lib_menu_import_local)) {
                showAddMenuSheet = false
                // 使用 */* 避免部分国产 ROM 将 .docx/.doc/.xlsx/.md 误报为 octet-stream/zip 导致变灰不可选，应用层再按扩展名兜底识别
                importLocalLauncher.launch(arrayOf("*/*"))
            }
            SheetAction(stringResource(R.string.fin_lib_menu_new_playlist)) {
                showAddMenuSheet = false
                showPlaylistsSheet = true
            }
            SheetAction(stringResource(R.string.action_cancel), secondary = true) { showAddMenuSheet = false }
        }
    }

    // 删除笔记二次确认
    confirmDeleteNote?.let { note ->
        XiuDialog(onDismiss = { confirmDeleteNote = null }, title = stringResource(R.string.fin_lib_del_note_title)) {
            Text(
                stringResource(R.string.fin_lib_del_note_desc, stripMediaExtension(note.fileName)),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.fin_cancel), modifier = Modifier.weight(1f)) { confirmDeleteNote = null }
                PillButton(stringResource(R.string.fin_lib_confirm_delete), filled = true, modifier = Modifier.weight(1f)) {
                    container.downloads.moveToTrash(note.id)
                    undoTrashIds = listOf(note.id)
                    confirmDeleteNote = null
                }
            }
        }
    }

    // 回收站底抽屉（30 天保留 · 单条恢复 · 彻底删除 · 一键清空）
    if (showTrashSheet) {
        val nowMs = remember(trashedItems) { System.currentTimeMillis() }
        val restoredToast = stringResource(R.string.v11_trash_restored)
        XiuBottomSheet(
            onDismiss = { showTrashSheet = false },
            title = if (trashedItems.isNotEmpty()) {
                "${stringResource(R.string.v11_trash_menu_title)} (${trashedItems.size})"
            } else {
                stringResource(R.string.v11_trash_menu_title)
            },
        ) {
            if (trashedItems.isEmpty()) {
                Text(
                    stringResource(R.string.v11_trash_empty_hint),
                    color = p.inkSecondary,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    PillButton(stringResource(R.string.v11_trash_empty_all), textOnly = true) {
                        confirmEmptyTrash = true
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(trashedItems, key = { it.id }) { item ->
                        val leftDays = com.bx.xiutanmu.core.storage.RecycleBinPolicy.remainingDays(item.deletedAtMs, nowMs)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Control))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    stripMediaExtension(item.fileName),
                                    color = p.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    stringResource(R.string.v11_trash_days_left, leftDays.coerceAtLeast(1)),
                                    color = p.inkMuted,
                                    fontSize = 11.5.sp,
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            PillButton(stringResource(R.string.v11_trash_restore_btn)) {
                                SiftkeepHaptics.confirm(view)
                                container.downloads.restoreFromTrash(listOf(item.id))
                                context.toast(restoredToast)
                            }
                            Spacer(Modifier.width(6.dp))
                            PillButton(stringResource(R.string.v11_trash_delete_forever), textOnly = true) {
                                uiScope.launch {
                                    container.downloads.permanentlyDeleteRecords(listOf(item))
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SheetAction(stringResource(R.string.action_close), secondary = true) { showTrashSheet = false }
        }
    }

    if (confirmEmptyTrash) {
        val emptiedToast = stringResource(R.string.v11_trash_emptied)
        XiuDialog(
            onDismiss = { confirmEmptyTrash = false },
            title = stringResource(R.string.v11_trash_empty_confirm_title),
        ) {
            Text(
                stringResource(R.string.v11_trash_empty_confirm_desc, trashedItems.size),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) { confirmEmptyTrash = false }
                PillButton(stringResource(R.string.v11_trash_empty_all), filled = true) {
                    confirmEmptyTrash = false
                    uiScope.launch {
                        container.downloads.emptyTrash()
                        context.toastOnMain(emptiedToast)
                    }
                }
            }
        }
    }

    // 独立播单管理与一键连播抽屉
    if (showPlaylistsSheet) {
        var newPlName by remember { mutableStateOf("") }
        var activePlId by remember { mutableStateOf<Long?>(null) }
        val activePl = playlists.firstOrNull { it.id == activePlId }
        val activeItems = remember(playlistAllItems, activePlId) {
            if (activePlId == null) emptyList()
            else playlistAllItems.filter { it.playlistId == activePlId }.sortedBy { it.position }
        }
        val itemById = remember(doneItems) { doneItems.associateBy { it.id } }

        XiuBottomSheet(
            onDismiss = { showPlaylistsSheet = false },
            title = activePl?.name ?: stringResource(R.string.fin_lib_playlists_title, playlists.size),
        ) {
            if (activePl == null) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        XiuTextField(newPlName, { newPlName = it }, stringResource(R.string.fin_lib_new_pl_hint))
                    }
                    PillButton(stringResource(R.string.fin_lib_create), filled = true) {
                        val n = newPlName.trim()
                        if (n.isNotEmpty()) {
                            SiftkeepHaptics.confirm(view)
                            container.appScope.launch { container.playlists.createPlaylist(n) }
                            newPlName = ""
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (playlists.isEmpty()) {
                    Text(stringResource(R.string.fin_lib_no_playlists), color = p.inkSecondary, fontSize = 12.sp)
                } else {
                    playlists.forEach { pl ->
                        val count = playlistAllItems.count { it.playlistId == pl.id }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { activePlId = pl.id }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(pl.name, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.fin_lib_media_count, count), color = p.inkMuted, fontSize = 11.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                            }
                            PillButton(stringResource(R.string.fin_lib_play_all), filled = count > 0, enabled = count > 0, icon = R.drawable.ic_play) {
                                SiftkeepHaptics.confirm(view)
                                uiScope.launch {
                                    val playable = container.playlists.resolvePlayableItems(pl.id)
                                    if (playable.isNotEmpty()) {
                                        showPlaylistsSheet = false
                                        container.player.openQueue(playable)
                                    } else {
                                        context.toast(context.getString(R.string.fin_lib_no_playable))
                                    }
                                }
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.fin_lib_del_short),
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    container.appScope.launch { container.playlists.deletePlaylist(pl.id) }
                                }.padding(horizontal = 6.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillButton(stringResource(R.string.fin_lib_back_playlists)) { activePlId = null }
                    Spacer(Modifier.weight(1f))
                    PillButton(stringResource(R.string.fin_lib_play_all), filled = true, enabled = activeItems.isNotEmpty(), icon = R.drawable.ic_play) {
                        SiftkeepHaptics.confirm(view)
                        uiScope.launch {
                            val playable = container.playlists.resolvePlayableItems(activePl.id)
                            if (playable.isNotEmpty()) {
                                showPlaylistsSheet = false
                                container.player.openQueue(playable)
                            } else {
                                context.toast(context.getString(R.string.fin_lib_no_playable))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (activeItems.isEmpty()) {
                    Text(stringResource(R.string.fin_lib_playlist_empty), color = p.inkSecondary, fontSize = 12.sp)
                } else {
                    val removedLabel = stringResource(R.string.fin_lib_removed_item)
                    activeItems.forEachIndexed { idx, entry ->
                        val media = itemById[entry.downloadId]
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = media != null) {
                                    SiftkeepHaptics.tick(view)
                                    uiScope.launch {
                                        val playable = container.playlists.resolvePlayableItems(activePl.id)
                                        val startIdx = playable.indexOfFirst { it.id == entry.downloadId }.coerceAtLeast(0)
                                        if (playable.isNotEmpty()) {
                                            showPlaylistsSheet = false
                                            container.player.openQueue(playable, startIndex = startIdx)
                                        }
                                    }
                                }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${idx + 1}. ${stripMediaExtension(media?.fileName ?: removedLabel)}",
                                color = p.ink,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (idx > 0) {
                                Text(
                                    "↑",
                                    color = p.inkSecondary,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clickable {
                                        container.appScope.launch { container.playlists.moveItem(activePl.id, idx, idx - 1) }
                                    }.padding(horizontal = 6.dp),
                                )
                            }
                            if (idx < activeItems.lastIndex) {
                                Text(
                                    "↓",
                                    color = p.inkSecondary,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clickable {
                                        container.appScope.launch { container.playlists.moveItem(activePl.id, idx, idx + 1) }
                                    }.padding(horizontal = 6.dp),
                                )
                            }
                            Text(
                                "×",
                                color = p.inkSecondary,
                                fontSize = 14.sp,
                                modifier = Modifier.clickable {
                                    container.appScope.launch { container.playlists.removeItem(entry.id, activePl.id) }
                                }.padding(horizontal = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    // 选择或新建播单加入条目（支持单条与多选批量加入）
    addToPlaylistIds?.let { targetIds ->
        var quickName by remember { mutableStateOf("") }
        XiuBottomSheet(
            onDismiss = { addToPlaylistIds = null },
            title = if (targetIds.size > 1) stringResource(R.string.fin_lib_batch_add_pl, targetIds.size) else stringResource(R.string.fin_lib_action_add_playlist),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    XiuTextField(quickName, { quickName = it }, stringResource(R.string.fin_lib_quick_pl_hint))
                }
                PillButton(stringResource(R.string.fin_lib_create_and_add), filled = true) {
                    val n = quickName.trim().ifEmpty { context.getString(R.string.fin_lib_default_pl) }
                    SiftkeepHaptics.confirm(view)
                    uiScope.launch {
                        val plId = container.playlists.createPlaylist(n)
                        var added = 0
                        targetIds.forEach { did -> if (container.playlists.addItemToPlaylist(plId, did)) added++ }
                        addToPlaylistIds = null
                        selectedIds = emptySet()
                        manualMultiSelect = false
                        context.toast(context.getString(R.string.fin_lib_added_to_pl, n))
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            playlists.forEach { pl ->
                SheetAction(pl.name) {
                    SiftkeepHaptics.confirm(view)
                    uiScope.launch {
                        var added = 0
                        targetIds.forEach { did -> if (container.playlists.addItemToPlaylist(pl.id, did)) added++ }
                        addToPlaylistIds = null
                        selectedIds = emptySet()
                        manualMultiSelect = false
                        val tip = when {
                            added == 0 -> context.getString(R.string.fin_lib_already_in_pl, pl.name)
                            targetIds.size > 1 -> context.getString(R.string.fin_lib_batch_added_pl, added, pl.name)
                            else -> context.getString(R.string.fin_lib_added_to_pl, pl.name)
                        }
                        context.toast(tip)
                    }
                }
            }
        }
    }

    // 短笔记新建/编辑弹窗（自动入本地 FTS 全文索引）
    if (showNoteEditor) {
        XiuDialog(onDismiss = { showNoteEditor = false }, title = stringResource(if (editingNoteId > 0L) R.string.fin_lib_edit_note_title else R.string.fin_lib_new_note_title)) {
            XiuTextField(noteTitleDraft, { noteTitleDraft = it }, stringResource(R.string.fin_lib_note_title_hint))
            Spacer(Modifier.height(8.dp))
            XiuTextField(noteBodyDraft, { noteBodyDraft = it }, stringResource(R.string.fin_lib_note_body_hint))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) { showNoteEditor = false }
                PillButton(stringResource(R.string.fin_lib_save_note), filled = true) {
                    if (noteBodyDraft.isBlank() && noteTitleDraft.isBlank()) return@PillButton
                    SiftkeepHaptics.confirm(view)
                    uiScope.launch {
                        container.downloads.saveQuickNote(noteTitleDraft, noteBodyDraft, existingId = editingNoteId)
                        showNoteEditor = false
                        context.toast(context.getString(R.string.fin_lib_note_saved))
                    }
                }
            }
        }
    }

    // 短笔记 / Markdown / TXT 轻阅读与编辑抽屉（支持 SAF UTF-8/GB18030 解码、基础 Markdown 排版、章节目录与进度记忆）
    viewingNoteItem?.let { rec ->
        val cachedBody = knowledgeMap[rec.id]?.transcript.orEmpty()
        var loadedFileBody by remember(rec.id, rec.contentUri) { mutableStateOf<String?>(null) }
        var loadingFileBody by remember(rec.id, rec.contentUri) { mutableStateOf(cachedBody.isBlank() && !rec.contentUri.isNullOrBlank()) }
        var showToc by remember(rec.id) { mutableStateOf(false) }
        val scrollState = rememberScrollState()
        val previewScope = rememberCoroutineScope()
        LaunchedEffect(rec.id, rec.contentUri, cachedBody) {
            if (cachedBody.isNotBlank()) {
                loadedFileBody = cachedBody
                loadingFileBody = false
                return@LaunchedEffect
            }
            val uriStr = rec.contentUri?.takeIf { it.isNotBlank() }
            if (uriStr == null) {
                loadedFileBody = ""
                loadingFileBody = false
                return@LaunchedEffect
            }
            loadingFileBody = true
            loadedFileBody = withContext(Dispatchers.IO) {
                runCatching {
                    val uri = Uri.parse(uriStr)
                    val input = if (uri.scheme.equals("file", ignoreCase = true)) {
                        uri.path?.let { java.io.File(it).takeIf { f -> f.exists() }?.inputStream() }
                    } else {
                        context.contentResolver.openInputStream(uri)
                    }
                    input?.use { stream ->
                        val rawBytes = com.bx.xiutanmu.core.storage.TxtBookReaderSupport.readUpToBytes(stream, 512 * 1024)
                        com.bx.xiutanmu.core.storage.TxtBookReaderSupport.decodeBytesSmart(rawBytes).first
                    }.orEmpty()
                }.getOrDefault("")
            }
            loadingFileBody = false
        }
        val rawBody = cachedBody.ifBlank { loadedFileBody.orEmpty() }
        val mdChapterCount = remember(rawBody) {
            com.bx.xiutanmu.core.storage.MarkdownAutoFormatter.extractChapterCount(rawBody)
        }
        val cleanBody = remember(rawBody, mdChapterCount) {
            com.bx.xiutanmu.core.storage.MarkdownAutoFormatter.cleanPreviewMarkdown(
                markdown = rawBody,
                hideTocSection = mdChapterCount > 1,
            )
        }
        val tocEntries = remember(cleanBody) {
            com.bx.xiutanmu.core.storage.TxtBookReaderSupport.extractChapterToc(cleanBody)
        }
        val displayLines = remember(cleanBody) {
            cleanBody.replace("\r\n", "\n").replace("\r", "\n").lines()
        }
        val saveReadProgress: () -> Unit = {
            if (scrollState.maxValue > 0) {
                val pct = ((scrollState.value.toFloat() / scrollState.maxValue.toFloat()) * 100f).toInt().coerceIn(0, 100)
                previewScope.launch(Dispatchers.IO) {
                    runCatching { container.database.downloadDao().updateReadProgress(rec.id, pct, System.currentTimeMillis()) }
                }
            }
        }
        var editMode by remember(rec.id) { mutableStateOf(false) }
        var editTitle by remember(rec.id) { mutableStateOf(stripMediaExtension(rec.fileName)) }
        var editBody by remember(rec.id, rawBody) { mutableStateOf(rawBody) }
        androidx.compose.ui.window.Dialog(
            onDismissRequest = {
                saveReadProgress()
                viewingNoteItem = null
            },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(p.background)
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // 独立全屏文档页顶栏：返回 + 标题/进度 + 目录 + 阅读/编辑切换
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircleIconButton(R.drawable.ic_back, stringResource(R.string.aim_back)) {
                        saveReadProgress()
                        viewingNoteItem = null
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stripMediaExtension(rec.fileName),
                            color = p.ink,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (rec.readProgressPercent > 0 && !editMode) {
                            Text(
                                text = stringResource(R.string.coreui_browse_revisit_progress, rec.readProgressPercent),
                                color = p.inkMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    if (!editMode && tocEntries.size > 1) {
                        Spacer(Modifier.width(6.dp))
                        PillButton(
                            text = stringResource(R.string.coreui_book_toc_btn, tocEntries.size),
                            filled = showToc,
                        ) {
                            showToc = !showToc
                        }
                    }
                    if (rec.kind == "NOTE") {
                        Spacer(Modifier.width(6.dp))
                        PillButton(
                            text = stringResource(if (editMode) R.string.action_save else R.string.fin_edit),
                            filled = editMode,
                        ) {
                            if (editMode) {
                                val titleToSave = editTitle.trim().ifBlank { stripMediaExtension(rec.fileName) }
                                val bodyToSave = editBody
                                previewScope.launch {
                                    container.downloads.saveQuickNote(titleToSave, bodyToSave, existingId = rec.id)
                                    loadedFileBody = bodyToSave
                                    editMode = false
                                    context.toast(context.getString(R.string.fin_lib_note_saved))
                                }
                            } else {
                                editTitle = stripMediaExtension(rec.fileName)
                                editBody = rawBody
                                showToc = false
                                editMode = true
                            }
                        }
                    }
                }

                if (editMode) {
                    Column(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        XiuTextField(editTitle, { editTitle = it }, stringResource(R.string.fin_lib_note_title_hint))
                        androidx.compose.material3.OutlinedTextField(
                            value = editBody,
                            onValueChange = { editBody = it },
                            singleLine = false,
                            textStyle = TextStyle(color = p.ink, fontSize = 14.5.sp, lineHeight = 23.sp),
                            shape = RoundedCornerShape(14.dp),
                            colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = p.ink,
                                unfocusedBorderColor = p.hairline,
                                focusedContainerColor = p.surfaceMuted,
                                unfocusedContainerColor = p.surfaceMuted,
                            ),
                            modifier = Modifier.fillMaxWidth().weight(1f),
                        )
                    }
                } else {
                    if (showToc && tocEntries.isNotEmpty()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .xiuSurface(p, RoundedCornerShape(14.dp))
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            tocEntries.forEach { entry ->
                                Text(
                                    text = buildInlineCodeAnnotatedString("${entry.index}. ${entry.title}", p.surfaceMuted, p.ink),
                                    color = p.ink,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            showToc = false
                                            val ratio = if (displayLines.size > 1) {
                                                entry.lineIndex.toFloat() / displayLines.size.toFloat()
                                            } else {
                                                0f
                                            }
                                            previewScope.launch {
                                                val targetPx = (scrollState.maxValue * ratio).toInt().coerceIn(0, scrollState.maxValue)
                                                scrollState.animateScrollTo(targetPx)
                                            }
                                            val pct = (ratio * 100f).toInt().coerceIn(0, 100)
                                            previewScope.launch(Dispatchers.IO) {
                                                runCatching { container.database.downloadDao().updateReadProgress(rec.id, pct, System.currentTimeMillis()) }
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                    androidx.compose.foundation.text.selection.SelectionContainer {
                        Column(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(scrollState)
                                .padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when {
                                loadingFileBody -> Text("…", color = p.inkSecondary, fontSize = 14.sp)
                                cleanBody.isBlank() -> Text(stringResource(R.string.fin_lib_empty_body), color = p.inkSecondary, fontSize = 14.sp)
                                else -> {
                                    val blocks = remember(cleanBody) {
                                        cleanBody.split(Regex("""\n{2,}""")).map { it.trim() }.filter { it.isNotEmpty() }
                                    }
                                    blocks.forEach { blk ->
                                        when {
                                            blk.startsWith("# ") -> Text(
                                                text = buildInlineCodeAnnotatedString(blk.removePrefix("# ").trim(), p.surfaceMuted, p.ink),
                                                color = p.ink,
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.Bold,
                                                lineHeight = 26.sp,
                                            )
                                            blk.startsWith("## ") -> Text(
                                                text = buildInlineCodeAnnotatedString(blk.removePrefix("## ").trim(), p.surfaceMuted, p.ink),
                                                color = p.ink,
                                                fontSize = 15.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                lineHeight = 23.sp,
                                                modifier = Modifier.padding(top = 8.dp),
                                            )
                                            blk.startsWith("- 原文链接：") || blk.startsWith("> 原文链接：") -> {
                                                val urlOnly = blk.substringAfter("：").trim()
                                                val shortHost = com.bx.xiutanmu.core.storage.BrowserSaveBridge.extractNormalizedHost(urlOnly) ?: urlOnly
                                                Text(
                                                    text = "原文链接：$shortHost",
                                                    color = p.inkSecondary,
                                                    fontSize = 12.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            else -> Text(
                                                text = buildInlineCodeAnnotatedString(blk, p.surfaceMuted, p.ink),
                                                color = p.ink,
                                                fontSize = 15.sp,
                                                lineHeight = 25.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewingTextBookItem?.let { rec ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { viewingTextBookItem = null },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            val relatedDocs = remember(rec.id, doneItems, knowledgeMap) {
                com.bx.xiutanmu.core.storage.LocalRelatedRecommender.recommend(
                    target = rec,
                    candidates = doneItems,
                    knowledgeMap = knowledgeMap,
                    limit = 3,
                )
            }
            TextBookReaderOverlay(
                record = rec,
                cachedText = knowledgeMap[rec.id]?.transcript.orEmpty(),
                container = container,
                relatedItems = relatedDocs,
                onOpenRelated = { next ->
                    viewingTextBookItem = null
                    if (next.kind == "NOTE" || next.mimeType.startsWith("text/") || next.fileName.endsWith(".md", true) || next.fileName.endsWith(".txt", true)) {
                        viewingTextBookItem = next
                    } else if (next.mimeType == "application/pdf" || next.fileName.endsWith(".pdf", true)) {
                        withExistingFile(next) { viewingPdfItem = next }
                    } else if (next.fileName.endsWith(".docx", true) || next.mimeType.contains("wordprocessingml", true)) {
                        withExistingFile(next) { viewingTextBookItem = next }
                    } else if (com.bx.xiutanmu.core.storage.SmartFolderEngine.isImageAsset(next.kind, next.mimeType, next.fileName)) {
                        withExistingFile(next) { viewingImageItem = next }
                    } else {
                        withExistingFile(next) { ExternalShare.openFile(context, it, resolvedExternalMime(next)) }
                    }
                },
                onSaveNote = if (rec.kind == "NOTE") {
                    { newTitle, newBody ->
                        uiScope.launch {
                            container.downloads.saveQuickNote(newTitle, newBody, existingId = rec.id)
                            context.toast(context.getString(R.string.fin_lib_note_saved))
                        }
                    }
                } else {
                    null
                },
                onAskAi = { body ->
                    viewingTextBookItem = null
                    val titleClean = stripMediaExtension(rec.fileName)
                    val relatedCtx = com.bx.xiutanmu.core.storage.LocalRelatedRecommender.buildRelatedContextSection(
                        relatedItems = relatedDocs,
                        knowledgeMap = knowledgeMap,
                        isEnglish = isEnglishUi,
                    )
                    container.pendingAiPrompt.value = context.getString(
                        R.string.v13_ask_doc_prompt,
                        titleClean,
                        body.trim().take(3600) + relatedCtx,
                    )
                },
                onTimestampClick = { sec, _ ->
                    val linkedMedia = findLinkedMediaForNote(rec, doneItems)
                    if (linkedMedia != null) {
                        viewingTextBookItem = null
                        withExistingFile(linkedMedia) {
                            onPlayItem(linkedMedia.copy(lastPositionMs = sec * 1000L))
                        }
                    } else {
                        context.toast(context.getString(R.string.v13_no_linked_media))
                    }
                },
                onOpenExternal = {
                    viewingTextBookItem = null
                    withExistingFile(rec) { ExternalShare.openFile(context, it, resolvedExternalMime(rec)) }
                },
                onClose = { viewingTextBookItem = null },
            )
        }
    }

    viewingPdfItem?.let { rec ->
        val uri = rec.contentUri?.let { Uri.parse(it) }
        if (uri != null) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { viewingPdfItem = null },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                PdfReaderOverlay(
                    title = rec.fileName,
                    contentUri = uri,
                    isVault = false,
                    container = container,
                    item = rec,
                    onAiSummarize = {
                        viewingPdfItem = null
                        container.pendingAiPrompt.value =
                            context.getString(R.string.fin_lib_pdf_ai_prompt, rec.id, rec.fileName)
                    },
                    onOpenExternal = {
                        viewingPdfItem = null
                        ExternalShare.openFile(context, uri, resolvedExternalMime(rec))
                    },
                    onClose = { viewingPdfItem = null },
                )
            }
        } else {
            viewingPdfItem = null
        }
    }

    viewingDocxItem?.let { rec ->
        val uri = rec.contentUri?.let { Uri.parse(it) }
        if (uri != null) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { viewingDocxItem = null },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                val relatedDocs = remember(rec.id, doneItems, knowledgeMap) {
                    com.bx.xiutanmu.core.storage.LocalRelatedRecommender.recommend(
                        target = rec,
                        candidates = doneItems,
                        knowledgeMap = knowledgeMap,
                        limit = 3,
                    )
                }
                DocxReaderOverlay(
                    title = rec.fileName,
                    contentUri = uri,
                    isVault = false,
                    container = container,
                    recordId = rec.id,
                    initialProgressPercent = rec.readProgressPercent,
                    relatedItems = relatedDocs,
                    onOpenRelated = { next ->
                        viewingDocxItem = null
                        if (next.kind == "NOTE" || next.mimeType.startsWith("text/") || next.fileName.endsWith(".md", true) || next.fileName.endsWith(".txt", true)) {
                            viewingTextBookItem = next
                        } else if (next.mimeType == "application/pdf" || next.fileName.endsWith(".pdf", true)) {
                            withExistingFile(next) { viewingPdfItem = next }
                        } else if (next.fileName.endsWith(".docx", true) || next.mimeType.contains("wordprocessingml", true)) {
                            withExistingFile(next) { viewingDocxItem = next }
                        } else {
                            withExistingFile(next) { ExternalShare.openFile(context, it, resolvedExternalMime(next)) }
                        }
                    },
                    onAskAi = { body ->
                        viewingDocxItem = null
                        val titleClean = stripMediaExtension(rec.fileName)
                        val relatedCtx = com.bx.xiutanmu.core.storage.LocalRelatedRecommender.buildRelatedContextSection(
                            relatedItems = relatedDocs,
                            knowledgeMap = knowledgeMap,
                            isEnglish = isEnglishUi,
                        )
                        container.pendingAiPrompt.value = context.getString(
                            R.string.v13_ask_doc_prompt,
                            titleClean,
                            body.trim().take(3600) + relatedCtx,
                        )
                    },
                    onOpenExternal = {
                        viewingDocxItem = null
                        ExternalShare.openFile(context, uri, resolvedExternalMime(rec))
                    },
                    onClose = { viewingDocxItem = null },
                )
            }
        } else {
            viewingDocxItem = null
        }
    }

    viewingImageItem?.let { rec ->
        val uriStr = rec.contentUri
        if (!uriStr.isNullOrBlank()) {
            androidx.compose.ui.window.Dialog(
                onDismissRequest = { viewingImageItem = null },
                properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                ImageViewerOverlay(
                    title = rec.fileName,
                    contentUri = uriStr,
                    container = container,
                    onShare = {
                        withExistingFile(rec) {
                            ExternalShare.shareFile(context, it, resolvedExternalMime(rec), displayNameHint = rec.fileName)
                        }
                    },
                    onSaveToGallery = {
                        withExistingFile(rec) { sourceUri ->
                            uiScope.launch {
                                val ok = runCatching {
                                    val mime = resolvedExternalMime(rec).takeIf { it.startsWith("image/") } ?: "image/jpeg"
                                    val localPath = com.bx.xiutanmu.core.download.ThumbnailCache.resolveLocalFilePath(sourceUri.toString())
                                    container.mediaStore.publishToSystemGallery(
                                        displayName = rec.fileName,
                                        mimeType = mime,
                                        kind = com.bx.xiutanmu.core.sniffer.MediaKind.IMAGE,
                                    ) { out ->
                                        val input = if (localPath != null) {
                                            java.io.File(localPath).inputStream()
                                        } else {
                                            context.contentResolver.openInputStream(sourceUri)
                                                ?: throw java.io.IOException("无法读取图片源")
                                        }
                                        input.use { it.copyTo(out, 64 * 1024) }
                                    }
                                    true
                                }.getOrDefault(false)
                                context.toast(
                                    context.getString(
                                        if (ok) R.string.v13_image_saved_gallery else R.string.v13_image_save_failed,
                                    ),
                                )
                            }
                        }
                    },
                    onOpenExternal = {
                        viewingImageItem = null
                        withExistingFile(rec) {
                            ExternalShare.openFile(context, it, resolvedExternalMime(rec))
                        }
                    },
                    onMoveToTrash = {
                        container.downloads.moveToTrash(rec.id)
                        undoTrashIds = listOf(rec.id)
                        viewingImageItem = null
                    },
                    onClose = { viewingImageItem = null },
                )
            }
        } else {
            viewingImageItem = null
        }
    }

    // 自建分类标签弹窗
    tagDialogIds?.let { ids ->
        var tagText by remember { mutableStateOf("") }
        XiuDialog(onDismiss = { tagDialogIds = null }, title = stringResource(R.string.library_action_set_tag)) {
            XiuTextField(tagText, { tagText = it }, stringResource(R.string.library_tag_hint))
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.action_cancel), textOnly = true) { tagDialogIds = null }
                PillButton(stringResource(R.string.action_save), filled = true) {
                    val snap = doneItems.filter { it.id in ids }.map { it.id to it.tag }
                    container.downloads.setTag(ids, tagText)
                    undoTagSnapshot = snap
                    tagDialogIds = null
                    selectedIds = emptySet()
                }
            }
        }
    }

    // 条目在 30 天回收站中：绝不报错「文件已删除或移动」，直接提示可恢复
    inTrashPromptRecord?.let { (rec, pendingAction) ->
        XiuDialog(
            onDismiss = { inTrashPromptRecord = null },
            title = stringResource(R.string.v13_in_trash_title),
        ) {
            Text(
                stringResource(R.string.v13_in_trash_desc, stripMediaExtension(rec.fileName)),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.fin_cancel), textOnly = true) { inTrashPromptRecord = null }
                PillButton(stringResource(R.string.v13_in_trash_restore_open), filled = true) {
                    inTrashPromptRecord = null
                    container.downloads.restoreFromTrash(listOf(rec.id))
                    rec.contentUri?.let { u ->
                        runCatching { pendingAction(Uri.parse(u)) }
                    }
                }
            }
        }
    }

    // 文件缺失提示（区分已确实缺失的库内副本：提供保留 / 重新定位 / 移除）
    missingRecord?.let { rec ->
        XiuDialog(onDismiss = { missingRecord = null }, title = stringResource(R.string.library_missing_title)) {
            Text(stringResource(R.string.library_missing_desc, stripMediaExtension(rec.fileName)), color = p.inkSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.library_keep_record), textOnly = true) { missingRecord = null }
                PillButton(stringResource(R.string.v13_missing_relocate_btn)) {
                    relocatingRecordId = rec.id
                    missingRecord = null
                    relocatePicker.launch(arrayOf("*/*"))
                }
                PillButton(stringResource(R.string.library_delete_record), filled = true) {
                    container.downloads.deleteRecord(rec.id)
                    missingRecord = null
                }
            }
        }
    }

    // 排序与视图毛玻璃底抽屉（大号胶囊双段选择：排序字段 + 视图模式）
    if (showSortSheet) {
        XiuBottomSheet(
            onDismiss = { showSortSheet = false },
            title = stringResource(R.string.library_sort_sheet_title),
        ) {
            Text(stringResource(R.string.library_sort_field_label), color = p.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LibrarySort.entries.forEach { s ->
                    val active = sort == s
                    PillButton(
                        text = stringResource(s.labelRes),
                        filled = active,
                    ) {
                        sort = s
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.library_view_mode_label), color = p.inkSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    text = stringResource(R.string.library_view_grid),
                    filled = viewMode != "list",
                    modifier = Modifier.weight(1f),
                ) {
                    container.appScope.launch { container.settings.setLibraryViewMode("grid") }
                }
                PillButton(
                    text = stringResource(R.string.library_view_list),
                    filled = viewMode == "list",
                    modifier = Modifier.weight(1f),
                ) {
                    container.appScope.launch { container.settings.setLibraryViewMode("list") }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton(stringResource(R.string.settings_done), filled = true) { showSortSheet = false }
            }
        }
    }

    // 全部标签抽屉（顶部搜索 + FlowRow 自动换行 + tnum 条数 + 长按/管理态重命名与删除 + 底部清除/新建）
    if (showTagsSheet) {
        var tagSearch by remember { mutableStateOf("") }
        var managing by remember { mutableStateOf(false) }
        var renameTarget by remember { mutableStateOf<String?>(null) }
        var renameInput by remember { mutableStateOf("") }

        val visibleTags = remember(tagCounts, tagSearch) {
            val q = tagSearch.trim().lowercase()
            if (q.isEmpty()) tagCounts else tagCounts.filter { it.key.lowercase().contains(q) }
        }

        XiuBottomSheet(
            onDismiss = { showTagsSheet = false },
            title = stringResource(R.string.library_tags_sheet_title),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    XiuTextField(tagSearch, { tagSearch = it }, stringResource(R.string.library_tags_search_hint))
                }
                if (tagCounts.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    PillButton(
                        if (managing) stringResource(R.string.settings_done) else stringResource(R.string.library_tags_manage),
                        outlined = !managing,
                        filled = managing,
                    ) { managing = !managing }
                }
            }
            Spacer(Modifier.height(12.dp))
            if (visibleTags.isEmpty()) {
                Text(
                    stringResource(R.string.library_tags_empty),
                    color = p.inkSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 14.dp),
                )
            } else {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    visibleTags.forEach { (tag, count) ->
                        val active = selectedTag == tag
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(if (active) p.ink else p.surfaceMuted)
                                .combinedClickable(
                                    onClick = {
                                        SiftkeepHaptics.tick(view)
                                        if (managing) {
                                            renameTarget = tag
                                            renameInput = tag
                                        } else {
                                            selectedTag = tag
                                            showTagsSheet = false
                                        }
                                    },
                                    onLongClick = {
                                        SiftkeepHaptics.tick(view)
                                        renameTarget = tag
                                        renameInput = tag
                                    },
                                )
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$tag · $count",
                                color = if (active) p.onInk else p.ink,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            if (managing) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "×",
                                    color = if (active) p.onInk else p.inkSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable {
                                        val affected = doneItems.filter { it.tag == tag }
                                        if (affected.isNotEmpty()) {
                                            undoTagSnapshot = affected.map { it.id to it.tag }
                                            container.downloads.setTag(affected.map { it.id }, "")
                                        }
                                        if (selectedTag == tag) selectedTag = null
                                    },
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.library_tags_clear), textOnly = true) {
                    selectedTag = null
                    showTagsSheet = false
                }
                Spacer(Modifier.weight(1f))
                PillButton(stringResource(R.string.library_tags_new), filled = true) {
                    showTagsSheet = false
                    val targetId = doneItems.firstOrNull()?.id
                    if (targetId != null) {
                        tagDialogIds = listOf(targetId)
                    } else {
                        context.toast(context.getString(R.string.library_empty_tagline))
                    }
                }
            }
        }

        renameTarget?.let { oldTag ->
            XiuDialog(onDismiss = { renameTarget = null }, title = stringResource(R.string.library_tags_rename)) {
                XiuTextField(renameInput, { renameInput = it }, stringResource(R.string.library_tag_hint))
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(stringResource(R.string.library_tags_delete), textOnly = true) {
                        val affected = doneItems.filter { it.tag == oldTag }
                        if (affected.isNotEmpty()) {
                            undoTagSnapshot = affected.map { it.id to it.tag }
                            container.downloads.setTag(affected.map { it.id }, "")
                        }
                        if (selectedTag == oldTag) selectedTag = null
                        renameTarget = null
                    }
                    Spacer(Modifier.weight(1f))
                    PillButton(stringResource(R.string.action_cancel), textOnly = true) { renameTarget = null }
                    PillButton(stringResource(R.string.action_save), filled = true) {
                        val newName = renameInput.trim()
                        if (newName.isNotEmpty() && newName != oldTag) {
                            val affected = doneItems.filter { it.tag == oldTag }
                            if (affected.isNotEmpty()) {
                                undoTagSnapshot = affected.map { it.id to it.tag }
                                container.downloads.setTag(affected.map { it.id }, newName)
                            }
                            if (selectedTag == oldTag) selectedTag = newName
                        }
                        renameTarget = null
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssetGridCard(
    rec: DownloadEntity,
    container: AppContainer,
    selected: Boolean,
    missing: Boolean = false,
    noteExcerpt: String? = null,
    transcriptMatch: com.bx.xiutanmu.core.ai.TranscriptMatch? = null,
    searchHit: com.bx.xiutanmu.core.storage.LibrarySearchHit? = null,
    onJumpSec: (Int) -> Unit = {},
    onResumeRead: () -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val p = Xiu.palette
    val placeholderSpec = remember(rec.kind, rec.mimeType, rec.fileName) {
        com.bx.xiutanmu.core.storage.SmartFolderEngine.resolvePlaceholderSpec(rec.kind, rec.mimeType, rec.fileName)
    }
    val isAudio = placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.AUDIO
    val isImage = placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.IMAGE
    val isNote = rec.kind == "NOTE"
    val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
    val shouldLoadThumb = !isNote && (
        placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.VIDEO ||
            isAudio ||
            isImage ||
            isPdf
        )
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(rec.id, rec.contentUri, shouldLoadThumb) {
        if (!shouldLoadThumb) return@LaunchedEffect
        val uri = rec.contentUri ?: return@LaunchedEffect
        thumb = container.thumbnails.load(rec.id, uri, isAudio, isPdf = isPdf, isImage = isImage)
    }

    // 滤光无框封面单元：封面本身作为独立视觉卡片，标题安静落于图下空白，去掉硬边框货架感
    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (missing) 0.45f else 1f)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .then(if (selected) Modifier.border(2.dp, p.ink, RoundedCornerShape(XiuRadius.Cover)) else Modifier)
                .clip(RoundedCornerShape(XiuRadius.Cover))
                .background(if (isNote) p.surface else p.surfaceMuted),
            contentAlignment = if (isNote) Alignment.TopStart else Alignment.Center,
        ) {
            val bmp = thumb
            if (isNote) {
                // 纸感文字预览卡：淡底色 + 左上角轻角标「笔记」+ 正文前 2–3 行摘要，绝不渲染视频播放三角
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(p.surfaceMuted)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(stringResource(R.string.fin_lib_badge_note), color = p.inkSecondary, fontSize = 9.5.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(
                        noteExcerpt?.trim().orEmpty().ifEmpty { stringResource(R.string.fin_lib_note_tap_hint) },
                        color = p.inkSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.5.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = rec.fileName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LibraryPlaceholderCover(rec = rec, spec = placeholderSpec, compact = false)
            }
            // 右下角半透明毛玻璃黑底（#99000000 + tnum + 8dp 圆角）
            val durLabel = formatDuration(rec.durationMs / 1000.0)
            if (durLabel != null) {
                Text(
                    durLabel,
                    color = Color(0xFFF4F3EF),
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(Color(0x99000000), RoundedCornerShape(XiuRadius.Badge))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (rec.isFavorite) {
                Text(
                    "★",
                    color = Color(0xFFEDEDEB),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color(0x99111110), CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stripMediaExtension(rec.fileName),
                    color = p.ink,
                    fontSize = 12.5.sp,
                    lineHeight = 16.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                val normTag = normalizeComplianceTag(rec.tag)
                val chapterCount = remember(noteExcerpt) {
                    com.bx.xiutanmu.core.storage.MarkdownAutoFormatter.extractChapterCount(noteExcerpt)
                }
                val isNoteCard = rec.kind == "NOTE" || rec.mimeType.startsWith("text/")
                val sub = when {
                    chapterCount > 1 -> stringResource(R.string.coreui_book_chapters_count, chapterCount)
                    isNoteCard -> formatNoteRelativeTime(rec.createdAt)
                    else -> listOfNotNull(formatBytes(rec.totalBytes), normTag.takeIf { it.isNotBlank() }?.let { "#$it" }).joinToString(" · ")
                }
                Text(
                    sub,
                    color = p.inkSecondary,
                    fontSize = 10.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                "⋯",
                color = p.inkSecondary,
                fontSize = 15.sp,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onMore).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
        if (transcriptMatch != null) {
            val stamp = "%02d:%02d".format(transcriptMatch.timeSec / 60, transcriptMatch.timeSec % 60)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.surfaceMuted)
                    .clickable { onJumpSec(transcriptMatch.timeSec) }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stamp,
                    color = p.ink,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    transcriptMatch.snippet,
                    color = p.inkSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        } else if (searchHit != null && searchHit.source != com.bx.xiutanmu.core.storage.LibraryMatchSource.FILENAME) {
            val badgeLabel = when (searchHit.source) {
                com.bx.xiutanmu.core.storage.LibraryMatchSource.HIGHLIGHT -> stringResource(R.string.v12_match_highlight)
                com.bx.xiutanmu.core.storage.LibraryMatchSource.TAG -> stringResource(R.string.v12_match_tag)
                com.bx.xiutanmu.core.storage.LibraryMatchSource.DOMAIN -> stringResource(R.string.v12_match_domain)
                else -> stringResource(R.string.v12_match_body)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.surfaceMuted)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    badgeLabel,
                    color = p.ink,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    searchHit.snippet,
                    color = p.inkSecondary,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (com.bx.xiutanmu.core.storage.LibrarySearchEngine.isResumableDocument(rec)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, bottom = 9.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(p.surfaceMuted)
                    .clickable(onClick = onResumeRead)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.v12_resume_progress, rec.readProgressPercent),
                    color = p.inkSecondary,
                    fontSize = 10.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    stringResource(R.string.v12_resume_btn),
                    color = p.ink,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** 列表视图单行卡片（笔记/文本文档严禁渲染播放三角，展示淡色便签缩略图 + 正文摘要） */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssetListRow(
    rec: DownloadEntity,
    container: AppContainer,
    selected: Boolean,
    noteExcerpt: String? = null,
    transcriptMatch: com.bx.xiutanmu.core.ai.TranscriptMatch? = null,
    searchHit: com.bx.xiutanmu.core.storage.LibrarySearchHit? = null,
    onJumpSec: (Int) -> Unit = {},
    onResumeRead: () -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val p = Xiu.palette
    val placeholderSpec = remember(rec.kind, rec.mimeType, rec.fileName) {
        com.bx.xiutanmu.core.storage.SmartFolderEngine.resolvePlaceholderSpec(rec.kind, rec.mimeType, rec.fileName)
    }
    val isAudio = placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.AUDIO
    val isNote = rec.kind == "NOTE"
    val isNoteOrDoc = isNote || placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.DOCUMENT
    val isImage = placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.IMAGE
    val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
    val shouldLoadThumb = !isNote && (
        placeholderSpec.type == com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.VIDEO ||
            isAudio ||
            isImage ||
            isPdf
        )
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rec.id, rec.contentUri, shouldLoadThumb) {
        if (!shouldLoadThumb) return@LaunchedEffect
        val uri = rec.contentUri ?: return@LaunchedEffect
        thumb = container.thumbnails.load(rec.id, uri, isAudio, isPdf = isPdf, isImage = isImage)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (selected) Modifier.border(2.dp, p.ink, RoundedCornerShape(XiuRadius.Card)) else Modifier)
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.5.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 76.dp, height = 52.dp)
                .clip(RoundedCornerShape(XiuRadius.Cover))
                .background(if (isNote) p.surface else p.surfaceMuted),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = thumb
            if (isNote) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(4.dp),
                ) {
                    XiuIcon(R.drawable.ic_article, size = 18.dp, tint = p.inkSecondary, contentDescription = null)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.fin_lib_badge_note),
                        color = p.inkMuted,
                        fontSize = 9.5.sp,
                        maxLines = 1,
                    )
                }
            } else if (bmp != null) {
                Image(bmp.asImageBitmap(), contentDescription = stripMediaExtension(rec.fileName), contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                LibraryPlaceholderCover(rec = rec, spec = placeholderSpec, compact = true)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(stripMediaExtension(rec.fileName), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (isNoteOrDoc && !noteExcerpt.isNullOrBlank()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    noteExcerpt.trim(),
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(3.dp))
            val isNoteRow = rec.kind == "NOTE" || rec.mimeType.startsWith("text/")
            val sub = if (isNoteRow) {
                formatNoteRelativeTime(rec.createdAt)
            } else {
                listOfNotNull(
                    if (isNoteOrDoc) null else formatDuration(rec.durationMs / 1000.0),
                    formatBytes(rec.totalBytes),
                    rec.tag.takeIf { it.isNotBlank() }?.let { "#$it" },
                ).joinToString(" · ")
            }
            Text(sub, color = p.inkMuted, fontSize = 11.sp, style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (transcriptMatch != null) {
                val stamp = "%02d:%02d".format(transcriptMatch.timeSec / 60, transcriptMatch.timeSec % 60)
                Spacer(Modifier.height(4.dp))
                Text(
                    "$stamp · ${transcriptMatch.snippet}",
                    color = p.ink,
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(p.surfaceMuted)
                        .clickable { onJumpSec(transcriptMatch.timeSec) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            } else if (searchHit != null && searchHit.source != com.bx.xiutanmu.core.storage.LibraryMatchSource.FILENAME) {
                val badgeLabel = when (searchHit.source) {
                    com.bx.xiutanmu.core.storage.LibraryMatchSource.HIGHLIGHT -> stringResource(R.string.v12_match_highlight)
                    com.bx.xiutanmu.core.storage.LibraryMatchSource.TAG -> stringResource(R.string.v12_match_tag)
                    com.bx.xiutanmu.core.storage.LibraryMatchSource.DOMAIN -> stringResource(R.string.v12_match_domain)
                    else -> stringResource(R.string.v12_match_body)
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(p.surfaceMuted)
                        .clickable(onClick = onClick)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        badgeLabel,
                        color = p.ink,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        searchHit.snippet,
                        color = p.inkSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (com.bx.xiutanmu.core.storage.LibrarySearchEngine.isResumableDocument(rec)) {
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(p.surfaceMuted)
                        .clickable(onClick = onResumeRead)
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.v12_resume_progress, rec.readProgressPercent),
                        color = p.inkSecondary,
                        fontSize = 10.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.v12_resume_btn),
                        color = p.ink,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Text(
            "⋯",
            color = p.inkSecondary,
            fontSize = 16.sp,
            modifier = Modifier.clip(CircleShape).clickable(onClick = onMore).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** 底部悬浮迷你续播条（20dp 圆角实底裁切 + 左 40dp 缩略图 + 中单行标题与等宽进度 + 右播放/下一条/关闭 + 底边极细进度线） */
@Composable
internal fun FloatingMiniPlayerBar(
    rec: DownloadEntity,
    container: AppContainer,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    showNext: Boolean,
    onClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rec.id, rec.contentUri) {
        val uri = rec.contentUri ?: return@LaunchedEffect
        val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
        val isImage = com.bx.xiutanmu.core.storage.SmartFolderEngine.isImageAsset(rec.kind, rec.mimeType, rec.fileName)
        thumb = container.thumbnails.load(rec.id, uri, isAudio, isPdf = isPdf, isImage = isImage)
    }
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val posStr = formatDuration(positionMs / 1000.0) ?: "00:00"
    val durStr = formatDuration(durationMs / 1000.0)
    val subText = if (durStr != null) "$posStr / $durStr" else posStr
    val barShape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .xiuSurface(p, barShape, elevation = 6.dp, opaque = true)
            .clip(barShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(58.dp)
                .padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左侧 40x40dp 圆角缩略图（CenterCrop 不变形）
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.surfaceMuted),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = thumb
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = stripMediaExtension(rec.fileName),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val tinySpec = remember(rec.kind, rec.mimeType, rec.fileName) {
                        com.bx.xiutanmu.core.storage.SmartFolderEngine.resolvePlaceholderSpec(rec.kind, rec.mimeType, rec.fileName)
                    }
                    LibraryPlaceholderCover(rec = rec, spec = tinySpec, compact = true, tiny = true)
                }
            }
            Spacer(Modifier.width(10.dp))
            // 中间：单行标题 + 等宽进度副标题
            Column(Modifier.weight(1f)) {
                Text(
                    stripMediaExtension(rec.fileName),
                    color = p.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    subText,
                    color = p.inkMuted,
                    fontSize = 11.sp,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                )
            }
            // 右侧：播放/继续 + 下一条（播单中）+ 关闭 ×
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(p.ink)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(
                    res = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    size = 16.dp,
                    tint = p.onInk,
                    contentDescription = stringResource(if (isPlaying) R.string.fin_lib_cd_pause else R.string.fin_lib_cd_resume),
                )
            }
            if (showNext) {
                Spacer(Modifier.width(2.dp))
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onNext),
                    contentAlignment = Alignment.Center,
                ) {
                    XiuIcon(
                        res = R.drawable.ic_skip_next,
                        size = 17.dp,
                        tint = p.ink,
                        contentDescription = stringResource(R.string.fin_lib_cd_next),
                    )
                }
            }
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(
                    res = R.drawable.ic_close,
                    size = 15.dp,
                    tint = p.inkMuted,
                    contentDescription = stringResource(R.string.fin_lib_cd_hide_mini),
                )
            }
        }
        // 底边嵌入极细 2dp 播放进度线
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(p.surfaceMuted),
        ) {
            if (progress > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .height(2.dp)
                        .background(p.ink),
                )
            }
        }
    }
}

@Composable
private fun FilterChipPill(label: String, active: Boolean, onClick: () -> Unit) {
    val p = Xiu.palette
    Box(
        Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(if (active) p.ink else p.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal)
    }
}

/** 右上角「媒体检测与任务」图标（带数字角标） */
@Composable
fun ProcessBadgeButton(count: Int, onClick: () -> Unit) {
    val p = Xiu.palette
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        XiuIcon(R.drawable.ic_nav_sniff, size = 21.dp, contentDescription = stringResource(R.string.fin_lib_cd_tasks))
        if (count > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 2.dp)
                    .background(p.ink, CircleShape)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (count > 99) "99+" else "$count", color = p.onInk, fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** 笔记卡片底部友好时间格式化（刚刚 / X 分钟前 / 今天 HH:mm / 昨天 HH:mm / MM-dd HH:mm） */
private fun formatNoteRelativeTime(createdAtMs: Long): String {
    val isEn = java.util.Locale.getDefault().language.equals("en", true)
    if (createdAtMs <= 0L) return if (isEn) "Just now" else "刚刚"
    val now = System.currentTimeMillis()
    val diffSec = ((now - createdAtMs) / 1000L).coerceAtLeast(0L)
    if (diffSec < 60L) return if (isEn) "Just now" else "刚刚"
    if (diffSec < 3600L) {
        val m = diffSec / 60L
        return if (isEn) "${m}m ago" else "${m} 分钟前"
    }
    val calNow = java.util.Calendar.getInstance()
    val calItem = java.util.Calendar.getInstance().apply { timeInMillis = createdAtMs }
    val hhmm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(createdAtMs))
    val sameYear = calNow.get(java.util.Calendar.YEAR) == calItem.get(java.util.Calendar.YEAR)
    val dayDiff = calNow.get(java.util.Calendar.DAY_OF_YEAR) - calItem.get(java.util.Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> if (isEn) "Today $hhmm" else "今天 $hhmm"
        sameYear && dayDiff == 1 -> if (isEn) "Yesterday $hhmm" else "昨天 $hhmm"
        else -> java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(createdAtMs))
    }
}

/** 外部应用打开/分享时的规范 MIME 兜底，防止旧记录存了 octet-stream 导致无法拉起 Word/WPS */
private fun resolvedExternalMime(rec: DownloadEntity): String =
    com.bx.xiutanmu.core.storage.SmartFolderEngine.resolveMimeAndKind(rec.mimeType, rec.fileName).first

/**
 * 库卡片统一无缩略图占位封面：
 * 严格按 kind / mimeType / 文件扩展名分支渲染，绝不统一兜底成视频播放图标。
 */
@Composable
private fun LibraryPlaceholderCover(
    rec: DownloadEntity,
    spec: com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderSpec,
    compact: Boolean = false,
    tiny: Boolean = false,
) {
    val p = Xiu.palette
    val iconSize = when {
        tiny -> 18.dp
        compact -> 20.dp
        else -> 26.dp
    }
    when (spec.type) {
        com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.VIDEO -> {
            XiuIcon(R.drawable.ic_video, size = iconSize, tint = p.inkMuted, contentDescription = null)
        }
        com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.AUDIO -> {
            Image(
                painter = painterResource(R.drawable.cover_audio_disc),
                contentDescription = stripMediaExtension(rec.fileName),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.IMAGE -> {
            XiuIcon(R.drawable.ic_image, size = iconSize, tint = p.inkMuted, contentDescription = null)
        }
        com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.DOCUMENT -> {
            val (badgeBg, badgeFg) = documentBadgeColors(spec.docBadgeStyle, p.isDark)
            val label = spec.docBadgeLabel
            if (tiny) {
                XiuIcon(R.drawable.ic_article, size = 18.dp, tint = badgeFg, contentDescription = null)
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(if (compact) 4.dp else 8.dp),
                ) {
                    XiuIcon(
                        R.drawable.ic_article,
                        size = if (compact) 18.dp else 24.dp,
                        tint = badgeFg,
                        contentDescription = null,
                    )
                    if (!label.isNullOrBlank()) {
                        Spacer(Modifier.height(if (compact) 3.dp else 6.dp))
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(if (compact) 4.dp else 6.dp))
                                .background(badgeBg)
                                .padding(
                                    horizontal = if (compact) 5.dp else 7.dp,
                                    vertical = if (compact) 1.dp else 2.dp,
                                ),
                        ) {
                            Text(
                                text = label,
                                color = badgeFg,
                                fontSize = if (compact) 8.5.sp else 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        com.bx.xiutanmu.core.storage.SmartFolderEngine.LibraryPlaceholderType.GENERIC -> {
            XiuIcon(R.drawable.ic_file, size = iconSize, tint = p.inkMuted, contentDescription = null)
        }
    }
}

/** 文档角标淡色配色（温润纸白 / 暗房双主题协调） */
private fun documentBadgeColors(
    style: com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle,
    isDark: Boolean,
): Pair<Color, Color> = when (style) {
    // DOC / DOCX：蓝灰
    com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle.WORD ->
        if (isDark) Color(0xFF243242) to Color(0xFF9BB8D8) else Color(0xFFE8EEF5) to Color(0xFF3F5D7D)
    // PDF：砖红
    com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle.PDF ->
        if (isDark) Color(0xFF3E2624) to Color(0xFFE29990) else Color(0xFFF5E9E7) to Color(0xFF9E473E)
    // XLS / XLSX / CSV：墨绿
    com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle.SHEET ->
        if (isDark) Color(0xFF21362B) to Color(0xFF8EC7A9) else Color(0xFFE7F1EB) to Color(0xFF346B50)
    // PPT / PPTX：暖橙
    com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle.SLIDE ->
        if (isDark) Color(0xFF3F2D20) to Color(0xFFE4AA7D) else Color(0xFFF6EDE4) to Color(0xFFA65E2E)
    // TXT / MD / 其他：素灰
    com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle.TEXT,
    com.bx.xiutanmu.core.storage.SmartFolderEngine.DocumentBadgeStyle.OTHER,
    -> if (isDark) Color(0xFF2C2C2A) to Color(0xFFB7B7B2) else Color(0xFFECECE9) to Color(0xFF5E5E5A)
}
