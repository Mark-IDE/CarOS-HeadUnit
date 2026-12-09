package com.caros.headunit

import android.Manifest
import android.app.Application
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.screens.ProbeLevel
import com.caros.headunit.ui.screens.ProbeReport
import com.caros.headunit.ui.screens.SplashProbe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * 启动页自检：确认读的是真实系统状态，而不是写死的演示值。
 *
 * 断言方式是「改系统状态 → 结论跟着变」：只有真的去查权限和 provider，
 * 这条路才走得通。全绿的常量表过不了这几条。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SplashProbeTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun gps(on: Boolean) {
        val lm = app.getSystemService(LocationManager::class.java)
        shadowOf(lm).setProviderEnabled(LocationManager.GPS_PROVIDER, on)
    }

    @Test
    fun `没有定位权限时直接判为不可用`() {
        gps(true)
        val row = SplashProbe.location(app)
        assertEquals(ProbeLevel.BAD, row.level)
        assertEquals("无权限", row.value)
    }

    @Test
    fun `授权且系统定位打开后判为已开启`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        gps(true)
        val row = SplashProbe.location(app)
        assertEquals(ProbeLevel.OK, row.level)
        assertEquals("已开启", row.value)
    }

    @Test
    fun `有权限但系统定位关闭时只算警告`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        gps(false)
        val row = SplashProbe.location(app)
        assertEquals(ProbeLevel.WARN, row.level)
        assertEquals("系统未开", row.value)
    }

    @Test
    fun `没给蓝牙权限时判为未授予`() {
        val row = SplashProbe.bluetooth(app)
        assertEquals(ProbeLevel.BAD, row.level)
        assertEquals("未授予", row.value)
    }

    @Test
    fun `网易云没装是警告不是错误`() {
        // Robolectric 里没有 com.netease.cloudmusic；没装网易云不该算故障，
        // 本地音乐照样能放，所以是 WARN
        val row = SplashProbe.netease(app)
        assertEquals(ProbeLevel.WARN, row.level)
        assertEquals("未安装", row.value)
    }

    @Test
    fun `通知使用权默认未授权`() {
        val row = SplashProbe.mediaAccess(app)
        assertEquals(ProbeLevel.WARN, row.level)
        assertEquals("未授权", row.value)
    }

    @Test
    fun `collect 给出的行数和占位完全一致`() = runBlocking {
        val report = SplashProbe.collect(app)

        // 行数、标签都不能变：启动页在动画里换内容，行数一变整个面板会跳一下
        assertEquals(ProbeReport.Pending.left.size, report.left.size)
        assertEquals(ProbeReport.Pending.right.size, report.right.size)
        assertEquals(
            ProbeReport.Pending.left.map { it.label },
            report.left.map { it.label },
        )
        assertEquals(
            ProbeReport.Pending.right.map { it.label },
            report.right.map { it.label },
        )

        // 检测完就不该留「检测中」
        assertTrue("还有未完成的项", report.left.none { it.level == ProbeLevel.WAIT })
        assertTrue("还有未完成的项", report.right.none { it.level == ProbeLevel.WAIT })
    }

    @Test
    fun `设备参数是真实配置`() = runBlocking {
        val report = SplashProbe.collect(app)
        val screen = report.right[0].value
        // 形如 "848 × 480"，数字之间用乘号
        assertTrue("屏幕参数异常：$screen", Regex("""\d+ × \d+""").matches(screen))

        val system = report.right[1].value
        assertTrue("系统参数异常：$system", system.startsWith("Android ") && system.contains("API 33"))

        assertTrue("密度参数异常：${report.right[3].value}", report.right[3].value.endsWith(" dpi"))
    }

    @Test
    fun `机型名超长会截断`() {
        assertEquals("未知", SplashProbe.shorten(null))
        assertEquals("未知", SplashProbe.shorten("   "))
        assertEquals("M5100", SplashProbe.shorten("M5100"))

        val long = SplashProbe.shorten("A".repeat(40))
        assertEquals(14, long.length)
        assertTrue(long.endsWith("…"))
        assertNotEquals(long, "A".repeat(40))
    }
}
