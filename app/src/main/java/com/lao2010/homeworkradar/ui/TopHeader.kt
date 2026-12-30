package com.lao2010.homeworkradar.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 固定标题栏里的控件状态（标题栏画在页面外面，状态由页面共享） */
class TopHeaderState {
    var onlyPending by mutableStateOf(false)   // 作业页「只看未完成」
    var showManual by mutableStateOf(false)     // 作业页「手动整理」弹窗
    var resetTick by mutableIntStateOf(0)       // 理包页「重置」：自增一次清零一次
    var subjects by mutableStateOf(emptyList<String>())  // 作业页科目筛选（页面算好后写进来）
    var subjectFilter by mutableStateOf<String?>(null)
    var heightPx by mutableIntStateOf(0)       // 标题栏实测高度（含状态栏留白），雾带跟着定高
}

/**
 * 固定标题栏（液态玻璃模式）：压在顶部雾带【上面】，始终清晰不随列表滚动。
 * 必须画在录制层（layerBackdrop）外、TopFadeBar 之后——放页面里会被雾糊住。
 * 自然高度、顶对齐：标题行 + （作业页）可横向滑动的科目筛选标签行。
 * 高度经 onSizeChanged 回传给 MainActivity，雾带高度 = 它 + FADE_ZONE。
 */
@Composable
fun TopHeader(tab: Int, state: TopHeaderState, onHelp: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .onSizeChanged { state.heightPx = it.height }
            .padding(start = 16.dp, top = 8.dp, end = 16.dp)
    ) {
        when (tab) {
            0 -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("作业清单", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                FilterChip(
                    selected = state.onlyPending,
                    onClick = { state.onlyPending = !state.onlyPending },
                    label = { Text("只看未完成") },
                )
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = { state.showManual = true }) { Text("手动整理") }
            }
            1 -> Text("消息记录", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            2 -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("理包", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = { state.resetTick++ }) { Text("重置") }
            }
            else -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                // 帮助入口：右上角 ? 图标
                IconButton(onClick = onHelp) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("?", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        // 作业页：科目筛选标签行，也在雾带上面，清晰可横向滑动
        if (tab == 0 && state.subjects.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(top = 4.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SubjectChip("全部", state.subjectFilter == null, true) { state.subjectFilter = null }
                state.subjects.forEach { s ->
                    SubjectChip(s, state.subjectFilter == s, true) {
                        state.subjectFilter = if (state.subjectFilter == s) null else s
                    }
                }
            }
        }
    }
}
