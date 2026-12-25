package com.bx.xiutanmu.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.hostOf
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface

/**
 * 居中胶囊智能地址栏：输入网址、关键词或直接粘贴分享文案。
 */
@Composable
fun AddressBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .xiuSurface(p, RoundedCornerShape(27.dp), elevation = 8.dp)
            .padding(start = 18.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XiuIcon(R.drawable.ic_search, size = 20.dp, tint = p.inkSecondary)
        Spacer(Modifier.width(10.dp))
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = p.ink, fontSize = 16.sp),
            cursorBrush = SolidColor(p.ink),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onSubmit() }),
            modifier = Modifier
                .weight(1f)
                .onFocusChanged { if (it.isFocused) onFocused() },
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(stringResource(R.string.coreui_address_placeholder), color = p.inkSecondary, fontSize = 16.sp, maxLines = 1)
                    }
                    inner()
                }
            },
        )
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(p.ink)
                .clickable(onClick = onSubmit),
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(R.drawable.ic_arrow_right, size = 18.dp, tint = p.onInk, contentDescription = stringResource(R.string.coreui_action_open))
        }
    }
}

/**
 * 剪贴板轻横幅（地址栏下方、非侵入式圆角）。
 * @param link 已在本地识别出的链接；为 null 表示尚未读取剪贴板内容（默认关闭自动预览时）
 */
@Composable
fun ClipboardHint(link: String?, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val p = Xiu.palette
    Row(
        Modifier
            .padding(top = 12.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(p.surface.copy(alpha = if (p.isDark) 1f else 0.7f))
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(if (link != null) R.string.coreui_clip_link_detected else R.string.coreui_clip_has_content),
                color = p.inkSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (link != null) hostOf(link).ifEmpty { link } else stringResource(R.string.coreui_clip_tap_go),
                color = p.ink,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(stringResource(R.string.coreui_action_go), color = p.ink, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp))
        Box(
            Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(R.drawable.ic_close, size = 16.dp, tint = p.inkSecondary, contentDescription = stringResource(R.string.coreui_action_dismiss))
        }
    }
}

