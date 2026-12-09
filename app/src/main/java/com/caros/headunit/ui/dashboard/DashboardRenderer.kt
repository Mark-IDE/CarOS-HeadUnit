package com.caros.headunit.ui.dashboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caros.headunit.data.VehicleTelemetry
import com.caros.headunit.data.dashboard.DashFields
import com.caros.headunit.data.dashboard.DashWidget
import com.caros.headunit.data.dashboard.DashWidgetType
import com.caros.headunit.data.dashboard.DashboardPack
import com.caros.headunit.ui.components.LevelBar
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** 解析包内颜色（#RRGGBB / #AARRGGBB），非法时回退。 */
fun parseDashColor(raw: String?, fallback: Color): Color {
    if (raw.isNullOrBlank()) return fallback
    val s = raw.trim().removePrefix("#")
    return runCatching {
        when (s.length) {
            6 -> Color((0xFF000000L or s.toLong(16)).toInt())
            8 -> Color(s.toLong(16).toInt())
            else -> fallback
        }
    }.getOrDefault(fallback)
}

/**
 * 声明式仪表盘渲染器：把一个 [DashboardPack] 按 12×6（或包自定义）栅格铺满整屏。
 * 所有尺寸都从单元格推算，所以同一份包在不同车机分辨率下比例一致。
 */
@Composable
fun DashboardRenderer(
    pack: DashboardPack,
    telemetry: VehicleTelemetry,
    connected: Boolean,
    modifier: Modifier = Modifier,
) {
    val background = parseDashColor(pack.theme.background, Color(0xFF080B12))
    val accent = parseDashColor(pack.theme.accent, Color(0xFF00E5FF))
    val textColor = parseDashColor(pack.theme.text, Color(0xFFEAF2FF))
    val muted = parseDashColor(pack.theme.muted, Color(0xFF8FA3BF))
    val cardColor = parseDashColor(pack.theme.card, Color(0xFF111725))

    BoxWithConstraints(modifier.background(background)) {
        val gap = 8.dp
        val pad = 10.dp
        val cols = pack.cols.coerceAtLeast(1)
        val rows = pack.rows.coerceAtLeast(1)
        val usableW = (maxWidth - pad * 2 - gap * (cols - 1).toFloat()).coerceAtLeast(1.dp)
        val usableH = (maxHeight - pad * 2 - gap * (rows - 1).toFloat()).coerceAtLeast(1.dp)
        val cellW = usableW / cols.toFloat()
        val cellH = usableH / rows.toFloat()

        pack.widgets.forEach { widget ->
            Box(
                Modifier
                    .offset(
                        x = pad + (cellW + gap) * widget.x.toFloat(),
                        y = pad + (cellH + gap) * widget.y.toFloat(),
                    )
                    .size(
                        width = cellW * widget.w.toFloat() + gap * (widget.w - 1).toFloat(),
                        height = cellH * widget.h.toFloat() + gap * (widget.h - 1).toFloat(),
                    )
            ) {
                WidgetView(widget, telemetry, connected, accent, textColor, muted, cardColor)
            }
        }
    }
}

@Composable
private fun WidgetView(
    widget: DashWidget,
    t: VehicleTelemetry,
    connected: Boolean,
    accent: Color,
    textColor: Color,
    muted: Color,
    cardColor: Color,
) {
    val tint = widget.accent?.let { parseDashColor(it, accent) } ?: accent
    Box(
        Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(14.dp))
            .background(if (widget.card) cardColor else Color.Transparent)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        when (widget.type) {
            DashWidgetType.SPEED -> SpeedWidget(widget, t, connected, tint, textColor, muted)
            DashWidgetType.METRIC -> MetricWidget(widget, t, connected, tint, textColor, muted)
            DashWidgetType.BAR -> BarWidget(widget, t, connected, tint, textColor, muted)
            DashWidgetType.RING -> RingWidget(widget, t, connected, tint, textColor, muted)
            DashWidgetType.TEXT -> TextWidget(widget, tint, textColor, muted)
            DashWidgetType.CLOCK -> ClockWidget(widget, textColor, muted)
            DashWidgetType.STATUS -> StatusWidget(widget, connected, textColor, muted)
        }
    }
}

@Composable
private fun SpeedWidget(
    widget: DashWidget,
    t: VehicleTelemetry,
    connected: Boolean,
    accent: Color,
    textColor: Color,
    muted: Color,
) {
    val maxSpeed = widget.max ?: 60.0
    val speed = if (connected) t.speedKmh else null
    val fraction = ((speed ?: 0.0) / maxSpeed).coerceIn(0.0, 1.0).toFloat()
    val style = widget.style ?: "ring"
    val label = widget.label ?: "车速"
    val unit = widget.unit ?: "km/h"

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val h = maxHeight.value
        if (style == "ring" || style == "arc") {
            val side = min(maxWidth.value, maxHeight.value)
            Canvas(Modifier.size(side.dp)) {
                val stroke = size.minDimension * 0.055f
                val radius = (size.minDimension - stroke) / 2f
                val topLeft = Offset(
                    (size.width - radius * 2f) / 2f,
                    (size.height - radius * 2f) / 2f,
                )
                val arcSize = Size(radius * 2f, radius * 2f)
                drawArc(
                    color = accent.copy(alpha = 0.12f),
                    startAngle = 135f,
                    sweepAngle = 270f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                if (fraction > 0.001f) {
                    drawArc(
                        color = accent,
                        startAngle = 135f,
                        sweepAngle = 270f * fraction,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    speed?.let { "%.0f".format(it) } ?: "--",
                    color = textColor,
                    fontSize = fontOf(h * 0.26f, 16f, 96f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    unit,
                    color = accent,
                    fontSize = fontOf(h * 0.075f, 8f, 20f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 4.dp, bottom = h.dp * 0.05f),
                )
            }
            if (style != "plain") {
                Text(
                    label,
                    color = muted,
                    fontSize = fontOf(h * 0.065f, 7f, 16f),
                    letterSpacing = 1.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MetricWidget(
    widget: DashWidget,
    t: VehicleTelemetry,
    connected: Boolean,
    accent: Color,
    textColor: Color,
    muted: Color,
) {
    val def = DashFields.of(widget.field) ?: return
    val raw = if (connected) DashFields.valueOf(def.key, t) else null
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight.value
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            Text(
                widget.label ?: def.label,
                color = muted,
                fontSize = fontOf(h * 0.15f, 8f, 15f),
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    raw?.let { DashFields.format(def, it) } ?: "--",
                    color = textColor,
                    fontSize = fontOf(h * 0.34f, 14f, 64f),
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    widget.unit ?: def.unit,
                    color = accent,
                    fontSize = fontOf(h * 0.14f, 7f, 16f),
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(start = 3.dp, bottom = h.dp * 0.04f),
                )
            }
        }
    }
}

@Composable
private fun BarWidget(
    widget: DashWidget,
    t: VehicleTelemetry,
    connected: Boolean,
    accent: Color,
    textColor: Color,
    muted: Color,
) {
    val def = DashFields.of(widget.field) ?: return
    val value = if (connected) DashFields.valueOf(def.key, t) else null
    val max = widget.max ?: def.max
    val fraction = ((value ?: 0.0) / max).coerceIn(0.0, 1.0).toFloat()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight.value
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(widget.label ?: def.label, color = muted, fontSize = fontOf(h * 0.19f, 7f, 13f), maxLines = 1)
                Text(
                    value?.let { DashFields.format(def, it) + (widget.unit ?: def.unit) } ?: "--",
                    color = textColor,
                    fontSize = fontOf(h * 0.19f, 7f, 13f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            LevelBar(
                fraction = fraction,
                fill = accent,
                track = accent.copy(alpha = 0.12f),
                height = 6,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
    }
}

@Composable
private fun RingWidget(
    widget: DashWidget,
    t: VehicleTelemetry,
    connected: Boolean,
    accent: Color,
    textColor: Color,
    muted: Color,
) {
    val def = DashFields.of(widget.field) ?: return
    val value = if (connected) DashFields.valueOf(def.key, t) else null
    val max = widget.max ?: def.max
    val fraction = ((value ?: 0.0) / max).coerceIn(0.0, 1.0).toFloat()
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val side = min(maxWidth.value, maxHeight.value)
        val h = maxHeight.value
        Canvas(Modifier.size(side.dp)) {
            val stroke = size.minDimension * 0.09f
            val radius = (size.minDimension - stroke) / 2f
            val topLeft = Offset((size.width - radius * 2f) / 2f, (size.height - radius * 2f) / 2f)
            val arcSize = Size(radius * 2f, radius * 2f)
            drawArc(
                color = accent.copy(alpha = 0.12f),
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = stroke),
            )
            if (fraction > 0.001f) {
                drawArc(
                    color = accent,
                    startAngle = -90f,
                    sweepAngle = 360f * fraction,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                value?.let { DashFields.format(def, it) } ?: "--",
                color = textColor,
                fontSize = fontOf(h * 0.22f, 12f, 40f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                widget.label ?: def.label,
                color = muted,
                fontSize = fontOf(h * 0.11f, 7f, 12f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun TextWidget(widget: DashWidget, accent: Color, textColor: Color, muted: Color) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val h = maxHeight.value
        Text(
            widget.text ?: "",
            color = widget.accent?.let { parseDashColor(it, accent) } ?: muted,
            fontSize = fontOf(h * 0.26f, 8f, 22f),
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.2.sp,
            textAlign = alignOf(widget.align),
            maxLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ClockWidget(widget: DashWidget, textColor: Color, muted: Color) {
    val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
    val dateFmt = SimpleDateFormat("M月d日 EEE", Locale.CHINA)
    val now by produceState(initialValue = Date()) {
        while (true) {
            value = Date()
            delay(1000)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight.value
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = when (widget.align) {
                "right" -> Alignment.End
                "center" -> Alignment.CenterHorizontally
                else -> Alignment.Start
            },
        ) {
            Text(
                timeFmt.format(now),
                color = textColor,
                fontSize = fontOf(h * 0.38f, 16f, 52f),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                dateFmt.format(now),
                color = muted,
                fontSize = fontOf(h * 0.14f, 7f, 14f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StatusWidget(widget: DashWidget, connected: Boolean, textColor: Color, muted: Color) {
    val tint = if (connected) Color(0xFF34D399) else muted
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val h = maxHeight.value
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.Start,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size((h * 0.075f).dp.coerceAtLeast(5.dp)).clip(CircleShape).background(tint))
                Text(
                    if (connected) "车辆在线" else "车辆离线",
                    color = tint,
                    fontSize = fontOf(h * 0.16f, 8f, 16f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
            Text(
                widget.label ?: if (connected) "实时遥测中" else "请到「车辆」页连接",
                color = muted,
                fontSize = fontOf(h * 0.12f, 7f, 12f),
                maxLines = 1,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** 把「基于行高的字号」限制在可读区间，避免极扁/极高单元格下字体失真。 */
private fun fontOf(px: Float, minSp: Float, maxSp: Float): TextUnit =
    px.coerceIn(minSp, maxSp).sp

private fun alignOf(align: String?): TextAlign = when (align) {
    "center" -> TextAlign.Center
    "right" -> TextAlign.End
    else -> TextAlign.Start
}
