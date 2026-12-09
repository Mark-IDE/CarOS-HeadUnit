package com.caros.headunit.data.rides

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 已解锁徽章的持久化。只存 id 和抵达时间，名字/描述都从 [Badge] 枚举来。 */
object BadgeStore {

    private const val PREF = "caros_badges"
    private const val KEY_ITEMS = "items"

    data class Unlocked(val badge: Badge, val atMs: Long)

    fun load(ctx: Context): List<Unlocked> {
        val raw = prefs(ctx).getString(KEY_ITEMS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<Unlocked>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val badge = Badge.byId(o.optString("id")) ?: continue
                out.add(Unlocked(badge, o.optLong("at", 0L)))
            }
            out
        }.getOrDefault(emptyList())
    }

    fun ids(ctx: Context): Set<String> = load(ctx).map { it.badge.id }.toSet()

    /** 追加新解锁的徽章，返回更新后的完整列表。已有的不会重复写入。 */
    fun unlock(ctx: Context, badges: List<Badge>, nowMs: Long = System.currentTimeMillis()): List<Unlocked> {
        if (badges.isEmpty()) return load(ctx)
        val existing = load(ctx).toMutableList()
        val known = existing.map { it.badge.id }.toHashSet()
        for (b in badges) {
            if (known.add(b.id)) existing.add(Unlocked(b, nowMs))
        }
        val arr = JSONArray()
        for (u in existing) {
            arr.put(JSONObject().put("id", u.badge.id).put("at", u.atMs))
        }
        prefs(ctx).edit().putString(KEY_ITEMS, arr.toString()).apply()
        return existing
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY_ITEMS).apply()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
