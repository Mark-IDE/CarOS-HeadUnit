package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot

/**
 * 「霓虹脉冲」——左半屏交给速度，右半屏是数据。
 *
 * 构图：速度巨字带青→洋红渐变，周围三层脉冲环按 2.6 秒一圈向外扩散；
 * 左边还有随速加长、向左飞掠的流光。右侧四段信息块用极薄的玻璃卡片分开。
 * 速度区宽度约占屏宽 50%（0–50%），数字高度约屏高 44%。
 */
internal object NeonPulseTheme {

    private const val CYAN = 0xFF35E6FF.toInt()
    private const val MAGENTA = 0xFFFF3DDA.toInt()
    private const val GREEN = 0xFF2AD882.toInt()
    private const val WHITE = 0xFFF2F8FF.toInt()
    private const val MUTED = 0xFF7C8798.toInt()

    fun render(s: TelemetrySnapshot, w: Int, h: Int, tMs: Long): Bitmap =
        Surface.draw("car.neon", w, h) { c, u ->
            val v = View(s)
            val wf = w.toFloat()
            val hf = h.toFloat()
            c.drawColor(0xFF04050A.toInt())

            // 环境光：左侧青、右上洋红
            Kit.radial(c, 0.24f * w, 0.52f * h, 0.78f * h, 0x3335E6FF, 0x0004050A)
            Kit.radial(c, 0.94f * w, 0.06f * h, 0.55f * h, 0x26FF3DDA, 0x0004050A)

            // 超宽条屏收窄到 2:1 再居中，避免左区被拉成一条空旷的带子
            val lw = minOf(wf, hf * 2.0f)
            val ox = (wf - lw) / 2f
            c.save()
            c.translate(ox, 0f)
            drawSpeedZone(c, u, lw, hf, v, tMs)
            drawPanel(c, u, lw, hf, v)
            c.restore()
        }

    // ---------------------------------------------------------------- 左半屏

    private fun drawSpeedZone(c: Canvas, u: Float, w: Float, h: Float, v: View, tMs: Long) {
        val cx = 0.255f * w
        val cy = 0.47f * h

        // 向左飞掠的流光：车速越高越长越亮
        val streakAlpha = 0.05f + 0.22f * v.progress
        for (i in 0 until 14) {
            val seed = (i * 97) % 61 / 61f
            val y = (0.10f + 0.80f * seed) * h
            val speedFactor = 0.35f + 0.65f * v.progress
            val x = ((tMs / 1000f * (140f + 260f * speedFactor) + i * 137f) % (w * 0.56f)) - w * 0.06f
            val len = (26f + 120f * v.progress) * u * (0.5f + seed)
            Kit.line(
                c, x - len, y, x, y,
                Kit.alpha(if (i % 3 == 0) MAGENTA else CYAN, streakAlpha * (0.4f + seed)),
                1.1f * u,
                Paint.Cap.ROUND,
            )
        }

        // 三层脉冲环
        for (i in 0 until 3) {
            val phase = ((tMs % 2600L) / 2600f + i / 3f) % 1f
            val r = (0.13f + phase * 0.29f) * h
            val a = (1f - phase) * 0.28f
            Kit.paint.reset()
            Kit.paint.isAntiAlias = true
            Kit.paint.style = Paint.Style.STROKE
            Kit.paint.strokeWidth = 1.6f * u
            Kit.paint.color = Kit.alpha(if (i == 1) MAGENTA else CYAN, a)
            c.drawCircle(cx, cy, r, Kit.paint)
        }

        // 速度数字：渐变填充 + 同形光晕
        val size = 0.44f * h
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = size
        Kit.paint.textAlign = Paint.Align.CENTER
        val fm = Kit.paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f

        Kit.paint.color = Kit.alpha(CYAN, 0.30f)
        Kit.paint.maskFilter = android.graphics.BlurMaskFilter(22f * u, android.graphics.BlurMaskFilter.Blur.NORMAL)
        c.drawText(v.speedText, cx, baseline, Kit.paint)
        Kit.paint.maskFilter = null

        Kit.paint.shader = LinearGradient(
            cx, baseline + fm.ascent, cx, baseline + fm.descent,
            0xFFB9FBFF.toInt(), 0xFFFF6FE4.toInt(), Shader.TileMode.CLAMP,
        )
        Kit.paint.alpha = 255 // shader 会被 paint.alpha 再乘一次，不重置就会发灰
        c.drawText(v.speedText, cx, baseline, Kit.paint)
        Kit.paint.shader = null

        // 单位
        Kit.text(c, "km/h", cx, 0.715f * h, 12.5f * u, Kit.alpha(WHITE, 0.72f), Paint.Align.CENTER, Kit.mono, 0.22f)

        // 分段进度尺：26 格，按车速点亮
        val barW = 0.36f * w
        val bx0 = cx - barW / 2f
        val by = 0.775f * h
        val segs = 26
        val gap = 2.6f * u
        val segW = (barW - gap * (segs - 1)) / segs
        val lit = v.progress * segs
        for (i in 0 until segs) {
            val f = i / (segs - 1f)
            val color = when {
                i + 0.5f > lit -> 0x1FFFFFFF
                f < 0.5f -> Kit.blend(CYAN, MAGENTA, f / 0.5f)
                else -> Kit.blend(MAGENTA, 0xFFB14BFF.toInt(), (f - 0.5f) / 0.5f)
            }
            Kit.paint.reset()
            Kit.paint.isAntiAlias = true
            Kit.paint.color = color
            c.drawRect(bx0 + i * (segW + gap), by, bx0 + i * (segW + gap) + segW, by + 4.5f * u, Kit.paint)
        }
        Kit.text(c, "0", bx0, by + 20f * u, 10f * u, MUTED, Paint.Align.LEFT, Kit.medium)
        Kit.text(c, v.scale.toInt().toString(), bx0 + barW, by + 20f * u, 10f * u, MUTED, Paint.Align.RIGHT, Kit.medium)

        // 左下：连接状态与本次里程，压住整块左区
        val dotColor = if (v.connected) GREEN else 0xFF4A5361.toInt()
        Kit.paint.reset(); Kit.paint.isAntiAlias = true; Kit.paint.color = dotColor
        c.drawCircle(0.035f * w, 0.905f * h, 3.2f * u, Kit.paint)
        Kit.text(
            c, if (v.connected) "车辆已连接 · 实时遥测" else "未连接车辆 · 显示 --",
            0.055f * w, 0.912f * h, 10.5f * u, Kit.alpha(WHITE, 0.55f), Paint.Align.LEFT, Kit.medium,
        )
    }

    // ---------------------------------------------------------------- 右半屏

    private fun drawPanel(c: Canvas, u: Float, w: Float, h: Float, v: View) {
        val x0 = 0.545f * w
        val x1 = w - 20f * u

        // 中间那条极细的分界，带渐变淡出
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.shader = LinearGradient(
            0f, 0f, 0f, h, 0x00000000, 0x3335E6FF, Shader.TileMode.CLAMP,
        )
        c.drawRect(0.512f * w, 0.10f * h, 0.5125f * w + 1f * u, 0.90f * h, Kit.paint)
        Kit.paint.shader = null

        // 时间
        Kit.text(c, v.time, x0, 0.075f * h, 30f * u, WHITE, Paint.Align.LEFT, Kit.bold)
        Kit.text(
            c, if (v.connected) "BLE 实时" else "未连接",
            x1 - 9f * u, 0.068f * h, 10f * u, Kit.alpha(WHITE, 0.55f), Paint.Align.RIGHT, Kit.medium,
        )
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.color = if (v.connected) GREEN else 0xFF4A5361.toInt()
        c.drawCircle(x1 - 2f * u, 0.061f * h, 2.8f * u, Kit.paint)
        Kit.hairline(c, x0, x1, 0.105f * h, 0x1FFFFFFF, 1f * u)

        // 功率
        Kit.text(c, "实时功率", x0, 0.155f * h, 11f * u, MUTED, Paint.Align.LEFT, Kit.regular)
        Kit.text(
            c, if (v.peak > 0) "峰值 ${v.peak} W" else "峰值 -- W",
            x1, 0.155f * h, 10f * u, Kit.alpha(WHITE, 0.45f), Paint.Align.RIGHT, Kit.regular,
        )
        val powerTxt = v.power?.toString() ?: "--"
        Kit.text(c, powerTxt, x1 - 22f * u, 0.225f * h, 42f * u, WHITE, Paint.Align.RIGHT, Kit.black)
        Kit.text(c, "W", x1, 0.225f * h, 14f * u, MUTED, Paint.Align.RIGHT, Kit.medium)
        Kit.bar(c, x0, x1, 0.245f * h, 5f * u, v.powerFrac, 0x24FFFFFF, CYAN, MAGENTA, glow = true)
        Kit.hairline(c, x0, x1, 0.285f * h, 0x1FFFFFFF, 1f * u)

        // 电量 + 续航
        Kit.text(c, "电量", x0, 0.335f * h, 11f * u, MUTED, Paint.Align.LEFT, Kit.regular)
        val pct = v.battery?.let { "$it%" } ?: "--"
        Kit.text(c, pct, x0, 0.405f * h, 30f * u, WHITE, Paint.Align.LEFT, Kit.black)
        Kit.text(c, "续航 ${v.range}", x1, 0.365f * h, 10.5f * u, Kit.alpha(WHITE, 0.55f), Paint.Align.RIGHT, Kit.medium)
        Kit.text(c, "电压 ${v.volts}", x1, 0.405f * h, 10.5f * u, Kit.alpha(WHITE, 0.55f), Paint.Align.RIGHT, Kit.medium)
        Kit.bar(c, x0, x0 + (x1 - x0) * 0.62f, 0.425f * h, 6f * u, v.batteryFrac, 0x24FFFFFF, GREEN, 0xFF7CF7C2.toInt(), glow = true)
        Kit.hairline(c, x0, x1, 0.465f * h, 0x1FFFFFFF, 1f * u)

        // 三格统计
        val cols = floatArrayOf(x0, x0 + (x1 - x0) * 0.35f, x0 + (x1 - x0) * 0.70f)
        val labels = arrayOf("本次极速", "本次均速", "本次里程")
        val values = arrayOf("${v.maxSpeed} km/h", "${v.avgSpeed} km/h", "${v.trip} km")
        for (i in 0 until 3) {
            Kit.text(c, labels[i], cols[i], 0.525f * h, 9.5f * u, MUTED, Paint.Align.LEFT, Kit.regular)
            Kit.text(c, values[i], cols[i], 0.585f * h, 15f * u, WHITE, Paint.Align.LEFT, Kit.bold)
        }

        // 骑行时长 + 胎压，把右栏底部填满
        Kit.hairline(c, x0, x1, 0.635f * h, 0x18FFFFFF, 1f * u)
        Kit.text(c, "骑行时长", x0, 0.675f * h, 9.5f * u, MUTED, Paint.Align.LEFT, Kit.regular)
        Kit.text(c, v.duration, x0, 0.735f * h, 18f * u, WHITE, Paint.Align.LEFT, Kit.bold)
        Kit.text(c, "前 ${v.frontPressure} bar · 后 ${v.rearPressure} bar", x1, 0.708f * h, 10f * u, Kit.alpha(WHITE, 0.5f), Paint.Align.RIGHT, Kit.medium)

        // 底部收口：一条渐隐细线 + 左右两端的状态字
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.shader = LinearGradient(x0, 0f, x1, 0f, 0x665FD7FF, 0x00FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(x0, 0.815f * h, x1, 0.815f * h + 1f * u, Kit.paint)
        Kit.paint.shader = null
        Kit.text(c, "CAROS · NEON", x0, 0.865f * h, 9f * u, Kit.alpha(CYAN, 0.45f), Paint.Align.LEFT, Kit.mono, 0.22f)
        Kit.text(c, "MAX ${v.scale.toInt()}", x1, 0.865f * h, 9f * u, Kit.alpha(WHITE, 0.35f), Paint.Align.RIGHT, Kit.mono, 0.18f)
    }
}
