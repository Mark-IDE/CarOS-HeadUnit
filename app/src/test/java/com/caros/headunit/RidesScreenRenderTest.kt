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
import com.caros.headunit.data.rides.Badge
import com.caros.headunit.data.rides.BadgeStore
import com.caros.headunit.data.rides.LaunchTimer
import com.caros.headunit.data.rides.RideRecord
import com.caros.headunit.data.rides.RideSummary
import com.caros.headunit.ui.screens.RideTab
import com.caros.headunit.ui.screens.RidesScreenContent
import com.caros.headunit.ui.theme.CarColors
import java.io.File
import java.util.Calendar
import kotlin.math.exp
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.Shadows.shadowOf

/**
 * 骑行日志三个 Tab 的实渲染。
 *
 * 用的是**构造出来的示例数据**，不是真车——断言只看"画出来了、没挤爆"，
 * 数字对不对由 RideCoreTest 负责。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RidesScreenRenderTest {

    private fun daysAgo(n: Int): Long {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_MONTH, -n)
        c.set(Calendar.HOUR_OF_DAY, 8 + n)
        c.set(Calendar.MINUTE, 20 + n)
        return c.timeInMillis
    }

    /** 造一条像真骑行的曲线：起步爬升 → 巡航起伏 → 偶尔一脚爆发。 */
    private fun curve(peakW: Float, points: Int): List<Float> {
        val out = ArrayList<Float>(points * 2)
        for (i in 0 until points) {
            val t = i.toFloat() / points
            // 巡航起伏 + 一次钟形爆发（用高斯窗而不是方窗，不然曲线像个台阶）
            val base = 700f + 550f * sin(t * 7f) + 120f * sin(t * 23f)
            val d = (i - points * 0.46f) / (points * 0.07f)
            val burst = peakW * 0.6f * exp(-d * d)
            val p = (base + burst).coerceIn(60f, peakW)
            val speed = (12f + 26f * sin(t * 4f)).coerceIn(0f, 60f)
            out.add(p)
            out.add(speed)
        }
        return out
    }

    private fun sampleRides(): List<RideRecord> = listOf(
        RideRecord(
            startMs = daysAgo(0), endMs = daysAgo(0) + 2_400_000, durationSec = 2400,
            movingSec = 1980, distanceKm = 18.6, avgSpeedKmh = 33.8, maxSpeedKmh = 52.0,
            peakPowerW = 4180, peakRegenW = 620, energyWh = 386.0, regenWh = 74.0,
            socStart = 88, socEnd = 61, curve = curve(4200f, 120),
        ),
        RideRecord(
            startMs = daysAgo(1), endMs = daysAgo(1) + 1_500_000, durationSec = 1500,
            movingSec = 1320, distanceKm = 9.4, avgSpeedKmh = 25.6, maxSpeedKmh = 41.0,
            peakPowerW = 2640, peakRegenW = 380, energyWh = 168.0, regenWh = 31.0,
            socStart = 61, socEnd = 52, curve = curve(2700f, 90),
        ),
        RideRecord(
            startMs = daysAgo(2), endMs = daysAgo(2) + 3_600_000, durationSec = 3600,
            movingSec = 3300, distanceKm = 31.2, avgSpeedKmh = 34.0, maxSpeedKmh = 47.0,
            peakPowerW = 1980, peakRegenW = 700, energyWh = 402.0, regenWh = 96.0,
            socStart = 100, socEnd = 58, curve = curve(2100f, 160),
        ),
        RideRecord(
            startMs = daysAgo(4), endMs = daysAgo(4) + 900_000, durationSec = 900,
            movingSec = 780, distanceKm = 4.2, avgSpeedKmh = 19.4, maxSpeedKmh = 28.0,
            peakPowerW = 1120, peakRegenW = 140, energyWh = 58.0, regenWh = 9.0,
            socStart = 47, socEnd = 43, curve = curve(1300f, 60),
        ),
        RideRecord(
            startMs = daysAgo(6), endMs = daysAgo(6) + 1_200_000, durationSec = 1200,
            movingSec = 1100, distanceKm = 12.8, avgSpeedKmh = 41.9, maxSpeedKmh = 58.0,
            peakPowerW = 3720, peakRegenW = 540, energyWh = 246.0, regenWh = 52.0,
            socStart = 74, socEnd = 55, curve = curve(3900f, 110),
        ),
    )

    private fun render(name: String, tab: RideTab, launch: LaunchTimer.State, best: Double, history: List<Double>) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val rides = sampleRides()
        val summary = RideSummary.of(rides, System.currentTimeMillis(), best)
        val badges = listOf(
            BadgeStore.Unlocked(Badge.FIRST_RIDE, 0L),
            BadgeStore.Unlocked(Badge.DIST_10, 0L),
            BadgeStore.Unlocked(Badge.PEAK_2K, 0L),
            BadgeStore.Unlocked(Badge.PEAK_4K, 0L),
            BadgeStore.Unlocked(Badge.SPEED_40, 0L),
            BadgeStore.Unlocked(Badge.LONG_30, 0L),
        )

        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize().background(CarColors.Background)) {
                    RidesScreenContent(
                        rides = rides,
                        summary = summary,
                        badges = badges,
                        launch = launch,
                        bestLaunchSec = best,
                        launchHistory = history,
                        recording = false,
                        liveKm = 0.0,
                        onDelete = {},
                        onResetLaunch = {},
                        onBack = {},
                        initialTab = tab,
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
        File(out, "rides-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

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
        assertTrue("$name 页没画出来（非背景像素 $nonBg）", nonBg > 400)
    }

    @Test
    fun renderLogTab() {
        render("log", RideTab.LOG, LaunchTimer.State(), 5.82, listOf(5.82, 6.14, 6.47))
    }

    @Test
    fun renderBadgesTab() {
        render("badges", RideTab.BADGES, LaunchTimer.State(), 5.82, listOf(5.82, 6.14))
    }

    @Test
    fun renderLaunchTab() {
        render(
            "launch", RideTab.LAUNCH,
            LaunchTimer.State(phase = LaunchTimer.Phase.DONE, resultSec = 5.82, lastResultSec = 5.82),
            5.82, listOf(5.82, 6.14, 6.47, 6.02),
        )
    }
}
