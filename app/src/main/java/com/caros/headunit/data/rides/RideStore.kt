package com.caros.headunit.data.rides

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 行程记录的本地存储。
 *
 * 车机没有账号体系，也不该为了几张表引入 Room（annotation processor 会让
 * 构建变慢、还得配 ksp）。记录量级是「一天几条、一年几百条」，
 * 用 SharedPreferences 存一段 JSON 完全够，读写都在毫秒级。
 *
 * 容量上限 [RideRecord.MAX_RECORDS]：满了就丢最旧的一条。
 */
object RideStore {

    private const val PREF = "caros_rides"
    private const val KEY_RIDES = "rides"
    private const val KEY_BEST_LAUNCH = "best_launch_sec"
    private const val KEY_LAUNCH_HISTORY = "launch_history"

    fun load(ctx: Context): List<RideRecord> {
        val raw = prefs(ctx).getString(KEY_RIDES, null) ?: return emptyList()
        return runCatching {
            val root = JSONObject(raw)
            if (root.optInt("schema", 0) != RideRecord.SCHEMA) return emptyList()
            val arr = root.optJSONArray("items") ?: JSONArray()
            val out = ArrayList<RideRecord>(arr.length())
            for (i in 0 until arr.length()) {
                parse(arr.optJSONObject(i) ?: continue)?.let { out.add(it) }
            }
            out.sortedByDescending { it.startMs }
        }.getOrDefault(emptyList())
    }

    fun save(ctx: Context, rides: List<RideRecord>) {
        val trimmed = rides.sortedByDescending { it.startMs }.take(RideRecord.MAX_RECORDS)
        val arr = JSONArray()
        for (r in trimmed) arr.put(write(r))
        val root = JSONObject()
            .put("schema", RideRecord.SCHEMA)
            .put("items", arr)
        runCatching { prefs(ctx).edit().putString(KEY_RIDES, root.toString()).apply() }
    }

    fun append(ctx: Context, record: RideRecord): List<RideRecord> {
        val next = (load(ctx) + record).sortedByDescending { it.startMs }.take(RideRecord.MAX_RECORDS)
        save(ctx, next)
        return next
    }

    fun delete(ctx: Context, startMs: Long): List<RideRecord> {
        val next = load(ctx).filterNot { it.startMs == startMs }
        save(ctx, next)
        return next
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY_RIDES).apply()
    }

    // ---------------- 0-50 加速成绩 ----------------

    fun bestLaunchSec(ctx: Context): Double =
        prefs(ctx).getFloat(KEY_BEST_LAUNCH, 0f).toDouble()

    /** 保存一次成绩，返回（最佳成绩, 是否刷新纪录）。 */
    fun recordLaunch(ctx: Context, sec: Double): Pair<Double, Boolean> {
        if (sec <= 0.0 || sec > 30.0) return bestLaunchSec(ctx) to false
        val best = bestLaunchSec(ctx)
        val isNewBest = best <= 0.0 || sec < best
        val history = launchHistory(ctx).toMutableList()
        history.add(sec)
        val trimmed = history.sorted().take(10)
        prefs(ctx).edit()
            .putFloat(KEY_BEST_LAUNCH, (if (isNewBest) sec else best).toFloat())
            .putString(KEY_LAUNCH_HISTORY, JSONArray(trimmed).toString())
            .apply()
        return (if (isNewBest) sec else best) to isNewBest
    }

    fun launchHistory(ctx: Context): List<Double> {
        val raw = prefs(ctx).getString(KEY_LAUNCH_HISTORY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.optDouble(it) }.filter { it > 0.0 }
        }.getOrDefault(emptyList())
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun write(r: RideRecord): JSONObject {
        val curve = JSONArray()
        for (i in 0 until r.curveSize) {
            curve.put(JSONArray().put(r.curve[i * 2].toDouble()).put(r.curve[i * 2 + 1].toDouble()))
        }
        return JSONObject()
            .put("start", r.startMs)
            .put("end", r.endMs)
            .put("dur", r.durationSec)
            .put("moving", r.movingSec)
            .put("dist", r.distanceKm)
            .put("avg", r.avgSpeedKmh)
            .put("max", r.maxSpeedKmh)
            .put("peak", r.peakPowerW)
            .put("regen", r.peakRegenW)
            .put("wh", r.energyWh)
            .put("whRegen", r.regenWh)
            .put("soc0", r.socStart ?: -1)
            .put("soc1", r.socEnd ?: -1)
            .put("curve", curve)
    }

    private fun parse(o: JSONObject): RideRecord? {
        val start = o.optLong("start", 0L)
        if (start <= 0L) return null
        val curve = ArrayList<Float>()
        val arr = o.optJSONArray("curve")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val p = arr.optJSONArray(i) ?: continue
                curve.add(p.optDouble(0).toFloat())
                curve.add(p.optDouble(1).toFloat())
            }
        }
        val soc0 = o.optInt("soc0", -1).takeIf { it in 0..100 }
        val soc1 = o.optInt("soc1", -1).takeIf { it in 0..100 }
        return RideRecord(
            startMs = start,
            endMs = o.optLong("end", start),
            durationSec = o.optInt("dur"),
            movingSec = o.optInt("moving", o.optInt("dur")),
            distanceKm = o.optDouble("dist"),
            avgSpeedKmh = o.optDouble("avg"),
            maxSpeedKmh = o.optDouble("max"),
            peakPowerW = o.optInt("peak"),
            peakRegenW = o.optInt("regen"),
            energyWh = o.optDouble("wh"),
            regenWh = o.optDouble("whRegen"),
            socStart = soc0,
            socEnd = soc1,
            curve = curve,
        )
    }
}
