package com.bx.xiutanmu.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
val NavBarReserve = 82.dp

/**
 * 底部悬浮拟物毛玻璃胶囊三栏导航（Design System v2.0）：
 * 减薄 56dp + 毛玻璃通透层次 + 选中态柔和圆角高亮底衬（去掉贴字下方小黑点）。
 */
@Composable
fun FloatingNavBar(
    selected: XiuTab,
    onSelect: (XiuTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val view = LocalView.current
    val shape = RoundedCornerShape(28.dp)
    val activeChipBg = if (p.isDark) Color(0x22FFFFFF) else Color(0x14111214)

    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 10.dp)
            .fillMaxWidth()
            .height(56.dp)
            .shadow(
                elevation = if (p.isDark) 8.dp else 12.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x1E111214),
                spotColor = Color(0x18111214),
            )
            .clip(shape)
            .background(p.glassSurface)
            .border(1.dp, p.glassBorder, shape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XiuTab.entries.forEach { tab ->
            val active = tab == selected
            val color = if (active) p.ink else p.inkSecondary
            val label = stringResource(tab.labelRes)
            val interactionSource = remember { MutableInteractionSource() }
            val pressed by interactionSource.collectIsPressedAsState()
            val scale by animateFloatAsState(
                targetValue = if (pressed) 0.96f else 1f,
                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                label = "navScale",
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (active) activeChipBg else Color.Transparent)
                    .clickable(
                        interactionSource = interactionSource,
                        indication = null,
                    ) {
                        if (!active) SiftkeepHaptics.tick(view)
                        onSelect(tab)
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                XiuIcon(tab.icon, size = 22.dp, tint = color, contentDescription = label)
                Spacer(Modifier.height(1.dp))
                Text(
                    text = label,
                    color = color,
                    fontSize = 10.5.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
