package com.caros.headunit.data

import android.content.Context
import com.zyfzsi.ninebotdash.core.bms.BMSKind

/**
 * 上次连接过的电池 BMS 记忆。
 *
 * 换电场景下电池是"换一块来一块"，MAC 会变，所以这里存 MAC 只作参考；
 * 真正的匹配优先级是：MAC 命中 > 名字命中。名字命中能覆盖"同型号不同块"的情况。
 */
object BmsPrefs {

    private const val PREF = "caros_bms"
    private const val KEY_ADDR = "addr"
    private const val KEY_NAME = "name"
    private const val KEY_KIND = "kind"
    private const val KEY_AUTO = "auto"

    data class Saved(
        val address: String,
        val name: String,
        val kind: BMSKind,
        val autoConnect: Boolean,
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun load(ctx: Context): Saved? {
        val p = prefs(ctx)
        val name = p.getString(KEY_NAME, "") ?: ""
        val addr = p.getString(KEY_ADDR, "") ?: ""
        if (name.isBlank() && addr.isBlank()) return null
        return Saved(
            address = addr,
            name = name,
            kind = BMSKind.fromRaw(p.getString(KEY_KIND, null)),
            autoConnect = p.getBoolean(KEY_AUTO, true),
        )
    }

    fun save(ctx: Context, address: String, name: String, kind: BMSKind, autoConnect: Boolean = true) {
        prefs(ctx).edit()
            .putString(KEY_ADDR, address)
            .putString(KEY_NAME, name)
            .putString(KEY_KIND, kind.rawValue)
            .putBoolean(KEY_AUTO, autoConnect)
            .apply()
    }

    fun saveKind(ctx: Context, kind: BMSKind) {
        prefs(ctx).edit().putString(KEY_KIND, kind.rawValue).apply()
    }

    fun saveAutoConnect(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_AUTO, enabled).apply()
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }
}
