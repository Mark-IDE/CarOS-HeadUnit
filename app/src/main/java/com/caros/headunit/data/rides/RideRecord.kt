package com.caros.headunit.data.rides

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * 一次完整行程的记录。
 *
 * 只在「真的骑了一段」之后才落库（见 [RideRecorder]）：时长 ≥60s 且里程 ≥0.2km。
 * 挪车、推车、连上蓝牙在车库里坐着，都不会产生记录。
 *
 * [curve] 是功率 / 速度的降采样曲线，扁平存放：[power0, speed0, power1, speed1, ...]，
 * 每个点间隔约 4 秒，最多 [MAX_CURVE_POINTS] 个点（更长的行程按步长抽稀）。
 *
 * 这里**没有**倾角、海拔、GPS 轨迹——九号的 BLE 遥测只给速度/功率/电量/里程/电压，
 * 不提供 IMU 与定位。与其存一堆 0 假装有，不如只记录真实拿得到的东西。
 */
data class RideRecord(
    val startMs: Long,
    val endMs: Long,
    val durationSec: Int,
    /** 运动时长：只累计速度 ≥1km/h 的时间。平均速度用它算，否则等红灯会把均速拉到很低。 */
    val movingSec: Int = durationSec,
    val distanceKm: Double,
    val avgSpeedKmh: Double,
    val maxSpeedKmh: Double,
    val peakPowerW: Int,
    val peakRegenW: Int,
    val energyWh: Double,
    val regenWh: Double,
    val socStart: Int?,
    val socEnd: Int?,
    val curve: List<Float> = emptyList(),
) {
    val whPerKm: Double
        get() = if (distanceKm > 0.05) energyWh / distanceKm else 0.0

    /** 曲线点数（曲线里存的是两两成对的数值）。 */
    val curveSize: Int
        get() = curve.size / 2

    /** 平均消耗功率：总电耗 ÷ 总时长（含滑行，所以低于峰值很多，这才是真实骑行）。 */
    val avgPowerW: Int
        get() = if (durationSec > 0) (energyWh / (durationSec / 3600.0)).toInt() else 0

    /**
     * 功率四档的时长占比，顺序：滑行 / 巡航 / 加速 / 爆发。
     *
     * 用曲线采样估算（每点约 4 秒），不是逐毫秒积分——所以只用作"画像"，
     * 不参与计费。没有曲线数据时返回 null，UI 显示"数据不足"。
     */
    fun powerBands(): FloatArray? {
        if (curveSize < 3) return null
        val counts = IntArray(4)
        var total = 0
        for (i in 0 until curveSize) {
            val p = curve[i * 2]
            val band = when {
                p < 50f -> 0
                p < 800f -> 1
                p < 2000f -> 2
                else -> 3
            }
            counts[band]++
            total++
        }
        if (total == 0) return null
        return FloatArray(4) { counts[it] / total.toFloat() }
    }

    /** 爆发档（>2000W）占比，徽章判定用。 */
    val burstShare: Float
        get() = powerBands()?.get(3) ?: 0f

    /** 本次电费（元）。家充按 0.55 元/kWh，换电通常含在套餐里，这里只做参考。 */
    fun costYuan(pricePerKwh: Double = DEFAULT_PRICE): Double = energyWh / 1000.0 * pricePerKwh

    /** 同样路程开一辆 7L/100km 的油车要多少钱（8.0 元/L）。 */
    fun fuelCostYuan(): Double = distanceKm / 100.0 * 7.0 * 8.0

    fun dateLabel(): String = DAY_FMT.format(Date(startMs))

    fun timeLabel(): String = TIME_FMT.format(Date(startMs))

    /** 用于「连续骑行天数」的日键，本地时区。 */
    fun dayKey(): Int = dayKeyOf(startMs)

    companion object {
        const val MAX_CURVE_POINTS = 240
        const val DEFAULT_PRICE = 0.55

        /** 记录上限：再多也不会把车机存储撑爆，超出的按时间淘汰最旧的。 */
        const val MAX_RECORDS = 200

        /** 功率分档阈值（瓦）：滑行 / 巡航 / 加速 / 爆发。 */
        const val BAND_GLIDE_W = 50f
        const val BAND_CRUISE_W = 800f
        const val BAND_BOOST_W = 2000f

        val BAND_LABELS = arrayOf("滑行", "巡航", "加速", "爆发")

        private val DAY_FMT = SimpleDateFormat("M月d日", Locale.CHINA)
        private val TIME_FMT = SimpleDateFormat("HH:mm", Locale.CHINA)

        fun dayKeyOf(ms: Long): Int {
            val c = Calendar.getInstance()
            c.timeInMillis = ms
            return c.get(Calendar.YEAR) * 10_000 +
                (c.get(Calendar.MONTH) + 1) * 100 +
                c.get(Calendar.DAY_OF_MONTH)
        }

        fun hourOf(ms: Long): Int = Calendar.getInstance().apply { timeInMillis = ms }.get(Calendar.HOUR_OF_DAY)

        /** 数据版本，将来字段变化时用来丢弃旧格式而不是崩在解析上。 */
        const val SCHEMA = 2
    }
}

/**
 * 把一堆行程压成徽章判定要看的几个极值。
 *
 * 单独抽出来是为了让 [Badge.progress] 是纯函数：给同样的记录，永远算出同样的进度。
 */
data class RideSummary(
    val count: Int = 0,
    val totalKm: Double = 0.0,
    val totalSec: Long = 0,
    val totalEnergyWh: Double = 0.0,
    val totalRegenWh: Double = 0.0,
    val bestPeakW: Int = 0,
    val bestSpeedKmh: Double = 0.0,
    val longestKm: Double = 0.0,
    val bestRegenWh: Double = 0.0,
    val streakDays: Int = 0,
    val bestLaunchSec: Double = 0.0,
    val nightRides: Int = 0,
    val earlyRides: Int = 0,
    val burstRides: Int = 0,
    val ecoRides: Int = 0,
    val cruiseRides: Int = 0,
    val bestWhPerKm: Double = 0.0,
) {
    val avgWhPerKm: Double
        get() = if (totalKm > 0.1) totalEnergyWh / totalKm else 0.0

    companion object {
        fun of(rides: List<RideRecord>, nowMs: Long = System.currentTimeMillis(), bestLaunchSec: Double = 0.0): RideSummary {
            if (rides.isEmpty()) {
                return RideSummary(streakDays = 0, bestLaunchSec = bestLaunchSec)
            }
            var totalKm = 0.0
            var totalSec = 0L
            var energy = 0.0
            var regen = 0.0
            var peak = 0
            var speed = 0.0
            var longest = 0.0
            var bestRegen = 0.0
            var night = 0
            var early = 0
            var burst = 0
            var eco = 0
            var cruise = 0
            var bestWh = Double.MAX_VALUE

            for (r in rides) {
                totalKm += r.distanceKm
                totalSec += r.durationSec
                energy += r.energyWh
                regen += r.regenWh
                peak = max(peak, r.peakPowerW)
                speed = max(speed, r.maxSpeedKmh)
                longest = max(longest, r.distanceKm)
                bestRegen = max(bestRegen, r.regenWh)

                val h = RideRecord.hourOf(r.startMs)
                if (h >= 22 || h < 4) night++
                if (h in 4..6) early++

                // 爆发派：这次骑行里超过 2000W 的时间占到 10%
                if (r.curveSize >= 3 && r.burstShare >= 0.10f) burst++
                // 巡航大师：骑够 10km，平均消耗功率不到 200W（含滑行，所以这算很省）
                if (r.distanceKm >= 10.0 && r.avgPowerW in 1..200) cruise++
                // 省电达人：一次 ≥5km 且 Wh/km ≤15
                if (r.distanceKm >= 5.0 && r.whPerKm > 0 && r.whPerKm <= 15.0) eco++

                if (r.distanceKm >= 5.0 && r.whPerKm > 0) bestWh = min(bestWh, r.whPerKm)
            }

            return RideSummary(
                count = rides.size,
                totalKm = totalKm,
                totalSec = totalSec,
                totalEnergyWh = energy,
                totalRegenWh = regen,
                bestPeakW = peak,
                bestSpeedKmh = speed,
                longestKm = longest,
                bestRegenWh = bestRegen,
                streakDays = streakDays(rides, nowMs),
                bestLaunchSec = bestLaunchSec,
                nightRides = night,
                earlyRides = early,
                burstRides = burst,
                ecoRides = eco,
                cruiseRides = cruise,
                bestWhPerKm = if (bestWh == Double.MAX_VALUE) 0.0 else bestWh,
            )
        }

        /**
         * 连续骑行天数。
         *
         * 今天还没骑不算断签——否则每天早上打开车机，昨天的三连骑就变成 0 了。
         * 所以从今天往回找：今天有就从今天数，没有就从昨天开始数。
         */
        fun streakDays(rides: List<RideRecord>, nowMs: Long): Int {
            if (rides.isEmpty()) return 0
            val days = HashSet<Int>(rides.size)
            for (r in rides) days.add(r.dayKey())

            val cal = Calendar.getInstance()
            cal.timeInMillis = nowMs
            var cursor = RideRecord.dayKeyOf(nowMs)
            if (cursor !in days) {
                cal.add(Calendar.DAY_OF_MONTH, -1)
                cursor = RideRecord.dayKeyOf(cal.timeInMillis)
                if (cursor !in days) return 0
            }
            var streak = 0
            while (cursor in days) {
                streak++
                cal.add(Calendar.DAY_OF_MONTH, -1)
                cursor = RideRecord.dayKeyOf(cal.timeInMillis)
                if (streak > 3650) break
            }
            return streak
        }
    }
}
