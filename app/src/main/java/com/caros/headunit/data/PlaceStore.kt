package com.caros.headunit.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 天气地点。 */
data class Place(
    val name: String,
    val lat: Double,
    val lon: Double,
    val region: String = "",
) {
    /** 用于比较是否同一地点（避免重复添加）。 */
    fun sameAs(other: Place): Boolean =
        name == other.name && kotlin.math.abs(lat - other.lat) < 0.01 && kotlin.math.abs(lon - other.lon) < 0.01
}

/**
 * 天气地点的本地持久化。
 *
 * 车机没有账号体系，地点列表直接存在本机 SharedPreferences，重启后仍在。
 */
object PlaceStore {

    private const val PREF = "caros_weather"
    private const val KEY_PLACES = "places"
    private const val KEY_SELECTED = "selected"

    /** 首次启动的默认地点。 */
    val DEFAULTS = listOf(
        Place("北京", 39.9042, 116.4074, "北京市"),
        Place("上海", 31.2304, 121.4737, "上海市"),
        Place("广州", 23.1291, 113.2644, "广东省"),
        Place("深圳", 22.5431, 114.0579, "广东省"),
        Place("杭州", 30.2741, 120.1551, "浙江省"),
    )

    fun load(ctx: Context): List<Place> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_PLACES, null)
            ?: return DEFAULTS
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<Place>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    Place(
                        name = o.optString("name"),
                        lat = o.optDouble("lat"),
                        lon = o.optDouble("lon"),
                        region = o.optString("region"),
                    )
                )
            }
            out.ifEmpty { DEFAULTS }
        }.getOrDefault(DEFAULTS)
    }

    fun save(ctx: Context, places: List<Place>) {
        val arr = JSONArray()
        places.forEach { p ->
            arr.put(
                JSONObject().apply {
                    put("name", p.name)
                    put("lat", p.lat)
                    put("lon", p.lon)
                    put("region", p.region)
                }
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PLACES, arr.toString())
            .apply()
    }

    fun loadSelected(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_SELECTED, "") ?: ""

    fun saveSelected(ctx: Context, name: String) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SELECTED, name)
            .apply()
    }
}
