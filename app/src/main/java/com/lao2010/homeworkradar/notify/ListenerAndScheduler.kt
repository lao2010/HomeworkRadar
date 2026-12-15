package com.lao2010.homeworkradar.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.lao2010.homeworkradar.MainActivity
import com.lao2010.homeworkradar.R
import com.lao2010.homeworkradar.data.AppContainer
import com.lao2010.homeworkradar.data.Prefs
import com.lao2010.homeworkradar.data.RawMessage
import com.lao2010.homeworkradar.work.HomeworkRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * 3 秒轮询循环。触发逻辑用「待整理变量」控制（每群一份，即 Prefs.extractedUpTo）：
 * - 检测：该群最新消息自增 id > 已整理标记（已整理内容与未整理内容不同）→ 变量置高。
 *   用消息 id 而非时间戳当游标：同一秒多条消息、系统时钟漂移都不会漏
 * - 变量高 → 触发整理；开始整理时以本次消息快照的最大 id 作为新的已整理标记（变量置低）
 * - 整理期间新到的消息不包含在快照里，整理完成后它们的时间仍高于标记 → 变量再次置高，下轮继续
 * - 变量低（无新内容）→ 不整理。无时间节流，靠变量本身防止重复触发；
 *   同一群正在整理时（organizing 防重入）本轮跳过。
 * 循环挂在通知监听服务和主 Activity 进程上，进程死掉后任一入口唤醒即恢复。
 */
/** 屏幕亮灭状态：熄屏时后台全部降频（功耗优化），亮屏恢复即时节奏 */
object ScreenState {

    @Volatile var isOn: Boolean = true
        private set

    private var registered = false

    fun start(context: Context) {
        if (registered) return
        registered = true
        val appContext = context.applicationContext
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
        }
        appContext.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                isOn = i.action == Intent.ACTION_SCREEN_ON
            }
        }, f)
    }
}

object RefreshLoop {

    /** 亮屏间隔来自设置（默认 3 秒）；熄屏 ×5（消息到达仍走通知回调落库，轮询只做触发兜底） */

    /** 常驻前台通知的通道 / id（监听服务保活）。v2：MIN 档在状态栏不可见，升 LOW 并换 id */
    const val KEEP_CHANNEL = "keepalive_v2"
    const val KEEP_ID = 1001

    @Volatile private var started = false

    /** 正在整理的群（防止对同群并发触发两次整理） */
    private val organizing: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(context: Context) {
        if (started) return
        started = true
        val appContext = context.applicationContext
        ScreenState.start(appContext)
        scope.launch {
            while (isActive) {
                try {
                    tick(appContext)
                } catch (e: Exception) {
                    android.util.Log.w("RefreshLoop", "tick error", e)
                }
                delay(
                    Prefs.pollSeconds(appContext) * 1_000L *
                        if (ScreenState.isOn) 1L else 5L
                )
            }
        }
    }

    private suspend fun tick(context: Context) {
        val dao = AppContainer.database(context).dao()
        val start = HomeworkRefresher.startOfDayMillis()
        for (groupKey in dao.todayGroups(start)) {
            val cursor = dao.latestId(groupKey, start) ?: continue
            if (cursor > Prefs.extractedUpTo(context, groupKey) && organizing.add(groupKey)) {
                try {
                    HomeworkRefresher.refreshGroup(context, groupKey, isManual = false)
                } finally {
                    organizing.remove(groupKey)
                }
            }
        }
    }
}

/**
 * 通知监听 → 去重 → 原始消息落库。
 * 铁律：这里不发网络请求；抽取由 RefreshLoop / 手动按钮负责。
 */
class HomeworkNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** 监听名单在设置页可调（Prefs.listenPackages），不再写死只认 QQ */

    override fun onCreate() {
        super.onCreate()
        startKeepAliveForeground()
        startStatusTicker()
        RefreshLoop.start(this)
    }

    /** 被系统杀掉后自动拉起（系统对 START_STICKY 服务重启） */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    /**
     * 前台服务常驻：监听服务升为前台进程，系统杀它下手最轻。
     * 通知用 IMPORTANCE_LOW（抽屉可见、无声无横幅）；targetSdk 34 必须声明 specialUse 类型。
     * 内容实时刷新：HH:mm:ss · 作业完成百分比（无作业显示 100%）。
     */
    private fun startKeepAliveForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        // IMPORTANCE_MIN 在状态栏不渲染（很多 ROM 直接隐藏）；LOW 档：抽屉可见、无声无横幅。
        // 渠道重要性创建后不可改，所以用新 id 覆盖旧版 MIN 渠道。
        nm.deleteNotificationChannel("keepalive")
        nm.createNotificationChannel(
            NotificationChannel(RefreshLoop.KEEP_CHANNEL, "后台保活", NotificationManager.IMPORTANCE_LOW).apply {
                description = "常驻通知：保活 + 实时显示时间与作业完成度"
                setShowBadge(false)
            }
        )
        updateKeepNotification("正在监听群消息，点按打开")
    }

    @Volatile private var lastKeepText: String? = null

    /** 用指定文案重建并刷新常驻通知；文案没变就不发（每次 notify 都会唤醒 SystemUI） */
    private fun updateKeepNotification(text: String) {
        if (text == lastKeepText) return
        lastKeepText = text
        val n = Notification.Builder(this, RefreshLoop.KEEP_CHANNEL)
            .setContentTitle("作业雷达运行中")
            .setContentText(text)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOnlyAlertOnce(true) // 每秒刷新不响不震，只换文字
            .setContentIntent(PendingIntent.getActivity(
                this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .setOngoing(true)
            .build()
        startForeground(RefreshLoop.KEEP_ID, n)
    }

    /**
     * 刷新常驻通知：亮屏每秒刷（时钟秒跳+完成度）；熄屏降为每 60 秒。
     * 通知每秒更新会持续唤醒本进程和 SystemUI，是后台耗电的大头——
     * 熄屏期间没人看表，只保留保活心跳和完成度即可。
     */
    private fun startStatusTicker() {
        val timeFmt = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
        scope.launch {
            while (isActive) {
                try {
                    val dao = AppContainer.database(applicationContext).dao()
                    val total = dao.homeworkCount()
                    val done = dao.homeworkDoneCount()
                    val pct = if (total == 0) 100 else done * 100 / total
                    if (ScreenState.isOn) {
                        val now = java.time.LocalTime.now().format(timeFmt)
                        updateKeepNotification("$now · 作业完成 $pct%")
                    } else {
                        updateKeepNotification("作业完成 $pct% · 熄屏省电中")
                    }
                } catch (e: Exception) {
                    android.util.Log.w("KeepAlive", "ticker error", e)
                }
                delay(
                    Prefs.tickerSeconds(applicationContext) * 1_000L *
                        if (ScreenState.isOn) 1L else 60L
                )
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // 任何通知到达都刷新健康时间戳（用于 UI 判断监听是否活着）
        Prefs.setLastNotifyTime(this, System.currentTimeMillis())

        if (sbn.packageName !in com.lao2010.homeworkradar.data.Prefs.listenPackages(this)) return
        val n: Notification = sbn.notification ?: return
        // 排除常驻通知
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
        val text = (bigText ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())?.trim().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()

        if (text.isEmpty() || title.isEmpty()) return
        // 过滤 QQ 自身的进度/下载类通知
        if (title.contains("QQ") || title.contains("tim", ignoreCase = true)) return

        // 解析群名与发送者：
        // 常见格式 title=群名, text="发送者:内容" 或 "发送者：内容"；subText 有时是群名
        var groupName = title
        var sender = subText.ifEmpty { "未知" }
        var content = text
        for (sep in listOf(": ", "：", ":")) {
            val idx = text.indexOf(sep)
            if (idx in 1..15) {
                sender = text.substring(0, idx).trim()
                content = text.substring(idx + sep.length).trim()
                break
            }
        }

        val groupKey = groupName.replace(Regex("[^\\u4e00-\\u9fa5a-zA-Z0-9]"), "").ifEmpty { groupName }

        scope.launch {
            AppContainer.database(applicationContext).dao().insertMessage(
                RawMessage(
                    groupKey = groupKey,
                    groupName = groupName,
                    sender = sender,
                    content = content,
                    postTime = n.`when`,
                    // 去重绑定通知 key：重复投递的同一通知照旧去重；
                    // 但同发送者同时间戳的相同文本（如多条[图片]）不会误杀——它们 key 不同
                    contentHash = sha256("${sbn.key}|$sender|$content|${n.`when`}"),
                )
            )
            // 不触发任何任务：RefreshLoop 3 秒内会检测到新消息并重整
        }
    }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }
}
