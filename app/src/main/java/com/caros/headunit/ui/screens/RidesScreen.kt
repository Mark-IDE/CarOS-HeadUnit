package com.caros.headunit.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Eco
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.data.rides.Badge
import com.caros.headunit.data.rides.BadgeStore
import com.caros.headunit.data.rides.BadgeTier
import com.caros.headunit.data.rides.LaunchTimer
import com.caros.headunit.data.rides.RideRecord
import com.caros.headunit.data.rides.RideSummary
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.theme.CarColors
import java.util.Locale

internal enum class RideTab(val label: String) {
    LOG("骑行日志"),
    BADGES("成就徽章"),
    LAUNCH("零百计时"),
}

/**
 * 骑行日志：把每次骑行落成记录，配成就与加速计时。
 *
 * 数据全部来自本机的真实遥测——没有 GPS 轨迹、没有倾角，因为九号的 BLE 协议
 * 只给速度/功率/电量/里程。宁可少画一块图，也不编数据。
 */
@Composable
fun RidesScreen(vm: VehicleViewModel, onBack: () -> Unit) {
    val rides by vm.rides.collectAsStateWithLifecycle()
    val summary by vm.rideSummary.collectAsStateWithLifecycle()
    val badges by vm.badges.collectAsStateWithLifecycle()
    val launch by vm.launchState.collectAsStateWithLifecycle()
    val best by vm.bestLaunch.collectAsStateWithLifecycle()
    val history by vm.launchHistory.collectAsStateWithLifecycle()
    val live by vm.rideLive.collectAsStateWithLifecycle()

    RidesScreenContent(
        rides = rides,
        summary = summary,
        badges = badges,
        launch = launch,
        bestLaunchSec = best,
        launchHistory = history,
        recording = live.recording,
        liveKm = live.distanceKm,
        onDelete = { vm.deleteRide(it) },
        onResetLaunch = { vm.resetLaunch() },
        onBack = onBack,
    )
}

@Composable
internal fun RidesScreenContent(
    rides: List<RideRecord>,
    summary: RideSummary,
    badges: List<BadgeStore.Unlocked>,
    launch: LaunchTimer.State,
    bestLaunchSec: Double,
    launchHistory: List<Double>,
    recording: Boolean,
    liveKm: Double,
    onDelete: (Long) -> Unit,
    onResetLaunch: () -> Unit,
    onBack: () -> Unit,
    initialTab: RideTab = RideTab.LOG,
) {
    var tab by remember { mutableStateOf(initialTab) }
    var selectedStart by remember { mutableStateOf(0L) }
    val unlocked = remember(badges) { badges.map { it.badge.id }.toSet() }
    val selected = rides.firstOrNull { it.startMs == selectedStart } ?: rides.firstOrNull()

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        // 标题行
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("骑行日志", color = CarColors.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            Text(
                if (recording) String.format(Locale.US, "记录中 · %.2f km", liveKm) else "本机保存，不上传",
                color = if (recording) CarColors.Success else CarColors.TextTertiary,
                fontSize = 10.sp,
            )
            Spacer(Modifier.weight(1f))
            TopStat("累计", String.format(Locale.US, "%.1f", summary.totalKm), "km")
            TopStat("次数", summary.count.toString(), "次")
            TopStat("徽章", "${unlocked.size}/${Badge.entries.size}", "")
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(CarColors.SurfaceHigh)
                    .clickable(onClick = onBack).padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Text("返回", color = CarColors.TextSecondary, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(8.dp))

        // Tab
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RideTab.entries.forEach { t ->
                val on = t == tab
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (on) CarColors.Accent.copy(alpha = 0.16f) else CarColors.Surface)
                        .clickable { tab = t }
                        .padding(horizontal = 13.dp, vertical = 5.dp),
                ) {
                    Text(
                        t.label,
                        color = if (on) CarColors.Accent else CarColors.TextTertiary,
                        fontSize = 11.5.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        Spacer(Modifier.height(9.dp))

        when (tab) {
            RideTab.LOG -> LogTab(rides, selected, onPick = { selectedStart = it }, onDelete = onDelete)
            RideTab.BADGES -> BadgesTab(summary, unlocked)
            RideTab.LAUNCH -> LaunchTab(launch, bestLaunchSec, launchHistory, onResetLaunch)
        }
    }
}

@Composable
private fun TopStat(label: String, value: String, unit: String) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(label, color = CarColors.TextTertiary, fontSize = 9.sp, modifier = Modifier.padding(end = 4.dp, bottom = 2.dp))
        Text(value, color = CarColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        if (unit.isNotEmpty()) {
            Text(unit, color = CarColors.TextTertiary, fontSize = 9.sp, modifier = Modifier.padding(start = 2.dp, bottom = 2.dp))
        }
    }
}

// ---------------- 日志 ----------------

@Composable
private fun LogTab(
    rides: List<RideRecord>,
    selected: RideRecord?,
    onPick: (Long) -> Unit,
    onDelete: (Long) -> Unit,
) {
    if (rides.isEmpty()) {
        CarCard(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Filled.Route, null, tint = CarColors.TextTertiary, modifier = Modifier.size(34.dp))
                Spacer(Modifier.height(10.dp))
                Text("还没有骑行记录", color = CarColors.TextSecondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(5.dp))
                Text(
                    "连上车辆骑满 1 分钟、超过 200 米，就会自动记一条。",
                    color = CarColors.TextTertiary,
                    fontSize = 10.5.sp,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "只记速度、功率、电量、里程——这些是车端真实上报的。",
                    color = CarColors.TextTertiary,
                    fontSize = 10.5.sp,
                )
            }
        }
        return
    }

    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        // 左：记录列表
        Column(
            Modifier.width(246.dp).fillMaxHeight()
                .clip(RoundedCornerShape(14.dp)).background(CarColors.Surface)
                .padding(vertical = 6.dp),
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(rides, key = { it.startMs }) { r ->
                    val on = r.startMs == selected?.startMs
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (on) CarColors.Accent.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { onPick(r.startMs) }
                            .padding(horizontal = 9.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    r.dateLabel(),
                                    color = if (on) CarColors.TextPrimary else CarColors.TextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "  ${r.timeLabel()}",
                                    color = CarColors.TextTertiary,
                                    fontSize = 9.5.sp,
                                )
                            }
                            Text(
                                "${fmtKm(r.distanceKm)} km · ${fmtDur(r.durationSec)}",
                                color = CarColors.TextTertiary,
                                fontSize = 9.5.sp,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                "${r.peakPowerW}",
                                color = if (on) CarColors.Accent else CarColors.TextSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text("W 峰值", color = CarColors.TextTertiary, fontSize = 8.5.sp)
                        }
                    }
                }
            }
        }

        // 右：详情
        if (selected != null) {
            RideDetail(selected, Modifier.weight(1f), onDelete)
        }
    }
}

@Composable
private fun RideDetail(r: RideRecord, modifier: Modifier, onDelete: (Long) -> Unit) {
    val bands = remember(r.startMs) { r.powerBands() }

    Column(modifier.fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 头部
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(r.dateLabel(), color = CarColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "  ${r.timeLabel()} 出发",
                        color = CarColors.TextTertiary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
                Text(
                    if (r.socStart != null && r.socEnd != null) {
                        "电量 ${r.socStart}% → ${r.socEnd}%"
                    } else {
                        "本次未取到电量"
                    },
                    color = CarColors.TextTertiary,
                    fontSize = 9.5.sp,
                )
            }
            Row(
                Modifier.clip(RoundedCornerShape(9.dp)).background(CarColors.SurfaceHigh)
                    .clickable { onDelete(r.startMs) }.padding(horizontal = 9.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Filled.Delete, null, tint = CarColors.Danger, modifier = Modifier.size(13.dp))
                Text("删除", color = CarColors.Danger, fontSize = 10.sp)
            }
        }

        // 曲线：高度由剩余空间决定。写死 88dp 时，中文字体行高比估算的大，
        // 底部「这趟花了多少」会被切掉半张卡。
        CarCard(Modifier.fillMaxWidth().weight(1f, fill = true), padding = 10) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("功率曲线", color = CarColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.weight(1f))
                    if (bands == null) {
                        Text("采样不足，未生成", color = CarColors.TextTertiary, fontSize = 9.sp)
                    } else {
                        Text(
                            "峰值 ${r.peakPowerW}W · 均耗 ${r.avgPowerW}W",
                            color = CarColors.TextTertiary,
                            fontSize = 9.sp,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                PowerCurve(r, Modifier.fillMaxWidth().weight(1f))
            }
        }

        // 四格关键数
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DetailCell("里程", fmtKm(r.distanceKm), "km", Modifier.weight(1f))
            DetailCell("时长", fmtDur(r.durationSec), "", Modifier.weight(1f))
            DetailCell("均速", String.format(Locale.US, "%.1f", r.avgSpeedKmh), "km/h", Modifier.weight(1f))
            DetailCell("最高", String.format(Locale.US, "%.0f", r.maxSpeedKmh), "km/h", Modifier.weight(1f))
            DetailCell("峰值", r.peakPowerW.toString(), "W", Modifier.weight(1f), CarColors.Warning)
            DetailCell("回充", String.format(Locale.US, "%.0f", r.regenWh), "Wh", Modifier.weight(1f), CarColors.Accent)
        }

        // 功率画像 + 账单
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CarCard(Modifier.weight(1.15f), padding = 10) {
                Column {
                    Text("功率画像", color = CarColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    if (bands == null) {
                        Text("曲线太短，算不出占比", color = CarColors.TextTertiary, fontSize = 9.5.sp)
                    } else {
                        BandBar(bands)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            RideRecord.BAND_LABELS.forEachIndexed { i, label ->
                                Text(
                                    "$label ${(bands[i] * 100).toInt()}%",
                                    color = BandColors[i],
                                    fontSize = 9.sp,
                                )
                            }
                        }
                    }
                }
            }

            CarCard(Modifier.weight(1f), padding = 10) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("这趟花了多少", color = CarColors.TextSecondary, fontSize = 10.sp, fontWeight = FontWeight.Medium)
                    CostRow("电耗", String.format(Locale.US, "%.1f Wh/km", r.whPerKm))
                    CostRow("电费", String.format(Locale.US, "%.2f 元", r.costYuan()), CarColors.Success)
                    CostRow("同样的路开油车", String.format(Locale.US, "%.2f 元", r.fuelCostYuan()), CarColors.Warning)
                }
            }
        }
    }
}

@Composable
private fun DetailCell(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier,
    accent: Color = CarColors.TextPrimary,
) {
    Column(
        modifier.clip(RoundedCornerShape(11.dp)).background(CarColors.Surface).padding(horizontal = 9.dp, vertical = 7.dp),
    ) {
        Text(label, color = CarColors.TextTertiary, fontSize = 8.5.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            if (unit.isNotEmpty()) {
                Text(unit, color = CarColors.TextTertiary, fontSize = 8.5.sp, modifier = Modifier.padding(start = 2.dp, bottom = 2.dp))
            }
        }
    }
}

@Composable
private fun CostRow(label: String, value: String, color: Color = CarColors.TextSecondary) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = CarColors.TextTertiary, fontSize = 9.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 四档功率占比堆叠条。宽度按比例分，最小给 2px，免得 1% 的档位完全看不见。 */
@Composable
private fun BandBar(bands: FloatArray) {
    Row(
        Modifier.fillMaxWidth().height(10.dp).clip(CircleShape).background(CarColors.SurfaceElevated),
    ) {
        bands.forEachIndexed { i, f ->
            if (f <= 0f) return@forEachIndexed
            Box(
                Modifier.weight(f.coerceAtLeast(0.02f)).fillMaxHeight()
                    .background(BandColors[i]),
            )
        }
    }
}

private val BandColors = listOf(
    Color(0xFF3B4A63), // 滑行
    Color(0xFF2DD4BF), // 巡航
    Color(0xFFFBBF24), // 加速
    Color(0xFFF87171), // 爆发
)

/**
 * 功率曲线：填充面积 + 描边，另叠一条淡的车速线。
 *
 * 纵轴按本次峰值归一（最低按 1000W 算），这样 300W 的通勤和 4kW 的拉爆都画得满。
 */
@Composable
private fun PowerCurve(r: RideRecord, modifier: Modifier) {
    val n = r.curveSize
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (n < 2) {
            drawLine(
                color = CarColors.Outline,
                start = Offset(0f, h * 0.7f),
                end = Offset(w, h * 0.7f),
                strokeWidth = 1f,
            )
            return@Canvas
        }
        val scale = maxOf(r.peakPowerW.toFloat(), 1000f)
        val stepX = if (n > 1) w / (n - 1) else w

        // 网格：0 / 一半 / 满量程
        for (i in 0..2) {
            val y = h - h * i / 2f
            drawLine(CarColors.Outline.copy(alpha = 0.5f), Offset(0f, y), Offset(w, y), 1f)
        }

        val path = Path()
        val fill = Path()
        fill.moveTo(0f, h)
        for (i in 0 until n) {
            val p = r.curve[i * 2].coerceAtLeast(0f)
            val x = i * stepX
            val y = h - (p / scale).coerceIn(0f, 1f) * h * 0.92f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            fill.lineTo(x, y)
        }
        fill.lineTo(w, h)
        fill.close()

        drawPath(
            fill,
            brush = Brush.verticalGradient(
                listOf(CarColors.Accent.copy(alpha = 0.34f), CarColors.Accent.copy(alpha = 0.02f)),
            ),
        )
        drawPath(path, CarColors.Accent, style = Stroke(width = 1.8f, cap = StrokeCap.Round))

        // 车速线（淡）
        val speedPath = Path()
        val maxSpeed = maxOf(r.maxSpeedKmh.toFloat(), 20f)
        for (i in 0 until n) {
            val s = r.curve[i * 2 + 1].coerceAtLeast(0f)
            val x = i * stepX
            val y = h - (s / maxSpeed).coerceIn(0f, 1f) * h * 0.92f
            if (i == 0) speedPath.moveTo(x, y) else speedPath.lineTo(x, y)
        }
        drawPath(speedPath, Color(0xFF8FA3BF).copy(alpha = 0.42f), style = Stroke(width = 1f))
    }
}

// ---------------- 成就 ----------------

@Composable
private fun BadgesTab(summary: RideSummary, unlocked: Set<String>) {
    val done = Badge.entries.count { it.id in unlocked }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CarCard(Modifier.fillMaxWidth(), padding = 11) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Filled.EmojiEvents, null, tint = CarColors.Warning, modifier = Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("$done", color = CarColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        Text(" / ${Badge.entries.size} 枚", color = CarColors.TextTertiary, fontSize = 11.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(CarColors.SurfaceElevated)) {
                        Box(
                            Modifier.fillMaxHeight()
                                .fillMaxWidth(done / Badge.entries.size.toFloat())
                                .background(Brush.horizontalGradient(listOf(CarColors.AccentDim, CarColors.Accent))),
                        )
                    }
                }
                val near = remember(summary, unlocked) {
                    com.caros.headunit.data.rides.BadgeEngine.nearest(summary, unlocked)
                }
                if (near != null) {
                    Column(horizontalAlignment = Alignment.End) {
                        Text("最近的下一枚", color = CarColors.TextTertiary, fontSize = 8.5.sp)
                        Text(
                            "${near.first.title} · 还差 ${fmtRemain(near.first, near.second)}",
                            color = CarColors.Accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        // 3 行 × 6 列
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Badge.entries.chunked(6).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    row.forEach { b ->
                        BadgeCard(b, unlocked.contains(b.id), summary, Modifier.weight(1f))
                    }
                    repeat(6 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun BadgeCard(badge: Badge, unlocked: Boolean, summary: RideSummary, modifier: Modifier) {
    val tierColor = when (badge.tier) {
        BadgeTier.BRONZE -> Color(0xFFC08A5A)
        BadgeTier.SILVER -> Color(0xFFB8C4D4)
        BadgeTier.GOLD -> Color(0xFFFFC94D)
    }
    val frac = (badge.progress(summary) / badge.target).toFloat().coerceIn(0f, 1f)
    val tint = if (unlocked) tierColor else CarColors.TextSecondary.copy(alpha = 0.85f)

    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (unlocked) tierColor.copy(alpha = 0.10f) else CarColors.Surface)
            .padding(horizontal = 7.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape)
                .background(if (unlocked) tierColor.copy(alpha = 0.18f) else CarColors.SurfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            Icon(badgeIcon(badge), null, tint = tint, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.height(4.dp))
        Text(
            badge.title,
            color = if (unlocked) CarColors.TextPrimary else CarColors.TextSecondary,
            fontSize = 10.sp,
            fontWeight = if (unlocked) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(CarColors.SurfaceElevated)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(tint))
        }
    }
}

private fun badgeIcon(b: Badge): ImageVector = when (b) {
    Badge.FIRST_RIDE -> Icons.Filled.Flag
    Badge.DIST_10, Badge.DIST_100, Badge.DIST_500 -> Icons.Filled.Route
    Badge.PEAK_2K, Badge.PEAK_4K -> Icons.Filled.Bolt
    Badge.SPEED_40, Badge.SPEED_60 -> Icons.Filled.Speed
    Badge.BURST -> Icons.Filled.Whatshot
    Badge.NIGHT_OWL -> Icons.Filled.NightsStay
    Badge.EARLY_BIRD -> Icons.Filled.WbSunny
    Badge.STREAK_3, Badge.STREAK_7 -> Icons.Filled.LocalFireDepartment
    Badge.LAUNCH_50 -> Icons.Filled.Timer
    Badge.REGEN_HUNTER -> Icons.Filled.Replay
    Badge.CRUISE_KING -> Icons.Filled.Speed
    Badge.LONG_30 -> Icons.Filled.Straighten
    Badge.ECO_RIDER -> Icons.Filled.Eco
}

private fun fmtRemain(b: Badge, remain: Double): String = when (b) {
    Badge.DIST_10, Badge.DIST_100, Badge.DIST_500, Badge.LONG_30 -> String.format(Locale.US, "%.1f km", remain)
    Badge.PEAK_2K, Badge.PEAK_4K -> String.format(Locale.US, "%.0f W", remain)
    Badge.SPEED_40, Badge.SPEED_60 -> String.format(Locale.US, "%.0f km/h", remain)
    Badge.REGEN_HUNTER -> String.format(Locale.US, "%.0f Wh", remain)
    else -> String.format(Locale.US, "%.0f %s", remain, b.unit)
}

// ---------------- 加速计时 ----------------

@Composable
private fun LaunchTab(
    launch: LaunchTimer.State,
    best: Double,
    history: List<Double>,
    onReset: () -> Unit,
) {
    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CarCard(Modifier.weight(1.2f)) {
            Column(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val (big, sub, color) = when (launch.phase) {
                    LaunchTimer.Phase.IDLE ->
                        if (launch.aborted) Triple("作废", "30 秒没到 50，停车重来", CarColors.TextTertiary)
                        else Triple("待命", "保持静止，起步自动计时", CarColors.TextTertiary)
                    LaunchTimer.Phase.ARMED -> Triple("已预位", "一过 1km/h 就开始计时", CarColors.Success)
                    LaunchTimer.Phase.RUNNING ->
                        Triple(String.format(Locale.US, "%.1f", launch.elapsedSec), "冲向 50km/h", CarColors.Accent)
                    LaunchTimer.Phase.DONE ->
                        Triple(String.format(Locale.US, "%.2f", launch.resultSec), "秒 · 0 → 50km/h", CarColors.Warning)
                }
                Text(
                    big,
                    color = color,
                    fontSize = if (launch.phase == LaunchTimer.Phase.RUNNING ||
                        launch.phase == LaunchTimer.Phase.DONE
                    ) 62.sp else 34.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(sub, color = CarColors.TextTertiary, fontSize = 10.5.sp)

                Spacer(Modifier.height(14.dp))
                if (launch.phase == LaunchTimer.Phase.DONE) {
                    // 出了成绩就顺手给个参照：本机第几快、离最佳差多少
                    val sorted = remember(history) { history.sorted() }
                    val rank = sorted.indexOfFirst { kotlin.math.abs(it - launch.resultSec) < 0.005 } + 1
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        LaunchFact("本机排名", if (rank > 0) "#$rank" else "--")
                        LaunchFact(
                            "与最佳",
                            if (best > 0) String.format(Locale.US, "%+.2f s", launch.resultSec - best) else "--",
                            if (launch.resultSec <= best + 0.001) CarColors.Warning else CarColors.TextSecondary,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(
                        Modifier.clip(CircleShape).background(CarColors.Accent.copy(alpha = 0.16f))
                            .clickable(onClick = onReset).padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Text("收表", color = CarColors.Accent, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                } else {
                    // 没在测的时候告诉人怎么玩，比留一大片空白强
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LaunchStep("1", "停稳", "速度归零")
                        LaunchStep("2", "起步", "自动起表")
                        LaunchStep("3", "冲线", "50km/h 停表")
                    }
                }
            }
        }

        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CarCard(Modifier.fillMaxWidth(), padding = 11) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("本机最佳", color = CarColors.TextTertiary, fontSize = 9.sp)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                if (best > 0) String.format(Locale.US, "%.2f", best) else "--",
                                color = if (best > 0) CarColors.Warning else CarColors.TextTertiary,
                                fontSize = 26.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text("s", color = CarColors.TextTertiary, fontSize = 10.sp, modifier = Modifier.padding(start = 2.dp, bottom = 3.dp))
                        }
                    }
                    Text(
                        if (history.isEmpty()) "还没有成绩" else "共 ${history.size} 次",
                        color = CarColors.TextTertiary,
                        fontSize = 9.sp,
                    )
                }
            }

            CarCard(Modifier.fillMaxWidth().weight(1f), padding = 11) {
                Column {
                    Text("最近成绩", color = CarColors.TextTertiary, fontSize = 9.sp)
                    Spacer(Modifier.height(5.dp))
                    if (history.isEmpty()) {
                        Text(
                            "找个空旷直路，停稳后一把拉满。\n成绩会存在本机，不进排行榜。",
                            color = CarColors.TextTertiary,
                            fontSize = 10.sp,
                            lineHeight = 15.sp,
                        )
                    } else {
                        history.sorted().take(6).forEachIndexed { i, sec ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(
                                    "#${i + 1}",
                                    color = if (i == 0) CarColors.Warning else CarColors.TextTertiary,
                                    fontSize = 9.5.sp,
                                )
                                Spacer(Modifier.weight(1f))
                                Text(
                                    String.format(Locale.US, "%.2f s", sec),
                                    color = if (i == 0) CarColors.Warning else CarColors.TextSecondary,
                                    fontSize = 11.sp,
                                    fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "精度约 ±0.2s：BLE 遥测 2–5Hz，起步那半秒是插值猜的。当娱乐，别当数据。",
                        color = CarColors.TextTertiary.copy(alpha = 0.75f),
                        fontSize = 8.5.sp,
                        lineHeight = 12.sp,
                        textAlign = TextAlign.Start,
                    )
                }
            }
        }
    }
}

@Composable
private fun LaunchFact(label: String, value: String, color: Color = CarColors.TextSecondary) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = CarColors.TextTertiary, fontSize = 8.5.sp)
        Text(value, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun LaunchStep(index: String, title: String, hint: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(17.dp).clip(CircleShape).background(CarColors.Accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(index, color = CarColors.Accent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        Column {
            Text(title, color = CarColors.TextSecondary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = CarColors.TextTertiary, fontSize = 8.sp)
        }
    }
}

private fun fmtKm(v: Double): String = String.format(Locale.US, "%.2f", v)

private fun fmtDur(sec: Int): String {
    if (sec <= 0) return "--"
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return if (h > 0) "${h}h${m}m" else "${m}m"
}
