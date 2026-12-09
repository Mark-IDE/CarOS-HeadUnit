package com.caros.headunit

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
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
 * 自研「钛曜巨盘」在几种车机屏比例下的排版检查。
 *
 * 车机屏不是统一 16:9：1280×480 是超宽条屏、1024×600 是 4:3 老屏。
 * 主题按 480 高做等比换算，宽屏靠右侧信息轴拉长吸收，这里把三种尺寸各渲一帧，
 * 人工确认没有文字压线/溢出。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ApexSizingTest {

    @Test
    fun renderAcrossScreenRatios() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val outDir = File("build/theme-shots").apply { mkdirs() }

        val snapshot = TelemetrySnapshot(
            speedKmh = 32.0,
            maxSpeedKmh = 47.0,
            avgSpeedKmh = 18.4,
            headingDegrees = 0.0,
            hasGPSFix = true,
            tripDistanceKm = 8.42,
            tripDurationSec = 1_830.0,
            telemetrySource = TelemetrySource.VEHICLE_BLE,
            vehiclePowerWatts = 420.0,
            peakPowerWatts = 680.0,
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
            vehicleRunningTimeSec = 1_830.0,
        )

        listOf(848 to 480, 1280 to 480, 1024 to 600).forEach { (w, h) ->
            val bmp = LegacyDashboard.renderStandalone(ctx, snapshot, DashThemeRef.Upstream(DashboardTheme.APEX_DIAL), w, h)
            File(outDir, "apex-${w}x$h.png").outputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            // 自研主题也要在超宽屏/4:3 屏上验证一遍
            CarTheme.entries.forEach { car ->
                val shot = LegacyDashboard.renderStandalone(ctx, snapshot, DashThemeRef.Car(car), w, h)
                File(outDir, "${car.id}-${w}x$h.png").outputStream().use { out ->
                    shot.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
        }
    }
}
