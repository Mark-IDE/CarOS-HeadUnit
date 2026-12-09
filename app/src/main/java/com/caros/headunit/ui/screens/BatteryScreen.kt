package com.caros.headunit.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.ble.BmsDevice
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.bms.BMSConnectionState
import com.zyfzsi.ninebotdash.core.bms.BMSKind
import com.zyfzsi.ninebotdash.core.bms.BMSTelemetry
import java.util.Locale

/**
 * 电池页：直连换电电池的保护板，只读电量与状态。
 *
 * 换电电池的 BMS 基本都是"私有协议 + 各家模组"的组合，没有统一标准，所以这一页的重点是
 * **可诊断**：列出周围所有 BLE 设备、按广播特征猜协议、连上之后把收发报文原文摊开。
 * 猜不中时可以换协议重连；真读不出来，用户把报文发过来就能补一个驱动。
 */
@Composable
fun BatteryScreen(vm: VehicleViewModel) {
    val devices by vm.bmsDevices.collectAsStateWithLifecycle()
    val scanning by vm.bmsScanning.collectAsStateWithLifecycle()
    val state by vm.bmsState.collectAsStateWithLifecycle()
    val telemetry by vm.bmsTelemetry.collectAsStateWithLifecycle()
    val kind by vm.bmsKind.collectAsStateWithLifecycle()
    val logs by vm.bmsLog.collectAsStateWithLifecycle()
    val connectedName by vm.bmsConnectedName.collectAsStateWithLifecycle()

    // 进页面自动尝试重连一次上次的电池：换电场景下车一上电就该有数
    var autoTried by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!autoTried) {
            autoTried = true
            val saved = vm.savedBms
            if (saved != null && saved.autoConnect && state !is BMSConnectionState.Connected) {
                vm.reconnectSavedBms()
            }
        }
    }

    BatteryScreenContent(
        state = state,
        devices = devices,
        scanning = scanning,
        telemetry = telemetry,
        kind = kind,
        logs = logs,
        connectedName = connectedName,
        savedName = vm.savedBms?.name.orEmpty(),
        savedAddress = vm.savedBms?.address.orEmpty(),
        onScan = { vm.startBmsScan() },
        onDisconnect = { vm.disconnectBms() },
        onConnect = { dev, k -> vm.connectBms(dev, k) },
        onPickKind = { vm.switchBmsKind(it) },
        onReconnectSaved = { vm.reconnectSavedBms() },
        onClearLog = { vm.clearBmsLog() },
    )
}

@Composable
internal fun BatteryScreenContent(
    state: BMSConnectionState,
    devices: List<BmsDevice>,
    scanning: Boolean,
    telemetry: BMSTelemetry,
    kind: BMSKind,
    logs: List<String>,
    connectedName: String,
    savedName: String,
    savedAddress: String,
    onScan: () -> Unit,
    onDisconnect: () -> Unit,
    onConnect: (BmsDevice, BMSKind) -> Unit,
    onPickKind: (BMSKind) -> Unit,
    onReconnectSaved: () -> Unit,
    onClearLog: () -> Unit,
) {
    val connected = state is BMSConnectionState.Connected
    var showRaw by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ---- 顶部条 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.BatteryFull, null, tint = CarColors.Success, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(8.dp))
            Text("电池", color = CarColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(12.dp))
            StatusChip(state)
            if (connected && connectedName.isNotBlank()) {
                Spacer(Modifier.width(8.dp))
                Text(connectedName, color = CarColors.TextTertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            if (connected) {
                PillButton("断开") { onDisconnect() }
            } else {
                PillButton(if (scanning) "扫描中…" else "扫描附近设备", icon = true) {
                    if (!scanning) onScan()
                }
            }
        }

        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {

            // ---- 左：SOC / 读数 ----
            Column(Modifier.weight(0.42f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionCard(Modifier.fillMaxWidth().weight(1f)) {
                    if (connected) {
                        ConnectedLeft(telemetry, kindLabel = telemetry.detectedKind?.displayName, state = state)
                    } else {
                        DisconnectedLeft(
                            savedName = savedName,
                            savedAddress = savedAddress,
                            state = state,
                            onReconnect = onReconnectSaved,
                            onScan = onScan,
                        )
                    }
                }
            }

            // ---- 右：设备列表 / 详细读数 ----
            Column(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (connected) {
                    SectionCard(Modifier.fillMaxWidth().weight(1f)) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("实时读数", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.weight(1f))
                                Text("只读 · 每 3 秒", color = CarColors.TextTertiary, fontSize = 10.sp)
                            }
                            DetailGrid(telemetry)
                            Spacer(Modifier.weight(1f))
                            KindRow(kind, onPick = onPickKind)
                        }
                    }
                } else {
                    SectionCard(Modifier.fillMaxWidth().weight(1f)) {
                        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("附近设备", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(8.dp))
                                Text("${devices.size} 台", color = CarColors.TextTertiary, fontSize = 10.sp)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    if (scanning) "正在搜索…" else "点设备直连",
                                    color = CarColors.TextTertiary, fontSize = 10.sp,
                                )
                            }
                            if (devices.isEmpty()) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Filled.BluetoothSearching, null, tint = CarColors.TextTertiary, modifier = Modifier.size(30.dp))
                                        Text(
                                            if (scanning) "把电池从车里拿出来靠近车机，效果更好" else "点右上角「扫描附近设备」",
                                            color = CarColors.TextTertiary, fontSize = 11.sp,
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(devices, key = { it.address }) { dev ->
                                        DeviceRow(dev, kind) { onConnect(dev, kind) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- 底部：原始报文（诊断用）----
        RawLogBar(
            logs = logs,
            expanded = showRaw,
            onToggle = { showRaw = !showRaw },
            onClear = onClearLog,
        )
    }
}

// ------------------------------------------------------------------ 左侧

@Composable
private fun ConnectedLeft(t: BMSTelemetry, kindLabel: String?, state: BMSConnectionState) {
    val soc = t.socPercent?.takeIf { it in 0..100 }
    Column(
        Modifier.fillMaxSize().padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            SocRing(soc)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            MiniPair("电压", t.packVoltageVolts?.let { String.format(Locale.US, "%.1f V", it) } ?: "--")
            MiniPair("电流", t.currentAmps?.let { String.format(Locale.US, "%+.1f A", it) } ?: "--")
            MiniPair("功率", t.dischargePowerWatts?.let { String.format(Locale.US, "%.0f W", it) } ?: "--")
        }
        if (t.socPercent == null) {
            Text(
                "已连上，但还没解析出电量——换一种协议试试",
                color = CarColors.Warning, fontSize = 10.sp,
            )
        } else if (kindLabel != null) {
            Text(kindLabel, color = CarColors.TextTertiary, fontSize = 10.sp)
        }
        if (state is BMSConnectionState.Error) {
            Text(state.message, color = CarColors.Danger, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DisconnectedLeft(
    savedName: String,
    savedAddress: String,
    state: BMSConnectionState,
    onReconnect: () -> Unit,
    onScan: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("直连电池保护板", color = CarColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "换电电池的电量由保护板（BMS）自己算。车机通过蓝牙直接问 BMS 要，不经过换电柜、也不联网。",
            color = CarColors.TextSecondary, fontSize = 11.sp, lineHeight = 16.sp,
        )
        if (savedName.isNotBlank() || savedAddress.isNotBlank()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(CarColors.SurfaceHigh)
                    .clickable { onReconnect() }
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("上次连接", color = CarColors.TextTertiary, fontSize = 9.sp)
                Text(savedName.ifBlank { savedAddress }, color = CarColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("点这里直接重连", color = CarColors.Accent, fontSize = 10.sp)
            }
        }
        Text("能识别的保护板", color = CarColors.TextTertiary, fontSize = 9.sp)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BMSKind.concreteKinds.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { k -> ProtocolBadge(k.shortBadge, Modifier.weight(1f)) }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }

        if (state is BMSConnectionState.Error) {
            Text(
                "连接失败：${state.message}",
                color = CarColors.Danger, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "换过电池的话，MAC 会变——重新扫描一次；还是不行就换协议重试。",
                color = CarColors.TextTertiary, fontSize = 9.sp, lineHeight = 13.sp,
            )
        }

        Spacer(Modifier.weight(1f))
        Text(
            "提示：悦来、小哈这类换电电池常见的是嘉佰达 / 达锂 / 极空的模组方案；" +
                "如果扫到但读不出，先换协议，再看下面「原始报文」。",
            color = CarColors.TextTertiary, fontSize = 10.sp, lineHeight = 15.sp,
        )
    }
}

@Composable
private fun ProtocolBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .background(CarColors.SurfaceHigh)
            .padding(vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = CarColors.TextSecondary, fontSize = 9.sp)
    }
}

@Composable
private fun SocRing(soc: Int?) {
    val color = when {
        soc == null -> CarColors.TextTertiary
        soc <= 15 -> CarColors.Danger
        soc <= 35 -> CarColors.Warning
        else -> CarColors.Success
    }
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        // 车机屏高差别很大（480 到 600+），固定 150dp 在小屏会顶到边、大屏又显小
        val diameter = minOf(maxWidth, maxHeight) * 0.94f
        Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 12.dp.toPx()
            val inset = stroke / 2f
            val arcSize = Size(size.width - stroke, size.height - stroke)
            drawArc(
                color = CarColors.Outline,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            if (soc != null) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(color.copy(alpha = 0.55f), color, color.copy(alpha = 0.55f))),
                    startAngle = 135f,
                    sweepAngle = 270f * (soc / 100f),
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    soc?.toString() ?: "--",
                    color = if (soc == null) CarColors.TextTertiary else CarColors.TextPrimary,
                    fontSize = 46.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text("%", color = color, fontSize = 13.sp, modifier = Modifier.padding(start = 2.dp, bottom = 10.dp))
            }
            Text("剩余电量", color = CarColors.TextTertiary, fontSize = 10.sp)
        }
        }
    }
}

@Composable
private fun MiniPair(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = CarColors.TextTertiary, fontSize = 9.sp)
    }
}

// ------------------------------------------------------------------ 右侧详情

@Composable
private fun DetailGrid(t: BMSTelemetry) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoTile("剩余容量", t.remainingCapacityAh?.let { String.format(Locale.US, "%.1f Ah", it) } ?: "--", Modifier.weight(1f))
        InfoTile("设计容量", t.designCapacityAh?.let { String.format(Locale.US, "%.1f Ah", it) } ?: "--", Modifier.weight(1f))
        InfoTile("循环次数", t.cycleCount?.toString() ?: "--", Modifier.weight(1f))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoTile("最高单体", t.maxCellVolts?.let { String.format(Locale.US, "%.3f V", it) } ?: "--", Modifier.weight(1f))
        InfoTile("最低单体", t.minCellVolts?.let { String.format(Locale.US, "%.3f V", it) } ?: "--", Modifier.weight(1f))
        InfoTile(
            "压差",
            t.deltaCellMillivolts?.let { "$it mV" } ?: "--",
            Modifier.weight(1f),
            accent = t.deltaCellMillivolts?.let { if (it > 80) CarColors.Warning else null },
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val temp = t.temperaturesC.filter { it > -40 && it < 120 }
        InfoTile("电芯温度", if (temp.isEmpty()) "--" else String.format(Locale.US, "%.0f~%.0f ℃", temp.min(), temp.max()), Modifier.weight(1f))
        InfoTile("MOS 温度", t.mosfetTempC?.let { String.format(Locale.US, "%.0f ℃", it) } ?: "--", Modifier.weight(1f))
        InfoTile("单体串数", t.cellCount?.toString() ?: if (t.cellVoltagesVolts.isEmpty()) "--" else "${t.cellVoltagesVolts.size}S", Modifier.weight(1f))
    }
    // MOS / 均衡压成一行：小屏上车机只有 480px 高，多一行就会把协议选择顶出卡片
    Text(
        listOfNotNull(
            t.dischargeMosfetOn?.let { "放电 MOS " + if (it) "导通" else "断开" },
            t.chargeMosfetOn?.let { "充电 MOS " + if (it) "导通" else "断开" },
            t.balancingActive?.let { "均衡 " + if (it) "工作中" else "空闲" },
        ).joinToString("   ·   ").ifBlank { "MOS 状态 --" },
        color = when {
            t.dischargeMosfetOn == false || t.chargeMosfetOn == false -> CarColors.Danger
            else -> CarColors.TextSecondary
        },
        fontSize = 10.sp,
    )
    val faults = listOfNotNull(
        t.faultSummary?.takeIf { it.isNotBlank() },
        (t.faultCode.takeIf { it != 0L })?.let { "故障码 0x${it.toString(16).uppercase(Locale.US)}" },
        t.deviceModel?.let { "型号 $it" },
        t.firmwareVersion?.let { "固件 $it" },
        t.detectedProtocolLabel,
    )
    if (faults.isNotEmpty()) {
        Text(
            faults.joinToString(" · "),
            color = if (t.faultSummary != null || t.faultCode != 0L) CarColors.Warning else CarColors.TextTertiary,
            fontSize = 10.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun KindRow(current: BMSKind, onPick: (BMSKind) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("协议", color = CarColors.TextTertiary, fontSize = 9.sp)
        (listOf(BMSKind.AUTO) + BMSKind.concreteKinds).forEach { k ->
            val selected = k == current
            Box(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) CarColors.Accent.copy(alpha = 0.16f) else CarColors.SurfaceHigh)
                    .border(1.dp, if (selected) CarColors.Accent else Color.Transparent, RoundedCornerShape(50))
                    .clickable { if (!selected) onPick(k) }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    if (k == BMSKind.AUTO) "自动" else k.shortBadge,
                    color = if (selected) CarColors.Accent else CarColors.TextSecondary,
                    fontSize = 9.sp,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(dev: BmsDevice, kind: BMSKind, onClick: () -> Unit) {
    val accent = if (dev.looksLikeBms) CarColors.Success else CarColors.TextTertiary
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CarColors.SurfaceHigh)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    dev.displayName,
                    color = CarColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                if (dev.guessKind != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "疑似 ${dev.guessKind.shortBadge}",
                        color = CarColors.Success, fontSize = 8.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(CarColors.Success.copy(alpha = 0.12f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
            Text(
                listOfNotNull(
                    dev.address,
                    if (dev.services.isNotEmpty()) dev.serviceSummary else null,
                ).joinToString(" · "),
                color = CarColors.TextTertiary, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Text("${dev.rssi} dBm", color = accent, fontSize = 9.sp)
        Spacer(Modifier.width(8.dp))
        Text("连接", color = CarColors.Accent, fontSize = 10.sp)
    }
}

// ------------------------------------------------------------------ 报文日志

@Composable
private fun RawLogBar(
    logs: List<String>,
    expanded: Boolean,
    onToggle: () -> Unit,
    onClear: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CarColors.Surface)
            .border(1.dp, CarColors.Outline, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().clickable { onToggle() }, verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (expanded) "原始报文（点这里收起）" else "原始报文 · TX/RX 十六进制（点这里展开）",
                color = CarColors.TextSecondary, fontSize = 10.sp,
            )
            Spacer(Modifier.weight(1f))
            Text("${logs.size} 条", color = CarColors.TextTertiary, fontSize = 9.sp)
            Spacer(Modifier.width(10.dp))
            Text("清空", color = CarColors.TextTertiary, fontSize = 9.sp, modifier = Modifier.clickable { onClear() })
        }
        if (expanded) {
            Spacer(Modifier.height(4.dp))
            val logScroll = rememberScrollState()
            Column(Modifier.fillMaxWidth().heightIn(max = 110.dp).verticalScroll(logScroll)) {
                if (logs.isEmpty()) {
                    Text("连上之后这里会出现收发的原始字节", color = CarColors.TextTertiary, fontSize = 9.sp)
                } else {
                    logs.takeLast(60).forEach { line ->
                        Text(
                            line,
                            color = if (line.contains("] TX")) CarColors.Accent else CarColors.TextSecondary,
                            fontSize = 8.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 通用小组件

@Composable
private fun StatusChip(state: BMSConnectionState) {
    val (text, color) = when (state) {
        BMSConnectionState.Disconnected -> "未连接" to CarColors.TextTertiary
        BMSConnectionState.Scanning -> "扫描中" to CarColors.Accent
        BMSConnectionState.Connecting -> "连接中" to CarColors.Accent
        is BMSConnectionState.Connected -> "已连接" to CarColors.Success
        is BMSConnectionState.Reconnecting -> "重连中" to CarColors.Warning
        is BMSConnectionState.Error -> "连接失败" to CarColors.Danger
    }
    Text(
        text,
        color = color,
        fontSize = 9.sp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun PillButton(text: String, icon: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(CarColors.SurfaceHigh)
            .border(1.dp, CarColors.Outline, RoundedCornerShape(50))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon) {
            Icon(Icons.Filled.Refresh, null, tint = CarColors.Accent, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(5.dp))
        }
        Text(text, color = CarColors.Accent, fontSize = 10.sp)
    }
}

@Composable
private fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CarColors.Surface)
            .border(1.dp, CarColors.Outline, RoundedCornerShape(12.dp)),
    ) {
        content()
    }
}

@Composable
private fun InfoTile(label: String, value: String, modifier: Modifier = Modifier, accent: Color? = null) {
    Column(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(CarColors.SurfaceHigh)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(label, color = CarColors.TextTertiary, fontSize = 9.sp)
        Text(
            value,
            color = accent ?: CarColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
