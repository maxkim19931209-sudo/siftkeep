package com.bx.xiutanmu.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.ImageHit
import com.bx.xiutanmu.core.database.BookmarkEntity
import com.bx.xiutanmu.core.resolver.LinkResolver
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.Xiu

/** 书签长按菜单 */
@Composable
fun BookmarkMenuDialog(
    item: BookmarkEntity,
    onDismiss: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    XiuDialog(onDismiss = onDismiss, title = item.title) {
        Text(item.url, color = Xiu.palette.inkSecondary, fontSize = 12.sp, maxLines = 2)
        Spacer(Modifier.height(6.dp))
        SheetAction(stringResource(if (item.pinned) R.string.coreui_bookmark_unpin else R.string.coreui_bookmark_pin)) { onTogglePin(); onDismiss() }
        SheetAction(stringResource(R.string.coreui_bookmark_edit_action)) { onEdit() }
        SheetAction(stringResource(if (confirmDelete) R.string.coreui_bookmark_confirm_delete else R.string.coreui_action_delete)) {
            if (confirmDelete) {
                onDelete()
                onDismiss()
            } else {
                confirmDelete = true
            }
        }
        SheetAction(stringResource(R.string.coreui_action_cancel), secondary = true, onClick = onDismiss)
    }
}

/**
 * 新增 / 编辑书签。网址输入同样支持粘贴整段分享文案，自动提取链接。
 */
@Composable
fun BookmarkEditDialog(
    initialTitle: String,
    initialUrl: String,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, url: String) -> Unit,
) {
    val context = LocalContext.current
    var title by remember { mutableStateOf(initialTitle) }
    var url by remember { mutableStateOf(initialUrl) }
    XiuDialog(onDismiss = onDismiss, title = stringResource(if (isNew) R.string.coreui_bookmark_add_title else R.string.coreui_bookmark_edit_title)) {
        XiuTextField(title, { title = it }, stringResource(R.string.coreui_bookmark_field_name))
        XiuTextField(url, { url = it }, stringResource(R.string.coreui_bookmark_field_url), KeyboardType.Uri)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.End)) {
            PillButton(stringResource(R.string.coreui_action_cancel), onClick = onDismiss)
            PillButton(stringResource(R.string.coreui_action_save), filled = true) {
                val resolved = LinkResolver.detectLink(url)
                if (resolved == null) {
                    context.toast(context.getString(R.string.coreui_bookmark_invalid_url))
                } else {
                    onSave(title, resolved)
                    onDismiss()
                }
            }
        }
    }
}

/** 网页长按图片菜单 */
@Composable
fun ImageActionDialog(
    hit: ImageHit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
) {
    XiuDialog(onDismiss = onDismiss, title = stringResource(R.string.coreui_image_dialog_title)) {
        Text(
            if (hit.imageUrl.startsWith("data:")) stringResource(R.string.coreui_image_embedded_data) else hit.imageUrl,
            color = Xiu.palette.inkSecondary,
            fontSize = 12.sp,
            maxLines = 2,
        )
        Spacer(Modifier.height(6.dp))
        SheetAction(stringResource(R.string.coreui_image_save_gallery)) { onSave(); onDismiss() }
        if (!hit.imageUrl.startsWith("data:")) {
            SheetAction(stringResource(R.string.coreui_image_copy_link)) { onCopy(); onDismiss() }
            SheetAction(stringResource(R.string.coreui_image_share_link)) { onShare(); onDismiss() }
        }
        SheetAction(stringResource(R.string.coreui_action_cancel), secondary = true, onClick = onDismiss)
    }
}
