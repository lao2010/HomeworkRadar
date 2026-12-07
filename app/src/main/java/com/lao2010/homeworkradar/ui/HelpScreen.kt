package com.lao2010.homeworkradar.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lao2010.homeworkradar.net.GlmClient

private const val SITE = "https://open.bigmodel.cn"

/** 常见报错表：文案按教程原文，不要改动其中的数字和模型名 */
private data class ErrInfo(val code: String, val cause: String, val fix: String)

private val errorRows = listOf(
    ErrInfo("401", "Key 填错或有多余空格", "重新复制粘贴"),
    ErrInfo("429", "请求过于频繁", "等几秒重试"),
    ErrInfo("1211", "模型名拼错", "改为 glm-4.7-flash"),
    ErrInfo("1315", "用了编程套餐 Key", "重建标准 API Key"),
    ErrInfo("余额不足", "手动改成了付费模型", "改回 glm-4.7-flash"),
)

private fun copyText(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
}

private fun openSite(context: Context) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SITE)))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, "没有找到可用的浏览器", Toast.LENGTH_SHORT).show()
    }
}

/**
 * 帮助页正文。全部配色取自 MaterialTheme.colorScheme，深色/浅色随系统。
 * 可复制的是教程第四步里两个固定配置值：接口地址、模型名（API Key 是用户自己的，不在此列）。
 */
@Composable
fun HelpScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val copyable = listOf(
        "接口地址" to GlmClient.DEFAULT_BASE_URL,
        "模型名" to GlmClient.DEFAULT_MODEL,
    )

    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp)
    ) {
        Text("免费配置教程", fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))

        Button(
            onClick = { openSite(context) },
            modifier = Modifier.fillMaxWidth()
        ) { Text("前往官网注册") }
        Spacer(Modifier.height(14.dp))

        P("本 App 使用智谱 GLM-4.7-Flash 模型，长期免费，新账号另送约 2000 万 Tokens。以官网定价页为准。")

        H2("第一步：注册账号")
        P("浏览器打开 $SITE，手机号注册登录。")
        P("注意：不是智谱清言（chatglm.cn），那是聊天产品，没有 API Key。")
        P("未成年人请由家长协助完成注册和实名。")

        H2("第二步：实名认证（建议）")
        P("头像 → 账户设置 → 实名认证，通常几分钟通过。")
        P("不实名可能无法创建 Key 或领取额度。")

        H2("第三步：创建 API Key")
        P("个人中心 → API Keys → 创建新的 API Key。")
        P("⚠️ Key 只完整显示一次，立刻复制保存，格式类似 xxxxxx.xxxxxx。")
        P("⚠️ 请创建「标准 API」Key，不要用编程套餐（Coding Plan）的 Key，否则会报 1315 错误。")

        H2("第四步：填入本 App")
        P("在 API 设置页填写三项：")
        P("• API Key：第三步复制的 Key")
        // 教程原文顺序：接口地址在前，模型名在后
        copyable.forEach { (label, value) ->
            CopyRow(
                context = context,
                label = "• $label",
                value = value,
                onCopy = { copyText(context, label, value) }
            )
        }
        Spacer(Modifier.height(6.dp))
        P("注意：")
        P("• 模型名大小写、连字符必须完全一致")
        P("• 接口地址结尾的 /v4/ 不要漏")
        P("• 不要填 glm-5.3-flash（付费）或 glm-4.5-flash（已不免费）")

        H2("第五步：测试")
        P("回到 API 设置页点「测试连接」，成功即可使用。")

        H2("常见报错")
        errorRows.forEach { ErrRow(it) }

        H2("安全提醒")
        P("API Key 等于你账号的钥匙，不要发给他人或截图发群。")
        P("本 App 仅在本地保存 Key，绝不上传服务器。")
        P("模型提供商请务必选择你信任的。本 App 默认接入智谱，仅因开发者本人信任而选用；" +
            "群消息会原样发送到所配置的模型接口，可能涉及你的隐私信息。若你不信任智谱，请勿使用本软件。")
    }
}

/* ---------- 排版小件：标题加粗，正文统一行高 ---------- */

@Composable
private fun H2(title: String) {
    Text(
        title,
        fontSize = 17.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 18.dp, bottom = 6.dp)
    )
}

@Composable
private fun P(text: String) {
    Text(
        text,
        fontSize = 15.sp, lineHeight = 24.sp,
        modifier = Modifier.padding(bottom = 4.dp)
    )
}

/** 可点击复制的配置值：整块可点，右侧提示「点击复制」，点击后 Toast「已复制」 */
@Composable
private fun CopyRow(context: Context, label: String, value: String, onCopy: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 6.dp)
            .clickable(onClick = onCopy)
            .semantics { contentDescription = "$label：$value，点击复制" }
    )
    {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    value, fontSize = 14.sp, lineHeight = 20.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "点击复制", fontSize = 12.sp,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** 报错表一行：报错 | 原因 | 处理办法（三列，窄屏自动换行） */
@Composable
private fun ErrRow(row: ErrInfo) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            row.code,
            fontWeight = FontWeight.Bold, fontSize = 13.sp, lineHeight = 19.sp,
            modifier = Modifier.widthIn(min = 56.dp).weight(0.8f)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            row.cause, fontSize = 13.sp, lineHeight = 19.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1.4f)
        )
        Spacer(Modifier.width(8.dp))
        Text(row.fix, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.weight(1.3f))
    }
}
