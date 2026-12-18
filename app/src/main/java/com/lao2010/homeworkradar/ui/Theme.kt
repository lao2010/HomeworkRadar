package com.lao2010.homeworkradar.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import com.lao2010.homeworkradar.data.Prefs

/** 设置页可选的主题色板（-1 = 跟随系统默认 M3 配色） */
val ThemeColorChoices = listOf(
    0xFF0088FF to "蓝",
    0xFF2E7D32 to "绿",
    0xFF7C4DFF to "紫",
    0xFFE53935 to "红",
    0xFFFB8C00 to "橙",
    0xFF00ACC1 to "青",
    0xFFEC407A to "粉",
)

/** 全 App 主题：跟随系统深色/浅色；设置页选了主题色则覆盖 primary/secondary/tertiary。
 *  所有 Activity 统一走这里，页面配色只用 colorScheme。
 *  @param prefsTick 配置变更时自增，强制读取最新主题色 */
@Composable
fun AppTheme(prefsTick: Int = 0, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val custom = remember(prefsTick) {
        Prefs.themeColor(context).takeIf { it != -1 }?.let { Color(it) }
    }
    val dark = isSystemInDarkTheme()
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = if (custom != null) {
        // 容器色也一并换成主题色，否则作业卡片科目标签等 container 元素不跟随
        val on = if (custom.luminance() > 0.5f) Color.Black else Color.White
        base.copy(
            primary = custom, secondary = custom, tertiary = custom,
            primaryContainer = custom, secondaryContainer = custom, tertiaryContainer = custom,
            onPrimary = on, onSecondary = on, onTertiary = on,
            onPrimaryContainer = on, onSecondaryContainer = on, onTertiaryContainer = on,
        )
    } else base
    MaterialTheme(
        colorScheme = scheme,
        content = content
    )
}
