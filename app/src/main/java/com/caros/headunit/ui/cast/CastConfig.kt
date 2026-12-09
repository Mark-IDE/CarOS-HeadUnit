package com.caros.headunit.ui.cast

import android.content.Context
import com.zyfzsi.ninebotdash.core.stream.NinebotDashboardModel

/**
 * 投屏目标与参数。
 *
 * 九号 TFT 仪表不是「接收屏幕镜像」，而是自带解码器的显示器：手机把每帧压成
 * H.264（5 寸 / 7 寸）或 JPEG（4.3 寸），用 RTP 打到车机的 UDP 5012，
 * 再用 5013 做心跳与反压。所以这里配置的是编码参数，不是投屏协议参数。
 */
data class CastConfig(
    val model: NinebotDashboardModel = NinebotDashboardModel.FIVE_INCH,
    val fps: Int = NinebotDashboardModel.FIVE_INCH.recommendedFps,
    val targetIp: String = NinebotDashboardModel.FIVE_INCH.defaultIp,
    /** 0 表示按 [model] 与 [fps] 自动取值。 */
    val bitrateBps: Int = 0,
) {
    val width: Int get() = model.width
    val height: Int get() = model.height

    /** 实际生效码率：用户没填就用协议栈给的推荐值。 */
    val effectiveBitrate: Int
        get() = if (bitrateBps > 0) bitrateBps else model.recommendedBitrate(fps)

    /** 4.3 寸走 JPEG，其余走 H.264。 */
    val usesJpeg: Boolean
        get() = model == NinebotDashboardModel.FOUR_THREE_INCH

    /** 7 寸要套 KCP 可靠层，暂未接入（见 README 的「未完成」一节）。 */
    val supported: Boolean
        get() = model != NinebotDashboardModel.SEVEN_INCH &&
            model != NinebotDashboardModel.ZEEHO_SIX_TWO_INCH &&
            model != NinebotDashboardModel.ZEEHO_AE3_FIVE_INCH

    fun sanitized(): CastConfig {
        val m = if (supported) model else NinebotDashboardModel.FIVE_INCH
        val f = fps.coerceIn(8, m.maxFps)
        val ip = targetIp.trim().ifEmpty { m.defaultIp }
        return copy(model = m, fps = f, targetIp = ip)
    }
}

/**
 * 投屏参数持久化。
 *
 * 单独一个 prefs 文件，不跟界面缩放、主题偏好混在一起——投屏参数是「这台车+这台手机」
 * 的组合，换车时整组重置比逐个字段回退更省事。
 */
object CastPrefs {

    private const val PREF = "caros_cast"
    private const val KEY_MODEL = "model"
    private const val KEY_FPS = "fps"
    private const val KEY_IP = "ip"

    fun load(ctx: Context): CastConfig {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val model = NinebotDashboardModel.fromRaw(p.getString(KEY_MODEL, null))
        return CastConfig(
            model = model,
            fps = p.getInt(KEY_FPS, model.recommendedFps),
            targetIp = p.getString(KEY_IP, null) ?: model.defaultIp,
        ).sanitized()
    }

    fun save(ctx: Context, config: CastConfig) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODEL, config.model.rawValue)
            .putInt(KEY_FPS, config.fps)
            .putString(KEY_IP, config.targetIp)
            .apply()
    }

    /** 换车型时把帧率和 IP 一起带到新车型的默认值。 */
    fun applyModel(ctx: Context, model: NinebotDashboardModel): CastConfig {
        val next = CastConfig(
            model = model,
            fps = model.recommendedFps,
            targetIp = model.defaultIp,
        ).sanitized()
        save(ctx, next)
        return next
    }
}
