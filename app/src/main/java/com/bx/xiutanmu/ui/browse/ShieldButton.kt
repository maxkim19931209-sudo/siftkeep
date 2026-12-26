package com.bx.xiutanmu.ui.browse

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.XiuSwitch
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.launch

/**
 * 右上角盾牌（0.5.0）：
 * 纯净阅读总开关 + 三分类独立开关与实时计数（广告与追踪 / App 唤起与跳转 / 弹窗遮罩）
 * + 本页已拦域名明细 + 强力净化 + 抖音纯净去边框 + 单站临时放行并刷新。
 */
@Composable
fun ShieldButton(
    adBlocker: AdBlocker,
    currentHost: String? = null,
    onReload: (() -> Unit)? = null,
    glassStyle: Boolean = false,
) {
    val p = Xiu.palette
    val enabled by adBlocker.enabled.collectAsStateWithLifecycle()
    val blockAds by adBlocker.blockAds.collectAsStateWithLifecycle()
    val blockAppJump by adBlocker.blockAppJump.collectAsStateWithLifecycle()
    val blockOverlay by adBlocker.blockOverlay.collectAsStateWithLifecycle()
    val douyinClean by adBlocker.douyinClean.collectAsStateWithLifecycle()
    val strictPurify by adBlocker.strictPurify.collectAsStateWithLifecycle()
    val allowedHosts by adBlocker.allowedHosts.collectAsStateWithLifecycle()
    val blocked by adBlocker.blockedOnPage.collectAsStateWithLifecycle()
    val intercepted by adBlocker.interceptedOnPage.collectAsStateWithLifecycle()
    val overlayBlocked by adBlocker.overlayBlockedOnPage.collectAsStateWithLifecycle()
    val blockedDomains by adBlocker.blockedDomainsOnPage.collectAsStateWithLifecycle()
    val rules by adBlocker.ruleCount.collectAsStateWithLifecycle()

    var open by remember { mutableStateOf(false) }
    var showDomains by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val blink = remember { Animatable(1f) }

    LaunchedEffect(intercepted) {
        if (intercepted > 0) {
            repeat(2) {
                blink.animateTo(0.2f, tween(140))
                blink.animateTo(1f, tween(160))
            }
        }
    }

    val normalizedHost = remember(currentHost) { AdBlocker.normalizeHost(currentHost) }
    val isCurrentAllowed = normalizedHost != null && normalizedHost in allowedHosts
    val activeOnCurrent = enabled && !isCurrentAllowed
    val totalPageBlocked = blocked + intercepted + overlayBlocked

    Box {
        if (glassStyle) {
            val bgColor = if (p.isDark) androidx.compose.ui.graphics.Color(0xFF1A222E).copy(alpha = 0.88f) else androidx.compose.ui.graphics.Color.White.copy(alpha = 0.88f)
            val borderColor = if (p.isDark) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.White
            val strokeColor = if (activeOnCurrent) {
                if (p.isDark) androidx.compose.ui.graphics.Color(0xFFE2ECF8) else androidx.compose.ui.graphics.Color(0xFF1E293B)
            } else {
                p.inkSecondary.copy(alpha = 0.48f)
            }
            val fillColor = if (activeOnCurrent) androidx.compose.ui.graphics.Color(0xFF7EC4FF).copy(alpha = 0.28f) else androidx.compose.ui.graphics.Color.Transparent
            Box(
                Modifier
                    .size(38.dp)
                    .background(bgColor, CircleShape)
                    .clip(CircleShape)
                    .clickable { open = true },
                contentAlignment = Alignment.Center,
            ) {
                androidx.compose.foundation.Canvas(Modifier.size(38.dp)) {
                    // 极细内高光描边
                    drawCircle(
                        color = borderColor,
                        radius = size.minDimension / 2f - 0.6.dp.toPx(),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
                    )
                    // 圆角盾牌路径（居中 20dp）
                    val s = 18.dp.toPx()
                    val ox = (size.width - s) / 2f
                    val oy = (size.height - s) / 2f
                    val shield = androidx.compose.ui.graphics.Path().apply {
                        moveTo(ox + s * 0.50f, oy + s * 0.06f)
                        lineTo(ox + s * 0.88f, oy + s * 0.22f)
                        quadraticTo(ox + s * 0.88f, oy + s * 0.66f, ox + s * 0.50f, oy + s * 0.94f)
                        quadraticTo(ox + s * 0.12f, oy + s * 0.66f, ox + s * 0.12f, oy + s * 0.22f)
                        close()
                    }
                    if (activeOnCurrent) {
                        drawPath(shield, color = fillColor)
                    }
                    drawPath(
                        shield,
                        color = strokeColor,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 1.65.dp.toPx(),
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                        ),
                    )
                    // 极简对勾
                    if (activeOnCurrent) {
                        val check = androidx.compose.ui.graphics.Path().apply {
                            moveTo(ox + s * 0.34f, oy + s * 0.50f)
                            lineTo(ox + s * 0.46f, oy + s * 0.62f)
                            lineTo(ox + s * 0.67f, oy + s * 0.38f)
                        }
                        drawPath(
                            check,
                            color = strokeColor,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 1.65.dp.toPx(),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                join = androidx.compose.ui.graphics.StrokeJoin.Round,
                            ),
                        )
                    }
                }
            }
        } else {
            Box(
                Modifier.size(40.dp).clip(CircleShape).clickable { open = true },
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(
                    R.drawable.ic_shield,
                    size = 22.dp,
                    tint = if (activeOnCurrent) p.ink else p.inkSecondary.copy(alpha = 0.45f),
                    contentDescription = stringResource(R.string.coreui_shield_cd),
                )
            }
        }
        if (activeOnCurrent && totalPageBlocked > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 2.dp)
                    .graphicsLayer { alpha = blink.value }
                    .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                    .background(p.ink, CircleShape)
                    .padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (totalPageBlocked > 99) "99+" else "$totalPageBlocked",
                    color = p.onInk,
                    fontSize = 9.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(18.dp),
            containerColor = p.sheetSurface,
        ) {
            Column(
                Modifier
                    .width(248.dp)
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.coreui_shield_master_switch), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    XiuSwitch(checked = enabled, onCheckedChange = { v -> scope.launch { adBlocker.setEnabled(v) } })
                }
                Text(stringResource(R.string.coreui_shield_stats, rules, allowedHosts.size), color = p.inkSecondary, fontSize = 11.sp)

                if (enabled) {
                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                    CategorySwitchRow(stringResource(R.string.coreui_shield_cat_ads), blocked, blockAds, onRowClick = { if (blockedDomains.isNotEmpty()) showDomains = !showDomains }) { v -> scope.launch { adBlocker.setBlockAds(v) } }
                    CategorySwitchRow(stringResource(R.string.coreui_shield_cat_app_jump), intercepted, blockAppJump, onRowClick = { if (blockedDomains.isNotEmpty()) showDomains = !showDomains }) { v -> scope.launch { adBlocker.setBlockAppJump(v) } }
                    CategorySwitchRow(stringResource(R.string.coreui_shield_cat_overlay), overlayBlocked, blockOverlay, onRowClick = { if (blockedDomains.isNotEmpty()) showDomains = !showDomains }) { v -> scope.launch { adBlocker.setBlockOverlay(v) } }

                    if (blockedDomains.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Row(
                            Modifier.fillMaxWidth().clickable { showDomains = !showDomains }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(stringResource(R.string.coreui_shield_blocked_domains, blockedDomains.size), color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.weight(1f))
                            Text(stringResource(if (showDomains) R.string.coreui_action_collapse else R.string.coreui_action_expand), color = p.inkSecondary, fontSize = 11.sp)
                        }
                        if (showDomains) {
                            blockedDomains.take(15).forEach { d ->
                                Text("· $d", color = p.inkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }

                    if (normalizedHost != null) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.coreui_shield_strict_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(stringResource(R.string.coreui_shield_strict_desc), color = p.inkSecondary, fontSize = 11.sp)
                            }
                            XiuSwitch(
                                checked = strictPurify,
                                onCheckedChange = { v ->
                                    adBlocker.setStrictPurify(v)
                                    open = false
                                    onReload?.invoke()
                                },
                            )
                        }
                        if (AdBlocker.isDouyinHost(normalizedHost)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.coreui_shield_douyin_clean_title), color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Text(stringResource(R.string.coreui_shield_douyin_clean_desc), color = p.inkSecondary, fontSize = 11.sp)
                                }
                                XiuSwitch(
                                    checked = douyinClean,
                                    onCheckedChange = { v ->
                                        open = false
                                        scope.launch {
                                            adBlocker.setDouyinClean(v)
                                            onReload?.invoke()
                                        }
                                    },
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        PillButton(
                            text = if (isCurrentAllowed) stringResource(R.string.coreui_shield_resume_host, normalizedHost) else stringResource(R.string.coreui_shield_allow_host),
                            filled = !isCurrentAllowed,
                            icon = R.drawable.ic_refresh,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            open = false
                            scope.launch {
                                adBlocker.toggleHostAllowed(normalizedHost)
                                onReload?.invoke()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategorySwitchRow(
    label: String,
    count: Int,
    checked: Boolean,
    onRowClick: () -> Unit = {},
    onCheckedChange: (Boolean) -> Unit,
) {
    val p = Xiu.palette
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$label ($count)",
            color = p.ink,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f).clickable(onClick = onRowClick).padding(vertical = 4.dp),
        )
        XiuSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
