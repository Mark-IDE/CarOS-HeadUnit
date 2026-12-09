package com.caros.headunit

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.caros.headunit.ui.screens.SplashMark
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

/**
 * 启动动画的静态帧渲染。
 *
 * 动画本身在单测里跑不起来（真实时钟 + 无限循环），所以只验它「画出来是什么样」：
 * 取扫过 85% 的那一帧，在 848×480 与 1280×480 两块屏上各画一次。
 * 目的是确认圆环没出界、文字没被裁、竖屏改成横屏后视觉重心仍在正中。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SplashRenderTest {

    private val outDir = File("build/splash-shots").apply { mkdirs() }

    @Test
    @Config(qualifiers = "w848dp-h480dp-mdpi")
    fun `848x480 启动帧`() = renderFrame("splash-848", 848, 480)

    @Test
    @Config(qualifiers = "w1280dp-h480dp-mdpi")
    fun `1280x480 启动帧`() = renderFrame("splash-1280", 1280, 480)

    private fun renderFrame(name: String, w: Int, h: Int) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Box(
                    Modifier.fillMaxSize().background(CarColors.Background),
                    contentAlignment = Alignment.Center,
                ) {
                    SplashMark(ringAlpha = 1f, sweep = 0.85f, wordAlpha = 1f)
                }
            }
        }
        ShadowLooper.idleMainLooper()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        val view = activity.window.decorView
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(outDir, "$name.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        // 背景是 #080B12，画出来的圆环和字必须和它有明显差别
        val bg = 0xFF080B12.toInt()
        var lit = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if (bmp.getPixel(x, y) != bg) lit++
                x += 3
            }
            y += 3
        }
        assertTrue("$name 几乎一片空白，SplashMark 没画出来（lit=$lit）", lit > 250)

        // 正中心必须有内容：环心是 CAROS 字标
        val cx = w / 2
        val cy = h / 2
        var centerLit = 0
        for (dy in -34..34 step 2) {
            for (dx in -90..90 step 2) {
                if (bmp.getPixel(cx + dx, cy + dy) != bg) centerLit++
            }
        }
        assertTrue("$name 中心区域没有文字（centerLit=$centerLit）", centerLit > 80)
    }
}
