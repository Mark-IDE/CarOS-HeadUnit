package com.caros.headunit.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.data.BleDevice
import com.caros.headunit.data.VehicleTelemetry
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.components.LevelBar
import com.caros.headunit.ui.components.SectionTitle
import com.caros.headunit.ui.components.StatTile
import com.caros.headunit.ui.components.StatusPill
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEConnectionState
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEPairingState
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattSnapshot

@Composable
fun VehicleScreen(
    vm: VehicleViewModel,
    modifier: Modifier = Modifier,
    /** 点了控制器设备：不走配对，直接进只读读数页。 */
    onOpenController: (BleDevice) -> Unit = {},
) {
    val devices by vm.devices.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val pairing by vm.pairing.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val hasSaved by vm.hasSavedCredential.collectAsStateWithLifecycle()
    val log by vm.log.collectAsStateWithLifecycle()
    val generic by vm.genericResult.collectAsStateWithLifecycle()

    val connected = connection is NinebotBLEConnectionState.Connected

    // 电池保护板直连时，电量以 BMS 为准（换电电池的 SOC 由 BMS 自己算，比整车估算准）
    val bmsTelemetry by vm.bmsTelemetry.collectAsStateWithLifecycle()
    val bmsState by vm.bmsState.collectAsStateWithLifecycle()
    val bmsSoc = bmsTelemetry.socPercent
        ?.takeIf { it in 0..100 && bmsState is com.zyfzsi.ninebotdash.core.bms.BMSConnectionState.Connected }

    Row(
        modifier.fillMaxSize().padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 左：连接管理（窄栏，避免挤压右侧遥测）
        Column(
            Modifier.width(272.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConnectionCard(
                connection = connection,
                scanning = scanning,
                hasSaved = hasSaved,
                hasPermission = vm.hasBlePermissions(),
                onScan = { vm.startScan() },
                onStopScan = { vm.stopScan() },
                onConnectSaved = { vm.connectSaved() },
                onDisconnect = { vm.disconnect() },
            )

            PairingCard(
                pairing = pairing,
                onCancel = { vm.cancelPairing() },
            )

            GenericProbeCard(generic)

            DeviceList(
                modifier = Modifier.weight(1f),
                devices = devices,
                scanning = scanning,
                onPick = { dev ->
                    if (dev.controllerId != null) onOpenController(dev) else vm.openDevice(dev)
                },
            )
        }

        // 右：实时遥测 + 日志
        Column(
            Modifier.weight(1f).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TelemetryPanel(telemetry = telemetry, connected = connected, bmsSoc = bmsSoc)
            LogPanel(log = log, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun ConnectionCard(
    connection: NinebotBLEConnectionState,
    scanning: Boolean,
    hasSaved: Boolean,
    hasPermission: Boolean,
    onScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnectSaved: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val (color, label, icon) = when (connection) {
        is NinebotBLEConnectionState.Connected -> Triple(CarColors.Success, "已连接", Icons.Filled.BluetoothConnected)
        is NinebotBLEConnectionState.Connecting -> Triple(CarColors.Warning, "连接中…", Icons.Filled.BluetoothSearching)
        is NinebotBLEConnectionState.Authenticating -> Triple(CarColors.Warning, "验证车辆…", Icons.Filled.BluetoothSearching)
        is NinebotBLEConnectionState.Reconnecting -> Triple(CarColors.Warning, "重连中…", Icons.Filled.BluetoothSearching)
        is NinebotBLEConnectionState.KeyInvalid -> Triple(CarColors.Danger, "凭证失效", Icons.Filled.Bluetooth)
        is NinebotBLEConnectionState.Error -> Triple(CarColors.Danger, "连接异常", Icons.Filled.Bluetooth)
        else -> Triple(CarColors.TextSecondary, "未连接", Icons.Filled.Bluetooth)
    }
    val active = connection.isActive

    CarCard(Modifier.fillMaxWidth(), padding = 12) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Box(
                    Modifier.size(32.dp).clip(CircleShape).background(color.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(icon, null, tint = color, modifier = Modifier.size(18.dp)) }
                Column(Modifier.weight(1f)) {
                    Text("车辆连接", color = CarColors.TextPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        connection.statusText,
                        color = CarColors.TextSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                    )
                }
                StatusPill(label, color)
            }

            if (!hasPermission) {
                Callout("需要蓝牙权限才能扫描与连接车辆。", CarColors.Warning)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) {
                    CompactButton(
                        text = "断开",
                        icon = Icons.Filled.LinkOff,
                        container = CarColors.Danger.copy(alpha = 0.18f),
                        content = CarColors.Danger,
                        modifier = Modifier.weight(1f),
                        onClick = onDisconnect,
                    )
                } else {
                    CompactButton(
                        text = if (scanning) "停止扫描" else "扫描车辆",
                        icon = if (scanning) Icons.Filled.Refresh else Icons.Filled.BluetoothSearching,
                        container = CarColors.Accent,
                        content = Color(0xFF00141A),
                        modifier = Modifier.weight(1f),
                        enabled = hasPermission,
                        onClick = if (scanning) onStopScan else onScan,
                    )
                }
                CompactOutlineButton(
                    text = "已存凭证",
                    icon = Icons.Filled.Link,
                    modifier = Modifier.weight(1f),
                    enabled = hasSaved && !active,
                    onClick = onConnectSaved,
                )
            }
        }
    }
}

@Composable
private fun CompactButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    container: Color,
    content: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        enabled = enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content,
            disabledContainerColor = CarColors.SurfaceElevated,
            disabledContentColor = CarColors.TextTertiary,
        ),
    ) {
        Icon(icon, null, Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 11.5.sp, maxLines = 1)
    }
}

@Composable
private fun CompactOutlineButton(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(34.dp),
        enabled = enabled,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = CarColors.Accent,
            disabledContentColor = CarColors.TextTertiary,
        ),
    ) {
        Icon(icon, null, Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 11.5.sp, maxLines = 1)
    }
}

@Composable
private fun PairingCard(pairing: NinebotBLEPairingState, onCancel: () -> Unit) {
    AnimatedVisibility(visible = pairing !is NinebotBLEPairingState.Idle) {
        val isFailed = pairing is NinebotBLEPairingState.Failed
        val isSuccess = pairing is NinebotBLEPairingState.Succeeded
        val color = when {
            isFailed -> CarColors.Danger
            isSuccess -> CarColors.Success
            else -> CarColors.Accent
        }
        CarCard(Modifier.fillMaxWidth(), padding = 12) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Key, null, tint = color, modifier = Modifier.size(16.dp))
                    Text("一键配对", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(pairing.statusText, color = CarColors.TextSecondary, fontSize = 11.sp)
                if (pairing is NinebotBLEPairingState.ReadyForButtonPress) {
                    Callout("请短按车上 P 键确认（剩余 ${pairing.remainingSeconds}s）", CarColors.Accent)
                }
                if (pairing.isActive) {
                    CompactOutlineButton(text = "取消配对", icon = Icons.Filled.LinkOff, onClick = onCancel)
                }
            }
        }
    }
}

@Composable
internal fun GenericProbeCard(snap: StandardGattSnapshot?) {
    AnimatedVisibility(visible = snap != null) {
        val s = snap ?: return@AnimatedVisibility
        CarCard(Modifier.fillMaxWidth(), padding = 12) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(Color(s.brand.colorHex)))
                    Text(
                        "${s.brand.shortName} · 探测结果",
                        color = CarColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                if (s.hasAnyReading) {
                    s.model?.let { ProbeRow("型号", it) }
                    s.serial?.let { ProbeRow("序列号", it) }
                    s.firmware?.let { ProbeRow("固件", it) }
                    s.batteryPercent?.let { ProbeRow("电量", "$it%") }
                    s.advertisedSpeedKmh?.let { ProbeRow("车速", "%.1f km/h".format(it)) }
                } else {
                    // 读不到就把原因说清楚，别让用户以为卡住了
                    Text(
                        "${s.brand.shortName}未暴露标准 GATT 服务，私有协议未公开",
                        color = CarColors.Warning,
                        fontSize = 9.5.sp,
                    )
                }
                if (s.servicesSeen.isNotEmpty()) {
                    Text(
                        "已读服务：" + s.servicesSeen.joinToString(" / "),
                        color = CarColors.TextTertiary,
                        fontSize = 9.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ProbeRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = CarColors.TextTertiary, fontSize = 9.5.sp)
        Text(value, color = CarColors.TextPrimary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun DeviceList(
    modifier: Modifier,
    devices: List<BleDevice>,
    scanning: Boolean,
    onPick: (BleDevice) -> Unit,
) {
    CarCard(modifier.fillMaxWidth(), padding = 12) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle("附近车辆", trailing = if (scanning) "扫描中…" else "${devices.size} 台", compact = true)
            if (devices.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (scanning) "正在搜索附近车辆…" else "点击「扫描车辆」发现设备",
                        color = CarColors.TextTertiary,
                        fontSize = 11.sp,
                    )
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(devices, key = { it.address }) { dev ->
                        DeviceRow(dev, onClick = { onPick(dev) })
                    }
                }
            }
        }
    }
}

@Composable
internal fun DeviceRow(dev: BleDevice, onClick: () -> Unit) {
    val brandColor = Color(dev.brandColor)
    val canPair = dev.supportsPairing
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CarColors.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // 品牌色竖条：扫一眼就能区分「这排是九号还是别的牌子」
        Box(
            Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(brandColor),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            // 设备名独占一行：九号的广播名是 14 位车架号，和品牌标挤一行必被截
            Text(
                dev.name.ifBlank { "未知设备" },
                color = CarColors.TextPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                BrandTag(dev.brandShort, brandColor)
                // 九号的广播名就是车架号，地址行再写一遍 SN 是重复信息
                Text(
                    buildString {
                        append(dev.address)
                        val sn = dev.sn
                        if (!sn.isNullOrBlank() && !dev.name.equals(sn, ignoreCase = true)) {
                            append("  ·  ").append(sn)
                        }
                    },
                    color = CarColors.TextTertiary,
                    fontSize = 9.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
        Text("${dev.rssi}", color = CarColors.TextSecondary, fontSize = 9.sp, maxLines = 1, softWrap = false)
        // 三档文案：能走配对握手的写「配对」，外接控制器写「读数」，
        // 其余写「探测」——点下去只是读标准 GATT，不会建立整车会话。
        // 磨成同一个词会让人以为控制器也能配对，进去等半天连不上。
        val action = when {
            dev.controllerId != null -> "读数"
            canPair -> "配对"
            else -> "探测"
        }
        Box(
            Modifier
                .clip(CircleShape)
                .background(if (canPair) CarColors.Accent else brandColor.copy(alpha = 0.18f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                action,
                color = if (canPair) Color(0xFF00141A) else brandColor,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun BrandTag(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(text, color = color, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun TelemetryPanel(telemetry: VehicleTelemetry, connected: Boolean, bmsSoc: Int? = null) {
    CarCard(Modifier.fillMaxWidth(), padding = 14) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("实时遥测", compact = true)
                StatusPill(if (connected) "实时" else "无数据", if (connected) CarColors.Success else CarColors.TextTertiary)
            }

            // 主指标：车速
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    "%.1f".format(telemetry.speedKmh),
                    color = CarColors.TextPrimary,
                    fontSize = 48.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text("km/h", color = CarColors.Accent, fontSize = 13.sp, modifier = Modifier.padding(start = 5.dp, bottom = 9.dp))
            }

            val shownSoc = bmsSoc ?: telemetry.batteryPercent
            LevelBar(
                fraction = shownSoc / 100f,
                fill = when {
                    shownSoc <= 15 -> CarColors.Danger
                    shownSoc <= 35 -> CarColors.Warning
                    bmsSoc != null -> CarColors.Accent
                    else -> CarColors.Success
                },
                height = 6,
            )

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(
                    if (bmsSoc != null) "电池电量" else "电量",
                    "${shownSoc}", "%", Modifier.weight(1f),
                    accent = if (bmsSoc != null) CarColors.Accent else CarColors.Success,
                    valueSize = 20,
                )
                StatTile("续航", "%.0f".format(telemetry.rangeKm), "km", Modifier.weight(1f), valueSize = 20)
                StatTile("功率", "${telemetry.powerWatts}", "W", Modifier.weight(1f), valueSize = 20)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("电压", "%.1f".format(telemetry.batteryVoltage), "V", Modifier.weight(1f), valueSize = 18)
                StatTile("总里程", "%.1f".format(telemetry.odometerKm), "km", Modifier.weight(1f), valueSize = 18)
                StatTile("本次里程", "%.2f".format(telemetry.tripDistanceKm), "km", Modifier.weight(1f), valueSize = 18)
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile("电机转速", "${telemetry.motorRpm}", "rpm", Modifier.weight(1f), valueSize = 17)
                StatTile("电机温度", "${telemetry.motorTempC}", "°C", Modifier.weight(1f), valueSize = 17)
                StatTile("运行时长", formatDuration(telemetry.runningTimeSec), "", Modifier.weight(1f), valueSize = 17)
            }
        }
    }
}

@Composable
private fun LogPanel(log: List<String>, modifier: Modifier) {
    CarCard(modifier.fillMaxWidth(), padding = 12) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            SectionTitle("连接日志", trailing = "${log.size}", compact = true)
            if (log.isEmpty()) {
                Text("暂无日志", color = CarColors.TextTertiary, fontSize = 10.5.sp)
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    log.takeLast(30).forEach { line ->
                        Text("· $line", color = CarColors.TextSecondary, fontSize = 10.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun Callout(text: String, color: Color) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.10f))
            .border(1.dp, color.copy(alpha = 0.30f), RoundedCornerShape(8.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp),
    ) { Text(text, color = color, fontSize = 10.5.sp) }
}

private fun formatDuration(sec: Int): String {
    if (sec <= 0) return "--"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return if (h > 0) "${h}h${m}m" else "${m}m"
}
