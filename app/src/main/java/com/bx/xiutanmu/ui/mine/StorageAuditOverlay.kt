package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.storage.ReviewFileItem
import com.bx.xiutanmu.core.storage.StorageAuditReport
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.launch

/**
 * 两级空间体检全屏二级页：
 * - 第一级（可一键清理）：纯临时缓存、失败残余碎片、孤立缩略图（绝不触碰库内资产与相册原文件）；
 * - 第二级（仅列清单，默认不勾选、绝不自动删）：大体积文件、疑似重复文件、敏感文件，交由用户逐项自行判断处理。
 */
@Composable
fun StorageAuditOverlay(
    container: AppContainer,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var report by remember { mutableStateOf<StorageAuditReport?>(null) }
    var scanning by remember { mutableStateOf(true) }
    var cleaning by remember { mutableStateOf(false) }
    var confirmRemoveItem by remember { mutableStateOf<ReviewFileItem?>(null) }

    fun rescan() {
        scanning = true
        scope.launch {
            report = container.storageAudit.scan()
            scanning = false
        }
    }

    LaunchedEffect(Unit) { rescan() }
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
                CircleIconButton(R.drawable.ic_back, stringResource(R.string.mvp_back), onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.mvp_audit_title), color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                PillButton(
                    text = stringResource(if (scanning) R.string.mvp_audit_scanning else R.string.mvp_audit_rescan),
                    enabled = !scanning,
                ) { rescan() }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                val rep = report
                if (rep == null) {
                    item {
                        Text(stringResource(R.string.mvp_audit_loading), color = p.inkSecondary, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
                    }
                } else {
                    // 第一级：可一键清理
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.mvp_audit_tier1_title), color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(R.string.mvp_audit_tier1_desc), color = p.inkSecondary, fontSize = 11.5.sp)
                                }
                                Text(
                                    formatBytes(rep.tierOneTotalBytes),
                                    color = p.ink,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                            HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                            rep.tierOneBuckets.forEach { b ->
                                val bucketTitle = when (b.id) {
                                    "temp_cache" -> stringResource(R.string.mvp_audit_bucket_temp_t)
                                    "failed_partials" -> stringResource(R.string.mvp_audit_bucket_partial_t)
                                    "orphan_thumbs" -> stringResource(R.string.mvp_audit_bucket_thumb_t)
                                    else -> b.title
                                }
                                val bucketDesc = when (b.id) {
                                    "temp_cache" -> stringResource(R.string.mvp_audit_bucket_temp_d)
                                    "failed_partials" -> stringResource(R.string.mvp_audit_bucket_partial_d)
                                    "orphan_thumbs" -> stringResource(R.string.mvp_audit_bucket_thumb_d)
                                    else -> b.description
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(bucketTitle, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                        Text(
                                            stringResource(R.string.mvp_audit_bucket_sub_fmt, bucketDesc, b.fileCount),
                                            color = p.inkMuted,
                                            fontSize = 11.sp,
                                        )
                                    }
                                    Text(
                                        formatBytes(b.bytes),
                                        color = p.inkSecondary,
                                        fontSize = 12.sp,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            PillButton(
                                text = when {
                                    cleaning -> stringResource(R.string.mvp_audit_cleaning)
                                    rep.tierOneTotalBytes > 0L -> stringResource(R.string.mvp_audit_clean_btn, formatBytes(rep.tierOneTotalBytes))
                                    else -> stringResource(R.string.mvp_audit_clean_empty)
                                },
                                filled = rep.tierOneTotalBytes > 0L,
                                enabled = !cleaning && rep.tierOneTotalBytes > 0L,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                cleaning = true
                                scope.launch {
                                    val freed = container.storageAudit.cleanTierOne()
                                    cleaning = false
                                    SiftkeepHaptics.confirm(view)
                                    context.toast(context.getString(R.string.mvp_audit_freed_toast, formatBytes(freed)))
                                    rescan()
                                }
                            }
                        }
                    }

                    // 第二级：仅列清单，默认不勾选、不自动删
                    item {
                        Text(
                            stringResource(R.string.mvp_audit_tier2_header),
                            color = p.inkSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }

                    item {
                        ReviewSectionCard(
                            title = stringResource(R.string.mvp_audit_large_title),
                            emptyText = stringResource(R.string.mvp_audit_large_empty),
                            reasonRes = R.string.mvp_audit_reason_large,
                            items = rep.largeFiles,
                            onInspect = { confirmRemoveItem = it },
                        )
                    }

                    item {
                        ReviewSectionCard(
                            title = stringResource(R.string.mvp_audit_dup_title),
                            emptyText = stringResource(R.string.mvp_audit_dup_empty),
                            reasonRes = R.string.mvp_audit_reason_dup_name,
                            items = rep.duplicateFiles,
                            onInspect = { confirmRemoveItem = it },
                        )
                    }

                    item {
                        ReviewSectionCard(
                            title = stringResource(R.string.mvp_audit_sensitive_title),
                            emptyText = stringResource(R.string.mvp_audit_sensitive_empty),
                            reasonRes = R.string.mvp_audit_reason_sensitive,
                            items = rep.sensitiveFiles,
                            onInspect = { confirmRemoveItem = it },
                        )
                    }
                }
            }
        }
    }

    confirmRemoveItem?.let { item ->
        XiuDialog(
            onDismiss = { confirmRemoveItem = null },
            title = stringResource(R.string.mvp_audit_remove_dialog_title),
        ) {
            Text(
                stringResource(R.string.mvp_audit_remove_dialog_desc, item.title),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_cancel), modifier = Modifier.weight(1f)) { confirmRemoveItem = null }
                PillButton(stringResource(R.string.mvp_audit_remove_confirm), filled = true, modifier = Modifier.weight(1f)) {
                    container.downloads.removeRecords(listOf(item.downloadId))
                    confirmRemoveItem = null
                    context.toast(context.getString(R.string.mvp_audit_removed_toast))
                    rescan()
                }
            }
        }
    }
}

@Composable
private fun ReviewSectionCard(
    title: String,
    emptyText: String,
    @StringRes reasonRes: Int,
    items: List<ReviewFileItem>,
    onInspect: (ReviewFileItem) -> Unit,
) {
    val p = Xiu.palette
    val localizedReason = stringResource(reasonRes)
    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                stringResource(R.string.mvp_audit_count_items, items.size),
                color = p.inkMuted,
                fontSize = 12.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
        }
        if (items.isEmpty()) {
            Text(emptyText, color = p.inkMuted, fontSize = 12.sp)
        } else {
            items.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = p.hairline.copy(alpha = 0.5f), thickness = 0.5.dp)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, color = p.ink, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${formatBytes(item.sizeBytes)} · $localizedReason",
                            color = p.inkMuted,
                            fontSize = 11.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    PillButton(stringResource(R.string.mvp_audit_remove_btn)) { onInspect(item) }
                }
            }
        }
    }
}
