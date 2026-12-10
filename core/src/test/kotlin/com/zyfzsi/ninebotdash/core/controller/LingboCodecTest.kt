// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 凌博协议逐字节验证。
 *
 * 样例帧按协议的字段布局构造（标定 16 字节、实时 49 字节），
 * 断言的是「原始值 → 物理量」这一步换算对不对——这一步错了，
 * 屏幕上就会写着 720V 或者 0.15A，比不显示更误导人。
 */
class LingboCodecTest {

    // ---------------- 请求帧 ----------------

    @Test
    fun `标定与实时请求帧都是五字节且校验正确`() {
        val codec = LingboCodec()
        assertEquals(
            listOf(0xAA, 0x55, 0x02, 0x20, 0x21),
            codec.requestCalibration().map { it.toInt() and 0xFF },
        )
        assertEquals(
            listOf(0xAA, 0x55, 0x02, 0x22, 0x23),
            codec.requestRealtime().map { it.toInt() and 0xFF },
        )
    }

    // ---------------- 换算 ----------------

    @Test
    fun `未标定前实时帧必须丢弃`() {
        val codec = LingboCodec()
        assertFalse("没有分母就换算等于瞎算", codec.feed(realtimeFrame()))
        assertNull(codec.telemetry())
    }

    @Test
    fun `标定分母为 100 时电压电流按百分之一换算`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame(busCurrentDiv = 100, busVoltageDiv = 100))
        assertTrue(codec.isCalibrated)

        assertTrue(codec.feed(realtimeFrame()))
        val t = codec.telemetry()!!
        // 7200 / 100 = 72.0V；1500 / 100 = 15.0A
        assertEquals(72.0, t.voltageV!!, 0.001)
        assertEquals(15.0, t.busCurrentA!!, 0.001)
        assertEquals(1080.0, t.powerW!!, 0.5)
        assertEquals(600, t.rpm)
        assertEquals(45, t.controllerTempC)
        assertEquals(38, t.motorTempC)
        assertEquals(3, t.gear)
        // 2.00V 转把 → (2.00-0.85)/3.35 = 34%
        assertEquals(34, t.throttlePercent)
        assertEquals(0x00010004L, t.faultCode)
    }

    @Test
    fun `相电流由平方项开方得出`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame())
        codec.feed(realtimeFrame())
        // 帧里存的是 65536 = 256²
        assertEquals(256.0, codec.telemetry()!!.phaseCurrentA!!, 0.01)
    }

    @Test
    fun `故障位按位展开而不是编故障名`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame())
        codec.feed(realtimeFrame(fault = 0x00010004))
        // 0x00010004 = bit2 + bit16
        assertEquals(listOf(2, 16), codec.telemetry()!!.faultBits)
    }

    @Test
    fun `分母为 0 的标定帧作废`() {
        val codec = LingboCodec()
        assertTrue(codec.calibrationInfo == null)
        codec.feed(calibrationFrame(busCurrentDiv = 0))
        assertNull("除以 0 会得到无穷大电压", codec.calibrationInfo)
        assertFalse(codec.feed(realtimeFrame()))
    }

    @Test
    fun `标定分母不匹配车型时不给物理量`() {
        val codec = LingboCodec()
        // 分母 10：7200/10 = 720V，明显不是一台两轮车
        codec.feed(calibrationFrame(busCurrentDiv = 100, busVoltageDiv = 10))
        assertTrue(codec.feed(realtimeFrame()))
        val t = codec.telemetry()!!
        assertNull("720V 不该显示成电压", t.voltageV)
        assertTrue(t.notes.any { it.contains("超出合理区间") })
        // 原始值还留着，用户能拿去反馈
        assertEquals(7200L, t.rawCounts["电压原始值"])
    }

    // ---------------- 健壮性 ----------------

    @Test
    fun `校验错误整帧拒收`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame())
        val broken = realtimeFrame().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 0x5A).toByte() }
        assertFalse(codec.feed(broken))
        assertNull(codec.telemetry())
    }

    @Test
    fun `跨分片到达的帧能重组`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame())
        val frame = realtimeFrame()
        assertFalse("前 20 字节还缺数据", codec.feed(frame.copyOfRange(0, 20)))
        assertTrue(codec.feed(frame.copyOfRange(20, frame.size)))
        assertEquals(72.0, codec.telemetry()!!.voltageV!!, 0.001)
    }

    @Test
    fun `前导垃圾字节不影响帧同步`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame())
        val noisy = byteArrayOf(0x00, 0xFF.toByte(), 0xAA.toByte(), 0x01) + realtimeFrame()
        assertTrue(codec.feed(noisy))
        assertEquals(72.0, codec.telemetry()!!.voltageV!!, 0.001)
    }

    @Test
    fun `声明长度超上限的帧被丢弃且不会溢出`() {
        val codec = LingboCodec()
        val huge = byteArrayOf(0xAA.toByte(), 0x55, 0xF0.toByte(), 0x62, 0, 0, 0, 0)
        assertFalse(codec.feed(huge))
    }

    @Test
    fun `reset 之后必须重新标定`() {
        val codec = LingboCodec()
        codec.feed(calibrationFrame())
        codec.feed(realtimeFrame())
        assertNotNull(codec.telemetry())
        codec.reset()
        assertFalse(codec.isCalibrated)
        assertNull(codec.telemetry())
        assertFalse(codec.feed(realtimeFrame()))
    }

    // ---------------- 样例帧构造 ----------------

    /** `AA 55 0D 60 | 数据 | SUM8`，总长 16。 */
    private fun calibrationFrame(busCurrentDiv: Int = 100, busVoltageDiv: Int = 100): ByteArray {
        val f = ByteArray(16)
        f[0] = 0xAA.toByte()
        f[1] = 0x55
        f[2] = 13
        f[3] = 0x60
        putU16(f, 4, 1024)          // 相电流基准
        putU16(f, 6, 4096)          // 相电压基准
        putU16(f, 8, busCurrentDiv)
        putU16(f, 10, busVoltageDiv)
        f[12] = 0
        putU16(f, 13, 500)          // 扭矩上限
        f[15] = sum8(f, 15).toByte()
        return f
    }

    /** `AA 55 2E 62 | 数据 | SUM8`，总长 49。 */
    private fun realtimeFrame(
        rpm: Int = 600,
        rawVoltage: Int = 7200,
        rawCurrent: Int = 1500,
        controllerTemp: Int = 45,
        motorTemp: Int = 38,
        fault: Int = 0x00010004,
        throttleCentiVolts: Int = 200,
        gear: Int = 3,
    ): ByteArray {
        val f = ByteArray(49)
        f[0] = 0xAA.toByte()
        f[1] = 0x55
        f[2] = 46
        f[3] = 0x62
        putU16(f, 4, rpm)
        putU32(f, 6, 65536)         // 相电流平方 = 256²
        putU16(f, 10, rawVoltage)
        putU16(f, 12, rawCurrent)
        putU16(f, 14, controllerTemp)
        putU16(f, 16, motorTemp)
        putU32(f, 18, fault)
        putU16(f, 22, throttleCentiVolts)
        putU16(f, 24, 0x0004)
        f[26] = 0
        f[27] = (0xF0 or (gear and 0x0F)).toByte()
        f[48] = sum8(f, 48).toByte()
        return f
    }

    private fun putU16(dst: ByteArray, at: Int, value: Int) {
        dst[at] = (value and 0xFF).toByte()
        dst[at + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putU32(dst: ByteArray, at: Int, value: Int) {
        dst[at] = (value and 0xFF).toByte()
        dst[at + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[at + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[at + 3] = ((value ushr 24) and 0xFF).toByte()
    }

    private fun sum8(data: ByteArray, len: Int): Int {
        var sum = 0
        for (i in 0 until len) sum += data[i].toInt() and 0xFF
        return sum and 0xFF
    }
}
