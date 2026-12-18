package com.lao2010.homeworkradar.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** 液态玻璃底栏是否显示：页面据此在滚动内容末尾留出栏高的空隙 */
val LocalGlassBar = staticCompositionLocalOf { false }

/** 页面内容被录进的 backdrop（玻璃模式下玻璃栏/标签都从它采样模糊与折射） */
val LocalBarBackdrop = staticCompositionLocalOf<com.kyant.backdrop.Backdrop?> { null }

/** 玻璃栏高度（含上下边距）：滚动内容末尾要多留这么多，最后一项才滚得出栏外 */
private val GLASS_TAIL = 88.dp

/** 普通可滚动容器用：内容可以滚到玻璃栏下面（折射有东西可采样），但末尾不会被栏挡住 */
@androidx.compose.runtime.Composable
fun Modifier.glassTail(): Modifier =
    if (LocalGlassBar.current) padding(bottom = GLASS_TAIL) else this

/** LazyColumn 的 contentPadding 用 */
@androidx.compose.runtime.Composable
fun glassTailPadding(): PaddingValues =
    if (LocalGlassBar.current) PaddingValues(bottom = GLASS_TAIL) else PaddingValues(0.dp)
