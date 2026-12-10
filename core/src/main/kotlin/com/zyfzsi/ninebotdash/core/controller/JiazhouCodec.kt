// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

/**
 * 甲胄动力 JiaZhou 控制器编解码（DS 系列 / E 系列桥接）。
 *
 * ```
 * 信封：60 | 命令 | 载荷长度(大端 16 位) | 载荷(MessagePack)
 *   A2 控制器发现  → 载荷 = MTU 请求(500)，应答 ["DS11_1", 节点ID]
 *   A0 设备信息    → 载荷 = 节点ID
 *   A3 读 DCF      → 载荷 = 01 + 节点ID（参数描述文件，本类不解析其内容）
 *   A4 读 Monitor  → 载荷 = 8 × {寄存器BE16, 子索引, 0}
 * ```
 *
 * Monitor 八个寄存器（来自第三方仪表 App 的字段映射表）：
 *
 * | 寄存器 | 含义 | 寄存器 | 含义 |
 * |---|---|---|---|
 * | 0x0448 | 母线电压 V | 0x0458 | 相线电流 A |
 * | 0x0450 | 母线电流 A | 0x0462 | MOS/控制器温度 ℃ |
 * | 0x0452 | 电机转速 rpm | 0x0465 | 故障码 |
 * | 0x0456 | 电机温度 ℃ | 0x0463 | 挡位 |
 *
 * ## 关于缩放
 *
 * 官方 App 是先下载 DCF 再按里面的量程/缩放去解释这些原始整数。本类不回读 DCF，
 * 因此**按 1 处理**——读出来是 48 就是 48，不替它编一位小数。
 *
 * 这带来的后果是明确的：如果实车返回的是 480（0.1V 精度），这里会认为「480V」，
 * 超出合理区间就只显示原始值、不显示物理量，同时把 [ControllerTelemetry.unitUncertain]
 * 置起来。宁可界面上写「原始值 480」，也不能写「480.0 V」让人以为电池炸了。
 */
class JiazhouCodec {

    enum class Stage { DISCOVERY, DEVICE_INFO, DCF, MONITOR }

    private var stage = Stage.DISCOVERY
    private var nodeId = 0
    private var nodeIdKnown = false

    /** A2 应答里带的型号串，例如 `DS11_1`。 */
    var deviceModel: String? = null
        private set

    private var last: ControllerTelemetry? = null

    private val buffer = ByteArray(STREAM_CAPACITY)
    private var length = 0

    val currentStage: Stage get() = stage

    fun reset() {
        stage = Stage.DISCOVERY
        nodeId = 0
        nodeIdKnown = false
        deviceModel = null
        last = null
        length = 0
    }

    /**
     * 下一帧该发什么。握手没走完就重发当前阶段的帧，不跳步——
     * 跳过 A2 直接发 A4，控制器根本不知道要找哪个节点。
     */
    fun nextRequest(): ByteArray = when (stage) {
        Stage.DISCOVERY -> envelope(CMD_DISCOVERY, byteArrayOf(0x01, 0xF4.toByte()))
        Stage.DEVICE_INFO -> envelope(CMD_DEVICE_INFO, byteArrayOf((nodeId ushr 8).toByte(), nodeId.toByte()))
        Stage.DCF -> envelope(CMD_DCF, byteArrayOf(0x01, nodeId.toByte()))
        Stage.MONITOR -> {
            val payload = ByteArray(MONITOR_REGS.size * 4)
            MONITOR_REGS.forEachIndexed { index, reg ->
                val at = index * 4
                payload[at] = (reg ushr 8).toByte()
                payload[at + 1] = reg.toByte()
                payload[at + 2] = 0
                payload[at + 3] = 0
            }
            envelope(CMD_MONITOR, payload)
        }
    }

    fun feed(chunk: ByteArray): Boolean {
        if (chunk.isEmpty()) return false
        if (length + chunk.size > STREAM_CAPACITY) {
            val keep = minOf(chunk.size, STREAM_CAPACITY)
            chunk.copyInto(buffer, 0, chunk.size - keep, chunk.size)
            length = keep
        } else {
            chunk.copyInto(buffer, length)
            length += chunk.size
        }

        var updated = false
        var pos = 0
        while (pos < length) {
            if (buffer[pos] != MARKER) {
                pos++
                continue
            }
            if (length - pos < ENVELOPE_LEN) break
            val payloadLen = ((buffer[pos + 2].toInt() and 0xFF) shl 8) or (buffer[pos + 3].toInt() and 0xFF)
            if (payloadLen > MAX_PAYLOAD) {
                pos++
                continue
            }
            val total = ENVELOPE_LEN + payloadLen
            if (length - pos < total) break
            if (handleFrame(buffer[pos + 1].toInt() and 0xFF, pos + ENVELOPE_LEN, payloadLen)) {
                updated = true
            }
            pos += total
        }
        if (pos > 0) {
            buffer.copyInto(buffer, 0, pos, length)
            length -= pos
        }
        return updated
    }

    fun telemetry(): ControllerTelemetry? = last

    // ---------------- 帧处理 ----------------

    private fun handleFrame(cmd: Int, offset: Int, len: Int): Boolean {
        // 第三个参数是**绝对结束位置**，不是长度：缓冲区是复用的，起点不一定是 0
        val reader = MpReader(buffer, offset, offset + len)
        when (cmd) {
            CMD_DISCOVERY -> {
                val count = reader.readArrayHeader() ?: return false
                for (i in 0 until count) {
                    when (val value = reader.readNext()) {
                        is Mp.Number -> if (!nodeIdKnown) {
                            nodeId = (value.v and 0xFFFF).toInt()
                            nodeIdKnown = true
                        }
                        is Mp.Text -> if (deviceModel == null) deviceModel = value.s
                        else -> Unit
                    }
                    if (reader.exhausted) break
                }
                // 没拿到节点 ID 就停在这，别往下走
                if (nodeIdKnown) stage = Stage.DEVICE_INFO
                return false
            }
            CMD_DEVICE_INFO -> {
                stage = Stage.DCF
                return false
            }
            CMD_DCF -> {
                stage = Stage.MONITOR
                return false
            }
            CMD_MONITOR -> Unit
            else -> return false
        }

        val count = reader.readArrayHeader() ?: return false
        if (count != MONITOR_REGS.size) return false

        val values = LongArray(count) { Long.MIN_VALUE }
        for (i in 0 until count) {
            val value = reader.readNext() as? Mp.Number ?: continue
            // 0xFFFFFF 是控制器回的「读不到这个参数」，不是数值
            if (value.v == READ_ERROR) continue
            values[i] = value.v
        }
        return publish(values)
    }

    private fun publish(values: LongArray): Boolean {
        fun at(index: Int): Long? = values[index].takeIf { it != Long.MIN_VALUE }

        val rawVoltage = at(0)
        val rawCurrent = at(1)
        val rawRpm = at(2)
        val rawMotorTemp = at(3)
        val rawPhaseCurrent = at(4)
        val rawMosTemp = at(5)
        val rawFault = at(6)
        val rawGear = at(7)

        if (listOf(rawVoltage, rawCurrent, rawRpm).all { it == null }) return false

        val notes = mutableListOf<String>()
        notes += "缩放按 1 处理（未回读 DCF，未实车标定）；若读数明显不符，请看下方原始值"

        // 电压：只有落在 10–150V 才当成伏特。否则（例如 480）只显示原始值。
        val voltage = rawVoltage?.toDouble()?.takeIf { it in 10.0..150.0 }
        if (rawVoltage != null && voltage == null) {
            notes += "电压原始值 $rawVoltage 不像伏特，可能是 0.1V 精度，需要核对"
        }
        // 电流：带符号，倒车/回充时是负的
        val current = rawCurrent?.toDouble()?.takeIf { it in -400.0..400.0 }
        val phase = rawPhaseCurrent?.toDouble()?.takeIf { it in 0.0..800.0 }

        val telemetry = ControllerTelemetry(
            protocol = ControllerProtocol.JIAZHOU,
            voltageV = voltage,
            busCurrentA = current,
            phaseCurrentA = phase,
            rpm = rawRpm?.takeIf { it in 0L..30_000L }?.toInt(),
            motorTempC = rawMotorTemp?.takeIf { it in TEMP_RANGE }?.toInt(),
            controllerTempC = rawMosTemp?.takeIf { it in TEMP_RANGE }?.toInt(),
            gear = rawGear?.let { (it and 0x0FL).toInt() },
            faultCode = rawFault,
            rawCounts = buildMap {
                rawVoltage?.let { put("母线电压原始值", it) }
                rawCurrent?.let { put("母线电流原始值", it) }
                rawPhaseCurrent?.let { put("相线电流原始值", it) }
                rawRpm?.let { put("转速原始值", it) }
                rawMotorTemp?.let { put("电机温度原始值", it) }
                rawMosTemp?.let { put("MOS 温度原始值", it) }
                rawFault?.let { put("故障原始值", it) }
                rawGear?.let { put("挡位原始值", it) }
            },
            notes = notes,
            unitUncertain = true,
            updatedAtMs = System.currentTimeMillis(),
        )
        last = telemetry
        return telemetry.hasAny
    }

    private fun envelope(cmd: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(ENVELOPE_LEN + payload.size)
        out[0] = MARKER
        out[1] = cmd.toByte()
        out[2] = ((payload.size ushr 8) and 0xFF).toByte()
        out[3] = (payload.size and 0xFF).toByte()
        payload.copyInto(out, ENVELOPE_LEN)
        return out
    }

    // ---------------- 极简 MessagePack ----------------

    private sealed class Mp {
        data class Number(val v: Long) : Mp()
        data class Text(val s: String) : Mp()
        object Other : Mp()
    }

    /** 只实现 Monitor/发现帧里真正会出现的类型；其余一律跳过。 */
    private class MpReader(private val data: ByteArray, private var pos: Int, private val end: Int) {

        val exhausted: Boolean get() = pos >= end

        fun readArrayHeader(): Int? {
            if (pos >= end) return null
            val marker = data[pos++].toInt() and 0xFF
            return when {
                marker in 0x90..0x9F -> marker and 0x0F
                marker == 0xDC -> {
                    if (end - pos < 2) return null
                    val count = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                    pos += 2
                    count
                }
                marker == 0xDD -> {
                    if (end - pos < 4) return null
                    val count = ((data[pos].toInt() and 0xFF) shl 24) or
                        ((data[pos + 1].toInt() and 0xFF) shl 16) or
                        ((data[pos + 2].toInt() and 0xFF) shl 8) or
                        (data[pos + 3].toInt() and 0xFF)
                    pos += 4
                    count
                }
                else -> null
            }
        }

        fun readNext(): Mp? {
            if (pos >= end) return null
            val marker = data[pos++].toInt() and 0xFF
            return when {
                marker <= 0x7F -> Mp.Number(marker.toLong())
                marker >= 0xE0 -> Mp.Number((marker - 256).toLong())
                marker in 0xA0..0xBF -> Mp.Text(readString(marker and 0x1F) ?: return null)
                marker in 0x90..0x9F -> {
                    // 嵌套数组不在本协议里出现，按空数组处理不影响外层
                    Mp.Other
                }
                marker == 0xC0 -> Mp.Other                       // nil
                marker == 0xC2 || marker == 0xC3 -> Mp.Other     // false / true
                marker == 0xCC -> Mp.Number(readUInt(1) ?: return null)
                marker == 0xCD -> Mp.Number(readUInt(2) ?: return null)
                marker == 0xCE -> Mp.Number(readUInt(4) ?: return null)
                marker == 0xCF -> Mp.Number(readUInt(8) ?: return null)
                marker == 0xD0 -> Mp.Number(readInt(1) ?: return null)
                marker == 0xD1 -> Mp.Number(readInt(2) ?: return null)
                marker == 0xD2 -> Mp.Number(readInt(4) ?: return null)
                marker == 0xD3 -> Mp.Number(readInt(8) ?: return null)
                marker == 0xCA -> { if (end - pos < 4) null else { pos += 4; Mp.Other } }
                marker == 0xCB -> { if (end - pos < 8) null else { pos += 8; Mp.Other } }
                marker == 0xD9 -> {
                    if (pos >= end) return null
                    val n = data[pos++].toInt() and 0xFF
                    Mp.Text(readString(n) ?: return null)
                }
                marker == 0xDA -> {
                    if (end - pos < 2) return null
                    val n = ((data[pos].toInt() and 0xFF) shl 8) or (data[pos + 1].toInt() and 0xFF)
                    pos += 2
                    Mp.Text(readString(n) ?: return null)
                }
                else -> null
            }
        }

        private fun readString(len: Int): String? {
            if (len < 0 || end - pos < len) return null
            val text = String(data, pos, len, Charsets.UTF_8)
            pos += len
            return text
        }

        private fun readUInt(bytes: Int): Long? {
            if (end - pos < bytes) return null
            var value = 0L
            repeat(bytes) { value = (value shl 8) or (data[pos++].toLong() and 0xFF) }
            return value
        }

        private fun readInt(bytes: Int): Long? {
            val raw = readUInt(bytes) ?: return null
            // 符号扩展：1 字节 → 向 8 位对齐，依此类推
            val shift = 64 - bytes * 8
            return (raw shl shift) shr shift
        }
    }

    companion object {
        private const val MARKER = 0x60.toByte()
        private const val ENVELOPE_LEN = 4
        private const val MAX_PAYLOAD = 192
        private const val STREAM_CAPACITY = 256

        private const val CMD_DISCOVERY = 0xA2
        private const val CMD_DEVICE_INFO = 0xA0
        private const val CMD_DCF = 0xA3
        private const val CMD_MONITOR = 0xA4

        /** 控制器回「这个参数读不到」的哨兵值。 */
        private const val READ_ERROR = 0xFFFFFFL

        private val TEMP_RANGE = -40L..200L

        /** Monitor 参数地址，顺序就是 A4 应答数组的顺序。 */
        val MONITOR_REGS = intArrayOf(0x0448, 0x0450, 0x0452, 0x0456, 0x0458, 0x0462, 0x0465, 0x0463)
    }
}
