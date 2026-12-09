package com.caros.headunit

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.screens.SettingsScreen
import com.caros.headunit.ui.theme.CarColors
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/** 设置页加了「骑行数据」卡片，渲一张确认两列没撑出屏幕。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsRenderTest {

    @Test
    fun renderSettingsWithRideCard() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = VehicleViewModel(app)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                    SettingsScreen(
                        vm = vm,
                        onRequestPermissions = {},
                        uiScale = 0.9f,
                        onScaleChange = {},
                    )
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
        File(out, "settings-848.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        var nonBg = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if (bmp.getPixel(x, y) != 0xFF080B12.toInt()) nonBg++
                x += 7
            }
            y += 7
        }
        assertTrue("设置页没画出来", nonBg > 300)
    }
}
