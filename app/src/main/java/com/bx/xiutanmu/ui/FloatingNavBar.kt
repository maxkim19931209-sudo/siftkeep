package com.bx.xiutanmu.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu

/** 三栏主导航（中英双语资源支持）：浏览 | 库 | 我的 */
enum class XiuTab(@StringRes val labelRes: Int, @DrawableRes val icon: Int) {
    Browse(R.string.nav_browse, R.drawable.ic_nav_browse),
    Library(R.string.nav_library, R.drawable.ic_nav_library),
    Mine(R.string.nav_mine, R.drawable.ic_nav_mine),
}

/** 悬浮磨砂药丸导航为内容区预留的底部高度（不含系统导航栏） */
val NavBarReserve = 86.dp

/**
 * 底部悬浮磨砂胶囊三栏导航（减薄 58dp + 半透明磨砂层次 + 轻阴影 + 1dp 内描边）。
 */
@Composable
fun FloatingNavBar(
    selected: XiuTab,
    onSelect: (XiuTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val view = LocalView.current
    val shape = RoundedCornerShape(29.dp)
    val glassBg = if (p.isDark) p.surface.copy(alpha = 0.88f) else p.surface.copy(alpha = 0.92f)

    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp)
            .fillMaxWidth()
            .height(58.dp)
            .shadow(
                elevation = if (p.isDark) 8.dp else 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x22000000),
                spotColor = Color(0x1C000000),
            )
            .clip(shape)
            .background(glassBg)
            .border(1.dp, p.hairline, shape),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XiuTab.entries.forEach { tab ->
            val active = tab == selected
            val color = if (active) p.ink else p.inkSecondary
            val label = stringResource(tab.labelRes)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (!active) SiftkeepHaptics.tick(view)
                        onSelect(tab)
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                XiuIcon(tab.icon, size = 20.dp, tint = color, contentDescription = label)
                Spacer(Modifier.height(2.dp))
                Text(
                    text = label,
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Box(
                    Modifier
                        .size(3.5.dp)
                        .background(if (active) p.ink else Color.Transparent, CircleShape),
                )
            }
        }
    }
}
