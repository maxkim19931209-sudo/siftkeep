package com.bx.xiutanmu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.bx.xiutanmu.ui.theme.Xiu

/** 极简三栏主框架（骨架版，各 Tab 内容待实现） */
@Composable
fun XiuApp() {
    val p = Xiu.palette
    var tab by rememberSaveable { mutableStateOf(XiuTab.Browse) }
    Box(Modifier.fillMaxSize().background(p.background)) {
        Text(tab.label, color = p.inkSecondary, modifier = Modifier.align(Alignment.Center))
        FloatingNavBar(
            selected = tab,
            onSelect = { tab = it },
            sniffBadge = false,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
