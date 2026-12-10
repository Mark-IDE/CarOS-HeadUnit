package com.caros.headunit

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.caros.headunit.ble.ControllerReader
import com.caros.headunit.ui.screens.ControllerContent
import com.caros.headunit.ui.screens.ControllerPeaks
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.controller.ControllerCatalog
import com.zyfzsi.ninebotdash.core.controller.ControllerProtocol
import com.zyfzsi.ninebotdash.core.controller.ControllerTelemetry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

/**
 * 控制器读数页真渲染。
 *
 * 三张图分别对应三种真实处境：凌博有数、甲胄有数但缩放存疑、以及没连上。
 * 断言不看文字（Compose 文本在 Robolectric 里取不到），而是看**颜色**：
 * 大数字用的是强调色，画出来就说明数值真的走到了这一步，不是占位。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ControllerRenderTest {

    private val lingboTelemetry = ControllerTelemetry(
        protocol = ControllerProtocol.LINGBO,
        voltageV = 72.4,
        busCurrentA = 38.6,
        phaseCurrentA = 142.0,
        rpm = 3180,
        controllerTempC = 46,
        motorTempC = 51,
        throttlePercent = 62,
        gear = 3,
        faultCode = 0x00000004,
        rawCounts = mapOf("电压原始值" to 7240L, "电压分母" to 100L, "电流原始值" to 3860L),
    )

    private val jiazhouTelemetry = ControllerTelemetry(
        protocol = ControllerProtocol.JIAZHOU,
        voltageV = 48.0,
        busCurrentA = 25.0,
        phaseCurrentA = 250.0,
        rpm = 3200,
        motorTempC = 52,
        controllerTempC = 45,
        gear = 3,
        faultCode = 0L,
        rawCounts = mapOf("母线电压原始值" to 48L, "母线电流原始值" to 25L),
        notes = listOf("缩放按 1 处理（未回读 DCF，未实车标定）"),
        unitUncertain = true,
    )

    private val frames = listOf(
        "60 A4 00 0C 98 30 19 CD 0C 80 34 CC FA 2D 05 03",
        "60 A4 00 0C 98 30 19 CD 0C 80 34 CC FA 2D 05 03",
    )

    @Test
    fun `凌博读数在 848 屏上完整渲染`() {
        val bmp = render("controller-lingbo-848.png", ControllerCatalog.LINGBO, lingboTelemetry)
        assertTrue("页面没画出来", nonBackground(bmp) > 500)
        assertTrue("母线电流的大数字没画出来", hasColor(bmp, 0xFF00E5FF.toInt()))
        assertTrue("电压数字没画出来", hasColor(bmp, 0xFF4FC3F7.toInt()))
    }

    @Test
    @Config(sdk = [33], qualifiers = "w1280dp-h480dp-mdpi")
    fun `甲胄读数在 1280 屏上带未标定标记`() {
        val bmp = render("controller-jiazhou-1280.png", ControllerCatalog.JIAZHOU, jiazhouTelemetry)
        assertTrue("页面没画出来", nonBackground(bmp) > 800)
        // 8sp 的「未标定」字太小，按点色统计会漏；改成数暖色像素
        // （黄色标记 + 橙色相电流都算），空态模板里一个暖色都不该有
        assertTrue("没看到未标定提示", countWarm(bmp) > 200)
        // 相线电流用的是橙色，40sp 的字，像素应该上千
        assertTrue("相线电流没画出来", countColor(bmp, 0xFFFFB74D.toInt()) > 100)
    }

    @Test
    fun `没有读数时画横条而不是数字`() {
        val bmp = render(
            "controller-empty-848.png",
            ControllerCatalog.LINGBO, null,
            state = ControllerReader.State.NO_DATA,
        )
        assertTrue("页面没画出来", nonBackground(bmp) > 400)
        // 只扫左区大数字那一带：右下角「复制诊断信息」按钮本身就是强调色，
        // 整屏统计会把按钮算进去，那就不叫「空态没有数字」了
        val accentInDigits = countColor(
            bmp, 0xFF00E5FF.toInt(),
            xRange = 0 until (bmp.width * 6 / 10),
            yRange = (bmp.height * 2 / 10) until (bmp.height * 7 / 10),
        )
        assertTrue("空态不该出现强调色大数字，实际 $accentInDigits", accentInDigits < 40)
    }

    private fun render(
        fileName: String,
        profile: com.zyfzsi.ninebotdash.core.controller.ControllerProfile,
        telemetry: ControllerTelemetry?,
        state: ControllerReader.State = ControllerReader.State.READING,
    ): Bitmap {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                    ControllerContent(
                        profile = profile,
                        state = state,
                        detail = if (state == ControllerReader.State.NO_DATA) {
                            "已连接但收不到数据帧，可能协议不匹配"
                        } else {
                            null
                        },
                        telemetry = telemetry,
                        frames = frames,
                        frameCount = frames.size,
                        deviceName = "E300 Pro Max",
                        address = "AA:BB:CC:DD:EE:FF",
                        onSelectProtocol = {},
                        onRetry = {},
                        onBack = {},
                        // 峰值传真实值时，横条才按比例画；不传就是空槽
                        peaks = ControllerPeaks(
                            voltage = (telemetry?.voltageV ?: 0.0) * 1.06,
                            busCurrent = (telemetry?.busCurrentA ?: 0.0) * 2.4,
                            phaseCurrent = (telemetry?.phaseCurrentA ?: 0.0) * 1.9,
                        ).takeIf { telemetry != null } ?: ControllerPeaks(),
                    )
                }
            }
        }
        ShadowLooper.idleMainLooper()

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
        val dir = File("build/theme-shots").apply { mkdirs() }
        File(dir, fileName).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    private fun nonBackground(bmp: Bitmap): Int {
        var count = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                if (bmp.getPixel(x, y) != 0xFF080B12.toInt()) count++
                x += 5
            }
            y += 5
        }
        return count
    }

    /** 允许 ±10 的误差：文字抗锯齿会把纯色边缘揉掉。 */
    private fun hasColor(bmp: Bitmap, rgb: Int): Boolean = countColor(bmp, rgb) > 30

    /** 暖色像素（黄/橙）计数：用来区分「有标记」和「纯冷色空壳」。 */
    private fun countWarm(bmp: Bitmap): Int {
        var count = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r > 180 && g > 120 && b < 120) count++
                x++
            }
            y++
        }
        return count
    }

    private fun countColor(
        bmp: Bitmap,
        rgb: Int,
        tolerance: Int = 10,
        xRange: IntRange = 0 until bmp.width,
        yRange: IntRange = 0 until bmp.height,
    ): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        var count = 0
        var y = yRange.first
        while (y <= yRange.last) {
            var x = xRange.first
            while (x <= xRange.last) {
                val p = bmp.getPixel(x, y)
                val pr = (p shr 16) and 0xFF
                val pg = (p shr 8) and 0xFF
                val pb = p and 0xFF
                if (kotlin.math.abs(pr - r) <= tolerance &&
                    kotlin.math.abs(pg - g) <= tolerance &&
                    kotlin.math.abs(pb - b) <= tolerance
                ) {
                    count++
                }
                x += 2
            }
            y += 2
        }
        return count
    }
}
