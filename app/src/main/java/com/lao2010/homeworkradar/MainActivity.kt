package com.lao2010.homeworkradar

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material.icons.outlined.Backpack
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.lao2010.homeworkradar.data.Prefs
import com.lao2010.homeworkradar.ui.AppTheme
import com.lao2010.homeworkradar.ui.BagScreen
import com.lao2010.homeworkradar.ui.HelpActivity
import com.lao2010.homeworkradar.ui.HomeworkScreen
import com.lao2010.homeworkradar.ui.LiquidBottomTab
import com.lao2010.homeworkradar.ui.LiquidBottomTabs
import com.lao2010.homeworkradar.ui.LocalBarBackdrop
import com.lao2010.homeworkradar.ui.LocalGlassBar
import com.lao2010.homeworkradar.ui.OnboardingScreen
import com.lao2010.homeworkradar.ui.RecordsScreen
import com.lao2010.homeworkradar.ui.SettingsScreen
import com.lao2010.homeworkradar.ui.FADE_ZONE
import com.lao2010.homeworkradar.ui.LocalTopFadeHeight
import com.lao2010.homeworkradar.ui.TopFadeBar
import com.lao2010.homeworkradar.ui.TopHeader
import com.lao2010.homeworkradar.ui.TopHeaderState

class MainActivity : ComponentActivity() {

    private enum class Tab(val label: String, val icon: ImageVector) {
        HOME("作业", Icons.AutoMirrored.Outlined.Assignment),
        RECORDS("记录", Icons.Outlined.History),
        BAG("理包", Icons.Outlined.Backpack),
        SETTINGS("设置", Icons.Outlined.Settings),
    }

    // 静止帧率归零：内容不变时窗口降到最低刷新率档，内容变化时切回最高档
    private var frameRateController: com.lao2010.homeworkradar.ui.FrameRateController? = null

    override fun onDestroy() {
        frameRateController?.dispose()
        super.onDestroy()
    }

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
        frameRateController = com.lao2010.homeworkradar.ui.FrameRateController.install(this)
        setContent {
            val act = this
            var glass by remember { mutableStateOf(Prefs.liquidGlass(act)) }
            var uiTick by remember { mutableIntStateOf(0) }  // 配置（主题色等）变更自增，刷新 AppTheme
            // 固定标题栏状态（玻璃模式标题栏画在页面外，与页面共享控件状态）
            val headerState = remember { TopHeaderState() }
            @Composable
            fun Page(tab: Int) {
                when (tab) {
                    0 -> HomeworkScreen(act, headerState)
                    1 -> RecordsScreen(act)
                    2 -> BagScreen(act, headerState)
                    else -> SettingsScreen(act) {
                        glass = Prefs.liquidGlass(act)
                        uiTick++
                    }
                }
            }
            AppTheme(prefsTick = uiTick) {
                var tab by rememberSaveable { mutableStateOf(0) }
                if (!Prefs.onboardingDone(this)) {
                    OnboardingScreen(this) { tab = 3 }  // 完成向导后落到设置页
                    return@AppTheme
                }
                val tabs = Tab.entries
                // 液态玻璃底栏：默认关闭；需运行时着色器（Android 13+），不支持时退回普通底栏
                val glassOn = glass && com.kyant.backdrop.isRuntimeShaderSupported()
                if (glassOn) {
                    // 页面内容整体录进 barBackdrop，底栏的模糊/折射采样到真实页面。
                    // 玻璃栏自身在记录范围之外（栏读这一层，不能同时写这一层）
                    val surface = MaterialTheme.colorScheme.surface
                    val barBackdrop = com.kyant.backdrop.backdrops.rememberLayerBackdrop {
                        drawRect(surface)
                        drawContent()
                    }
                    // 雾带/标题栏尺寸：标题栏实测高度（含状态栏）→ 雾带总高；页面只再垫「雾带 − 状态栏」
                    val density = LocalDensity.current
                    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val headerDp = with(density) { headerState.heightPx.toDp() }
                    val fadeHeight = headerDp + FADE_ZONE
                    Box(Modifier.fillMaxSize()) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .statusBarsPadding()   // 玻璃模式没有 Scaffold，状态栏留白自己补
                                .layerBackdrop(barBackdrop)
                        ) {
                            // 页面内容铺到栏下面：滚动时从玻璃栏底下穿过，折射看得到
                            CompositionLocalProvider(
                                LocalGlassBar provides true,
                                LocalBarBackdrop provides barBackdrop,
                                // 页面容器已垫状态栏，这里只再垫「雾带总高 − 状态栏高」
                                LocalTopFadeHeight provides (fadeHeight - statusTop)
                            ) { Page(tab) }
                        }
                        LiquidBottomTabs(
                            selectedTabIndex = { tab }, // 必须读 Compose 状态，组件靠 snapshotFlow 观察
                            onTabSelected = { tab = it },
                            backdrop = barBackdrop,
                            tabsCount = tabs.size,
                            // 模糊度/不透明度从设置页读取；uiTick++ 会触发重组读到新值
                            containerAlpha = Prefs.glassContainerAlpha(act),
                            blurDp = Prefs.glassBlurDp(act),
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .windowInsetsPadding(WindowInsets.navigationBars) // 抬到系统导航条之上
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            tabs.forEachIndexed { i, t ->
                                LiquidBottomTab(onClick = { tab = i }) {
                                    Icon(
                                        imageVector = t.icon,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        t.label,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        // 顶部渐隐雾带：高度 = 固定标题栏实测高度 + 渐隐段；与底栏同级（读 barBackdrop，不进录制层）
                        TopFadeBar(
                            backdrop = barBackdrop,
                            height = fadeHeight,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                        // 固定标题栏：压在雾带上面，清晰不随列表滚动
                        TopHeader(
                            tab = tab,
                            state = headerState,
                            onHelp = { act.startActivity(android.content.Intent(act, HelpActivity::class.java)) },
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                        // 页面顶部留白 = 雾带总高（标题栏 + 渐隐段）
                    }
                } else {
                    Scaffold(
                        bottomBar = {
                            NavigationBar {
                                tabs.forEachIndexed { i, t ->
                                    NavigationBarItem(
                                        selected = tab == i,
                                        onClick = { tab = i },
                                        label = { Text(t.label) },
                                        icon = { Icon(t.icon, contentDescription = null) },
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                        Box(Modifier.padding(innerPadding)) { Page(tab) }
                    }
                }
            }
        }
    }
}
