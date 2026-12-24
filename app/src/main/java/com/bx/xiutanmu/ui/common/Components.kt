package com.bx.xiutanmu.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface

/** 极简对话框容器 */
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
                .xiuSurface(p, RoundedCornerShape(24.dp), elevation = 0.dp)
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            if (title != null) {
                Text(title, color = p.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2)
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
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 14.dp),
    )
}

/** 中性配色输入框 */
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
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        shape = RoundedCornerShape(14.dp),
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

/** 胶囊按钮：filled = 主按钮（墨色底），否则为描边弱按钮 */
@Composable
fun PillButton(
    text: String,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
    enabled: Boolean = true,
    @DrawableRes icon: Int? = null,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val fg = if (filled) p.onInk else p.ink
    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.35f)
            .height(38.dp)
            .clip(CircleShape)
            .background(if (filled) p.ink else p.background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            XiuIcon(icon, size = 16.dp, tint = fg)
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            color = fg,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 圆形图标按钮 */
@Composable
fun CircleIconButton(
    @DrawableRes icon: Int,
    contentDescription: String?,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    filledBackground: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    Box(
        Modifier
            .size(size)
            .alpha(if (enabled) 1f else 0.35f)
            .clip(CircleShape)
            .then(if (filledBackground) Modifier.background(p.background) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        XiuIcon(icon, size = iconSize, contentDescription = contentDescription)
    }
}
