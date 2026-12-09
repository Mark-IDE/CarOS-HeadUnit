package com.caros.headunit.ui.dashboard.carthemes

import android.graphics.Bitmap
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot

/**
 * CarOS 自研仪表主题目录。
 *
 * 这些不走上游 `DashboardTheme` 枚举（那是别人的 GPL 代码），是独立的一套：
 * 纯 `android.graphics` 绘制。前面三套是「功率做主标」（v1.14 新增，参照赛道仪表构图），
 * 后面三套是「速度占屏 50%」的第一批。
 * 想加新主题：在这里加一个枚举项 + 一个 `*Theme.kt` 文件即可，画廊会自动出现。
 */
enum class CarTheme(
    val id: String,
    val displayName: String,
    val subtitle: String,
    val tag: String,
) {
    POWER_GRID(
        "car.grid", "功率矩阵",
        "功率做主标 · 通栏分段量程 · LED 矩阵 · 四格统计条",
        "CarOS 原创",
    ),
    DYNO_TRACE(
        "car.dyno", "功率台架",
        "15 秒功率曲线 · 真实采样 · 峰值标线 · 回充分色",
        "CarOS 原创",
    ),
    WATT_EYE(
        "car.watt", "瓦特之眼",
        "270° 功率盘 · 光点指针 · 正向/回充双向",
        "CarOS 原创",
    ),
    NEON_PULSE(
        "car.neon", "霓虹脉冲",
        "速度占屏 50% · 青洋双色巨字 · 脉冲环 + 流光",
        "CarOS 原创",
    ),
    MAGMA_CORE(
        "car.magma", "熔岩核心",
        "速度占屏 50% · 白热巨字 · 余烬火星 · 熔岩功率条",
        "CarOS 原创",
    ),
    DEEP_ORBIT(
        "car.orbit", "深空轨道",
        "速度占屏 50% · 卫星轨道仪 · 确定性星场",
        "CarOS 原创",
    );

    fun render(s: TelemetrySnapshot, w: Int, h: Int, timeMs: Long): Bitmap = when (this) {
        POWER_GRID -> PowerGridTheme.render(s, w, h, timeMs)
        DYNO_TRACE -> DynoTraceTheme.render(s, w, h, timeMs)
        WATT_EYE -> WattEyeTheme.render(s, w, h, timeMs)
        NEON_PULSE -> NeonPulseTheme.render(s, w, h, timeMs)
        MAGMA_CORE -> MagmaCoreTheme.render(s, w, h, timeMs)
        DEEP_ORBIT -> DeepOrbitTheme.render(s, w, h, timeMs)
    }

    companion object {
        fun byId(id: String?): CarTheme? = entries.firstOrNull { it.id == id }
    }
}
