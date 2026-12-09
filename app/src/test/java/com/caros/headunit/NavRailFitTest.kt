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
import com.caros.headunit.ui.CarDestination
import com.caros.headunit.ui.CarOsScaffold
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.screens.HomeScreen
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

/**
 * 左栏七个入口在 480dp 高的屏上还装得下吗。
 *
 * 起因是实机截图里「设置」不见了：每项 55dp、加上品牌块和底部状态条一共 506dp，
 * 480dp 的屏直接把它顶到屏幕外，而且顶部没有任何提示。
 * 现在每项压到 44dp，并且整列可滚动兜底。
 *
 * 这个测试不数常量，而是渲一张真图，沿左栏扫一遍"这一行有没有东西"，
 * 数出竖排的墨块段数：品牌 C + 7 个入口 + 底部状态 = 至少 9 段。
 * 少一段就说明有一项又被挤丢了。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NavRailFitTest {

    @Test
    fun allSevenEntriesFitOnShortScreen() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = VehicleViewModel(app)
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

        activity.setContent {
            MaterialTheme {
                CarOsScaffold(
                    immersive = false,
                    current = CarDestination.HOME,
                    connected = false,
                    onPick = {},
                ) {
                    Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                        HomeScreen(
                            vm = vm,
                            onOpenVehicle = {}, onOpenMusic = {}, onOpenWeather = {},
                            onOpenSettings = {}, onOpenBattery = {}, onOpenRides = {},
                        )
                    }
                }
            }
        }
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
        File(out, "rail-848x480.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val runs = inkRuns(bmp, x0 = 8, x1 = w.coerceAtMost(72))
        val rows = inkRows(bmp, x0 = 8, x1 = w.coerceAtMost(72))
        // 标签是 9sp 的一行字（墨迹不到 14 行高），图标是 20dp 的方块——
        // 用高度把它们分开数：七个入口就是七行标签，少一行就是有一项被裁了。
        // 图标墨迹 14–18 行，标签只有 9–10 行，用高度就能分开。
        // 选中的那一项整块被高亮底色包住，图标和标签连成一段，数不进去——
        // 所以这里是「6 个未选中项 + 离线」之外再单看选中的，断言 6 行。
        val labels = runsDetail(bmp, x0 = 8, x1 = w.coerceAtMost(72))
            .count { it.second - it.first <= 12 && it.second < h - 60 }
        println("左栏统计：墨块 $runs 段（其中标签 $labels 行），有内容的行 $rows 行（高 $h）")
        assertTrue("左栏只数出 $runs 段墨块，七个入口应该都在（至少 9 段：品牌+7 项+状态）", runs >= 9)
        assertTrue("六个未选中入口只数出 $labels 行标签（应为 6），有一项的标签被裁了", labels == 6)

        // 最后一项（设置）之后再往下 40dp 内必须还有内容，否则就是被裁到底边了
        val lastInk = lastInkRow(bmp, x0 = 8, x1 = w.coerceAtMost(72))
        assertTrue("左栏内容贴到屏幕底边（y=$lastInk / h=$h），像是被裁掉了", lastInk < h - 6)
    }

    /* ------------------------------ 工具 ------------------------------ */

    /** 沿 y 扫，统计"这一行有非底色像素"的连续段数。 */
    private fun inkRuns(bmp: Bitmap, x0: Int, x1: Int): Int {
        var runs = 0
        var inRun = false
        for (y in 0 until bmp.height) {
            var ink = false
            var x = x0
            while (x < x1) {
                if (!isRailBg(bmp.getPixel(x, y))) {
                    ink = true
                    break
                }
                x++
            }
            if (ink && !inRun) {
                runs++
                inRun = true
            } else if (!ink) {
                inRun = false
            }
        }
        return runs
    }

    /** 每一段墨块的 (起, 止) 行号。 */
    private fun runsDetail(bmp: Bitmap, x0: Int, x1: Int): List<Pair<Int, Int>> {
        val out = ArrayList<Pair<Int, Int>>()
        var start = -1
        for (y in 0 until bmp.height) {
            var ink = false
            var x = x0
            while (x < x1) {
                if (!isRailBg(bmp.getPixel(x, y))) {
                    ink = true
                    break
                }
                x++
            }
            if (ink && start < 0) start = y
            if (!ink && start >= 0) {
                out.add(start to y - 1)
                start = -1
            }
        }
        if (start >= 0) out.add(start to bmp.height - 1)
        return out
    }

    /** 有多少行"沾了墨"。图标和标签都齐时，行数明显多于只剩图标时。 */
    private fun inkRows(bmp: Bitmap, x0: Int, x1: Int): Int {
        var rows = 0
        for (y in 0 until bmp.height) {
            var x = x0
            while (x < x1) {
                if (!isRailBg(bmp.getPixel(x, y))) {
                    rows++
                    break
                }
                x++
            }
        }
        return rows
    }

    private fun lastInkRow(bmp: Bitmap, x0: Int, x1: Int): Int {
        for (y in bmp.height - 1 downTo 0) {
            var x = x0
            while (x < x1) {
                if (!isRailBg(bmp.getPixel(x, y))) return y
                x++
            }
        }
        return -1
    }

    /** 导航栏底色 #111725，留一点容差给缩放抗锯齿。 */
    private fun isRailBg(px: Int): Boolean {
        val r = px shr 16 and 0xFF
        val g = px shr 8 and 0xFF
        val b = px and 0xFF
        return kotlin.math.abs(r - 0x11) <= 10 && kotlin.math.abs(g - 0x17) <= 10 &&
            kotlin.math.abs(b - 0x25) <= 10
    }
}
