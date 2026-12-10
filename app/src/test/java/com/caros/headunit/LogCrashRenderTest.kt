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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
 * 「上次崩了」这条路径：崩溃标记 → 启动读取 → 日志页红色卡片。
 *
 * 单独一个类是因为要在 [RunLog.init] 之前写 SharedPreferences，
 * 同一个沙箱里 init 只会跑一次。这里按真机分辨率 1280×480 渲染。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w1280dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LogCrashRenderTest {

    @Test
    fun crashFlagRestoredAndRendered() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        // 造一份「上次崩溃」的现场：标记 + 崩溃文件
        val crashDir = File(app.filesDir, "crashes").apply { mkdirs() }
        File(crashDir, "crash-20261210-173000.log").writeText(
            """
            # CarOS 崩溃报告
            - 应用: CarOS 1.22.1 (33)
            ## 崩溃前日志（最近 120 条，旧 → 新）
            ```
            12-10 17:29:58.100 I/BLE   开始扫描附近车辆
            12-10 17:29:59.900 E/BLE   连接超时：0x23 无响应
            ```
            """.trimIndent(),
        )
        val at = System.currentTimeMillis() - 15 * 60_000
        app.getSharedPreferences("caros_log", Application.MODE_PRIVATE).edit()
            .putBoolean("crash_pending", true)
            .putLong("crash_time", at)
            .putString("crash_type", "java.lang.NullPointerException")
            .putString("crash_msg", "Attempt to invoke virtual method 'int com.caros.headunit.data.VehicleTelemetry.getSpeedKmh()' on a null object reference")
            .commit()

        // Robolectric 建 Application 时已经跑过 init（那时还没有崩溃标记），
        // 清掉单例状态再 init 一次，走的就是冷启动真实路径。
        RunLog.resetForTest()
        RunLog.init(app)

        val stamp = RunLog.lastCrash.value
        assertNotNull("崩溃标记没读回来", stamp)
        assertEquals("java.lang.NullPointerException", stamp!!.type)
        assertTrue("崩溃文件没算进去", RunLog.crashFileCount() >= 1)
        // 崩溃前那两条应该被回灌进时间线
        assertTrue(
            "崩溃前日志没回灌",
            RunLog.entries.value.any { it.message.contains("连接超时") },
        )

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
        File(out, "logs-crash-1280.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        // 右下角侧栏应该出现红色崩溃卡：数一数偏红的像素
        var red = 0
        var y = 0
        while (y < h) {
            var x = (w * 0.62f).toInt()
            while (x < w) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                if (r > 120 && r > g + 40) red++
                x += 3
            }
            y += 3
        }
        assertTrue("没渲染出崩溃卡片（红像素 $red）", red > 60)
    }
}
