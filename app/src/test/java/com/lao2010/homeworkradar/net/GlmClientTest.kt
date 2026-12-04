package com.lao2010.homeworkradar.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 用本地假服务验证 GlmClient 实际发出的「思考」参数。
 * 背景：GLM-5.3-Flash 等模型强制思考，收到 thinking.type=disabled 会返回 400 / 1210。
 */
class GlmClientTest {

    private enum class Behavior {
        /** 什么都接受 */
        ACCEPT_ALL,
        /** 模拟强制思考模型：必须 enabled，且 reasoning_effort 只能是 low/high/max */
        REJECT_DISABLED,
        /** 一律返回 401（与思考开关无关的错误） */
        ALWAYS_401,
    }

    /**
     * 假的 GLM 接口：记录每个请求体，按 behavior 决定响应。
     * 用 ServerSocket 手写而不是 JDK 的 HttpServer——后者在 Android 单元测试的编译类路径上不可见。
     * 客户端是串行请求，这里一次处理一个连接即可。
     */
    private class FakeGlm(private val behavior: Behavior) {
        val received = CopyOnWriteArrayList<JsonObject>()
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val baseUrl = "http://127.0.0.1:${server.localPort}/api/paas/v4/"
        private val thread = Thread { serve() }.apply { isDaemon = true; start() }

        private fun serve() {
            while (true) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    break // server.close() 触发，正常退出
                }
                socket.use { s ->
                    val input = BufferedInputStream(s.getInputStream())
                    val headers = StringBuilder()
                    while (true) {
                        val line = readLine(input) ?: break
                        if (line.isEmpty()) break
                        headers.appendLine(line)
                    }
                    val len = Regex("(?i)content-length:\\s*(\\d+)").find(headers)!!.groupValues[1].toInt()
                    val body = ByteArray(len)
                    var off = 0
                    while (off < len) {
                        val n = input.read(body, off, len - off)
                        if (n < 0) break
                        off += n
                    }

                    val req = Json.parseToJsonElement(String(body, 0, off)).jsonObject
                    received.add(req)
                    val thinking = req["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content
                    val effort = req["reasoning_effort"]?.jsonPrimitive?.content
                    val (status, resp) = when (behavior) {
                        Behavior.ALWAYS_401 -> 401 to """{"error":{"code":"1000","message":"令牌无效"}}"""
                        Behavior.ACCEPT_ALL -> 200 to """{"choices":[{"message":{"content":"OK"}}]}"""
                        Behavior.REJECT_DISABLED ->
                            if (thinking == "enabled" && effort in setOf("low", "high", "max")) {
                                200 to """{"choices":[{"message":{"content":"OK"}}]}"""
                            } else {
                                400 to """{"error":{"code":"1210","message":"该模型始终思考，不支持关闭思考；请使用 low、high 或 max"}}"""
                            }
                    }
                    val bytes = resp.toByteArray()
                    val out = s.getOutputStream()
                    out.write(
                        ("HTTP/1.1 $status X\r\nContent-Type: application/json\r\n" +
                            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
                    )
                    out.write(bytes)
                    out.flush()
                }
            }
        }

        private fun readLine(input: InputStream): String? {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) return if (sb.isEmpty()) null else sb.toString()
                if (c == '\n'.code) {
                    if (sb.endsWith('\r')) sb.setLength(sb.length - 1)
                    return sb.toString()
                }
                sb.append(c.toChar())
            }
        }

        fun stop() = server.close()
    }

    private fun call(server: FakeGlm, model: String, thinking: Boolean = false, jsonMode: Boolean = true) =
        runBlocking {
            GlmClient.chat("test-key", model, "sys", "user", thinking, jsonMode, server.baseUrl)
        }

    private fun JsonObject.thinkingType() = this["thinking"]!!.jsonObject["type"]!!.jsonPrimitive.content
    private fun JsonObject.effort() = this["reasoning_effort"]?.jsonPrimitive?.content

    @Test
    fun forcedThinkingModel_sendsEnabledLowInsteadOfDisabled() {
        val server = FakeGlm(Behavior.REJECT_DISABLED)
        try {
            // 故意用大写，验证模型名不区分大小写
            val r = call(server, "GLM-5.3-Flash")
            assertTrue("应当成功，实际：${r.error}", r.ok)
            assertEquals("OK", r.content)
            assertEquals("不应先发一次必然失败的请求", 1, server.received.size)
            val body = server.received.single()
            assertEquals("enabled", body.thinkingType())
            assertEquals("low", body.effort())
            assertEquals("开思考不应丢掉 JSON 模式", "json_object",
                body["response_format"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        } finally {
            server.stop()
        }
    }

    @Test
    fun normalModel_keepsDisabledAndSendsNoEffort() {
        val server = FakeGlm(Behavior.ACCEPT_ALL)
        try {
            val r = call(server, "glm-4.7-flash")
            assertTrue("应当成功，实际：${r.error}", r.ok)
            assertEquals(1, server.received.size)
            val body = server.received.single()
            assertEquals("disabled", body.thinkingType())
            assertNull("reasoning_effort 只有 GLM-5.2 及以上支持，不该带给 4.x", body.effort())
        } finally {
            server.stop()
        }
    }

    @Test
    fun normalModel_callerEnablesThinking_sendsNoEffort() {
        val server = FakeGlm(Behavior.ACCEPT_ALL)
        try {
            val r = call(server, "glm-4.5-flash", thinking = true)
            assertTrue("应当成功，实际：${r.error}", r.ok)
            val body = server.received.single()
            assertEquals("enabled", body.thinkingType())
            assertNull(body.effort())
        } finally {
            server.stop()
        }
    }

    @Test
    fun unknownForcedModel_retriesOnceOn1210_andRemembersModel() {
        val server = FakeGlm(Behavior.REJECT_DISABLED)
        try {
            val first = call(server, "glm-9.9-flash")
            assertTrue("重发后应当成功，实际：${first.error}", first.ok)
            assertEquals("应先失败一次再重发", 2, server.received.size)
            assertEquals("disabled", server.received[0].thinkingType())
            assertEquals("enabled", server.received[1].thinkingType())
            assertEquals("low", server.received[1].effort())

            val before = server.received.size
            val second = call(server, "glm-9.9-flash")
            assertTrue(second.ok)
            assertEquals("同一模型第二次应直接按强制思考发，不再先失败", before + 1, server.received.size)
            assertEquals("enabled", server.received.last().thinkingType())
        } finally {
            server.stop()
        }
    }

    @Test
    fun nonThinkingError_doesNotRetry() {
        val server = FakeGlm(Behavior.ALWAYS_401)
        try {
            val r = call(server, "glm-4.7-flash")
            assertFalse(r.ok)
            assertEquals("与思考开关无关的错误不该触发重发", 1, server.received.size)
            assertTrue("原始错误应原样返回给调用方：${r.error}", r.error!!.startsWith("HTTP 401"))
        } finally {
            server.stop()
        }
    }
}
