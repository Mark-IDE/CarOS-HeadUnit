// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

/**
 * 外接控制器型号表。
 *
 * 只收「能真读到数」的型号：认出来了但读不到，比认不出来更糟——
 * 用户会以为连上了，然后盯着 `--` 发火。
 *
 * [namePatterns] 是广播名启发式，来自厂商 App 的命名习惯（凌博官方文档里写
 * 「通常以 LBMC 开头」，甲胄是 JZ / DS / E 系列型号串）。命中只说明「大概是它」，
 * 真正确认靠连上之后能不能解出帧，所以界面上留了手动切换协议的入口。
 */
data class ControllerProfile(
    val id: String,
    val displayName: String,
    val shortName: String,
    /** 卡片上的印象色。 */
    val colorHex: Long,
    val protocol: ControllerProtocol,
    val namePatterns: List<Regex>,
    /** 服务短 UUID；null 表示这个型号的 GATT 结构不固定，要全服务探测。 */
    val serviceShort: String?,
    /** 轮询周期。凌博官方实现是 500ms，甲胄桥接也是 500ms。 */
    val pollIntervalMs: Long,
    /** 型号说明，界面上显示在标题下面。 */
    val note: String,
) {
    /** 短 UUID 展开成 128 位；已经是全写就原样返回。 */
    fun serviceUuid(): String? = serviceShort?.let { short ->
        if (short.length == 4) "0000${short.uppercase()}-0000-1000-8000-00805F9B34FB" else short.uppercase()
    }
}

object ControllerCatalog {

    val LINGBO = ControllerProfile(
        id = "lingbo",
        displayName = "凌博 Lingbo",
        shortName = "凌博",
        colorHex = 0xFF2F6BFF,
        protocol = ControllerProtocol.LINGBO,
        namePatterns = listOf(
            // 官方文档：控制器蓝牙名通常以 LBMC 开头
            Regex("(?i)^lbmc"),
            // LB / LB-12 / LB_7 这类
            Regex("(?i)^lb([\\s\\-_]|\\d)"),
            Regex("(?i)lingbo"),
        ),
        serviceShort = "FFF0",
        pollIntervalMs = 500L,
        note = "控制器自报标定分母，电流电压按分母换算；转速、温度、故障位图可读",
    )

    val JIAZHOU = ControllerProfile(
        id = "jiazhou",
        displayName = "甲胄动力 JiaZhou",
        shortName = "甲胄",
        colorHex = 0xFFFF6A2F,
        protocol = ControllerProtocol.JIAZHOU,
        namePatterns = listOf(
            Regex("(?i)^jz([\\s\\-_]|\\d)"),
            Regex("(?i)jiazhou"),
            // DS11 / DS15 桥接，以及 E300 Pro Max / E260 Max 这类型号串
            Regex("(?i)^ds1[0-9]([\\s\\-_]|$)"),
            Regex("(?i)^e[23]\\d{2}([\\s\\-_]|max|promax|$)"),
        ),
        serviceShort = null,
        pollIntervalMs = 500L,
        note = "0x60 信封 + MessagePack；缩放未实车标定，界面同时显示原始值",
    )

    val all: List<ControllerProfile> = listOf(LINGBO, JIAZHOU)

    fun byProtocol(protocol: ControllerProtocol): ControllerProfile =
        all.firstOrNull { it.protocol == protocol } ?: LINGBO

    /** 按广播名猜型号。猜不出返回 null，让用户自己选。 */
    fun match(name: String?): ControllerProfile? {
        val text = name?.trim().orEmpty()
        if (text.isEmpty()) return null
        // 先匹配更具体的前缀，避免 "E300" 被 "LB" 之类抢走
        return all.firstOrNull { profile -> profile.namePatterns.any { it.containsMatchIn(text) } }
    }
}
