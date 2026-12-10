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
import com.caros.headunit.log.RunLog
import com.caros.headunit.ui.screens.LogScreen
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
 * 日志页渲一张：确认列表、侧栏按钮在 848×480 里排得下，
 * 顺带验证「落盘 + 报告」这条链路在真 Context 上能跑通。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogRenderTest {

    @Test
    fun renderLogScreenWithEntries() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        RunLog.resetForTest()
        RunLog.init(app)
        RunLog.i("BLE", "开始扫描附近车辆")
        RunLog.i("BLE", "发现 3 台候选设备")
        RunLog.w("JANK", "主线程无响应 ≥1500ms", "    at com.caros.headunit.ui.CarOsApp(CarOsApp.kt:120)")
        RunLog.e("投屏", "编码器启动失败：IllegalStateException")

        // 落盘：报告必须能在文件里读到，而不是只在内存里
        RunLog.flush()
        val logs = File(app.filesDir, "logs")
        assertTrue("日志目录没建出来", logs.isDirectory)
        val session = logs.listFiles()!!.maxByOrNull { it.lastModified() }!!
        val text = session.readText()
        assertTrue("日志没落盘", text.contains("开始扫描附近车辆"))
        assertTrue(text.contains("主线程无响应"))

        val report = RunLog.report()
        assertTrue(report.contains("## 设备"))
        assertTrue(report.contains("应用: CarOS"))
        assertTrue(report.contains("本次记录中没有崩溃") || report.contains("## 崩溃"))

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                    LogScreen(onBack = {})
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
        File(out, "logs-848.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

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
        assertTrue("日志页没画出来", nonBg > 400)
    }
}
