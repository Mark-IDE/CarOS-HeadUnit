package com.caros.headunit

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.caros.headunit.data.BleDevice
import com.caros.headunit.ui.screens.DeviceList
import com.caros.headunit.ui.screens.GenericProbeCard
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattSnapshot
import com.zyfzsi.ninebotdash.core.vehicle.VehicleBrandCatalog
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
 * 品牌设备列表的真渲染。
 *
 * 断言的是「品牌色真的画到屏幕上了」——这条能防住一类常见回退：
 * 有人把色条改成主色，功能测试全绿，但用户再也分不清哪台是九号、哪台是小牛。
 * 同时把画面存进 `build/brand-shots/`，交付前可以眼验。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrandListRenderTest {

    private val outDir = File("build/brand-shots").apply { mkdirs() }

    @Test
    fun `品牌列表按品牌着色`() {
        val devices = listOf(
            device("AA:BB:CC:11:22:33", "DEMO0000ABCD5678", -48, VehicleBrandCatalog.NINEBOT, sn = "DEMO0000ABCD5678"),
            device("D4:36:39:0A:1B:2C", "NIU-2A3F", -61, VehicleBrandCatalog.NIU),
            device("C8:47:8C:77:90:01", "Yadea-1234", -67, VehicleBrandCatalog.YADEA),
            device("F0:13:C3:55:AA:10", "AIMA-8823", -73, VehicleBrandCatalog.AIMA),
            device("E4:5F:01:9C:31:2B", "ZEEHO-AE8", -78, VehicleBrandCatalog.ZEEHO),
        )
        val snap = StandardGattSnapshot(
            brand = VehicleBrandCatalog.ZEEHO,
            deviceName = "ZEEHO-AE8",
            model = "AE8",
            serial = "ZH2024AE8001234",
            firmware = "V1.4.2",
            batteryPercent = 76,
            servicesSeen = listOf("电量", "设备信息"),
        )

        val bmp = render {
            Column(
                Modifier
                    .width(272.dp)
                    .fillMaxSize()
                    .background(CarColors.Background)
                    .padding(10.dp),
            ) {
                DeviceList(Modifier.weight(1f).fillMaxWidth(), devices, false) {}
                GenericProbeCard(snap)
            }
        }

        assertColorPresent(bmp, VehicleBrandCatalog.NINEBOT.colorHex, "九号青")
        assertColorPresent(bmp, VehicleBrandCatalog.NIU.colorHex, "小牛红")
        assertColorPresent(bmp, VehicleBrandCatalog.YADEA.colorHex, "雅迪橙")
    }

    private fun assertColorPresent(bmp: Bitmap, argb: Long, label: String) {
        val r = ((argb shr 16) and 0xFF).toInt()
        val g = ((argb shr 8) and 0xFF).toInt()
        val b = (argb and 0xFF).toInt()
        var hits = 0
        var y = 0
        while (y < bmp.height) {
            // 只扫左栏（272dp），列表就画在那儿，不用全屏找
            var x = 0
            while (x < 272) {
                val p = bmp.getPixel(x, y)
                val pr = (p shr 16) and 0xFF
                val pg = (p shr 8) and 0xFF
                val pb = p and 0xFF
                // 允许抗锯齿与 alpha 混合后的偏差
                if (kotlin.math.abs(pr - r) <= 26 && kotlin.math.abs(pg - g) <= 26 && kotlin.math.abs(pb - b) <= 26) {
                    hits++
                }
                x++
            }
            y++
        }
        assertTrue("$label 没画出来（命中 $hits 像素）", hits >= 20)
    }

    private fun device(
        address: String,
        name: String,
        rssi: Int,
        brand: com.zyfzsi.ninebotdash.core.vehicle.VehicleBrand,
        sn: String? = null,
    ) = BleDevice(
        address = address,
        name = name,
        rssi = rssi,
        sn = sn,
        brandId = brand.id,
        brandName = brand.displayName,
        brandShort = brand.shortName,
        brandColor = brand.colorHex,
        support = brand.support.rawValue,
        supportsPairing = brand.id == VehicleBrandCatalog.NINEBOT.id,
    )

    private fun render(content: @androidx.compose.runtime.Composable () -> Unit): Bitmap {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { MaterialTheme { content() } }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val w = 848
        val h = 480
        val view = activity.window.decorView
        view.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, w, h)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        File(outDir, "brand-list.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }
}
