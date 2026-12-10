package com.caros.headunit.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caros.headunit.ble.ControllerReader
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.controller.ControllerCatalog
import com.zyfzsi.ninebotdash.core.controller.ControllerProfile
import com.zyfzsi.ninebotdash.core.controller.ControllerTelemetry
import java.util.Locale

/**
 * 本次会话的峰值。
 *
 * 用它给大数字画一根相对量程条：控制器不上报「额定母线电流」，
 * 所以横条只能拿自己的峰值当满量程。这不是精度问题，是**不给假的满量程**——
 * 画一条「50A 到顶」而实际额定 80A，比不画更误导。
 */
data class ControllerPeaks(
    val voltage: Double? = null,
    val busCurrent: Double? = null,
    val phaseCurrent: Double? = null,
) {
    companion object {
        fun bump(old: Double?, value: Double?): Double? = when {
            value == null -> old
            old == null -> value
            else -> maxOf(old, value)
        }
    }
}

/**
 * 外接控制器读数页（只读）。
 *
 * 分成两层：[ControllerScreen] 管连接，[ControllerContent] 只管画。
 * 分开是为了能在单元测试里灌一组假遥测直接渲染——不然验证布局就得推一台真车过来。
 *
 * 页面顺序是「先给结论，再给细节，最后给证据」：
 * 顶部三个大数字是用户真正要看的（母线电压、母线电流、相线电流），
 * 中间一排是其余参数，右侧是状态、帧计数和**原始帧**。
 *
 * 全程没有任何写参数的入口。这不是「暂时没做」，是刻意不做：
 * 改母线电流、改弱磁、触发自学习都会让车在下一秒失控，那属于厂商调试工具的职责。
 */
@Composable
fun ControllerScreen(
    address: String,
    deviceName: String,
    initial: ControllerProfile,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    var profile by remember { mutableStateOf(initial) }
    var state by remember { mutableStateOf(ControllerReader.State.IDLE) }
    var detail by remember { mutableStateOf<String?>(null) }
    var telemetry by remember { mutableStateOf<ControllerTelemetry?>(null) }
    var peaks by remember { mutableStateOf(ControllerPeaks()) }
    var frameCount by remember { mutableStateOf(0) }
    val frames = remember { mutableStateListOf<String>() }
    val reader = remember { ControllerReader(ctx) }

    // 换协议就整条重连：控制器不会在一条连接里换帧格式
    DisposableEffect(address, profile.id) {
        telemetry = null
        peaks = ControllerPeaks()
        frames.clear()
        frameCount = 0
        reader.onState = { s, d -> state = s; detail = d }
        reader.onTelemetry = { t ->
            telemetry = t
            peaks = ControllerPeaks(
                voltage = ControllerPeaks.bump(peaks.voltage, t.voltageV),
                busCurrent = ControllerPeaks.bump(peaks.busCurrent, t.busCurrentA),
                phaseCurrent = ControllerPeaks.bump(peaks.phaseCurrent, t.phaseCurrentA),
            )
        }
        reader.onFrame = { hex ->
            frames.add(hex)
            while (frames.size > 8) frames.removeAt(0)
            frameCount++
        }
        reader.connect(address, profile)
        onDispose { reader.close() }
    }

    ControllerContent(
        profile = profile,
        state = state,
        detail = detail,
        telemetry = telemetry,
        frames = frames,
        frameCount = frameCount,
        deviceName = deviceName,
        address = address,
        onSelectProtocol = { if (it.id != profile.id) { profile = it; detail = null } },
        onRetry = {
            detail = null
            telemetry = null
            frames.clear()
            frameCount = 0
            reader.connect(address, profile)
        },
        onBack = onBack,
        peaks = peaks,
        modifier = modifier,
    )
}

/** 纯展示层：给定状态和读数就画，不碰蓝牙。 */
@Composable
internal fun ControllerContent(
    profile: ControllerProfile,
    state: ControllerReader.State,
    detail: String?,
    telemetry: ControllerTelemetry?,
    frames: List<String>,
    frameCount: Int,
    deviceName: String,
    address: String,
    onSelectProtocol: (ControllerProfile) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    peaks: ControllerPeaks = ControllerPeaks(),
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val accent = Color(profile.colorHex)

    Column(modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        // ── 标题行 ──
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Icon(Icons.Filled.Bolt, null, tint = accent, modifier = Modifier.size(20.dp))
            Text("外接控制器", color = CarColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                deviceName.ifBlank { address },
                color = CarColors.TextTertiary, fontSize = 10.sp, maxLines = 1,
            )
            // 只读不是一句口号，写在标题旁边
            Box(
                Modifier.clip(CircleShape)
                    .background(CarColors.Success.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text("只读 · 不写参数", color = CarColors.Success, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
            }

            Spacer(Modifier.weight(1f))

            // 协议切换：广播名猜错了、或者固件换了协议，靠这里手动改
            ControllerCatalog.all.forEach { p ->
                val on = p.id == profile.id
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (on) Color(p.colorHex).copy(alpha = 0.18f) else CarColors.SurfaceHigh)
                        .clickable { onSelectProtocol(p) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        p.shortName,
                        color = if (on) Color(p.colorHex) else CarColors.TextTertiary,
                        fontSize = 10.5.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(CarColors.SurfaceHigh)
                    .clickable(onClick = onBack).padding(horizontal = 11.dp, vertical = 6.dp),
            ) { Text("返回", color = CarColors.TextSecondary, fontSize = 11.sp) }
        }

        Spacer(Modifier.height(8.dp))

        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // ── 主区：三个大数字 + 其余参数 ──
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // 三张卡固定 148dp：撑满会把数字和说明拉到两头，中间空出两百像素，
                // 在车机上看像没加载完。
                Row(Modifier.fillMaxWidth().height(148.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigMetric(
                        title = "母线电压",
                        value = telemetry?.voltageV,
                        digits = 1,
                        unit = "V",
                        accent = Color(0xFF4FC3F7),
                        uncertain = telemetry?.unitUncertain == true && telemetry?.voltageV != null,
                        rawHint = telemetry?.rawCounts?.get("母线电压原始值")?.toString()
                            ?.takeIf { telemetry?.voltageV == null },
                        peak = peaks.voltage,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    BigMetric(
                        title = "母线电流",
                        value = telemetry?.busCurrentA,
                        digits = 1,
                        unit = "A",
                        accent = CarColors.Accent,
                        uncertain = telemetry?.unitUncertain == true && telemetry?.busCurrentA != null,
                        rawHint = telemetry?.rawCounts?.get("母线电流原始值")?.toString()
                            ?.takeIf { telemetry?.busCurrentA == null },
                        peak = peaks.busCurrent,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    BigMetric(
                        title = "相线电流",
                        value = telemetry?.phaseCurrentA,
                        digits = 0,
                        unit = "A",
                        accent = Color(0xFFFFB74D),
                        uncertain = telemetry?.unitUncertain == true && telemetry?.phaseCurrentA != null,
                        rawHint = telemetry?.rawCounts?.get("相线电流原始值")?.toString()
                            ?.takeIf { telemetry?.phaseCurrentA == null },
                        peak = peaks.phaseCurrent,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }

                CarCard(Modifier.fillMaxWidth(), padding = 10) {
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SmallMetric("转速", telemetry?.rpm?.toString(), "rpm", Modifier.weight(1f))
                            SmallMetric("控制器温度", telemetry?.controllerTempC?.toString(), "℃", Modifier.weight(1f))
                            SmallMetric("电机温度", telemetry?.motorTempC?.toString(), "℃", Modifier.weight(1f))
                            SmallMetric("功率", telemetry?.powerW?.let { fmt(it, 0) }, "W", Modifier.weight(1f))
                            SmallMetric("挡位", telemetry?.gear?.toString(), "", Modifier.weight(1f))
                            SmallMetric("转把", telemetry?.throttlePercent?.toString(), "%", Modifier.weight(1f))
                        }
                        FaultLine(telemetry)
                    }
                }

                // 原始值是协议核对唯一的硬证据：换算错了，看原始值就知道错在哪一步
                CarCard(Modifier.fillMaxWidth().weight(1f), padding = 10) {
                    Column(Modifier.fillMaxSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("原始值", color = CarColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "  换算前的计数值 · 反馈时一起复制",
                                color = CarColors.TextTertiary, fontSize = 8.5.sp, maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        val counts = telemetry?.rawCounts.orEmpty()
                        if (counts.isEmpty()) {
                            Text(
                                "还没有原始值。收到可解析的帧之后，这里会列出每个字段的计数值和分母。",
                                color = CarColors.TextTertiary, fontSize = 9.sp, lineHeight = 13.sp,
                            )
                        } else {
                            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                items(counts.entries.toList()) { (key, value) ->
                                    Row(Modifier.fillMaxWidth()) {
                                        Text(
                                            key,
                                            color = CarColors.TextTertiary,
                                            fontSize = 9.sp,
                                            maxLines = 1,
                                            modifier = Modifier.width(96.dp),
                                        )
                                        Text(
                                            value.toString(),
                                            color = CarColors.TextSecondary,
                                            fontSize = 9.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // ── 右侧：状态 + 原始帧 ──
            Column(Modifier.width(292.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                StatusCard(state, detail, profile, frames.size, onRetry)

                CarCard(Modifier.fillMaxWidth().weight(1f), padding = 9) {
                    Column(Modifier.fillMaxSize()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("原始帧", color = CarColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "  最近 ${frames.size} 条 · 共 $frameCount",
                                color = CarColors.TextTertiary, fontSize = 9.sp,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        if (frames.isEmpty()) {
                            Text(
                                "还没有数据帧。若一直空着，多半是协议或特征对不上——"
                                    + "把下面的诊断信息发我，我按你的固件再调。",
                                color = CarColors.TextTertiary, fontSize = 9.5.sp, lineHeight = 14.sp,
                            )
                        } else {
                            LazyColumn(
                                Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                                reverseLayout = true,
                            ) {
                                items(frames.reversed()) { hex ->
                                    Text(
                                        hex,
                                        color = CarColors.TextSecondary,
                                        fontSize = 8.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 2,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Button(
                            onClick = {
                                copyToClipboard(
                                    ctx,
                                    "CarOS 控制器诊断",
                                    buildDiagnostics(address, deviceName, profile, state, telemetry, frames),
                                )
                            },
                            modifier = Modifier.fillMaxWidth().height(34.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CarColors.Accent,
                                contentColor = Color(0xFF00141A),
                            ),
                            contentPadding = PaddingValues(horizontal = 6.dp),
                        ) {
                            Icon(Icons.Filled.ContentCopy, null, Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("复制诊断信息", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** 大数字卡。没读到就画横条占位，读到了但缩放没把握就标「未标定」。 */
@Composable
private fun BigMetric(
    title: String,
    value: Double?,
    digits: Int,
    unit: String,
    accent: Color,
    uncertain: Boolean,
    rawHint: String?,
    peak: Double?,
    modifier: Modifier = Modifier,
) {
    val text = value?.let { fmt(it, digits) }
    // 横条拿「本次峰值」当满量程。控制器不上报额定值，凭空画一根 50A 到顶
    // 比不画更糟——有人会拿它当保护阈值看。
    val ratio = if (value != null && peak != null && peak > 0.01) {
        (value / peak).coerceIn(0.0, 1.0).toFloat()
    } else {
        0f
    }
    CarCard(modifier, padding = 10) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = CarColors.TextSecondary, fontSize = 10.5.sp)
                if (uncertain) {
                    Text(" 未标定", color = CarColors.Warning, fontSize = 8.sp)
                }
            }
            if (text != null) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text,
                        color = accent,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        " $unit",
                        color = accent.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }
            } else {
                DashPair(accent.copy(alpha = 0.35f))
            }
            Column {
                // 轨道一直画着：空态也留一根底槽，卡片高度才稳
                Box(
                    Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                        .background(CarColors.SurfaceHigh),
                ) {
                    if (ratio > 0f) {
                        Box(
                            Modifier.fillMaxWidth(ratio).fillMaxHeight()
                                .background(accent.copy(alpha = 0.85f)),
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Text(
                    when {
                        text != null && uncertain -> "缩放未标定，仅参考"
                        text != null && peak != null -> "本次峰值 " + fmt(peak, digits) + " $unit"
                        text != null -> "实时读数"
                        rawHint != null -> "原始值 $rawHint，单位待核"
                        else -> "读不到"
                    },
                    color = CarColors.TextTertiary,
                    fontSize = 8.5.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun DashPair(color: Color) {
    Row(
        Modifier.height(46.dp).padding(bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        repeat(2) {
            Box(Modifier.width(15.dp).height(5.dp).clip(RoundedCornerShape(2.5.dp)).background(color))
        }
    }
}

@Composable
private fun SmallMetric(label: String, value: String?, unit: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, color = CarColors.TextTertiary, fontSize = 8.5.sp, maxLines = 1)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                value ?: "--",
                color = if (value != null) CarColors.TextPrimary else CarColors.TextTertiary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (unit.isNotEmpty()) {
                Text(" $unit", color = CarColors.TextTertiary, fontSize = 8.5.sp)
            }
        }
    }
}

/**
 * 故障一行。
 *
 * 只显示码值和置位，不翻译成「过流 / 霍尔故障」——两家厂商的位定义都没公开，
 * 猜错一位就会让人去拆不该拆的东西。
 */
@Composable
private fun FaultLine(telemetry: ControllerTelemetry?) {
    val code = telemetry?.faultCode
    val bits = telemetry?.faultBits.orEmpty()
    val healthy = code != null && code == 0L
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(6.dp).clip(CircleShape).background(
                when {
                    telemetry == null || code == null -> CarColors.TextTertiary
                    healthy -> CarColors.Success
                    else -> CarColors.Danger
                },
            ),
        )
        Text(
            when {
                telemetry == null -> "故障：未连接"
                code == null -> "故障：本帧没带这个字段"
                healthy -> "故障：无"
                else -> "故障码 0x" + code.toString(16).uppercase(Locale.US).padStart(8, '0') +
                    " · 置位 " + bits.joinToString(",") { "b$it" }
            },
            color = if (healthy) CarColors.TextSecondary else CarColors.TextPrimary,
            fontSize = 10.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun StatusCard(
    state: ControllerReader.State,
    detail: String?,
    profile: ControllerProfile,
    frames: Int,
    onRetry: () -> Unit,
) {
    val (label, color) = when (state) {
        ControllerReader.State.IDLE -> "未连接" to CarColors.TextTertiary
        ControllerReader.State.CONNECTING -> "连接中…" to CarColors.Warning
        ControllerReader.State.DISCOVERING -> "读服务…" to CarColors.Warning
        ControllerReader.State.SUBSCRIBING -> "订阅通知…" to CarColors.Warning
        ControllerReader.State.READING -> "读数中" to CarColors.Success
        ControllerReader.State.NO_DATA -> "连上但没有数据帧" to CarColors.Warning
        ControllerReader.State.FAILED -> "连接失败" to CarColors.Danger
    }
    CarCard(Modifier.fillMaxWidth(), padding = 10) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(color))
                Text(label, color = color, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.weight(1f))
                if (state == ControllerReader.State.FAILED || state == ControllerReader.State.NO_DATA) {
                    OutlinedButton(
                        onClick = onRetry,
                        modifier = Modifier.height(26.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("重连", fontSize = 10.sp) }
                }
            }
            Text(
                detail ?: profile.note,
                color = CarColors.TextTertiary,
                fontSize = 9.sp,
                lineHeight = 13.sp,
                maxLines = 2,
            )
            if (state == ControllerReader.State.NO_DATA) {
                Text(
                    "收到 $frames 帧但解析不出遥测：多数是协议不对，试试点上面的另一个协议。",
                    color = CarColors.Warning, fontSize = 9.sp, lineHeight = 13.sp,
                )
            }
        }
    }
}

private fun fmt(value: Double, digits: Int): String =
    if (digits == 0) value.toInt().toString() else String.format(Locale.US, "%.${digits}f", value)

/** 复制出去的诊断块：够我看懂「哪一步断了」。 */
private fun buildDiagnostics(
    address: String,
    deviceName: String,
    profile: ControllerProfile,
    state: ControllerReader.State,
    telemetry: ControllerTelemetry?,
    frames: List<String>,
): String = buildString {
    appendLine("# CarOS 控制器读数诊断")
    appendLine("- 设备: ${deviceName.ifBlank { "(无名)" }} · $address")
    appendLine("- 协议: ${profile.displayName}（${profile.protocol.id}）")
    appendLine("- 服务: ${profile.serviceUuid() ?: "全服务探测"}")
    appendLine("- 状态: $state")
    appendLine("- 帧数: ${frames.size}")
    appendLine()
    appendLine("## 解析结果")
    if (telemetry == null) {
        appendLine("（没有可用的遥测）")
    } else {
        appendLine("- 母线电压: ${telemetry.voltageV ?: "读不到"} V")
        appendLine("- 母线电流: ${telemetry.busCurrentA ?: "读不到"} A")
        appendLine("- 相线电流: ${telemetry.phaseCurrentA ?: "读不到"} A")
        appendLine("- 转速: ${telemetry.rpm ?: "读不到"} rpm")
        appendLine("- 控制器温度: ${telemetry.controllerTempC ?: "读不到"} ℃")
        appendLine("- 电机温度: ${telemetry.motorTempC ?: "读不到"} ℃")
        appendLine("- 挡位: ${telemetry.gear ?: "读不到"} · 转把: ${telemetry.throttlePercent ?: "读不到"}%")
        appendLine("- 功率: ${telemetry.powerW ?: "读不到"} W")
        appendLine("- 故障码: ${telemetry.faultCode?.let { "0x" + it.toString(16).uppercase(Locale.US) } ?: "读不到"}")
        if (telemetry.rawCounts.isNotEmpty()) {
            appendLine("- 原始值: " + telemetry.rawCounts.entries.joinToString { "${it.key}=${it.value}" })
        }
        telemetry.notes.forEach { appendLine("- 备注: $it") }
    }
    appendLine()
    appendLine("## 原始帧（旧 → 新）")
    frames.forEach { appendLine(it) }
}

private fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, "已复制，粘贴发出去即可", Toast.LENGTH_SHORT).show()
}
