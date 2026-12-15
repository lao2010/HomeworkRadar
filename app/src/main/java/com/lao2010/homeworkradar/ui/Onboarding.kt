package com.lao2010.homeworkradar.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lao2010.homeworkradar.KeepAlive
import com.lao2010.homeworkradar.data.Prefs

private data class Step(
    val title: String,
    val ok: Boolean,
    val body: String,
    val actionLabel: String,
    val action: () -> Unit,
    /** 需要用户去别处手动完成、App 无法自动检测的步骤：给「我已完成」按钮 */
    val manual: Boolean = false,
)

/**
 * 首次运行设置向导：把 App 跑起来所需的全部权限按依赖顺序过一遍。
 * 每项都能自动检测完成状态（除厂商白名单），从系统设置返回时实时刷新。
 */
@Composable
fun OnboardingScreen(activity: Activity, onDone: () -> Unit) {
    val context: Context = activity
    var tick by remember { mutableIntStateOf(0) }
    // 从系统设置页返回时重新检测各项状态
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // lint 用不到的读取，只为建立 tick 依赖
    remember(tick) {}

    fun postGranted(): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    val listenerOn = isListenerEnabled(context)
    val postOk = postGranted()
    val batteryOk = KeepAlive.isIgnoringBattery(context)
    val hasKey = Prefs.apiKey(context).isNotBlank()

    val steps = listOf(
        Step(
            "通知使用权", listenerOn,
            "作业雷达靠读取聊天应用（默认 QQ/TIM，名单可在设置页调整）的通知来发现作业。没有这个权限，什么都收不到。" +
                "请在系统列表里找到「作业雷达」并打开开关。",
            "去授权通知使用权",
            { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
        ),
        Step(
            "通知权限", postOk,
            "Android 13 及以上需要允许通知，才能在通知栏显示常驻状态（时间+作业完成度）。" +
                "不给的话 App 仍能工作，但常驻通知不会显示。",
            "允许通知",
            { activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) },
        ),
        Step(
            "电池优化豁免", batteryOk,
            "让系统不要为了省电冻结本 App。熄屏或退到后台后，冻结会导致群消息处理停止。",
            "申请忽略电池优化",
            { KeepAlive.requestIgnoreBattery(context) },
        ),
        Step(
            "厂商后台白名单", false,
            "国产手机（小米/华为/OPPO/vivo 等）即使做了上一步，仍会把后台 App 冻结。" +
                "请在本机管家类应用里给「作业雷达」开启：\n" +
                "· vivo：i管家 → 应用管理 → 作业雷达 → 电池管理 → 允许后台高耗电；并打开「信任该应用」/保持后台运行\n" +
                "· 小米：应用信息 → 省电策略 → 无限制；自启动允许\n" +
                "· 华为/OPPO：应用启动管理 → 允许后台活动/自启动\n" +
                "不同机型路径略有差别，找不到就点下面的按钮直接尝试跳转。" +
                "App 无法自动检测这一项，设置好后请点「我已完成」。",
            "去厂商后台设置",
            { KeepAlive.openAutoStartSettings(context) },
            manual = true,
        ),
        Step(
            "模型配置", hasKey,
            "填一个 API Key 才能让 AI 从群消息里抽取作业清单。" +
                "模型提供商请务必选择你信任的。本 App 默认接入智谱（open.bigmodel.cn），" +
                "仅因开发者本人信任而选用；群消息会原样发送到所配置的模型接口，可能涉及你的隐私信息。" +
                "若你不信任智谱，请勿使用本软件。接口地址可自行更换为任何 OpenAI 兼容服务。" +
                "本步可先跳过，之后在「设置」页填写并测试连接。",
            "我稍后再配",
            { },
            manual = true,
        ),
    )
    var manualDone by remember { mutableStateOf(setOf<Int>()) }
    fun isDone(i: Int, s: Step) = s.ok || (s.manual && i in manualDone)

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("首次运行设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text(
            "按顺序完成下面几步，作业雷达才能稳定工作。",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        steps.forEachIndexed { i, s ->
            val done = isDone(i, s)
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (done)
                        MaterialTheme.colorScheme.surfaceVariant
                    else MaterialTheme.colorScheme.surface
                )
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (done) "✓ " else "○ ",
                            color = if (done) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 16.sp,
                        )
                        Text(
                            "${i + 1}. ${s.title}", fontSize = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (done) Color.Unspecified
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        s.body, fontSize = 13.sp, lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (!done) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = s.action) { Text(s.actionLabel) }
                            if (s.manual) {
                                OutlinedButton(onClick = { manualDone = manualDone + i }) {
                                    Text("我已完成")
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 未全部完成也允许进入：之后可在设置页补齐
            Button(onClick = {
                    Prefs.setOnboardingDone(context, true)
                    onDone()
                }
            ) { Text("完成，进入作业雷达") }
        }
        Text(
            "之后可在「设置」页重新运行本向导或修改各项权限。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
