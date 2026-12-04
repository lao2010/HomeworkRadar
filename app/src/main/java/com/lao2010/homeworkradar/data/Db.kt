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
    val task: String,
    val detail: String? = null,
    val deadline: String? = null,        // "YYYY-MM-DD HH:mm"
    val deadlineRaw: String? = null,
    val sourceGroup: String,
    val confidence: Float,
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

    @Query("SELECT * FROM raw_message WHERE groupKey = :groupKey AND postTime >= :startOfDay ORDER BY postTime")
    suspend fun todayMessages(groupKey: String, startOfDay: Long): List<RawMessage>

    /** 当天全部原始消息（记录页用），新消息在前 */
    @Query("SELECT * FROM raw_message WHERE postTime >= :startOfDay ORDER BY postTime DESC")
    fun todayMessagesFlow(startOfDay: Long): Flow<List<RawMessage>>

    @Query("SELECT MAX(postTime) FROM raw_message WHERE groupKey = :groupKey AND postTime >= :startOfDay")
    suspend fun latestPostTime(groupKey: String, startOfDay: Long): Long?

    @Query("SELECT groupName FROM raw_message WHERE groupKey = :groupKey ORDER BY postTime DESC LIMIT 1")
    suspend fun groupNameOf(groupKey: String): String?

    @Insert
    suspend fun insertBatch(batch: ExtractionBatch): Long

    @Query("UPDATE extraction_batch SET status = :status, finishedAt = :finishedAt, error = :error, responseRaw = :responseRaw WHERE id = :id")
    suspend fun finishBatch(id: Long, status: String, finishedAt: Long, error: String?, responseRaw: String?)

    @Query("SELECT * FROM extraction_batch ORDER BY createdAt DESC LIMIT 20")
    fun recentBatches(): Flow<List<ExtractionBatch>>

    @Query("SELECT * FROM homework_item WHERE groupKey = :groupKey AND messageDate = :date")
    suspend fun homeworkForDay(groupKey: String, date: String): List<HomeworkItem>

    @Query("DELETE FROM homework_item WHERE groupKey = :groupKey AND messageDate = :date")
    suspend fun deleteHomeworkForDay(groupKey: String, date: String)

    @Insert
    suspend fun insertHomework(items: List<HomeworkItem>)

    @Query("SELECT * FROM homework_item ORDER BY confirmed ASC, deadline IS NULL, deadline ASC, createdAt DESC")
    fun allHomework(): Flow<List<HomeworkItem>>

    @Query("UPDATE homework_item SET confirmed = :confirmed WHERE id = :id")
    suspend fun setConfirmed(id: Long, confirmed: Boolean)

    @Query("DELETE FROM homework_item WHERE id = :id")
    suspend fun deleteHomework(id: Long)
}

/* ---------- Database ---------- */

@Database(
    entities = [RawMessage::class, ExtractionBatch::class, HomeworkItem::class],
    version = 2,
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

    fun model(context: Context) =
        sp(context).getString("model", GlmClient.DEFAULT_MODEL) ?: GlmClient.DEFAULT_MODEL
    fun setModel(context: Context, v: String) = sp(context).edit().putString("model", v).apply()

    /** 接口地址，默认智谱 OpenAI 兼容接口 */
    fun baseUrl(context: Context) =
        sp(context).getString("base_url", GlmClient.DEFAULT_BASE_URL) ?: GlmClient.DEFAULT_BASE_URL
    fun setBaseUrl(context: Context, v: String) =
        sp(context).edit().putString("base_url", v).apply()

    fun lastNotifyTime(context: Context) = sp(context).getLong("last_notify_time", 0L)
    fun setLastNotifyTime(context: Context, v: Long) = sp(context).edit().putLong("last_notify_time", v).apply()

    /** 用户自定义处理规则（追加到提示词末尾，优先级最高） */
    fun customRules(context: Context) = sp(context).getString("custom_rules", "") ?: ""
    fun setCustomRules(context: Context, v: String) = sp(context).edit().putString("custom_rules", v).apply()

    /** 每群已重整到的消息时间戳（全量重整的新消息检测标记） */
    fun extractedUpTo(context: Context, groupKey: String) =
        sp(context).getLong("up_to_$groupKey", 0L)

    fun setExtractedUpTo(context: Context, groupKey: String, v: Long) =
        sp(context).edit().putLong("up_to_$groupKey", v).apply()
}
