package com.caros.headunit.data.rides

import kotlin.math.abs
import kotlin.math.max

/**
 * 行程记录器：把每秒几次的遥测采样，攒成一条 [RideRecord]。
 *
 * 三个判定阈值都是刻意选的保守值：
 * - **开始**：速度 ≥2km/h 或功率 ≥80W。低于这个量级只是蓝牙噪声。
 * - **结束**：速度 <1km/h 且功率 <30W 连续 [IDLE_END_MS]。等红灯 2 分钟不算结束。
 * - **落库**：时长 ≥60s 且里程 ≥0.2km。推车出库、挪个位置不记账。
 *
 * 不落库的那些片段也不会显示成"行程"，避免日志里全是 3 秒的垃圾记录。
 */
class RideRecorder(private val onFinish: (RideRecord) -> Unit) {

    data class Sample(
        val speedKmh: Double,
        val powerW: Double?,
        val socPercent: Int? = null,
        /** 车端累计里程（若有）。用它做增量比纯速度积分准，尤其起步打滑时。 */
        val vehicleTripKm: Double? = null,
    )

    data class Live(
        val recording: Boolean = false,
        val startMs: Long = 0L,
        val durationSec: Int = 0,
        val distanceKm: Double = 0.0,
        val avgSpeedKmh: Double = 0.0,
        val peakPowerW: Int = 0,
        val energyWh: Double = 0.0,
        val socStart: Int? = null,
    )

    private var recording = false
    private var startMs = 0L
    private var lastMs = 0L
    private var idleSince = 0L

    private var distanceBySpeed = 0.0
    private var movingMs = 0L
    private var tripBaseline: Double? = null
    private var lastTripKm: Double? = null
    private var maxSpeed = 0.0
    private var peakPower = 0
    private var peakRegen = 0
    private var energyWh = 0.0
    private var regenWh = 0.0
    private var socStart: Int? = null
    private var socEnd: Int? = null

    private var curve = ArrayList<Float>(256)
    private var curveEveryMs = CURVE_STEP_MS
    private var nextCurveAt = 0L

    val isRecording: Boolean get() = recording

    /** 手动收尾（断连、切走应用）。不够格的片段照旧丢弃。 */
    fun finishNow(nowMs: Long) {
        if (recording) finish(nowMs)
    }

    /**
     * 喂一次采样。返回当前实时状态（供首页「本次骑行」卡片）。
     *
     * [nowMs] 必须是单调的时间源（`SystemClock.uptimeMillis()`）；传 `System.currentTimeMillis()`
     * 会在系统对时时跳变，把 dt 算成负数。
     */
    fun tick(nowMs: Long, s: Sample): Live {
        if (!recording) {
            if (!shouldStart(s)) return Live()
            begin(nowMs, s)
            return live(nowMs)
        }

        // 时间回退（换时间源、或系统重启后 uptime 重置）：直接重开，不硬算负 dt
        if (nowMs < lastMs) {
            begin(nowMs, s)
            return live(nowMs)
        }

        val dtMs = (nowMs - lastMs).coerceAtMost(MAX_STEP_MS)
        lastMs = nowMs
        if (dtMs <= 0) return live(nowMs)

        val speed = s.speedKmh.coerceAtLeast(0.0)
        val power = s.powerW ?: 0.0
        s.vehicleTripKm?.let { lastTripKm = it }

        distanceBySpeed += speed * dtMs / 3_600_000.0
        if (speed >= 1.0) movingMs += dtMs
        maxSpeed = max(maxSpeed, speed)
        if (power > 0) {
            energyWh += power * dtMs / 3_600_000.0
            peakPower = max(peakPower, power.toInt())
        } else if (power < 0) {
            regenWh += -power * dtMs / 3_600_000.0
            peakRegen = max(peakRegen, (-power).toInt())
        }

        s.socPercent?.takeIf { it in 0..100 }?.let {
            if (socStart == null) socStart = it
            socEnd = it
        }

        if (nowMs >= nextCurveAt) {
            pushCurve(power.toFloat(), speed.toFloat())
            nextCurveAt = nowMs + curveEveryMs
        }

        // 静止判定
        if (speed < 1.0 && abs(power) < 30.0) {
            if (nowMs - idleSince >= IDLE_END_MS) finish(nowMs)
        } else {
            idleSince = nowMs
        }

        return live(nowMs)
    }

    private fun shouldStart(s: Sample): Boolean =
        s.speedKmh >= START_SPEED_KMH || abs(s.powerW ?: 0.0) >= START_POWER_W

    private fun begin(nowMs: Long, s: Sample) {
        recording = true
        startMs = nowMs
        lastMs = nowMs
        idleSince = nowMs
        nextCurveAt = nowMs
        distanceBySpeed = 0.0
        movingMs = 0L
        tripBaseline = s.vehicleTripKm
        lastTripKm = s.vehicleTripKm
        maxSpeed = 0.0
        peakPower = 0
        peakRegen = 0
        energyWh = 0.0
        regenWh = 0.0
        socStart = s.socPercent?.takeIf { it in 0..100 }
        socEnd = socStart
        curve = ArrayList(256)
        curveEveryMs = CURVE_STEP_MS
        pushCurve((s.powerW ?: 0.0).toFloat(), s.speedKmh.toFloat())
        nextCurveAt = nowMs + curveEveryMs
    }

    private fun finish(nowMs: Long) {
        val durationSec = ((nowMs - startMs) / 1000).toInt()
        val distance = distanceKm()
        recording = false
        if (durationSec < MIN_DURATION_SEC || distance < MIN_DISTANCE_KM) {
            // 不够格：直接丢弃，不写日志也不触发徽章
            curve = ArrayList(0)
            return
        }
        val movingSec = (movingMs / 1000).toInt().coerceIn(0, durationSec)
        val record = RideRecord(
            startMs = startMs,
            endMs = nowMs,
            durationSec = durationSec,
            movingSec = movingSec,
            distanceKm = distance,
            avgSpeedKmh = if (movingSec > 0) distance / (movingSec / 3600.0) else 0.0,
            maxSpeedKmh = maxSpeed,
            peakPowerW = peakPower,
            peakRegenW = peakRegen,
            energyWh = energyWh,
            regenWh = regenWh,
            socStart = socStart,
            socEnd = socEnd,
            curve = curve,
        )
        curve = ArrayList(0)
        onFinish(record)
    }

    private fun distanceKm(): Double {
        val byTrip = tripBaseline?.let { base ->
            lastTripKm?.let { (it - base).coerceAtLeast(0.0) }
        }
        return max(distanceBySpeed, byTrip ?: 0.0)
    }

    private fun pushCurve(power: Float, speed: Float) {
        if (curve.size / 2 >= RideRecord.MAX_CURVE_POINTS) {
            // 抽稀：成对保留，步长翻倍，点数减半——曲线形状不变，只是分辨率降一档
            val kept = ArrayList<Float>(curve.size / 2 + 2)
            var i = 0
            while (i + 1 < curve.size) {
                kept.add(curve[i])
                kept.add(curve[i + 1])
                i += 4
            }
            curve = kept
            curveEveryMs *= 2
        }
        curve.add(power)
        curve.add(speed)
    }

    private fun live(nowMs: Long): Live {
        if (!recording) return Live()
        val durMs = (nowMs - startMs).coerceAtLeast(0)
        val dist = distanceKm()
        return Live(
            recording = true,
            startMs = startMs,
            durationSec = (durMs / 1000).toInt(),
            distanceKm = dist,
            avgSpeedKmh = if (durMs > 0) dist / (durMs / 3_600_000.0) else 0.0,
            peakPowerW = peakPower,
            energyWh = energyWh,
            socStart = socStart,
        )
    }

    companion object {
        const val START_SPEED_KMH = 2.0
        const val START_POWER_W = 80.0
        const val IDLE_END_MS = 120_000L
        const val MIN_DURATION_SEC = 60
        const val MIN_DISTANCE_KM = 0.2
        const val CURVE_STEP_MS = 4_000L
        private const val MAX_STEP_MS = 5_000L
    }
}
