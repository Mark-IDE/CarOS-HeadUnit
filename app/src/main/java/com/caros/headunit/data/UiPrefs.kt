package com.caros.headunit.data

import android.content.Context

/**
 * 车机界面显示偏好。
 *
 * 车机屏幕尺寸固定、通常不支持整页滚动，所以界面需要一个全局缩放系数：
 * 首次启动按屏幕 dp 高度自动推算（屏幕越矮缩得越小，保证一屏放下），
 * 用户也能在「设置 → 界面缩放」里手动微调，手动值会被记住。
 */
object UiPrefs {

    private const val PREF = "caros_ui"
    private const val KEY_SCALE = "ui_scale"

    /** 允许的手动缩放区间。 */
    const val MIN_SCALE = 0.70f
    const val MAX_SCALE = 1.10f

    /** 设计基准高度（dp）：内容按这个高度排布，屏幕更矮就同比缩小。 */
    private const val DESIGN_HEIGHT_DP = 560f

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 用户是否手动设置过缩放。 */
    fun hasManualScale(ctx: Context): Boolean = prefs(ctx).contains(KEY_SCALE)

    /** 读取当前生效的缩放：手动值优先，否则按屏幕自动推算。 */
    fun loadScale(ctx: Context): Float {
        val manual = prefs(ctx).getFloat(KEY_SCALE, -1f)
        return if (manual > 0f) manual.coerceIn(MIN_SCALE, MAX_SCALE) else autoScale(ctx)
    }

    /** 按屏幕可用高度自动推算缩放，保证一屏放下。 */
    fun autoScale(ctx: Context): Float {
        val dm = ctx.resources.displayMetrics
        if (dm.density <= 0f) return 0.90f
        val heightDp = dm.heightPixels / dm.density
        return (heightDp / DESIGN_HEIGHT_DP).coerceIn(MIN_SCALE, 1.0f)
    }

    fun saveScale(ctx: Context, scale: Float) {
        prefs(ctx).edit()
            .putFloat(KEY_SCALE, scale.coerceIn(MIN_SCALE, MAX_SCALE))
            .apply()
    }

    /** 恢复自动适配（清除手动值）。 */
    fun clearManualScale(ctx: Context) {
        prefs(ctx).edit().remove(KEY_SCALE).apply()
    }
}
