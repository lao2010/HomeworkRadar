package com.lao2010.homeworkradar.work

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * 后台重整 Worker。
 * input 有 groupKey → 只重整该群；没有 → 重整今天有消息的所有群。
 * isManual 由 input 区分：手动触发不节流、不受新消息标记限制。
 */
class ExtractWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_GROUP = "groupKey"
        const val KEY_MANUAL = "manual"
    }

    override suspend fun doWork(): Result {
        val groupKey = inputData.getString(KEY_GROUP)
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        val summaries = if (groupKey != null) {
            listOf(HomeworkRefresher.refreshGroup(applicationContext, groupKey, manual))
        } else {
            HomeworkRefresher.refreshAll(applicationContext, manual)
        }
        summaries.forEach { s ->
            if (!s.ok) Log.w("ExtractWorker", "重整失败 [${s.groupName}]: ${s.detail}")
        }
        return Result.success() // 业务失败已记录在批次表，不靠 WorkManager 重试堆叠
    }
}
