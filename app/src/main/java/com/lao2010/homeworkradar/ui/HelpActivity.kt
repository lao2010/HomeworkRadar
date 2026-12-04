package com.lao2010.homeworkradar.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.ui.Modifier

/**
 * 帮助页：免费配置教程。独立 Activity，系统返回手势直接回到设置页。
 * 入口有两个：设置页右上角 ? 图标、API Key 输入框下方的「点击查看免费教程」。
 */
class HelpActivity : ComponentActivity() {

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AppTheme {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = { Text("帮助") },
                            navigationIcon = {
                                // 工程未引入图标库，用文字绘制返回键，避免为单个图标新增依赖
                                IconButton(onClick = { finish() }) { Text("← 返回") }
                            }
                        )
                    }
                ) { innerPadding ->
                    HelpScreen(Modifier.padding(innerPadding))
                }
            }
        }
    }
}
