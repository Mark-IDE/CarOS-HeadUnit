package com.caros.headunit

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 渲染耗时基准。
 *
 * 目的不是跑分，而是回答一个具体问题：**120fps 要求单帧 ≤ 8.3ms，哪几套跟不上**。
 * 这里用的是 Robolectric 的软件 Skia，绝对值和车机 GPU 差距很大（尤其模糊、渐变这类
 * 会明显偏慢），但同一台机器上的相对排序是可信的——慢的确实是慢。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderBenchTest {

    private fun snapshot() = TelemetrySnapshot(
        speedKmh = 32.0,
        maxSpeedKmh = 47.0,
        avgSpeedKmh = 18.0,
        headingDegrees = 0.0,
        hasGPSFix = true,
        tripDistanceKm = 8.42,
        tripDurationSec = 1_830.0,
        telemetrySource = TelemetrySource.VEHICLE_BLE,
        vehiclePowerWatts = 2_840.0,
        peakPowerWatts = 4_200.0,
        vehicleBatteryPercent = 76,
        vehicleBatteryVoltage = 51.2,
        batterySourceKind = BatterySourceKind.VEHICLE_BLE,
        vehicleRangeKm = 41.5,
        vehicleMainPowerOn = true,
        bleConnected = true,
        batteryLevel = 0.76,
        dashboardConnected = true,
        maxScaleKmh = 80.0,
        tirePressure = TirePressureReading(
            frontPressureBar = 2.4,
            frontTemperatureC = 28.0,
            rearPressureBar = 2.5,
            rearTemperatureC = 29.0,
        ),
        vehicleTripDistanceKm = 8.42,
    )

    @Test
    fun bench() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val s = snapshot()
        val report = StringBuilder()

        fun measure(label: String, w: Int, h: Int, run: (Long) -> Bitmap) {
            // 预热：第一帧要解 sprite、建渐变，不算
            repeat(6) { run(it * 16L) }
            val n = 40
            val t0 = System.nanoTime()
            repeat(n) { run(it * 16L) }
            val ms = (System.nanoTime() - t0) / 1e6 / n
            report.appendLine(String.format(java.util.Locale.US, "%-22s %4dx%-4d  %6.2f ms  %5.1f fps", label, w, h, ms, 1000.0 / ms))
        }

        // 上游：原生 848×480 与当前 960×543 两档对比，验证"按实际像素渲染"能省多少
        DashThemeRef.all.filterNot { it.isCarTheme }.forEach { ref ->
            measure(ref.id, 848, 480) { t -> LegacyDashboard.renderFrame(ctx, s, ref, 848, 480, t) }
        }
        val up = DashThemeRef.all.first { !it.isCarTheme }
        measure("${up.id}@960", 960, 543) { t -> LegacyDashboard.renderFrame(ctx, s, up, 960, 543, t) }
        measure("${up.id}@960(cold)", 960, 543) { t -> LegacyDashboard.renderFrame(ctx, s, up, 960, 543, t) }

        CarTheme.entries.forEach { car ->
            val ref = DashThemeRef.Car(car)
            measure(ref.id, 848, 480) { t -> LegacyDashboard.renderFrame(ctx, s, ref, 848, 480, t) }
        }
        measure("car.neon@1280", 1280, 480) { t -> LegacyDashboard.renderFrame(ctx, s, DashThemeRef.Car(CarTheme.NEON_PULSE), 1280, 480, t) }
        measure("car.grid@1280", 1280, 480) { t -> LegacyDashboard.renderFrame(ctx, s, DashThemeRef.Car(CarTheme.POWER_GRID), 1280, 480, t) }

        // 台架主题的曲线是 15 秒滚动窗口：上面的 46 帧预热只攒到 0.7 秒，
        // 这时画的是短短一段线。单独把 300 格填满再测，才是满屏曲线时的真实开销。
        run {
            val ref = DashThemeRef.Car(CarTheme.DYNO_TRACE)
            repeat(340) { LegacyDashboard.renderFrame(ctx, s, ref, 848, 480, it * 50L) }
            val t0 = System.nanoTime()
            val n = 40
            repeat(n) { LegacyDashboard.renderFrame(ctx, s, ref, 848, 480, 18_000L + it * 50L) }
            val ms = (System.nanoTime() - t0) / 1e6 / n
            report.appendLine(String.format(java.util.Locale.US, "%-22s %4dx%-4d  %6.2f ms  %5.1f fps  (曲线满窗)", "car.dyno@full", 848, 480, ms, 1000.0 / ms))
        }

        File("build/theme-shots").mkdirs()
        File("build/theme-shots/bench.txt").writeText(report.toString())
        println(report)
    }
}
