package com.caros.headunit

import android.graphics.Paint
import com.caros.headunit.ui.dashboard.DashBuffer
import com.caros.headunit.ui.dashboard.DashSmoother
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 渲染管线的两处硬逻辑：三缓冲不能撕裂、平滑必须收敛。
 *
 * 这两件事在真机上出问题都很难复现（一个是偶发花屏，一个是数字停在半路），
 * 所以放在这里用确定性的方式压一遍。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashPipelineTest {

    @Test
    fun tripleBufferNeverTears() {
        val buf = DashBuffer(64, 64)
        val paint = Paint()
        val running = AtomicBoolean(true)
        val writes = AtomicInteger(0)

        val writer = Thread {
            var i = 1
            while (running.get()) {
                val c = buf.beginWrite()
                val color = 0xFF000000.toInt() or (i * 7919 and 0xFFFFFF)
                paint.color = color
                // 左右两半分开画：如果读的一方拿到了正在写的这张，
                // 就会看到"左半新色、右半旧色"，一测一个准
                c.drawRect(0f, 0f, 32f, 64f, paint)
                c.drawRect(32f, 0f, 64f, 64f, paint)
                buf.commit()
                writes.incrementAndGet()
                i++
            }
        }
        writer.start()

        var reads = 0
        var torn = 0
        val deadline = System.currentTimeMillis() + 1500
        while (System.currentTimeMillis() < deadline) {
            val bmp = buf.latest() ?: buf.current()
            if (bmp != null && !bmp.isRecycled) {
                val left = bmp.getPixel(4, 32)
                val right = bmp.getPixel(60, 32)
                if (left != right) torn++
                reads++
            }
        }
        running.set(false)
        writer.join(2000)

        println("三缓冲压力：写 ${writes.get()} 帧 / 读 $reads 次 / 撕裂 $torn 次")
        assertTrue("写入次数太少，压力不够：${writes.get()}", writes.get() > 200)
        assertEquals("读到了画了一半的帧", 0, torn)
        buf.release()
    }

    @Test
    fun smootherClimbsAndSettles() {
        val sm = DashSmoother()
        val idle = TelemetrySnapshot(speedKmh = 0.0, bleConnected = true)
        val cruise = idle.copy(speedKmh = 32.0)
        sm.step(idle, 0L)

        var prev = 0.0
        var t = 0L
        var last = idle
        repeat(200) {
            t += 8 // 125fps 的帧间隔
            last = sm.step(cruise, t)
            assertTrue("速度必须单调逼近，不能回头", last.speedKmh >= prev - 1e-9)
            assertTrue("一步不能跳太多", last.speedKmh - prev < 4.0)
            prev = last.speedKmh
        }
        println("平滑 1.6s 后 speed=${last.speedKmh} settled=${sm.settled}")
        assertEquals(32.0, last.speedKmh, 0.05)
        assertTrue("应该已经收敛", sm.settled)
        // 收敛后必须直接返回原对象，静态主题据此跳过重绘
        assertTrue("收敛后应透传原快照", sm.step(cruise, t + 8) === cruise)
    }

    @Test
    fun smootherJumpsOnDisconnect() {
        val sm = DashSmoother()
        val ride = TelemetrySnapshot(speedKmh = 30.0, bleConnected = true)
        sm.step(ride, 0L)
        val gone = TelemetrySnapshot(speedKmh = 30.0, bleConnected = false)
        val out = sm.step(gone, 8L)
        // 断连不能慢慢滑到 0，必须立刻按原值走（上游据此显示 --）
        assertEquals(30.0, out.speedKmh, 1e-9)
        assertTrue(sm.settled)
    }
}
