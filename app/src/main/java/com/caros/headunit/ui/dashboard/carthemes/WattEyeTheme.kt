package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import kotlin.math.cos
import kotlin.math.sin

/**
 * 「瓦特之眼」——一块 270° 的功率盘，指针不是针，是一颗在弧上滑的光点。
 *
 * 弧的起点在左下、终点在右下，中间空出 90° 让人喘气；外圈 54 格刻度和一圈慢转的
 * 虚线圈提供「机械感」。中间只放一个数：功率。速度被赶到右边一栏。
 * 回充时整条弧变成青色并反向扫出，和正向输出在颜色上完全分开。
 */
internal object WattEyeTheme {

    private const val TEAL = 0xFF22E0C8.toInt()
    private const val AMBER = 0xFFFFC24A.toInt()
    private const val RED = 0xFFFF5A46.toInt()
    private const val INK = 0xFFEDF6F5.toInt()
    private const val MUTED = 0xFF66807E.toInt()
    private const val FAINT = 0xFF27363A.toInt()

    private const val START = 135f
    private const val SWEEP = 270f

    private val matrix = Matrix()

    fun render(s: TelemetrySnapshot, w: Int, h: Int, tMs: Long): Bitmap =
        Surface.draw("car.watt", w, h) { c, u ->
            val v = View(s)
            val wf = w.toFloat()
            val hf = h.toFloat()
            c.drawColor(0xFF04090B.toInt())

            val lw = minOf(wf, hf * 2.0f)
            val ox = (wf - lw) / 2f
            c.save()
            c.translate(ox, 0f)

            val cx = 0.255f * lw
            val cy = 0.525f * hf
            val r = 0.335f * hf
            val accent = if (v.regen) 0xFF56D8FF.toInt() else TEAL

            Kit.radial(c, cx, cy, r * 1.9f, Kit.alpha(accent, 0.10f + 0.10f * v.powerLoad), 0x0004090B)
            dial(c, u, hf, v, cx, cy, r, accent, tMs)
            hub(c, u, hf, v, cx, cy, accent)
            rightPanel(c, u, lw, hf, v, accent)

            c.restore()
        }

    // ------------------------------------------------------------ 表盘

    private fun dial(c: Canvas, u: Float, h: Float, v: View, cx: Float, cy: Float, r: Float, accent: Int, tMs: Long) {
        val load = if (v.regen) (v.powerAbs / 1500f).coerceIn(0f, 1f) else v.powerLoad

        // 慢转虚线环：9 秒一圈，纯装饰
        val rot = tMs / 1000f * 40f
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 1f * u
        Kit.paint.color = 0x26FFFFFF
        for (i in 0 until 24) {
            val a = rot + i * 15f
            c.drawArc(
                cx - r - 34f * u, cy - r - 34f * u, cx + r + 34f * u, cy + r + 34f * u,
                a, 6f, false, Kit.paint,
            )
        }

        // 刻度：54 格，每 9 格一个长刻度
        val ticks = 54
        for (i in 0..ticks) {
            val f = i / ticks.toFloat()
            val a = Math.toRadians((START + SWEEP * f).toDouble())
            val major = i % 9 == 0
            val inner = r + (if (major) 6f else 11f) * u
            val outer = r + 19f * u
            val on = f <= load + 0.001f
            val col = when {
                v.regen -> Kit.alpha(0xFF56D8FF.toInt(), if (on) 0.9f else 0.18f)
                on -> Kit.blend(TEAL, AMBER, (f / 0.85f).coerceIn(0f, 1f))
                else -> 0x1FFFFFFF
            }
            Kit.line(
                c,
                cx + (cos(a) * inner).toFloat(), cy + (sin(a) * inner).toFloat(),
                cx + (cos(a) * outer).toFloat(), cy + (sin(a) * outer).toFloat(),
                col, (if (major) 2f else 1f) * u, Paint.Cap.ROUND,
            )
        }

        val box = android.graphics.RectF(cx - r, cy - r, cx + r, cy + r)

        // 轨道
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 12f * u
        Kit.paint.strokeCap = Paint.Cap.ROUND
        Kit.paint.color = 0x14FFFFFF
        c.drawArc(box, START, SWEEP, false, Kit.paint)

        if (load > 0.004f) {
            val grad = SweepGradient(
                cx, cy,
                intArrayOf(TEAL, AMBER, RED, RED),
                floatArrayOf(0f, 0.40f, 0.66f, 0.75f),
            )
            matrix.setRotate(START, cx, cy)
            grad.setLocalMatrix(matrix)

            if (v.regen) {
                // 回充就是回充：整条弧只用一个青色，别混进"高负载"的暖色语义
                Kit.paint.shader = null
                Kit.paint.color = 0xFF56D8FF.toInt()
            } else {
                Kit.paint.shader = grad
                Kit.paint.color = 0xFFFFFFFF.toInt()
            }
            c.drawArc(box, START, SWEEP * load, false, Kit.paint)
            Kit.paint.shader = null

            // 弧头光点
            val a = Math.toRadians((START + SWEEP * load).toDouble())
            val hx = cx + (cos(a) * r).toFloat()
            val hy = cy + (sin(a) * r).toFloat()
            Kit.glow(c, 7f * u, hx, hy, Kit.alpha(accent, 0.55f), 9f * u)
            Kit.paint.reset()
            Kit.paint.isAntiAlias = true
            Kit.paint.color = 0xFFFFFFFF.toInt()
            c.drawCircle(hx, hy, 3.4f * u, Kit.paint)

            // 起止标签
            Kit.text(c, "0", cx - r * 0.86f, cy + r * 0.90f, 8.5f * u, 0xFF8FA8A4.toInt(), Paint.Align.CENTER, Kit.mono, 0.05f)
            Kit.text(
                c, v.peakHero + " kW", cx + r * 0.86f, cy + r * 0.90f, 8.5f * u, 0xFF8FA8A4.toInt(),
                Paint.Align.CENTER, Kit.mono, 0.05f,
            )
        }
    }

    // ------------------------------------------------------------ 圆心的数

    private fun hub(c: Canvas, u: Float, h: Float, v: View, cx: Float, cy: Float, accent: Int) {
        Kit.text(
            c, if (v.regen) "能量回收  REGEN" else "实时功率  POWER",
            cx, cy - 0.118f * h, 8.5f * u, MUTED, Paint.Align.CENTER, Kit.medium, 0.22f,
        )

        val size = 0.205f * h
        val txt = v.powerHero
        val dot = txt.indexOf('.')
        val head = if (dot >= 0) txt.substring(0, dot) else txt
        val tail = if (dot >= 0) txt.substring(dot) else ""
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = size
        val wh = Kit.paint.measureText(head)
        val wt = if (tail.isEmpty()) 0f else Kit.paint.measureText(tail)
        val start = cx - (wh + wt) / 2f
        val fm = Kit.paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f

        // 单位和数字排在同一基线上，单独占一行会顶到下面的瓦数
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.bold
        Kit.paint.textSize = 12.5f * u
        Kit.paint.letterSpacing = 0.10f
        val unitText = if (v.regen) "kW 回充" else "kW"
        val wu = Kit.paint.measureText(unitText)
        Kit.paint.letterSpacing = 0f
        val gap = 8f * u
        val groupStart = cx - (wh + wt + gap + wu) / 2f

        Kit.text(c, head, groupStart, baseline, size, INK, Paint.Align.LEFT, Kit.black)
        if (tail.isNotEmpty()) Kit.text(c, tail, groupStart + wh, baseline, size, accent, Paint.Align.LEFT, Kit.black)
        Kit.text(c, unitText, groupStart + wh + wt + gap, baseline, 12.5f * u, accent, Paint.Align.LEFT, Kit.bold, 0.10f)

        Kit.text(c, v.powerSub, cx, cy + 0.108f * h, 9f * u, MUTED, Paint.Align.CENTER, Kit.mono, 0.08f)
    }

    // ------------------------------------------------------------ 右栏

    private fun rightPanel(c: Canvas, u: Float, w: Float, h: Float, v: View, accent: Int) {
        val dx = 0.585f * w
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.color = 0x1CFFFFFF
        c.drawRect(dx, 0.14f * h, dx + 1f * u, 0.90f * h, Kit.paint)

        val rx = 0.625f * w
        val rx1 = w - 18f * u

        Kit.text(c, v.time, rx1, 0.078f * h, 13f * u, Kit.alpha(INK, 0.7f), Paint.Align.RIGHT, Kit.bold, 0.06f)

        // 这里不再写「车速」两个字：km/h 已经在旁边，两行文字挤在一起反而糊
        Kit.textMid(c, v.speedText, rx, 0.212f * h, 0.185f * h, INK, Paint.Align.LEFT, Kit.black)
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = 0.185f * h
        val sw = Kit.paint.measureText(v.speedText)
        Kit.text(c, "km/h", rx + sw + 9f * u, 0.245f * h, 10f * u, MUTED, Paint.Align.LEFT, Kit.mono, 0.10f)

        Kit.hairline(c, rx, rx1, 0.318f * h, 0x18FFFFFF, 1f * u)

        // 电量
        Kit.text(c, "电池电量", rx, 0.368f * h, 8.5f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.10f)
        Kit.text(
            c, v.battery?.let { "$it%" } ?: "--%", rx1, 0.368f * h,
            15f * u, batteryColor(v.battery), Paint.Align.RIGHT, Kit.bold,
        )
        Kit.bar(c, rx, rx1, 0.388f * h, 5f * u, v.batteryFrac, 0x1AFFFFFF, batteryColor(v.battery), batteryColor(v.battery))

        // 2×2
        val cells = arrayOf(
            Triple("续航", v.range.removeSuffix("km"), "km"),
            Triple("电压", v.volts.removeSuffix("V"), "V"),
            Triple("平均车速", v.avgSpeed, "km/h"),
            Triple("本次里程", v.trip, "km"),
        )
        val colW = (rx1 - rx) / 2f
        cells.forEachIndexed { i, (k, value, unit) ->
            val x = rx + (i % 2) * colW
            val y = (0.482f + (i / 2) * 0.118f) * h
            Kit.text(c, k, x, y, 8.5f * u, MUTED, Paint.Align.LEFT, Kit.regular, 0.08f)
            Kit.text(c, value, x, y + 0.042f * h, 15f * u, INK, Paint.Align.LEFT, Kit.bold)
            if (unit.isNotEmpty()) {
                Kit.paint.reset()
                Kit.paint.isAntiAlias = true
                Kit.paint.typeface = Kit.bold
                Kit.paint.textSize = 15f * u
                val vw = Kit.paint.measureText(value)
                Kit.text(c, unit, x + vw + 3f * u, y + 0.042f * h, 9f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.04f)
            }
        }

        Kit.hairline(c, rx, rx1, 0.735f * h, 0x18FFFFFF, 1f * u)

        // 底部两栏：本次峰值（暖色） / 回充峰值（青色）
        Kit.text(c, "本次峰值  kW", rx, 0.785f * h, 8.5f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.06f)
        Kit.text(c, v.peakHero, rx, 0.848f * h, 21f * u, AMBER, Paint.Align.LEFT, Kit.black)

        Kit.text(c, "回充峰值  kW", rx1, 0.785f * h, 8.5f * u, MUTED, Paint.Align.RIGHT, Kit.medium, 0.06f)
        Kit.text(
            c, String.format(java.util.Locale.US, "%.2f", v.regenKw), rx1, 0.848f * h,
            21f * u, Kit.alpha(0xFF56D8FF.toInt(), 0.92f), Paint.Align.RIGHT, Kit.black,
        )

        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.color = if (v.connected) accent else 0xFF39494B.toInt()
        c.drawCircle(rx1 - 4f * u, 0.928f * h, 3f * u, Kit.paint)
        Kit.text(
            c, if (v.connected) "BLE 实时" else "未连接",
            rx1 - 13f * u, 0.933f * h, 9f * u, MUTED, Paint.Align.RIGHT, Kit.medium, 0.10f,
        )
    }

    private fun batteryColor(p: Int?): Int = when {
        p == null -> MUTED
        p <= 20 -> RED
        p <= 40 -> AMBER
        else -> TEAL
    }
}
