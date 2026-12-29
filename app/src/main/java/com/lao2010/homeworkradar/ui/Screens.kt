package com.lao2010.homeworkradar.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.shapes.Capsule
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.lao2010.homeworkradar.KeepAlive
import com.lao2010.homeworkradar.data.AppContainer
import com.lao2010.homeworkradar.data.ExtractionBatch
import com.lao2010.homeworkradar.data.HomeworkItem
import com.lao2010.homeworkradar.data.Prefs
import com.lao2010.homeworkradar.net.GlmClient
import com.lao2010.homeworkradar.net.UpdateChecker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
fun HomeworkScreen(context: Context, header: TopHeaderState) {
    val dao = AppContainer.database(context).dao()
    val items by dao.allHomework().collectAsState(initial = emptyList())
    val onlyPending = header.onlyPending
    val showManual = header.showManual
    val glassMode = LocalGlassBar.current

    @Composable
    fun HeaderRow() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("作业清单", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            FilterChip(
                selected = onlyPending,
                onClick = { header.onlyPending = !header.onlyPending },
                label = { Text("只看未完成") },
            )
            Spacer(Modifier.weight(1f))
            OutlinedButton(onClick = { header.showManual = true }) { Text("手动整理") }
        }
    }

    // 科目筛选：全部 + 各科目（去重）；玻璃模式下用玻璃风格标签。
    // 筛选行悬浮在列表上方：顶部时列表内容从其下方开始（不重叠），
    // 下滑时卡片从筛选行底下穿过（重叠、折射有内容可采样）
    val subjects = remember(items) { items.map { it.subject }.distinct() }
    var subjectFilter by remember { mutableStateOf<String?>(null) }
    val showChips = subjects.size > 1
    var chipsHeightPx by remember { mutableIntStateOf(0) }

    val filtered = items
        .filter { subjectFilter == null || it.subject == subjectFilter }
        .let { if (onlyPending) it.filter { hw -> !hw.confirmed && !hw.done } else it }

    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        if (filtered.isEmpty()) {
            // 玻璃模式标题画在雾带上方（MainActivity），这里只放提示
            Column(Modifier.fillMaxSize().padding(16.dp).topFadePadding()) {
                if (!glassMode) HeaderRow()
                Spacer(Modifier.height(24.dp))
                Text(
                    "暂无作业。\n先到「设置」页填 API Key，再到「记录」页注入消息测试。",
                    lineHeight = 22.sp
                )
            }
        } else if (glassMode) {
            // 玻璃模式：标题固定在雾带上方；列表顶部垫出雾带高度，卡片滑进雾里渐隐
            val topPad = with(density) { chipsHeightPx.toDp() } + TOP_FADE
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = topPad, bottom = glassTailPadding().calculateBottomPadding())
            ) {
                items(filtered, key = { it.id }) { hw ->
                    Box(Modifier.padding(horizontal = 16.dp)) { HomeworkCard(context, hw) }
                }
                // AI 标识：列在清单末尾，随内容一起滚动
                item {
                    Text(
                        "由 AI 整理，仅供参考",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                HeaderRow()
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(
                        top = with(density) { chipsHeightPx.toDp() }
                    ) // 顶部先垫筛选行高度：滑到顶时首张卡片不会压到标签
                ) {
                    items(filtered, key = { it.id }) { hw -> HomeworkCard(context, hw) }
                    // AI 标识：列在清单末尾，随内容一起滚动
                    item {
                        Text(
                            "由 AI 整理，仅供参考",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                        )
                    }
                }
            }
        }
        if (showChips) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { chipsHeightPx = it.height } // 量的是不含雾带垫高的纯标签行高
                    .then(if (glassMode) Modifier.padding(top = TOP_FADE) else Modifier)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SubjectChip("全部", subjectFilter == null, glassMode) { subjectFilter = null }
                subjects.forEach { s ->
                    SubjectChip(s, subjectFilter == s, glassMode) {
                        subjectFilter = if (subjectFilter == s) null else s
                    }
                }
            }
        }
    }
    if (showManual) {
        ManualOrganizeDialog(context) { header.showManual = false }
    }
}

/**
 * 学科筛选标签。
 * ⚠ 玻璃模式【不能】用 drawBackdrop：标签在录入 barBackdrop 的页面内部，
 * 玻璃套玻璃（嵌套 RenderEffect）会让底栏采样时 SIGSEGV 闪退（backdrop 库已知限制）。
 * 故玻璃模式只用半透明着色；普通模式用不透明底（悬浮在列表上不能透字）。
 */
@Composable
private fun SubjectChip(label: String, selected: Boolean, glass: Boolean, onClick: () -> Unit) {
    if (!glass) {
        Surface(
            shape = Capsule(),
            color = MaterialTheme.colorScheme.surface, // 不透明：卡片从底下穿过时不会透出文字
            shadowElevation = 2.dp,
            border = androidx.compose.foundation.BorderStroke(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
            ),
            onClick = onClick
        ) {
            Text(
                label,
                Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface
            )
        }
        return
    }
    // 玻璃模式下标签用主题色的偏移色（向表面色混合）：卡片科目标签是纯主题色，
    // 筛选标签压在卡片上时若同色会分不清哪块是标签、哪块是卡片（issue 反馈）
    val chipSelected = androidx.compose.ui.graphics.lerp(
        MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.surface, 0.22f
    )
    val chipIdle = androidx.compose.ui.graphics.lerp(
        MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.surface, 0.35f
    )
    Surface(
        shape = Capsule(),
        color = if (selected) chipSelected else chipIdle,
        shadowElevation = 3.dp,
        border = if (selected) null
        else androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        onClick = onClick
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * 手动整理：不用内置 API Key，把给 AI 的提示词复制出去，自己找任意 AI 跑完，
 * 把输出贴回来解析入库。今天所有群合并成一份提示词、一次整理。
 */
@Composable
private fun ManualOrganizeDialog(context: Context, onDismiss: () -> Unit) {
    val dao = AppContainer.database(context).dao()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    // 今天有消息的群数
    var groupCount by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            val start = com.lao2010.homeworkradar.work.HomeworkRefresher.startOfDayMillis()
            groupCount = dao.todayGroups(start)
                .count { dao.todayMessages(it, start).isNotEmpty() }
        }
    }
    var promptPair by remember { mutableStateOf<Pair<String, String>?>(null) }
    var output by remember { mutableStateOf("") }
    var parsing by remember { mutableStateOf(false) }
    var parseError by remember { mutableStateOf<String?>(null) }
    var doneMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("手动整理") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (groupCount == 0) {
                    Text("今天还没有收到任何群消息，无从整理。")
                } else {
                    Text(
                        "今天共 $groupCount 个群有消息，全部合并成一份提示词、一次整理。",
                        fontSize = 13.sp, fontWeight = FontWeight.Medium
                    )
                    // 第一步：复制提示词
                    Text(
                        "① 复制提示词 → 发给你自己信得过的 AI（任意聊天窗口都行），它回复后把结果原样复制回来",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            enabled = !parsing,
                            onClick = {
                                parseError = null
                                scope.launch(Dispatchers.IO) {
                                    val p = com.lao2010.homeworkradar.work.HomeworkRefresher
                                        .buildManualPromptAll(context)
                                    promptPair = p
                                    if (p == null) parseError = "今天没有消息"
                                    else clipboard.setText(AnnotatedString(p.first + "\n\n" + p.second))
                                }
                            }
                        ) { Text(if (promptPair == null) "复制提示词" else "已复制 ✓ 重新复制") }
                        promptPair?.let {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(it.first + "\n\n" + it.second))
                            }) { Text("再次复制") }
                        }
                    }
                    // 第二步：回贴输出
                    Text("② 粘贴 AI 的回复", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    OutlinedTextField(
                        value = output,
                        onValueChange = { output = it; parseError = null; doneMsg = null },
                        placeholder = { Text("把 AI 输出的 JSON 原样粘贴到这里", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth().height(160.dp),
                    )
                    parseError?.let {
                        Text(
                            "解析失败：$it\n请检查是否粘贴完整（要包含 JSON 的 [ ] 或 {\"items\": [...]}），改好后直接再点一次。",
                            fontSize = 12.sp, color = MaterialTheme.colorScheme.error, lineHeight = 16.sp
                        )
                    }
                    doneMsg?.let {
                        Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                    }
                    Button(
                        enabled = output.isNotBlank() && !parsing,
                        onClick = {
                            parsing = true
                            parseError = null
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val n = com.lao2010.homeworkradar.work.HomeworkRefresher
                                        .applyManualResultAll(context, output)
                                    doneMsg = "已入库 $n 条作业 ✓"
                                    kotlinx.coroutines.delay(900)
                                    kotlinx.coroutines.withContext(Dispatchers.Main) { onDismiss() }
                                } catch (e: Exception) {
                                    parseError = e.message ?: "输出里没找到合法的 JSON"
                                    parsing = false
                                }
                            }
                        }
                    ) { Text(if (parsing) "解析中…" else "解析并保存") }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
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
    var testing by remember { mutableStateOf(false) }
    var testOk by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // 监听健康自检：每 5 秒刷新（授权状态 + 最近收包时间），
    // 覆盖 vivo 重装后「注册未连接」半死态——授权显示已开但实际收不到任何通知
    var listenerOn by remember { mutableStateOf(isListenerEnabled(context)) }
    var lastNotifyAt by remember { mutableLongStateOf(Prefs.lastNotifyTime(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            listenerOn = isListenerEnabled(context)
            lastNotifyAt = Prefs.lastNotifyTime(context)
            delay(5_000)
        }
    }
    val lastNotify = lastNotifyAt.takeIf { it > 0 }?.let {
        SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(it))
    } ?: "从未收到"
    // 判定标准：任何 App 的任何通知到达都会刷新 lastNotifyTime（onNotificationPosted 无差别打点）。
    // 手机上完全静默 10 分钟以上基本不存在，超过即视为监听连接假死。
    val listenerHealthy = listenerOn && lastNotifyAt > 0 &&
        System.currentTimeMillis() - lastNotifyAt < 10 * 60 * 1000L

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

    /** 保存所有输入项（悬浮按钮调用） */
    fun saveAll() {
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
        android.widget.Toast.makeText(context, "已保存", android.widget.Toast.LENGTH_SHORT).show()
    }

    // 玻璃模式顶部垫雾带高度，标题画在雾带上方（MainActivity），这里不再重复画
    val glassMode = LocalGlassBar.current
    val topPad = if (glassMode) TOP_FADE else 16.dp
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).glassTail()
                .padding(start = 16.dp, top = topPad, end = 16.dp, bottom = 112.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        if (!glassMode) Row(verticalAlignment = Alignment.CenterVertically) {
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
            value = apiKey, onValueChange = { apiKey = it },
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
            value = baseUrl, onValueChange = { baseUrl = it },
            label = { Text("接口地址") },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
        )
        // 模型名：下拉框（内容=常用模型列表）+ 管理模型按钮
        var modelMenuOpen by remember { mutableStateOf(false) }
        var managingModels by remember { mutableStateOf(false) }
        var editList by remember { mutableStateOf(Prefs.modelList(context).toList()) }
        Box(Modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = model, onValueChange = { model = it },
                label = { Text("模型名") },
                modifier = Modifier.fillMaxWidth(), singleLine = true,
                trailingIcon = {
                    // 工程未引入图标库，用文字画下拉箭头
                    Text(
                        if (modelMenuOpen) "▲" else "▼",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clickable { modelMenuOpen = true }
                    )
                }
            )
            DropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
                Prefs.modelList(context).sorted().forEach { m ->
                    DropdownMenuItem(
                        text = { Text(if (m == model) "✓ $m" else m) },
                        onClick = { model = m; modelMenuOpen = false }
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = !testing, onClick = { runTest() }) {
                Text(if (testing) "测试中…" else "测试连接")
            }
            OutlinedButton(onClick = {
                if (managingModels) {
                    // 确认：保存模型列表；当前模型若被删掉，落到列表第一项
                    val cleaned = editList.filter { it.isNotBlank() }.toSet()
                    Prefs.setModelList(context, cleaned)
                    if (model !in cleaned) model = cleaned.firstOrNull() ?: GlmClient.DEFAULT_MODEL
                    managingModels = false
                } else {
                    editList = Prefs.modelList(context).toList()
                    managingModels = true
                }
            }) {
                Text(if (managingModels) "确认" else "管理模型")
            }
        }
        if (managingModels) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                editList.forEachIndexed { i, name ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = name,
                            onValueChange = { v -> editList = editList.toMutableList().also { it[i] = v } },
                            label = { Text("模型 ${i + 1}") },
                            modifier = Modifier.weight(1f), singleLine = true,
                        )
                        // 工程未引入图标库，删除用文字按钮
                        Text(
                            "✕",
                            fontSize = 16.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .clickable { editList = editList.toMutableList().also { it.removeAt(i) } }
                                .padding(8.dp)
                        )
                    }
                }
                OutlinedButton(onClick = { editList = editList + GlmClient.DEFAULT_MODEL }) {
                    Text("＋ 添加模型")
                }
            }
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
            "每行一条，追加到提示词末尾，优先级最高。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = rules, onValueChange = { rules = it },
            placeholder = { Text(
                "示例：\n内容为[图片]或[链接]的消息一律忽略\n所有作业默认当天 20:00 截止\n只关心语数英三科的作业",
                fontSize = 12.sp
            ) },
            modifier = Modifier.fillMaxWidth().height(150.dp),
        )

        HorizontalDivider()

        Text("监听的应用", fontWeight = FontWeight.Medium)
        Text(
            "只读取所选应用发出的通知。默认 QQ。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        AppPicker(
            selected = listenPkgs.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
            onChange = { listenPkgs = it.joinToString("\n") }
        )

        HorizontalDivider()

        Text("后台功耗", fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = tickerSec, onValueChange = { tickerSec = it.filter { c -> c.isDigit() }.take(2) },
                label = { Text("通知刷新（秒）") }, modifier = Modifier.weight(1f), singleLine = true,
            )
            OutlinedTextField(
                value = pollSec, onValueChange = { pollSec = it.filter { c -> c.isDigit() }.take(2) },
                label = { Text("兜底轮询（秒）") }, modifier = Modifier.weight(1f), singleLine = true,
            )
        }
        Text(
            "一般不用动，改后重启生效。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        HorizontalDivider()

        Text("通知监听状态", fontWeight = FontWeight.Medium)
        Text(
            when {
                !listenerOn -> "✗ 未授权（收不到任何群消息）"
                listenerHealthy -> "✓ 已授权 · 监听连接正常"
                else -> "⚠ 已授权但监听疑似假死（10 分钟没收到任何通知）"
            },
            color = when {
                !listenerOn -> MaterialTheme.colorScheme.error
                listenerHealthy -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.tertiary
            }
        )
        Text("最近一次收到通知：$lastNotify", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!listenerOn) {
            Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("去系统设置授予「通知使用权」") }
        }
        if (listenerOn && !listenerHealthy) {
            Text(
                "部分 ROM 重装后权限显示已开但未连接，关闭再打开权限即可。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = {
                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }) { Text("去修复（关闭后重新打开权限）") }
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
        // 仅未忽略电池优化时显示：国产 ROM 还需在系统管家里放行，否则退后台即被冻结
        if (!batteryOk) {
            Text(
                "小米/华为/OPPO/vivo 等还需在系统管家里允许后台运行，否则退后台会被冻结。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = { KeepAlive.openAutoStartSettings(context) }) {
                Text("去厂商后台设置")
            }
        }

        HorizontalDivider()

        Text("主题色", fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // 「默认」恢复系统配色
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = androidx.compose.foundation.BorderStroke(
                    2.dp,
                    if (Prefs.themeColor(context) == -1) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                ),
                onClick = { Prefs.setThemeColor(context, -1); onLiquidGlassChanged() }
            ) { Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Text("默", fontSize = 12.sp) } }
            com.lao2010.homeworkradar.ui.ThemeColorChoices.forEach { (argb, name) ->
                val selected = Prefs.themeColor(context) == argb.toInt()
                Surface(
                    shape = CircleShape,
                    color = Color(argb),
                    border = androidx.compose.foundation.BorderStroke(
                        2.dp,
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                    ),
                    onClick = { Prefs.setThemeColor(context, argb.toInt()); onLiquidGlassChanged() }
                ) { Box(Modifier.size(36.dp)) }
            }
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
            "需 Android 13+，不满足时自动用普通底栏。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (glassOn) {
            // 模糊度/不透明度：拖动即改、即时生效并落盘（底部玻璃栏就在页面上，直接看效果）
            var blurVal by remember { mutableStateOf(Prefs.glassBlurDp(context)) }
            var alphaVal by remember { mutableStateOf(Prefs.glassContainerAlpha(context)) }
            Text(
                "模糊度 ${"%.1f".format(blurVal)} dp（0 = 不模糊）",
                fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)
            )
            Slider(
                value = blurVal,
                onValueChange = {
                    blurVal = it
                    Prefs.setGlassBlurDp(context, it)
                    onLiquidGlassChanged()
                },
                valueRange = 0f..12f,
            )
            Text(
                "不透明度 ${(alphaVal * 100).toInt()}%（0% = 全透）",
                fontSize = 13.sp
            )
            Slider(
                value = alphaVal,
                onValueChange = {
                    alphaVal = it
                    Prefs.setGlassContainerAlpha(context, it)
                    onLiquidGlassChanged()
                },
                valueRange = 0f..0.30f,
            )
        }

        HorizontalDivider()

        // 检查更新：联网读发行页 /api/version（带 cookie 门禁）
        Text("检查更新", fontWeight = FontWeight.Medium)
        var checking by remember { mutableStateOf(false) }
        var updateMsg by remember { mutableStateOf<String?>(null) }
        var updateNewer by remember { mutableStateOf(false) }
        var latestVer by remember { mutableStateOf<String?>(null) }
        Text("当前版本 v${UpdateChecker.currentVersion(context)}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(enabled = !checking, onClick = {
                checking = true; updateMsg = null
                scope.launch(Dispatchers.IO) {
                    val r = UpdateChecker.check(context)
                    updateNewer = r is UpdateChecker.Result.Newer
                    latestVer = (r as? UpdateChecker.Result.Newer)?.latest
                    updateMsg = when (r) {
                        is UpdateChecker.Result.UpToDate -> "已是最新版本 ✓"
                        is UpdateChecker.Result.Newer ->
                            "发现新版本 ${r.latest}" +
                                (r.sizeBytes?.let { "（${"%.1f".format(it / 1024.0 / 1024.0)} MB）" } ?: "")
                        is UpdateChecker.Result.Error -> "检查失败：${r.message}"
                    }
                    checking = false
                }
            }) { Text(if (checking) "检查中…" else "检查更新") }
            if (updateNewer && latestVer != null) {
                Button(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateChecker.DOWNLOAD_URL)))
                    }
                }) { Text("下载 $latestVer") }
            }
        }
        updateMsg?.let {
            Text(it, fontSize = 13.sp, color = if (updateNewer) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }

        HorizontalDivider()
        OutlinedButton(onClick = {
            Prefs.setOnboardingDone(context, false)
            (context as? android.app.Activity)?.recreate()
        }) { Text("重新运行首次设置向导") }
        HorizontalDivider()
        Text(
            "支持任意 OpenAI 兼容接口，模型提供方由你自行选择。",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 19.sp
        )
        }

        // 悬浮保存按钮：常驻右下角，滚动到哪都能保存；玻璃模式下抬到玻璃栏之上
        Surface(
            shadowElevation = 8.dp,
            shape = Capsule(),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 24.dp + glassTailPadding().calculateBottomPadding()),
            onClick = { saveAll() }
        ) {
            Text(
"保存",
                Modifier.padding(horizontal = 24.dp, vertical = 14.dp),
                color = MaterialTheme.colorScheme.onPrimary,
                fontWeight = FontWeight.SemiBold, fontSize = 15.sp
            )
        }
    }
}

/* ---------- 手动注入（记录页内的测试区块） ---------- */

/** 注入表单 + 最近抽取批次：从原「调试」页整体移入「记录」页末尾 */
@Composable
private fun InjectionSection(context: Context) {
    val dao = AppContainer.database(context).dao()
    var groupName by remember { mutableStateOf("") }
    var msgText by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val batches by dao.recentBatches().collectAsState(initial = emptyList())

    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HorizontalDivider()
        Text("注入测试", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("粘贴群消息样本（每行一条，格式：发送者: 内容），立即抽取、不攒批。", fontSize = 13.sp)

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
        ) { Text("注入并抽取") }
        if (result.isNotBlank()) Text(result, fontSize = 13.sp, color = Color(0xFF2E7D32))

        HorizontalDivider()
        Text("最近抽取批次", fontWeight = FontWeight.Medium)
        batches.forEach { b -> BatchRow(b) }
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

/* ---------- 理包页：出门前对照作业清单逐项勾选，纯内存不落库 ---------- */

/**
 * 帮助用户整理书包、避免忘带作业：列出每一项作业，勾选表示已装包。
 * 勾选状态只存在内存里——点「重置」或离开本页（页面出组合）都自动清零，没有任何落库。
 */
@Composable
fun BagScreen(context: Context, header: TopHeaderState) {
    val dao = AppContainer.database(context).dao()
    val items by dao.allHomework().collectAsState(initial = emptyList())
    val packed = remember { mutableStateMapOf<Long, Boolean>() }

    // 每次进入本页都重置勾选（切走再切回时组合重建，这里再加一道保险）；
    // 标题栏「重置」按钮：resetTick 自增一次清零一次
    LaunchedEffect(Unit) { packed.clear() }
    LaunchedEffect(header.resetTick) { packed.clear() }

    val glass = LocalGlassBar.current

    @Composable
    fun HeaderRow() {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("理包", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            Text(
                "出门前逐项勾选，避免忘带作业",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(onClick = { header.resetTick++ }) { Text("重置") }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (items.isEmpty()) {
            // 玻璃模式标题画在雾带上方（MainActivity），这里只放提示
            Column(Modifier.fillMaxSize().padding(16.dp).topFadePadding()) {
                if (!glass) HeaderRow()
                Spacer(Modifier.height(24.dp))
                Text("暂无作业。\n先到「设置」页填 API Key，再到「记录」页注入消息测试。", lineHeight = 22.sp)
            }
        } else if (glass) {
            // 玻璃模式：标题固定在雾带上方；顶部垫雾带高度
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(top = TOP_FADE, bottom = glassTailPadding().calculateBottomPadding())
            ) {
                items(items, key = { it.id }) { hw ->
                    BagCard(hw, packed[hw.id] == true) { on ->
                        if (on) packed[hw.id] = true else packed.remove(hw.id)
                    }
                }
                item {
                    Text(
                        "勾选不保存：重置或离开本页后自动清零",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                    )
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                HeaderRow()
                Spacer(Modifier.height(12.dp))
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = glassTailPadding()
                ) {
                    items(items, key = { it.id }) { hw ->
                        BagCard(hw, packed[hw.id] == true) { on ->
                            if (on) packed[hw.id] = true else packed.remove(hw.id)
                        }
                    }
                    item {
                        Text(
                            "勾选不保存：重置或离开本页后自动清零",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

/** 理包卡片：与主页作业卡同款布局（科目标签 + 内容 + 右侧勾选框），勾选后划线置灰 */
@Composable
private fun BagCard(hw: HomeworkItem, packed: Boolean, onToggle: (Boolean) -> Unit) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (packed) MaterialTheme.colorScheme.surfaceVariant
            else MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Text(hw.subject, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), fontSize = 13.sp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    hw.task,
                    fontWeight = FontWeight.Medium, fontSize = 16.sp,
                    textDecoration = if (packed) TextDecoration.LineThrough else null,
                    color = if (packed) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface
                )
                hw.detail?.let {
                    Spacer(Modifier.height(2.dp))
                    Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Checkbox(checked = packed, onCheckedChange = onToggle)
        }
    }
}

/* ---------- 记录页：当天监听到的原始消息（可编辑）+ 注入测试 ---------- */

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

    val glass = LocalGlassBar.current
    // 按群分组，组间保持最新消息在前；组内按时间正序，符合聊天阅读习惯
    val byGroup = remember(messages) {
        messages.groupBy { it.groupKey }.map { (key, msgs) ->
            key to msgs.sortedBy { it.postTime }
        }
    }
    val groupCount = messages.map { it.groupKey }.distinct().size

    @Composable
    fun Header() {
        Column {
            Text("消息记录", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(
                "今天共收到 ${messages.size} 条消息，来自 $groupCount 个群",
                fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // 列表主体（两种布局共用）：空提示 / 群卡片 / 注入测试区块
    val listContent: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        if (messages.isEmpty()) {
            item {
                Text(
                    "今天还没有收到任何消息。\n确认已授予「通知使用权」，且有群消息进来。\n也可在下方「注入测试」手动补几条消息体验流程。",
                    lineHeight = 22.sp
                )
            }
        }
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
        // 原「调试」页内容移到这里：注入表单 + 最近抽取批次
        item { InjectionSection(context) }
    }

    if (glass) {
        // 玻璃模式：标题固定在雾带上方（MainActivity）；副标题随列表滚，顶部垫雾带高度
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = TOP_FADE, bottom = glassTailPadding().calculateBottomPadding())
        ) {
            item {
                Text(
                    "今天共收到 ${messages.size} 条消息，来自 $groupCount 个群",
                    fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            listContent()
        }
    } else {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Header()
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = glassTailPadding()
            ) {
                listContent()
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

/* ---------- 监听应用选择器：读取已安装应用，图标 + 名称勾选 ---------- */

/** 一个可勾选的已安装应用（图标在 IO 线程一次性转成 ImageBitmap，避免重组重复解码） */
private data class InstalledApp(
    val pkg: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.ImageBitmap,
)

/**
 * 已安装应用列表（带启动入口的用户应用，按名称排序）。
 * 在 IO 线程读 PackageManager，避免卡设置页首帧。
 */
@Composable
private fun rememberInstalledApps(context: Context): List<InstalledApp> {
    val apps = produceState<List<InstalledApp>>(emptyList(), Unit) {
        value = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
            resolved.map { ri ->
                val ai = ri.activityInfo.applicationInfo
                InstalledApp(
                    pkg = ai.packageName,
                    label = pm.getApplicationLabel(ai).toString(),
                    icon = ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap(),
                )
            }
                .distinctBy { it.pkg }
                .filter { it.pkg != context.packageName }
                .sortedBy { it.label }
        }
    }
    return apps.value
}

/**
 * 监听应用选择器。
 * - 存储沿用 Prefs.listenPackages（包名集合），setListenPackages 为覆盖式写入
 * - 列表来自系统已安装应用，带图标与名称；默认 QQ
 * - 已选集合为空时监听侧仍按默认（QQ/TIM）处理，这里显示时同样回退默认值
 */
@Composable
fun AppPicker(selected: Set<String>, onChange: (Set<String>) -> Unit) {
    val context = LocalContext.current
    val apps = rememberInstalledApps(context)
    var expanded by remember { mutableStateOf(false) }
    // 已选中但不在已安装列表（如已卸载）的包名：追加在末尾，保证不丢选择
    val extra = selected.filter { pkg -> apps.none { it.pkg == pkg } }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { expanded = !expanded }) {
            Text(if (expanded) "收起应用列表" else "选择应用（已选 ${selected.size} 个）")
        }
        if (expanded) {
            if (apps.isEmpty()) {
                Text("正在读取应用列表…", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // 已选置顶
            val ordered = apps.sortedByDescending { it.pkg in selected }
            ordered.forEach { app ->
                val checked = app.pkg in selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .clickable {
                            onChange(if (checked) selected - app.pkg else selected + app.pkg)
                        }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    androidx.compose.foundation.Image(
                        bitmap = app.icon,
                        contentDescription = app.label,
                        modifier = Modifier.size(32.dp)
                    )
                    Text(app.label, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Checkbox(checked = checked, onCheckedChange = null)
                }
            }
            extra.forEach { pkg ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                        .clickable { onChange(selected - pkg) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(pkg, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Checkbox(checked = true, onCheckedChange = null)
                }
            }
            Text(
                "选择后点「保存」生效。",
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
