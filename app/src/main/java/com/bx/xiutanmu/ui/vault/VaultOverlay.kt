package com.bx.xiutanmu.ui.vault

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.biometrics.BiometricPrompt
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.CancellationSignal
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import java.util.function.Consumer
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.vault.VaultItem
import com.bx.xiutanmu.core.vault.VaultPinAuth
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuSecretField
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 本地加密保险箱全屏二级页（物理隔离硬红线）：
 * - 全程强制 Window FLAG_SECURE 防截屏、防录屏、防多任务预览；
 * - 支持系统原生 BiometricPrompt（指纹/面容）+ 加盐 PBKDF2 6 位数字备用 PIN；
 * - 切后台自动重新上锁（默认立即 / 可选 1 分钟）并安全覆写清理所有解密临时文件；
 * - 保险箱内文件与播放状态绝不进入 AI 工具检索、记忆层、全文索引、播单或呼吸光标。
 */
@Composable
fun VaultOverlay(
    container: AppContainer,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var isScreenBeingRecorded by remember { mutableStateOf(false) }
    var privacyShieldActive by remember { mutableStateOf(false) }

    // 全程强制 FLAG_SECURE + 最近任务防截屏（API 33+）+ 系统录屏实时感知（API 35+），离开页面自动恢复并清理临时解密文件
    DisposableEffect(context) {
        val activity = context as? Activity
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { activity?.setRecentsScreenshotEnabled(false) }
        }
        var recordingCallback: Consumer<Int>? = null
        val wm = activity?.windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && wm != null) {
            val cb = Consumer<Int> { state ->
                isScreenBeingRecorded = (state == WindowManager.SCREEN_RECORDING_STATE_VISIBLE)
            }
            recordingCallback = cb
            runCatching {
                val initial = wm.addScreenRecordingCallback(ContextCompat.getMainExecutor(context), cb)
                isScreenBeingRecorded = (initial == WindowManager.SCREEN_RECORDING_STATE_VISIBLE)
            }
        }
        onDispose {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && wm != null && recordingCallback != null) {
                runCatching { wm.removeScreenRecordingCallback(recordingCallback!!) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                runCatching { activity?.setRecentsScreenshotEnabled(true) }
            }
            window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            container.vault.lockAndWipeMemory()
        }
    }

    var hasPin by remember { mutableStateOf(container.vault.hasPin()) }
    var unlocked by remember { mutableStateOf(false) }
    var autoLockMs by remember { mutableLongStateOf(container.vault.getAutoLockDelayMs()) }
    var backgroundAtMs by remember { mutableLongStateOf(0L) }
    var previewingItem by remember { mutableStateOf<VaultItem?>(null) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var actionItem by remember { mutableStateOf<VaultItem?>(null) }
    var confirmExportItem by remember { mutableStateOf<VaultItem?>(null) }
    var confirmDeleteItem by remember { mutableStateOf<VaultItem?>(null) }

    // 强化离屏上锁与明文清理：ON_PAUSE 立即盖上纯黑遮罩并清理临时缓存，防止最近任务卡片残留明文缩略图
    DisposableEffect(lifecycleOwner, unlocked, autoLockMs) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> {
                    privacyShieldActive = true
                    container.vault.wipeTempCache()
                    if (unlocked) {
                        backgroundAtMs = System.currentTimeMillis()
                        if (autoLockMs <= 0L) {
                            actionItem = null
                            confirmExportItem = null
                            confirmDeleteItem = null
                            showSettingsSheet = false
                            previewingItem = null
                            unlocked = false
                            container.vault.lockAndWipeMemory()
                        }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    privacyShieldActive = true
                    if (unlocked && backgroundAtMs == 0L) {
                        backgroundAtMs = System.currentTimeMillis()
                    }
                    if (unlocked && autoLockMs <= 0L) {
                        actionItem = null
                        confirmExportItem = null
                        confirmDeleteItem = null
                        showSettingsSheet = false
                        previewingItem = null
                        unlocked = false
                        container.vault.lockAndWipeMemory()
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    if (unlocked && backgroundAtMs > 0L && autoLockMs > 0L) {
                        if (System.currentTimeMillis() - backgroundAtMs >= autoLockMs) {
                            actionItem = null
                            confirmExportItem = null
                            confirmDeleteItem = null
                            showSettingsSheet = false
                            previewingItem = null
                            unlocked = false
                            container.vault.lockAndWipeMemory()
                        }
                    }
                    backgroundAtMs = 0L
                    privacyShieldActive = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(unlocked) {
        if (unlocked) {
            container.vault.refreshIndex()
        }
    }

    val items by container.vault.items.collectAsStateWithLifecycle()
    var importing by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        importing = true
        scope.launch {
            var ok = 0
            uris.forEach { uri ->
                val res = container.vault.importFromUri(uri)
                if (res.isSuccess) ok++
            }
            importing = false
            context.toast(
                if (ok > 0) context.getString(R.string.mvp_vault_imported_toast, ok)
                else context.getString(R.string.mvp_vault_import_fail_toast),
            )
        }
    }

    BackHandler {
        if (previewingItem != null) {
            previewingItem = null
            container.vault.wipeTempCache()
        } else {
            onClose()
        }
    }

    // 保险箱内部安全预览层（独立 MediaPlayer/Image，全程 FLAG_SECURE + SurfaceView.setSecure，不写库进度、不触发呼吸光标）
    previewingItem?.let { item ->
        VaultSecurePreview(
            container = container,
            item = item,
            obscured = isScreenBeingRecorded || privacyShieldActive,
            recordingDetected = isScreenBeingRecorded,
            onClose = {
                previewingItem = null
                container.vault.wipeTempCache()
            },
        )
        return
    }

    Box(Modifier.fillMaxSize()) {
        MistBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // 顶栏：左「返回 + 加密保险箱 + 数量徽标」，右只留「+ 移入」「锁定/安全」
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, stringResource(R.string.mvp_vault_close_desc), onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(stringResource(R.string.mvp_vault_title), color = p.ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    if (unlocked) {
                        Text(
                            "${items.size}",
                            color = p.inkSecondary,
                            fontSize = 11.5.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(p.surfaceMuted)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                if (unlocked) {
                    CircleIconButton(R.drawable.ic_add, stringResource(R.string.mvp_vault_import_desc)) {
                        SiftkeepHaptics.tick(view)
                        importLauncher.launch(arrayOf("video/*", "audio/*", "image/*", "application/pdf"))
                    }
                    Spacer(Modifier.width(4.dp))
                    CircleIconButton(R.drawable.ic_shield, stringResource(R.string.mvp_vault_settings_desc)) {
                        SiftkeepHaptics.tick(view)
                        showSettingsSheet = true
                    }
                }
            }

            if (unlocked) {
                // 紧凑安全提示胶囊 + 克制的本地存储边界提示
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 14.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        stringResource(R.string.mvp_vault_banner),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.mvp_vault_local_boundary_notice),
                        color = p.inkMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.5.sp,
                    )
                }
            }

            if (!hasPin) {
                VaultSetupPinPane(
                    onPinSaved = { pin ->
                        scope.launch {
                            container.vault.setPin(pin).fold(
                                onSuccess = {
                                    hasPin = true
                                    unlocked = true
                                    SiftkeepHaptics.confirm(view)
                                    context.toast(context.getString(R.string.mvp_vault_pin_set_toast))
                                },
                                onFailure = { context.toast(it.message ?: context.getString(R.string.mvp_vault_pin_set_fail)) },
                            )
                        }
                    },
                )
            } else if (!unlocked) {
                VaultUnlockPane(
                    onBiometricClick = {
                        triggerBiometricUnlock(
                            context = context,
                            onSuccess = {
                                SiftkeepHaptics.confirm(view)
                                unlocked = true
                            },
                            onError = { msg -> context.toast(msg) },
                        )
                    },
                    onVerifyPin = { pin, onFail ->
                        scope.launch {
                            if (container.vault.verifyPin(pin)) {
                                SiftkeepHaptics.confirm(view)
                                unlocked = true
                            } else {
                                SiftkeepHaptics.reject(view)
                                onFail(context.getString(R.string.mvp_vault_pin_wrong))
                            }
                        }
                    },
                )
            } else {
                if (importing) {
                    Text(
                        stringResource(R.string.mvp_vault_importing),
                        color = p.inkSecondary,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    )
                }
                if (items.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            androidx.compose.foundation.Image(
                                painter = androidx.compose.ui.res.painterResource(R.drawable.mascot_vault),
                                contentDescription = null,
                                modifier = Modifier.size(88.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.mvp_vault_empty_title), color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                stringResource(R.string.mvp_vault_empty_desc),
                                color = p.inkSecondary,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                maxLines = 3,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(16.dp))
                            PillButton(stringResource(R.string.mvp_vault_import_btn), filled = true) {
                                importLauncher.launch(arrayOf("video/*", "audio/*", "image/*", "application/pdf"))
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(items, key = { it.id }) { item ->
                            VaultItemRow(
                                item = item,
                                container = container,
                                onClick = {
                                    SiftkeepHaptics.tick(view)
                                    previewingItem = item
                                },
                                onMore = { actionItem = item },
                            )
                        }
                    }
                }
            }
        }
        // 检测到系统录屏或离屏切后台时，在最顶层立即盖上纯黑防窥遮罩
        if (isScreenBeingRecorded || privacyShieldActive) {
            VaultPrivacyShieldOverlay(recordingDetected = isScreenBeingRecorded)
        }
    }

    actionItem?.let { item ->
        XiuBottomSheet(onDismiss = { actionItem = null }, title = item.title, secure = true) {
            Text(
                stringResource(R.string.mvp_vault_item_meta, formatBytes(item.sizeBytes)),
                color = p.inkSecondary,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Spacer(Modifier.height(8.dp))
            SheetAction(stringResource(R.string.mvp_vault_action_open)) {
                actionItem = null
                previewingItem = item
            }
            SheetAction(stringResource(R.string.mvp_vault_action_export)) {
                actionItem = null
                confirmExportItem = item
            }
            SheetAction(stringResource(R.string.mvp_vault_action_delete)) {
                actionItem = null
                confirmDeleteItem = item
            }
        }
    }

    confirmExportItem?.let { item ->
        XiuBottomSheet(onDismiss = { confirmExportItem = null }, title = stringResource(R.string.mvp_vault_export_title), secure = true) {
            Text(
                stringResource(R.string.mvp_vault_export_desc, item.title),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_cancel), modifier = Modifier.weight(1f)) { confirmExportItem = null }
                PillButton(stringResource(R.string.mvp_vault_export_keep), modifier = Modifier.weight(1.1f)) {
                    val target = item
                    confirmExportItem = null
                    scope.launch {
                        container.vault.exportToPublicStorage(target).fold(
                            onSuccess = { context.toast(context.getString(R.string.mvp_vault_exported_toast)) },
                            onFailure = { context.toast(context.getString(R.string.mvp_vault_export_fail_toast, it.message.orEmpty())) },
                        )
                    }
                }
                PillButton(stringResource(R.string.mvp_vault_export_remove), filled = true, modifier = Modifier.weight(1.1f)) {
                    val target = item
                    confirmExportItem = null
                    scope.launch {
                        container.vault.exportToPublicStorage(target).fold(
                            onSuccess = {
                                container.vault.deleteItem(target.id)
                                context.toast(context.getString(R.string.mvp_vault_moved_out_toast))
                            },
                            onFailure = { context.toast(context.getString(R.string.mvp_vault_move_out_fail_toast, it.message.orEmpty())) },
                        )
                    }
                }
            }
        }
    }

    confirmDeleteItem?.let { item ->
        XiuBottomSheet(onDismiss = { confirmDeleteItem = null }, title = stringResource(R.string.mvp_vault_delete_title), secure = true) {
            Text(
                stringResource(R.string.mvp_vault_delete_desc, item.title),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_cancel), modifier = Modifier.weight(1f)) { confirmDeleteItem = null }
                PillButton(stringResource(R.string.mvp_vault_delete_confirm), filled = true, modifier = Modifier.weight(1f)) {
                    val target = item
                    confirmDeleteItem = null
                    scope.launch {
                        container.vault.deleteItem(target.id)
                        context.toast(context.getString(R.string.mvp_vault_deleted_toast))
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        var newPin by remember { mutableStateOf("") }
        XiuBottomSheet(onDismiss = { showSettingsSheet = false }, title = stringResource(R.string.mvp_vault_settings_title), secure = true) {
            Text(stringResource(R.string.mvp_vault_autolock_label), color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_vault_autolock_now), filled = autoLockMs == 0L, modifier = Modifier.weight(1f)) {
                    autoLockMs = 0L
                    container.vault.setAutoLockDelayMs(0L)
                }
                PillButton(stringResource(R.string.mvp_vault_autolock_1m), filled = autoLockMs == 60_000L, modifier = Modifier.weight(1f)) {
                    autoLockMs = 60_000L
                    container.vault.setAutoLockDelayMs(60_000L)
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(stringResource(R.string.mvp_vault_change_pin_label), color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            XiuSecretField(
                value = newPin,
                onValueChange = { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it },
                placeholder = stringResource(R.string.mvp_vault_new_pin_hint),
            )
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_vault_lock_now), modifier = Modifier.weight(1f)) {
                    showSettingsSheet = false
                    unlocked = false
                    container.vault.lockAndWipeMemory()
                }
                PillButton(
                    stringResource(R.string.mvp_vault_update_pin),
                    filled = true,
                    enabled = VaultPinAuth.isValidPinFormat(newPin),
                    modifier = Modifier.weight(1f),
                ) {
                    scope.launch {
                        container.vault.setPin(newPin).fold(
                            onSuccess = {
                                newPin = ""
                                showSettingsSheet = false
                                context.toast(context.getString(R.string.mvp_vault_pin_updated_toast))
                            },
                            onFailure = { context.toast(it.message ?: context.getString(R.string.mvp_vault_pin_update_fail)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultSetupPinPane(onPinSaved: (String) -> Unit) {
    val p = Xiu.palette
    val context = LocalContext.current
    var pin1 by remember { mutableStateOf("") }
    var pin2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .fillMaxWidth()
                .xiuSurface(p, RoundedCornerShape(20.dp), elevation = 4.dp, opaque = true)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.surfaceMuted),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(R.drawable.ic_shield, size = 28.dp, tint = p.ink, contentDescription = null)
            }
            Text(stringResource(R.string.mvp_vault_title), color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.mvp_vault_subtitle),
                color = p.inkSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PinDotsRow(filledCount = pin1.length)
            XiuSecretField(
                value = pin1,
                onValueChange = {
                    if (it.length <= 6 && it.all(Char::isDigit)) {
                        pin1 = it
                        err = null
                    }
                },
                placeholder = stringResource(R.string.mvp_vault_setup_pin1_hint),
            )
            XiuSecretField(
                value = pin2,
                onValueChange = {
                    if (it.length <= 6 && it.all(Char::isDigit)) {
                        pin2 = it
                        err = null
                    }
                },
                placeholder = stringResource(R.string.mvp_vault_setup_pin2_hint),
            )
            err?.let { Text(it, color = Color(0xFFB83A3A), fontSize = 12.sp) }
            PillButton(stringResource(R.string.mvp_vault_setup_submit), filled = true, modifier = Modifier.fillMaxWidth()) {
                when {
                    !VaultPinAuth.isValidPinFormat(pin1) -> err = context.getString(R.string.mvp_vault_err_pin_format)
                    pin1 != pin2 -> err = context.getString(R.string.mvp_vault_err_pin_mismatch)
                    else -> onPinSaved(pin1)
                }
            }
        }
    }
}

@Composable
private fun VaultUnlockPane(
    onBiometricClick: () -> Unit,
    onVerifyPin: (String, (String) -> Unit) -> Unit,
) {
    val p = Xiu.palette
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            onBiometricClick()
        }
    }

    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .fillMaxWidth()
                .xiuSurface(p, RoundedCornerShape(20.dp), elevation = 4.dp, opaque = true)
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(p.surfaceMuted),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(R.drawable.ic_shield, size = 28.dp, tint = p.ink, contentDescription = null)
            }
            Text(stringResource(R.string.mvp_vault_title), color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.mvp_vault_subtitle),
                color = p.inkSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PinDotsRow(filledCount = pin.length)
            XiuSecretField(
                value = pin,
                onValueChange = {
                    if (it.length <= 6 && it.all(Char::isDigit)) {
                        pin = it
                        err = null
                    }
                },
                placeholder = stringResource(R.string.mvp_vault_enter_pin_hint),
            )
            err?.let { Text(it, color = Color(0xFFB83A3A), fontSize = 12.sp) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    PillButton(stringResource(R.string.mvp_vault_biometric_btn), modifier = Modifier.weight(1f), onClick = onBiometricClick)
                }
                PillButton(stringResource(R.string.mvp_vault_pin_unlock_btn), filled = true, enabled = pin.length == 6, modifier = Modifier.weight(1f)) {
                    onVerifyPin(pin) { msg ->
                        err = msg
                        pin = ""
                    }
                }
            }
        }
    }
}

@Composable
private fun PinDotsRow(filledCount: Int) {
    val p = Xiu.palette
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        repeat(6) { idx ->
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(if (idx < filledCount) p.ink else p.surfaceMuted),
            )
        }
    }
}

@Composable
private fun VaultItemRow(
    item: VaultItem,
    container: AppContainer,
    onClick: () -> Unit,
    onMore: () -> Unit,
) {
    val p = Xiu.palette
    var thumb by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id) {
        thumb = container.vault.loadThumb(item)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 1.5.dp)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 68.dp, height = 50.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(p.surfaceMuted),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = thumb
            if (bmp != null) {
                Image(bmp.asImageBitmap(), contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                val iconRes = when (item.kind) {
                    "AUDIO" -> R.drawable.ic_audio
                    "IMAGE" -> R.drawable.ic_image
                    "DOCUMENT" -> R.drawable.ic_article
                    else -> R.drawable.ic_video
                }
                XiuIcon(iconRes, size = 20.dp, tint = p.inkMuted, contentDescription = null)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.title, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            val sub = listOfNotNull(
                formatDuration(item.durationMs / 1000.0),
                formatBytes(item.sizeBytes),
                stringResource(R.string.mvp_vault_tag_encrypted),
            ).joinToString(" · ")
            Text(sub, color = p.inkMuted, fontSize = 11.sp, style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1)
        }
        Text(
            "⋯",
            color = p.inkSecondary,
            fontSize = 16.sp,
            modifier = Modifier.clip(CircleShape).clickable(onClick = onMore).padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/** 纯黑防窥隐私遮罩（录屏实时感知或离屏 ON_PAUSE 瞬间覆盖） */
@Composable
private fun VaultPrivacyShieldOverlay(recordingDetected: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0B0E)),
        contentAlignment = Alignment.Center,
    ) {
        if (recordingDetected) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 32.dp),
            ) {
                XiuIcon(
                    res = R.drawable.ic_shield,
                    size = 40.dp,
                    tint = Color(0xCCF4F3EF),
                    contentDescription = null,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.mvp_vault_recording_shield_title),
                    color = Color(0xFFF4F3EF),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.mvp_vault_recording_shield_desc),
                    color = Color(0x99F4F3EF),
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** 保险箱内部隔离安全预览器（不触碰主播放器、呼吸光标与数据库，退出立即粉碎临时解密文件） */
@Composable
private fun VaultSecurePreview(
    container: AppContainer,
    item: VaultItem,
    obscured: Boolean,
    recordingDetected: Boolean,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var tempFile by remember(item.id) { mutableStateOf<File?>(null) }
    var imageBmp by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    var errorMsg by remember(item.id) { mutableStateOf<String?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var videoW by remember { mutableStateOf(0) }
    var videoH by remember { mutableStateOf(0) }
    var mpRef by remember { mutableStateOf<MediaPlayer?>(null) }

    // 检测到录屏或离屏遮挡时立即暂停视频/音频播放
    LaunchedEffect(obscured) {
        if (obscured) {
            runCatching {
                if (mpRef?.isPlaying == true) {
                    mpRef?.pause()
                    isPlaying = false
                }
            }
        }
    }

    LaunchedEffect(item.id) {
        container.vault.decryptToTempFile(item).fold(
            onSuccess = { f ->
                tempFile = f
                if (item.kind == "IMAGE") {
                    imageBmp = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(f.absolutePath) }
                }
            },
            onFailure = { errorMsg = it.message ?: context.getString(R.string.mvp_vault_decrypt_fail) },
        )
    }

    DisposableEffect(item.id) {
        onDispose {
            runCatching { mpRef?.stop(); mpRef?.release() }
            mpRef = null
            container.vault.wipeTempCache()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0B0E))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.mvp_vault_preview_back_desc), tint = Color(0xFFF4F3EF), onClick = onClose)
            Spacer(Modifier.width(8.dp))
            Text(
                item.title,
                color = Color(0xFFF4F3EF),
                fontSize = 14.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                stringResource(R.string.mvp_vault_preview_badge),
                color = Color(0x99F4F3EF),
                fontSize = 10.5.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0x1FFFFFFF))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val file = tempFile
            when {
                errorMsg != null -> Text(errorMsg!!, color = Color(0xFFE0866B), fontSize = 13.sp)
                file == null -> Text(stringResource(R.string.mvp_vault_decrypting), color = Color(0x99F4F3EF), fontSize = 13.sp)
                item.kind == "IMAGE" -> {
                    val bmp = imageBmp
                    if (bmp != null) {
                        Image(bmp.asImageBitmap(), contentDescription = item.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                }
                item.mimeType.contains("pdf", ignoreCase = true) || item.title.endsWith(".pdf", ignoreCase = true) -> {
                    com.bx.xiutanmu.ui.library.PdfReaderOverlay(
                        title = item.title,
                        sourceFile = file,
                        isVault = true,
                        onClose = onClose,
                    )
                }
                item.title.endsWith(".docx", ignoreCase = true) || item.mimeType.contains("wordprocessingml", ignoreCase = true) -> {
                    com.bx.xiutanmu.ui.library.DocxReaderOverlay(
                        title = item.title,
                        sourceFile = file,
                        isVault = true,
                        onClose = onClose,
                    )
                }
                item.kind == "VIDEO" || item.kind == "AUDIO" -> {
                    if (item.kind == "VIDEO") {
                        val fitW: androidx.compose.ui.unit.Dp
                        val fitH: androidx.compose.ui.unit.Dp
                        if (videoW > 0 && videoH > 0) {
                            val r = videoW.toFloat() / videoH.toFloat()
                            val boxR = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
                            if (r > boxR) {
                                fitW = maxWidth
                                fitH = maxWidth / r
                            } else {
                                fitH = maxHeight
                                fitW = maxHeight * r
                            }
                        } else {
                            fitW = maxWidth
                            fitH = maxHeight
                        }
                        AndroidView(
                            factory = { ctx ->
                                SurfaceView(ctx).apply {
                                    // 显式开启硬件安全 Surface，阻断系统截屏与录屏捕获视频帧
                                    setSecure(true)
                                    setZOrderMediaOverlay(true)
                                    holder.addCallback(
                                        object : SurfaceHolder.Callback {
                                            override fun surfaceCreated(surfaceHolder: SurfaceHolder) {
                                                val mp = MediaPlayer().apply {
                                                    setAudioAttributes(
                                                        AudioAttributes.Builder()
                                                            .setUsage(AudioAttributes.USAGE_MEDIA)
                                                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                                            .build(),
                                                    )
                                                    setDataSource(file.absolutePath)
                                                    setDisplay(surfaceHolder)
                                                    setOnVideoSizeChangedListener { _, vw, vh ->
                                                        if (vw > 0 && vh > 0) {
                                                            videoW = vw
                                                            videoH = vh
                                                        }
                                                    }
                                                    setOnPreparedListener {
                                                        if (!obscured) {
                                                            it.start()
                                                            isPlaying = true
                                                        }
                                                    }
                                                    prepareAsync()
                                                }
                                                mpRef = mp
                                            }
                                            override fun surfaceChanged(surfaceHolder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit
                                            override fun surfaceDestroyed(surfaceHolder: SurfaceHolder) {
                                                runCatching { mpRef?.stop(); mpRef?.release() }
                                                mpRef = null
                                                isPlaying = false
                                            }
                                        },
                                    )
                                }
                            },
                            modifier = Modifier.size(fitW, fitH),
                        )
                    } else {
                        LaunchedEffect(file.absolutePath) {
                            val mp = MediaPlayer().apply {
                                setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                        .build(),
                                )
                                setDataSource(file.absolutePath)
                                setOnPreparedListener {
                                    it.start()
                                    isPlaying = true
                                }
                                prepareAsync()
                            }
                            mpRef = mp
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            XiuIcon(R.drawable.ic_audio, size = 48.dp, tint = Color(0xFFF4F3EF), contentDescription = null)
                            Spacer(Modifier.height(10.dp))
                            Text(
                                stringResource(if (isPlaying) R.string.mvp_vault_audio_playing else R.string.mvp_vault_audio_paused),
                                color = Color(0xB8F4F3EF),
                                fontSize = 13.sp,
                            )
                        }
                    }
                }
                else -> Text(
                    stringResource(R.string.mvp_vault_unsupported_doc),
                    color = Color(0xB8F4F3EF),
                    fontSize = 13.sp,
                    modifier = Modifier.padding(24.dp),
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (item.kind == "VIDEO" || item.kind == "AUDIO") {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Box(
                    Modifier
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFF4F3EF))
                        .clickable {
                            val mp = mpRef ?: return@clickable
                            if (mp.isPlaying) {
                                mp.pause()
                                isPlaying = false
                            } else {
                                mp.start()
                                isPlaying = true
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    XiuIcon(
                        res = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                        size = 22.dp,
                        tint = Color(0xFF0A0B0E),
                        contentDescription = stringResource(if (isPlaying) R.string.mvp_vault_pause_desc else R.string.mvp_vault_play_desc),
                    )
                }
            }
        }
    }
    if (obscured) {
        VaultPrivacyShieldOverlay(recordingDetected = recordingDetected)
    }
    }
}

/** 调用 Android 系统原生 BiometricPrompt（API 28+，零第三方依赖） */
private fun triggerBiometricUnlock(
    context: android.content.Context,
    onSuccess: () -> Unit,
    onError: (String) -> Unit,
) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
        onError(context.getString(R.string.mvp_vault_bio_old_api))
        return
    }
    runCatching {
        val executor = ContextCompat.getMainExecutor(context)
        val builder = BiometricPrompt.Builder(context)
            .setTitle(context.getString(R.string.mvp_vault_bio_title))
            .setSubtitle(context.getString(R.string.mvp_vault_bio_subtitle))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // 仅允许强生物识别（指纹/3D 结构光）或系统锁屏密码兜底，严禁 BIOMETRIC_WEAK（普通前摄 2D 人脸）
            builder.setAllowedAuthenticators(
                android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
            )
        } else {
            builder.setNegativeButton(context.getString(R.string.mvp_vault_bio_neg), executor) { _, _ -> }
        }
        val prompt = builder.build()
        prompt.authenticate(
            CancellationSignal(),
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                    onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                    if (errorCode != BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && errorCode != 13) {
                        onError(errString?.toString() ?: context.getString(R.string.mvp_vault_bio_unavailable))
                    }
                }
            },
        )
    }.onFailure {
        onError(context.getString(R.string.mvp_vault_bio_not_enabled))
    }
}
