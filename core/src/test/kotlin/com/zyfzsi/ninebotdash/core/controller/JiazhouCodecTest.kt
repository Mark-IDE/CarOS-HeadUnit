// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 甲胄协议验证：信封、MessagePack、握手推进、以及「缩放没把握时宁可给原始值」。
 *
 * 这里最要紧的一条是最后那条用例。甲胄的 Monitor 返回值要不要除以 10，
 * 目前没有实车依据；如果不管三七二十一按「伏特」显示，用户会看到 480V。
 * 那不是精度问题，是让人以为车要炸了。
 */
class JiazhouCodecTest {

    // ---------------- 握手 ----------------

    @Test
    fun `握手四步的请求帧逐字节正确`() {
        val codec = JiazhouCodec()
        assertEquals("60 A2 00 02 01 F4", hex(codec.nextRequest()))

        codec.feed(discoveryResponse())
        assertEquals("60 A0 00 02 00 00", hex(codec.nextRequest()))

        codec.feed(deviceInfoResponse())
        assertEquals("60 A3 00 02 01 00", hex(codec.nextRequest()))

        codec.feed(dcfResponse())
        val monitor = codec.nextRequest()
        assertEquals(36, monitor.size)
        // 8 个参数 × 4 字节，前两个是 0x0448 母线电压、0x0450 母线电流
        assertEquals("60 A4 00 20 04 48 00 00 04 50 00 00", hex(monitor.copyOfRange(0, 12)))
        // 末尾两个是 0x0465 故障、0x0463 档位
        assertEquals("04 65 00 00 04 63 00 00", hex(monitor.copyOfRange(28, 36)))
    }

    @Test
    fun `A2 应答里的型号串被读出来`() {
        val codec = JiazhouCodec()
        codec.feed(discoveryResponse())
        assertEquals("DS11_1", codec.deviceModel)
    }

    @Test
    fun `握手没走完不会跳步`() {
        val codec = JiazhouCodec()
        // 没收到 A2 应答就重发发现帧，不会直接发 Monitor
        assertEquals(0xA2, codec.nextRequest()[1].toInt() and 0xFF)
        codec.feed(discoveryResponse())
        assertEquals(0xA0, codec.nextRequest()[1].toInt() and 0xFF)
    }

    // ---------------- 读数 ----------------

    @Test
    fun `八项 Monitor 全部解析出来`() {
        val codec = handshaken()
        assertTrue(codec.feed(monitorResponse()))
        val t = codec.telemetry()!!
        assertEquals(48.0, t.voltageV!!, 0.001)
        assertEquals(25.0, t.busCurrentA!!, 0.001)
        assertEquals(3200, t.rpm)
        assertEquals(52, t.motorTempC)
        assertEquals(250.0, t.phaseCurrentA!!, 0.001)
        assertEquals(45, t.controllerTempC)
        assertEquals(5L, t.faultCode)
        assertEquals(3, t.gear)
        // 48V × 25A
        assertEquals(1200.0, t.powerW!!, 0.5)
    }

    @Test
    fun `缩放没有实车依据时必须打不确定标记`() {
        val codec = handshaken()
        codec.feed(monitorResponse())
        val t = codec.telemetry()!!
        assertTrue("甲胄的缩放还没有实车标定，不能装作确定", t.unitUncertain)
        assertTrue(t.notes.any { it.contains("未回读 DCF") })
    }

    @Test
    fun `电压原始值不像伏特时只给原始值`() {
        val codec = handshaken()
        // 480 更像是 0.1V 精度（=48.0V），但没依据就不能替它除以 10
        codec.feed(monitorResponse(voltage = 480))
        val t = codec.telemetry()!!
        assertNull("48 是伏特、480 是别的，不猜", t.voltageV)
        assertEquals(480L, t.rawCounts["母线电压原始值"])
        assertTrue(t.notes.any { it.contains("不像伏特") })
    }

    @Test
    fun `哨兵值表示该参数读不到`() {
        val codec = handshaken()
        // 0xFFFFFF = 读不到，必须当成无效，不能当成 16777215 安
        codec.feed(monitorResponse(current = 0xFFFFFF))
        val t = codec.telemetry()!!
        assertNull(t.busCurrentA)
        assertNull(t.powerW)
        assertEquals(48.0, t.voltageV!!, 0.001)
    }

    // ---------------- 健壮性 ----------------

    @Test
    fun `元素个数不对的 Monitor 帧被拒`() {
        val codec = handshaken()
        // 7 元素数组
        val seven = byteArrayOf(
            0x60, 0xA4.toByte(), 0x00, 0x0C,
            0x97.toByte(), 0x30, 0x19, 0xCD.toByte(), 0x0C, 0x80.toByte(),
            0x34, 0xCD.toByte(), 0x00, 0xFA.toByte(), 0x2D, 0x05,
        )
        assertFalse(codec.feed(seven))
        assertNull(codec.telemetry())
    }

    @Test
    fun `跨分片到达的帧能重组`() {
        val codec = handshaken()
        val frame = monitorResponse()
        assertFalse(codec.feed(frame.copyOfRange(0, 8)))
        assertTrue(codec.feed(frame.copyOfRange(8, frame.size)))
        assertEquals(3200, codec.telemetry()!!.rpm)
    }

    @Test
    fun `前导垃圾字节不影响帧同步`() {
        val codec = handshaken()
        val noisy = byteArrayOf(0x00, 0x13, 0x60, 0x01) + monitorResponse()
        assertTrue(codec.feed(noisy))
        assertEquals(48.0, codec.telemetry()!!.voltageV!!, 0.001)
    }

    @Test
    fun `声明长度超上限的信封被跳过`() {
        val codec = handshaken()
        val bogus = byteArrayOf(0x60, 0xA4.toByte(), 0x7F, 0xFF.toByte())
        assertFalse(codec.feed(bogus))
    }

    // ---------------- 样例帧 ----------------

    private fun handshaken(): JiazhouCodec = JiazhouCodec().apply {
        feed(discoveryResponse())
        feed(deviceInfoResponse())
        feed(dcfResponse())
    }

    /** `60 A2 00 09 | 92 A6 "DS11_1" 00` */
    private fun discoveryResponse() = byteArrayOf(
        0x60, 0xA2.toByte(), 0x00, 0x09,
        0x92.toByte(), 0xA6.toByte(), 0x44, 0x53, 0x31, 0x31, 0x5F, 0x31, 0x00,
    )

    /** `60 A0 00 05 | 93 A1 "A" 01 02` */
    private fun deviceInfoResponse() = byteArrayOf(
        0x60, 0xA0.toByte(), 0x00, 0x05,
        0x93.toByte(), 0xA1.toByte(), 0x41, 0x01, 0x02,
    )

    /** `60 A3 00 03 | 92 02 00` */
    private fun dcfResponse() = byteArrayOf(
        0x60, 0xA3.toByte(), 0x00, 0x03,
        0x92.toByte(), 0x02, 0x00,
    )

    /**
     * `60 A4 00 0C | 98 电压 电流 转速 电机温 相电流 MOS温 故障 档位`
     *
     * 默认 48V / 25A / 3200rpm / 52℃ / 250A / 45℃ / 故障 5 / 档位 3。
     */
    private fun monitorResponse(
        voltage: Int = 48,
        current: Int = 25,
        rpm: Int = 3200,
        motorTemp: Int = 52,
        phaseCurrent: Int = 250,
        mosTemp: Int = 45,
        fault: Int = 5,
        gear: Int = 3,
    ): ByteArray {
        val body = mutableListOf<Byte>(0x98.toByte())
        body += int(voltage)
        body += int(current)
        body += int(rpm)
        body += int(motorTemp)
        body += int(phaseCurrent)
        body += int(mosTemp)
        body += int(fault)
        body += int(gear)
        val payload = body.toByteArray()
        return byteArrayOf(
            0x60, 0xA4.toByte(),
            ((payload.size ushr 8) and 0xFF).toByte(),
            (payload.size and 0xFF).toByte(),
        ) + payload
    }

    /** 按值域挑最短的 MessagePack 整数编码。 */
    private fun int(value: Int): List<Byte> = when {
        value in 0..0x7F -> listOf(value.toByte())
        value in -32..-1 -> listOf((value and 0xFF).toByte())
        value in 0..0xFF -> listOf(0xCC.toByte(), value.toByte())
        value in 0..0xFFFF -> listOf(0xCD.toByte(), (value ushr 8).toByte(), (value and 0xFF).toByte())
        else -> listOf(
            0xCE.toByte(),
            (value ushr 24).toByte(),
            ((value ushr 16) and 0xFF).toByte(),
            ((value ushr 8) and 0xFF).toByte(),
            (value and 0xFF).toByte(),
        )
    }

    private fun hex(data: ByteArray) =
        data.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
}
