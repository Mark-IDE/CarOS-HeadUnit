package com.caros.headunit

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.ui.cast.AutoConnect
import com.caros.headunit.ui.cast.WifiDirectLink
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 一键连接的编排。
 *
 * 这里钉的是**短路行为**：前一步失败就必须停下，后面几步保持 PENDING。
 * 这条如果不钉，以后改动很容易变成"失败了还硬往下跑"，用户会看到一串莫名其妙的
 * 报错，反而不知道卡在哪。
 *
 * 依赖全部用 lambda 注入，所以能在第 1、2 步就返回，不会碰真实 Wi-Fi。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AutoConnectTest {

    private fun auto(
        connected: Boolean,
        projection: NinebotTFTProjectionState,
    ): AutoConnect {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return AutoConnect(
            ctx = app,
            serial = null,
            wake = {},
            projection = { projection },
            bleConnected = { connected },
            p2p = WifiDirectLink(app),
        )
    }

    @Test
    fun `蓝牙没连就停在第一步`() = runBlocking {
        val snapshots = mutableListOf<List<AutoConnect.Step>>()
        val result = auto(connected = false, projection = NinebotTFTProjectionState.Idle)
            .run { snapshots += it }

        assertTrue(result.isFailure)
        val last = snapshots.last()
        assertEquals(5, last.size)
        assertEquals(AutoConnect.State.FAIL, last[0].state)
        assertEquals("唤醒仪表", last[1].title)
        assertEquals(AutoConnect.State.PENDING, last[1].state)
        assertEquals(AutoConnect.State.PENDING, last[4].state)
    }

    @Test
    fun `仪表没回执就停住不再试网络`() = runBlocking {
        val snapshots = mutableListOf<List<AutoConnect.Step>>()
        val result = auto(
            connected = true,
            projection = NinebotTFTProjectionState.NoAckFallback("没有应答"),
        ).run { snapshots += it }

        assertTrue(result.isFailure)
        val last = snapshots.last()
        assertEquals(AutoConnect.State.OK, last[0].state)
        assertEquals(AutoConnect.State.FAIL, last[1].state)
        // 仪表都没开门，热点必然不存在，后面三步不该再跑
        assertEquals(AutoConnect.State.PENDING, last[2].state)
        assertEquals(AutoConnect.State.PENDING, last[3].state)
        assertEquals(AutoConnect.State.PENDING, last[4].state)
    }

    @Test
    fun `失败时给的是下一步动作而不是错误码`() {
        val result = runBlocking {
            auto(connected = true, projection = NinebotTFTProjectionState.NoAckFallback("没有应答")).run { }
        }
        val msg = result.exceptionOrNull()?.message.orEmpty()
        assertTrue("提示里应该说明是仪表没应答：$msg", msg.contains("没有应答") || msg.contains("不支持"))
    }
}
