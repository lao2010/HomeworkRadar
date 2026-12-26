package com.lao2010.homeworkradar.work

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.lao2010.homeworkradar.data.*
import com.lao2010.homeworkradar.net.GlmClient
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 全量重整核心逻辑。同一份实现服务三个入口：
 * 1. 3 秒轮询循环（RefreshLoop，按待整理变量触发）
 * 2. 手动「重新整理」按钮（Worker 即时触发，总是执行）
 * 3. 记录页的「注入测试」区块
 *
 * 语义：每次把该群【今天全部消息】发给 LLM，要求完整最终清单，替换式入库。
 * 已确认状态按 (subject, task) 匹配保留，其余条目以 LLM 最新输出为准。
 */
object HomeworkRefresher {

    private const val TAG = "ExtractWorker"
    private val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun startOfDayMillis(): Long =
        LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    data class Summary(val groupKey: String, val groupName: String, val ok: Boolean, val detail: String)

    /** 重整单个群。返回摘要；无新消息且 isManual=false 时直接跳过。 */
    suspend fun refreshGroup(
        context: Context,
        groupKey: String,
        isManual: Boolean,
    ): Summary {
        val ctx = context.applicationContext
        val dao = AppContainer.database(ctx).dao()
        val groupName = dao.groupNameOf(groupKey) ?: groupKey
        val start = startOfDayMillis()

        val messages = dao.todayMessages(groupKey, start)
        if (messages.isEmpty()) {
            return Summary(groupKey, groupName, true, "今天没有消息")
        }

        val latest = messages.maxOf { it.id } // 快照里最大消息 id，作为新的已整理标记
        if (!isManual && latest <= Prefs.extractedUpTo(ctx, groupKey)) {
            return Summary(groupKey, groupName, true, "无新消息，跳过")
        }

        val apiKey = Prefs.apiKey(ctx)
        if (apiKey.isBlank()) {
            return Summary(groupKey, groupName, false, "未配置 API Key（设置页填写后重试）")
        }

        val batchId = dao.insertBatch(
            ExtractionBatch(
                groupKey = groupKey, groupName = groupName,
                status = "RUNNING", messageCount = messages.size, createdAt = System.currentTimeMillis(),
            )
        )

        val lines = joinedLines(messages)
        Log.i(TAG, "批次#$batchId [$groupName] 全量重整，共 ${messages.size} 条消息:")
        lines.forEach { Log.d(TAG, "  $it") }

        val baseDate = LocalDate.now()
        val systemPrompt = Prompt.system(baseDate, Prefs.customRules(ctx))
        // 手动重整：把用户未删除的全部历史条目一并发给 AI，让它判断去留并标注完成状态
        val priorAll = if (isManual) dao.allHomeworkOf(groupKey) else emptyList()
        val existingLines = if (isManual) priorAll.map {
            buildString {
                append("- ")
                append(if (it.done) "✅已完成" else "未完成")
                append(" · ").append(it.subject)
                append(" · ").append(it.task)
                it.deadline?.let { d -> append(" · 截止 ").append(d) }
                it.detail?.let { d -> append(" · ").append(d) }
            }
        } else emptyList()
        val userPrompt = Prompt.user(groupName, lines, existingLines)

        // 第一次：JSON 模式 + 关闭深度思考（快且稳）；失败则开思考、关 json_mode 重试
        var call = GlmClient.chat(apiKey, Prefs.model(ctx), systemPrompt, userPrompt,
            baseUrl = Prefs.baseUrl(ctx))
        if (!call.ok) {
            call = GlmClient.chat(apiKey, Prefs.model(ctx), systemPrompt, userPrompt,
                thinkingEnabled = true, useJsonMode = false, baseUrl = Prefs.baseUrl(ctx))
        }

        if (!call.ok) {
            val err = call.error ?: "unknown"
            Log.e(TAG, "批次#$batchId 调用失败: $err")
            dao.finishBatch(batchId, "FAILED", System.currentTimeMillis(), err, null)
            return Summary(groupKey, groupName, false, "API 调用失败: $err")
        }

        val raw = call.content ?: ""
        return try {
            val items = ExtractParser.parse(raw)
            val dateStr = baseDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
            applyItems(ctx, groupKey, groupName, items, dateStr, purgeHistory = isManual)
            Prefs.setExtractedUpTo(ctx, groupKey, latest)
            dao.finishBatch(batchId, "DONE", System.currentTimeMillis(), null, raw)
            dao.pruneBatches()
            Log.i(TAG, "批次#$batchId 完成，清单 ${items.size} 条作业")
            Summary(groupKey, groupName, true, "清单 ${items.size} 条作业（来自 ${messages.size} 条消息）")
        } catch (e: Exception) {
            Log.e(TAG, "批次#$batchId JSON 解析失败，原文已存批次记录", e)
            dao.finishBatch(batchId, "FAILED", System.currentTimeMillis(),
                "JSON解析失败: ${e.message}", raw)
            dao.pruneBatches()
            Summary(groupKey, groupName, false, "解析失败（原文已存批次记录，可手动重试）")
        }
    }

    /**
     * 手动整理 · 第一步：拼出给外部 AI 的完整提示词（系统提示 + 该群今天全部消息 + 历史清单）。
     * 返回 (系统提示, 用户消息)；该群今天无消息时返回 null。
     */
    suspend fun buildManualPrompt(context: Context, groupKey: String): Pair<String, String>? {
        val ctx = context.applicationContext
        val dao = AppContainer.database(ctx).dao()
        val groupName = dao.groupNameOf(groupKey) ?: groupKey
        val messages = dao.todayMessages(groupKey, startOfDayMillis())
        if (messages.isEmpty()) return null
        val baseDate = LocalDate.now()
        val existingLines = dao.allHomeworkOf(groupKey).map {
            buildString {
                append("- ")
                append(if (it.done) "✅已完成" else "未完成")
                append(" · ").append(it.subject)
                append(" · ").append(it.task)
                it.deadline?.let { d -> append(" · 截止 ").append(d) }
                it.detail?.let { d -> append(" · ").append(d) }
            }
        }
        val system = Prompt.system(baseDate, Prefs.customRules(ctx))
        val user = Prompt.user(groupName, joinedLines(messages), existingLines)
        return system to user
    }

    /**
     * 手动整理 · 第二步：把外部 AI 的输出解析并入库（与自动重整同一套入库逻辑）。
     * 解析失败抛异常（调用方提示用户重试）；成功返回入库条数。
     */
    suspend fun applyManualResult(context: Context, groupKey: String, raw: String): Int {
        val ctx = context.applicationContext
        val dao = AppContainer.database(ctx).dao()
        val groupName = dao.groupNameOf(groupKey) ?: groupKey
        val items = ExtractParser.parse(raw)
        val dateStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        applyItems(ctx, groupKey, groupName, items, dateStr, purgeHistory = true)
        Prefs.setExtractedUpTo(ctx, groupKey, dao.latestId(groupKey, startOfDayMillis()) ?: 0L)
        return items.size
    }

    /**
     * 解析后的条目替换式入库（自动重整 / 手动整理共用）。
     * @param purgeHistory 手动整理=true：本次 AI 没有再给出的未确认旧条目一并删除（覆盖语义，issue #2）。
     *   自动整理=false：提示词不含历史清单，AI 没提不代表过期，只清当天 daily，特殊条目跨天留存。
     */
    private suspend fun applyItems(
        context: Context, groupKey: String, groupName: String,
        items: List<ExtractedItem>, dateStr: String,
        purgeHistory: Boolean,
    ) {
        val dao = AppContainer.database(context).dao()
        val db = AppContainer.database(context)
        db.withTransaction {
            // prior：用户未删除的全部历史条目（手动重整时也发给过 AI）
            val prior = dao.allHomeworkOf(groupKey)
            val confirmedKeys = prior.filter { it.confirmed && it.messageDate == dateStr }
                .map { it.subject to it.task }.toSet()
            dao.deleteHomeworkForDay(groupKey, dateStr) // 只清当天的 daily 条目

            val priorByKey = prior.associateBy { it.subject to it.task }
            dao.insertHomework(items.mapNotNull {
                val kind = it.kind
                val key = it.subject.ifBlank { groupName } to it.task
                val old = priorByKey[key]
                if (old != null && old.kind != "daily") {
                    // 特殊条目（周末/假期/长期）跨天留存：保留原记录，仅同步 AI 新判定的完成状态
                    if (old.done != it.done) dao.setDone(old.id, it.done)
                    return@mapNotNull null
                }
                // 当天条目 / 历史条目的今天版本：删旧插新（确认状态沿用）
                if (old != null) dao.deleteHomework(old.id)
                HomeworkItem(
                    groupKey = groupKey,
                    subject = key.first,
                    kind = kind,
                    task = it.task,
                    detail = it.detail,
                    deadline = it.deadline,
                    deadlineRaw = it.deadlineRaw,
                    sourceGroup = it.sourceGroup ?: groupName,
                    confidence = it.confidence.toFloat(),
                    done = it.done,
                    quote = it.quote,
                    confirmed = old?.confirmed == true || key in confirmedKeys,
                    messageDate = dateStr,
                    createdAt = System.currentTimeMillis(),
                )
            })

            // 覆盖语义收尾（issue #2）：手动整理时提示词带全量历史清单，AI 本次没再给出的
            // 未确认旧条目视为已过期（多为措辞变化后的旧特殊条目），删除，避免"追加不覆盖"。
            // 用户已确认的条目永远保留。
            if (purgeHistory) {
                val newKeys = items.map { it.subject.ifBlank { groupName } to it.task }.toSet()
                prior.forEach { old ->
                    if (!old.confirmed && (old.subject to old.task) !in newKeys) {
                        dao.deleteHomework(old.id)
                    }
                }
            }
        }
    }

    /** 重整今天有消息的所有群。 */
    suspend fun refreshAll(context: Context, isManual: Boolean): List<Summary> {
        val dao = AppContainer.database(context.applicationContext).dao()
        return dao.todayGroups(startOfDayMillis()).map {
            refreshGroup(context, it, isManual)
        }
    }

    /**
     * 全群合并整理：把今天所有（有新消息的）群的消息合并进【一次】AI 调用，
     * 输出一份完整清单后按 source_group 路由回各群入库。自动轮询与手动整理共用。
     */
    suspend fun refreshAllCombined(context: Context, isManual: Boolean): List<Summary> {
        val ctx = context.applicationContext
        val dao = AppContainer.database(ctx).dao()
        val start = startOfDayMillis()

        // 参与本次整理的群：自动=有新消息的群；手动=今天有消息的全部群
        val targets = dao.todayGroups(start).filter { key ->
            val latest = dao.latestId(key, start) ?: 0L
            isManual || latest > Prefs.extractedUpTo(ctx, key)
        }
        val withMessages = targets.filter { dao.todayMessages(it, start).isNotEmpty() }
        if (withMessages.isEmpty()) return listOf(Summary("*", "全部群", true, "没有需要整理的消息"))

        val apiKey = Prefs.apiKey(ctx)
        if (apiKey.isBlank()) {
            return withMessages.map { Summary(it, dao.groupNameOf(it) ?: it, false, "未配置 API Key（设置页填写后重试）") }
        }

        val batchId = dao.insertBatch(
            ExtractionBatch(
                groupKey = "*", groupName = "全部群(${withMessages.size})",
                status = "RUNNING", messageCount = 0, createdAt = System.currentTimeMillis(),
            )
        )

        val baseDate = LocalDate.now()
        val systemPrompt = Prompt.systemAll(baseDate, Prefs.customRules(ctx))
        val userPrompt = buildManualPromptBody(ctx, withMessages, existingAll = isManual)

        var call = GlmClient.chat(apiKey, Prefs.model(ctx), systemPrompt, userPrompt,
            baseUrl = Prefs.baseUrl(ctx))
        if (!call.ok) {
            call = GlmClient.chat(apiKey, Prefs.model(ctx), systemPrompt, userPrompt,
                thinkingEnabled = true, useJsonMode = false, baseUrl = Prefs.baseUrl(ctx))
        }
        if (!call.ok) {
            val err = call.error ?: "unknown"
            Log.e(TAG, "批次#$batchId 合并整理调用失败: $err")
            dao.finishBatch(batchId, "FAILED", System.currentTimeMillis(), err, null)
            return withMessages.map { Summary(it, dao.groupNameOf(it) ?: it, false, "API 调用失败: $err") }
        }

        val raw = call.content ?: ""
        return try {
            val items = ExtractParser.parse(raw)
            val routed = routeItems(ctx, items)
            var total = 0
            val perGroup = mutableListOf<Summary>()
            // 手动整理对全部参与群对账，AI 没提的群视为无作业清空
            for (key in withMessages) {
                val list = routed[key] ?: emptyList()
                val name = dao.groupNameOf(key) ?: key
                applyItems(ctx, key, name, list, baseDate.format(DateTimeFormatter.ISO_LOCAL_DATE), purgeHistory = isManual)
                Prefs.setExtractedUpTo(ctx, key, dao.latestId(key, start) ?: 0L)
                total += list.size
                perGroup.add(Summary(key, name, true, "清单 ${list.size} 条"))
            }
            dao.finishBatch(batchId, "DONE", System.currentTimeMillis(), null, raw)
            dao.pruneBatches()
            Log.i(TAG, "批次#$batchId 合并整理完成，共 ${items.size} 条作业，覆盖 ${routed.size} 个群")
            listOf(Summary("*", "全部群", true, "一次调用完成：$total 条作业，来自 ${withMessages.size} 个群"))
        } catch (e: Exception) {
            Log.e(TAG, "批次#$batchId 合并整理 JSON 解析失败", e)
            dao.finishBatch(batchId, "FAILED", System.currentTimeMillis(),
                "JSON解析失败: ${e.message}", raw)
            dao.pruneBatches()
            withMessages.map { Summary(it, dao.groupNameOf(it) ?: it, false, "解析失败（原文已存批次记录，可手动重试）") }
        }
    }

    /**
     * 合并整理的 user 提示词正文（手动整理弹窗也用它生成复制文本）。
     * existingAll=true 时把所有参与群的历史清单一并附上。
     */
    suspend fun buildManualPromptBody(context: Context, groupKeys: List<String>, existingAll: Boolean): String {
        val ctx = context.applicationContext
        val dao = AppContainer.database(ctx).dao()
        val lines = mutableListOf<String>()
        val existing = mutableListOf<String>()
        for (key in groupKeys) {
            val msgs = dao.todayMessages(key, startOfDayMillis())
            lines += joinedLines(msgs)
            if (existingAll) dao.allHomeworkOf(key).forEach {
                existing.add(buildString {
                    append("- ")
                    append(if (it.done) "✅已完成" else "未完成")
                    append(" · ").append(it.subject)
                    append(" · ").append(it.task)
                    it.deadline?.let { d -> append(" · 截止 ").append(d) }
                    it.detail?.let { d -> append(" · ").append(d) }
                })
            }
        }
        return Prompt.userAll(lines, existing)
    }

    /** 手动整理 · 生成合并提示词（今天所有有消息的群一次整理） */
    suspend fun buildManualPromptAll(context: Context): Pair<String, String>? {
        val ctx = context.applicationContext
        val dao = AppContainer.database(ctx).dao()
        val groups = dao.todayGroups(startOfDayMillis()).filter { dao.todayMessages(it, startOfDayMillis()).isNotEmpty() }
        if (groups.isEmpty()) return null
        return Prompt.systemAll(LocalDate.now(), Prefs.customRules(ctx)) to
            buildManualPromptBody(ctx, groups, existingAll = true)
    }

    /** 手动整理 · 解析外部 AI 输出（全群合并），按 source_group 路由入库 */
    suspend fun applyManualResultAll(context: Context, raw: String): Int {
        val ctx = context.applicationContext
        val items = ExtractParser.parse(raw)
        val routed = routeItems(ctx, items)
        val dao = AppContainer.database(ctx).dao()
        val dateStr = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)
        // 对参与整理的全部群对账（提示词就是按这些群生成的）：
        // AI 没有输出条目的群 = 该群无作业，也要走一遍入库清空旧条目
        // （bug：只遍历 routed，强制贴"无作业"时 routed 为空，旧条目一条不删）
        val groups = dao.todayGroups(startOfDayMillis())
            .filter { dao.todayMessages(it, startOfDayMillis()).isNotEmpty() }
        for (key in groups) {
            val name = dao.groupNameOf(key) ?: key
            applyItems(ctx, key, name, routed[key] ?: emptyList(), dateStr, purgeHistory = true)
            Prefs.setExtractedUpTo(ctx, key, dao.latestId(key, startOfDayMillis()) ?: 0L)
        }
        return items.size
    }

    /** 把模型输出按 source_group 路由回各群 key；认不出时落到唯一群/第一个群兜底 */
    private suspend fun routeItems(context: Context, items: List<ExtractedItem>): Map<String, List<ExtractedItem>> {
        val dao = AppContainer.database(context.applicationContext).dao()
        val keyByName = mutableMapOf<String, String>()
        dao.allGroups().forEach { key ->
            keyByName[normalizeName(dao.groupNameOf(key) ?: key)] = key
        }
        val keys = keyByName.values.toSet()
        return items.groupBy { item ->
            val sg = normalizeName(item.sourceGroup.orEmpty())
            keyByName[sg]
                ?: keys.firstOrNull { val n = normalizeName(dao.groupNameOf(it) ?: it); n == sg || n.contains(sg) || sg.contains(n) }
                ?: keys.first() // 兜底：全部丢给第一个群，宁可错放不丢数据
        }
    }

    private fun normalizeName(n: String) = n.replace(Regex("\\s+"), "").trim()

    /** 长消息分段拼接：同一发送者、间隔 <10 秒的紧邻消息视为 QQ 分段，直接拼接。 */
    private fun joinedLines(messages: List<RawMessage>): List<String> {
        val lines = mutableListOf<String>()
        var i = 0
        while (i < messages.size) {
            val m = messages[i]
            val sb = StringBuilder(m.content)
            var j = i + 1
            while (j < messages.size &&
                messages[j].sender == m.sender &&
                messages[j].postTime - messages[j - 1].postTime < 10_000L
            ) {
                sb.append(messages[j].content)
                j++
            }
            val time = Instant.ofEpochMilli(m.postTime).atZone(ZoneId.systemDefault())
            lines.add("【${m.groupName}】${time.format(fmt)} ${m.sender}: $sb")
            i = j
        }
        return lines
    }
}
