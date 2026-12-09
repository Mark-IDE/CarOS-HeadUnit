package com.caros.headunit.data.rides

enum class BadgeTier { BRONZE, SILVER, GOLD }

/**
 * 徽章。
 *
 * 判定全部基于 [RideSummary]（累计值与单次极值），所以是纯函数：
 * 同样的一批记录，任何设备、任何时间算出来的解锁结果都一样。
 *
 * [target] 既是「解锁线」也是进度条满格值。[progress] 不会超过 target，
 * 所以 UI 直接用 `progress / target` 画进度条。
 */
enum class Badge(
    val id: String,
    /** 徽章名（不能叫 name：会和 Enum.name 撞）。 */
    val title: String,
    val desc: String,
    val tier: BadgeTier,
    val target: Double,
    val unit: String,
) {
    FIRST_RIDE("first_ride", "初次上路", "完成第一次骑行", BadgeTier.BRONZE, 1.0, "次"),
    DIST_10("dist_10", "十公里俱乐部", "累计骑行 10 公里", BadgeTier.BRONZE, 10.0, "km"),
    PEAK_2K("peak_2k", "两千瓦", "单次峰值功率达到 2000W", BadgeTier.BRONZE, 2_000.0, "W"),
    SPEED_40("speed_40", "四十码", "最高时速达到 40km/h", BadgeTier.BRONZE, 40.0, "km/h"),
    BURST("burst", "爆发派", "一次骑行里 2000W 以上占到 10%", BadgeTier.BRONZE, 1.0, "次"),
    NIGHT_OWL("night_owl", "夜行者", "完成 5 次夜间骑行", BadgeTier.BRONZE, 5.0, "次"),
    EARLY_BIRD("early_bird", "早鸟", "完成 5 次清晨骑行", BadgeTier.BRONZE, 5.0, "次"),
    STREAK_3("streak_3", "三连骑", "连续 3 天都有骑行", BadgeTier.BRONZE, 3.0, "天"),
    LAUNCH_50("launch_50", "破五十", "完成一次 0–50km/h 计时", BadgeTier.BRONZE, 1.0, "次"),

    DIST_100("dist_100", "百公里", "累计骑行 100 公里", BadgeTier.SILVER, 100.0, "km"),
    PEAK_4K("peak_4k", "四千瓦", "单次峰值功率达到 4000W", BadgeTier.SILVER, 4_000.0, "W"),
    SPEED_60("speed_60", "六十码", "最高时速达到 60km/h", BadgeTier.SILVER, 60.0, "km/h"),
    REGEN_HUNTER("regen_hunter", "回电猎人", "单次骑行回充 80Wh", BadgeTier.SILVER, 80.0, "Wh"),
    CRUISE_KING("cruise_king", "巡航大师", "单次骑够 10km，平均消耗功率不到 200W", BadgeTier.SILVER, 1.0, "次"),
    LONG_30("long_30", "长途", "单次骑行达到 30 公里", BadgeTier.SILVER, 30.0, "km"),
    STREAK_7("streak_7", "一周不断", "连续 7 天都有骑行", BadgeTier.SILVER, 7.0, "天"),
    ECO_RIDER("eco_rider", "省电达人", "一次 ≥5km 的骑行，能耗低于 15Wh/km", BadgeTier.SILVER, 1.0, "次"),

    DIST_500("dist_500", "五百公里", "累计骑行 500 公里", BadgeTier.GOLD, 500.0, "km"),
    ;

    /** 当前进度，上限为 [target]。 */
    fun progress(s: RideSummary): Double = when (this) {
        FIRST_RIDE -> s.count.toDouble()
        DIST_10, DIST_100, DIST_500 -> s.totalKm
        PEAK_2K, PEAK_4K -> s.bestPeakW.toDouble()
        SPEED_40, SPEED_60 -> s.bestSpeedKmh
        BURST -> s.burstRides.toDouble()
        NIGHT_OWL -> s.nightRides.toDouble()
        EARLY_BIRD -> s.earlyRides.toDouble()
        STREAK_3, STREAK_7 -> s.streakDays.toDouble()
        LAUNCH_50 -> if (s.bestLaunchSec > 0.0) 1.0 else 0.0
        REGEN_HUNTER -> s.bestRegenWh
        CRUISE_KING -> if (s.cruiseRides > 0) 1.0 else 0.0
        LONG_30 -> s.longestKm
        ECO_RIDER -> if (s.bestWhPerKm > 0.0 && s.bestWhPerKm <= ECO_WH_PER_KM) 1.0 else 0.0
    }.coerceIn(0.0, target)

    fun isUnlocked(s: RideSummary): Boolean = progress(s) >= target

    companion object {
        const val ECO_WH_PER_KM = 15.0

        fun byId(id: String): Badge? = entries.firstOrNull { it.id == id }
    }
}

/**
 * 徽章判定。新解锁的那些按 [Badge] 声明顺序返回，UI 按顺序排队弹提示。
 */
object BadgeEngine {

    fun newlyUnlocked(summary: RideSummary, alreadyUnlocked: Set<String>): List<Badge> =
        Badge.entries.filter { it.id !in alreadyUnlocked && it.isUnlocked(summary) }

    /** 总进度：已解锁数 / 总数，用来画成就页顶部那一圈。 */
    fun overall(summary: RideSummary): Pair<Int, Int> =
        Badge.entries.count { it.isUnlocked(summary) } to Badge.entries.size

    /** 下一枚最接近解锁的徽章，给首页做「还差 3.2km」的钩子。 */
    fun nearest(summary: RideSummary, alreadyUnlocked: Set<String>): Pair<Badge, Double>? {
        var best: Badge? = null
        var bestRemain = 0.0
        var bestRatio = Double.MAX_VALUE
        for (b in Badge.entries) {
            if (b.id in alreadyUnlocked) continue
            val remain = b.target - b.progress(summary)
            if (remain <= 0.0) continue
            val ratio = remain / b.target
            if (ratio < bestRatio) {
                best = b
                bestRemain = remain
                bestRatio = ratio
            }
        }
        return best?.let { it to bestRemain }
    }
}
