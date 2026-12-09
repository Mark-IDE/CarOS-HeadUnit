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
        fun at(ms: Int) = ms / SplashTimeline.ANIM_MS.toFloat()

        // 127ms（15%）：轨道已经亮了大半，字还没出现，弧刚起步
        assertTrue("15% 处轨道应已过半", SplashTimeline.ring(at(127)) > 0.4f)
        assertEquals(0f, SplashTimeline.word(at(127)), eps)
        assertTrue("15% 处弧还没跑起来", SplashTimeline.sweep(at(127)) < 0.15f)

        // 455ms：弧正好走到区间中点，字已开始浮
        assertTrue("弧中点应恰在半程", SplashTimeline.sweep(at(455)) in 0.45f..0.55f)
        assertTrue("455ms 处字应已浮现", SplashTimeline.word(at(455)) > 0.2f)

        // 轨道只负责淡入，一定最早结束
        assertTrue(
            "轨道应最先结束",
            firstFull(SplashTimeline::ring) < firstFull(SplashTimeline::word),
        )
        assertTrue(
            "字标应在动画结束前浮完",
            firstFull(SplashTimeline::word) < 1f,
        )
    }

    @Test
    fun `弧的缓动是先加速后减速`() {
        // S 形缓动：起步段走得最少，中段最快，末段再收住。
        // 这是 850ms 下不显拖的前提——纯 easeOut 会把九成角度堆在前 1/4，
        // 剩下的时间看着像停住了。
        fun s(ms: Float) = SplashTimeline.sweep(ms / SplashTimeline.ANIM_MS)
        val from = SplashTimeline.SWEEP_FROM_MS.toFloat()
        val to = SplashTimeline.SWEEP_TO_MS.toFloat()
        val q = (to - from) / 4f

        val d1 = s(from + q) - s(from)
        val d2 = s(from + q * 2) - s(from + q)
        val d3 = s(to) - s(from + q * 3)

        assertTrue("起步段 $d1 应慢于中段 $d2", d1 < d2)
        assertTrue("收尾段 $d3 应慢于中段 $d2", d3 < d2 + eps)
        assertTrue("中段应占全程四成以上，否则没有「一次扫过去」的力度", d2 > 0.4f)
    }

    @Test
    fun `动画必须在主界面挂载之前结束`() {
        // 真正的约束不是「动画短」，而是「挂载晚于动画结束」。
        // MainActivity 只认 MOUNT_DELAY_MS，所以这条断言守的是常量本身别写错。
        assertTrue(
            "挂载 ${SplashTimeline.MOUNT_DELAY_MS}ms 早于动画 ${SplashTimeline.ANIM_MS}ms，圆环会被钉住",
            SplashTimeline.MOUNT_DELAY_MS > SplashTimeline.ANIM_MS,
        )
        // 1.21.2 之前是 300ms，因为当时动画跑不完就被组合打断；修好之后没必要那么急。
        // 但也不能拖成 2s，启动页超过 1.2s 就开始显得「应用没反应」。
        assertTrue(
            "动画 ${SplashTimeline.ANIM_MS}ms 超出可接受区间 500..1200",
            SplashTimeline.ANIM_MS in 500..1_200,
        )
        assertTrue("淡出 ${SplashTimeline.OUT_MS}ms 太长", SplashTimeline.OUT_MS <= 400)
    }

    @Test
    fun `有等待上限 不会对着 logo 干等`() {
        assertTrue(SplashTimeline.MAX_WAIT_MS in 1_000..4_000)
    }

    @Test
    fun `自检行依次点亮并在动画内完成`() {
        assertEquals("动画一开始不该有行亮着", 0f, SplashTimeline.row(0f, 0), eps)
        assertEquals(1f, SplashTimeline.row(1f, 3), eps)

        // 逐行错开：第 0 行一定比第 3 行先亮满
        assertTrue(
            "第 0 行应早于第 3 行亮完",
            firstFull { SplashTimeline.row(it, 0) } < firstFull { SplashTimeline.row(it, 3) },
        )

        // 每行都单调
        for (i in 0..3) {
            var prev = -1f
            var k = 0
            while (k <= 100) {
                val v = SplashTimeline.row(k / 100f, i)
                assertTrue("第 $i 行在 t=${k / 100f} 回退", v >= prev - eps)
                prev = v
                k++
            }
        }

        // 最后一行必须在动画结束前亮完，否则自检会拖到主界面挂载之后
        assertTrue(
            "第 3 行没在动画内亮完",
            firstFull { SplashTimeline.row(it, 3) } < 1f,
        )
    }
}
