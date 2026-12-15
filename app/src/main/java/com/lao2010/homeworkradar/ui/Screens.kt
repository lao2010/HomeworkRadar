package com.lao2010.homeworkradar.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lao2010.homeworkradar.KeepAlive
import com.lao2010.homeworkradar.data.AppContainer
import com.lao2010.homeworkradar.data.ExtractionBatch
import com.lao2010.homeworkradar.data.HomeworkItem
import com.lao2010.homeworkradar.data.Prefs
import com.lao2010.homeworkradar.net.GlmClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

/* ---------- 工具 ---------- */

private val hwFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

fun isListenerEnabled(context: Context): Boolean {
    val raw = Settings.Secure.getString(
        context.contentResolver, "enabled_notification_listeners"
    ) ?: return false
    return raw.contains(context.packageName)
}

/* ---------- 作业列表 ---------- */

@Composable
fun HomeworkScreen(context: Context) {
    val dao = AppContainer.database(context).dao()
    val items by dao.allHomework().collectAsState(initial = emptyList())
    var onlyPending by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("作业清单", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            FilterChip(
                selected = onlyPending,
                onClick = { onlyPending = !onlyPending },
                label = { Text("只看待确认") },
            )
            Spacer(Modifier.weight(1f))
            Button(onClick = {
                androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
                    "refresh_all_manual",
                    androidx.work.ExistingWorkPolicy.REPLACE,
                    androidx.work.OneTimeWorkRequestBuilder<com.lao2010.homeworkradar.work.ExtractWorker>()
                        .setInputData(
                            androidx.work.workDataOf(
                                com.lao2010.homeworkradar.work.ExtractWorker.KEY_MANUAL to true
                            )
                        )
                        .build()
                )
            }) { Text("重新整理") }
        }
        Spacer(Modifier.height(12.dp))
        // 科目筛选：全部 + 各科目（去重）
        val subjects = remember(items) { items.map { it.subject }.distinct() }
        var subjectFilter by remember { mutableStateOf<String?>(null) }
        if (subjects.size > 1) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = subjectFilter == null,
                    onClick = { subjectFilter = null },
                    label = { Text("全部") },
                )
                subjects.forEach { s ->
                    FilterChip(
                        selected = subjectFilter == s,
                        onClick = { subjectFilter = if (subjectFilter == s) null else s },
                        label = { Text(s) },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        val filtered = items
            .filter { subjectFilter == null || it.subject == subjectFilter }
            .let { if (onlyPending) it.filter { hw -> !hw.confirmed && hw.confidence < 0.7f } else it }
        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("暂无作业。\n先到「设置」页填 API Key，再到「调试」页注入消息测试。", lineHeight = 22.sp)
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = glassTailPadding() // 玻璃栏下留尾距，最后一项滚得出栏外
            ) {
                items(filtered, key = { it.id }) { hw -> HomeworkCard(context, hw) }
            }
        }
    }
}

@Composable
private fun HomeworkCard(context: Context, hw: HomeworkItem) {
    val dao = AppContainer.database(context).dao()
    val scope = rememberCoroutineScope()
    val overdue = hw.deadline?.let {
        runCatching {
            LocalDateTime.parse(it, hwFmt).isBefore(LocalDateTime.now())
        }.getOrDefault(false)
    } ?: false
    val lowConf = hw.confidence < 0.7f

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (hw.confirmed) MaterialTheme.colorScheme.surfaceVariant
            else MaterialTheme.colorScheme.surface
        )
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(hw.subject, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), fontSize = 13.sp)
                }
                Spacer(Modifier.width(8.dp))
                if (hw.done) {
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer) {
                        Text(
                            "已完成",
                            Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 12.sp
                        )
                    }
                }
                if (lowConf && !hw.confirmed) {
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
                        Text(
                            "待确认 ${"%.0f".format(hw.confidence * 100)}%",
                            Modifier.padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Checkbox(checked = hw.confirmed, onCheckedChange = { scope.launch(Dispatchers.IO) { dao.setConfirmed(hw.id, it) } })
            }
            Spacer(Modifier.height(6.dp))
            Text(hw.task, fontWeight = FontWeight.Medium, fontSize = 16.sp)
            hw.detail?.let {
                Spacer(Modifier.height(4.dp))
                Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                val deadlineText = hw.deadline ?: buildString {
                    append("时间未定")
                    hw.deadlineRaw?.let { append("（原文：$it）") }
                }
                Text(
                    "截止：${if (overdue && !hw.confirmed) "⚠ $deadlineText（已过期）" else deadlineText}",
                    fontSize = 13.sp,
                    color = if (overdue && !hw.confirmed) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { scope.launch(Dispatchers.IO) { dao.deleteHomework(hw.id) } }) { Text("删除", fontSize = 12.sp) }
            }
            hw.quote?.let {
                Text("原文：$it", fontSize = 12.sp, color = Color.Gray, lineHeight = 16.sp)
            }
        }
    }
}

/* ---------- 设置页 ---------- */

@Composable
fun SettingsScreen(context: Context, onLiquidGlassChanged: () -> Unit = {}) {
    var apiKey by remember { mutableStateOf(Prefs.apiKey(context)) }
    var baseUrl by remember { mutableStateOf(Prefs.baseUrl(context)) }
    var model by remember { mutableStateOf(Prefs.model(context)) }
    var rules by remember { mutableStateOf(Prefs.customRules(context)) }
    var listenPkgs by remember { mutableStateOf(Prefs.listenPackages(context).joinToString("\n")) }
    var pollSec by remember { mutableStateOf(Prefs.pollSeconds(context).toString()) }
    var tickerSec by remember { mutableStateOf(Prefs.tickerSeconds(context).toString()) }
    var savedTick by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testOk by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val listenerOn = remember { isListenerEnabled(context) }
    val lastNotify = remember {
        Prefs.lastNotifyTime(context).takeIf { it > 0 }?.let {
            SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(it))
        } ?: "从未收到"
    }

    fun openHelp() {
        context.startActivity(Intent(context, HelpActivity::class.java))
    }

    /**
     * 用输入框里的当前值发一次最小请求。
     * 通过才落盘：避免把填错的值覆盖掉原来能用的配置。
     */
    fun runTest() {
        if (testing) return
        val key = apiKey.trim()
        val url = baseUrl.trim().ifEmpty { GlmClient.DEFAULT_BASE_URL }
        val m = model.trim().ifEmpty { GlmClient.DEFAULT_MODEL }
        if (key.isBlank()) {
            testOk = false
            testResult = "请先填写 API Key"
            return
        }
        testing = true
        testResult = null
        scope.launch {
            val t0 = System.currentTimeMillis()
            val r = GlmClient.chat(
                key, m, "", "connect test , reply \"1\".",
                useJsonMode = false, baseUrl = url
            )
            val secs = String.format(Locale.US, "%.1f", (System.currentTimeMillis() - t0) / 1000.0)
            testing = false
            if (r.ok) {
                Prefs.setApiKey(context, key)
                Prefs.setBaseUrl(context, url)
                Prefs.setModel(context, m)
                apiKey = key; baseUrl = url; model = m
                testOk = true
                testResult = "连接成功（$secs 秒），配置已保存 ✓"
            } else {
                testOk = false
                testResult = "连接失败（$secs 秒）：${r.error}"
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).glassTail().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("设置", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            // 帮助入口：右上角 ? 图标
            IconButton(onClick = { openHelp() }) {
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

        Text("API 设置", fontWeight = FontWeight.Medium)
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it; savedTick = false },
            label = { Text("API Key") },
            placeholder = { Text("在 open.bigmodel.cn 获取") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        Text(
            "还没有 Key？点击查看免费教程",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.clickable { openHelp() }
        )
        OutlinedTextField(
            value = baseUrl, onValueChange = { baseUrl = it; savedTick = false },
            label = { Text("接口地址") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        OutlinedTextField(
            value = model, onValueChange = { model = it; savedTick = false },
            label = { Text("模型名") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                Prefs.setApiKey(context, apiKey.trim())
                Prefs.setBaseUrl(context, baseUrl.trim().ifEmpty { GlmClient.DEFAULT_BASE_URL })
                Prefs.setModel(context, model.trim().ifEmpty { GlmClient.DEFAULT_MODEL })
                Prefs.setCustomRules(context, rules)
                Prefs.setListenPackages(
                    context,
                    listenPkgs.lines().map { it.trim() }.filter { it.isNotBlank() }.toSet()
                )
                pollSec.toIntOrNull()?.let { Prefs.setPollSeconds(context, it) }
                tickerSec.toIntOrNull()?.let { Prefs.setTickerSeconds(context, it) }
                savedTick = true
            }) { Text("保存") }
            OutlinedButton(enabled = !testing, onClick = { runTest() }) {
                Text(if (testing) "测试中…" else "测试连接")
            }
        }
        if (savedTick) {
            Text("已保存 ✓", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
        testResult?.let {
            Text(
                it, fontSize = 13.sp, lineHeight = 18.sp,
                color = if (testOk) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.error
            )
        }

        HorizontalDivider()

        Text("自定义处理规则", fontWeight = FontWeight.Medium)
        Text(
            "每行一条，会原样追加到给 AI 的提示词末尾，优先级最高。下次重整时生效。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = rules, onValueChange = { rules = it; savedTick = false },
            placeholder = { Text(
                "示例：\n内容为[图片]或[链接]的消息一律忽略\n所有作业默认当天 20:00 截止\n只关心语数英三科的作业",
                fontSize = 12.sp
            ) },
            modifier = Modifier.fillMaxWidth().height(150.dp),
        )
        Text(
            "修改后点上方「保存」生效",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider()

        Text("监听的应用", fontWeight = FontWeight.Medium)
        Text(
            "只读取下面这些应用（按包名，每行一个）发出的通知，其余一律忽略。默认 QQ/TIM，可加微信等任意聊天软件。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = listenPkgs, onValueChange = { listenPkgs = it; savedTick = false },
            placeholder = { Text(
                "com.tencent.mobileqq\ncom.tencent.tim\ncom.tencent.mm",
                fontSize = 12.sp
            ) },
            modifier = Modifier.fillMaxWidth().height(110.dp),
        )
        Text("清空则恢复默认（QQ/TIM）。修改后点上方「保存」生效。", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)

        HorizontalDivider()

        Text("后台功耗", fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = tickerSec, onValueChange = { tickerSec = it.filter { c -> c.isDigit() }.take(2) },
                label = { Text("通知刷新（秒）") }, modifier = Modifier.weight(1f), singleLine = true,
            )
            OutlinedTextField(
                value = pollSec, onValueChange = { pollSec = it.filter { c -> c.isDigit() }.take(2) },
                label = { Text("轮询间隔（秒）") }, modifier = Modifier.weight(1f), singleLine = true,
            )
        }
        Text(
            "默认 1 秒 / 3 秒，已在大屏观感与续航间平衡，建议别动。调大更省电：" +
                "通知刷新是耗电大头，熄屏时自动降为 60 倍间隔、轮询降 5 倍，这里只影响亮屏时的节奏。" +
                "保存后重启一次 App 生效。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider()

        Text("通知监听状态", fontWeight = FontWeight.Medium)
        Text(
            if (listenerOn) "✓ 已授权" else "✗ 未授权（收不到任何群消息）",
            color = if (listenerOn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
        )
        Text("最近一次收到通知：$lastNotify", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!listenerOn) {
            Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("去系统设置授予「通知使用权」") }
        }

        HorizontalDivider()

        Text("后台保活", fontWeight = FontWeight.Medium)
        val batteryOk = remember { KeepAlive.isIgnoringBattery(context) }
        Text(
            if (batteryOk) "✓ 已忽略电池优化" else "✗ 未忽略电池优化（熄屏后可能被系统冻结）",
            color = if (batteryOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            fontSize = 13.sp
        )
        if (!batteryOk) {
            Button(onClick = { KeepAlive.requestIgnoreBattery(context) }) {
                Text("申请忽略电池优化")
            }
        }
        Text(
            "国产 ROM（小米/华为/OPPO/vivo 等）还需在系统管家类应用里放行，否则退后台几秒后进程被冻结（isFrozen=true），" +
                "常驻通知停跳、群消息不再处理；前台服务只能免杀、挡不住冻结。" +
                "vivo 尤其如此：i管家 → 应用管理 → 作业雷达 → 电池管理 → 允许后台高耗电，并打开「信任该应用」/保持后台运行。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedButton(onClick = { KeepAlive.openAutoStartSettings(context) }) {
            Text("去厂商后台/自启动设置")
        }

        HorizontalDivider()

        Text("液态玻璃", fontWeight = FontWeight.Medium)
        var glassOn by remember { mutableStateOf(Prefs.liquidGlass(context)) }
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            Text("液态玻璃底栏", Modifier.weight(1f), fontSize = 14.sp)
            Switch(
                checked = glassOn,
                onCheckedChange = {
                    glassOn = it
                    Prefs.setLiquidGlass(context, it)
                    onLiquidGlassChanged()
                },
            )
        }
        Text(
            "底部导航换成玻璃栏，模糊与折射取自下方真实页面内容。默认关闭。" +
                "需要 Android 13 及以上；不满足时自动使用普通底栏。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider()
        OutlinedButton(onClick = {
            Prefs.setOnboardingDone(context, false)
            (context as? android.app.Activity)?.recreate()
        }) { Text("重新运行首次设置向导") }
        HorizontalDivider()
        Text(
            "模型提供商请务必选择你信任的。本 App 默认接入智谱（open.bigmodel.cn），" +
                "仅因开发者本人信任而选用；群消息会原样发送到所配置的模型接口，可能涉及你的隐私信息。" +
                "若你不信任智谱，请勿使用本软件。接口地址可自行更换为任何 OpenAI 兼容服务。",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp
        )
    }
}

/* ---------- 调试注入页 ---------- */

@Composable
fun DebugScreen(context: Context) {
    val dao = AppContainer.database(context).dao()
    var groupName by remember { mutableStateOf("") }
    var msgText by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val batches by dao.recentBatches().collectAsState(initial = emptyList())

    Column(
        Modifier.fillMaxSize().glassTail().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("调试注入", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("粘贴消息样本（每行一条，格式：发送者: 内容），跳过攒批立即抽取。", fontSize = 13.sp)

        OutlinedTextField(
            value = groupName, onValueChange = { groupName = it },
            label = { Text("群名") }, modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        OutlinedTextField(
            value = msgText, onValueChange = { msgText = it },
            label = { Text("消息补充，每行一条") },
            modifier = Modifier.fillMaxWidth().height(160.dp),
        )
        Button(
            enabled = groupName.isNotBlank() && msgText.isNotBlank(),
            onClick = {
                val lines = msgText.lines().filter { it.isNotBlank() }
                result = "已补充 ${lines.size} 条，正在抽取…（看 logcat tag=ExtractWorker）"
                msgText = "" // 只清消息内容，群名保留（方便同群连续补充）
                val key = groupName.trim().replace(Regex("[^\\u4e00-\\u9fa5a-zA-Z0-9]"), "")
                    .ifEmpty { groupName.trim() }
                scope.launch(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    lines.forEachIndexed { i, line ->
                        val sep = listOf(": ", "：", ":").firstOrNull { line.contains(it) }
                        val sender = sep?.let { line.substringBefore(it).trim() } ?: "未知"
                        val content = sep?.let { line.substringAfter(it).trim() } ?: line
                        dao.insertMessage(
                            com.lao2010.homeworkradar.data.RawMessage(
                                groupKey = key, groupName = groupName.trim(),
                                sender = sender, content = content,
                                postTime = now - (lines.size - i) * 1000L,
                                contentHash = "%064x".format((key + sender + content + now + i).hashCode().toLong()),
                            )
                        )
                    }
                    androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
                        "refresh_${key}_manual",
                        androidx.work.ExistingWorkPolicy.REPLACE,
                        androidx.work.OneTimeWorkRequestBuilder<com.lao2010.homeworkradar.work.ExtractWorker>()
                            .setInputData(
                                androidx.work.workDataOf(
                                    com.lao2010.homeworkradar.work.ExtractWorker.KEY_GROUP to key,
                                    com.lao2010.homeworkradar.work.ExtractWorker.KEY_MANUAL to true,
                                )
                            )
                            .build()
                    )
                }
            }
        ) { Text("注入并立即抽取") }
        if (result.isNotBlank()) Text(result, fontSize = 13.sp, color = Color(0xFF2E7D32))

        HorizontalDivider()
        Text("最近批次", fontWeight = FontWeight.Medium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(batches) { b -> BatchRow(b) }
        }
    }
}

@Composable
private fun BatchRow(b: ExtractionBatch) {
    val color = when (b.status) {
        "DONE" -> Color(0xFF2E7D32)
        "FAILED" -> MaterialTheme.colorScheme.error
        else -> Color(0xFFB26A00)
    }
    Column {
        Text(
            "#${b.id} ${b.groupName} · ${b.messageCount}条 · ${b.status}",
            fontSize = 13.sp, color = color
        )
        b.error?.let { Text("错误：$it", fontSize = 12.sp, color = Color.Gray, lineHeight = 15.sp) }
    }
}

/* ---------- 记录页：当天监听到的原始消息（可编辑） ---------- */

/** 记录编辑对话框状态：existing != null 为修改，null 为新增 */
private class RecordEditState(
    val existing: com.lao2010.homeworkradar.data.RawMessage?,
    val groupKey: String,
    val groupName: String,
)

@Composable
fun RecordsScreen(context: Context) {
    val dao = AppContainer.database(context).dao()
    val scope = rememberCoroutineScope()
    val startOfDay = remember { com.lao2010.homeworkradar.work.HomeworkRefresher.startOfDayMillis() }
    val messages by dao.todayMessagesFlow(startOfDay).collectAsState(initial = emptyList())
    var editing by remember { mutableStateOf<RecordEditState?>(null) }

    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    /** 编辑/删除/新增后，自动触发该群立即重整，让作业清单跟上改动 */
    fun triggerRefresh(groupKey: String) {
        androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
            "refresh_${groupKey}_manual",
            androidx.work.ExistingWorkPolicy.REPLACE,
            androidx.work.OneTimeWorkRequestBuilder<com.lao2010.homeworkradar.work.ExtractWorker>()
                .setInputData(
                    androidx.work.workDataOf(
                        com.lao2010.homeworkradar.work.ExtractWorker.KEY_GROUP to groupKey,
                        com.lao2010.homeworkradar.work.ExtractWorker.KEY_MANUAL to true,
                    )
                )
                .build()
        )
    }

    editing?.let { state -> RecordEditDialog(
        state = state,
        onDismiss = { editing = null },
        onSave = { sender, content ->
            val st = state
            scope.launch(Dispatchers.IO) {
                if (st.existing != null) {
                    dao.updateMessage(st.existing.copy(sender = sender, content = content))
                } else {
                    val now = System.currentTimeMillis()
                    dao.insertMessage(
                        com.lao2010.homeworkradar.data.RawMessage(
                            groupKey = st.groupKey,
                            groupName = st.groupName,
                            sender = sender,
                            content = content,
                            postTime = now,
                            contentHash = "manual_$now",
                        )
                    )
                }
                triggerRefresh(st.groupKey)
            }
            editing = null
        },
    ) }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("记录", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        val groupCount = messages.map { it.groupKey }.distinct().size
        Text(
            "今天共收到 ${messages.size} 条消息，来自 $groupCount 个群",
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(12.dp))

        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("今天还没有收到任何消息。\n确认已授予「通知使用权」，且有群消息进来。", lineHeight = 22.sp)
            }
        } else {
            // 按群分组，组间保持最新消息在前；组内按时间正序，符合聊天阅读习惯
            val byGroup = remember(messages) {
                messages.groupBy { it.groupKey }.map { (key, msgs) ->
                    key to msgs.sortedBy { it.postTime }
                }
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = glassTailPadding()
            ) {
                items(byGroup, key = { it.first }) { pair ->
                    val (key, msgs) = pair
                    Card {
                        Column(Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    msgs.first().groupName,
                                    fontWeight = FontWeight.Bold, fontSize = 15.sp
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    "${msgs.size} 条",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            msgs.forEach { m ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        timeFmt.format(Date(m.postTime)),
                                        fontSize = 12.sp, color = Color.Gray
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(m.sender, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                    Spacer(Modifier.weight(1f))
                                    // 删除该条记录
                                    TextButton(onClick = {
                                        scope.launch(Dispatchers.IO) {
                                            dao.deleteMessage(m.id)
                                            triggerRefresh(key)
                                        }
                                    }) { Text("删除", fontSize = 11.sp) }
                                }
                                // 点击内容进入编辑
                                Text(
                                    m.content,
                                    fontSize = 14.sp, lineHeight = 19.sp,
                                    modifier = Modifier.clickable {
                                        editing = RecordEditState(m, key, m.groupName)
                                    }
                                )
                                Spacer(Modifier.height(6.dp))
                            }
                            // 手动补录一条（老师撤回/监听漏掉时用）
                            TextButton(onClick = {
                                editing = RecordEditState(null, key, msgs.first().groupName)
                            }) { Text("+ 添加一条", fontSize = 13.sp) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordEditDialog(
    state: RecordEditState,
    onDismiss: () -> Unit,
    onSave: (sender: String, content: String) -> Unit,
) {
    var sender by remember { mutableStateOf(state.existing?.sender ?: "") }
    var content by remember { mutableStateOf(state.existing?.content ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (state.existing != null) "修改记录 · ${state.groupName}" else "添加记录 · ${state.groupName}")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = sender, onValueChange = { sender = it },
                    label = { Text("发送者") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = content, onValueChange = { content = it },
                    label = { Text("消息内容") },
                    modifier = Modifier.fillMaxWidth().height(140.dp),
                )
                Text(
                    "保存后会自动重新整理该群作业",
                    fontSize = 12.sp, color = Color.Gray
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = sender.isNotBlank() && content.isNotBlank(),
                onClick = { onSave(sender.trim(), content.trim()) }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
