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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        SheetAction(if (item.pinned) "取消置顶" else "置顶") { onTogglePin(); onDismiss() }
        SheetAction("改名 / 编辑网址") { onEdit() }
        SheetAction(if (confirmDelete) "再次点击确认删除" else "删除") {
            if (confirmDelete) {
                onDelete()
                onDismiss()
            } else {
                confirmDelete = true
            }
        }
        SheetAction("取消", secondary = true, onClick = onDismiss)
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
    XiuDialog(onDismiss = onDismiss, title = if (isNew) "添加书签" else "编辑书签") {
        XiuTextField(title, { title = it }, "名称")
        XiuTextField(url, { url = it }, "网址", KeyboardType.Uri)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, androidx.compose.ui.Alignment.End)) {
            PillButton("取消", onClick = onDismiss)
            PillButton("保存", filled = true) {
                val resolved = LinkResolver.detectLink(url)
                if (resolved == null) {
                    context.toast("请输入有效网址")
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
    XiuDialog(onDismiss = onDismiss, title = "图片") {
        Text(
            if (hit.imageUrl.startsWith("data:")) "内嵌图片数据" else hit.imageUrl,
            color = Xiu.palette.inkSecondary,
            fontSize = 12.sp,
            maxLines = 2,
        )
        Spacer(Modifier.height(6.dp))
        SheetAction("保存原图到相册") { onSave(); onDismiss() }
        if (!hit.imageUrl.startsWith("data:")) {
            SheetAction("复制图片链接") { onCopy(); onDismiss() }
            SheetAction("分享图片链接") { onShare(); onDismiss() }
        }
        SheetAction("取消", secondary = true, onClick = onDismiss)
    }
}
