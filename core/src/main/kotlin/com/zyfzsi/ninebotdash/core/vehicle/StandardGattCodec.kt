// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.vehicle

/**
 * Bluetooth SIG 标准 GATT 的编解码。
 *
 * 这是本项目唯一能「对所有品牌一视同仁」的部分：只要车厂愿意按标准暴露服务，
 * 电量（0x180F）和设备信息（0x180A）就能直接读，不依赖任何私有协议。
 * 现实是大多数整车厂不暴露，所以这里只承诺「能读就读，读不到返回 null」。
 *
 * 纯函数，不碰 Android，可在 JVM 单测里逐字节验证。
 */
object StandardGattCodec {

    // ---- 标准服务 / 特征 ----
    const val SERVICE_BATTERY = "0000180F-0000-1000-8000-00805F9B34FB"
    const val CHAR_BATTERY_LEVEL = "00002A19-0000-1000-8000-00805F9B34FB"

    const val SERVICE_DEVICE_INFO = "0000180A-0000-1000-8000-00805F9B34FB"
    const val CHAR_MODEL_NUMBER = "00002A24-0000-1000-8000-00805F9B34FB"
    const val CHAR_SERIAL_NUMBER = "00002A25-0000-1000-8000-00805F9B34FB"
    const val CHAR_FIRMWARE_REVISION = "00002A26-0000-1000-8000-00805F9B34FB"
    const val CHAR_HARDWARE_REVISION = "00002A27-0000-1000-8000-00805F9B34FB"
    const val CHAR_SOFTWARE_REVISION = "00002A28-0000-1000-8000-00805F9B34FB"
    const val CHAR_MANUFACTURER_NAME = "00002A29-0000-1000-8000-00805F9B34FB"

    const val SERVICE_CSC = "00001816-0000-1000-8000-00805F9B34FB"
    const val CHAR_CSC_MEASUREMENT = "00002A5B-0000-1000-8000-00805F9B34FB"

    /** 0x2A19：单字节 0..100。超出范围说明不是电量特征，宁可返回 null。 */
    fun decodeBatteryPercent(payload: ByteArray?): Int? {
        if (payload == null || payload.isEmpty()) return null
        val pct = payload[0].toInt() and 0xFF
        return if (pct in 0..100) pct else null
    }

    /** 0x2A24..0x2A29 都是 UTF-8 字符串，尾部可能带 \0。 */
    fun decodeUtf8(payload: ByteArray?): String? {
        if (payload == null || payload.isEmpty()) return null
        val text = String(payload, Charsets.UTF_8).trim().trim('\u0000').trim()
        return text.ifEmpty { null }
    }

    /** 车轮转速采样。时间是 1/1024 秒的 16 位计数，会回绕。 */
    data class CscSample(
        val wheelRevolutions: Long,
        val wheelEventTime1024: Int,
    )

    /**
     * 0x2A5B CSC Measurement。
     *
     * ```
     * byte 0     flags（bit0 轮速数据存在，bit1 曲柄数据存在）
     * byte 1..4  累计车轮转数 UINT32 LE   （bit0 = 1）
     * byte 5..6  末次车轮事件时间 UINT16 LE，单位 1/1024 s
     * ...        曲柄数据（本类不关心）
     * ```
     * 没有轮速位就返回 null——只有曲柄数据的设备算不出车速。
     */
    fun decodeCsc(payload: ByteArray?): CscSample? {
        if (payload == null || payload.size < 7) return null
        val flags = payload[0].toInt() and 0xFF
        if (flags and 0x01 == 0) return null
        val revs = leU32(payload, 1)
        val time = leU16(payload, 5)
        return CscSample(revs, time)
    }

    /**
     * 两帧轮速采样 → km/h。
     *
     * 用累计转数差而不是瞬时值：标准服务本身只给累计量。
     * 时间差取 16 位掩码，天然处理 1/1024 秒的回绕（约 64 秒一圈）。
     * 结果做 0..120 km/h 的合理性裁剪，回绕或丢帧造成的跳变不会污染仪表。
     */
    fun speedKmh(
        previous: CscSample,
        current: CscSample,
        wheelCircumferenceM: Double,
    ): Double? {
        if (wheelCircumferenceM <= 0.0) return null
        val dRevs = (current.wheelRevolutions - previous.wheelRevolutions) and 0xFFFFFFFFL
        if (dRevs <= 0L || dRevs > 10_000L) return null
        val dTicks = (current.wheelEventTime1024 - previous.wheelEventTime1024) and 0xFFFF
        if (dTicks <= 0) return null
        val seconds = dTicks / 1024.0
        val mps = dRevs * wheelCircumferenceM / seconds
        val kmh = mps * 3.6
        return if (kmh in 0.0..120.0) kmh else null
    }

    private fun leU16(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun leU32(b: ByteArray, at: Int): Long =
        (b[at].toLong() and 0xFF) or
            ((b[at + 1].toLong() and 0xFF) shl 8) or
            ((b[at + 2].toLong() and 0xFF) shl 16) or
            ((b[at + 3].toLong() and 0xFF) shl 24)
}

/**
 * 一次标准 GATT 探测的结果。
 *
 * 字段全是「读到才有值」，界面按 null 显示「—」。不要用 0 兜底：
 * 0% 电量和「读不到电量」是两件事。
 */
data class StandardGattSnapshot(
    val brand: VehicleBrand = VehicleBrandCatalog.UNKNOWN,
    val deviceName: String = "",
    val model: String? = null,
    val serial: String? = null,
    val firmware: String? = null,
    val manufacturer: String? = null,
    val batteryPercent: Int? = null,
    val advertisedSpeedKmh: Double? = null,
    /** 走了哪些服务，用于向用户解释「为什么只读到这些」。 */
    val servicesSeen: List<String> = emptyList(),
) {
    val hasAnyReading: Boolean
        get() = model != null || serial != null || firmware != null ||
            manufacturer != null || batteryPercent != null || advertisedSpeedKmh != null

    /** 一行摘要，日志和卡片共用。 */
    fun summary(): String = buildString {
        append(brand.shortName)
        model?.let { append(" · ").append(it) }
        batteryPercent?.let { append(" · 电量 ").append(it).append('%') }
        firmware?.let { append(" · 固件 ").append(it) }
        if (model == null && batteryPercent == null && firmware == null) {
            append(" · 未暴露标准服务")
        }
    }
}
