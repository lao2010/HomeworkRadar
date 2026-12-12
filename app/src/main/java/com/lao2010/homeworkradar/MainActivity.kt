package com.lao2010.homeworkradar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.lao2010.homeworkradar.data.Prefs
import com.lao2010.homeworkradar.ui.AppTheme
import com.lao2010.homeworkradar.ui.DebugScreen
import com.lao2010.homeworkradar.ui.HomeworkScreen
import com.lao2010.homeworkradar.ui.OnboardingScreen
import com.lao2010.homeworkradar.ui.RecordsScreen
import com.lao2010.homeworkradar.ui.SettingsScreen

class MainActivity : ComponentActivity() {

    private enum class Tab(val label: String) { HOME("作业"), RECORDS("记录"), DEBUG("调试"), SETTINGS("设置") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 13+ 需要运行时授权才能展示前台服务的常驻通知
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        com.lao2010.homeworkradar.notify.RefreshLoop.start(this)
        setContent {
            AppTheme {
                var tab by rememberSaveable { mutableStateOf(0) }
                if (!Prefs.onboardingDone(this)) {
                    OnboardingScreen(this) { tab = 3 }  // 完成向导后落到设置页
                    return@AppTheme
                }
                val tabs = Tab.entries
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            tabs.forEachIndexed { i, t ->
                                NavigationBarItem(
                                    selected = tab == i,
                                    onClick = { tab = i },
                                    label = { Text(t.label) },
                                    icon = {},
                                )
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(Modifier.padding(innerPadding)) {
                        when (tab) {
                            0 -> HomeworkScreen(this@MainActivity)
                            1 -> RecordsScreen(this@MainActivity)
                            2 -> DebugScreen(this@MainActivity)
                            else -> SettingsScreen(this@MainActivity)
                        }
                    }
                }
            }
        }
    }
}
