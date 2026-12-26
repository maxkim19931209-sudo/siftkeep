package com.bx.xiutanmu.ui.mine

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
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
import com.bx.xiutanmu.core.ai.GeminiCapability
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.plugin.PluginCategory
import com.bx.xiutanmu.core.plugin.PluginSpec
import com.bx.xiutanmu.core.settings.NasProtocol
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuSwitch
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@StringRes
private fun pluginNameResForId(id: String): Int? = when (id) {
    "hands_playlist_dj" -> R.string.mvp_p_name_hands_playlist_dj
    "hands_ffmpeg_editor" -> R.string.mvp_p_name_hands_ffmpeg_editor
    "hands_dedup_auditor" -> R.string.mvp_p_name_hands_dedup_auditor
    "hands_nas_archiver" -> R.string.mvp_p_name_hands_nas_archiver
    "hands_web_reader" -> R.string.mvp_p_name_hands_web_reader
    "silero-vad" -> R.string.mvp_p_name_silero_vad
    "rapidocr-zh-lite" -> R.string.mvp_p_name_rapidocr_zh_lite
    "sherpa-onnx-asr-zh" -> R.string.mvp_p_name_sherpa_onnx_asr_zh
    "bge-small-zh-embedding" -> R.string.mvp_p_name_bge_small_zh_embedding
    "sherpa-onnx-tts-zh" -> R.string.mvp_p_name_sherpa_onnx_tts_zh
    "zh-text-normalizer" -> R.string.mvp_p_name_zh_text_normalizer
    "local_whisper_tiny" -> R.string.mvp_p_name_local_whisper_tiny
    "local_llm_3b_q4" -> R.string.mvp_p_name_local_llm_3b_q4
    "local_vocal_denoise_flagship" -> R.string.mvp_p_name_local_vocal_denoise_flagship
    "local_vlm_2b_flagship" -> R.string.mvp_p_name_local_vlm_2b_flagship
    "local_llm_7b_flagship" -> R.string.mvp_p_name_local_llm_7b_flagship
    "local_llm_14b_ultra" -> R.string.mvp_p_name_local_llm_14b_ultra
    "cloud_openai_compat" -> R.string.mvp_p_name_cloud_openai_compat
    "cloud_fish_audio_tts" -> R.string.mvp_p_name_cloud_fish_audio_tts
    "cloud_gemini_native" -> R.string.mvp_p_name_cloud_gemini_native
    else -> null
}

@StringRes
private fun pluginDescResForId(id: String): Int? = when (id) {
    "hands_playlist_dj" -> R.string.mvp_p_desc_hands_playlist_dj
    "hands_ffmpeg_editor" -> R.string.mvp_p_desc_hands_ffmpeg_editor
    "hands_dedup_auditor" -> R.string.mvp_p_desc_hands_dedup_auditor
    "hands_nas_archiver" -> R.string.mvp_p_desc_hands_nas_archiver
    "hands_web_reader" -> R.string.mvp_p_desc_hands_web_reader
    "silero-vad" -> R.string.mvp_p_desc_silero_vad
    "rapidocr-zh-lite" -> R.string.mvp_p_desc_rapidocr_zh_lite
    "sherpa-onnx-asr-zh" -> R.string.mvp_p_desc_sherpa_onnx_asr_zh
    "bge-small-zh-embedding" -> R.string.mvp_p_desc_bge_small_zh_embedding
    "sherpa-onnx-tts-zh" -> R.string.mvp_p_desc_sherpa_onnx_tts_zh
    "zh-text-normalizer" -> R.string.mvp_p_desc_zh_text_normalizer
    "local_whisper_tiny" -> R.string.mvp_p_desc_local_whisper_tiny
    "local_llm_3b_q4" -> R.string.mvp_p_desc_local_llm_3b_q4
    "local_vocal_denoise_flagship" -> R.string.mvp_p_desc_local_vocal_denoise_flagship
    "local_vlm_2b_flagship" -> R.string.mvp_p_desc_local_vlm_2b_flagship
    "local_llm_7b_flagship" -> R.string.mvp_p_desc_local_llm_7b_flagship
    "local_llm_14b_ultra" -> R.string.mvp_p_desc_local_llm_14b_ultra
    "cloud_openai_compat" -> R.string.mvp_p_desc_cloud_openai_compat
    "cloud_fish_audio_tts" -> R.string.mvp_p_desc_cloud_fish_audio_tts
    "cloud_gemini_native" -> R.string.mvp_p_desc_cloud_gemini_native
    else -> null
}

private fun localizedPluginName(context: Context, spec: PluginSpec): String =
    pluginNameResForId(spec.id)?.let { context.getString(it) } ?: spec.name

@Composable
private fun pluginNameText(spec: PluginSpec): String =
    pluginNameResForId(spec.id)?.let { stringResource(it) } ?: spec.name

@Composable
private fun pluginDescText(spec: PluginSpec): String =
    pluginDescResForId(spec.id)?.let { stringResource(it) } ?: spec.description

/**
 * 零服务器成本插件中心（v1.0）：
 * - 硬件自检（RAM + 可用存储）自动推荐档位，超负荷项灰显但允许高级用户手动知情确认；
 * - 三大分类：内置工具（零 Token）/ 离线模型（直连官方源或国内镜像 + SHA-256 校验）/ 云端服务（BYOK 扩展位）。
 */
@Composable
fun PluginCenterOverlay(
    container: AppContainer,
    onOpenStorageAudit: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { container.plugins.loadCatalog() }

    val specs by container.plugins.specs.collectAsStateWithLifecycle()
    val enabledHands by container.plugins.enabledHands.collectAsStateWithLifecycle()
    val installedIds by container.plugins.installedIds.collectAsStateWithLifecycle()
    val downloadProgress by container.plugins.downloadProgress.collectAsStateWithLifecycle()
    val downloadStates by container.plugins.downloadStates.collectAsStateWithLifecycle()
    val usedBytes by container.plugins.usedPluginBytes.collectAsStateWithLifecycle()
    val orphanBytes by container.plugins.orphanCacheBytes.collectAsStateWithLifecycle()
    val orphanEntries by container.plugins.orphanEntries.collectAsStateWithLifecycle()
    var hardware by remember { mutableStateOf(container.plugins.inspectHardware()) }

    var activeCat by remember { mutableStateOf(PluginCategory.HANDS) }
    var useMirror by remember { mutableStateOf(true) }
    var expandRoadmap by remember { mutableStateOf(false) }
    var confirmOverloadPlugin by remember { mutableStateOf<PluginSpec?>(null) }
    var showCleanOrphanConfirm by remember { mutableStateOf(false) }
    var showGeminiSheet by remember { mutableStateOf(false) }

    val filtered = remember(specs, activeCat) { specs.filter { it.category == activeCat } }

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
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.mvp_plugin_title), color = p.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.mvp_plugin_subtitle), color = p.inkSecondary, fontSize = 11.sp)
                }
            }

            // 本机硬件自检与动态可用空间信息卡（无固定 1 GB 硬上限）
            val usedMb = (usedBytes / (1024L * 1024L)).toInt()
            val orphanMb = ((orphanBytes + 524_288L) / (1024L * 1024L)).toInt()
            val tierDescRes = when {
                hardware.effectiveTierGb >= 16 -> R.string.mvp_plugin_tier_16
                hardware.effectiveTierGb >= 12 -> R.string.mvp_plugin_tier_12
                hardware.effectiveTierGb >= 6 -> R.string.mvp_plugin_tier_6
                else -> R.string.mvp_plugin_tier_low
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                    .padding(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.mvp_plugin_hw_title), color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(
                        stringResource(R.string.mvp_plugin_hw_ram, hardware.effectiveTierGb, hardware.totalRamGb),
                        color = p.inkSecondary,
                        fontSize = 11.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(stringResource(tierDescRes), color = p.inkMuted, fontSize = 11.5.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.mvp_plugin_storage_summary, usedMb, hardware.freeStorageGb),
                    color = p.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                if (orphanBytes > 0L) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(p.surfaceMuted)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.mvp_plugin_orphan_banner, orphanMb.coerceAtLeast(1)),
                            color = p.inkSecondary,
                            fontSize = 11.5.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        PillButton(stringResource(R.string.mvp_plugin_clean_orphan_btn)) { showCleanOrphanConfirm = true }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 三大分类切换胶囊
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PluginCategory.entries.forEach { cat ->
                    val active = activeCat == cat
                    val catLabelRes = when (cat) {
                        PluginCategory.HANDS -> R.string.mvp_plugin_cat_hands
                        PluginCategory.LOCAL_AI -> R.string.mvp_plugin_cat_local_ai
                        PluginCategory.CLOUD -> R.string.mvp_plugin_cat_cloud
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (active) p.ink else p.surface)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                activeCat = cat
                            }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(stringResource(catLabelRes), color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }

            if (activeCat == PluginCategory.LOCAL_AI) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(R.string.mvp_plugin_source_label), color = p.inkSecondary, fontSize = 12.sp)
                    Spacer(Modifier.width(6.dp))
                    PillButton(stringResource(R.string.mvp_plugin_source_mirror), filled = useMirror) { useMirror = true }
                    Spacer(Modifier.width(6.dp))
                    PillButton(stringResource(R.string.mvp_plugin_source_official), filled = !useMirror) { useMirror = false }
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.glassBorder))

            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                val lightLocalAi = remember(filtered, activeCat) {
                    if (activeCat == PluginCategory.LOCAL_AI) filtered.filter { !it.builtin && it.ready && it.group.equals("LIGHT", true) } else emptyList()
                }
                val advancedLocalAi = remember(filtered, activeCat) {
                    if (activeCat == PluginCategory.LOCAL_AI) filtered.filter { !it.builtin && it.ready && !it.group.equals("LIGHT", true) } else emptyList()
                }
                val roadmapLocalAi = remember(filtered, activeCat) {
                    if (activeCat == PluginCategory.LOCAL_AI) filtered.filter { !it.builtin && !it.ready } else emptyList()
                }
                val orderedItems = remember(filtered, activeCat, lightLocalAi, advancedLocalAi, roadmapLocalAi, expandRoadmap) {
                    if (activeCat == PluginCategory.LOCAL_AI) {
                        lightLocalAi + advancedLocalAi + if (expandRoadmap) roadmapLocalAi else emptyList()
                    } else {
                        filtered
                    }
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 只要 plugins/ 下存在未登记/旧版已下载目录，必须逐条透明展示并允许一键删除释放空间
                    if (activeCat == PluginCategory.LOCAL_AI && orphanEntries.isNotEmpty()) {
                        item(key = "header_orphans") {
                            Text(
                                stringResource(R.string.mvp_plugin_orphan_header),
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                            )
                        }
                        items(orphanEntries, key = { "orphan_${it.id}" }) { orphan ->
                            val sizeMb = ((orphan.sizeBytes + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.dp)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(orphan.id, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        stringResource(R.string.mvp_plugin_orphan_item_sub, sizeMb),
                                        color = p.inkSecondary,
                                        fontSize = 11.5.sp,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                PillButton(stringResource(R.string.mvp_plugin_orphan_delete_btn)) {
                                    scope.launch {
                                        val freed = container.plugins.deleteOrphanEntry(orphan.id)
                                        hardware = container.plugins.inspectHardware()
                                        val mb = ((freed + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
                                        context.toast(context.getString(R.string.mvp_plugin_orphan_deleted_toast, orphan.id, mb))
                                    }
                                }
                            }
                        }
                    }

                    items(orderedItems, key = { it.id }) { spec ->
                        if (activeCat == PluginCategory.LOCAL_AI && spec.id == lightLocalAi.firstOrNull()?.id) {
                            Text(
                                stringResource(R.string.mvp_plugin_group_light),
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                            )
                        }
                        if (activeCat == PluginCategory.LOCAL_AI && spec.id == advancedLocalAi.firstOrNull()?.id) {
                            Text(
                                stringResource(R.string.mvp_plugin_group_advanced),
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                            )
                        }
                        val overloaded = !spec.builtin && spec.minRamGb > hardware.effectiveTierGb
                        val notReady = !spec.builtin && !spec.ready
                        val installed = spec.id in installedIds
                        val pct = downloadProgress[spec.id]
                        val handOn = spec.id in enabledHands
                        val displayName = pluginNameText(spec)
                        val displayDesc = pluginDescText(spec)

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .alpha(if (notReady && !installed) 0.58f else 1f)
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.5.dp)
                                .padding(14.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            displayName,
                                            color = p.ink,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        val badgeRes = when {
                                            spec.builtin -> R.string.mvp_plugin_badge_builtin
                                            notReady -> R.string.mvp_plugin_coming_soon
                                            overloaded -> R.string.mvp_plugin_badge_heavy
                                            else -> R.string.mvp_plugin_badge_rec
                                        }
                                        Text(
                                            stringResource(badgeRes),
                                            color = p.inkSecondary,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(p.surfaceMuted)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(displayDesc, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                                }
                                if (spec.category == PluginCategory.HANDS) {
                                    Spacer(Modifier.width(8.dp))
                                    XiuSwitch(
                                        checked = handOn,
                                        onCheckedChange = { on ->
                                            scope.launch { container.plugins.setHandEnabled(spec.id, on) }
                                        },
                                    )
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            when (spec.category) {
                                PluginCategory.HANDS -> {
                                    if (handOn) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                            when (spec.id) {
                                                "hands_playlist_dj" -> PillButton(stringResource(R.string.mvp_plugin_dj_btn)) {
                                                    scope.launch {
                                                        val playable = container.downloads.records.first()
                                                            .filter { it.status == DownloadStatus.DONE && (it.kind == "VIDEO" || it.kind == "AUDIO") }
                                                            .take(12)
                                                        if (playable.isEmpty()) {
                                                            context.toast(context.getString(R.string.mvp_plugin_dj_empty))
                                                        } else {
                                                            onClose()
                                                            container.player.openQueue(playable)
                                                            context.toast(context.getString(R.string.mvp_plugin_dj_done, playable.size))
                                                        }
                                                    }
                                                }
                                                "hands_dedup_auditor" -> PillButton(stringResource(R.string.mvp_plugin_audit_btn)) {
                                                    onClose()
                                                    onOpenStorageAudit()
                                                }
                                                "hands_nas_archiver" -> {
                                                    var archiving by remember { mutableStateOf(false) }
                                                    PillButton(
                                                        text = stringResource(if (archiving) R.string.mvp_plugin_archiving else R.string.mvp_plugin_archive_btn),
                                                        enabled = !archiving,
                                                    ) {
                                                        if (archiving) return@PillButton
                                                        scope.launch {
                                                            archiving = true
                                                            try {
                                                                val proto = container.settings.nasProtocol.first()
                                                                val ep = container.settings.nasEndpoint.first()
                                                                val user = container.settings.nasWebDavUsername.first()
                                                                val wifiOnly = container.settings.nasWifiOnly.first()
                                                                if (proto != NasProtocol.WEBDAV || ep.isBlank()) {
                                                                    context.toast(context.getString(R.string.mvp_plugin_archive_need_cfg))
                                                                    return@launch
                                                                }
                                                                val latest = container.downloads.records.first()
                                                                    .filter { it.status == DownloadStatus.DONE && it.contentUri != null }
                                                                    .take(3)
                                                                if (latest.isEmpty()) {
                                                                    context.toast(context.getString(R.string.mvp_plugin_archive_empty))
                                                                    return@launch
                                                                }
                                                                var ok = 0
                                                                var firstFailureReason: String? = null
                                                                // 严格逐条串行上传，避免同目录并发 PUT 触发 HTTP 423 锁定
                                                                for (rec in latest) {
                                                                    val r = container.nasPusher.pushLocalFile(
                                                                        protocol = NasProtocol.WEBDAV,
                                                                        endpoint = ep,
                                                                        fileUri = android.net.Uri.parse(rec.contentUri!!),
                                                                        fileName = rec.fileName,
                                                                        mimeType = rec.mimeType,
                                                                        sourceUrl = rec.url,
                                                                        wifiOnly = wifiOnly,
                                                                        webDavUsername = user,
                                                                    )
                                                                    if (r.isSuccess) {
                                                                        ok++
                                                                    } else if (firstFailureReason == null) {
                                                                        val rawErr = r.exceptionOrNull()?.message.orEmpty()
                                                                        firstFailureReason = sanitizeArchiveErrorLocalized(context, rawErr)
                                                                    }
                                                                }
                                                                val msg = if (firstFailureReason != null) {
                                                                    context.getString(R.string.mvp_plugin_archive_done_err, ok, latest.size, firstFailureReason)
                                                                } else {
                                                                    context.getString(R.string.mvp_plugin_archive_done_ok, ok, latest.size)
                                                                }
                                                                context.toast(msg)
                                                            } finally {
                                                                archiving = false
                                                            }
                                                        }
                                                    }
                                                }
                                                else -> Text(
                                                    stringResource(R.string.mvp_plugin_hand_active, spec.license),
                                                    color = p.inkMuted,
                                                    fontSize = 11.sp,
                                                )
                                            }
                                        }
                                    }
                                }
                                PluginCategory.LOCAL_AI -> {
                                    val dlState = downloadStates[spec.id]
                                    if (dlState != null || pct != null) {
                                        val showPct = dlState?.percent ?: pct ?: 1
                                        LinearProgressIndicator(
                                            progress = { showPct / 100f },
                                            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                            color = p.ink,
                                            trackColor = p.surfaceMuted,
                                        )
                                        Spacer(Modifier.height(6.dp))
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            val downMb = (dlState?.downloadedBytes ?: 0L) / (1024.0 * 1024.0)
                                            val totMb = if ((dlState?.totalBytes ?: -1L) > 0L) {
                                                dlState!!.totalBytes / (1024.0 * 1024.0)
                                            } else {
                                                spec.sizeMb.toDouble()
                                            }
                                            val speedText = when {
                                                dlState?.verifying == true -> stringResource(R.string.mvp_plugin_verifying)
                                                dlState?.reconnecting == true -> stringResource(R.string.mvp_plugin_reconnecting)
                                                (dlState?.speedBytesPerSec ?: 0L) >= 1_048_576L -> "%.1f MB/s".format(dlState!!.speedBytesPerSec / 1_048_576.0)
                                                (dlState?.speedBytesPerSec ?: 0L) > 0L -> "%d KB/s".format(dlState!!.speedBytesPerSec / 1024L)
                                                else -> stringResource(R.string.mvp_plugin_connecting)
                                            }
                                            Text(
                                                "$showPct% · ${"%.1f".format(downMb)} / ${"%.0f".format(totMb)} MB · $speedText",
                                                color = p.inkSecondary,
                                                fontSize = 11.sp,
                                                style = TextStyle(fontFeatureSettings = "tnum"),
                                                modifier = Modifier.weight(1f),
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            PillButton(stringResource(R.string.mvp_plugin_cancel_clean)) {
                                                scope.launch {
                                                    container.plugins.cancelAndCleanDownload(spec.id)
                                                    hardware = container.plugins.inspectHardware()
                                                    context.toast(context.getString(R.string.mvp_plugin_cancelled_toast, localizedPluginName(context, spec)))
                                                }
                                            }
                                        }
                                    } else {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                if (spec.builtin) {
                                                    stringResource(R.string.mvp_plugin_meta_builtin, spec.license)
                                                } else {
                                                    stringResource(R.string.mvp_plugin_meta_size, spec.sizeMb, spec.license)
                                                },
                                                color = p.inkMuted,
                                                fontSize = 11.sp,
                                                style = TextStyle(fontFeatureSettings = "tnum"),
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (spec.builtin) {
                                                Text(stringResource(R.string.mvp_plugin_ready_now), color = p.inkSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                            } else if (installed) {
                                                PillButton(stringResource(R.string.mvp_plugin_uninstall)) {
                                                    scope.launch {
                                                        container.plugins.uninstallPlugin(spec.id)
                                                        hardware = container.plugins.inspectHardware()
                                                        context.toast(context.getString(R.string.mvp_plugin_uninstalled_toast, localizedPluginName(context, spec)))
                                                    }
                                                }
                                            } else if (notReady) {
                                                PillButton(stringResource(R.string.mvp_plugin_coming_soon), enabled = false) {}
                                            } else {
                                                PillButton(stringResource(R.string.mvp_plugin_download), filled = true) {
                                                    if (overloaded) {
                                                        confirmOverloadPlugin = spec
                                                    } else {
                                                        container.plugins.startDownload(spec, useMirror) { res ->
                                                            hardware = container.plugins.inspectHardware()
                                                            res.fold(
                                                                onSuccess = {
                                                                    context.toast(context.getString(R.string.mvp_plugin_download_ok, localizedPluginName(context, spec)))
                                                                },
                                                                onFailure = {
                                                                    context.toast(context.getString(R.string.mvp_plugin_download_fail, it.message.orEmpty()))
                                                                },
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                PluginCategory.CLOUD -> {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        if (spec.id == "cloud_gemini_native") {
                                            PillButton(stringResource(R.string.mvp_plugin_view_gemini)) { showGeminiSheet = true }
                                        } else {
                                            PillButton(stringResource(R.string.mvp_plugin_go_ai_cfg)) {
                                                onClose()
                                                onOpenSettings()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (activeCat == PluginCategory.LOCAL_AI && roadmapLocalAi.isNotEmpty()) {
                        item(key = "roadmap_fold_toggle") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(p.surfaceMuted)
                                    .clickable {
                                        SiftkeepHaptics.tick(view)
                                        expandRoadmap = !expandRoadmap
                                    }
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(R.string.mvp_plugin_group_roadmap, roadmapLocalAi.size),
                                    color = p.inkSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    stringResource(if (expandRoadmap) R.string.fin_collapse else R.string.fin_expand),
                                    color = p.inkMuted,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    confirmOverloadPlugin?.let { spec ->
        val displayName = pluginNameText(spec)
        XiuBottomSheet(onDismiss = { confirmOverloadPlugin = null }, title = stringResource(R.string.mvp_plugin_overload_title)) {
            Text(
                stringResource(
                    R.string.mvp_plugin_overload_desc,
                    displayName,
                    spec.minRamGb,
                    hardware.effectiveTierGb,
                    hardware.totalRamGb,
                    spec.sizeMb,
                ),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_cancel), modifier = Modifier.weight(1f)) { confirmOverloadPlugin = null }
                PillButton(stringResource(R.string.mvp_plugin_confirm_continue), filled = true, modifier = Modifier.weight(1f)) {
                    val target = spec
                    confirmOverloadPlugin = null
                    container.plugins.startDownload(target, useMirror) { res ->
                        hardware = container.plugins.inspectHardware()
                        res.fold(
                            onSuccess = {
                                context.toast(context.getString(R.string.mvp_plugin_download_ok, localizedPluginName(context, target)))
                            },
                            onFailure = {
                                context.toast(context.getString(R.string.mvp_plugin_download_fail, it.message.orEmpty()))
                            },
                        )
                    }
                }
            }
        }
    }

    if (showCleanOrphanConfirm) {
        val orphanMb = ((orphanBytes + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
        XiuBottomSheet(onDismiss = { showCleanOrphanConfirm = false }, title = stringResource(R.string.mvp_plugin_clean_confirm_title)) {
            Text(
                stringResource(R.string.mvp_plugin_clean_confirm_desc, orphanMb),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.mvp_cancel), modifier = Modifier.weight(1f)) { showCleanOrphanConfirm = false }
                PillButton(stringResource(R.string.mvp_plugin_confirm_clean), filled = true, modifier = Modifier.weight(1f)) {
                    showCleanOrphanConfirm = false
                    scope.launch {
                        val freed = container.plugins.clearOrphanPluginCache()
                        hardware = container.plugins.inspectHardware()
                        val freedMb = (freed / (1024L * 1024L)).toInt()
                        context.toast(context.getString(R.string.mvp_plugin_cleaned_toast, freedMb.coerceAtLeast(1)))
                    }
                }
            }
        }
    }

    if (showGeminiSheet) {
        XiuBottomSheet(onDismiss = { showGeminiSheet = false }, title = stringResource(R.string.mvp_gemini_sheet_title)) {
            Text(
                stringResource(R.string.mvp_gemini_sheet_desc),
                color = p.inkSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            GeminiCapability.entries.forEach { cap ->
                val (titleRes, descRes) = when (cap) {
                    GeminiCapability.DIRECT_MEDIA_INGEST -> R.string.mvp_gemini_cap_ingest_t to R.string.mvp_gemini_cap_ingest_d
                    GeminiCapability.MILLION_CONTEXT_LEDGER -> R.string.mvp_gemini_cap_ledger_t to R.string.mvp_gemini_cap_ledger_d
                    GeminiCapability.STRUCTURED_OUTPUT -> R.string.mvp_gemini_cap_struct_t to R.string.mvp_gemini_cap_struct_d
                    GeminiCapability.SEARCH_GROUNDING -> R.string.mvp_gemini_cap_ground_t to R.string.mvp_gemini_cap_ground_d
                    GeminiCapability.CONTEXT_CACHING -> R.string.mvp_gemini_cap_cache_t to R.string.mvp_gemini_cap_cache_d
                }
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text("· ${stringResource(titleRes)}", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(stringResource(descRes), color = p.inkMuted, fontSize = 11.5.sp)
                }
            }
        }
    }
}

/** 脱敏 WebDAV 增量归档失败原因（UI 层本地化版本，跟随应用语言） */
private fun sanitizeArchiveErrorLocalized(context: Context, raw: String): String {
    val clean = raw
        .replace(Regex("""(?i)(basic|bearer)\s+\S+"""), "***")
        .replace(Regex("""[\r\n]+"""), " ")
        .trim()
    return when {
        clean.contains("Wi-Fi", ignoreCase = true) -> context.getString(R.string.mvp_archive_err_wifi)
        clean.contains("423") -> context.getString(R.string.mvp_archive_err_423)
        clean.contains("401") || clean.contains("403") -> context.getString(R.string.mvp_archive_err_auth)
        clean.contains("404") || clean.contains("409") -> context.getString(R.string.mvp_archive_err_not_found)
        clean.contains("405") -> context.getString(R.string.mvp_archive_err_405)
        clean.contains("timeout", ignoreCase = true) -> context.getString(R.string.mvp_archive_err_timeout)
        clean.isBlank() -> context.getString(R.string.mvp_archive_err_generic)
        else -> clean.take(64)
    }
}

/** 脱敏 WebDAV 增量归档失败原因（绝不泄露密码或完整凭证；保留签名与默认中文行为以兼容单元测试） */
internal fun sanitizeArchiveError(raw: String): String {
    val clean = raw
        .replace(Regex("""(?i)(basic|bearer)\s+\S+"""), "***")
        .replace(Regex("""[\r\n]+"""), " ")
        .trim()
    return when {
        clean.contains("已按设置跳过（仅 Wi-Fi）") || clean.contains("仅 Wi-Fi") -> "已按设置跳过（仅 Wi-Fi）"
        clean.contains("423") -> "远端文件暂时被锁定（HTTP 423），请稍后重试或确认 NAS 未占用该文件"
        clean.contains("401") || clean.contains("403") -> "HTTP 401/403 鉴权失败，请核对 WebDAV 用户名密码"
        clean.contains("404") || clean.contains("409") -> "HTTP 404/409 目标目录不存在"
        clean.contains("405") -> "HTTP 405 目标端点不支持 PUT 写入"
        clean.contains("timeout", ignoreCase = true) || clean.contains("超时") -> "连接超时，请检查 NAS 网络"
        clean.isBlank() -> "网络或服务端异常"
        else -> clean.take(64)
    }
}
