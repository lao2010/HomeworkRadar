package com.lao2010.homeworkradar.notify

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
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
 * 3 秒轮询循环：检查今天各群是否有新消息（postTime 超过上次已重整标记），
 * 有则全量重整。自动模式带 15 秒节流，防止消息连发时打爆 API。
 * 循环挂在通知监听服务和主 Activity 进程上，进程死掉后任一入口唤醒即恢复。
 */
object RefreshLoop {

    private const val CHECK_INTERVAL_MS = 3_000L
    private const val MIN_AUTO_INTERVAL_MS = 5_000L

    @Volatile private var started = false
    @Volatile private var lastAutoRun = 0L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun start(context: Context) {
        if (started) return
        started = true
        val appContext = context.applicationContext
        scope.launch {
            while (isActive) {
                try {
                    tick(appContext)
                } catch (e: Exception) {
                    android.util.Log.w("RefreshLoop", "tick error", e)
                }
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    private suspend fun tick(context: Context) {
        val dao = AppContainer.database(context).dao()
        val start = HomeworkRefresher.startOfDayMillis()
        for (groupKey in dao.todayGroups(start)) {
            val latest = dao.latestPostTime(groupKey, start) ?: continue
            if (latest > Prefs.extractedUpTo(context, groupKey) &&
                System.currentTimeMillis() - lastAutoRun >= MIN_AUTO_INTERVAL_MS
            ) {
                lastAutoRun = System.currentTimeMillis()
                HomeworkRefresher.refreshGroup(context, groupKey, isManual = false)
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
    private val qqPackages = setOf("com.tencent.mobileqq", "com.tencent.tim")

    override fun onCreate() {
        super.onCreate()
        RefreshLoop.start(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        // 任何通知到达都刷新健康时间戳（用于 UI 判断监听是否活着）
        Prefs.setLastNotifyTime(this, System.currentTimeMillis())

        if (sbn.packageName !in qqPackages) return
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
