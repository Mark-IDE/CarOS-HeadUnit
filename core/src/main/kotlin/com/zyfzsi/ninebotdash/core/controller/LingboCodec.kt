// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 凌博 Lingbo 控制器编解码。
 *
 * ```
 * 帧格式（上下行一致）
 *   AA | 55 | LEN | CMD | 数据(LEN-1 字节) | SUM8      总长 = LEN + 3
 *   LEN >= 2，SUM8 = 前 N-1 字节算术和低 8 位
 *
 * 下行（只有读，没有写）
 *   AA 55 02 20 21   读标定参数——必须先拿到，否则原始值是「多少 count 一伏」都不知道
 *   AA 55 02 22 23   读实时数据
 *
 * 上行
 *   0x60 标定：@4 相电流基准、@6 相电压基准、@8 母线电流分母、@10 母线电压分母、
 *              @12 控制模式、@13 扭矩上限
 *   0x62 实时：@4 有符号转速、@6 相电流平方(u32)、@10 母线电压原始值、
 *              @12 有符号母线电流原始值、@14 控制器温度、@16 电机温度、
 *              @18 32 位故障位图、@22 转把(0.01V)、@27 低 4 位挡位
 * ```
 *
 * 换算就是除法：`电压 = 原始值 / 电压分母`。分母来自控制器自己回的标定帧，
 * 所以这不是猜的，是设备自述的。分母为 0 的标定帧直接作废（除以 0 会得到
 * 「无穷大电压」，那种东西显示在车上是要吓死人的）。
 *
 * 纯 Kotlin，不碰 Android，可在 JVM 单测里逐字节验证。
 */
class LingboCodec {

    /** 标定参数。全部为 0 表示还没拿到，此时实时帧一律丢弃。 */
    data class Calibration(
        val phaseCurrentBase: Int,
        val phaseVoltageBase: Int,
        val busCurrentDiv: Int,
        val busVoltageDiv: Int,
        val controlMode: Int,
        val torqueMax: Int,
    )

    private var calibration: Calibration? = null
    private var last: ControllerTelemetry? = null

    private val buffer = ByteArray(STREAM_CAPACITY)
    private var length = 0

    /** 还没拿到标定帧。界面据此决定是先发标定请求还是实时请求。 */
    val isCalibrated: Boolean get() = calibration != null

    val calibrationInfo: Calibration? get() = calibration

    fun reset() {
        calibration = null
        last = null
        length = 0
    }

    /** 读标定参数的请求帧：`AA 55 02 20 21`。 */
    fun requestCalibration(): ByteArray = buildRequest(CMD_CALIBRATION_REQUEST)

    /** 读实时数据的请求帧：`AA 55 02 22 23`。 */
    fun requestRealtime(): ByteArray = buildRequest(CMD_REALTIME_REQUEST)

    /** 5 字节定长请求：帧头 + 长度 + 命令 + 前四字节和的低 8 位。 */
    private fun buildRequest(cmd: Int): ByteArray {
        val body = byteArrayOf(HEADER_0, HEADER_1, 0x02, cmd.toByte())
        return body + sum8(body, body.size).toByte()
    }

    /**
     * 喂一段通知数据。返回 true 表示这一批里解析出了可用的实时帧。
     *
     * 长度/校验不对时**只前进一个字节**再找帧头，不做整段丢弃：
     * BLE 通知的边界和协议帧边界没关系，一次通知里可能是半帧、也可能两帧半。
     */
    fun feed(chunk: ByteArray): Boolean {
        if (chunk.isEmpty()) return false
        if (length + chunk.size > STREAM_CAPACITY) {
            // 攒爆了说明前面全是垃圾，只留最后一段重新同步
            val keep = minOf(chunk.size, STREAM_CAPACITY)
            chunk.copyInto(buffer, 0, chunk.size - keep, chunk.size)
            length = keep
        } else {
            chunk.copyInto(buffer, length)
            length += chunk.size
        }

        var updated = false
        var pos = 0
        while (pos + 1 < length) {
            if (buffer[pos] != HEADER_0 || buffer[pos + 1] != HEADER_1) {
                pos++
                continue
            }
            if (length - pos < 3) break
            val declared = buffer[pos + 2].toInt() and 0xFF
            val frameLen = declared + 3
            if (declared < 2 || frameLen > MAX_FRAME_LEN) {
                pos++
                continue
            }
            if (length - pos < frameLen) break
            if (!checksumOk(pos, frameLen)) {
                pos++
                continue
            }
            val cmd = buffer[pos + 3].toInt() and 0xFF
            if (parseFrame(cmd, pos, frameLen)) updated = true
            pos += frameLen
        }

        if (pos > 0) {
            buffer.copyInto(buffer, 0, pos, length)
            length -= pos
        }
        return updated
    }

    fun telemetry(): ControllerTelemetry? = last

    // ---------------- 解析 ----------------

    private fun parseFrame(cmd: Int, offset: Int, len: Int): Boolean {
        return when (cmd) {
            CMD_CALIBRATION_REPLY -> {
                parseCalibration(offset, len)
                false
            }
            CMD_REALTIME_REPLY -> parseRealtime(offset, len)
            else -> false
        }
    }

    private fun parseCalibration(offset: Int, len: Int) {
        if (len < CALIBRATION_MIN_LEN) return
        val busCurrentDiv = u16(offset + 8)
        val busVoltageDiv = u16(offset + 10)
        // 分母为 0 或负数：这帧没用。宁可继续显示 `--`，也不能除出一堆天文数字。
        if (busCurrentDiv <= 0 || busVoltageDiv <= 0) {
            calibration = null
            return
        }
        calibration = Calibration(
            phaseCurrentBase = u16(offset + 4),
            phaseVoltageBase = u16(offset + 6),
            busCurrentDiv = busCurrentDiv,
            busVoltageDiv = busVoltageDiv,
            controlMode = buffer[offset + 12].toInt() and 0xFF,
            torqueMax = u16(offset + 13),
        )
    }

    private fun parseRealtime(offset: Int, len: Int): Boolean {
        val cal = calibration ?: return false
        if (len < REALTIME_MIN_LEN) return false

        val rawRpm = i16(offset + 4)
        val rawPhaseSquare = u32(offset + 6).toLong() and 0xFFFFFFFFL
        val rawVoltage = u16(offset + 10)
        val rawCurrent = i16(offset + 12)
        val controllerTemp = i16(offset + 14)
        val motorTemp = i16(offset + 16)
        val fault = u32(offset + 18).toLong() and 0xFFFFFFFFL

        val volts = rawVoltage.toDouble() / cal.busVoltageDiv
        val amps = rawCurrent.toDouble() / cal.busCurrentDiv

        // 相电流：@6 存的是平方值（65536 → 256A），开方才是有效值。
        // 有符号不适用于这里，负数直接当无效。
        val phaseAmps = if (rawPhaseSquare > 0) {
            sqrt(rawPhaseSquare.toDouble()).takeIf { it in 0.0..PHASE_CURRENT_LIMIT_A }
        } else {
            null
        }

        val notes = mutableListOf<String>()
        if (phaseAmps != null) {
            notes += "相电流由 @6 的平方项开方得出，标定基准未参与换算"
        }
        if (!plausibleVoltage(volts)) {
            // 分母对但结果离谱：可能是标定帧属于另一种电压平台。保留原始值，物理量不给。
            notes += "电压换算结果 ${"%.1f".format(volts)}V 超出合理区间，可能是标定分母与车型不匹配"
            last = base(rawRpm, fault, notes, mapOf(
                "电压原始值" to rawVoltage.toLong(),
                "电压分母" to cal.busVoltageDiv.toLong(),
                "电流原始值" to rawCurrent.toLong(),
                "电流分母" to cal.busCurrentDiv.toLong(),
            ))
            return true
        }

        val telemetry = ControllerTelemetry(
            protocol = ControllerProtocol.LINGBO,
            voltageV = volts,
            busCurrentA = amps,
            phaseCurrentA = phaseAmps,
            rpm = abs(rawRpm),
            controllerTempC = controllerTemp.takeIf { it in TEMP_RANGE },
            motorTempC = motorTemp.takeIf { it in TEMP_RANGE },
            throttlePercent = if (len >= THROTTLE_MIN_LEN) {
                val centiVolts = u16(offset + 22)
                val v = centiVolts * 0.01
                if (v <= THROTTLE_ADC_LIMIT_V) throttlePercent(v) else null
            } else {
                null
            },
            gear = if (len >= GEAR_MIN_LEN) buffer[offset + 27].toInt() and 0x0F else null,
            faultCode = fault,
            rawCounts = buildMap {
                put("电压原始值", rawVoltage.toLong())
                put("电压分母", cal.busVoltageDiv.toLong())
                put("电流原始值", rawCurrent.toLong())
                put("电流分母", cal.busCurrentDiv.toLong())
                put("相电流平方", rawPhaseSquare)
                put("转速原始值", rawRpm.toLong())
                put("故障位图", fault)
            },
            notes = notes,
            updatedAtMs = System.currentTimeMillis(),
        )
        last = telemetry
        return true
    }

    private fun base(rpm: Int, fault: Long, notes: List<String>, raw: Map<String, Long>) =
        ControllerTelemetry(
            protocol = ControllerProtocol.LINGBO,
            rpm = abs(rpm),
            faultCode = fault,
            rawCounts = raw,
            notes = notes,
            updatedAtMs = System.currentTimeMillis(),
        )

    // ---------------- 字节工具 ----------------

    private fun checksumOk(offset: Int, len: Int): Boolean {
        var sum = 0
        for (i in 0 until len - 1) sum += buffer[offset + i].toInt() and 0xFF
        return (sum and 0xFF) == (buffer[offset + len - 1].toInt() and 0xFF)
    }

    private fun u16(offset: Int): Int =
        (buffer[offset].toInt() and 0xFF) or ((buffer[offset + 1].toInt() and 0xFF) shl 8)

    private fun i16(offset: Int): Int = u16(offset).toShort().toInt()

    private fun u32(offset: Int): Int =
        (buffer[offset].toInt() and 0xFF) or
            ((buffer[offset + 1].toInt() and 0xFF) shl 8) or
            ((buffer[offset + 2].toInt() and 0xFF) shl 16) or
            ((buffer[offset + 3].toInt() and 0xFF) shl 24)

    private fun throttlePercent(volts: Double): Int {
        val span = THROTTLE_FULL_V - THROTTLE_IDLE_V
        val percent = ((volts - THROTTLE_IDLE_V) / span) * 100.0
        return percent.coerceIn(0.0, 100.0).let { (it + 0.5).toInt() }
    }

    private fun plausibleVoltage(v: Double) = v in 5.0..150.0

    companion object {
        private const val HEADER_0 = 0xAA.toByte()
        private const val HEADER_1 = 0x55.toByte()
        private const val CMD_CALIBRATION_REQUEST = 0x20
        private const val CMD_REALTIME_REQUEST = 0x22
        private const val CMD_CALIBRATION_REPLY = 0x60
        private const val CMD_REALTIME_REPLY = 0x62

        private const val STREAM_CAPACITY = 128
        private const val MAX_FRAME_LEN = 64
        private const val CALIBRATION_MIN_LEN = 16
        private const val REALTIME_MIN_LEN = 23

        /** @22 转把字段要总长 >= 25 才是数据，否则读到的是校验位。 */
        private const val THROTTLE_MIN_LEN = 25

        /** @27 挡位字段要总长 >= 29。 */
        private const val GEAR_MIN_LEN = 29

        private const val THROTTLE_IDLE_V = 0.85
        private const val THROTTLE_FULL_V = 4.2
        private const val THROTTLE_ADC_LIMIT_V = 4.95

        private val TEMP_RANGE = -40..150
        private const val PHASE_CURRENT_LIMIT_A = 800.0

        private fun sum8(data: ByteArray, len: Int): Int {
            var sum = 0
            for (i in 0 until len) sum += data[i].toInt() and 0xFF
            return sum and 0xFF
        }
    }
}
