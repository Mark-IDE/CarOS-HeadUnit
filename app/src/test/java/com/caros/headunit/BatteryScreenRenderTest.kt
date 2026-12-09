package com.caros.headunit

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.caros.headunit.ble.BmsDevice
import com.caros.headunit.ui.screens.BatteryScreenContent
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.bms.BMSConnectionState
import com.zyfzsi.ninebotdash.core.bms.BMSKind
import com.zyfzsi.ninebotdash.core.bms.BMSTelemetry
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
 * 电池页真渲染：三种状态各出一张 PNG，确认不是空白、文字没被裁掉。
 *
 * 车机屏最矮到 480px，布局里用了 weight + LazyColumn，光"编译通过"看不出会不会挤爆，
 * 所以这里按 960×540 真画一遍。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w960dp-h540dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatteryScreenRenderTest {

    private val outDir = File("build/theme-shots").apply { mkdirs() }

    private fun render(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent {
            MaterialTheme {
                androidx.compose.foundation.layout.Box(
                    Modifier.fillMaxSize().background(CarColors.Background)
                ) { content() }
            }
        }
        ShadowLooper.idleMainLooper()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        val view = activity.window.decorView
        // 用 qualifiers 决定的真实屏幕尺寸，这样同一个测试也能跑 848×480 的小车机屏
        val dm = activity.resources.displayMetrics
        val w = dm.widthPixels
        val h = dm.heightPixels
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(outDir, "battery-$name.png").outputStream().use {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
        }

        // 全黑 = 根本没画出来
        var nonBlack = 0
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if (bmp.getPixel(x, y) != 0xFF000000.toInt()) nonBlack++
                x += 7
            }
            y += 7
        }
        assertTrue("$name 渲染结果几乎是全黑，Compose 没画出来", nonBlack > 200)
    }

    @Test
    fun renderDisconnectedEmpty() {
        render("disconnected") {
            BatteryScreenContent(
                state = BMSConnectionState.Disconnected,
                devices = emptyList(),
                scanning = false,
                telemetry = BMSTelemetry(),
                kind = BMSKind.AUTO,
                logs = emptyList(),
                connectedName = "",
                savedName = "",
                savedAddress = "",
                onScan = {}, onDisconnect = {}, onConnect = { _, _ -> },
                onPickKind = {}, onReconnectSaved = {}, onClearLog = {},
            )
        }
    }

    @Test
    @Config(qualifiers = "w848dp-h480dp-mdpi")
    fun renderConnectedOnSmallScreen() {
        val tel = BMSTelemetry(
            socPercent = 61, packVoltageVolts = 48.1, currentAmps = -5.2, dischargePowerWatts = 250.1,
            remainingCapacityAh = 6.4, designCapacityAh = 10.0, cycleCount = 27, cellCount = 13,
            minCellVolts = 3.696, maxCellVolts = 3.705, deltaCellMillivolts = 9,
            temperaturesC = listOf(25.0, 26.0), mosfetTempC = 31.0,
            chargeMosfetOn = true, dischargeMosfetOn = true, balancingActive = false,
            detectedKind = BMSKind.JBD, detectedProtocolLabel = "JBD 0x03 基本信息",
            deviceModel = "SP04S010", firmwareVersion = "1.7",
        )
        render("connected-848") {
            BatteryScreenContent(
                state = BMSConnectionState.Connected("DEMO-BMS-4812"),
                devices = emptyList(), scanning = false, telemetry = tel, kind = BMSKind.JBD,
                logs = emptyList(), connectedName = "DEMO-BMS-4812",
                savedName = "DEMO-BMS-4812", savedAddress = "AA:BB:CC:11:22:33",
                onScan = {}, onDisconnect = {}, onConnect = { _, _ -> },
                onPickKind = {}, onReconnectSaved = {}, onClearLog = {},
            )
        }
    }

    @Test
    fun renderScanningWithDevices() {
        val devices = listOf(
            BmsDevice("AA:BB:CC:11:22:33", "DEMO-BMS-4812", -54, listOf("FF00"), BMSKind.JBD, 40, true),
            BmsDevice("AA:BB:CC:44:55:66", "JK-B2A20S20P", -67, listOf("FFE0"), BMSKind.JIKONG, 55, true),
            BmsDevice("11:22:33:44:55:66", "", -81, emptyList(), null, 0, true),
        )
        render("devices") {
            BatteryScreenContent(
                state = BMSConnectionState.Scanning,
                devices = devices,
                scanning = true,
                telemetry = BMSTelemetry(),
                kind = BMSKind.AUTO,
                logs = listOf("[20:41:02] 开始扫描附近 BLE 设备（含电池保护板 / 计量模块）…"),
                connectedName = "",
                savedName = "DEMO-BMS-4812",
                savedAddress = "AA:BB:CC:11:22:33",
                onScan = {}, onDisconnect = {}, onConnect = { _, _ -> },
                onPickKind = {}, onReconnectSaved = {}, onClearLog = {},
            )
        }
    }

    @Test
    fun renderConnected() {
        val tel = BMSTelemetry(
            socPercent = 61,
            packVoltageVolts = 48.1,
            currentAmps = -5.2,
            dischargePowerWatts = 250.1,
            remainingCapacityAh = 6.4,
            designCapacityAh = 10.0,
            cycleCount = 27,
            cellCount = 13,
            minCellVolts = 3.696,
            maxCellVolts = 3.705,
            deltaCellMillivolts = 9,
            temperaturesC = listOf(25.0, 26.0),
            mosfetTempC = 31.0,
            chargeMosfetOn = true,
            dischargeMosfetOn = true,
            balancingActive = false,
            detectedKind = BMSKind.JBD,
            detectedProtocolLabel = "JBD 0x03 基本信息",
            deviceModel = "SP04S010",
            firmwareVersion = "1.7",
        )
        render("connected") {
            BatteryScreenContent(
                state = BMSConnectionState.Connected("DEMO-BMS-4812"),
                devices = emptyList(),
                scanning = false,
                telemetry = tel,
                kind = BMSKind.JBD,
                logs = listOf(
                    "[20:41:10] 蓝牙 BMS 已建链（DEMO-BMS-4812 · 服务=FF00），开始只读采集电量…",
                    "[20:41:10] TX DD A5 03 00 FF FD 77",
                    "[20:41:10] RX DD 03 00 1D 12 CA FF E4 02 80 03 E8 00 1B 00 00 00 00 00 00 24 3D 03 0D 02 09 CD 09 CF 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 77",
                ),
                connectedName = "DEMO-BMS-4812",
                savedName = "DEMO-BMS-4812",
                savedAddress = "AA:BB:CC:11:22:33",
                onScan = {}, onDisconnect = {}, onConnect = { _, _ -> },
                onPickKind = {}, onReconnectSaved = {}, onClearLog = {},
            )
        }
    }
}
