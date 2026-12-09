package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 「深空轨道」——左半屏是一座轨道仪，速度数字压在轨道中心。
 *
 * 外环按车速点亮一圈进度弧，环上有一颗卫星按 8 秒周期绕行、身后拖一条渐隐尾迹；
 * 背景是确定性星场（每颗星的闪烁相位由索引推出，重启也一致）。
 * 速度区约占屏宽 50%，右半屏是深空风格的读数面板。
 */
internal object DeepOrbitTheme {

    private const val ICE = 0xFFE6F1FF.toInt()
    private const val CYAN = 0xFF5FD7FF.toInt()
    private const val VIOLET = 0xFF9B8BFF.toInt()
    private const val DIM = 0xFF6C7B91.toInt()
    private const val DEEP = 0xFF030711.toInt()

    fun render(s: TelemetrySnapshot, w: Int, h: Int, tMs: Long): Bitmap =
        Surface.draw("car.orbit", w, h) { c, u ->
            val v = View(s)
            val wf = w.toFloat()
            val hf = h.toFloat()
            c.drawColor(DEEP)
            drawStars(c, u, wf, hf, tMs)
            Kit.radial(c, 0.10f * w, 0.05f * h, 0.70f * h, 0x223B7BFF, 0x00030711)
            Kit.radial(c, 0.62f * w, 0.95f * h, 0.55f * h, 0x1A7B5BFF, 0x00030711)

            val lw = minOf(wf, hf * 2.0f)
            val ox = (wf - lw) / 2f
            c.save()
            c.translate(ox, 0f)
            val cx = 0.255f * lw
            val cy = 0.495f * hf
            drawOrbit(c, u, hf, v, cx, cy, tMs)
            drawSpeed(c, u, lw, hf, v, cx, cy)
            drawPanel(c, u, lw, hf, v)
            c.restore()
        }

    private fun drawStars(c: Canvas, u: Float, w: Float, h: Float, tMs: Long) {
        for (i in 0 until 120) {
            val x = (((i * 137) % 997) / 997f) * w
            val y = (((i * 311) % 991) / 991f) * h
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin((tMs / 1400.0 + i * 0.7) * 2 * PI).toFloat())
            val size = (0.6f + ((i * 53) % 10) / 10f * 1.5f) * u
            Kit.paint.reset(); Kit.paint.isAntiAlias = true
            Kit.paint.color = Kit.alpha(0xFFCFE4FF.toInt(), 0.10f + 0.55f * tw * 0.5f)
            c.drawCircle(x, y, size, Kit.paint)
        }
    }

    private fun drawOrbit(c: Canvas, u: Float, h: Float, v: View, cx: Float, cy: Float, tMs: Long) {
        val rOut = 0.415f * h
        val rIn = 0.305f * h

        // 轨道底衬
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 1.2f * u
        Kit.paint.color = 0x2EFFFFFF
        c.drawCircle(cx, cy, rOut, Kit.paint)
        Kit.paint.color = 0x1AFFFFFF
        c.drawCircle(cx, cy, rIn, Kit.paint)

        // 刻度：每 6° 一根，整 90° 加长
        for (i in 0 until 60) {
            val a = Math.toRadians(i * 6.0)
            val major = i % 15 == 0
            val len = if (major) 9f * u else 4f * u
            val co = cos(a).toFloat()
            val si = sin(a).toFloat()
            Kit.line(
                c, cx + co * (rOut + 3f * u), cy + si * (rOut + 3f * u),
                cx + co * (rOut + 3f * u + len), cy + si * (rOut + 3f * u + len),
                if (major) 0x66CFE4FF.toInt() else 0x26CFE4FF, 1f * u,
            )
        }

        // 内环虚线，缓慢旋转的观感靠偏移 dash phase
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 1.4f * u
        Kit.paint.color = 0x338A7BFF
        Kit.paint.pathEffect = DashPathEffect(floatArrayOf(6f * u, 8f * u), (tMs / 40f) % 14f * u)
        c.drawCircle(cx, cy, rIn, Kit.paint)
        Kit.paint.pathEffect = null

        // 车速进度弧
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 3.4f * u
        Kit.paint.strokeCap = Paint.Cap.ROUND
        Kit.paint.shader = Shader_arc(cx, cy, CYAN, VIOLET)
        val sweep = 360f * v.progress
        if (sweep > 0.5f) {
            c.drawArc(cx - rOut, cy - rOut, cx + rOut, cy + rOut, -90f, sweep, false, Kit.paint)
        }
        Kit.paint.shader = null

        // 卫星：8 秒一圈，尾迹取最近 26°
        val ang = -90f + (tMs % 8000L) / 8000f * 360f
        val rad = Math.toRadians(ang.toDouble())
        val sx = cx + (cos(rad) * rOut).toFloat()
        val sy = cy + (sin(rad) * rOut).toFloat()
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 2.4f * u
        Kit.paint.color = 0x8C5FD7FF.toInt()
        c.drawArc(cx - rOut, cy - rOut, cx + rOut, cy + rOut, ang - 26f, 26f, false, Kit.paint)
        Kit.glow(c, 6f * u, sx, sy, 0xCC5FD7FF.toInt(), 8f * u)
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.color = 0xFFFFFFFF.toInt()
        c.drawCircle(sx, sy, 2.6f * u, Kit.paint)

        // 反向小卫星
        val ang2 = 90f - (tMs % 13000L) / 13000f * 360f
        val rad2 = Math.toRadians(ang2.toDouble())
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.color = 0xCC9B8BFF.toInt()
        c.drawCircle(cx + (cos(rad2) * rIn).toFloat(), cy + (sin(rad2) * rIn).toFloat(), 1.9f * u, Kit.paint)
    }

    private fun drawSpeed(c: Canvas, u: Float, w: Float, h: Float, v: View, cx: Float, cy: Float) {
        val size = 0.34f * h
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = size
        Kit.paint.textAlign = Paint.Align.CENTER
        val fm = Kit.paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f - 10f * u

        Kit.paint.color = Kit.alpha(CYAN, 0.26f)
        Kit.paint.maskFilter = android.graphics.BlurMaskFilter(20f * u, android.graphics.BlurMaskFilter.Blur.NORMAL)
        c.drawText(v.speedText, cx, baseline, Kit.paint)
        Kit.paint.maskFilter = null

        Kit.paint.shader = LinearGradient(
            cx, baseline + fm.ascent, cx, baseline + fm.descent,
            0xFFFFFFFF.toInt(), 0xFFA9D8FF.toInt(), Shader.TileMode.CLAMP,
        )
        Kit.paint.alpha = 255
        c.drawText(v.speedText, cx, baseline, Kit.paint)
        Kit.paint.shader = null

        Kit.text(c, "km/h", cx, cy + 0.16f * h, 11.5f * u, Kit.alpha(ICE, 0.55f), Paint.Align.CENTER, Kit.mono, 0.24f)

        // 左下角航向/状态
        Kit.text(
            c, if (v.connected) "卫星链路 · 实时" else "卫星链路 · 未连接",
            0.035f * w, 0.905f * h, 9.5f * u, Kit.alpha(ICE, 0.4f), Paint.Align.LEFT, Kit.mono, 0.1f,
        )
    }

    private fun drawPanel(c: Canvas, u: Float, w: Float, h: Float, v: View) {
        val x0 = 0.545f * w
        val x1 = w - 20f * u

        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.shader = LinearGradient(0f, 0f, 0f, h, 0x005FD7FF, 0x449B8BFF, Shader.TileMode.CLAMP)
        c.drawRect(0.512f * w, 0.08f * h, 0.512f * w + 1f * u, 0.94f * h, Kit.paint)
        Kit.paint.shader = null

        Kit.text(c, v.time, x0, 0.075f * h, 30f * u, ICE, Paint.Align.LEFT, Kit.bold)
        Kit.text(
            c, if (v.connected) "ORBIT LINK" else "NO LINK",
            x1, 0.068f * h, 9.5f * u, Kit.alpha(ICE, 0.45f), Paint.Align.RIGHT, Kit.mono, 0.18f,
        )
        Kit.hairline(c, x0, x1, 0.105f * h, 0x22CFE4FF, 1f * u)

        // 功率
        Kit.text(c, "实时功率", x0, 0.155f * h, 10.5f * u, DIM, Paint.Align.LEFT, Kit.regular)
        Kit.text(c, v.peak.takeIf { it > 0 }?.let { "峰值 $it W" } ?: "峰值 -- W", x1, 0.155f * h, 9.5f * u, Kit.alpha(ICE, 0.4f), Paint.Align.RIGHT, Kit.regular)
        Kit.text(c, v.power?.toString() ?: "--", x1 - 20f * u, 0.225f * h, 40f * u, ICE, Paint.Align.RIGHT, Kit.black)
        Kit.text(c, "W", x1, 0.225f * h, 13f * u, DIM, Paint.Align.RIGHT, Kit.medium)
        Kit.bar(c, x0, x1, 0.245f * h, 4.5f * u, v.powerFrac, 0x22CFE4FF, CYAN, VIOLET, glow = true)
        Kit.hairline(c, x0, x1, 0.285f * h, 0x1FFFFFFF, 1f * u)

        // 能量核心：电量
        Kit.text(c, "能量核心", x0, 0.335f * h, 10.5f * u, DIM, Paint.Align.LEFT, Kit.regular)
        Kit.text(c, v.battery?.let { "$it%" } ?: "--", x0, 0.412f * h, 30f * u, ICE, Paint.Align.LEFT, Kit.black)
        Kit.text(c, "续航 ${v.range}", x1, 0.365f * h, 10f * u, Kit.alpha(ICE, 0.5f), Paint.Align.RIGHT, Kit.medium)
        Kit.text(c, "电压 ${v.volts}", x1, 0.408f * h, 10f * u, Kit.alpha(ICE, 0.5f), Paint.Align.RIGHT, Kit.medium)
        Kit.bar(c, x0, x0 + (x1 - x0) * 0.60f, 0.432f * h, 5.5f * u, v.batteryFrac, 0x22CFE4FF, CYAN, VIOLET, glow = true)
        Kit.hairline(c, x0, x1, 0.468f * h, 0x1FFFFFFF, 1f * u)

        // 统计
        val cols = floatArrayOf(x0, x0 + (x1 - x0) * 0.35f, x0 + (x1 - x0) * 0.70f)
        val labels = arrayOf("本次极速", "本次均速", "本次里程")
        val values = arrayOf("${v.maxSpeed}", "${v.avgSpeed}", "${v.trip} km")
        for (i in 0 until 3) {
            Kit.text(c, labels[i], cols[i], 0.53f * h, 9.5f * u, DIM, Paint.Align.LEFT, Kit.regular)
            Kit.text(c, values[i], cols[i], 0.60f * h, 19f * u, ICE, Paint.Align.LEFT, Kit.bold)
        }

        Kit.hairline(c, x0, x1, 0.655f * h, 0x1FCFE4FF, 1f * u)
        Kit.text(c, "骑行时长", x0, 0.700f * h, 9.5f * u, DIM, Paint.Align.LEFT, Kit.regular)
        Kit.text(c, v.duration, x0, 0.762f * h, 18f * u, ICE, Paint.Align.LEFT, Kit.bold)
        Kit.text(c, "前 ${v.frontPressure} bar · 后 ${v.rearPressure} bar", x1, 0.735f * h, 9.5f * u, Kit.alpha(ICE, 0.45f), Paint.Align.RIGHT, Kit.medium)

        Kit.text(c, "CAROS · ORBIT", x0, 0.865f * h, 9f * u, Kit.alpha(CYAN, 0.40f), Paint.Align.LEFT, Kit.mono, 0.22f)
    }

    /** 圆环用的斜向渐变（Shader 只吃一个矩阵，这里直接用线性近似）。 */
    private fun Shader_arc(cx: Float, cy: Float, c0: Int, c1: Int): Shader =
        LinearGradient(cx, cy - 100f, cx + 100f, cy + 100f, c0, c1, Shader.TileMode.CLAMP)
}
