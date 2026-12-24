package com.lao2010.homeworkradar.ui

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.Display
import android.view.ViewTreeObserver
import android.view.Window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 静止帧率归零：页面显示的内容没有任何变化时，窗口不产生任何新帧
 * （Compose 本来就是失效驱动的，静止时绘制层 0fps），同时把窗口申请的
 * 显示模式切到设备支持的最低刷新率档，让面板刷新率也降下来；
 * 内容一旦有变化（出现新帧）立即切回最高档（≤144Hz 中取最高）。
 *
 * 「内容变化」信号用 decorView 的 OnPreDrawListener：它只在窗口真的要
 * 绘制一帧时才回调，静止时不触发，本身零开销、也不会调度任何帧。
 * 轮询协程只做静止判定与降档（150ms 纯计时休眠，同样不产生帧）；
 * 升档在 OnPreDrawListener 里即时处理，切档自身触发的布局帧用宽限窗吞掉，
 * 避免静止↔活动来回抖动。
 */
class FrameRateController private constructor(
    private val window: Window,
    private val lowMode: Display.Mode,
    private val highMode: Display.Mode
) {

    companion object {
        /** 静止判定：距上一帧这么久没有新帧就降档 */
        private const val IDLE_MS = 800L
        /** 静止轮询间隔 */
        private const val POLL_MS = 150L
        /** 切档宽限窗：切档自身可能触发一次布局帧，这段时间内的新帧不算内容变化 */
        private const val SWITCH_GRACE_MS = 120L
        /** 主动刷新率上限：只在 ≤144Hz 的档位里选最高 */
        private const val MAX_ACTIVE_HZ = 144.5f

        /** 设备只有单一显示模式时返回 null（无从降档，等于功能不生效） */
        fun install(activity: Activity): FrameRateController? {
            val display = if (Build.VERSION.SDK_INT >= 30) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.window.windowManager.defaultDisplay
            }
            val modes = display?.supportedModes ?: return null
            if (modes.size < 2) return null
            val high = modes.filter { it.refreshRate <= MAX_ACTIVE_HZ }
                .maxByOrNull { it.refreshRate }
                ?: modes.maxByOrNull { it.refreshRate }
            val low = modes.minByOrNull { it.refreshRate }
                ?: return null
            if (high == null || abs(high.refreshRate - low.refreshRate) < 1f) return null
            return FrameRateController(activity.window, low, high).also { it.start() }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var lastFrameUptimeMs = -1L
    private var modeSwitchUptimeMs = 0L
    private var isLow = false

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        // 只有窗口真的要绘制一帧（= 显示内容发生了变化）才会走到这里
        lastFrameUptimeMs = SystemClock.uptimeMillis()
        if (isLow && lastFrameUptimeMs - modeSwitchUptimeMs > SWITCH_GRACE_MS) {
            isLow = false
            applyMode(highMode)
        }
        true
    }

    private fun applyMode(mode: Display.Mode) {
        val attrs = window.attributes
        if (attrs.preferredDisplayModeId == mode.modeId) return
        attrs.preferredDisplayModeId = mode.modeId
        window.attributes = attrs
    }

    private fun start() {
        window.decorView.viewTreeObserver.addOnPreDrawListener(preDrawListener)
        scope.launch {
            while (isActive) {
                delay(POLL_MS)
                if (isLow) continue  // 已在最低档，等待内容变化由 OnPreDrawListener 升档
                // 首帧还没出现前不动，避免与窗口启动竞态
                if (lastFrameUptimeMs < 0) continue
                if (SystemClock.uptimeMillis() - lastFrameUptimeMs >= IDLE_MS) {
                    isLow = true
                    modeSwitchUptimeMs = SystemClock.uptimeMillis()
                    applyMode(lowMode)
                }
            }
        }
    }

    fun dispose() {
        scope.cancel()
        window.decorView.viewTreeObserver.takeIf { it.isAlive }
            ?.removeOnPreDrawListener(preDrawListener)
    }
}
