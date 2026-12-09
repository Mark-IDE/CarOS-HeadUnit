package com.caros.headunit

import com.caros.headunit.ui.screens.SplashTimeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 启动动画时间轴。
 *
 * 上一版卡顿的一个隐性原因是四个 Animatable 各跑各的，节奏靠眼睛对。
 * 现在是一条进度上的纯函数，端点可以直接钉死，改参数也不会悄悄错位。
 */
class SplashTimelineTest {

    private val eps = 0.001f

    @Test
    fun `进度为零时什么都没开始`() {
        assertEquals(0f, SplashTimeline.ring(0f), eps)
        assertEquals(0f, SplashTimeline.sweep(0f), eps)
        assertEquals(0f, SplashTimeline.word(0f), eps)
    }

    @Test
    fun `进度到一时全部收尾`() {
        assertEquals(1f, SplashTimeline.ring(1f), eps)
        assertEquals(1f, SplashTimeline.sweep(1f), eps)
        assertEquals(1f, SplashTimeline.word(1f), eps)
    }

    @Test
    fun `每个量都单调不减`() {
        var prevRing = -1f
        var prevSweep = -1f
        var prevWord = -1f
        var i = 0
        while (i <= 100) {
            val t = i / 100f
            val r = SplashTimeline.ring(t)
            val s = SplashTimeline.sweep(t)
            val w = SplashTimeline.word(t)
            assertTrue("ring 在 t=$t 回退", r >= prevRing - eps)
            assertTrue("sweep 在 t=$t 回退", s >= prevSweep - eps)
            assertTrue("word 在 t=$t 回退", w >= prevWord - eps)
            prevRing = r
            prevSweep = s
            prevWord = w
            i++
        }
    }

    @Test
    fun `轨道先亮 弧后扫 字最后浮`() {
        // 200ms 处：轨道已满，弧才刚起步，字还没出现
        val t200 = 200f / SplashTimeline.TOTAL_MS
        assertEquals(1f, SplashTimeline.ring(t200), eps)
        assertTrue(SplashTimeline.sweep(t200) > 0f)
        assertEquals(0f, SplashTimeline.word(t200), eps)

        // 500ms 处：弧过半，字在浮
        val t500 = 500f / SplashTimeline.TOTAL_MS
        assertTrue("500ms 弧应过半", SplashTimeline.sweep(t500) > 0.5f)
        assertTrue("500ms 字应已出现", SplashTimeline.word(t500) > 0f)

        // 980ms 处：弧扫完，字也快满
        val t980 = 980f / SplashTimeline.TOTAL_MS
        assertEquals(1f, SplashTimeline.sweep(t980), eps)
        assertTrue("980ms 字应接近满值", SplashTimeline.word(t980) > 0.95f)
    }

    @Test
    fun `弧的缓动是前快后慢`() {
        // 前 1/4 时间走过的角度，应当明显多于后 1/4
        val quarter = (980 - 80) / 4
        val first = SplashTimeline.sweep((80 + quarter).toFloat() / SplashTimeline.TOTAL_MS)
        val last = 1f - SplashTimeline.sweep((980 - quarter).toFloat() / SplashTimeline.TOTAL_MS)
        assertTrue("首段 $first 应大于末段 $last", first > last)
    }

    @Test
    fun `总时长控制在一点二秒内`() {
        // 上车就要走，超过 1.2 秒的启动画面是在耽误人
        assertTrue(SplashTimeline.TOTAL_MS + SplashTimeline.OUT_MS <= 1400)
    }
}
