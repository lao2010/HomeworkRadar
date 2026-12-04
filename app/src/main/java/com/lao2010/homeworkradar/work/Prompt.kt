package com.lao2010.homeworkradar.work

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 提示词 = 本项目核心资产。
 * 全量重整模式：每次给模型该群【今天全部消息】，要求输出完整最终清单。
 * 模型自己完成合并/修改/取消的终态归并，替换式入库。
 */
object Prompt {

    fun system(date: LocalDate, customRules: String? = null): String {
        val weekday = listOf(
            "星期一", "星期二", "星期三", "星期四", "星期五", "星期六", "星期日"
        )[date.dayOfWeek.value - 1]
        val today = date.format(DateTimeFormatter.ISO_LOCAL_DATE)
        val base = """
你是作业信息抽取助手。今天是 $today（$weekday）。下面是一个QQ群今天的全部消息。
请输出该群今天作业任务的【完整最终清单】——不是增量抽取，而是把当天所有布置、补充、修改、取消的消息归并成最终状态。
输出严格的 JSON 对象 {"items": [...]}；今天没有作业则输出 {"items": []}。每条作业包含：
- subject: 科目/课程名，无法判断时用群名
- task: 作业内容一句话概括（若当天发生过修改，给修改后的最终描述）
- detail: 具体要求细节（原文摘录合并，没有则 null）
- deadline: 统一为 "YYYY-MM-DD HH:mm"；只有日期默认 23:59；无法解析则 null，并把原文表述写进 deadline_raw
- deadline_raw: 原文中的时间表述（没有则 null）
- source_group: 来源群名
- confidence: 0到1之间的数字
- quote: 支撑判断的原文片段（可拼接多条相关消息）
规则：
1. 一条消息含多项作业要拆成多条
2. 同一科目当天多次消息（布置/补充要求/修改页码/推迟时间）必须合并为一条最终条目，以最新消息为准
3. 已明确取消的作业不要出现在清单里；明确说"不用做"的部分从 detail 中去掉
4. "上面说的""刚才那个"等指代必须结合全部消息判断，仍无法确定则 confidence ≤ 0.3
5. 相对日期（明天/下周一/本周五）必须按今天的日期 $today 换算成绝对日期
6. 只输出 JSON，不要任何解释
""".trim()

        val rules = customRules?.trim().takeUnless { it.isNullOrEmpty() }
        return if (rules != null) {
            base + "\n\n用户自定义规则（必须遵守，优先级最高）：\n" + rules
        } else {
            base
        }
    }

    /** 消息行格式：【群名】yyyy-MM-dd HH:mm 发送者: 内容 */
    fun user(groupName: String, lines: List<String>): String = buildString {
        appendLine("群名：$groupName")
        appendLine("以下按时间顺序排列的该群今天全部消息（同一发送者紧邻的行可能是长消息分段，可拼接理解）：")
        appendLine()
        lines.forEach { appendLine(it) }
    }
}

@Serializable
data class ExtractedItem(
    val subject: String = "未知",
    val task: String = "",
    val detail: String? = null,
    val deadline: String? = null,
    @SerialName("deadline_raw") val deadlineRaw: String? = null,
    @SerialName("source_group") val sourceGroup: String? = null,
    val confidence: Double = 0.5,
    val quote: String? = null,
)

/** 模型输出解析：剥代码块围栏 → 兼容 {"items":[...]} 与裸数组两种形态 */
object ExtractParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(content: String): List<ExtractedItem> {
        var text = content.trim()
        // 剥 ```json ... ``` 围栏
        val fence = Regex("```(?:json)?\\s*([\\s\\S]*?)```").find(text)
        if (fence != null) text = fence.groupValues[1].trim()

        // 兼容对象包装：{"items": [...]}
        if (!text.startsWith("[")) {
            val arr = Regex("\"items\"\\s*:").find(text)
            if (arr != null) {
                val start = text.indexOf('[', arr.range.first)
                val end = text.lastIndexOf(']')
                if (start != -1 && end > start) text = text.substring(start, end + 1)
            }
        } else {
            val start = text.indexOf('[')
            val end = text.lastIndexOf(']')
            text = text.substring(start, end + 1)
        }
        if (!text.startsWith("[")) {
            throw IllegalArgumentException("输出中未找到 JSON 数组: ${content.take(200)}")
        }

        val items = json.decodeFromString<List<ExtractedItem>>(text)
        return items
            .filter { it.task.isNotBlank() }
            .map {
                it.copy(
                    confidence = it.confidence.coerceIn(0.0, 1.0),
                    deadline = normalizeDeadline(it.deadline),
                )
            }
    }

    private fun normalizeDeadline(raw: String?): String? {
        val v = raw?.trim().takeUnless { it.isNullOrEmpty() } ?: return null
        // 容忍常见变体：2026-12-03 / 2026/12/3 / 2026-12-03 21:30
        val datePart = Regex("(\\d{4})[-/年](\\d{1,2})[-/月](\\d{1,2})").find(v) ?: return null
        val timePart = Regex("(\\d{1,2}):(\\d{2})").find(v)?.value ?: "23:59"
        val (y, m, d) = datePart.destructured
        val mm = m.padStart(2, '0'); val dd = d.padStart(2, '0')
        val hh = timePart.substringBefore(':').padStart(2, '0')
        return "$y-$mm-$dd $hh:${timePart.substringAfter(':').padStart(2, '0')}"
    }
}
