package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import kotlin.math.PI
import kotlin.math.sin

/**
 * 「熔岩核心」——左半屏是烧红的速度核心，右半屏是仪表读数。
 *
 * 速度数字用白热→橙的渐变，背后一团随车速增亮的余烬核心；
 * 左区不断有火星从底部升起（位置由索引哈希决定，跟时间线性推进，不需要存状态）。
 * 速度区约占屏宽 50%，右半屏用熔岩色分隔线切出电量环与统计。
 */
internal object MagmaCoreTheme {

    private const val EMBER = 0xFFFF6A00.toInt()
    private const val GOLD = 0xFFFFC24A.toInt()
    private const val HOT = 0xFFFFF4DE.toInt()
    private const val ASH = 0xFF8C7A6B.toInt()

    fun render(s: TelemetrySnapshot, w: Int, h: Int, tMs: Long): Bitmap =
        Surface.draw("car.magma", w, h) { c, u ->
            val v = View(s)
            val wf = w.toFloat()
            val hf = h.toFloat()
            c.drawColor(0xFF070302.toInt())
            Kit.radial(c, 0.26f * wf, 1.04f * hf, 0.95f * hf, 0x4AFF6A00, 0x00070302)
            Kit.radial(c, 0.16f * wf, 0.22f * hf, 0.55f * hf, 0x1AFF3B00, 0x00070302)

            val lw = minOf(wf, hf * 2.0f)
            val ox = (wf - lw) / 2f
            c.save()
            c.translate(ox, 0f)
            val cx = 0.255f * lw
            val cy = 0.47f * hf
            drawEmbers(c, u, lw, hf, v, tMs)
            drawCore(c, u, hf, v, cx, cy, tMs)
            drawSpeed(c, u, lw, hf, v, cx, cy)
            drawPowerStrip(c, u, lw, hf, v, cx)
            drawPanel(c, u, lw, hf, v)
            c.restore()
        }

    private fun drawSpeed(c: Canvas, u: Float, w: Float, h: Float, v: View, cx: Float, cy: Float) {
        val size = 0.44f * h
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = size
        Kit.paint.textAlign = Paint.Align.CENTER
        val fm = Kit.paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f

        Kit.paint.color = Kit.alpha(EMBER, 0.40f)
        Kit.paint.maskFilter = android.graphics.BlurMaskFilter(26f * u, android.graphics.BlurMaskFilter.Blur.NORMAL)
        c.drawText(v.speedText, cx, baseline, Kit.paint)
        Kit.paint.maskFilter = null

        Kit.paint.shader = LinearGradient(
            cx, baseline + fm.ascent, cx, baseline + fm.descent,
            0xFFFFFFFF.toInt(), 0xFFFFA22E.toInt(), Shader.TileMode.CLAMP,
        )
        Kit.paint.alpha = 255
        c.drawText(v.speedText, cx, baseline, Kit.paint)
        Kit.paint.shader = null

        Kit.text(c, "km/h", cx, 0.715f * h, 12.5f * u, Kit.alpha(HOT, 0.62f), Paint.Align.CENTER, Kit.mono, 0.22f)
    }

    /** 余烬核心：随车速变亮变大的橙红光团。 */
    private fun drawCore(c: Canvas, u: Float, h: Float, v: View, cx: Float, cy: Float, tMs: Long) {
        val flicker = 0.86f + 0.14f * sin(tMs / 420.0 * 2 * PI).toFloat()
        val baseR = (0.20f + 0.10f * v.progress) * h * flicker
        val a = (0.16f + 0.20f * v.progress) * flicker
        Kit.radial(c, cx, cy, baseR * 1.9f, Kit.alpha(0xFFFF7A00.toInt(), a), 0x00FF5A00)
        Kit.glow(c, baseR * 0.62f, cx, cy, Kit.alpha(0xFFFFB03A.toInt(), a * 0.85f), 30f * u)
    }

    /** 火星：竖向匀速上升 + 正弦横摆，位置完全由 (index, t) 推出。 */
    private fun drawEmbers(c: Canvas, u: Float, w: Float, h: Float, v: View, tMs: Long) {
        val count = 34
        for (i in 0 until count) {
            val hx = ((i * 73) % 100) / 100f
            val hphase = ((i * 37) % 100) / 100f
            val period = 2600L + (i % 7) * 420L
            val life = ((tMs + (hphase * period).toLong()) % period) / period.toFloat()
            val sway = sin((life * 3.2f + i) * PI * 2).toFloat() * (6f + 10f * hx) * u
            val x = (0.02f + hx * 0.46f) * w + sway
            val y = (1.02f - life * 1.06f) * h
            val fade = sin(life * PI).toFloat().coerceAtLeast(0f)
            val alpha = fade * (0.18f + 0.55f * v.progress) * (0.5f + hx * 0.8f)
            if (alpha <= 0.01f) continue
            val size = (0.9f + 1.6f * hx) * u * (0.7f + 0.6f * fade)
            Kit.paint.reset(); Kit.paint.isAntiAlias = true
            Kit.paint.color = Kit.blend(GOLD, EMBER, hx)
            Kit.paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
            c.drawCircle(x, y, size, Kit.paint)
        }
    }

    /** 左下：功率热条，像一根被烧红的金属条。 */
    private fun drawPowerStrip(c: Canvas, u: Float, w: Float, h: Float, v: View, cx: Float) {
        val x0 = 0.045f * w
        val x1 = 0.455f * w
        val y = 0.79f * h
        Kit.text(c, "实时功率", x0, y - 12f * u, 9.5f * u, ASH, Paint.Align.LEFT, Kit.medium, 0.12f)
        val txt = v.power?.let { "$it W" } ?: "-- W"
        Kit.text(c, txt, x1, y - 12f * u, 11.5f * u, Kit.alpha(HOT, 0.8f), Paint.Align.RIGHT, Kit.mono)
        Kit.bar(c, x0, x1, y, 7f * u, v.powerFrac, 0x26FFFFFF, EMBER, GOLD, glow = true)

        // 底部状态行
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.color = if (v.connected) 0xFFFFB03A.toInt() else 0xFF4A3A30.toInt()
        c.drawCircle(0.048f * w, 0.90f * h, 3.2f * u, Kit.paint)
        Kit.text(
            c, if (v.connected) "CORE ONLINE · 实时遥测" else "CORE OFFLINE · 显示 --",
            0.068f * w, 0.907f * h, 10f * u, Kit.alpha(HOT, 0.45f), Paint.Align.LEFT, Kit.mono, 0.10f,
        )
    }

    private fun drawPanel(c: Canvas, u: Float, w: Float, h: Float, v: View) {
        val x0 = 0.545f * w
        val x1 = w - 20f * u

        // 分界：一道从上到下渐隐的熔岩缝
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.shader = LinearGradient(0f, 0f, 0f, h, 0x00FF6A00, 0x66FF6A00, Shader.TileMode.CLAMP)
        c.drawRect(0.512f * w, 0.08f * h, 0.512f * w + 1.4f * u, 0.94f * h, Kit.paint)
        Kit.paint.shader = null

        Kit.text(c, v.time, x0, 0.075f * h, 30f * u, HOT, Paint.Align.LEFT, Kit.bold)
        Kit.text(
            c, if (v.connected) "BLE 实时" else "未连接",
            x1, 0.068f * h, 10f * u, Kit.alpha(HOT, 0.5f), Paint.Align.RIGHT, Kit.medium,
        )
        moltenDivider(c, u, x0, x1, 0.105f * h)

        // 电量环
        val ringCx = x0 + 0.085f * h
        val ringCy = 0.30f * h
        val ringR = 0.085f * h
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.style = Paint.Style.STROKE
        Kit.paint.strokeWidth = 7f * u
        Kit.paint.color = 0x26FFFFFF
        c.drawCircle(ringCx, ringCy, ringR, Kit.paint)
        Kit.paint.strokeCap = Paint.Cap.ROUND
        Kit.paint.color = EMBER
        Kit.paint.maskFilter = android.graphics.BlurMaskFilter(7f * u, android.graphics.BlurMaskFilter.Blur.NORMAL)
        c.drawArc(
            ringCx - ringR, ringCy - ringR, ringCx + ringR, ringCy + ringR,
            -90f, 360f * v.batteryFrac, false, Kit.paint,
        )
        Kit.paint.maskFilter = null
        Kit.text(c, v.battery?.let { "$it" } ?: "--", ringCx, ringCy, 22f * u, HOT, Paint.Align.CENTER, Kit.black)
        Kit.text(c, "电量 %", ringCx, ringCy + 0.135f * h, 9f * u, ASH, Paint.Align.CENTER, Kit.medium, 0.1f)

        // 右侧三行
        val rx = x0 + 0.215f * h
        val rows = arrayOf(
            "续航" to v.range,
            "电压" to v.volts,
            "胎压 前/后" to "${v.frontPressure}/${v.rearPressure}",
        )
        rows.forEachIndexed { i, (k, value) ->
            val y = (0.20f + i * 0.085f) * h
            Kit.text(c, k, rx, y, 10f * u, ASH, Paint.Align.LEFT, Kit.regular, 0.08f)
            Kit.text(c, value, x1, y, 15f * u, HOT, Paint.Align.RIGHT, Kit.bold)
        }

        moltenDivider(c, u, x0, x1, 0.475f * h)

        // 统计三格
        val cols = floatArrayOf(x0, x0 + (x1 - x0) * 0.35f, x0 + (x1 - x0) * 0.70f)
        val labels = arrayOf("本次极速", "本次均速", "本次里程")
        val values = arrayOf("${v.maxSpeed}", "${v.avgSpeed}", "${v.trip} km")
        for (i in 0 until 3) {
            Kit.text(c, labels[i], cols[i], 0.535f * h, 9.5f * u, ASH, Paint.Align.LEFT, Kit.regular)
            Kit.text(c, values[i], cols[i], 0.60f * h, 20f * u, HOT, Paint.Align.LEFT, Kit.bold)
        }

        // 骑行时长
        Kit.text(c, "骑行时长", x0, 0.705f * h, 9.5f * u, ASH, Paint.Align.LEFT, Kit.regular)
        Kit.text(c, v.duration, x0, 0.775f * h, 20f * u, HOT, Paint.Align.LEFT, Kit.bold)

        // 底部一条"热度刻度"，纯装饰但有读数感
        val ty = 0.84f * h
        for (i in 0 until 40) {
            val f = i / 39f
            val active = f <= v.progress
            Kit.paint.reset(); Kit.paint.isAntiAlias = true
            Kit.paint.color = if (active) Kit.blend(GOLD, EMBER, f) else 0x1FFFFFFF
            c.drawRect(x0 + i * ((x1 - x0) / 40f), ty, x0 + i * ((x1 - x0) / 40f) + 2f * u, ty + (if (i % 5 == 0) 9f else 5f) * u, Kit.paint)
        }
    }

    private fun moltenDivider(c: Canvas, u: Float, x0: Float, x1: Float, y: Float) {
        Kit.paint.reset(); Kit.paint.isAntiAlias = true
        Kit.paint.shader = LinearGradient(x0, y, x1, y, 0x66FF6A00, 0x00FF6A00, Shader.TileMode.CLAMP)
        c.drawRect(x0, y, x1, y + 1f * u, Kit.paint)
        Kit.paint.shader = null
    }
}
