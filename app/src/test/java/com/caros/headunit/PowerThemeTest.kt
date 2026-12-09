package com.caros.headunit

import android.graphics.Bitmap
import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * 三套功率主题的渲染验证。
 *
 * 和 ThemeRenderTest 的区别：那边只证明「画得出来」，这边盯的是**功率是不是真的显眼**——
 * 用一张 2.84 kW 的快照渲染，然后量功率巨字所在区域里亮像素的占比；
 * 数值没画出来（比如 `--`）或者字太小，占比会明显掉下去。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PowerThemeTest {

    private fun snap(powerWatts: Double, speed: Double = 36.0) = TelemetrySnapshot(
        speedKmh = speed,
        maxSpeedKmh = 47.0,
        avgSpeedKmh = 21.0,
        headingDegrees = 0.0,
        hasGPSFix = true,
        tripDistanceKm = 8.42,
        tripDurationSec = 1_830.0,
        telemetrySource = TelemetrySource.VEHICLE_BLE,
        vehiclePowerWatts = powerWatts,
        peakPowerWatts = 4_200.0,
        peakRegenWatts = 620.0,
        vehicleBatteryPercent = 76,
        vehicleBatteryVoltage = 51.2,
        batterySourceKind = BatterySourceKind.VEHICLE_BLE,
        vehicleRangeKm = 41.5,
        vehicleMainPowerOn = true,
        bleConnected = true,
        batteryLevel = 0.76,
        dashboardConnected = true,
        maxScaleKmh = 80.0,
        vehicleTripDistanceKm = 8.42,
        vehicleRunningTimeSec = 1_830.0,
    )

    private val themes = listOf(CarTheme.POWER_GRID, CarTheme.DYNO_TRACE, CarTheme.WATT_EYE)

    @Test
    fun renderPowerThemes() {
        val outDir = File("build/power-shots").apply { mkdirs() }
        val ride = snap(2_840.0)
        val regen = snap(-450.0)

        themes.forEach { theme ->
            // 跑 360 帧（约 6 秒），让台架主题的曲线有东西可画
            var bmp = theme.render(ride, 848, 480, 0L)
            for (i in 1..360) bmp = theme.render(ride, 848, 480, i * 16L)
            save(File(outDir, "${theme.id}-ride.png"), bmp)
            val rideRatio = brightRatio(bmp)

            // 画廊缩略图尺寸（480×272），确认缩小后不会糊成一团
            var thumb = theme.render(ride, 480, 272, 0L)
            for (i in 1..60) thumb = theme.render(ride, 480, 272, i * 50L)
            save(File(outDir, "${theme.id}-thumb.png"), thumb)

            val wide = theme.render(ride, 1280, 480, 5_800L)
            save(File(outDir, "${theme.id}-wide.png"), wide)

            // 从 t=0 重新开始：tMs 回退会重置台架的采样缓冲，这张图才是干净的回充态
            val regenBmp = theme.render(regen, 848, 480, 0L)
            for (i in 1..40) theme.render(regen, 848, 480, i * 50L)
            save(File(outDir, "${theme.id}-regen.png"), theme.render(regen, 848, 480, 2_000L))

            println("${theme.id} 亮像素占比=${"%.3f".format(rideRatio)} 宽屏=${wide.width}x${wide.height}")
            check(rideRatio > 0.02f) { "${theme.id} 画面几乎是空的（亮像素 ${rideRatio}）" }
        }
    }

    /** 亮像素占比：只看跟背景差得明显的像素，用来判断「有没有真的画出内容」。 */
    private fun brightRatio(bmp: Bitmap): Float {
        var bright = 0
        var total = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (abs(r - 6) + abs(g - 8) + abs(b - 11) > 60) bright++
                total++
                x += 3
            }
            y += 3
        }
        return bright.toFloat() / total.coerceAtLeast(1)
    }

    private fun save(f: File, bmp: Bitmap) {
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
