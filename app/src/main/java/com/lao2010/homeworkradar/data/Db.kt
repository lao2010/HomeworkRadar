package com.lao2010.homeworkradar.data

import android.content.Context
import androidx.room.*
import com.lao2010.homeworkradar.net.GlmClient
import kotlinx.coroutines.flow.Flow

/* ---------- 实体 ---------- */

@Entity(
    tableName = "raw_message",
    indices = [Index(value = ["contentHash"], unique = true)]
)
data class RawMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupKey: String,
    val groupName: String,
    val sender: String,
    val content: String,
    val postTime: Long,
    val contentHash: String,
)

@Entity(tableName = "extraction_batch")
data class ExtractionBatch(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupKey: String,
    val groupName: String,
    val status: String, // RUNNING / DONE / FAILED
    val messageCount: Int,
    val createdAt: Long,
    val finishedAt: Long? = null,
    val error: String? = null,
    val responseRaw: String? = null,
)

@Entity(tableName = "homework_item")
data class HomeworkItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val groupKey: String,
    val subject: String,
    val kind: String = "daily",          // daily / weekend / holiday / longterm
    val task: String,
    val detail: String? = null,
    val deadline: String? = null,        // "YYYY-MM-DD HH:mm"
    val deadlineRaw: String? = null,
    val sourceGroup: String,
    val confidence: Float,
    val done: Boolean = false,           // AI 判定的完成状态
    val quote: String? = null,
    val confirmed: Boolean = false,
    val messageDate: String,             // 所属日期（全量重整按 天+群 整体替换）
    val createdAt: Long,
)

/* ---------- DAO ---------- */

@Dao
interface HomeworkDao {

    // 去重落库：相同 hash 直接忽略（通知重发场景）
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(msg: RawMessage): Long

    @Query("SELECT * FROM raw_message WHERE id = :id")
    suspend fun messageById(id: Long): RawMessage?

    @Update
    suspend fun updateMessage(msg: RawMessage)

    @Query("DELETE FROM raw_message WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("SELECT DISTINCT groupKey FROM raw_message WHERE postTime >= :startOfDay")
    suspend fun todayGroups(startOfDay: Long): List<String>

    /** 历史上出现过的全部群 key（合并整理按 source_group 路由用） */
    @Query("SELECT DISTINCT groupKey FROM raw_message")
    suspend fun allGroups(): List<String>

    @Query("SELECT * FROM raw_message WHERE groupKey = :groupKey AND postTime >= :startOfDay ORDER BY postTime")
    suspend fun todayMessages(groupKey: String, startOfDay: Long): List<RawMessage>

    /** 当天全部原始消息（记录页用），新消息在前 */
    @Query("SELECT * FROM raw_message WHERE postTime >= :startOfDay ORDER BY postTime DESC")
    fun todayMessagesFlow(startOfDay: Long): Flow<List<RawMessage>>

    /** 该群今天最新一条消息的自增 id（待整理变量用 id 做游标，规避同秒消息与时钟漂移） */
    @Query("SELECT MAX(id) FROM raw_message WHERE groupKey = :groupKey AND postTime >= :startOfDay")
    suspend fun latestId(groupKey: String, startOfDay: Long): Long?

    @Query("SELECT groupName FROM raw_message WHERE groupKey = :groupKey ORDER BY postTime DESC LIMIT 1")
    suspend fun groupNameOf(groupKey: String): String?

    @Insert
    suspend fun insertBatch(batch: ExtractionBatch): Long

    @Query("UPDATE extraction_batch SET status = :status, finishedAt = :finishedAt, error = :error, responseRaw = :responseRaw WHERE id = :id")
    suspend fun finishBatch(id: Long, status: String, finishedAt: Long, error: String?, responseRaw: String?)

    /** 最近 5 次抽取记录（注入记录只保留最近 5 条） */
    @Query("SELECT * FROM extraction_batch ORDER BY createdAt DESC LIMIT 5")
    fun recentBatches(): Flow<List<ExtractionBatch>>

    /** 清理旧批次，库内只留最近 5 条 */
    @Query("DELETE FROM extraction_batch WHERE id NOT IN (SELECT id FROM extraction_batch ORDER BY createdAt DESC LIMIT 5)")
    suspend fun pruneBatches()

    @Query("SELECT * FROM homework_item WHERE groupKey = :groupKey AND messageDate = :date")
    suspend fun homeworkForDay(groupKey: String, date: String): List<HomeworkItem>

    @Query("DELETE FROM homework_item WHERE groupKey = :groupKey AND messageDate = :date AND kind = 'daily'")
    suspend fun deleteHomeworkForDay(groupKey: String, date: String)

    /** 每日凌晨清理：删除已完成且已过期的条目（过期 daily / 截止时间已过的已完成条目），未完成与已确认的不动 */
    @Query("DELETE FROM homework_item WHERE done = 1 AND confirmed = 0 AND ((kind = 'daily' AND messageDate < :today) OR (deadline IS NOT NULL AND deadline < :today))")
    suspend fun purgeDoneExpired(today: String)

    /** 该群全部条目（手动重整时附给 AI 的历史清单） */
    @Query("SELECT * FROM homework_item WHERE groupKey = :groupKey")
    suspend fun allHomeworkOf(groupKey: String): List<HomeworkItem>

    @Insert
    suspend fun insertHomework(items: List<HomeworkItem>)

    @Query("SELECT * FROM homework_item ORDER BY confirmed ASC, deadline IS NULL, deadline ASC, createdAt DESC")
    fun allHomework(): Flow<List<HomeworkItem>>

    @Query("UPDATE homework_item SET confirmed = :confirmed WHERE id = :id")
    suspend fun setConfirmed(id: Long, confirmed: Boolean)

    @Query("UPDATE homework_item SET done = :done WHERE id = :id")
    suspend fun setDone(id: Long, done: Boolean)

    @Query("DELETE FROM homework_item WHERE id = :id")
    suspend fun deleteHomework(id: Long)

    /** 常驻通知仪表盘：作业总数 / 已完成数（无作业时 UI 显示 100%） */
    @Query("SELECT COUNT(*) FROM homework_item")
    suspend fun homeworkCount(): Int

    /** 已完成 = 用户勾选（confirmed）或 AI 判定已完成（done）——只看 done 会漏掉用户手动勾的条目 */
    @Query("SELECT COUNT(*) FROM homework_item WHERE confirmed = 1 OR done = 1")
    suspend fun homeworkDoneCount(): Int
}

/* ---------- Database ---------- */

@Database(
    entities = [RawMessage::class, ExtractionBatch::class, HomeworkItem::class],
    version = 4,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): HomeworkDao
}

/* ---------- 单例容器 ---------- */

object AppContainer {
    @Volatile private var db: AppDatabase? = null

    fun database(context: Context): AppDatabase =
        db ?: synchronized(this) {
            db ?: Room.databaseBuilder(
                context.applicationContext, AppDatabase::class.java, "homework_radar.db"
            )
                // 开发期：schema 变更直接重建（v0.x 数据不值得迁移）
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build().also { db = it }
        }
}

/* ---------- 简单配置存取 ---------- */

object Prefs {
    private fun sp(context: Context) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun apiKey(context: Context) = sp(context).getString("api_key", "") ?: ""
    fun setApiKey(context: Context, v: String) = sp(context).edit().putString("api_key", v).apply()

    /** 主题色（ARGB），-1 = 跟随系统默认 */
    fun themeColor(context: Context) = sp(context).getInt("theme_color", -1)
    fun setThemeColor(context: Context, v: Int) = sp(context).edit().putInt("theme_color", v).apply()

    /** 液态玻璃底栏，默认关闭 */
    fun liquidGlass(context: Context) = sp(context).getBoolean("liquid_glass", false)
    fun setLiquidGlass(context: Context, v: Boolean) =
        sp(context).edit().putBoolean("liquid_glass", v).apply()

    /** 首次运行设置向导是否已完成 */
    fun onboardingDone(context: Context) = sp(context).getBoolean("onboarding_done", false)
    fun setOnboardingDone(context: Context, v: Boolean) =
        sp(context).edit().putBoolean("onboarding_done", v).apply()

    fun model(context: Context) =
        sp(context).getString("model", GlmClient.DEFAULT_MODEL) ?: GlmClient.DEFAULT_MODEL
    fun setModel(context: Context, v: String) = sp(context).edit().putString("model", v).apply()

    /** 常用模型列表（下拉框与管理面板共用），始终保证当前 model 在列表里 */
    fun modelList(context: Context): Set<String> =
        (sp(context).getStringSet("model_list", null) ?: setOf(GlmClient.DEFAULT_MODEL)) +
            if (model(context).isNotBlank()) setOf(model(context)) else emptySet()
    fun setModelList(context: Context, v: Set<String>) =
        sp(context).edit().putStringSet("model_list", v.filter { it.isNotBlank() }.toSet()).apply()

    /** 接口地址，默认智谱 OpenAI 兼容接口 */
    fun baseUrl(context: Context) =
        sp(context).getString("base_url", GlmClient.DEFAULT_BASE_URL) ?: GlmClient.DEFAULT_BASE_URL
    fun setBaseUrl(context: Context, v: String) =
        sp(context).edit().putString("base_url", v).apply()

    fun lastNotifyTime(context: Context) = sp(context).getLong("last_notify_time", 0L)
    fun setLastNotifyTime(context: Context, v: Long) = sp(context).edit().putLong("last_notify_time", v).apply()

    /** 监听哪些聊天应用的通知（包名集合），默认 QQ/TIM；设置页可改 */
    val defaultListenPackages = setOf("com.tencent.mobileqq", "com.tencent.tim")
    fun listenPackages(context: Context): Set<String> =
        sp(context).getStringSet("listen_packages", null)?.filter { it.isNotBlank() }?.toSet()
            ?.ifEmpty { defaultListenPackages } ?: defaultListenPackages
    fun setListenPackages(context: Context, pkgs: Set<String>) =
        sp(context).edit().putStringSet("listen_packages", pkgs).apply()

    /** 后台轮询间隔（秒，亮屏）：默认 3，设置页可调（建议别动） */
    fun pollSeconds(context: Context) = sp(context).getInt("poll_seconds", 3).coerceIn(1, 60)
    fun setPollSeconds(context: Context, v: Int) = sp(context).edit().putInt("poll_seconds", v.coerceIn(1, 60)).apply()

    /** 常驻通知刷新间隔（秒，亮屏）：默认 1，设置页可调（建议别动） */
    fun tickerSeconds(context: Context) = sp(context).getInt("ticker_seconds", 30).coerceIn(10, 60)
    fun lastCleanupDay(context: Context) = sp(context).getString("last_cleanup_day", "") ?: ""
    fun setLastCleanupDay(context: Context, v: String) = sp(context).edit().putString("last_cleanup_day", v).apply()
    fun setTickerSeconds(context: Context, v: Int) = sp(context).edit().putInt("ticker_seconds", v.coerceIn(1, 60)).apply()

    /** 用户自定义处理规则（追加到提示词末尾，优先级最高） */
    fun customRules(context: Context) = sp(context).getString("custom_rules", "") ?: ""
    fun setCustomRules(context: Context, v: String) = sp(context).edit().putString("custom_rules", v).apply()

    /** 每群已整理到的消息自增 id（待整理变量：新消息 id 高于此标记即置高） */
    fun extractedUpTo(context: Context, groupKey: String) =
        sp(context).getLong("cursor_$groupKey", 0L)

    fun setExtractedUpTo(context: Context, groupKey: String, v: Long) =
        sp(context).edit().putLong("cursor_$groupKey", v).apply()

    /** 液态玻璃：模糊半径（dp），默认 1.2，设置页滑杆可调（0=不模糊） */
    fun glassBlurDp(context: Context) = sp(context).getFloat("glass_blur_dp", 1.2f).coerceIn(0f, 12f)
    fun setGlassBlurDp(context: Context, v: Float) = sp(context).edit().putFloat("glass_blur_dp", v).apply()

    /** 液态玻璃：容器不透明度（0~0.30），默认 0.05，设置页滑杆可调 */
    fun glassContainerAlpha(context: Context) = sp(context).getFloat("glass_alpha", 0.05f).coerceIn(0f, 0.30f)
    fun setGlassContainerAlpha(context: Context, v: Float) = sp(context).edit().putFloat("glass_alpha", v).apply()
}
