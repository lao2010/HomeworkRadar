package com.lao2010.homeworkradar.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * GLM（OpenAI 兼容接口）客户端。零第三方网络依赖，HttpURLConnection 直连。
 * 抽取任务参数：temperature 0.1，默认关闭深度思考（省时延）。
 */
object GlmClient {

    /** 默认接口地址 / 默认模型：设置页默认值与帮助页展示共用这一份 */
    const val DEFAULT_BASE_URL = "https://open.bigmodel.cn/api/paas/v4/"
    const val DEFAULT_MODEL = "glm-4.7-flash"

    private const val CONNECT_TIMEOUT = 15_000
    /** 非流式请求服务器生成完才回包，readTimeout 即生成总时长上限：输出超 3 分钟自动停止 */
    private const val READ_TIMEOUT = 180_000

    @Serializable
    data class ChatResult(val content: String)

    data class CallResult(val ok: Boolean, val content: String? = null, val error: String? = null)

    /**
     * @param baseUrl 接口地址，形如 https://open.bigmodel.cn/api/paas/v4/ 。
     *  结尾有没有 / 都可以；误填成完整的 .../chat/completions 也能用。
     * @param thinkingEnabled 调用方是否希望开思考。对强制思考的模型无效——那类模型
     *  一律开思考，并用 reasoningEffort 压到低档，不会发出 thinking.type=disabled。
     */
    suspend fun chat(
        apiKey: String,
        model: String,
        systemPrompt: String,
        userPrompt: String,
        thinkingEnabled: Boolean = false,
        useJsonMode: Boolean = true,
        baseUrl: String = DEFAULT_BASE_URL,
    ): CallResult = withContext(Dispatchers.IO) {
        try {
            val m = model.trim()
            val root = baseUrl.trim().trimEnd('/')
            val endpoint =
                if (root.endsWith("/chat/completions")) root else "$root/chat/completions"

            // reasoning_effort 只有 GLM-5.2 及以上支持，所以只对确认强制思考的模型带
            val always = alwaysThinks(m) || m in learnedAlwaysThinking
            var result = post(
                endpoint, apiKey,
                buildBody(m, systemPrompt, userPrompt, thinkingEnabled || always, always, useJsonMode)
            )
            if (!result.ok && !always && isThinkingLocked(result.error)) {
                // 名单之外的新强制思考模型：记住它，按强制思考重发一次
                learnedAlwaysThinking.add(m)
                result = post(
                    endpoint, apiKey,
                    buildBody(m, systemPrompt, userPrompt, thinkingEnabled = true, alwaysThinking = true, useJsonMode)
                )
            }
            result
        } catch (e: IOException) {
            CallResult(false, error = "网络错误: ${e.message}")
        } catch (e: Exception) {
            CallResult(false, error = "调用异常: ${e.message}")
        }
    }

    /* ---------- 思考开关的模型差异 ---------- */

    /**
     * 强制思考、不接受 thinking.type=disabled 的系列。
     * 官方文档列的是 GLM-5.4 / GLM-5.3 / GLM-5.3-Flash / GLM-5.3-FlashX，按前缀匹配。
     * 名单过期不要紧：漏网的会触发 1210，由 chat() 里的重发兑底。
     */
    private fun alwaysThinks(model: String): Boolean {
        val m = model.lowercase()
        return m.startsWith("glm-5.4") || m.startsWith("glm-5.3")
    }

    /** 强制思考模型只认 low / high / max，不传默认 max。抽取是简单结构化任务，用官方迁移建议的 low。 */
    private const val FORCED_REASONING_EFFORT = "low"

    /** 本次运行里返回过 1210 的模型：之后直接按强制思考发，省掉一次必然失败的请求。 */
    private val learnedAlwaysThinking: MutableSet<String> =
        java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** 错误码 1210：该模型始终思考，不支持关闭思考 */
    private fun isThinkingLocked(error: String?): Boolean {
        if (error == null) return false
        return Regex("\"code\"\\s*:\\s*\"1210\"").containsMatchIn(error) ||
            error.contains("不支持关闭思考")
    }

    private fun buildBody(
        model: String,
        systemPrompt: String,
        userPrompt: String,
        thinkingEnabled: Boolean,
        alwaysThinking: Boolean,
        useJsonMode: Boolean,
    ): String = buildJsonObject {
        put("model", model)
        put("temperature", 0.1)
        put("stream", false)
        put("messages", buildJsonArray {
            add(buildJsonObject {
                put("role", "system")
                put("content", systemPrompt)
            })
            add(buildJsonObject {
                put("role", "user")
                put("content", userPrompt)
            })
        })
        put("thinking", buildJsonObject {
            put("type", if (thinkingEnabled) "enabled" else "disabled")
        })
        if (alwaysThinking) {
            put("reasoning_effort", FORCED_REASONING_EFFORT)
        }
        if (useJsonMode) {
            put("response_format", buildJsonObject { put("type", "json_object") })
        }
    }.toString()

    /** 发一次请求并取出 message.content。非 2xx 返回 ok=false，error 形如 "HTTP 400: {响应体前 300 字}"。 */
    private fun post(endpoint: String, apiKey: String, body: String): CallResult {
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT
            conn.readTimeout = READ_TIMEOUT
            conn.setRequestProperty("Authorization", "Bearer $apiKey")
            conn.setRequestProperty("Content-Type", "application/json")
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val respText = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()

            if (code !in 200..299) {
                return CallResult(ok = false, error = "HTTP $code: ${respText.take(300)}")
            }

            val json = Json { ignoreUnknownKeys = true }.parseToJsonElement(respText).jsonObject
            val content = json["choices"]?.jsonArray?.getOrNull(0)
                ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content
            return if (content.isNullOrBlank()) {
                CallResult(false, error = "响应缺少 message.content: ${respText.take(300)}")
            } else {
                CallResult(true, content = content)
            }
        } finally {
            conn.disconnect()
        }
    }
}
