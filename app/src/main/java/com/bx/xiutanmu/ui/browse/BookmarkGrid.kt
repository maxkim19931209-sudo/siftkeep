package com.bx.xiutanmu.ui.browse

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.bookmarks.BookmarkRepository
import com.bx.xiutanmu.core.bookmarks.FaviconCache
import com.bx.xiutanmu.core.database.BookmarkEntity
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlin.math.roundToInt

private const val COLUMNS = 4
private val CELL_HEIGHT = 100.dp

/**
 * 首页书签宫格（每行 4 个，首屏 4×2），内容全部来自用户书签。
 *
 * 手势：
 * - 轻点：打开网站；
 * - 长按后拖动：实时重排，松手写回数据库；
 * - 长按不拖动：松手后弹出操作菜单（置顶 / 改名 / 删除）。
 */
@Composable
fun BookmarkGrid(
    items: List<BookmarkEntity>,
    onOpen: (BookmarkEntity) -> Unit,
    onAdd: () -> Unit,
    onMenu: (BookmarkEntity) -> Unit,
    onReorder: (List<BookmarkEntity>, Long) -> Unit,
    favicons: FaviconCache? = null,
) {
    val haptic = LocalHapticFeedback.current
    var local by remember { mutableStateOf(items) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    LaunchedEffect(items) { if (draggingId == null) local = items }

    val openState = rememberUpdatedState(onOpen)
    val menuState = rememberUpdatedState(onMenu)
    val reorderState = rememberUpdatedState(onReorder)

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        val cellW = maxWidth / COLUMNS
        val cellWpx = with(density) { cellW.toPx() }
        val cellHpx = with(density) { CELL_HEIGHT.toPx() }
        val rows = (local.size + 1 + COLUMNS - 1) / COLUMNS
        fun base(index: Int) = Offset((index % COLUMNS) * cellWpx, (index / COLUMNS) * cellHpx)

        Box(Modifier.fillMaxWidth().height(CELL_HEIGHT * rows)) {
            local.forEachIndexed { index, item ->
                key(item.id) {
                    val dragging = draggingId == item.id
                    val target = base(index)
                    val animated by animateOffsetAsState(target, label = "cell")
                    Box(
                        Modifier
                            .offset {
                                val o = if (dragging) target + dragOffset else animated
                                IntOffset(o.x.roundToInt(), o.y.roundToInt())
                            }
                            .size(cellW, CELL_HEIGHT)
                            .zIndex(if (dragging) 1f else 0f)
                            .pointerInput(item.id, cellWpx, cellHpx) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var up: PointerInputChange? = null
                                    val beforeLongPress = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                        up = waitForUpOrCancellation()
                                        true
                                    }
                                    if (beforeLongPress != null) {
                                        if (up != null) openState.value(item)
                                        return@awaitEachGesture
                                    }
                                    // —— 已触发长按 ——
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    draggingId = item.id
                                    dragOffset = Offset.Zero
                                    var moved = 0f
                                    drag(down.id) { change ->
                                        val delta = change.positionChange()
                                        change.consume()
                                        moved += delta.getDistance()
                                        dragOffset += delta
                                        val cur = local.indexOfFirst { it.id == item.id }
                                        if (cur < 0) return@drag
                                        val center = base(cur) + dragOffset + Offset(cellWpx / 2, cellHpx / 2)
                                        val col = (center.x / cellWpx).toInt().coerceIn(0, COLUMNS - 1)
                                        val row = (center.y / cellHpx).toInt().coerceAtLeast(0)
                                        val t = (row * COLUMNS + col).coerceIn(0, local.lastIndex)
                                        if (t != cur) {
                                            dragOffset -= base(t) - base(cur)
                                            local = local.toMutableList().apply { add(t, removeAt(cur)) }
                                        }
                                    }
                                    draggingId = null
                                    dragOffset = Offset.Zero
                                    if (moved < viewConfiguration.touchSlop) {
                                        menuState.value(item)
                                    } else {
                                        reorderState.value(local, item.id)
                                    }
                                }
                            },
                    ) {
                        BookmarkTile(item, lifted = dragging, favicons = favicons)
                    }
                }
            }
            // 末尾「添加」格
            val addPos = base(local.size)
            Box(
                Modifier
                    .offset { IntOffset(addPos.x.roundToInt(), addPos.y.roundToInt()) }
                    .size(cellW, CELL_HEIGHT)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown()
                            if (waitForUpOrCancellation() != null) onAdd()
                        }
                    },
            ) {
                AddTile()
            }
        }
    }
}

@Composable
private fun BookmarkTile(item: BookmarkEntity, lifted: Boolean, favicons: FaviconCache? = null) {
    val p = Xiu.palette
    val scale by animateFloatAsState(if (lifted) 1.08f else 1f, label = "lift")
    val displayTitle = remember(item.title, item.url) { BookmarkRepository.cleanBookmarkTitle(item.title, item.url) }
    var iconBmp by remember(item.url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.url, favicons) {
        if (favicons != null) {
            iconBmp = favicons.load(item.url)
        }
    }
    Column(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .size(52.dp)
                .xiuSurface(p, RoundedCornerShape(16.dp), elevation = if (lifted) 6.dp else 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = iconBmp
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = displayTitle,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Text(monogram(displayTitle), color = p.ink, fontSize = 20.sp, fontWeight = FontWeight.Medium)
            }
            if (item.pinned) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 6.dp, end = 6.dp)
                        .size(4.5.dp)
                        .background(p.ink, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(7.dp))
        Text(
            displayTitle,
            color = p.inkSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun AddTile() {
    val p = Xiu.palette
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .size(52.dp)
                .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(R.drawable.ic_add, size = 21.dp, tint = p.inkSecondary, contentDescription = stringResource(R.string.coreui_bookmark_add_title))
        }
        Spacer(Modifier.height(7.dp))
        Text(stringResource(R.string.coreui_action_add), color = p.inkSecondary, fontSize = 12.sp)
    }
}

/** 书签首字作为单色字标（兼容 CJK 与 emoji） */
private fun monogram(title: String): String {
    val t = title.trim()
    if (t.isEmpty()) return "·"
    return String(Character.toChars(t.codePointAt(0))).uppercase()
}
