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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.launch

/**
 * 右上角盾牌：全局广告拦截开关 + 按域名记忆放行状态并一键刷新重载。
 */
@Composable
fun ShieldButton(
    adBlocker: AdBlocker,
    currentHost: String? = null,
    onReload: (() -> Unit)? = null,
) {
    val p = Xiu.palette
    val enabled by adBlocker.enabled.collectAsStateWithLifecycle()
    val douyinClean by adBlocker.douyinClean.collectAsStateWithLifecycle()
    val strictPurify by adBlocker.strictPurify.collectAsStateWithLifecycle()
    val allowedHosts by adBlocker.allowedHosts.collectAsStateWithLifecycle()
    val blocked by adBlocker.blockedOnPage.collectAsStateWithLifecycle()
    val intercepted by adBlocker.interceptedOnPage.collectAsStateWithLifecycle()
    val rules by adBlocker.ruleCount.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val blink = remember { Animatable(1f) }

    // 静默拦截外跳/弹窗时不弹提示条，只让角标闪烁两下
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

    Box {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable { open = true },
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(
                R.drawable.ic_shield,
                size = 22.dp,
                tint = if (activeOnCurrent) p.ink else p.inkSecondary.copy(alpha = 0.45f),
                contentDescription = "广告拦截",
            )
            if (intercepted > 0) {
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
                        if (intercepted > 9) "9+" else "$intercepted",
                        color = p.onInk,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else if (activeOnCurrent && blocked > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 9.dp, end = 9.dp)
                        .size(5.dp)
                        .background(p.ink, CircleShape),
                )
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(18.dp),
            containerColor = p.surface,
        ) {
            Column(Modifier.width(256.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("广告拦截", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Switch(
                        checked = enabled,
                        onCheckedChange = { v -> scope.launch { adBlocker.setEnabled(v) } },
                    )
                }
                Text(
                    when {
                        !enabled -> "已全局关闭"
                        isCurrentAllowed -> "当前域名已放行"
                        else -> "本页已拦截 $blocked 个请求"
                    },
                    color = p.inkSecondary,
                    fontSize = 12.sp,
                )
                Text("内置离线规则 $rules 条 · 已放行 ${allowedHosts.size} 个域名", color = p.inkSecondary, fontSize = 11.sp)
                if (intercepted > 0) {
                    Text("本页已静默拦截外部跳转/弹窗 $intercepted 次", color = p.inkSecondary, fontSize = 11.sp)
                }

                if (normalizedHost != null && enabled) {
                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = p.hairline, thickness = 0.5.dp)
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("强力净化（本页）", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("拦第三方图/脚本，放行视频流", color = p.inkSecondary, fontSize = 11.sp)
                        }
                        Switch(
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
                                Text("抖音纯净去边框", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text("隐藏唤端条、侧栏与遮罩", color = p.inkSecondary, fontSize = 11.sp)
                            }
                            Switch(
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
                    Spacer(Modifier.height(8.dp))
                    Text(
                        normalizedHost,
                        color = p.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(8.dp))
                    PillButton(
                        text = if (isCurrentAllowed) "恢复拦截并刷新" else "放行此域名并刷新",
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
