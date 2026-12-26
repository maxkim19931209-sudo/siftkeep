package com.bx.xiutanmu.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface

/**
 * 底部毛玻璃抽屉容器（Design System v2.0）：
 * 顶部 `28dp` 圆角 + `36×4dp` 抓手条 + 半透明毛玻璃底 + `20dp` 内边距 + 底部安全区。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XiuBottomSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    secure: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = Xiu.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
        containerColor = p.sheetSurface,
        contentColor = p.ink,
        scrimColor = Color(0x73000000),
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

/** 极简毛玻璃对话框容器（用于紧凑确认框） */
@Composable
fun XiuDialog(
    onDismiss: () -> Unit,
    title: String? = null,
    secure: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = Xiu.palette
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            securePolicy = if (secure) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 12.dp, opaque = true)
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
    val view = LocalView.current
    Text(
        text = text,
        color = if (secondary) p.inkSecondary else p.ink,
        fontSize = 15.sp,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(XiuRadius.Control))
            .clickable {
                SiftkeepHaptics.tick(view)
                onClick()
            }
            .padding(horizontal = 8.dp, vertical = 14.dp),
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

/** 敏感凭证输入框：默认掩码（PasswordVisualTransformation），右侧小眼睛图标切换明文/密文 */
@Composable
fun XiuSecretField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    var visible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = {
            Text(
                placeholder,
                color = p.inkSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            CircleIconButton(
                icon = if (visible) com.bx.xiutanmu.R.drawable.ic_eye else com.bx.xiutanmu.R.drawable.ic_eye_off,
                contentDescription = androidx.compose.ui.res.stringResource(
                    if (visible) com.bx.xiutanmu.R.string.fin_hide_secret else com.bx.xiutanmu.R.string.fin_show_secret,
                ),
                size = 34.dp,
                iconSize = 18.dp,
                tint = p.inkSecondary,
            ) {
                visible = !visible
            }
        },
        shape = RoundedCornerShape(XiuRadius.Control),
        textStyle = androidx.compose.ui.text.TextStyle(color = p.ink, fontSize = 13.sp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = p.ink,
            unfocusedBorderColor = p.hairline,
            cursorColor = p.ink,
            focusedTextColor = p.ink,
            unfocusedTextColor = p.ink,
        ),
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
    )
}

/**
 * 统一微立体光学胶囊按钮（Design System v2.0）：
 * - `filled = true`：素白为深炭垂直微渐变（#25272C → #111214）+ 顶部 1dp 淡内高光（#FFFFFF26）+ 柔雾影；曜黑为柔白高光胶囊；
 * - 次按钮 / outlined：半透明毛玻璃底 + 1dp 亮边，无粗黑边框；
 * - 统一按压缩放 `0.96f` 弹性回弹 + 可开关轻量触感反馈。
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
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "pillScale",
    )

    val fg = when {
        filled -> p.onInk
        textOnly -> p.inkSecondary
        else -> p.ink
    }
    val shape = RoundedCornerShape(XiuRadius.Control)
    val bgMod = when {
        filled && !p.isDark -> Modifier
            .shadow(6.dp, shape, clip = false, ambientColor = Color(0x28111214), spotColor = Color(0x22111214))
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color(0xFF25272C), Color(0xFF111214))))
            .border(1.dp, Brush.verticalGradient(listOf(Color(0x26FFFFFF), Color.Transparent)), shape)
        filled && p.isDark -> Modifier
            .clip(shape)
            .background(Color(0xFFF4F3EF))
        textOnly -> Modifier.clip(shape).background(Color.Transparent)
        outlined -> Modifier
            .clip(shape)
            .background(p.glassPill.copy(alpha = 0.65f))
            .border(1.dp, p.glassBorder, shape)
        else -> Modifier
            .clip(shape)
            .background(p.glassPill)
            .border(1.dp, p.glassBorder, shape)
    }

    Row(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .alpha(if (enabled) 1f else 0.36f)
            .height(38.dp)
            .then(bgMod)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
            ) {
                SiftkeepHaptics.tick(view)
                onClick()
            }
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

/** 无边框细长扁平胶囊开关（高 26dp / 宽 46dp，滑块带轻投影） */
@Composable
fun XiuSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val view = LocalView.current
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 22.dp else 2.dp,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
        label = "switchOffset",
    )
    val trackBg = when {
        checked && !p.isDark -> Color(0xFF14161A)
        checked && p.isDark -> Color(0xFFF2F4F7)
        !checked && !p.isDark -> Color(0xFFE2E5EA)
        else -> Color(0xFF2A2E37)
    }
    val thumbBg = when {
        checked && p.isDark -> Color(0xFF14161A)
        else -> Color(0xFFFFFFFF)
    }

    Box(
        modifier = modifier
            .size(width = 46.dp, height = 26.dp)
            .clip(CircleShape)
            .background(trackBg)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                SiftkeepHaptics.tick(view)
                onCheckedChange(!checked)
            }
            .padding(2.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .shadow(2.dp, CircleShape, clip = false, ambientColor = Color(0x22000000), spotColor = Color(0x1E000000))
                .clip(CircleShape)
                .background(thumbBg),
        )
    }
}

/** 圆形图标按钮（语义 contentDescription 适配 TalkBack + 0.96f 按压缩放） */
@Composable
fun CircleIconButton(
    @DrawableRes icon: Int,
    contentDescription: String?,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    tint: Color = Color.Unspecified,
    filledBackground: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "circleScale",
    )
    val resolvedTint = if (tint == Color.Unspecified) p.ink else tint
    Box(
        Modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .size(size)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .then(
                if (filledBackground) {
                    Modifier.background(p.glassPill).border(1.dp, p.glassBorder, CircleShape)
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
            ) {
                SiftkeepHaptics.tick(view)
                onClick()
            },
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
