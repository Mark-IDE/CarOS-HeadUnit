package com.caros.headunit

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.CarDestination
import com.caros.headunit.ui.CarOsScaffold
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.caros.headunit.ui.screens.LegacyTopBar
import com.caros.headunit.ui.screens.remainingChromeHoldMs
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 经典主题的「整屏」布局。
 *
 * 以前的骨架是 Row(导航栏, 内容)，导航栏永远占着左边 78dp；
 * 现在导航栏是浮层，全屏时整条滑出，内容要从 x=0 铺起。
 * 这个测试就是把两种状态各渲一张 848×480，用像素说话——
 * 不是断言"某个状态变量变成了 false"，而是真的量左边那一条到底是什么颜色。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImmersiveChromeTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    /** 导航栏底色（CarColors.Surface），用来判断左边那一条是栏还是仪表。 */
    private val railColor = 0xFF111725.toInt()

    @Test
    fun fullscreenDropsRail() {
        val windowed = capture(immersive = false, withBar = true, name = "chrome-windowed").also {
            save(it, "chrome-windowed.png")
        }
        val fullscreen = capture(immersive = true, withBar = false, name = "chrome-fullscreen").also {
            save(it, "chrome-fullscreen.png")
        }
        save(capture(immersive = true, withBar = true, name = "chrome-fullscreen-bar"), "chrome-fullscreen-bar.png")

        // 窗口态：最左一列基本全是导航栏底色
        val railRatio = railRatio(windowed)
        assertTrue("窗口态左栏应占满最左一列，实际 $railRatio", railRatio > 0.95f)

        // 全屏态：同一个位置换成仪表画面，几乎不再有导航栏底色
        val fullRatio = railRatio(fullscreen)
        assertTrue("全屏态左栏应已滑出，实际残存 $fullRatio", fullRatio < 0.02f)

        // 而且铺满整宽：仪表在 x=4 和 x=840 都该有内容（不是被挤到中间一条）
        assertTrue("全屏态左侧应有画面", fullscreen.getPixel(4, 240) != Color.Black.value.toInt())
        assertTrue("全屏态右侧应有画面", fullscreen.getPixel(844, 240) != Color.Black.value.toInt())
    }

    @Test
    fun chromeHoldRestartsAndExpires() {
        // 刚唤出：还剩满额
        assertEquals(3_000L, remainingChromeHoldMs(shownAtMs = 10_000, nowMs = 10_000))
        // 中途又点了一下（shownAt 被刷新）：重新从满额算
        assertEquals(3_000L, remainingChromeHoldMs(shownAtMs = 12_000, nowMs = 12_000))
        // 到点前 1 秒：还剩 1 秒，不会提前收
        assertEquals(1_000L, remainingChromeHoldMs(shownAtMs = 10_000, nowMs = 12_000))
        // 超时：返回 0（调用方据此立刻收起，不再死等）
        assertEquals(0L, remainingChromeHoldMs(shownAtMs = 10_000, nowMs = 20_000))
    }

    /* ------------------------------ 工具 ------------------------------ */

    private fun capture(immersive: Boolean, withBar: Boolean, name: String): Bitmap {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels

        // 窗口态内容区只有 848-78 宽、还要给顶栏让出一条，主题按这个尺寸重画；全屏就是整幅
        val barH = 44
        val dashW = if (immersive) w else w - 78
        val dashH = if (immersive) h else h - barH
        val dash = LegacyDashboard.renderStandalone(
            app, snapshot(), DashThemeRef.Car(CarTheme.DYNO_TRACE), dashW, dashH,
        )

        activity.setContent {
            MaterialTheme {
                CarOsScaffold(
                    immersive = immersive,
                    current = CarDestination.DASH,
                    connected = true,
                    onPick = {},
                ) {
                    Box(Modifier.fillMaxSize().background(Color.Black)) {
                        if (immersive) {
                            // 全屏：画布铺满整屏，顶栏浮在它上面（几秒后自己收起）
                            Image(
                                bitmap = dash.asImageBitmap(),
                                contentDescription = name,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            if (withBar) {
                                LegacyTopBar(
                                    title = "功率台架",
                                    subtitle = "@CarOS · 自研 · 实时遥测",
                                    fullscreen = true,
                                    onBack = {},
                                    onGallery = {},
                                    onToggleFullscreen = {},
                                )
                            }
                        } else {
                            // 窗口：顶栏实心占位，仪表从它下面开始，谁都不压谁
                            Column(Modifier.fillMaxSize()) {
                                LegacyTopBar(
                                    title = "功率台架",
                                    subtitle = "@CarOS · 自研 · 实时遥测",
                                    fullscreen = false,
                                    onBack = {},
                                    onGallery = {},
                                    onToggleFullscreen = {},
                                    solid = true,
                                )
                                Image(
                                    bitmap = dash.asImageBitmap(),
                                    contentDescription = name,
                                    contentScale = ContentScale.FillBounds,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }

        shadowOf(android.os.Looper.getMainLooper()).idle()

        val view = activity.window.decorView
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        return bmp
    }

    /** 最左一列里导航栏底色占多少（跳过顶部控制条那一段，那里有渐变蒙版）。 */
    private fun railRatio(bmp: Bitmap): Float {
        var hit = 0
        var total = 0
        for (y in 90 until bmp.height step 4) {
            total++
            if (near(bmp.getPixel(6, y), railColor)) hit++
        }
        return hit.toFloat() / total
    }

    private fun near(px: Int, target: Int, tol: Int = 6): Boolean =
        kotlin.math.abs((px shr 16 and 0xFF) - (target shr 16 and 0xFF)) <= tol &&
            kotlin.math.abs((px shr 8 and 0xFF) - (target shr 8 and 0xFF)) <= tol &&
            kotlin.math.abs((px and 0xFF) - (target and 0xFF)) <= tol

    private fun save(bmp: Bitmap, name: String) {
        val out = File("build/theme-shots").apply { mkdirs() }
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun snapshot(): TelemetrySnapshot = TelemetrySnapshot(
        speedKmh = 32.0,
        headingDegrees = 0.0,
        hasGPSFix = true,
        maxSpeedKmh = 47.0,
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
}
