package com.caros.headunit

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.LegacyDashboard
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 把全部主题（27 套上游 + 3 套自研）各渲染一帧存成 PNG。
 *
 * 这不是"锦上添花"的测试，而是搬运后唯一能证明「主题真的画得出东西」的手段：
 * 编译通过只说明符号对得上，画面是否空白、是否抛异常，只有真跑一遍才知道。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeRenderTest {

    @Test
    fun renderEveryTheme() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val outDir = File("build/theme-shots").apply { mkdirs() }
        val snapshot = TelemetrySnapshot(
            speedKmh = 32.0,
            maxSpeedKmh = 47.0,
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
            vehicleRunningTimeSec = 1_830.0,
        )

        val failures = ArrayList<String>()
        val blanks = ArrayList<String>()

        DashThemeRef.all.forEach { ref ->
            runCatching {
                val bmp = LegacyDashboard.renderStandalone(ctx, snapshot, ref, 848, 480)
                File(outDir, "${ref.id}.png").outputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                // 全黑判定：抽样中心与四角，若全为 0xFF000000 视为没画出来
                if (isAllBlack(bmp)) blanks.add(ref.id)
            }.onFailure { e ->
                failures.add("${ref.id}: ${e::class.simpleName} ${e.message}")
            }
        }

        println("主题总数=${DashThemeRef.all.size}（自研 ${DashThemeRef.all.count { it.isCarTheme }} 套）")
        println("渲染失败=${failures.size} ${failures}")
        println("疑似空白=${blanks.size} $blanks")
        check(failures.isEmpty()) { "有主题渲染抛异常：$failures" }
    }

    private fun isAllBlack(bmp: Bitmap): Boolean {
        val xs = intArrayOf(bmp.width / 2, bmp.width / 4, bmp.width * 3 / 4, 4, bmp.width - 5)
        val ys = intArrayOf(bmp.height / 2, bmp.height / 4, bmp.height * 3 / 4, 4, bmp.height - 5)
        var nonBlack = 0
        for (x in xs) for (y in ys) {
            val c = bmp.getPixel(x.coerceIn(0, bmp.width - 1), y.coerceIn(0, bmp.height - 1))
            if (c != 0xFF000000.toInt()) nonBlack++
        }
        return nonBlack == 0
    }
}
