package com.caros.headunit

import com.caros.headunit.data.rides.Badge
import com.caros.headunit.data.rides.BadgeEngine
import com.caros.headunit.data.rides.LaunchTimer
import com.caros.headunit.data.rides.RideRecord
import com.caros.headunit.data.rides.RideRecorder
import com.caros.headunit.data.rides.RideSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/**
 * 行程记录 / 徽章 / 加速计时的纯逻辑测试。
 *
 * 这些算法错了不会崩，只会安静地写进垃圾数据——所以边界值都要钉住。
 */
class RideCoreTest {

    // ---------------- 记录器 ----------------

    private fun recorder(bag: MutableList<RideRecord>) = RideRecorder { bag.add(it) }

    private fun sample(speed: Double, power: Double?, trip: Double? = null) =
        RideRecorder.Sample(speed, power, socPercent = 80, vehicleTripKm = trip)

    @Test
    fun `短片段不落库`() {
        val bag = ArrayList<RideRecord>()
        val r = recorder(bag)
        var t = 0L
        repeat(30) {
            r.tick(t, sample(20.0, 400.0))
            t += 1000
        }
        // 只骑了 30 秒，不够 60 秒门槛
        assertEquals(0, bag.size)
    }

    @Test
    fun `正常骑行落库并算对里程与电耗`() {
        val bag = ArrayList<RideRecord>()
        val r = recorder(bag)
        var t = 0L
        // 120 秒、20km/h、500W
        repeat(120) {
            r.tick(t, sample(20.0, 500.0))
            t += 1000
        }
        // 停下来触发收尾
        repeat(121) {
            r.tick(t, sample(0.0, 0.0))
            t += 1000
        }
        assertEquals(1, bag.size)
        val rec = bag[0]
        // 总时长含收尾前那段静止（满 120s 才结束），运动时长只有真正在跑的约 120 秒。
        // 静止计时从「最后一帧运动」起算，所以总时长会差 1 秒，属正常。
        assertTrue("总时长 ${rec.durationSec}s 应接近 240s", rec.durationSec in 238..242)
        assertEquals(120.0, rec.movingSec.toDouble(), 2.0)
        assertEquals(0.667, rec.distanceKm, 0.02)
        assertEquals("均速按运动时长算，不该被收尾的静止拖低", 20.0, rec.avgSpeedKmh, 0.6)
        // 500W × 120s = 16.67Wh
        assertEquals(16.67, rec.energyWh, 0.3)
        assertEquals(16.67 / 0.667, rec.whPerKm, 5.0)
        assertEquals(500, rec.peakPowerW)
    }

    @Test
    fun `等红灯两分钟不会把一次骑行切成两段`() {
        val bag = ArrayList<RideRecord>()
        val r = recorder(bag)
        var t = 0L
        fun ride(speed: Double, seconds: Int) {
            repeat(seconds) {
                r.tick(t, sample(speed, if (speed > 0) 400.0 else 0.0))
                t += 1000
            }
        }
        ride(20.0, 60)   // 骑 1 分钟
        ride(0.0, 60)    // 红灯 1 分钟（不足 120s 阈值）
        ride(20.0, 60)   // 再骑 1 分钟
        ride(0.0, 130)   // 停够 120s，收尾
        assertEquals("红灯 1 分钟不该切断行程", 1, bag.size)
        assertTrue("出发到抵达约 5 分钟，实际 ${bag[0].durationSec}s", bag[0].durationSec in 297..301)
        assertEquals("真正在跑的是两个 1 分钟", 120.0, bag[0].movingSec.toDouble(), 3.0)
    }

    @Test
    fun `时间源回退不会算出负时长`() {
        val bag = ArrayList<RideRecord>()
        val r = recorder(bag)
        r.tick(100_000L, sample(20.0, 400.0))
        repeat(70) { i -> r.tick(101_000L + i * 1000L, sample(20.0, 400.0)) }
        // uptime 重置：时间跳回 5000ms
        val live = r.tick(5_000L, sample(20.0, 400.0))
        assertTrue("重开后时长必须从 0 起", live.durationSec == 0)
        assertEquals(0, bag.size)
    }

    @Test
    fun `车端累计里程比速度积分准时用前者`() {
        val bag = ArrayList<RideRecord>()
        val r = recorder(bag)
        var t = 0L
        // 速度积分只有 0.1km（起步打滑），但车端 trip 从 10.0 走到 10.5
        repeat(120) { i ->
            r.tick(t, sample(3.0, 300.0, trip = 10.0 + i * 0.5 / 120))
            t += 1000
        }
        repeat(121) {
            r.tick(t, sample(0.0, 0.0, trip = 10.5))
            t += 1000
        }
        assertEquals(1, bag.size)
        assertEquals(0.5, bag[0].distanceKm, 0.02)
    }

    @Test
    fun `长行程的曲线会被抽稀到上限内`() {
        val bag = ArrayList<RideRecord>()
        val r = recorder(bag)
        var t = 0L
        // 40 分钟，4 秒一点本来是 600 点，必须抽到 240 以内
        repeat(2400) {
            r.tick(t, sample(20.0, 800.0))
            t += 1000
        }
        repeat(121) {
            r.tick(t, sample(0.0, 0.0))
            t += 1000
        }
        assertEquals(1, bag.size)
        val pts = bag[0].curveSize
        assertTrue("曲线点数 $pts 超过上限", pts <= RideRecord.MAX_CURVE_POINTS)
        assertTrue("抽稀后至少要留几个点", pts >= 60)
        assertEquals("曲线必须成对存放", 0, bag[0].curve.size % 2)
    }

    // ---------------- 功率分档 ----------------

    @Test
    fun `功率分档能分出爆发与巡航`() {
        // 全 3kW → 100% 爆发
        val curve = ArrayList<Float>()
        repeat(50) {
            curve.add(3000f)
            curve.add(30f)
        }
        val rec = record(curve = curve, peak = 3000)
        assertEquals(1.0f, rec.burstShare, 0.001f)
        val bands = rec.powerBands()!!
        assertEquals(1.0f, bands[3], 0.001f)
        assertEquals(0f, bands[0], 0.001f)

        // 全 400W → 100% 巡航
        val eco = ArrayList<Float>()
        repeat(50) {
            eco.add(400f)
            eco.add(20f)
        }
        val rec2 = record(curve = eco, peak = 400)
        assertEquals(0f, rec2.burstShare, 0.001f)
        assertEquals(1.0f, rec2.powerBands()!![1], 0.001f)

        // 曲线不足 3 点：不给画像，而不是给一堆 0
        assertNull(record(curve = arrayListOf(500f, 20f)).powerBands())
    }

    // ---------------- 连签 ----------------

    private fun daysAgo(n: Int): Long {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_MONTH, -n)
        // 固定到当天 10:00，避免测试在午夜跨天时抖动
        c.set(Calendar.HOUR_OF_DAY, 10)
        c.set(Calendar.MINUTE, 0)
        return c.timeInMillis
    }

    @Test
    fun `连签从今天往回数`() {
        val rides = listOf(
            record(startMs = daysAgo(0)),
            record(startMs = daysAgo(1)),
            record(startMs = daysAgo(2)),
            record(startMs = daysAgo(5)),
        )
        assertEquals(3, RideSummary.streakDays(rides, System.currentTimeMillis()))
    }

    @Test
    fun `今天还没骑不算断签`() {
        val rides = listOf(record(startMs = daysAgo(1)), record(startMs = daysAgo(2)))
        assertEquals(2, RideSummary.streakDays(rides, System.currentTimeMillis()))
    }

    @Test
    fun `断了一天连签归零`() {
        val rides = listOf(record(startMs = daysAgo(2)), record(startMs = daysAgo(3)))
        assertEquals(0, RideSummary.streakDays(rides, System.currentTimeMillis()))
    }

    @Test
    fun `汇总取各项极值`() {
        val rides = listOf(
            record(startMs = daysAgo(0), dist = 12.0, peak = 2600, maxSpeed = 48.0),
            record(startMs = daysAgo(1), dist = 30.5, peak = 4100, maxSpeed = 55.0),
        )
        val s = RideSummary.of(rides, System.currentTimeMillis())
        assertEquals(2, s.count)
        assertEquals(42.5, s.totalKm, 0.01)
        assertEquals(4100, s.bestPeakW)
        assertEquals(55.0, s.bestSpeedKmh, 0.01)
        assertEquals(30.5, s.longestKm, 0.01)
    }

    // ---------------- 徽章 ----------------

    @Test
    fun `空记录不解锁任何徽章`() {
        val s = RideSummary.of(emptyList(), System.currentTimeMillis())
        assertTrue(BadgeEngine.newlyUnlocked(s, emptySet()).isEmpty())
    }

    @Test
    fun `一次十公里两百五十瓦峰值解锁三枚`() {
        val rides = listOf(record(startMs = daysAgo(0), dist = 12.0, peak = 2600, maxSpeed = 32.0))
        val s = RideSummary.of(rides, System.currentTimeMillis())
        val fresh = BadgeEngine.newlyUnlocked(s, emptySet()).map { it.id }.toSet()
        assertTrue("初次上路", "first_ride" in fresh)
        assertTrue("十公里", "dist_10" in fresh)
        assertTrue("两千瓦", "peak_2k" in fresh)
        assertTrue("不该碰四千瓦", "peak_4k" !in fresh)
        assertTrue("不该碰百公里", "dist_100" !in fresh)
    }

    @Test
    fun `已解锁的不会重复返回`() {
        val rides = listOf(record(startMs = daysAgo(0), dist = 12.0, peak = 2600))
        val s = RideSummary.of(rides, System.currentTimeMillis())
        val again = BadgeEngine.newlyUnlocked(s, setOf("first_ride", "dist_10", "peak_2k"))
        // 这批数据 12km / 120Wh 也会顺带满足「省电达人」，但它不该重复返回已给过的三枚
        assertTrue(again.none { it.id in setOf("first_ride", "dist_10", "peak_2k") })
    }

    @Test
    fun `最近的徽章挑完成度最高的`() {
        // 累计 9.5km：离十公里只差 0.5，应当胜过"两千瓦"
        val rides = listOf(record(startMs = daysAgo(0), dist = 9.5, peak = 300, maxSpeed = 20.0))
        val s = RideSummary.of(rides, System.currentTimeMillis())
        val (badge, remain) = BadgeEngine.nearest(s, setOf("first_ride"))!!
        assertEquals(Badge.DIST_10, badge)
        assertEquals(0.5, remain, 0.01)
    }

    // ---------------- 加速计时 ----------------

    @Test
    fun `零到五十自动起表并停表`() {
        val timer = LaunchTimer()
        var t = 0L
        // 先停 1 秒，进入预位
        repeat(5) { timer.tick(t, 0.0).also { t += 200 } }
        assertEquals(LaunchTimer.Phase.ARMED, timer.state().phase)

        // 起步后 6 秒到 50
        var elapsed = 0L
        while (elapsed < 6000) {
            timer.tick(t, 5.0 + elapsed / 200.0 * 1.5)
            t += 200
            elapsed += 200
        }
        val done = timer.tick(t, 50.0)
        assertEquals(LaunchTimer.Phase.DONE, done.phase)
        assertEquals(6.2, done.resultSec, 0.4)
        // 收表
        timer.reset()
        assertEquals(LaunchTimer.Phase.IDLE, timer.state().phase)
        assertEquals("成绩要留在 lastResultSec", 6.2, timer.state().lastResultSec, 0.4)
    }

    @Test
    fun `三十秒到不了五十就作废`() {
        val timer = LaunchTimer()
        var t = 0L
        timer.tick(t, 0.0)
        t += 200
        timer.tick(t, 2.0) // 起表
        repeat(200) {
            t += 200
            timer.tick(t, 40.0) // 一直 40，到不了 50
        }
        assertTrue("超时应当作废而不是停在 RUNNING", timer.state().phase != LaunchTimer.Phase.RUNNING)
        assertEquals("车还在跑，必须回到 IDLE 等它停下，不能立刻重新起表", LaunchTimer.Phase.IDLE, timer.state().phase)
        assertTrue("要标记作废，UI 才好提示", timer.state().aborted)
        assertEquals(0.0, timer.state().resultSec, 0.001)
    }

    // ---------------- 小工具 ----------------

    private fun record(
        startMs: Long = System.currentTimeMillis(),
        dist: Double = 5.0,
        peak: Int = 1000,
        maxSpeed: Double = 30.0,
        curve: List<Float> = emptyList(),
        energyWh: Double = 120.0,
    ) = RideRecord(
        startMs = startMs,
        endMs = startMs + 600_000,
        durationSec = 600,
        distanceKm = dist,
        avgSpeedKmh = dist / (600 / 3600.0),
        maxSpeedKmh = maxSpeed,
        peakPowerW = peak,
        peakRegenW = 200,
        energyWh = energyWh,
        regenWh = 20.0,
        socStart = 80,
        socEnd = 76,
        curve = curve,
    )
}
