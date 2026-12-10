package com.caros.headunit.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WbCloudy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.ui.screens.BatteryScreen
import com.caros.headunit.ui.screens.CastScreen
import com.caros.headunit.ui.screens.DashboardScreen
import com.caros.headunit.ui.screens.HomeScreen
import com.caros.headunit.ui.screens.LegacyDashboardScreen
import com.caros.headunit.ui.screens.ControllerScreen
import com.caros.headunit.ui.screens.LogScreen
import com.caros.headunit.ui.screens.MusicScreen
import com.caros.headunit.ui.screens.RidesScreen
import com.caros.headunit.ui.screens.SettingsScreen
import com.caros.headunit.ui.screens.VehicleScreen
import com.caros.headunit.ui.screens.WeatherScreen
import com.caros.headunit.data.BleDevice
import com.caros.headunit.data.rides.Badge
import com.caros.headunit.log.RunLog
import com.zyfzsi.ninebotdash.core.controller.ControllerCatalog
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEConnectionState
import kotlinx.coroutines.delay

enum class CarDestination(val label: String, val icon: ImageVector) {
    HOME("驾驶舱", Icons.Filled.Dashboard),
    DASH("仪表盘", Icons.Filled.Speed),
    VEHICLE("车辆", Icons.Filled.BluetoothConnected),
    BATTERY("电池", Icons.Filled.BatteryFull),
    MUSIC("音乐", Icons.Filled.MusicNote),
    WEATHER("天气", Icons.Filled.WbCloudy),
    SETTINGS("设置", Icons.Filled.Settings),

    /**
     * 骑行日志。**不进左栏**：它是从驾驶舱的卡片进去的二级页。
     * 左栏七个入口已经把 480dp 高的屏占满，再塞一个「设置」又要被挤掉。
     */
    RIDES("骑行", Icons.Filled.Timeline),

    /**
     * 投屏到车机。同样**不进左栏**：它是从「设置」或者驾驶舱卡片进去的二级页。
     * 左栏那七个入口是硬上限，480dp 高的屏再多一个就会把「设置」挤出屏幕。
     */
    CAST("投屏", Icons.Filled.Cast),

    /** 运行日志：二级页，从设置进；闪退后入口会亮红点。 */
    LOGS("日志", Icons.Filled.BugReport),
}

/** 左栏实际展示的入口（排除二级页）。 */
private val RailDestinations = CarDestination.entries.filterNot {
    it == CarDestination.RIDES || it == CarDestination.CAST || it == CarDestination.LOGS
}

/** 导航栏宽度。全屏时整条滑出，这 78dp 全部还给仪表。 */
private val RailWidth = 78.dp

/** 导航项固定高度：写死是为了不让字体度量把「设置」挤出屏幕。 */
private val RailItemHeight = 44.dp

@Composable
fun CarOsApp(
    vm: VehicleViewModel,
    onRequestPermissions: () -> Unit,
    uiScale: Float,
    onScaleChange: (Float) -> Unit,
) {
    var dest by remember { mutableStateOf(CarDestination.HOME) }
    // 仪表盘有两个子页：声明式 JSON 包 / NinebotDash 原生主题。切走再回来重置。
    var dashLegacy by remember { mutableStateOf(false) }
    // 经典主题默认整屏：左栏滑走、顶栏几秒后自动收起，仪表铺满整块屏。
    var dashFullscreen by remember { mutableStateOf(true) }
    val connection by vm.connection.collectAsStateWithLifecycle()
    val connected = connection is NinebotBLEConnectionState.Connected

    val immersive = dest == CarDestination.DASH && dashLegacy && dashFullscreen

    // 新解锁的徽章：全局横幅，3.6 秒后自己收。一次只显示一枚，排队来。
    val newBadges by vm.newBadges.collectAsStateWithLifecycle()
    val toast = newBadges.firstOrNull()

    // 上次崩溃退出：进主界面先顶一条红色横幅。20 秒后自动收，
    // 不收的话它会一直压在仪表盘上——但设置页的红点会一直留着。
    // 点开的外接控制器：非空时整块内容区换成只读读数页，返回时清空回车辆页
    var controllerDev by remember { mutableStateOf<BleDevice?>(null) }

    val lastCrash by RunLog.lastCrash.collectAsStateWithLifecycle()
    var crashBanner by remember { mutableStateOf(true) }
    LaunchedEffect(lastCrash) {
        if (lastCrash != null) {
            delay(20_000)
            crashBanner = false
        }
    }
    LaunchedEffect(toast) {
        val b = toast ?: return@LaunchedEffect
        delay(3_600)
        vm.dismissBadge(b)
    }

    Box(Modifier.fillMaxSize()) {
    CarOsScaffold(
        immersive = immersive,
        current = dest,
        connected = connected,
        onPick = { d ->
            dest = d
            dashLegacy = false
            dashFullscreen = true
        },
    ) {
        val openController = controllerDev
        if (openController != null) {
            ControllerScreen(
                address = openController.address,
                deviceName = openController.name,
                initial = ControllerCatalog.byProtocol(
                    ControllerCatalog.match(openController.name)?.protocol
                        ?: ControllerCatalog.LINGBO.protocol,
                ),
                onBack = { controllerDev = null },
            )
        } else when (dest) {
            CarDestination.HOME -> HomeScreen(
                vm = vm,
                onOpenVehicle = { dest = CarDestination.VEHICLE },
                onOpenMusic = { dest = CarDestination.MUSIC },
                onOpenWeather = { dest = CarDestination.WEATHER },
                onOpenSettings = { dest = CarDestination.SETTINGS },
                onOpenBattery = { dest = CarDestination.BATTERY },
                onOpenRides = { dest = CarDestination.RIDES },
            )
            CarDestination.DASH -> if (dashLegacy) {
                LegacyDashboardScreen(
                    vm = vm,
                    onBack = {
                        dashLegacy = false
                        dashFullscreen = true
                    },
                    fullscreen = dashFullscreen,
                    onToggleFullscreen = { dashFullscreen = !dashFullscreen },
                )
            } else {
                DashboardScreen(
                    vm = vm,
                    onOpenLegacy = {
                        dashLegacy = true
                        dashFullscreen = true
                    },
                )
            }
            CarDestination.VEHICLE -> VehicleScreen(
                vm = vm,
                onOpenController = { controllerDev = it },
            )
            CarDestination.BATTERY -> BatteryScreen(vm)
            CarDestination.MUSIC -> MusicScreen()
            CarDestination.WEATHER -> WeatherScreen()
            CarDestination.SETTINGS -> SettingsScreen(
                vm = vm,
                onRequestPermissions = onRequestPermissions,
                uiScale = uiScale,
                onScaleChange = onScaleChange,
                onOpenCast = { dest = CarDestination.CAST },
                onOpenLogs = { dest = CarDestination.LOGS },
                onOpenVehicle = { dest = CarDestination.VEHICLE },
            )
            CarDestination.RIDES -> RidesScreen(
                vm = vm,
                onBack = { dest = CarDestination.HOME },
            )
            CarDestination.CAST -> CastScreen(
                vm = vm,
                onBack = { dest = CarDestination.SETTINGS },
            )
            CarDestination.LOGS -> LogScreen(onBack = { dest = CarDestination.SETTINGS })
        }
    }

        AnimatedVisibility(
            visible = toast != null,
            enter = slideInVertically(animationSpec = tween(240), initialOffsetY = { -it }) + fadeIn(tween(160)),
            exit = slideOutVertically(animationSpec = tween(200), targetOffsetY = { -it }) + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
        ) {
            toast?.let { BadgeToast(it) }
        }

        AnimatedVisibility(
            visible = lastCrash != null && crashBanner && toast == null,
            enter = slideInVertically(animationSpec = tween(240), initialOffsetY = { -it }) + fadeIn(tween(160)),
            exit = slideOutVertically(animationSpec = tween(200), targetOffsetY = { -it }) + fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp),
        ) {
            CrashBanner(
                type = lastCrash?.type?.substringAfterLast('.') ?: "",
                onOpen = {
                    dest = CarDestination.LOGS
                    crashBanner = false
                },
                onDismiss = { crashBanner = false },
            )
        }
    }
}

/** 上次异常退出的顶部横幅。 */
@Composable
private fun CrashBanner(type: String, onOpen: () -> Unit, onDismiss: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF2A1114))
            .border(1.dp, CarColors.Danger.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Icon(Icons.Filled.Warning, null, tint = CarColors.Danger, modifier = Modifier.size(18.dp))
        Column {
            Text("上次运行异常退出", color = CarColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(
                type.ifBlank { "已记录日志" } + " · 日志已保存，可复制反馈",
                color = CarColors.TextSecondary, fontSize = 9.5.sp,
            )
        }
        Box(
            Modifier.clip(RoundedCornerShape(8.dp))
                .background(CarColors.Danger.copy(alpha = 0.2f))
                .clickable(onClick = onOpen)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        ) { Text("查看日志", color = CarColors.Danger, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold) }
        Box(Modifier.clickable(onClick = onDismiss).padding(horizontal = 4.dp, vertical = 2.dp)) {
            Text("×", color = CarColors.TextTertiary, fontSize = 15.sp)
        }
    }
}

/** 解锁徽章的浮层提示。金色边框 + 图标，3.6 秒后自动消失。 */
@Composable
private fun BadgeToast(badge: Badge) {
    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(CarColors.SurfaceElevated)
            .border(1.dp, Color(0xFFFFC94D).copy(alpha = 0.55f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Filled.EmojiEvents, null, tint = Color(0xFFFFC94D), modifier = Modifier.size(22.dp))
        Column {
            Text("解锁徽章", color = CarColors.TextTertiary, fontSize = 8.5.sp)
            Text(badge.title, color = CarColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        Text(badge.desc, color = CarColors.TextSecondary, fontSize = 9.5.sp, modifier = Modifier.padding(start = 4.dp))
    }
}

/**
 * 整机骨架：内容铺满，导航栏做**浮层**叠在左边。
 *
 * 以前是 Row(导航栏, 内容)，导航栏收不起来——一收就得改 Row 的分配、内容重新测量，
 * 仪表画布会跟着抖一帧。改成浮层后：内容只靠一个 start padding 让位，
 * [immersive] 时 padding 归零、导航栏整条滑出屏幕外，画面一口气铺到最左边。
 */
@Composable
internal fun CarOsScaffold(
    immersive: Boolean,
    current: CarDestination,
    connected: Boolean,
    onPick: (CarDestination) -> Unit,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(CarColors.Background)
            .windowInsetsPadding(WindowInsets.systemBars)
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .padding(start = if (immersive) 0.dp else RailWidth)
        ) {
            content()
        }

        AnimatedVisibility(
            visible = !immersive,
            enter = slideInHorizontally(animationSpec = tween(220), initialOffsetX = { -it }) +
                fadeIn(tween(160)),
            exit = slideOutHorizontally(animationSpec = tween(200), targetOffsetX = { -it }) +
                fadeOut(tween(110)),
            modifier = Modifier.align(Alignment.CenterStart),
        ) {
            NavRail(current = current, connected = connected, onPick = onPick)
        }
    }
}

@Composable
private fun NavRail(
    current: CarDestination,
    connected: Boolean,
    onPick: (CarDestination) -> Unit,
) {
    Column(
        Modifier
            .width(RailWidth)
            .fillMaxHeight()
            .background(CarColors.Surface)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 品牌标识
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp))
                .background(CarColors.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("C", color = CarColors.Accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.size(9.dp))

        // 七个入口在 480dp 高的屏上本来就紧，以前按 55dp 一项排下来会超出去，
        // 「设置」被顶到屏幕外。现在每项固定 44dp，行距按剩下的高度均分；
        // 外面还套了滚动，万一哪台车机更矮，能滑出来，而不是直接看不见。
        val count = RailDestinations.size
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val gap = ((maxHeight - RailItemHeight * count) / (count + 1))
                .coerceIn(2.dp, 12.dp)
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                RailDestinations.forEach { d ->
                    NavItem(
                        dest = d,
                        selected = current == d,
                        onClick = { onPick(d) },
                    )
                }
            }
        }

        Spacer(Modifier.size(4.dp))
        // 连接指示灯
        Box(
            Modifier.size(7.dp).clip(CircleShape)
                .background(if (connected) CarColors.Success else CarColors.TextTertiary),
        )
        Text(
            if (connected) "在线" else "离线",
            color = if (connected) CarColors.Success else CarColors.TextTertiary,
            fontSize = 9.sp,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

@Composable
private fun NavItem(dest: CarDestination, selected: Boolean, onClick: () -> Unit) {
    Column(
        Modifier
            // 高度写死：靠 padding 撑的话，行高随字体度量浮动，
            // 七个入口叠起来能多出十几 dp，「设置」的标签就被裁掉、只剩图标。
            .height(RailItemHeight)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) CarColors.Accent.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            dest.icon,
            contentDescription = dest.label,
            tint = if (selected) CarColors.Accent else CarColors.TextTertiary,
            modifier = Modifier.size(20.dp),
        )
        Text(
            dest.label,
            color = if (selected) CarColors.Accent else CarColors.TextTertiary,
            fontSize = 9.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
