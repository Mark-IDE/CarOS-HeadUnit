// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

/**
 * 外接电机控制器的只读协议。
 *
 * 和整车品牌（[com.zyfzsi.ninebotdash.core.vehicle.VehicleBrand]）不是一回事：
 * 那些是「九号/小牛/雅迪」上装的整车蓝牙，这里是改装车上单独挂的电机控制器，
 * 有自己的一套参数地址和帧格式。
 *
 * **只读**：这两个协议里所有下行帧都是「读请求」，没有任何写参数的帧。
 * 这里只实现读取，不实现写入——改母线电流、改弱磁、改自学习都是让车能撞人的事，
 * 不该由一个仪表 App 来做。
 */
enum class ControllerProtocol(
    val id: String,
    val label: String,
    val shortName: String,
    /** 给用户看的一句话，说明这条链路是怎么来的。 */
    val note: String,
) {
    /** 凌博 Lingbo：`AA 55 LEN CMD 数据 SUM8`，分母由控制器自己的标定帧给出。 */
    LINGBO(
        id = "lingbo",
        label = "凌博 Lingbo",
        shortName = "凌博",
        note = "AA55 帧，电流/电压按控制器回传的标定分母换算",
    ),

    /**
     * 甲胄动力 JiaZhou（DS 系列 / E 系列桥接）：`60 命令 长度(BE16) MessagePack 载荷`。
     *
     * 注意：这条链路的**缩放没有实车标定依据**。协议是从公开的第三方仪表实现里
     * 反推的，缩放按 1 处理。所以读数会带 [ControllerTelemetry.unitUncertain] 标记，
     * 界面必须显示原始值，不能假装是精确的物理量。
     */
    JIAZHOU(
        id = "jiazhou",
        label = "甲胄动力 JiaZhou",
        shortName = "甲胄",
        note = "0x60 信封 + MessagePack；缩放待实车核对，读数标注原始值",
    );

    companion object {
        fun fromId(id: String?): ControllerProtocol? =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

/**
 * 一次控制器读数。
 *
 * 每个字段都是可空的：读不到就是 `null`，界面画 `--`。
 * 这条规矩从整车遥测一路沿用下来——**绝不拿 0 冒充「没读到」**，
 * 因为 0A 和「没连上」在屏幕上看起来一样，但含义完全相反。
 */
data class ControllerTelemetry(
    val protocol: ControllerProtocol,
    val voltageV: Double? = null,
    /** 母线电流：电池流进控制器的电流，用户最关心的「安数」。 */
    val busCurrentA: Double? = null,
    /** 相线电流：控制器流给电机的电流，一般是母线的 2–3 倍。 */
    val phaseCurrentA: Double? = null,
    val rpm: Int? = null,
    val controllerTempC: Int? = null,
    val motorTempC: Int? = null,
    /** 转把 0..100%。 */
    val throttlePercent: Int? = null,
    /** 挡位 0..15（协议里是低 4 位）。 */
    val gear: Int? = null,
    /** 故障码原值。含义厂商没公开，界面只显示码值和置位。 */
    val faultCode: Long? = null,
    /** 各字段的原始计数值，界面「原始值」区展开显示，方便对照和反馈。 */
    val rawCounts: Map<String, Long> = emptyMap(),
    /** 需要提醒用户的前提、假设、不确定项。 */
    val notes: List<String> = emptyList(),
    /** 读数本身是不是「缩放没把握」。true 时界面把物理量旁边打问号。 */
    val unitUncertain: Boolean = false,
    val updatedAtMs: Long = 0L,
) {
    /** 至少读到一个字段才算有效，否则连接是连上了但协议不通。 */
    val hasAny: Boolean
        get() = listOfNotNull(
            voltageV, busCurrentA, phaseCurrentA, rpm,
            controllerTempC, motorTempC, throttlePercent, gear,
        ).isNotEmpty()

    /**
     * 功率。由电压 × 母线电流算出来，不是控制器给的：
     * 两家协议都没有功率字段，界面必须标明「计算值」。
     */
    val powerW: Double?
        get() {
            val v = voltageV ?: return null
            val i = busCurrentA ?: return null
            return v * i
        }

    /**
     * 故障码的置位列表。
     *
     * 只知道位图哪几位是 1，不知道每一位叫什么——两家厂商都没公开故障位定义。
     * 所以这里只列位号，不编「过流保护」「霍尔故障」这类名字。
     * 用户拿去问厂家时，「bit2 置位」比一个猜错的故障名有用得多。
     */
    val faultBits: List<Int>
        get() {
            val code = faultCode ?: return emptyList()
            if (code == 0L) return emptyList()
            return (0 until 32).filter { (code shr it) and 1L == 1L }
        }
}
