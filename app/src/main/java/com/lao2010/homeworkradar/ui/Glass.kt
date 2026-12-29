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

/** 懒加载列的 contentPadding 用 */
@androidx.compose.runtime.Composable
fun glassTailPadding(): PaddingValues =
    if (LocalGlassBar.current) PaddingValues(bottom = GLASS_TAIL) else PaddingValues(0.dp)

/**
 * 顶部渐隐雾带高度（液态玻璃模式）：雾带盖在状态栏下面，列表内容向上滑进雾里
 * 被渐进模糊+渐隐（官方 Progressive Blur 演示同款）。页面顶部要留出这段空隙，
 * 且页面标题行放进可滚动内容里随列表一起滑走，否则会被雾糊住。
 */
val TOP_FADE = 56.dp

/** 普通容器用：顶部垫雾带高度 */
@androidx.compose.runtime.Composable
fun Modifier.topFadePadding(): Modifier =
    if (LocalGlassBar.current) padding(top = TOP_FADE) else this
