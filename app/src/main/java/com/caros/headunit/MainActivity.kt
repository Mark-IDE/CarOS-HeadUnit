package com.caros.headunit

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.caros.headunit.data.UiPrefs
import com.caros.headunit.log.RunLog
import com.caros.headunit.data.lyrics.LyricsRepository
import com.caros.headunit.ui.CarOsApp
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.screens.ProbeReport
import com.caros.headunit.ui.screens.SplashOverlay
import com.caros.headunit.ui.screens.SplashProbe
import com.caros.headunit.ui.screens.SplashTimeline
import com.caros.headunit.ui.theme.CarOSTheme
import com.zyfzsi.ninebotdash.ble.AndroidBleTransport
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm: VehicleViewModel by viewModels()

    /** 全局界面缩放，持久化在 UiPrefs；车机屏幕固定，用它保证一屏放下。 */
    private var uiScale by mutableStateOf(0.9f)

    /** 权限弹窗压到启动动画之后再弹，否则首启是「动画 + 系统弹窗」糊在一起。 */
    private var pendingPermissionRequest = false

    /** 启动页的自检结果。先给占位，检测回来后原地替换，行数不变。 */
    private var splashProbe by mutableStateOf(ProbeReport.Pending)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        // 授权结果返回后刷新一次车辆状态
        val denied = result.filterValues { !it }.keys
        RunLog.i(
            "APP",
            if (denied.isEmpty()) "权限已全部授予（${result.size} 项）"
            else "权限被拒：${denied.joinToString { it.substringAfterLast('.') }}",
        )
        vm.refreshCredentialState()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 车机不需要系统状态栏/导航栏：全屏沉浸，从屏幕边缘上滑可临时唤出。
        hideSystemBars()
        uiScale = UiPrefs.loadScale(this)
        LyricsRepository.init(this)

        // 在 setContent 之前发起：这几项要走 binder，冷启动时 PackageManager 可能磨蹭上百毫秒。
        // collect 内部切到 IO，赋值回主线程；结果通常在动画播完前就到位。
        lifecycleScope.launch {
            splashProbe = SplashProbe.collect(this@MainActivity)
        }

        setContent {
            val base = LocalDensity.current
            // 缩放的是 density 本身：可用 dp 空间与所有元素同步变化，等同于整体缩放界面。
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = base.density * uiScale,
                    fontScale = base.fontScale,
                )
            ) {
                CarOSTheme {
                    var showSplash by remember { mutableStateOf(true) }
                    var mountContent by remember { mutableStateOf(false) }
                    // 布局完成 ≠ 已上屏，中间还差一两帧绘制。用它告诉启动页「可以淡出了」。
                    var contentReady by remember { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        // 主界面首次组合（建导航、读偏好、初始化列表）要占住主线程几百毫秒。
                        // 挂在动画中间就是「圆环扫到一半突然钉住」。等动画播完再挂，
                        // 那几百毫秒落在静止的启动页上，用户只会觉得「启动页停了一下」。
                        // 时长只认 SplashTimeline，动画改慢改快这里自动跟上。
                        delay(SplashTimeline.MOUNT_DELAY_MS.toLong())
                        mountContent = true
                    }
                    Box(Modifier.fillMaxSize()) {
                        if (mountContent) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { contentReady = true },
                            ) {
                                CarOsApp(
                                    vm = vm,
                                    onRequestPermissions = { requestRuntimePermissions() },
                                    uiScale = uiScale,
                                    onScaleChange = { newScale ->
                                        uiScale = newScale
                                        UiPrefs.saveScale(this@MainActivity, newScale)
                                        RunLog.i("界面", "缩放调整为 ${(newScale * 100).toInt()}%")
                                    },
                                )
                            }
                        }
                        if (showSplash) {
                            SplashOverlay(
                                contentReady = contentReady,
                                report = splashProbe,
                                onFinish = {
                                    showSplash = false
                                    if (pendingPermissionRequest) {
                                        pendingPermissionRequest = false
                                        requestRuntimePermissions()
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }

        // 首次进入主动申请必要权限，但等启动动画放完再弹
        pendingPermissionRequest = !hasAllBlePermissions()
        RunLog.i("APP", "界面就绪 · 缩放 ${(uiScale * 100).toInt()}% · 待授权=$pendingPermissionRequest")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 部分车机会在失焦/返回后把状态栏放回来，重新隐藏一次。
        if (hasFocus) hideSystemBars()
    }

    /** 隐藏状态栏与导航栏；上滑可临时显示，几秒后自动收起。 */
    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun hasAllBlePermissions(): Boolean = AndroidBleTransport.requiredPermissions().all {
        ContextCompat.checkSelfPermission(this, it) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }

    private fun requestRuntimePermissions() {
        val perms = buildList {
            addAll(AndroidBleTransport.requiredPermissions())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.READ_MEDIA_AUDIO)
                // 投屏页要读车机热点 SSID 并应用内拉起选网
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            } else {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }.distinct().toTypedArray()
        permissionLauncher.launch(perms)
    }
}
