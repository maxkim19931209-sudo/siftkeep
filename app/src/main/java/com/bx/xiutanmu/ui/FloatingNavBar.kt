package com.bx.xiutanmu.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface

/** 三栏主导航（0.4.0 过程/资产解耦）：浏览 | 库 | 我的 */
enum class XiuTab(val label: String, @DrawableRes val icon: Int) {
    Browse("浏览", R.drawable.ic_nav_browse),
    Library("库", R.drawable.ic_nav_library),
    Mine("我的", R.drawable.ic_nav_mine),
}

/** 悬浮胶囊导航为内容区预留的底部高度（不含系统导航栏） */
val NavBarReserve = 96.dp

/**
 * 底部悬浮胶囊三栏导航：浏览 | 库 | 我的。
 */
@Composable
fun FloatingNavBar(
    selected: XiuTab,
    onSelect: (XiuTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 14.dp)
            .fillMaxWidth()
            .height(66.dp)
            .xiuSurface(p, RoundedCornerShape(33.dp), elevation = 12.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XiuTab.entries.forEach { tab ->
            val active = tab == selected
            val color = if (active) p.ink else p.inkSecondary
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(tab) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                XiuIcon(tab.icon, size = 22.dp, tint = color, contentDescription = tab.label)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = tab.label,
                    color = color,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                )
                Spacer(Modifier.height(3.dp))
                Box(
                    Modifier
                        .size(4.dp)
                        .background(if (active) p.ink else Color.Transparent, CircleShape),
                )
            }
        }
    }
}
