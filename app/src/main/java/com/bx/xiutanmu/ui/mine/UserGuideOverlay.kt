package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.launch

/** 软件级合规声明与责任边界（复用于使用指南、关于页面与首次启动须知） */
object ComplianceNotices {
    const val SHORT_SUMMARY =
        "1. Neutral Local Tool: Siftkeep is an independent open-source local tool (GPL-3.0). It does not provide, host, or aggregate any media content and contains no access-control circumvention modules.\n" +
            "2. User Responsibility: You are solely responsible for verifying the legality and authorization of any content you access, save, transcribe, push, or share, and for complying with applicable laws and site terms.\n" +
            "3. Prohibited Uses: Strictly prohibited for circumventing DRM, encryption, or paywalls, automated high-frequency requests, or unauthorized distribution of protected content.\n" +
            "4. Local-Only & Network Security: Zero analytics, zero ads, zero developer servers. User CA certificates are not trusted; all data and Keystore-encrypted credentials stay on-device. Provided AS IS under GPL-3.0.\n" +
            "5. AI Scope: AI only processes the current public webpage in the built-in browser or files you explicitly save to Library upon your request. It never scans other folders or apps.\n" +
            "6. Third-Party AI & Plugin Sources: BYOK requests go directly to your chosen provider under their privacy policy; offline models come from third-party open-source repos/mirrors with SHA-256 integrity checks.\n" +
            "7. Vault & AI Disclaimer: Encrypted Vault is physically isolated from search, AI memory, footprint, and archiving with no developer backdoor; forgotten credentials cannot be recovered. Verify AI outputs against originals.\n" +
            "8. Remote Archiving: WebDAV / NAS archiving connects directly to your configured endpoint; risks from target device or network configuration rest with you."

    val FULL_CLAUSES: List<Pair<String, String>> = listOf(
        "1. Neutral Local Tool" to "Siftkeep is an independent open-source local tool (GPL-3.0) designed as a privacy browser and personal local media organizer.",
        "2. User Actions & Responsibility" to "You must independently verify the legality and authorization of any content accessed, saved, transcribed, pushed, or shared using this software.",
        "3. Prohibited Uses" to "This software must not be used to break DRM, encrypted transport, paywalls, or membership checks, or perform automated high-frequency requests.",
        "4. Local-First & Zero Tracking" to "Zero analytics SDKs, zero ad SDKs, and zero developer cloud servers. All data and Keystore-encrypted credentials stay strictly on your device.",
        "5. AI Processing Scope & AS-IS Warranty" to "AI only operates upon your explicit request on the current public webpage or files in Library, and never scans other device directories or apps.",
        "6. Third-Party AI & Plugin Sources" to "BYOK requests go directly to your chosen provider; offline plugin models come from third-party open-source repos or mirrors with SHA-256 verification.",
        "7. Encrypted Vault & AI Output Notice" to "Local Encrypted Vault is physically isolated from search, AI memory, footprint, and archiving with no backdoor. Verify AI outputs against originals.",
        "8. Remote Archiving Responsibility" to "WebDAV / NAS remote archiving connects directly to your configured endpoint; target device and network risks rest with you.",
    )

    @Composable
    fun localizedShortSummary(): String = stringResource(R.string.mvp_comp_short_summary)

    @Composable
    fun localizedFullClauses(): List<Pair<String, String>> = listOf(
        stringResource(R.string.mvp_comp_1_t) to stringResource(R.string.mvp_comp_1_b),
        stringResource(R.string.mvp_comp_2_t) to stringResource(R.string.mvp_comp_2_b),
        stringResource(R.string.mvp_comp_3_t) to stringResource(R.string.mvp_comp_3_b),
        stringResource(R.string.mvp_comp_4_t) to stringResource(R.string.mvp_comp_4_b),
        stringResource(R.string.mvp_comp_5_t) to stringResource(R.string.mvp_comp_5_b),
        stringResource(R.string.mvp_comp_6_t) to stringResource(R.string.mvp_comp_6_b),
        stringResource(R.string.mvp_comp_7_t) to stringResource(R.string.mvp_comp_7_b),
        stringResource(R.string.mvp_comp_8_t) to stringResource(R.string.mvp_comp_8_b),
    )
}

/**
 * 「使用指南」全屏二级页（可折叠章节 + 一键填入免费预设 + FAQ + 合规与责任边界）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UserGuideOverlay(
    container: AppContainer,
    onClose: () -> Unit,
    onGoBrowse: () -> Unit,
    onGoLibrary: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    BackHandler { onClose() }

    var ch1 by remember { mutableStateOf(true) }
    var ch2 by remember { mutableStateOf(false) }
    var ch3 by remember { mutableStateOf(true) }
    var ch4 by remember { mutableStateOf(false) }
    var ch5 by remember { mutableStateOf(false) }
    var ch6 by remember { mutableStateOf(false) }
    var chFaq by remember { mutableStateOf(false) }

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
                Column {
                    Text(stringResource(R.string.mvp_guide_title), color = p.ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.mvp_guide_version), color = p.inkSecondary, fontSize = 11.5.sp)
                }
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 1. 快速上手
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch1_t), ch1, { ch1 = !ch1 }) {
                        GuideBullet(stringResource(R.string.mvp_guide_ch1_b1))
                        GuideBullet(stringResource(R.string.mvp_guide_ch1_b2))
                        GuideBullet(stringResource(R.string.mvp_guide_ch1_b3))
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.mvp_guide_go_browse), filled = true) { onClose(); onGoBrowse() }
                            PillButton(stringResource(R.string.mvp_guide_go_library)) { onClose(); onGoLibrary() }
                        }
                    }
                }

                // 2. 媒体库、播单与呼吸光带播放器
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch2_t), ch2, { ch2 = !ch2 }) {
                        GuideBullet(stringResource(R.string.mvp_guide_ch2_b1))
                        GuideBullet(stringResource(R.string.mvp_guide_ch2_b2))
                        GuideBullet(stringResource(R.string.mvp_guide_ch2_b3))
                        GuideBullet(stringResource(R.string.mvp_guide_ch2_b4))
                        Spacer(Modifier.height(6.dp))
                        PillButton(stringResource(R.string.mvp_guide_go_library), filled = true) { onClose(); onGoLibrary() }
                    }
                }

                // 3. AI 指令、拟真语音与本地记忆
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch3_t), ch3, { ch3 = !ch3 }) {
                        GuideBullet(stringResource(R.string.mvp_guide_ch3_b1))
                        GuideBullet(stringResource(R.string.mvp_guide_ch3_b2))
                        GuideBullet(stringResource(R.string.mvp_guide_ch3_b3))
                        GuideBullet(stringResource(R.string.mvp_guide_ch3_b4))
                        Spacer(Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(stringResource(R.string.mvp_guide_cfg_ai), filled = true) { onClose(); onOpenSettings() }
                            PillButton(stringResource(R.string.mvp_guide_fill_zhipu)) {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setAiBaseUrl("https://open.bigmodel.cn/api/paas/v4")
                                    container.settings.setAiModel("glm-4.5-flash")
                                }
                                context.toast(context.getString(R.string.mvp_guide_zhipu_toast))
                                onClose()
                                onOpenSettings()
                            }
                            PillButton(stringResource(R.string.mvp_guide_fill_asr)) {
                                container.appScope.launch {
                                    container.settings.setAiEnabled(true)
                                    container.settings.setAsrBaseUrl("https://api.siliconflow.cn/v1")
                                    container.settings.setAsrModel("FunAudioLLM/SenseVoiceSmall")
                                }
                                context.toast(context.getString(R.string.mvp_guide_asr_toast))
                                onClose()
                                onOpenSettings()
                            }
                        }
                    }
                }

                // 4. 本地加密保险箱
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch4_t), ch4, { ch4 = !ch4 }) {
                        GuideBullet(stringResource(R.string.mvp_guide_ch4_b1))
                        GuideBullet(stringResource(R.string.mvp_guide_ch4_b2))
                    }
                }

                // 5. WebDAV / NAS 归档与空间体检
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch5_t), ch5, { ch5 = !ch5 }) {
                        GuideBullet(stringResource(R.string.mvp_guide_ch5_b1))
                        GuideBullet(stringResource(R.string.mvp_guide_ch5_b2))
                        Spacer(Modifier.height(6.dp))
                        PillButton(stringResource(R.string.mvp_guide_cfg_nas), filled = true) { onClose(); onOpenSettings() }
                    }
                }

                // 6. 插件中心与开源说明
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch6_t), ch6, { ch6 = !ch6 }) {
                        GuideBullet(stringResource(R.string.mvp_guide_ch6_b1))
                        GuideBullet(stringResource(R.string.mvp_guide_ch6_b2))
                    }
                }

                // 7. 常见问题与排错速查
                item {
                    GuideSectionCard(stringResource(R.string.mvp_guide_ch7_t), chFaq, { chFaq = !chFaq }) {
                        FaqItem(stringResource(R.string.mvp_guide_faq1_q), stringResource(R.string.mvp_guide_faq1_a))
                        FaqItem(stringResource(R.string.mvp_guide_faq2_q), stringResource(R.string.mvp_guide_faq2_a))
                        FaqItem(stringResource(R.string.mvp_guide_faq3_q), stringResource(R.string.mvp_guide_faq3_a))
                        FaqItem(stringResource(R.string.mvp_guide_faq4_q), stringResource(R.string.mvp_guide_faq4_a))
                        FaqItem(stringResource(R.string.mvp_guide_faq5_q), stringResource(R.string.mvp_guide_faq5_a))
                    }
                }

                // 软件级合规声明与责任边界（固定展开展示）
                item {
                    val clauses = ComplianceNotices.localizedFullClauses()
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(stringResource(R.string.mvp_comp_section_title), color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        clauses.forEachIndexed { idx, (title, body) ->
                            if (idx > 0) HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(title, color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(body, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideSectionCard(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val p = Xiu.palette
    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onToggle),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(
                stringResource(if (expanded) R.string.mvp_collapse else R.string.mvp_expand),
                color = p.inkSecondary,
                fontSize = 12.sp,
            )
        }
        if (expanded) {
            HorizontalDivider(color = p.hairline.copy(alpha = 0.6f), thickness = 0.5.dp)
            content()
        }
    }
}

@Composable
private fun GuideBullet(text: String) {
    val p = Xiu.palette
    Text("· $text", color = p.ink, fontSize = 12.5.sp, lineHeight = 19.sp)
}

@Composable
private fun FaqItem(q: String, a: String) {
    val p = Xiu.palette
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.mvp_guide_q_fmt, q), color = p.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp)
        Text(stringResource(R.string.mvp_guide_a_fmt, a), color = p.inkSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
}
