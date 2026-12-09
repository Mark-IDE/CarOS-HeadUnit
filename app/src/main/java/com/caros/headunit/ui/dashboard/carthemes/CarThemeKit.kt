package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * CarOS 自研主题共用的一套画笔工具。
 *
 * 三个主题都只用 `android.graphics`，不碰上游 renderer；文字/进度条/光晕这些重复件
 * 收在这里，主题文件里只留构图。
 */
internal object Kit {

    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val black: Typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val mono: Typeface = Typeface.create("monospace", Typeface.BOLD)

    fun text(
        c: Canvas,
        s: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        align: Paint.Align = Paint.Align.LEFT,
        typeface: Typeface = regular,
        spacing: Float = 0f,
    ) {
        paint.reset()
        paint.isAntiAlias = true
        paint.typeface = typeface
        paint.textSize = size
        paint.color = color
        paint.textAlign = align
        paint.letterSpacing = spacing
        c.drawText(s, x, y, paint)
        paint.letterSpacing = 0f
    }

    /** 以「视觉中心」对齐：y 传中心线，而不是基线。 */
    fun textMid(
        c: Canvas,
        s: String,
        x: Float,
        cy: Float,
        size: Float,
        color: Int,
        align: Paint.Align = Paint.Align.LEFT,
        typeface: Typeface = regular,
        spacing: Float = 0f,
    ) {
        paint.reset()
        paint.isAntiAlias = true
        paint.typeface = typeface
        paint.textSize = size
        val fm = paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        text(c, s, x, baseline, size, color, align, typeface, spacing)
    }

    fun rrect(c: Canvas, l: Float, t: Float, r: Float, b: Float, radius: Float, fill: Int, stroke: Int = 0, strokeW: Float = 1f) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.FILL
        paint.color = fill
        val rect = RectF(l, t, r, b)
        c.drawRoundRect(rect, radius, radius, paint)
        if (stroke != 0) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = strokeW
            paint.color = stroke
            c.drawRoundRect(rect, radius, radius, paint)
        }
    }

    fun hairline(c: Canvas, x0: Float, x1: Float, y: Float, color: Int, w: Float = 1f) {
        paint.reset()
        paint.isAntiAlias = true
        paint.color = color
        c.drawRect(x0, y, x1, y + w, paint)
    }

    fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, w: Float, cap: Paint.Cap = Paint.Cap.BUTT) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w
        paint.strokeCap = cap
        paint.color = color
        c.drawLine(x0, y0, x1, y1, paint)
    }

    fun glow(c: Canvas, radius: Float, cx: Float, cy: Float, color: Int, blur: Float) {
        paint.reset()
        paint.isAntiAlias = true
        paint.color = color
        paint.maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
        c.drawCircle(cx, cy, radius, paint)
        paint.maskFilter = null
    }

    fun radial(c: Canvas, cx: Float, cy: Float, radius: Float, inner: Int, outer: Int) {
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(cx, cy, radius, inner, outer, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, radius, paint)
        paint.shader = null
    }

    /**
     * 未连接时的占位：两根圆角横条。
     *
     * 不用字符 `--`——大字号下部分字体链会把它画成 notdef 方块，看着像界面坏了；
     * 各 ROM 的 fallback 又不一致，截图和真机表现可能不同。直接画横条，
     * 长度厚度完全可控，也比两个减号更像「这里暂时没有数」。
     *
     * @param x 居中时为中心线，右对齐时为右端
     */
    fun dashPair(
        c: Canvas,
        x: Float,
        cy: Float,
        size: Float,
        color: Int,
        centered: Boolean = true,
    ) {
        val w = size * 0.235f
        val gap = size * 0.13f
        val thick = (size * 0.062f).coerceAtLeast(2f)
        val total = w * 2f + gap
        val left = if (centered) x - total / 2f else x - total
        val top = cy - thick / 2f
        rrect(c, left, top, left + w, top + thick, thick / 2f, color)
        rrect(c, left + w + gap, top, left + total, top + thick, thick / 2f, color)
    }

    /** 横向进度槽：轨道 + 填充 + 高光头。 */
    fun bar(
        c: Canvas,
        x0: Float,
        x1: Float,
        y: Float,
        height: Float,
        frac: Float,
        track: Int,
        accent: Int,
        accent2: Int = accent,
        glow: Boolean = false,
    ) {
        val r = height / 2f
        rrect(c, x0, y, x1, y + height, r, track)
        val f = frac.coerceIn(0f, 1f)
        if (f <= 0.005f) return
        val end = x0 + (x1 - x0) * f
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(x0, y, end.coerceAtLeast(x0 + 1f), y, accent, accent2, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(x0, y, end, y + height), r, r, paint)
        paint.shader = null
        if (glow) {
            paint.color = accent2
            paint.maskFilter = android.graphics.BlurMaskFilter(height * 0.9f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            c.drawCircle(end, y + height / 2f, height * 0.6f, paint)
            paint.maskFilter = null
        }
    }

    /**
     * 分段刻度：一排 LED 格子，按 [frac] 逐格点亮，临界那格按小数渐亮。
     *
     * 参考图顶部那条车速尺就是这个东西；功率主题里用它当「功率量程」，
     * 比一根实心进度条更有仪表味，也更容易看出「差两格到顶」。
     */
    fun segments(
        c: Canvas,
        x0: Float,
        x1: Float,
        y: Float,
        height: Float,
        count: Int,
        frac: Float,
        gap: Float,
        track: Int,
        reverse: Boolean = false,
        colorAt: (Float) -> Int,
    ) {
        if (count <= 0 || x1 <= x0) return
        val cw = ((x1 - x0) - gap * (count - 1)) / count
        if (cw <= 0f) return
        val lit = frac.coerceIn(0f, 1f) * count
        val radius = minOf(cw, height) * 0.32f
        for (i in 0 until count) {
            val order = if (reverse) count - 1 - i else i
            val left = x0 + order * (cw + gap)
            val f = (order + 0.5f) / count
            val on = lit - i
            val color = when {
                on >= 1f -> colorAt(f)
                on > 0f -> alpha(colorAt(f), on)
                else -> track
            }
            rrect(c, left, y, left + cw, y + height, radius, color)
        }
    }

    /** 竖排刻度：从下往上点亮，用于右侧的功率柱。 */
    fun segmentsV(
        c: Canvas,
        y0: Float,
        y1: Float,
        x: Float,
        width: Float,
        count: Int,
        frac: Float,
        gap: Float,
        track: Int,
        colorAt: (Float) -> Int,
    ) {
        if (count <= 0 || y1 <= y0) return
        val ch = ((y1 - y0) - gap * (count - 1)) / count
        if (ch <= 0f) return
        val lit = frac.coerceIn(0f, 1f) * count
        val radius = minOf(width, ch) * 0.32f
        for (i in 0 until count) {
            val bottom = y1 - i * (ch + gap)
            val f = (i + 0.5f) / count
            val on = lit - i
            val color = when {
                on >= 1f -> colorAt(f)
                on > 0f -> alpha(colorAt(f), on)
                else -> track
            }
            rrect(c, x, bottom - ch, x + width, bottom, radius, color)
        }
    }

    /**
     * 底部统计条：竖线分隔的等宽格子，标签在上、数值在下。
     * 参考图最下面那条「本次里程 / 最高车速 / 平均车速 / 航向」就是它。
     */
    fun statStrip(
        c: Canvas,
        u: Float,
        x0: Float,
        x1: Float,
        labelY: Float,
        valueY: Float,
        items: List<Stat>,
        labelColor: Int,
        valueColor: Int,
        unitColor: Int,
        divider: Int,
        valueSize: Float = 18f,
    ) {
        if (items.isEmpty()) return
        val cellW = (x1 - x0) / items.size
        items.forEachIndexed { i, item ->
            val x = x0 + cellW * i
            if (i > 0) {
                // hairline 是横向的，竖分隔线这里单独画一条
                paint.reset()
                paint.isAntiAlias = false
                paint.color = divider
                c.drawRect(x, labelY - 10f * u, x + 1f * u, valueY + 9f * u, paint)
            }
            text(c, item.label, x + 12f * u, labelY, 9f * u, labelColor, Paint.Align.LEFT, medium, 0.12f)
            val vc = if (item.color != 0) item.color else valueColor
            text(c, item.value, x + 12f * u, valueY, valueSize * u, vc, Paint.Align.LEFT, bold)
            if (item.unit.isNotEmpty()) {
                // 必须用「值自己的字号」量值宽。之前这里先把 textSize 设成 9sp 再量，
                // 量出来的是 9sp 下 "21" 的宽度，只有实际的一半，单位就叠在数字上
                // ——848×480 上「平均车速 21km/h」的 k 被 21 压住，看着像 m/h。
                paint.reset()
                paint.isAntiAlias = true
                paint.typeface = bold
                paint.textSize = valueSize * u
                val vw = paint.measureText(item.value)
                text(c, item.unit, x + 12f * u + vw + 5f * u, valueY, 9f * u, unitColor, Paint.Align.LEFT, medium, 0.08f)
            }
        }
    }

    fun alpha(color: Int, a: Float): Int = (color and 0x00FFFFFF) or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)

    fun blend(c0: Int, c1: Int, f: Float): Int {
        val t = f.coerceIn(0f, 1f)
        val a = ((c0 ushr 24 and 0xFF) + ((c1 ushr 24 and 0xFF) - (c0 ushr 24 and 0xFF)) * t).toInt()
        val r = ((c0 shr 16 and 0xFF) + ((c1 shr 16 and 0xFF) - (c0 shr 16 and 0xFF)) * t).toInt()
        val g = ((c0 shr 8 and 0xFF) + ((c1 shr 8 and 0xFF) - (c0 shr 8 and 0xFF)) * t).toInt()
        val b = ((c0 and 0xFF) + ((c1 and 0xFF) - (c0 and 0xFF)) * t).toInt()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun hhmm(): String {
        val c = Calendar.getInstance()
        return String.format(Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }
}

/** 底部统计条的一格；[color] 为 0 时用调用方的默认值色。 */
internal data class Stat(val label: String, val value: String, val unit: String = "", val color: Int = 0)

/** 把 [TelemetrySnapshot] 收成主题要用的几个值，未连接一律给 null，画 `--`。 */
internal class View(s: TelemetrySnapshot) {

    val connected: Boolean = s.bleConnected || s.dashboardConnected
    val speed: Int? = if (connected) s.speedKmh.roundToInt() else null
    val scale: Double = if (s.maxScaleKmh > 10.0) s.maxScaleKmh else 80.0
    val progress: Float = ((if (connected) s.speedKmh else 0.0) / scale).coerceIn(0.0, 1.0).toFloat()
    val power: Int? = if (connected) s.vehiclePowerWatts?.roundToInt() else null
    val peak: Int = s.peakPowerWatts.roundToInt()
    val powerFrac: Float = ((s.vehiclePowerWatts ?: 0.0) / maxOf(s.peakPowerWatts, 600.0)).coerceIn(0.0, 1.0).toFloat()

    // ---- 功率主题专用：负值是回充（滑行/刹车反拖），正负必须分开画，不能取绝对值糊过去 ----
    val powerAbs: Int = kotlin.math.abs(power ?: 0)
    /** 是否在回充（-30W 以内当作 0，避免静止时来回跳）。 */
    val regen: Boolean = (power ?: 0) < -30
    /** 有符号功率，kW；未连接给 null。 */
    val powerKw: Float? = power?.let { it / 1000f }
    /** 大字号用的 kW 字符串（两位小数，回充不显示负号，由单位文案标注）。 */
    val powerHero: String = power?.let { String.format(Locale.US, "%.2f", kotlin.math.abs(it) / 1000f) } ?: "--"
    /** 单位后缀，回充时换成「kW 回充」。 */
    val powerUnit: String = if (regen) "kW 回充" else "kW"
    /** 小字精确值。 */
    val powerSub: String = power?.let { String.format(Locale.US, "%d W", kotlin.math.abs(it)) } ?: "-- W"
    val peakKw: Float = (s.peakPowerWatts / 1000.0).toFloat()
    val peakHero: String = String.format(Locale.US, "%.2f", peakKw)
    val regenKw: Float = (s.peakRegenWatts / 1000.0).toFloat()
    /** 按峰值归一化的功率强度（用于能量条/表盘），至少按 600W 起算，避免小功率就顶满。 */
    val powerLoad: Float = (powerAbs / maxOf(s.peakPowerWatts, 600.0)).coerceIn(0.0, 1.0).toFloat()
    /** 回充强度：按回充峰值归一化，和正向功率不是一把尺子。 */
    val regenLoad: Float = (powerAbs / maxOf(s.peakRegenWatts, 600.0)).coerceIn(0.0, 1.0).toFloat()

    val battery: Int? = s.vehicleBatteryPercent
    val batteryFrac: Float = ((s.vehicleBatteryPercent ?: 0) / 100f).coerceIn(0f, 1f)
    val volts: String = s.vehicleBatteryVoltage?.let { String.format(Locale.US, "%.1fV", it) } ?: "--V"
    val range: String = s.vehicleRangeKm?.let { "${it.roundToInt()}km" } ?: "--km"
    val trip: String = String.format(Locale.US, "%.1f", s.displayedTripDistanceKm)
    val maxSpeed: String = if (connected) String.format(Locale.US, "%.0f", s.maxSpeedKmh) else "--"
    val avgSpeed: String = if (connected) String.format(Locale.US, "%.0f", s.avgSpeedKmh) else "--"
    val frontPressure: String = s.tirePressure.frontPressureBar?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    val rearPressure: String = s.tirePressure.rearPressureBar?.let { String.format(Locale.US, "%.1f", it) } ?: "--"
    val time: String = Kit.hhmm()
    val duration: String = run {
        val total = s.displayedTripDurationSec.toInt().coerceAtLeast(0)
        val hh = total / 3600
        val mm = (total % 3600) / 60
        if (hh > 0) String.format(Locale.US, "%dh %02dm", hh, mm) else String.format(Locale.US, "%02dm %02ds", mm, total % 60)
    }

    /** 速度显示串：未连接时 `--`，不给假数。 */
    val speedText: String get() = speed?.toString() ?: "--"
}

/** 每个主题一块可复用位图，尺寸变了就重建。 */
internal object Surface {

    private val map = HashMap<String, Bitmap>()

    fun draw(key: String, w: Int, h: Int, block: (Canvas, Float) -> Unit): Bitmap {
        val k = "$key@${w}x$h"
        var bmp = map[k]
        if (bmp == null) {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            map[k] = bmp
        }
        val c = Canvas(bmp)
        block(c, h / 480f)
        return bmp
    }
}
