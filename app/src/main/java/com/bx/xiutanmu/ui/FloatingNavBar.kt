package com.bx.xiutanmu.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.theme.Xiu

/** 三栏主导航（中英双语资源支持）：浏览 | 库 | 澄镜 */
enum class XiuTab(
    @StringRes val labelRes: Int,
    @DrawableRes val icon: Int,
) {
    Browse(R.string.nav_browse, R.drawable.nav_browse),
    Library(R.string.nav_library, R.drawable.nav_library),
    Mine(R.string.nav_mine, R.drawable.nav_siftkeep),
}

/** 悬浮胶囊导航为内容区预留的底部高度（不含系统导航栏） */
val NavBarReserve = 92.dp

/**
 * 底部悬浮胶囊三栏导航（Design System v2.1）：
 * 高度 60dp + 高不透明度实底（素白 0.94f / 曜黑 0.92f）+ 0.5dp 描边 + 柔和轻色选中胶囊。
 */
@Composable
fun FloatingNavBar(
    selected: XiuTab,
    onSelect: (XiuTab) -> Unit,
    modifier: Modifier = Modifier,
    compactDock: Boolean = false,
) {
    val p = Xiu.palette
    val view = LocalView.current
    val shape = RoundedCornerShape(30.dp)
    val navBg = if (p.isDark) Color(0xFA16181D) else Color(0xFCFFFFFF)
    val activeChipBg = if (p.isDark) Color(0xFF252830) else Color(0xFFEFF1F4)

    Row(
        modifier = modifier
            .then(
                if (compactDock) Modifier
                else Modifier.navigationBarsPadding().padding(horizontal = 24.dp, vertical = 10.dp),
            )
            .fillMaxWidth()
            .height(58.dp)
            .shadow(
                elevation = if (p.isDark) 6.dp else 8.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x1214161A),
                spotColor = Color(0x1014161A),
            )
            .clip(shape)
            .background(navBg)
            .border(0.5.dp, p.glassBorder, shape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XiuTab.entries.forEach { tab ->
            val active = tab == selected
            val color = if (active) p.ink else p.inkSecondary.copy(alpha = 0.65f)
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
                    .clip(RoundedCornerShape(24.dp))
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
                val iconBoxShape = RoundedCornerShape(8.dp)
                androidx.compose.foundation.layout.Box(
                    modifier = if (p.isDark) {
                        Modifier
                            .size(27.dp)
                            .clip(iconBoxShape)
                            .background(Color(0xFF232A36).copy(alpha = if (active) 0.92f else 0.72f))
                            .border(0.6.dp, Color.White.copy(alpha = if (active) 0.14f else 0.06f), iconBoxShape)
                    } else {
                        Modifier.size(26.dp)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(tab.icon),
                        contentDescription = label,
                        modifier = Modifier.size(if (p.isDark) 23.dp else 26.dp),
                        contentScale = ContentScale.Fit,
                        alpha = if (p.isDark) {
                            if (active) 0.90f else 0.68f
                        } else {
                            if (active) 1f else 0.72f
                        },
                    )
                }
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
