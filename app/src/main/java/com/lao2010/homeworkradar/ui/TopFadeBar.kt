package com.lao2010.homeworkradar.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawPlainBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.runtimeShaderEffect

/**
 * 顶部渐隐雾带（液态玻璃模式）：移植官方 Progressive Blur 演示。
 * 贴着状态栏的最上沿是实磨砂+淡底色，往下越来越透，底边完全消失；
 * 列表内容向上滑进雾里被渐进糊掉，而不是被硬切。
 *
 * ⚠ 必须放在页面录制层（layerBackdrop）外面，与底栏同级——它读 backdrop 不能同时写。
 * 只用 drawPlainBackdrop：不带玻璃高光/阴影，纯雾。
 */
@Composable
fun TopFadeBar(backdrop: Backdrop, modifier: Modifier = Modifier) {
    val isLightTheme = !isSystemInDarkTheme()
    val tintColor = if (isLightTheme) Color.White else Color(0xFF808080)

    Box(
        modifier
            .fillMaxWidth()
            .height(TOP_FADE)
            .drawPlainBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = {
                    blur(4f.dp.toPx())
                    runtimeShaderEffect(
                        "AlphaMask",
                        """
    uniform shader content;

    uniform float2 size;
    layout(color) uniform half4 tint;
    uniform float tintIntensity;

    half4 main(float2 coord) {
        float blurAlpha = smoothstep(size.y, size.y * 0.5, coord.y);
        float tintAlpha = smoothstep(size.y, size.y * 0.5, coord.y);
        return mix(content.eval(coord) * blurAlpha, tint * tintAlpha, tintIntensity);
    }""",
                        "content"
                    ) {
                        setFloatUniform("size", size.width, size.height)
                        setColorUniform("tint", tintColor)
                        setFloatUniform("tintIntensity", 0.8f)
                    }
                }
            )
    )
}
