package com.caros.headunit.ui.screens

import android.content.Context
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.data.VehicleTelemetry
import com.caros.headunit.data.toTelemetrySnapshot
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.LegacyThemeCanvas
import com.caros.headunit.ui.dashboard.LegacyThumbnails
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import kotlinx.coroutines.delay

/** 控制条停留时长：够看清主题名，又不至于一直压着表头。 */
internal const val CHROME_HOLD_MS = 3_000L

/**
 * 控制条还要停留多久（毫秒）。
 *
 * 单独拎出来是因为它不能简单写成「进入后 delay(3 秒)」：中途点一下屏幕要重新计时，
 * 从画廊关回来也要重新计时，用「上次唤出的时刻」算剩余时间才不会出现
 * 刚点出来就自己收回去的鬼影。已经超时返回 0。
 */
internal fun remainingChromeHoldMs(
    shownAtMs: Long,
    nowMs: Long,
    holdMs: Long = CHROME_HOLD_MS,
): Long = (holdMs - (nowMs - shownAtMs)).coerceAtLeast(0L)

/**
 * 经典主题仪表盘：直接跑 NinebotDash 的原生渲染器。
 *
 * 和「仪表盘」页里的声明式 JSON 包是两套东西——
 * JSON 包轻量、可被社区自由创作；这里是 26 套上游手工主题 + 6 套 CarOS 自研主题，纯绘制代码，
 * 动态效果（曲速隧道、流光、立绘呼吸）是 JSON 表达不了的。
 *
 * 布局是「整屏优先」：默认 [fullscreen]，左侧导航栏滑出屏幕、顶部控制条 3 秒后自动收起，
 * 点屏幕任意处再唤出。要看别的页面就点控制条上的「退出全屏」，导航栏滑回来。
 */
@Composable
fun LegacyDashboardScreen(
    vm: VehicleViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    fullscreen: Boolean = true,
    onToggleFullscreen: () -> Unit = {},
) {
    val ctx = LocalContext.current
    // 导航栏收起来以后，返回键是唯一的「出口」：按一下回上一页，别直接退出应用
    BackHandler { onBack() }

    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val connected = connection.isConnected

    var theme by remember { mutableStateOf(LegacyThemePrefs.load(ctx)) }
    var showGallery by remember { mutableStateOf(false) }
    var peak by remember { mutableDoubleStateOf(0.0) }
    // 功率峰值同理，但只认正向输出：回充不该抬高「满量程」。
    var peakW by remember { mutableDoubleStateOf(0.0) }

    // 进页面第一眼就是表本身：控制条先收着，点一下屏幕才出来
    var controlsVisible by remember { mutableStateOf(false) }
    var shownAt by remember { mutableLongStateOf(SystemClock.uptimeMillis()) }
    var barHeightPx by remember { mutableIntStateOf(0) }

    /** 让控制条出来并重新计时。点屏幕、切回全屏、关画廊都走这里。 */
    val wake: () -> Unit = {
        controlsVisible = true
        shownAt = SystemClock.uptimeMillis()
    }

    // 本次极速与峰值功率：断开连接就清零，避免上一趟的峰值一直挂在表上。
    LaunchedEffect(telemetry.speedKmh, telemetry.powerWatts, connected) {
        if (!connected) {
            peak = 0.0
            peakW = 0.0
        } else {
            if (telemetry.speedKmh > peak) peak = telemetry.speedKmh
            val w = telemetry.powerWatts.toDouble()
            if (w > peakW) peakW = w
        }
    }

    // 全屏下只要控制条在、画廊没开，几秒后就自己收回去；shownAt 变化即重新计时。
    LaunchedEffect(controlsVisible, fullscreen, showGallery, shownAt) {
        if (!fullscreen || !controlsVisible || showGallery) return@LaunchedEffect
        val remain = remainingChromeHoldMs(shownAt, SystemClock.uptimeMillis())
        if (remain > 0) delay(remain)
        controlsVisible = false
    }

    // 手动切「全屏 / 窗口」时把控制条带出来，让人看清它去哪了。
    // 进页面那次不算——第一眼必须是干净的表。
    var firstLayout by remember { mutableStateOf(true) }
    LaunchedEffect(fullscreen) {
        if (firstLayout) firstLayout = false else wake()
    }

    val live = remember(telemetry, connected, peak, peakW) {
        telemetry.toTelemetrySnapshot(connected, peak, peakW)
    }

    // 窗口态：顶栏是实心的、占着自己那条位置，仪表从它下面开始画。
    // 全屏态：顶栏浮在画面上，几秒后收起——两种状态都不许压住仪表的大数字。
    val barHeight = with(LocalDensity.current) { barHeightPx.toDp() }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        // 打开画廊就停掉全屏渲染，把 CPU 让给缩略图
        LegacyThemeCanvas(
            snapshot = live,
            ref = theme,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = if (fullscreen) 0.dp else barHeight),
            paused = showGallery,
        )

        // 全屏时点屏幕任意处唤出控制条。这一层压在画布上、控制条之下，
        // 所以点按钮仍然是按钮先收到，点空白才是唤出。
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(fullscreen, showGallery) {
                    if (!fullscreen || showGallery) return@pointerInput
                    detectTapGestures { wake() }
                }
        )

        AnimatedVisibility(
            // 窗口态顶栏常驻（它占着自己的位置，不存在遮挡）；全屏态才需要自己收
            visible = (!fullscreen || controlsVisible) && !showGallery,
            enter = slideInVertically(animationSpec = tween(190), initialOffsetY = { -it }) +
                fadeIn(tween(150)),
            exit = slideOutVertically(animationSpec = tween(170), targetOffsetY = { -it }) +
                fadeOut(tween(120)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            LegacyTopBar(
                title = theme.displayName,
                subtitle = "${theme.metaLine} · " + if (connected) "实时遥测" else "未连接车辆，显示 --",
                fullscreen = fullscreen,
                onBack = onBack,
                onGallery = { showGallery = true },
                onToggleFullscreen = {
                    onToggleFullscreen()
                    wake()
                },
                solid = !fullscreen,
                modifier = Modifier.onSizeChanged { barHeightPx = it.height },
            )
        }

        // 控制条收起后留一道 3dp 的细条：不挡画面，也不至于让人以为界面卡死了
        AnimatedVisibility(
            visible = fullscreen && !controlsVisible && !showGallery,
            enter = fadeIn(tween(280)),
            exit = fadeOut(tween(90)),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Box(
                Modifier
                    .padding(top = 6.dp)
                    .width(44.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color(0x73FFFFFF))
            )
        }

        // 画廊是个整屏面板，直接 if 挂上去会"啪"地一下糊满屏，加个很短的缩放淡入
        AnimatedVisibility(
            visible = showGallery,
            enter = fadeIn(tween(170)) + scaleIn(initialScale = 0.97f, animationSpec = tween(170)),
            exit = fadeOut(tween(130)),
        ) {
            ThemeGallery(
                preview = remember { sampleSnapshot() },
                current = theme,
                onPick = {
                    theme = it
                    LegacyThemePrefs.save(ctx, it)
                    showGallery = false
                    wake()
                },
                onClose = {
                    showGallery = false
                    wake()
                },
            )
        }
    }
}

/* ------------------------------ 顶部控制条 ------------------------------ */

/**
 * 压在画面顶部的一层控制条。
 *
 * 底色是**不透明**的：早先试过半透明渐变，结果白字的巨大功率数字从蒙版下面透出来，
 * 两行文字叠在一起像渲染错了。宁可暂时遮住一条，也不要糊成一团。
 * 全屏时它几秒后收起，窗口态则实心占着自己那条位置。
 */
@Composable
internal fun LegacyTopBar(
    title: String,
    subtitle: String,
    fullscreen: Boolean,
    onBack: () -> Unit,
    onGallery: () -> Unit,
    onToggleFullscreen: () -> Unit,
    solid: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .background(if (solid) CarColors.Surface else Color(0xF00A0E14))
            .drawBehind {
                // 一条发丝线，和下面的仪表画面分开
                drawLine(
                    color = Color(0x1AFFFFFF),
                    start = Offset(0f, size.height),
                    end = Offset(size.width, size.height),
                    strokeWidth = 1f,
                )
            }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GhostPill("‹ 返回", onBack)
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                color = Color.White.copy(alpha = 0.62f),
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        GhostPill(if (fullscreen) "退出全屏" else "整屏显示", onToggleFullscreen)
        Spacer(Modifier.width(7.dp))
        GhostPill("换主题", onGallery)
    }
}

/* ------------------------------ 画廊 ------------------------------ */

@Composable
private fun ThemeGallery(
    preview: TelemetrySnapshot,
    current: DashThemeRef,
    onPick: (DashThemeRef) -> Unit,
    onClose: () -> Unit,
) {
    val themes = remember { DashThemeRef.all }
    val carCount = themes.count { it.isCarTheme }
    val official = themes.count { it is DashThemeRef.Upstream && !it.theme.isCommunity }
    val community = themes.size - official - carCount

    Box(Modifier.fillMaxSize().background(Color(0xFA05080E))) {
        Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "经典主题",
                        color = CarColors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "CarOS 自研 $carCount 套 · 官方 $official 套 · 社区 $community 套 · 预览为示意数据",
                        color = CarColors.TextTertiary,
                        fontSize = 9.5.sp,
                    )
                }
                GhostPill("关闭") { onClose() }
            }

            Spacer(Modifier.height(9.dp))

            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                items(themes, key = { it.id }) { t ->
                    ThemeCell(
                        theme = t,
                        preview = preview,
                        selected = t == current,
                        onClick = { onPick(t) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeCell(
    theme: DashThemeRef,
    preview: TelemetrySnapshot,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    var thumb by remember(theme) { mutableStateOf(LegacyThumbnails.cached(theme)) }

    LaunchedEffect(theme) {
        if (thumb == null) thumb = LegacyThumbnails.get(ctx, preview, theme)
    }

    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) CarColors.SurfaceElevated else CarColors.Surface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) CarColors.Accent else CarColors.Outline,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick)
            .padding(5.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            val image: ImageBitmap? = thumb
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = theme.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text("…", color = CarColors.TextTertiary, fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            theme.displayName,
            color = if (selected) CarColors.Accent else CarColors.TextPrimary,
            fontSize = 10.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            buildString {
                append(theme.shortTag)
                // 这两类主题缺数据就只剩空白，提前标出来，别让人选了才发现
                if (theme.needsMap) append(" · 需地图")
                if (theme.needsGear) append(" · 需档位")
            },
            color = CarColors.TextTertiary,
            fontSize = 8.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/* ------------------------------ 小组件 ------------------------------ */

@Composable
private fun GhostPill(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0x33FFFFFF))
            .border(1.dp, Color(0x59FFFFFF), RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Medium)
    }
}

/* ------------------------------ 数据 ------------------------------ */

/**
 * 画廊预览用的示意数据。
 *
 * 只用于缩略图——真实仪表永远用 [VehicleTelemetry]，未连接就显示 `--`。
 * 没有这个的话，未连接时 33 张缩略图全是黑底，根本没法挑主题。
 */
private fun sampleSnapshot(): TelemetrySnapshot = TelemetrySnapshot(
    speedKmh = 32.0,
    headingDegrees = 0.0,
    hasGPSFix = true,
    maxSpeedKmh = 47.0,
    tripDistanceKm = 8.42,
    tripDurationSec = 1_830.0,
    telemetrySource = TelemetrySource.VEHICLE_BLE,
    vehiclePowerWatts = 2_840.0,
    peakPowerWatts = 4_200.0,
    vehicleBatteryPercent = 76,
    vehicleBatteryVoltage = 51.2,
    batterySourceKind = BatterySourceKind.VEHICLE_BLE,
    vehicleRangeKm = 41.5,
    vehicleMainPowerOn = true,
    bleConnected = true,
    batteryLevel = 0.76,
    dashboardConnected = true,
    maxScaleKmh = 80.0,
    tirePressure = TirePressureReading(
        frontPressureBar = 2.4,
        frontTemperatureC = 28.0,
        rearPressureBar = 2.5,
        rearTemperatureC = 29.0,
    ),
    vehicleTripDistanceKm = 8.42,
    vehicleRunningTimeSec = 1_830.0,
)

/* ------------------------------ 持久化 ------------------------------ */

internal object LegacyThemePrefs {
    private const val PREFS = "caros_legacy_dashboard"
    private const val KEY = "theme"

    fun load(ctx: Context): DashThemeRef {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return DashThemeRef.byId(raw) ?: DashThemeRef.Upstream(DashboardTheme.CYBER_SPORT)
    }

    fun save(ctx: Context, theme: DashThemeRef) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, theme.id).apply()
    }
}
