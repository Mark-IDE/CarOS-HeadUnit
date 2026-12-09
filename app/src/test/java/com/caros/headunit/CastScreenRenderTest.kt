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
import com.caros.headunit.ui.screens.CastScreen
import com.caros.headunit.ui.theme.CarColors
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.math.abs

/**
 * 投屏页的实机尺寸渲染。
 *
 * 两个尺寸都要看：车厢里的车机是 848×480，但用户也可能先在手机上点一遍，
 * 手机竖屏那一版如果挤成一列小字，等于这个功能在手机上不可用。
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastScreenRenderTest {

    @Test
    @Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
    fun renderOnHeadUnit() = render("cast-848.png", 848, 480)

    @Test
    @Config(sdk = [33], qualifiers = "w400dp-h820dp-mdpi")
    fun renderOnPhone() = render("cast-phone.png", 400, 820)

    private fun render(name: String, w: Int, h: Int) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = VehicleViewModel(app)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                    CastScreen(vm = vm, onBack = {})
                }
            }
        }
        ShadowLooper.idleMainLooper()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        val dm = activity.resources.displayMetrics
        val pxW = dm.widthPixels
        val pxH = dm.heightPixels
        val view = activity.window.decorView
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(pxW, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(pxH, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, pxW, pxH)
        val bmp = Bitmap.createBitmap(pxW, pxH, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val out = File("build/cast-shots").apply { mkdirs() }
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        var nonBg = 0
        var y = 0
        while (y < pxH) {
            var x = 0
            while (x < pxW) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (abs(r - 8) + abs(g - 11) + abs(b - 18) > 18) nonBg++
                x += 5
            }
            y += 5
        }
        assertTrue("$name 几乎没画出内容（$nonBg 个非背景采样点）", nonBg > 200)
        println("$name ${pxW}x${pxH} 非背景采样点=$nonBg")
    }
}
