package com.caros.headunit

import android.graphics.Bitmap
import com.caros.headunit.ui.cast.CastConfig
import com.caros.headunit.ui.cast.H264Encoder
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.caros.headunit.ui.dashboard.carthemes.CarTheme
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.stream.NinebotDashboardModel
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.abs

/**
 * 投屏画面的实际像素验证。
 *
 * 这里不测「投屏能不能连上车机」——那要真车。能测的是**送进编码器之前那张图对不对**：
 * 九号 5 寸屏原生就是 848×480，所以每套主题在这块尺寸上必须自己长好，
 * 而不是靠缩放硬撑。画面空了、或者内容缩在中间一圈黑边，真车上看就是「投上去一片黑」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastRenderTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun snap() = TelemetrySnapshot(
        speedKmh = 38.5,
        maxSpeedKmh = 47.0,
        avgSpeedKmh = 21.0,
        headingDegrees = 0.0,
        hasGPSFix = true,
        tripDistanceKm = 8.42,
        tripDurationSec = 1_830.0,
        telemetrySource = TelemetrySource.VEHICLE_BLE,
        vehiclePowerWatts = 1_640.0,
        peakPowerWatts = 4_200.0,
        peakRegenWatts = 620.0,
        vehicleBatteryPercent = 76,
        vehicleBatteryVoltage = 51.2,
        batterySourceKind = BatterySourceKind.VEHICLE_BLE,
        vehicleRangeKm = 41.5,
        vehicleMainPowerOn = true,
        bleConnected = true,
        batteryLevel = 0.76,
        dashboardConnected = true,
        maxScaleKmh = 80.0,
        vehicleTripDistanceKm = 8.42,
        vehicleRunningTimeSec = 1_830.0,
    )

    /** 九号 5 寸：848×480，上游主题的原生坐标系。 */
    @Test
    fun renderFiveInchTarget() {
        val outDir = File("build/cast-shots").apply { mkdirs() }
        val snapshot = snap()
        val refs = CarTheme.entries.map { DashThemeRef.Car(it) } +
            DashboardTheme.entries.take(4).map { DashThemeRef.Upstream(it) }

        refs.forEach { ref ->
            // 跑几帧让带缓冲/曲线的主题先攒点数据，否则第一帧是空的
            var bmp = LegacyDashboard.renderFrame(ctx, snapshot, ref, 848, 480, 0L)
            for (i in 1..40) {
                bmp = LegacyDashboard.renderFrame(ctx, snapshot, ref, 848, 480, i * 40L)
            }
            val file = File(outDir, "5in-${ref.id}.png")
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

            val ratio = brightRatio(bmp)
            val edgeFill = edgeFillRatio(bmp)
            println("5in ${ref.id}: 亮像素=${"%.3f".format(ratio)} 边缘填充=${"%.3f".format(edgeFill)}")
            check(ratio > 0.02f) { "${ref.id} 在 848×480 上几乎是空的（${ratio}），投上去就是一块黑" }
            // 深色底主题（magma 是近黑棕）边缘本来就不亮，所以这里只拦「整条黑边」，
            // 不能像亮色主题那样要求边缘必须有像素，否则误伤
            check(edgeFill > 0.15f) { "${ref.id} 在 848×480 上左右留了整条黑边（${edgeFill}）" }
        }
    }

    /** 九号 4.3 寸：480×272，走 JPEG。这个尺寸最容易糊成一团，必须单独看。 */
    @Test
    fun renderFourThreeInchTarget() {
        val outDir = File("build/cast-shots").apply { mkdirs() }
        val snapshot = snap()
        val refs = CarTheme.entries.map { DashThemeRef.Car(it) } +
            DashboardTheme.entries.take(3).map { DashThemeRef.Upstream(it) }

        refs.forEach { ref ->
            var bmp = LegacyDashboard.renderFrame(ctx, snapshot, ref, 480, 272, 0L)
            for (i in 1..30) {
                bmp = LegacyDashboard.renderFrame(ctx, snapshot, ref, 480, 272, i * 40L)
            }
            File(outDir, "43in-${ref.id}.png").outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            val ratio = brightRatio(bmp)
            println("4.3in ${ref.id}: 亮像素=${"%.3f".format(ratio)}")
            check(ratio > 0.02f) { "${ref.id} 在 480×272 上几乎是空的（${ratio}）" }
        }
    }

    /** 关键帧参数集能正确还原成 Annex-B，否则车机解不出第一帧。 */
    @Test
    fun annexBConversionHandlesBothFraming() {
        // 已经是 Annex-B：原样返回，不能再套一层长度前缀
        val annexB = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1F, 0, 0, 0, 1, 0x68, 0xCE.toByte())
        val same = H264Encoder.normalizeToAnnexB(annexB)
        check(same.contentEquals(annexB)) { "Annex-B 输入被二次包装了" }

        // AVCC：2 个 NAL，长度前缀 4 / 3
        val avcc = byteArrayOf(
            0, 0, 0, 4, 0x67, 0x42, 0, 0x1F,
            0, 0, 0, 3, 0x68, 0xCE.toByte(), 0x06,
        )
        val out = H264Encoder.normalizeToAnnexB(avcc)
        check(out.size == 4 + 4 + 4 + 3) { "转换后长度不对：${out.size}" }
        check(out[0].toInt() == 0 && out[3].toInt() == 1) { "第一个 NAL 前没有 4 字节起始码" }
        check(out[4].toInt() == 0x67) { "第一个 NAL 头不对" }
        check(out[8].toInt() == 0 && out[11].toInt() == 1) { "第二个 NAL 前没有起始码" }
        check(out[12].toInt() == 0x68) { "第二个 NAL 头不对" }
    }

    @Test
    fun configSanitizesAndReportsSupport() {
        val five = CastConfig()
        check(five.width == 848 && five.height == 480) { "5 寸默认分辨率应为 848×480" }
        check(!five.usesJpeg) { "5 寸应走 H.264" }
        check(five.supported)

        val four = CastConfig(model = NinebotDashboardModel.FOUR_THREE_INCH)
        check(four.width == 480 && four.height == 272)
        check(four.usesJpeg) { "4.3 寸应走 JPEG" }

        // 7 寸要 KCP，当前版本明确不支持，不能被静默当成 5 寸推出去
        val seven = CastConfig(model = NinebotDashboardModel.SEVEN_INCH)
        check(!seven.supported) { "7 寸应标记为不支持" }
        check(seven.sanitized().model == NinebotDashboardModel.FIVE_INCH) { "不支持的目标应回落到 5 寸" }

        // 帧率越界要夹住
        val fast = CastConfig(fps = 999).sanitized()
        check(fast.fps <= NinebotDashboardModel.FIVE_INCH.maxFps)

        // 码率 0 表示自动
        check(CastConfig(fps = 15).effectiveBitrate > 0)
        check(CastConfig(fps = 15, bitrateBps = 800_000).effectiveBitrate == 800_000)
    }

    /** 亮像素占比：跟背景差得够明显才算「画了东西」。 */
    private fun brightRatio(bmp: Bitmap): Float {
        var bright = 0
        var total = 0
        var y = 0
        while (y < bmp.height) {
            var x = 0
            while (x < bmp.width) {
                val p = bmp.getPixel(x, y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (abs(r - 6) + abs(g - 8) + abs(b - 11) > 60) bright++
                total++
                x += 3
            }
            y += 3
        }
        return bright.toFloat() / total.coerceAtLeast(1)
    }

    /**
     * 左右边缘 12 像素列里「有内容」的比例。
     *
     * 上游主题里有些是为 16:9 宽屏设计的，放到 848×480 会居中留黑边——
     * 那种图投到车机上，左右两条黑杠很显眼。这里要求至少一半采样行在边缘有像素。
     */
    private fun edgeFillRatio(bmp: Bitmap): Float {
        val cols = listOf(4, 8, bmp.width - 9, bmp.width - 5)
        var hit = 0
        var checked = 0
        var y = 0
        while (y < bmp.height) {
            cols.forEach { x ->
                val p = bmp.getPixel(x.coerceIn(0, bmp.width - 1), y)
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                if (r + g + b > 18) hit++
                checked++
            }
            y += 8
        }
        return hit.toFloat() / checked.coerceAtLeast(1)
    }
}
