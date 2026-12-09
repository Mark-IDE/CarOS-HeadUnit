package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import java.util.Locale

/**
 * 「功率台架」——把骑行台测功机那套搬上车机：一条 15 秒的功率曲线在跑，左边是当前值。
 *
 * 曲线用的是**真实采样**（每 50ms 记一格，共 300 格），不做任何伪造：
 * 刚打开时线很短，骑起来才慢慢铺满，这也正好是「记录仪」该有的样子。
 * 蓝色向下的是回充（反拖），负功率不参与正向曲线。
 */
internal object DynoTraceTheme {

    private const val LIME = 0xFFA6FF3C.toInt()
    private const val CYAN = 0xFF3BD9FF.toInt()
    private const val INK = 0xFFEFF7E6.toInt()
    private const val MUTED = 0xFF6C7A70.toInt()
    private const val DIM = 0xFF84958A.toInt()
    private const val FAINT = 0xFF2C3530.toInt()

    private const val CAP = 300
    private const val STEP_MS = 50L

    private val trace = PowerTrace(CAP, STEP_MS)
    private val scratch = FloatArray(CAP)
    private val path = Path()
    private val area = Path()

    fun render(s: TelemetrySnapshot, w: Int, h: Int, tMs: Long): Bitmap {
        val v = View(s)
        // 缓冲里统一存 kW，和坐标轴的量纲一致（之前存 W，导致曲线一律顶到天花板）
        trace.push(tMs, (v.power ?: 0) / 1000f)
        val n = trace.copyInto(scratch)
        return Surface.draw("car.dyno", w, h) { c, u ->
            val wf = w.toFloat()
            val hf = h.toFloat()
            c.drawColor(0xFF05080A.toInt())

            val lw = minOf(wf, hf * 2.0f)
            val ox = (wf - lw) / 2f
            c.save()
            c.translate(ox, 0f)

            val x0 = 18f * u
            val x1 = lw - 18f * u
            val accent = if (v.regen) CYAN else LIME

            Kit.radial(c, 0.10f * lw, 0.22f * hf, 0.52f * hf, Kit.alpha(accent, 0.10f), 0x0005080A)
            hero(c, u, lw, hf, v, x0, accent)
            plot(c, u, lw, hf, v, x0, x1, n, accent)

            Kit.hairline(c, x0, x1, 0.782f * hf, 0x1FFFFFFF, 1f * u)
            Kit.statStrip(
                c, u, x0, x1, 0.842f * hf, 0.920f * hf,
                listOf(
                    Stat("本次里程", v.trip, "km"),
                    Stat("最高车速", v.maxSpeed, "km/h"),
                    Stat("平均车速", v.avgSpeed, "km/h"),
                    Stat("电池电量", v.battery?.toString() ?: "--", "%", 0xFFA6FF3C.toInt()),
                ),
                labelColor = MUTED, valueColor = INK, unitColor = 0xFF5C6B60.toInt(), divider = 0x1AFFFFFF,
                valueSize = 20f,
            )

            c.restore()
        }
    }

    // ------------------------------------------------------------ 顶部大字

    private fun hero(c: Canvas, u: Float, w: Float, h: Float, v: View, x0: Float, accent: Int) {
        Kit.text(c, "实时功率  LIVE POWER", x0, 0.062f * h, 9f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.24f)

        val size = 0.19f * h
        Kit.text(c, v.powerHero, x0, 0.205f * h, size, INK, Paint.Align.LEFT, Kit.black)
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = size
        val nw = Kit.paint.measureText(v.powerHero)
        Kit.text(c, v.powerUnit, x0 + nw + 9f * u, 0.205f * h, 13f * u, accent, Paint.Align.LEFT, Kit.bold, 0.12f)
        Kit.text(c, v.powerSub, x0 + nw + 9f * u, 0.245f * h, 9.5f * u, MUTED, Paint.Align.LEFT, Kit.mono, 0.06f)

        // 右上三格：本次峰值 / 回充峰值 / 曲线峰值（单位写进标签，数值右对齐，避免顶出画面）
        val items = arrayOf(
            "本次峰值  kW" to v.peakHero,
            "回充峰值  kW" to String.format(Locale.US, "%.2f", v.regenKw),
            "曲线峰值  kW" to String.format(Locale.US, "%.2f", windowPeak()),
        )
        val rx1 = w - 18f * u
        val colW = 0.108f * w
        items.forEachIndexed { i, (k, value) ->
            val x = rx1 - (3 - i) * colW
            Kit.text(c, k, x, 0.062f * h, 8f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.06f)
            Kit.text(c, value, x, 0.118f * h, 20f * u, if (i == 0) accent else INK, Paint.Align.LEFT, Kit.bold)
        }
    }

    // ------------------------------------------------------------ 曲线

    private fun plot(
        c: Canvas,
        u: Float,
        w: Float,
        h: Float,
        v: View,
        x0: Float,
        x1: Float,
        n: Int,
        accent: Int,
    ) {
        val top = 0.318f * h
        val base = 0.718f * h
        val ph = base - top
        val scale = maxOf(v.peakKw * 1.04f, windowPeak() * 1.12f, 0.6f)

        // 横向网格 + 左侧 kW 刻度
        val steps = 4
        for (i in 0..steps) {
            val f = i.toFloat() / steps
            val y = base - f * ph
            Kit.hairline(c, x0, x1, y, if (i == 0) 0x33FFFFFF else 0x0FFFFFFF, 1f * u)
            Kit.text(
                c, String.format(Locale.US, "%.1f", scale * f), x0 + 3f * u, y - 4f * u,
                7.5f * u, if (i == 0) DIM else Kit.alpha(DIM, 0.5f), Paint.Align.LEFT, Kit.mono, 0.04f,
            )
        }

        // 峰值虚线
        val peakY = base - (v.peakKw.coerceAtMost(scale) / scale) * ph
        if (v.peakKw > 0.05f) {
            var x = x0
            while (x < x1) {
                val e = (x + 7f * u).coerceAtMost(x1)
                Kit.paint.reset(); Kit.paint.isAntiAlias = true
                Kit.paint.color = Kit.alpha(0xFFFFC24A.toInt(), 0.45f)
                c.drawRect(x, peakY, e, peakY + 1f * u, Kit.paint)
                x += 13f * u
            }
            Kit.text(
                c, "PEAK " + v.peakHero, x1, peakY - 6f * u, 8f * u,
                Kit.alpha(0xFFFFC24A.toInt(), 0.8f), Paint.Align.RIGHT, Kit.mono, 0.06f,
            )
        }

        if (n >= 1) {
            val stepX = (x1 - x0) / (CAP - 1f)
            path.reset()
            area.reset()
            var lastX = 0f
            for (i in 0 until n) {
                val kw = scratch[i].coerceAtLeast(0f)
                val x = x1 - (n - 1 - i) * stepX
                val y = base - (kw.coerceAtMost(scale) / scale) * ph
                if (i == 0) {
                    path.moveTo(x, y)
                    area.moveTo(x, base)
                    area.lineTo(x, y)
                    // 只有一个采样点时补一小段，否则 stroke 画不出任何东西
                    if (n == 1) path.lineTo(x + 0.6f * u, y)
                } else {
                    path.lineTo(x, y)
                    area.lineTo(x, y)
                }
                lastX = x
            }

            // 面积：竖向渐变，越高越亮
            area.lineTo(lastX, base)
            area.close()
            Kit.paint.reset()
            Kit.paint.isAntiAlias = true
            Kit.paint.shader = LinearGradient(0f, top, 0f, base, Kit.alpha(accent, 0.34f), Kit.alpha(accent, 0.0f), Shader.TileMode.CLAMP)
            c.drawPath(area, Kit.paint)
            Kit.paint.shader = null

            // 线：一层辉光 + 一层实线
            Kit.paint.reset()
            Kit.paint.isAntiAlias = true
            Kit.paint.style = Paint.Style.STROKE
            Kit.paint.strokeWidth = 6f * u
            Kit.paint.strokeJoin = Paint.Join.ROUND
            Kit.paint.strokeCap = Paint.Cap.ROUND
            Kit.paint.color = Kit.alpha(accent, 0.16f)
            c.drawPath(path, Kit.paint)
            Kit.paint.strokeWidth = 2f * u
            Kit.paint.color = accent
            c.drawPath(path, Kit.paint)

            // 采样头
            val headY = base - (scratch[n - 1].coerceAtLeast(0f).coerceAtMost(scale) / scale) * ph
            val hx = lastX
            Kit.glow(c, 5.5f * u, hx, headY, Kit.alpha(accent, 0.55f), 7f * u)
            Kit.paint.reset(); Kit.paint.isAntiAlias = true
            Kit.paint.color = 0xFFFFFFFF.toInt()
            c.drawCircle(hx, headY, 2.6f * u, Kit.paint)
            Kit.paint.style = Paint.Style.STROKE
            Kit.paint.strokeWidth = 1.4f * u
            Kit.paint.color = Kit.alpha(accent, 0.9f)
            c.drawCircle(hx, headY, 6.5f * u, Kit.paint)

            // 回充：轴下短柱 + 标注。柱子只占 8u，不能压到底部的时间轴
            if (v.regen) {
                Kit.paint.reset(); Kit.paint.isAntiAlias = true
                Kit.paint.shader = LinearGradient(0f, base, 0f, base + 9f * u, CYAN, Kit.alpha(CYAN, 0.15f), Shader.TileMode.CLAMP)
                c.drawRect(x1 - 9f * u, base, x1, base + 9f * u, Kit.paint)
                Kit.paint.shader = null
                Kit.text(c, "REGEN " + v.powerSub, x1 - 13f * u, base - 11f * u, 8.5f * u, CYAN, Paint.Align.RIGHT, Kit.mono, 0.04f)
            }

            // 采样不足时如实说明，而不是画一条假曲线
            if (n < CAP / 3) {
                val secs = String.format(Locale.US, "%.1f", n * STEP_MS / 1000f)
                Kit.text(
                    c, "采样中 $secs s / 15.0 s", x0 + 4f * u, base - 26f * u,
                    8.5f * u, Kit.alpha(DIM, 0.7f), Paint.Align.LEFT, Kit.mono, 0.06f,
                )
            }
        } else {
            Kit.text(c, "等待功率数据", x0 + 4f * u, top + 10f * u, 8.5f * u, Kit.alpha(DIM, 0.7f), Paint.Align.LEFT, Kit.mono)
        }

        // 时间轴
        val axisY = base + 13f * u
        arrayOf("-15s" to 0f, "-10s" to 1 / 3f, "-5s" to 2 / 3f, "现在" to 1f).forEach { (label, f) ->
            Kit.text(
                c, label, x0 + (x1 - x0) * f, axisY, 8f * u, Kit.alpha(DIM, 0.62f),
                if (f == 0f) Paint.Align.LEFT else if (f == 1f) Paint.Align.RIGHT else Paint.Align.CENTER,
                Kit.mono, 0.06f,
            )
        }
    }

    private fun windowPeak(): Float {
        val n = trace.copyInto(scratch)
        var m = 0f
        for (i in 0 until n) if (scratch[i] > m) m = scratch[i]
        return m
    }

    /** 15 秒功率环形缓冲：每 50ms 记一格，只存真实采样。 */
    private class PowerTrace(private val cap: Int, private val stepMs: Long) {
        private val buf = FloatArray(cap)
        private var head = 0
        private var count = 0
        private var lastMs = Long.MIN_VALUE

        fun push(tMs: Long, value: Float) {
            if (lastMs == Long.MIN_VALUE || tMs < lastMs) {
                head = 0
                count = 0
                buf[0] = value
                head = 1
                count = 1
                lastMs = tMs
                return
            }
            if (tMs - lastMs < stepMs) return
            buf[head] = value
            head = (head + 1) % cap
            if (count < cap) count++
            lastMs = tMs
        }

        fun copyInto(out: FloatArray): Int {
            for (i in 0 until count) {
                out[i] = buf[((head - count + i) % cap + cap) % cap]
            }
            return count
        }
    }
}
