package com.bx.xiutanmu.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.launch

/**
 * 右上角盾牌：广告拦截开关与当前页拦截计数（M1 版本）。
 */
@Composable
fun ShieldButton(adBlocker: AdBlocker) {
    val p = Xiu.palette
    val enabled by adBlocker.enabled.collectAsStateWithLifecycle()
    val blocked by adBlocker.blockedOnPage.collectAsStateWithLifecycle()
    val rules by adBlocker.ruleCount.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Box {
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable { open = true },
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(
                R.drawable.ic_shield,
                size = 22.dp,
                tint = if (enabled) p.ink else p.inkSecondary.copy(alpha = 0.5f),
                contentDescription = "广告拦截",
            )
            if (enabled && blocked > 0) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 9.dp, end = 9.dp)
                        .size(5.dp)
                        .background(p.ink, CircleShape),
                )
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(18.dp),
            containerColor = p.surface,
        ) {
            Column(Modifier.width(232.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("广告拦截", color = p.ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { v -> scope.launch { adBlocker.setEnabled(v) } })
                }
                Text("本页已拦截 $blocked 个请求", color = p.inkSecondary, fontSize = 12.sp)
                Text("内置离线规则 $rules 条", color = p.inkSecondary, fontSize = 12.sp)
            }
        }
    }
}
