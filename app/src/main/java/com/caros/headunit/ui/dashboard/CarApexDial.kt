package com.caros.headunit.ui.dashboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 「钛曜巨盘」——CarOS 自研实现。
 *
 * 原版那套 renderer 是 GPL-3.0 的，这一套是照着同一套设计语言重画的：纯黑底 +
 * 铂白巨型座拱表盘 + 朱红高区，右侧一条竖向信息轴，底部一条无框数据栏。
 * 只依赖 android.graphics，不引用 renderer 包里的任何东西，也不带上游版权头。
 *
 * 坐标系按 480 高做等比换算（u = h / 480），所以 1280×480、1024×600 这类
 * 非 16:9 车机屏也能铺满，不会被拉伸。
 */
object CarApexDial {

    // ---- 配色：90% 黑白灰，朱红只留给高区，翠绿只留给电量 ----
    private const val WHITE = 0xFFF8FAFF.toInt()
    private const val SECONDARY = 0xFFB6C0CE.toInt()
    private const val MUTED = 0xFF768090.toInt()
    private const val VERMILION = 0xFFFF3828.toInt()
    private const val EMERALD = 0xFF2AD882.toInt()
    private const val HAIRLINE = 0x24FFFFFF

    private val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arcRect = RectF()
    private val path = Path()

    @Volatile
    private var bitmap: Bitmap? = null

    @Volatile
    private var bitmapW = 0

    @Volatile
    private var bitmapH = 0

    /** 渲染器共用一块画布，调用方负责串行化（见 LegacyDashboard.renderLock）。 */
    fun render(ctx: Context, snapshot: TelemetrySnapshot, widthPx: Int, heightPx: Int): Bitmap {
        val w = widthPx.coerceAtLeast(64)
        val h = heightPx.coerceAtLeast(64)
        var bmp = bitmap
        if (bmp == null || bitmapW != w || bitmapH != h) {
            bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap = bmp
            bitmapW = w
            bitmapH = h
        }
        val canvas = Canvas(bmp)
        draw(canvas, w.toFloat(), h.toFloat(), snapshot)
        return bmp
    }

    // ------------------------------------------------------------------ 主绘制

    private fun draw(c: Canvas, w: Float, h: Float, s: TelemetrySnapshot) {
        val u = h / 480f
        c.drawColor(Color.BLACK)

        // 左上角一层极淡的冷灰天光，否则纯黑一片会显得脏
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = RadialGradient(
            w * 0.10f, -h * 0.15f, h * 0.72f,
            intArrayOf(0xFF12161D.toInt(), 0x00000000),
            null,
            Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null

        // 超宽条屏（如 1280×480，比例 2.67）不能无限拉宽：把内容区收到 2:1 以内再居中，
        // 否则表盘被挤到左边、右侧信息轴拉成一根空旷的长条。
        val layoutW = minOf(w, h * 2.0f)
        val offsetX = (w - layoutW) / 2f

        val footerTop = h - 58f * u
        val cx = 0.305f * layoutW
        val cy = 0.60f * h
        val r = 0.502f * h

        c.save()
        c.translate(offsetX, 0f)
        drawDial(c, s, u, cx, cy, r, footerTop)
        drawSidePanel(c, s, u, layoutW, h, cx, r)
        drawFooter(c, s, u, layoutW, h, footerTop)
        c.restore()
    }

    // ------------------------------------------------------------------ 表盘

    private fun drawDial(
        c: Canvas,
        s: TelemetrySnapshot,
        u: Float,
        cx: Float,
        cy: Float,
        r: Float,
        footerTop: Float,
    ) {
        val connected = s.bleConnected || s.dashboardConnected
        val scale = if (s.maxScaleKmh > 10.0) s.maxScaleKmh else 80.0
        val speed = if (connected) s.speedKmh.coerceAtLeast(0.0) else 0.0
        val progress = (speed / scale).coerceIn(0.0, 1.0)
        val redStart = scale * 0.75

        val start = 150.0
        val sweep = 240.0

        // 圆盘下方会被底栏切掉，这里只画上半个座拱，看不出接缝
        c.save()
        c.clipRect(0f, 0f, cx + r + 4f * u, footerTop - 2f * u)

        // 外圈柔光，让白色弧从黑底里浮起来
        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 20f * u
        paint.color = 0x14FFFFFF
        paint.maskFilter = BlurMaskFilter(26f * u, BlurMaskFilter.Blur.NORMAL)
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        c.drawArc(arcRect, start.toFloat(), sweep.toFloat(), false, paint)
        paint.maskFilter = null

        // 高区朱红雾：贴着内壁的一圈晕光，越靠弧顶越浓，绝不往圆心糊
        val redFrom = angleOf(redStart, scale, start, sweep).toFloat()
        val redSweep = (sweep * (1.0 - redStart / scale)).toFloat()
        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 46f * u
        paint.color = 0x2EFF3828
        paint.maskFilter = BlurMaskFilter(22f * u, BlurMaskFilter.Blur.NORMAL)
        arcRect.set(cx - (r - 30f * u), cy - (r - 30f * u), cx + (r - 30f * u), cy + (r - 30f * u))
        c.drawArc(arcRect, redFrom, redSweep, false, paint)
        paint.maskFilter = null
        arcRect.set(cx - r, cy - r, cx + r, cy + r)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f * u
        paint.color = 0x66FF3828
        c.drawArc(arcRect, redFrom, redSweep, false, paint)

        // 轨道（整条弧的底衬）
        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.6f * u
        paint.color = 0x3DFFFFFF
        c.drawArc(arcRect, start.toFloat(), sweep.toFloat(), false, paint)

        // 刻度：0–80 每 2 一格，10 的整数倍加长并有数字
        val steps = (scale / 2.0).roundToInt()
        for (i in 0..steps) {
            val v = i * 2.0
            val a = angleOf(v, scale, start, sweep)
            val major = i % 5 == 0
            val inRed = v >= redStart
            val lit = v <= speed + 0.01
            val len = if (major) 15f * u else 7f * u
            val rad = Math.toRadians(a.toDouble())
            val outer = r - 3f * u
            val inner = outer - len
            paint.reset(); paint.isAntiAlias = true
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (major) 2.2f * u else 1.3f * u
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = when {
                lit && !inRed -> WHITE
                inRed && (lit || major) -> blend(VERMILION, 0.55f + 0.35f * ((v - redStart) / (scale - redStart)).toFloat())
                inRed -> 0x66FF3828
                lit -> WHITE
                else -> 0x4DFFFFFF
            }
            c.drawLine(
                cx + (cos(rad) * outer).toFloat(), cy + (sin(rad) * outer).toFloat(),
                cx + (cos(rad) * inner).toFloat(), cy + (sin(rad) * inner).toFloat(),
                paint,
            )
        }

        // 速度进度：白弧 + 光晕，末端一枚短光点
        if (progress > 0.001) {
            paint.reset(); paint.isAntiAlias = true
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 9f * u
            paint.color = 0x59FFFFFF
            paint.maskFilter = BlurMaskFilter(10f * u, BlurMaskFilter.Blur.NORMAL)
            c.drawArc(arcRect, start.toFloat(), (sweep * progress).toFloat(), false, paint)
            paint.maskFilter = null
            paint.color = WHITE
            paint.strokeWidth = 5.2f * u
            paint.strokeCap = Paint.Cap.ROUND
            c.drawArc(arcRect, start.toFloat(), (sweep * progress).toFloat(), false, paint)
        }

        // 刻度数字
        for (i in 0..8) {
            val v = i * (scale / 8.0)
            val a = angleOf(v, scale, start, sweep)
            val rad = Math.toRadians(a.toDouble())
            val rr = r - 38f * u
            paint.reset(); paint.isAntiAlias = true
            paint.typeface = bold
            paint.textSize = 15f * u
            paint.textAlign = Paint.Align.CENTER
            paint.color = if (v >= redStart) blend(VERMILION, 0.85f) else 0xD9F8FAFF.toInt()
            val tx = cx + (cos(rad) * rr).toFloat()
            val ty = cy + (sin(rad) * rr).toFloat() + 5f * u
            c.drawText(v.roundToInt().toString(), tx, ty, paint)
        }

        // 中央读数
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = medium
        paint.textSize = 11.5f * u
        paint.textAlign = Paint.Align.CENTER
        paint.color = MUTED
        paint.letterSpacing = 0.32f
        c.drawText("SPEED", cx, cy - 0.40f * r, paint)
        paint.letterSpacing = 0f

        val speedText = if (connected) speed.roundToInt().toString() else "--"
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = black
        paint.textSize = 0.60f * r
        paint.textAlign = Paint.Align.CENTER
        paint.color = WHITE
        paint.letterSpacing = -0.03f
        c.drawText(speedText, cx, cy + 0.12f * r, paint)
        paint.letterSpacing = 0f

        paint.reset(); paint.isAntiAlias = true
        paint.typeface = regular
        paint.textSize = 13f * u
        paint.textAlign = Paint.Align.CENTER
        paint.color = SECONDARY
        c.drawText("km/h", cx, cy + 0.25f * r, paint)

        c.restore()
    }

    // ------------------------------------------------------------------ 右侧信息轴

    private fun drawSidePanel(
        c: Canvas,
        s: TelemetrySnapshot,
        u: Float,
        w: Float,
        h: Float,
        cx: Float,
        r: Float,
    ) {
        val x0 = cx + r * 1.14f
        val x1 = w - 16f * u
        val connected = s.bleConnected || s.dashboardConnected

        // 时间 + 数据源状态
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = bold
        paint.textSize = 30f * u
        paint.textAlign = Paint.Align.LEFT
        paint.color = WHITE
        val cal = Calendar.getInstance()
        val hh = cal.get(Calendar.HOUR_OF_DAY).toString().padStart(2, '0')
        val mm = cal.get(Calendar.MINUTE).toString().padStart(2, '0')
        c.drawText("$hh:$mm", x0, 34f * u, paint)

        paint.typeface = medium
        paint.textSize = 10.5f * u
        paint.textAlign = Paint.Align.RIGHT
        paint.color = if (connected) SECONDARY else MUTED
        c.drawText(if (connected) "BLE 实时" else "未连接", x1 - 10f * u, 32f * u, paint)

        paint.reset(); paint.isAntiAlias = true
        paint.color = if (connected) EMERALD else 0xFF4A5361.toInt()
        c.drawCircle(x1 - 3.5f * u, 28.5f * u, 3.2f * u, paint)

        hairline(c, u, x0, x1, 46f * u)

        // 功率
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = regular
        paint.textSize = 11.5f * u
        paint.textAlign = Paint.Align.LEFT
        paint.color = MUTED
        c.drawText("实时功率", x0, 70f * u, paint)

        paint.typeface = regular
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = 10.5f * u
        val peak = if (s.peakPowerWatts > 0.5) "峰值 ${s.peakPowerWatts.roundToInt()} W" else "峰值 -- W"
        c.drawText(peak, x1, 70f * u, paint)

        val watts = s.vehiclePowerWatts
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = black
        paint.textSize = 40f * u
        paint.textAlign = Paint.Align.RIGHT
        paint.color = WHITE
        c.drawText(if (watts == null) "--" else watts.roundToInt().toString(), x1 - 20f * u, 111f * u, paint)
        paint.typeface = medium
        paint.textSize = 14f * u
        paint.color = SECONDARY
        c.drawText("W", x1, 111f * u, paint)

        // 线性功率槽：以峰值（不足 600W 按 600W）为满量程
        val barTop = 124f * u
        val barH = 7f * u
        val full = maxOf(s.peakPowerWatts, 600.0)
        val frac = ((watts ?: 0.0) / full).coerceIn(0.0, 1.0).toFloat()
        paint.reset(); paint.isAntiAlias = true
        paint.color = 0xFF23272F.toInt()
        c.drawRoundRect(RectF(x0, barTop, x1, barTop + barH), barH / 2f, barH / 2f, paint)
        if (frac > 0.01f) {
            paint.color = WHITE
            c.drawRoundRect(RectF(x0, barTop, x0 + (x1 - x0) * frac, barTop + barH), barH / 2f, barH / 2f, paint)
            paint.strokeWidth = 1.6f * u
            paint.color = 0xFFFFFFFF.toInt()
            val tx = x0 + (x1 - x0) * frac
            c.drawLine(tx, barTop - 3f * u, tx, barTop + barH + 3f * u, paint)
        }

        hairline(c, u, x0, x1, 148f * u)

        // 极速 / 均速
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = regular
        paint.textSize = 11.5f * u
        paint.color = MUTED
        paint.textAlign = Paint.Align.LEFT
        c.drawText("本次极速", x0, 168f * u, paint)
        paint.textAlign = Paint.Align.RIGHT
        c.drawText("本次均速", x1, 168f * u, paint)

        paint.typeface = bold
        paint.textSize = 23f * u
        paint.color = WHITE
        paint.textAlign = Paint.Align.LEFT
        c.drawText(if (connected) oneDecimal(s.maxSpeedKmh) else "--", x0, 194f * u, paint)
        paint.textAlign = Paint.Align.RIGHT
        c.drawText(if (connected) oneDecimal(s.avgSpeedKmh) else "--", x1, 194f * u, paint)

        hairline(c, u, x0, x1, 210f * u)

        // 航向 / 里程
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = regular
        paint.textSize = 11.5f * u
        paint.color = MUTED
        paint.textAlign = Paint.Align.LEFT
        c.drawText("电子航向", x0, 230f * u, paint)

        val heading = ((s.headingDegrees % 360.0) + 360.0) % 360.0
        paint.typeface = medium
        paint.textSize = 14f * u
        paint.color = WHITE
        paint.textAlign = Paint.Align.RIGHT
        c.drawText(
            if (s.hasGPSFix) "${s.compassLabel} ${heading.roundToInt().toString().padStart(3, '0')}°" else "N ---°",
            x1, 231f * u, paint,
        )

    }

    // ------------------------------------------------------------------ 底栏

    private fun drawFooter(
        c: Canvas,
        s: TelemetrySnapshot,
        u: Float,
        w: Float,
        h: Float,
        footerTop: Float,
    ) {
        // 分隔线：两端各有一小段 45° 收角，呼应座拱的落地
        paint.reset(); paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.1f * u
        paint.color = 0x33FFFFFF
        path.reset()
        path.moveTo(10f * u, footerTop - 6f * u)
        path.lineTo(20f * u, footerTop)
        path.lineTo(w - 20f * u, footerTop)
        path.lineTo(w - 10f * u, footerTop - 6f * u)
        c.drawPath(path, paint)
        paint.style = Paint.Style.FILL

        val baseY = footerTop + 33f * u
        var x = 16f * u

        // 胎压两组
        x = drawPressure(c, u, x, baseY, "F", s.tirePressure.frontPressureBar, s.tirePressure.frontTemperatureC)
        x = drawPressure(c, u, x + 46f * u, baseY, "R", s.tirePressure.rearPressureBar, s.tirePressure.rearTemperatureC)

        // 电量百分比
        val pct = s.vehicleBatteryPercent
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = bold
        paint.textSize = 16f * u
        paint.color = WHITE
        paint.textAlign = Paint.Align.LEFT
        c.drawText(if (pct == null) "--" else "$pct%", x + 40f * u, baseY, paint)

        // 电量条
        val barX0 = x + 92f * u
        val barX1 = barX0 + 118f * u
        val barTop = baseY - 10f * u
        paint.reset(); paint.isAntiAlias = true
        paint.color = 0xFF23272F.toInt()
        c.drawRoundRect(RectF(barX0, barTop, barX1, barTop + 7f * u), 3.5f * u, 3.5f * u, paint)
        val frac = ((pct ?: 0) / 100f).coerceIn(0f, 1f)
        if (frac > 0.01f) {
            paint.color = EMERALD
            c.drawRoundRect(
                RectF(barX0, barTop, barX0 + (barX1 - barX0) * frac, barTop + 7f * u),
                3.5f * u, 3.5f * u, paint,
            )
        }

        // 电压 · 续航
        val volt = s.vehicleBatteryVoltage
        val range = s.vehicleRangeKm
        paint.reset(); paint.isAntiAlias = true
        paint.typeface = medium
        paint.textSize = 13f * u
        paint.color = WHITE
        paint.textAlign = Paint.Align.LEFT
        val voltTxt = if (volt == null) "--V" else "${String.format(java.util.Locale.US, "%.1f", volt)}V"
        val rangeTxt = if (range == null) "--km" else "${range.roundToInt()}km"
        c.drawText("$voltTxt · $rangeTxt", barX1 + 22f * u, baseY, paint)

        // 右端：数据来源 + 本次里程
        paint.typeface = regular
        paint.textSize = 10.5f * u
        paint.color = MUTED
        paint.textAlign = Paint.Align.RIGHT
        c.drawText(if (s.usesVehicleTripDistance) "原车" else "估算", w - 84f * u, baseY - 1f * u, paint)

        paint.typeface = bold
        paint.textSize = 14.5f * u
        paint.color = WHITE
        c.drawText(
            String.format(java.util.Locale.US, "%.1f km", s.displayedTripDistanceKm),
            w - 16f * u, baseY, paint,
        )
    }

    private fun drawPressure(
        c: Canvas,
        u: Float,
        x: Float,
        baseY: Float,
        label: String,
        bar: Double?,
        temp: Double?,
    ): Float {
        paint.reset(); paint.isAntiAlias = true
        paint.color = 0xFF5A6473.toInt()
        c.drawCircle(x + 3f * u, baseY - 11f * u, 2.6f * u, paint)

        paint.typeface = bold
        paint.textSize = 13f * u
        paint.color = SECONDARY
        paint.textAlign = Paint.Align.LEFT
        c.drawText(label, x + 10f * u, baseY, paint)

        paint.typeface = bold
        paint.textSize = 15f * u
        paint.color = WHITE
        val value = if (bar == null) "--" else String.format(java.util.Locale.US, "%.1f", bar)
        c.drawText(value, x + 24f * u, baseY, paint)
        val valueW = paint.measureText(value)

        paint.typeface = regular
        paint.textSize = 10.5f * u
        paint.color = MUTED
        val tempTxt = if (temp == null) "--" else "${temp.roundToInt()}°C"
        c.drawText(tempTxt, x + 30f * u + valueW, baseY - 1f * u, paint)
        return x + 30f * u + valueW + paint.measureText(tempTxt)
    }

    // ------------------------------------------------------------------ 小工具

    private fun hairline(c: Canvas, u: Float, x0: Float, x1: Float, y: Float) {
        paint.reset(); paint.isAntiAlias = true
        paint.color = HAIRLINE
        c.drawRect(x0, y, x1, y + 1f * u, paint)
    }

    /** 值 → 角度（150° 起、顺时针 240°，底部两端落地）。 */
    private fun angleOf(v: Double, scale: Double, start: Double, sweep: Double): Double =
        start + sweep * (v / scale).coerceIn(0.0, 1.0)

    private fun wedge(p: Path, cx: Float, cy: Float, rIn: Float, rOut: Float, a0: Double, a1: Double) {
        p.reset()
        val steps = 24
        for (i in 0..steps) {
            val a = Math.toRadians(a0 + (a1 - a0) * i / steps)
            val x = cx + (cos(a) * rOut).toFloat()
            val y = cy + (sin(a) * rOut).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        for (i in steps downTo 0) {
            val a = Math.toRadians(a0 + (a1 - a0) * i / steps)
            p.lineTo(cx + (cos(a) * rIn).toFloat(), cy + (sin(a) * rIn).toFloat())
        }
        p.close()
    }

    private fun blend(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or (((alpha.coerceIn(0f, 1f) * 255).toInt()) shl 24)

    private fun oneDecimal(v: Double): String = String.format(java.util.Locale.US, "%.1f", v)
}
