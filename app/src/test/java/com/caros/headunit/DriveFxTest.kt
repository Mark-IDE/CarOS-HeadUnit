package com.caros.headunit

import com.caros.headunit.ui.dashboard.DriveFx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 驾驶状态光效的判定逻辑：什么算「狠拉一把」，什么不算。 */
class DriveFxTest {

    @Test
    fun `功率陡增触发爆闪`() {
        val fx = DriveFx()
        fx.update(500.0, 0L)
        val s = fx.update(2600.0, 200L) // 0.2 秒涨 2100W
        assertEquals(1f, s.launch, 0.001f)
    }

    @Test
    fun `缓慢上升不触发`() {
        val fx = DriveFx()
        var t = 0L
        fx.update(200.0, t)
        // 每 200ms 涨 300W：正常人加速，不是一把到底
        repeat(12) {
            t += 200
            val s = fx.update(200.0 + it * 300.0, t)
            assertEquals("第 $it 帧不该触发", 0f, s.launch, 0.001f)
        }
    }

    @Test
    fun `爆闪约一秒内退干净`() {
        val fx = DriveFx()
        fx.update(500.0, 0L)
        fx.update(2600.0, 200L)
        var t = 200L
        var last = 1f
        repeat(12) {
            t += 100
            last = fx.update(2600.0, t).launch
        }
        assertTrue("1.2 秒后还有 $last，衰减太慢", last < 0.05f)
    }

    @Test
    fun `回充亮青色并按功率加深`() {
        val fx = DriveFx()
        fx.update(300.0, 0L)
        val weak = fx.update(-300.0, 200L).regen
        val strong = fx.update(-1500.0, 400L).regen
        assertTrue("弱回充应该亮一点", weak > 0.2f)
        assertTrue("强回充应该更亮：$weak vs $strong", strong > weak)
        assertEquals("回充不该触发加速光效", 0f, fx.update(-1500.0, 600L).launch, 0.001f)
    }

    @Test
    fun `断连时两束光都退出`() {
        val fx = DriveFx()
        fx.update(500.0, 0L)
        fx.update(2600.0, 200L)
        var t = 200L
        repeat(20) {
            t += 100
            fx.update(null, t)
        }
        val s = fx.update(null, t)
        assertEquals(0f, s.launch, 0.001f)
        assertEquals(0f, s.regen, 0.001f)
    }
}
