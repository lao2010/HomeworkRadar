package com.lao2010.homeworkradar.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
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
 * 顶部渐隐雾带（液态玻璃模式）：雾带盖在固定标题栏底下，列表内容向上滑进雾里
 * 被渐进模糊+渐隐（官方 Progressive Blur 演示同款）。
 * 固定标题栏（ui/TopHeader.kt）与科目标签画在雾带【上面】，清晰不滚动。
 */
val TOP_FADE = 56.dp

/** 雾带里渐隐段的高度：从标题栏底边往下这段由实磨砂渐变到全透明 */
val FADE_ZONE = 40.dp

/** 当前雾带总高（标题栏实际高度 + 渐隐段），MainActivity 按标题栏实测高度提供 */
val LocalTopFadeHeight = androidx.compose.runtime.staticCompositionLocalOf { TOP_FADE }

/** 页面顶部要垫的高度（玻璃模式 = 雾带总高；普通模式 0） */
@androidx.compose.runtime.Composable
fun topFadeHeight(): Dp = if (LocalGlassBar.current) LocalTopFadeHeight.current else 0.dp

/** 普通容器用：顶部垫雾带高度 */
@androidx.compose.runtime.Composable
fun Modifier.topFadePadding(): Modifier =
    if (LocalGlassBar.current) padding(top = topFadeHeight()) else this
