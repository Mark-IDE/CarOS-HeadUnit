package com.caros.headunit

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.DriveFx
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.caros.headunit.ui.dashboard.drawDriveFx
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import java.io.File
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * 把驾驶光效叠在一张真渲染的仪表上，输出对比图。
 *
 * 光效是 DrawScope 扩展，这里用和车机完全相同的调用方式贴上去，
 * 不是拿 PIL 另外画一遍——所以图里掉了什么，实机上就是掉了什么。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveFxRenderTest {

    private fun snapshot(power: Double) = TelemetrySnapshot(
        speedKmh = 46.0,
        avgSpeedKmh = 31.2,
        tripDistanceKm = 18.6,
        tripDurationSec = 1980.0,
        vehiclePowerWatts = power,
        peakPowerWatts = 4200.0,
        peakRegenWatts = 620.0,
        vehicleBatteryPercent = 72,
        vehicleBatteryVoltage = 60.4,
        vehicleRangeKm = 48.0,
        bleConnected = true,
        dashboardConnected = true,
        maxScaleKmh = 80.0,
    )

    private fun render(name: String, fx: DriveFx.State, power: Double) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val base = LegacyDashboard.renderFrame(
            app, snapshot(power), DashThemeRef.Car(CarTheme.POWER_GRID), 848, 480, 1_000L,
        )
        val img = base.asImageBitmap()

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                ComposeCanvas(Modifier.fillMaxSize()) {
                    drawImage(
                        image = img,
                        dstOffset = IntOffset.Zero,
                        dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    )
                    drawDriveFx(fx)
                }
            }
        }
        ShadowLooper.idleMainLooper()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        val view = activity.window.decorView
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val out = File("build/theme-shots").apply { mkdirs() }
        File(out, "fx-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // 光效叠上去了没有：底部若干像素的色相应当偏离原图
        val y = (h * 0.90f).toInt()
        val px = bmp.getPixel(w / 2, y)
        val basePx = base.getPixel(base.width / 2, (base.height * 0.90f).toInt())
        assertNotEquals("$name 的光效没叠上去", basePx, px)
    }

    @Test
    fun renderLaunch() {
        render("launch", DriveFx.State(launch = 1f), 3200.0)
    }

    @Test
    fun renderRegen() {
        render("regen", DriveFx.State(regen = 0.85f), -900.0)
    }
}
