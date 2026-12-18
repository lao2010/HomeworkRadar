package com.lao2010.homeworkradar.net

import android.content.Context
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * 联网检查更新：读发行页 /api/version 接口，比较版本号。
 * 镜像访问有 cookie 门禁，请求必须带上下面的固定 cookie（逐字原样，勿改动）。
 */
object UpdateChecker {

    private const val TAG = "UpdateChecker"

    private const val valid_cookie_key = "_6543dddgfdxdsxfgjhkijjkmbffxsdcxd"
    private const val valid_cookie_val = "9996661123jfhsnchskjamdjcuskwmenchujdkasdnmlcksdf"
    private const val valid_cookie_str = "$valid_cookie_key=$valid_cookie_val"

    private const val BASE = "https://app.lhjmcs.dpdns.org"
    const val DOWNLOAD_URL = "$BASE/download"

    /** 检查结果 */
    sealed class Result {
        object UpToDate : Result()
        data class Newer(val latest: String, val publishedAt: String?, val sizeBytes: Long?) : Result()
        data class Error(val message: String) : Result()
    }

    /** 当前 App 版本名（如 "0.4.1"） */
    fun currentVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")

    /** 请求 /api/version 并比较。网络/解析失败返回 Error，不打断 UI。 */
    fun check(context: Context): Result {
        val current = currentVersion(context)
        try {
            val conn = URL("$BASE/api/version").openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Cookie", valid_cookie_str)
            if (conn.responseCode != 200) {
                return Result.Error("HTTP ${conn.responseCode}（镜像未放行？确认 cookie 门禁配置）")
            }
            val body = conn.inputStream.bufferedReader().readText()
            conn.disconnect()
            // {"latest":"v0.4.0","name":"...","published_at":"...","size":13900000,...}
            val latest = Regex("\"latest\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
                ?: return Result.Error("响应里没有版本号：${body.take(120)}")
            val publishedAt = Regex("\"published_at\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.get(1)
            val size = Regex("\"size\"\\s*:\\s*(\\d+)").find(body)?.groupValues?.get(1)?.toLongOrNull()
            return if (compareVersions(latest.removePrefix("v"), current) > 0)
                Result.Newer(latest, publishedAt, size)
            else Result.UpToDate
        } catch (e: Exception) {
            Log.w(TAG, "检查更新失败", e)
            return Result.Error(e.message ?: "网络错误")
        }
    }

    /** 逐段数值比较：0.4.2 > 0.4.10 需要 10>2，段数不齐补 0 */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }; val y = pb.getOrElse(i) { 0 }
            if (x != y) return x - y
        }
        return 0
    }
}
