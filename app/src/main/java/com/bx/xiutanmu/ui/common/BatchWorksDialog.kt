package com.bx.xiutanmu.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.resolver.AuthorWorkItem
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/** 极简内存图片缓存（零第三方图片库依赖） */
private object CoverBitmapCache {
    private val cache = object : LruCache<String, Bitmap>(48) {}
    fun get(url: String): Bitmap? = cache.get(url)
    fun put(url: String, bmp: Bitmap) {
        cache.put(url, bmp)
    }
}

/**
 * 异步加载远程封面缩略图（带 Referer，加载失败自动展示占位内容）。
 */
@Composable
fun RemoteCoverImage(
    url: String?,
    referer: String?,
    http: OkHttpClient,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 10.dp,
    placeholder: @Composable () -> Unit,
) {
    val p = Xiu.palette
    var bitmap by remember(url) { mutableStateOf(url?.let { CoverBitmapCache.get(it) }) }

    LaunchedEffect(url) {
        if (url.isNullOrBlank() || !url.startsWith("http") || bitmap != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val rb = Request.Builder().url(url)
                if (!referer.isNullOrBlank()) rb.header("Referer", referer)
                rb.header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36",
                )
                http.newCall(rb.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val bytes = resp.body?.bytes() ?: return@use null
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    val maxDim = maxOf(opts.outWidth, opts.outHeight)
                    val sample = if (maxDim > 320) (maxDim / 160).coerceAtLeast(1) else 1
                    BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample },
                    )
                }
            }.getOrNull()
        }
        if (loaded != null) {
            CoverBitmapCache.put(url, loaded)
            bitmap = loaded
        }
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(cornerRadius))
            .background(p.background),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            placeholder()
        }
    }
}

/**
 * 抖音与 B站共用「可勾选批量下载弹窗」：
 * 左封面缩略图 + 右标题 + 时长/编号 + 真实 Checkbox + 底部固定「全选 / 下载已选 (N) / 关闭」。
 */
@Composable
fun BatchWorksDialog(
    title: String,
    items: List<AuthorWorkItem>,
    http: OkHttpClient,
    referer: String?,
    onDismiss: () -> Unit,
    onOpenItem: ((AuthorWorkItem) -> Unit)? = null,
    onDownloadSelected: (List<AuthorWorkItem>) -> Unit,
    onLoadMore: (() -> Unit)? = null,
    loadingMore: Boolean = false,
) {
    val p = Xiu.palette
    val view = LocalView.current
    var selectedIds by remember(items) { mutableStateOf(emptySet<String>()) }
    val allSelected = items.isNotEmpty() && selectedIds.size == items.size

    XiuBottomSheet(onDismiss = onDismiss, title = title) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { it.id + "_" + it.url }) { item ->
                val checked = item.id in selectedIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(XiuRadius.Control))
                        .background(if (checked) p.surfaceMuted else p.background)
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            selectedIds = if (checked) selectedIds - item.id else selectedIds + item.id
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { on ->
                            selectedIds = if (on) selectedIds + item.id else selectedIds - item.id
                        },
                        colors = CheckboxDefaults.colors(
                            checkedColor = p.ink,
                            uncheckedColor = p.inkSecondary,
                            checkmarkColor = p.onInk,
                        ),
                        modifier = Modifier.size(32.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    RemoteCoverImage(
                        url = item.coverUrl,
                        referer = referer ?: item.url,
                        http = http,
                        modifier = Modifier.size(width = 56.dp, height = 38.dp),
                        cornerRadius = 8.dp,
                    ) {
                        Text(
                            stringResource(R.string.fin_video_short),
                            color = p.inkSecondary,
                            fontSize = 10.sp,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.title,
                            color = p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 17.sp,
                        )
                        val meta = listOfNotNull(
                            formatDuration(item.durationSec?.toDouble()),
                            item.id.takeIf { it.startsWith("BV", true) || it.length in 6..20 },
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(
                                meta,
                                color = p.inkSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (onOpenItem != null) {
                        Text(
                            stringResource(R.string.fin_open),
                            color = p.inkSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clickable { onOpenItem(item) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (onLoadMore != null) {
                item(key = "load_more") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        PillButton(
                            text = stringResource(if (loadingMore) R.string.fin_loading else R.string.fin_load_more),
                            enabled = !loadingMore,
                            onClick = onLoadMore,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(
                text = stringResource(if (allSelected) R.string.action_deselect_all else R.string.action_select_all),
                textOnly = true,
            ) {
                SiftkeepHaptics.tick(view)
                selectedIds = if (allSelected) emptySet() else items.map { it.id }.toSet()
            }
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.action_close), textOnly = true) { onDismiss() }
            PillButton(
                text = stringResource(R.string.action_download_selected, selectedIds.size),
                filled = true,
                enabled = selectedIds.isNotEmpty(),
                onClick = {
                    SiftkeepHaptics.confirm(view)
                    val chosen = items.filter { it.id in selectedIds }
                    onDownloadSelected(chosen)
                },
            )
        }
    }
}
