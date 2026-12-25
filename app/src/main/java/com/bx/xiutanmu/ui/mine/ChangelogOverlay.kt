package com.bx.xiutanmu.ui.mine

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface

internal enum class ChangeKind { NEW, IMPROVE, FIX }

internal data class ChangeItem(val kind: ChangeKind, @StringRes val textRes: Int)

internal data class ReleaseNotes(
    val version: String,
    val date: String,
    val items: List<ChangeItem>,
)

internal val SIFTKEEP_CHANGELOG: List<ReleaseNotes> = listOf(
    ReleaseNotes(
        version = "v1.0.0",
        date = "2026-12-25",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_100_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_100_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_100_3),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_100_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.9.0",
        date = "2026-12-25",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_090_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_090_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_090_3),
        ),
    ),
    ReleaseNotes(
        version = "v0.8.1",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_081_1),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_081_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_081_3),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_081_4),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_081_5),
        ),
    ),
    ReleaseNotes(
        version = "v0.8.0",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_080_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_080_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_080_3),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_080_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.7.0",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_070_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_070_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_070_3),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_070_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.8",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_068_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_068_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_068_3),
            ChangeItem(ChangeKind.FIX, R.string.mvp_cl_068_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.7",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_067_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_067_2),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_067_3),
            ChangeItem(ChangeKind.FIX, R.string.mvp_cl_067_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.6",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_066_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_066_2),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_066_3),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_066_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.5",
        date = "2026-12-24",
        items = listOf(
            ChangeItem(ChangeKind.FIX, R.string.mvp_cl_065_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_065_2),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_065_3),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_065_4),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.4",
        date = "2026-12-23",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_064_1),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_064_2),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_064_3),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.3",
        date = "2026-12-23",
        items = listOf(
            ChangeItem(ChangeKind.FIX, R.string.mvp_cl_063_1),
            ChangeItem(ChangeKind.FIX, R.string.mvp_cl_063_2),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_063_3),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.2",
        date = "2026-12-22",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_062_1),
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_062_2),
        ),
    ),
    ReleaseNotes(
        version = "v0.6.0",
        date = "2026-12-21",
        items = listOf(
            ChangeItem(ChangeKind.NEW, R.string.mvp_cl_060_1),
            ChangeItem(ChangeKind.IMPROVE, R.string.mvp_cl_060_2),
        ),
    ),
)

/**
 * 「更新日志」全屏二级页（Design System v2.0 拟物毛玻璃）。
 */
@Composable
fun ChangelogOverlay(onClose: () -> Unit) {
    val p = Xiu.palette
    BackHandler { onClose() }

    Box(Modifier.fillMaxSize()) {
        MistBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, stringResource(R.string.action_close), onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.mine_changelog),
                    color = p.ink,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(SIFTKEEP_CHANGELOG, key = { it.version }) { release ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 4.dp)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = release.version,
                                color = p.ink,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                            Spacer(Modifier.width(10.dp))
                            Box(
                                Modifier
                                    .clip(CircleShape)
                                    .border(1.dp, p.hairline, CircleShape)
                                    .padding(horizontal = 9.dp, vertical = 3.dp),
                            ) {
                                Text(
                                    text = release.date,
                                    color = p.inkSecondary,
                                    fontSize = 11.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                )
                            }
                        }
                        release.items.forEach { item ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                            ) {
                                ChangeBadge(item.kind)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResource(item.textRes),
                                    color = p.ink,
                                    fontSize = 13.sp,
                                    lineHeight = 19.sp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeBadge(kind: ChangeKind) {
    val p = Xiu.palette
    val (labelRes, bg, fg) = when (kind) {
        ChangeKind.NEW -> Triple(R.string.changelog_badge_new, p.ink, p.onInk)
        ChangeKind.IMPROVE -> Triple(
            R.string.changelog_badge_improve,
            if (p.isDark) Color(0xFF282C34) else Color(0xFFE6E4DE),
            p.ink,
        )
        ChangeKind.FIX -> Triple(
            R.string.changelog_badge_fix,
            if (p.isDark) Color(0xFF3A2527) else Color(0xFFECE2E0),
            if (p.isDark) Color(0xFFE8C8C8) else Color(0xFF6B3A3A),
        )
    }
    Box(
        Modifier
            .padding(top = 2.dp)
            .clip(RoundedCornerShape(XiuRadius.Badge))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = stringResource(labelRes),
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}
