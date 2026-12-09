package com.caros.headunit.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Timer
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
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.components.LevelBar
import com.caros.headunit.ui.components.StatTile
import com.caros.headunit.ui.components.StatusPill
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.bms.BMSConnectionState
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEConnectionState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HomeScreen(
    vm: VehicleViewModel,
    modifier: Modifier = Modifier,
    onOpenVehicle: () -> Unit,
    onOpenMusic: () -> Unit,
    onOpenWeather: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBattery: () -> Unit,
    onOpenRides: () -> Unit,
) {
    val connection by vm.connection.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val connected = connection is NinebotBLEConnectionState.Connected

    // 直连了电池保护板就以 BMS 的电量为准——换电电池的 SOC 比整车估算更可信
    val bmsTelemetry by vm.bmsTelemetry.collectAsStateWithLifecycle()
    val bmsState by vm.bmsState.collectAsStateWithLifecycle()
    val bmsSoc = bmsTelemetry.socPercent
        ?.takeIf { it in 0..100 && bmsState is BMSConnectionState.Connected }
    val shownSoc = bmsSoc ?: telemetry.batteryPercent.takeIf { connected }

    val rides by vm.rides.collectAsStateWithLifecycle()

    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(1000)
        }
    }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    val dateFmt = remember { SimpleDateFormat("M月d日 EEEE", Locale.CHINA) }

    // 整屏不滚动：四段用 SpaceBetween 均分，保证任何车机高度下都完整可见。
    Column(
        modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // 顶部：时钟 + 连接状态
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(timeFmt.format(now), color = CarColors.TextPrimary, fontSize = 46.sp, fontWeight = FontWeight.Bold)
                Column(Modifier.padding(bottom = 6.dp)) {
                    Text(dateFmt.format(now), color = CarColors.TextSecondary, fontSize = 12.sp)
                    Text("CarOS 智能车机", color = CarColors.TextTertiary, fontSize = 10.sp)
                }
            }
            StatusPill(
                if (connected) "车辆已连接" else "车辆未连接",
                if (connected) CarColors.Success else CarColors.TextTertiary,
            )
        }

        // 车辆概览
        CarCard(Modifier.fillMaxWidth(), padding = 14) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 车速
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            if (connected) "%.0f".format(telemetry.speedKmh) else "--",
                            color = CarColors.TextPrimary,
                            fontSize = 44.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text("km/h", color = CarColors.Accent, fontSize = 12.sp, modifier = Modifier.padding(start = 5.dp, bottom = 8.dp))
                    }
                    StatusPill(
                        when (connection) {
                            is NinebotBLEConnectionState.Connected -> "实时数据"
                            else -> "进入车辆页连接"
                        },
                        if (connected) CarColors.Success else CarColors.TextTertiary,
                    )
                }
                Box(Modifier.width(1.dp).height(58.dp).background(CarColors.Outline))
                // 电量 / 续航
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        StatTile(
                            if (bmsSoc != null) "电池电量" else "电量",
                            shownSoc?.toString() ?: "--", "%",
                            Modifier.weight(1f),
                            accent = if (bmsSoc != null) CarColors.Accent else CarColors.Success,
                            valueSize = 26,
                        )
                        StatTile("续航", if (connected) "%.0f".format(telemetry.rangeKm) else "--", "km", Modifier.weight(1f), valueSize = 26)
                        StatTile("功率", if (connected) "${telemetry.powerWatts}" else "--", "W", Modifier.weight(1f), valueSize = 26)
                    }
                    LevelBar(
                        fraction = (shownSoc ?: 0) / 100f,
                        height = 6,
                        fill = when {
                            shownSoc == null -> CarColors.Outline
                            shownSoc <= 15 -> CarColors.Danger
                            shownSoc <= 35 -> CarColors.Warning
                            bmsSoc != null -> CarColors.Accent
                            else -> CarColors.Success
                        },
                    )
                }
            }
        }

        // 快捷入口
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickTile("车辆", "扫描·配对", Icons.Filled.BluetoothConnected, CarColors.Accent, Modifier.weight(1f), onOpenVehicle)
            QuickTile(
                "电池", if (bmsSoc != null) "已接保护板" else "BMS 直连",
                Icons.Filled.BatteryFull,
                if (bmsSoc != null) CarColors.Success else CarColors.TextSecondary,
                Modifier.weight(1f), onOpenBattery,
            )
            QuickTile("音乐", "本地·网易云", Icons.Filled.MusicNote, Color(0xFF8B5CF6), Modifier.weight(1f), onOpenMusic)
            QuickTile("天气", "多点位", Icons.Filled.Explore, Color(0xFF38BDF8), Modifier.weight(1f), onOpenWeather)
            QuickTile(
                "骑行",
                if (rides.isEmpty()) "日志·成就" else "${rides.size} 次记录",
                Icons.Filled.Timeline, CarColors.Warning, Modifier.weight(1f), onOpenRides,
            )
            QuickTile("设置", "权限·凭证", Icons.Filled.Settings, CarColors.TextSecondary, Modifier.weight(1f), onOpenSettings)
        }

        // 底部小指标
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MiniStat("总里程", if (connected) "%.1f km".format(telemetry.odometerKm) else "--", Icons.Filled.Route, Modifier.weight(1f))
            MiniStat("本次里程", if (connected) "%.2f km".format(telemetry.tripDistanceKm) else "--", Icons.Filled.Straighten, Modifier.weight(1f))
            MiniStat("骑行时长", if (connected) formatRideTime(telemetry.runningTimeSec) else "--", Icons.Filled.Timer, Modifier.weight(1f))
            MiniStat("电压", if (connected) "%.1f V".format(telemetry.batteryVoltage) else "--", Icons.Filled.Bolt, Modifier.weight(1f))
        }
    }
}

@Composable
private fun QuickTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CarColors.Surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(tint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp)) }
        Text(title, color = CarColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = CarColors.TextTertiary, fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun MiniStat(label: String, value: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CarColors.Surface)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 图标与标签同一行：之前图标单独一列、垂直居中于两行文字之间，看起来像压在标签上
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(icon, null, tint = CarColors.TextTertiary, modifier = Modifier.size(12.dp))
                Text(label, color = CarColors.TextTertiary, fontSize = 9.5.sp)
            }
            Text(value, color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/** 骑行时长（秒 → 1h20m / 45m）。 */
private fun formatRideTime(sec: Int): String {
    if (sec <= 0) return "--"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return if (h > 0) "${h}h${m}m" else "${m}m"
}
