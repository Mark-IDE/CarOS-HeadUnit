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
 *
 * 另外钉两件「不能被改回去」的事：动画必须短于主界面组合耗时，
 * 否则圆环又会被钉在半路。
 */
class SplashTimelineTest {

    private val eps = 0.001f

    private fun firstFull(f: (Float) -> Float): Float {
        var i = 0
        while (i <= 1000) {
            val t = i / 1000f
            if (f(t) >= 0.999f) return t
            i++
        }
        return 1f
    }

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
    fun `轨道先亮 弧先动 字最后浮`() {
        // 100ms：轨道已经亮了大半，字还没出现
        val t100 = 100f / SplashTimeline.ANIM_MS
        assertTrue(SplashTimeline.ring(t100) > 0.5f)
        assertEquals(0f, SplashTimeline.word(t100), eps)

        // 180ms：字开始浮，弧已经走过大半
        val t180 = 180f / SplashTimeline.ANIM_MS
        assertTrue("180ms 字应已开始浮现", SplashTimeline.word(t180) > 0f)
        assertTrue("180ms 弧应已过大半", SplashTimeline.sweep(t180) > 0.6f)

        // 轨道只负责淡入，一定最早结束
        assertTrue(
            "轨道应最先结束",
            firstFull(SplashTimeline::ring) < firstFull(SplashTimeline::word),
        )
    }

    @Test
    fun `弧的缓动是前快后慢`() {
        // 前 1/4 时间走过的角度，应当明显多于后 1/4
        val from = 40f
        val to = 300f
        val quarter = (to - from) / 4f
        val first = SplashTimeline.sweep((from + quarter) / SplashTimeline.ANIM_MS)
        val last = 1f - SplashTimeline.sweep((to - quarter) / SplashTimeline.ANIM_MS)
        assertTrue("首段 $first 应大于末段 $last", first > last)
    }

    @Test
    fun `动画必须短到组合开始前结束`() {
        // 300ms 这个上限来自真机现象：主界面首次组合要几百毫秒，
        // 动画一旦盖住这段时间，圆环就会被钉在半路。改长之前先想清楚这一点。
        assertTrue(
            "动画 ${SplashTimeline.ANIM_MS}ms 太长，会与主界面组合重叠",
            SplashTimeline.ANIM_MS <= 320,
        )
        assertTrue("淡出 ${SplashTimeline.OUT_MS}ms 太长", SplashTimeline.OUT_MS <= 260)
    }

    @Test
    fun `有等待上限 不会对着 logo 干等`() {
        assertTrue(SplashTimeline.MAX_WAIT_MS in 1_000..4_000)
    }
}
