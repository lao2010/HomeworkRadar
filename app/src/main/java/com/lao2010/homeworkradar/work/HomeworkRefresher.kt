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
 * 1. 3 秒轮询循环（RefreshLoop，带 15s 节流）
 * 2. 手动「重新整理」按钮（Worker 即时触发，不节流）
 * 3. 调试注入页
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

        val latest = messages.last().postTime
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
        val userPrompt = Prompt.user(groupName, lines)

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
            val db = AppContainer.database(ctx)
            db.withTransaction {
                // 替换式入库：按 (subject, task) 保留用户已确认状态
                val old = dao.homeworkForDay(groupKey, dateStr)
                val confirmedKeys = old.filter { it.confirmed }
                    .map { it.subject to it.task }.toSet()
                dao.deleteHomeworkForDay(groupKey, dateStr)
                dao.insertHomework(items.map {
                    HomeworkItem(
                        groupKey = groupKey,
                        subject = it.subject.ifBlank { groupName },
                        task = it.task,
                        detail = it.detail,
                        deadline = it.deadline,
                        deadlineRaw = it.deadlineRaw,
                        sourceGroup = it.sourceGroup ?: groupName,
                        confidence = it.confidence.toFloat(),
                        quote = it.quote,
                        confirmed = (it.subject.ifBlank { groupName } to it.task) in confirmedKeys,
                        messageDate = dateStr,
                        createdAt = System.currentTimeMillis(),
                    )
                })
            }
            Prefs.setExtractedUpTo(ctx, groupKey, latest)
            dao.finishBatch(batchId, "DONE", System.currentTimeMillis(), null, raw)
            Log.i(TAG, "批次#$batchId 完成，清单 ${items.size} 条作业")
            Summary(groupKey, groupName, true, "清单 ${items.size} 条作业（来自 ${messages.size} 条消息）")
        } catch (e: Exception) {
            Log.e(TAG, "批次#$batchId JSON 解析失败，原文已存批次记录", e)
            dao.finishBatch(batchId, "FAILED", System.currentTimeMillis(),
                "JSON解析失败: ${e.message}", raw)
            Summary(groupKey, groupName, false, "解析失败（原文已存批次记录，可手动重试）")
        }
    }

    /** 重整今天有消息的所有群。 */
    suspend fun refreshAll(context: Context, isManual: Boolean): List<Summary> {
        val dao = AppContainer.database(context.applicationContext).dao()
        return dao.todayGroups(startOfDayMillis()).map {
            refreshGroup(context, it, isManual)
        }
    }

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
