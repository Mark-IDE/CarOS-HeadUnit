package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import kotlin.math.sin

/**
 * 「功率矩阵」——照参考图那套赛道仪表的骨架重做，主角换成功率。
 *
 * 构图从上到下：通栏分段量程（每格 1/76 满量程）→ 功率巨字（整数白、小数取色）
 * → LED 矩阵条 → 四格统计条；速度退到右侧一栏，只做陪衬。
 * 满量程取本次峰值功率，所以这套表在骑行中读的是「离自己的上限还有多远」。
 */
internal object PowerGridTheme {

    private const val MINT = 0xFF35E3A4.toInt()
    private const val AMBER = 0xFFFFC24A.toInt()
    private const val RED = 0xFFFF5A46.toInt()
    private const val ICE = 0xFF56D8FF.toInt()
    private const val INK = 0xFFF0F4F7.toInt()
    private const val MUTED = 0xFF6B7783.toInt()
    private const val FAINT = 0xFF2A323B.toInt()

    fun render(s: TelemetrySnapshot, w: Int, h: Int, tMs: Long): Bitmap =
        Surface.draw("car.grid", w, h) { c, u ->
            val v = View(s)
            val wf = w.toFloat()
            val hf = h.toFloat()
            c.drawColor(0xFF06080B.toInt())

            val accent = if (v.regen) ICE else loadColor(v.powerLoad)

            // 底板铺满整块屏：网格和呼吸光先按全宽画，再收窄内容区。
            // 否则 1280 这类宽屏会在左右各留一条没有网格的黑边，像没适配。
            background(c, u, wf, hf, v, accent)

            // 超宽条屏把内容收窄到 2:1，避免量程条被拉成一条细线
            val lw = minOf(wf, hf * 2.0f)
            val ox = (wf - lw) / 2f
            c.save()
            c.translate(ox, 0f)

            val x0 = 18f * u
            val x1 = lw - 18f * u
            topScale(c, u, hf, v, x0, x1)
            hero(c, u, hf, v, x0 + (x1 - x0) * 0.295f, 0.44f * hf, accent, tMs)
            matrix(c, u, hf, v, x0, lw * 0.615f, accent, tMs)
            rightPanel(c, u, lw, hf, v, accent)

            // 统计条上方的分隔线（参考图那一根）
            Kit.hairline(c, x0, x1, 0.828f * hf, 0x1FFFFFFF, 1f * u)
            Kit.statStrip(
                c, u, x0, x1, 0.872f * hf, 0.942f * hf,
                listOf(
                    Stat("峰值功率", if (v.connected) v.peakHero else "--", "kW", AMBER),
                    Stat("本次里程", v.trip, "km"),
                    Stat("平均车速", v.avgSpeed, "km/h"),
                    Stat("电池电量", v.battery?.toString() ?: "--", "%", batteryColor(v.battery)),
                ),
                labelColor = MUTED, valueColor = INK, unitColor = 0xFF7D8A96.toInt(), divider = 0x1AFFFFFF,
                valueSize = 19f,
            )

            c.restore()
        }

    // ------------------------------------------------------------ 背景

    private fun background(c: Canvas, u: Float, w: Float, h: Float, v: View, accent: Int) {
        val load = v.powerLoad
        Kit.radial(c, 0.28f * w, 0.60f * h, 0.62f * h, Kit.alpha(accent, 0.09f + 0.13f * load), 0x0006080B)

        Kit.paint.reset()
        Kit.paint.isAntiAlias = false
        Kit.paint.color = 0x07FFFFFF
        for (i in 1..9) {
            val x = w * i / 10f
            c.drawRect(x, 0.20f * h, x + 1f * u, 0.80f * h, Kit.paint)
        }
        for (i in 1..4) {
            val y = (0.20f + i * 0.15f) * h
            c.drawRect(0f, y, w, y + 1f * u, Kit.paint)
        }
    }

    // ------------------------------------------------------------ 顶部量程

    private fun topScale(c: Canvas, u: Float, h: Float, v: View, x0: Float, x1: Float) {
        Kit.segments(
            c, x0, x1, 0.058f * h, 8f * u,
            count = 76, frac = if (v.regen) 0f else v.powerLoad,
            gap = 2f * u, track = 0x12FFFFFF, colorAt = ::loadColor,
        )

        val peak = v.peakKw
        val labels = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        // 还没连车时峰值是 0，满量程四个「0.00」会把刻度读成一排废数；
        // 只留左端 0 和右端「--」，中间空着，一眼看出「量程待定」
        val known = peak > 0.01f
        labels.forEachIndexed { i, f ->
            if (!known && i in 1..3) return@forEachIndexed
            val x = x0 + (x1 - x0) * f
            val txt = when {
                i == 0 -> "0"
                !known -> "-- kW"
                i == labels.size - 1 -> String.format(java.util.Locale.US, "%.2f kW", peak)
                else -> String.format(java.util.Locale.US, "%.2f", peak * f)
            }
            val align = when (i) {
                0 -> Paint.Align.LEFT
                labels.size - 1 -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            Kit.text(
                c, txt, x, 0.128f * h, 8.5f * u,
                if (i == 0) MUTED else 0xFF8895A2.toInt(),
                align, Kit.mono, 0.06f,
            )
        }
    }

    // ------------------------------------------------------------ 功率巨字

    private fun hero(c: Canvas, u: Float, h: Float, v: View, cx: Float, cy: Float, accent: Int, tMs: Long) {
        val size = 0.395f * h
        val txt = v.powerHero
        val dot = txt.indexOf('.')

        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.black
        Kit.paint.textSize = size
        val head = if (dot >= 0) txt.substring(0, dot) else txt
        val tail = if (dot >= 0) txt.substring(dot) else ""
        val wHead = Kit.paint.measureText(head)
        val wTail = if (tail.isEmpty()) 0f else Kit.paint.measureText(tail)
        val start = cx - (wHead + wTail) / 2f
        val fm = Kit.paint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f

        // 背后一团随负载变亮的呼吸光，不用 blur 描字，省一次大尺寸模糊
        val pulse = 0.9f + 0.1f * sin(tMs / 900.0).toFloat()
        Kit.radial(
            c, cx, cy, 0.30f * h,
            Kit.alpha(accent, (0.10f + 0.14f * v.powerLoad) * pulse), 0x0006080B,
        )

        Kit.text(c, "实时功率  LIVE POWER", cx, 0.243f * h, 9f * u, MUTED, Paint.Align.CENTER, Kit.medium, 0.26f)

        if (v.power == null) {
            // 未连接：画两根横条，不用字符 `--`（见 Kit.dashPair）
            Kit.dashPair(c, cx, cy, size, Kit.alpha(INK, 0.30f))
        } else {
            Kit.text(c, head, start, baseline, size, INK, Paint.Align.LEFT, Kit.black)
            if (tail.isNotEmpty()) {
                Kit.text(c, tail, start + wHead, baseline, size, accent, Paint.Align.LEFT, Kit.black)
            }
        }

        // 单位 + 精确瓦数，居中排一行
        val unitText = if (v.power == null) "kW" else v.powerUnit
        val subText = if (v.power == null) "  ·  等待车辆数据" else "  ·  " + v.powerSub
        val unitTint = if (v.power == null) MUTED else accent
        val unitY = 0.623f * h
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.typeface = Kit.bold
        Kit.paint.textSize = 12.5f * u
        Kit.paint.letterSpacing = 0.16f
        val wu = Kit.paint.measureText(unitText)
        Kit.paint.letterSpacing = 0f
        Kit.paint.typeface = Kit.medium
        Kit.paint.textSize = 10f * u
        val ws = Kit.paint.measureText(subText)
        val total = wu + ws
        Kit.text(c, unitText, cx - total / 2f, unitY, 12.5f * u, unitTint, Paint.Align.LEFT, Kit.bold, 0.16f)
        Kit.text(c, subText, cx - total / 2f + wu, unitY, 10f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.10f)
    }

    // ------------------------------------------------------------ LED 矩阵

    private fun matrix(c: Canvas, u: Float, h: Float, v: View, x0: Float, x1: Float, accent: Int, tMs: Long) {
        val y = 0.695f * h
        // 回充时矩阵从右往左亮，用青色，和正向输出的暖色彻底分开
        Kit.segments(
            c, x0, x1, y, 16f * u,
            count = 46, frac = if (v.regen) v.regenLoad else v.powerLoad,
            gap = 2.5f * u, track = 0x14FFFFFF,
            reverse = v.regen,
            colorAt = if (v.regen) { _ -> Kit.alpha(ICE, 0.95f) } else ::loadColor,
        )

        // 满负载时最右一格闪一下，给"顶到峰值"一个明确的视觉信号
        if (v.powerLoad > 0.96f && !v.regen) {
            val blink = 0.55f + 0.45f * sin(tMs / 120.0).toFloat()
            Kit.rrect(
                c, x1 - 17f * u, y, x1, y + 16f * u, 4f * u,
                Kit.alpha(0xFFFFFFFF.toInt(), blink * 0.85f),
            )
        }

        Kit.text(c, "功率矩阵  POWER MATRIX", x0, 0.775f * h, 8.5f * u, 0xFF5A6874.toInt(), Paint.Align.LEFT, Kit.medium, 0.20f)
        Kit.text(
            c, "峰值 " + v.peakHero + " kW", x1, 0.775f * h, 8.5f * u,
            Kit.alpha(AMBER, 0.75f), Paint.Align.RIGHT, Kit.mono, 0.04f,
        )

        // 状态行
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.color = if (v.connected) accent else 0xFF3A424B.toInt()
        c.drawCircle(x0 + 4f * u, 0.812f * h, 3.2f * u, Kit.paint)
        Kit.text(
            c, if (v.connected) "BLE 实时遥测" else "未连接 · 显示 --",
            x0 + 14f * u, 0.817f * h, 9.5f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.10f,
        )
        Kit.text(
            c, if (v.regen) "REGEN 能量回收中" else if (v.connected) "DRIVE 输出中" else "",
            x1, 0.817f * h, 9.5f * u,
            if (v.regen) Kit.alpha(ICE, 0.9f) else Kit.alpha(accent, 0.75f),
            Paint.Align.RIGHT, Kit.medium, 0.14f,
        )
    }

    // ------------------------------------------------------------ 右栏

    private fun rightPanel(c: Canvas, u: Float, w: Float, h: Float, v: View, accent: Int) {
        val dx = 0.645f * w
        Kit.paint.reset()
        Kit.paint.isAntiAlias = true
        Kit.paint.shader = LinearGradient(0f, 0.14f * h, 0f, 0.80f * h, 0x00FFFFFF, 0x26FFFFFF, Shader.TileMode.CLAMP)
        c.drawRect(dx, 0.14f * h, dx + 1f * u, 0.80f * h, Kit.paint)
        Kit.paint.shader = null

        val rx = 0.688f * w
        val rx1 = w - 18f * u

        Kit.text(c, "车速  SPEED", rx, 0.172f * h, 9f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.24f)
        if (v.speed == null) {
            // 同一个理由：大字号不画 `--`
            val size = 0.215f * h
            Kit.dashPair(c, rx1, 0.288f * h - 0.36f * size, size, Kit.alpha(INK, 0.30f), centered = false)
        } else {
            Kit.text(c, v.speedText, rx1, 0.288f * h, 0.215f * h, INK, Paint.Align.RIGHT, Kit.black)
        }
        Kit.text(c, "km/h", rx1, 0.352f * h, 10f * u, MUTED, Paint.Align.RIGHT, Kit.mono, 0.12f)

        Kit.hairline(c, rx, rx1, 0.432f * h, 0x1AFFFFFF, 1f * u)

        Kit.text(c, "电池电量", rx, 0.478f * h, 9f * u, MUTED, Paint.Align.LEFT, Kit.medium, 0.12f)
        Kit.text(
            c, v.battery?.let { "$it%" } ?: "--%", rx1, 0.522f * h,
            22f * u, batteryColor(v.battery), Paint.Align.RIGHT, Kit.bold,
        )
        Kit.bar(
            c, rx, rx1, 0.548f * h, 5f * u, v.batteryFrac,
            0x1AFFFFFF, batteryColor(v.battery), batteryColor(v.battery), glow = false,
        )

        val rows = arrayOf(
            "续航" to v.range,
            "电压" to v.volts,
            "时长" to v.duration,
        )
        rows.forEachIndexed { i, (k, value) ->
            val y = (0.635f + i * 0.062f) * h
            Kit.text(c, k, rx, y, 9.5f * u, MUTED, Paint.Align.LEFT, Kit.regular, 0.08f)
            Kit.text(c, value, rx1, y, 14f * u, INK, Paint.Align.RIGHT, Kit.bold)
        }
    }

    // ------------------------------------------------------------ 工具

    private fun loadColor(f: Float): Int =
        if (f < 0.55f) Kit.blend(MINT, AMBER, f / 0.55f)
        else Kit.blend(AMBER, RED, (f - 0.55f) / 0.45f)

    private fun batteryColor(p: Int?): Int = when {
        p == null -> MUTED
        p <= 20 -> RED
        p <= 40 -> AMBER
        else -> MINT
    }
}
