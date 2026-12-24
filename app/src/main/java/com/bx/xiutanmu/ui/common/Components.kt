package com.bx.xiutanmu.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface

/**
 * 底部抽屉容器（Design System v1.0）：
 * 顶部 `28dp` 圆角 + `36×4dp` 抓手条 + `20dp` 内边距 + 底部安全区。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XiuBottomSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = Xiu.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = p.surface,
        contentColor = p.ink,
        shape = RoundedCornerShape(topStart = XiuRadius.SheetTop, topEnd = XiuRadius.SheetTop),
        dragHandle = {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(p.hairline),
                )
            }
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    color = p.ink,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
            }
            content()
        }
    }
}

/** 极简对话框容器（用于紧凑确认框与关于页） */
@Composable
fun XiuDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = Xiu.palette
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 0.dp)
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            if (!title.isNullOrBlank()) {
                Text(
                    title,
                    color = p.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
            }
            content()
        }
    }
}

/** 动作列表项 */
@Composable
fun SheetAction(text: String, secondary: Boolean = false, onClick: () -> Unit) {
    val p = Xiu.palette
    Text(
        text = text,
        color = if (secondary) p.inkSecondary else p.ink,
        fontSize = 15.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(XiuRadius.Control))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 14.dp),
    )
}

/** 中性配色输入框（圆角 14dp） */
@Composable
fun XiuTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val p = Xiu.palette
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = RoundedCornerShape(XiuRadius.Control),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.ink,
            unfocusedBorderColor = p.hairline,
            focusedLabelColor = p.ink,
            unfocusedLabelColor = p.inkSecondary,
            cursorColor = p.ink,
            focusedTextColor = p.ink,
            unfocusedTextColor = p.ink,
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

/**
 * 统一按钮（按钮降噪原则）：
 * - `filled = true`：全屏/卡片唯一主按钮（高反差实心墨底）；
 * - `outlined = true`：幽灵描边次按钮；
 * - `textOnly = true`：纯文字弱按钮；
 * - 默认：浅凹槽底（`surfaceMuted` + 14dp 圆角）。
 */
@Composable
fun PillButton(
    text: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    outlined: Boolean = false,
    textOnly: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val fg = when {
        filled -> p.onInk
        textOnly -> p.inkSecondary
        else -> p.ink
    }
    val shape = RoundedCornerShape(XiuRadius.Control)
    val bgMod = when {
        filled -> Modifier.background(p.ink)
        textOnly -> Modifier.background(Color.Transparent)
        outlined -> Modifier.border(1.dp, p.hairline, shape)
        else -> Modifier.background(p.surfaceMuted)
    }
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.36f)
            .height(38.dp)
            .clip(shape)
            .then(bgMod)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = if (textOnly) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            XiuIcon(icon, size = 16.dp, tint = fg, contentDescription = null)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            color = fg,
            fontSize = 13.sp,
            fontWeight = if (filled) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 圆形图标按钮（语义 contentDescription 适配 TalkBack；支持覆盖 tint 适配深色顶栏） */
@Composable
fun CircleIconButton(
    @DrawableRes icon: Int,
    contentDescription: String?,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color = Color.Unspecified,
    filledBackground: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val resolvedTint = if (tint == Color.Unspecified) p.ink else tint
    Box(
        Modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .then(if (filledBackground) Modifier.background(p.surfaceMuted) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        XiuIcon(icon, size = iconSize, tint = resolvedTint, contentDescription = contentDescription)
    }
}

/** 低对比度微闪骨架屏（用于解析/加载过渡态） */
@Composable
fun SkeletonBox(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = XiuRadius.Control,
) {
    val p = Xiu.palette
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeletonAlpha",
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(p.surfaceMuted.copy(alpha = alpha)),
    )
}
