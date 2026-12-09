package com.zyfzsi.ninebotdash.core

import com.zyfzsi.ninebotdash.core.vehicle.BrandMatcher
import com.zyfzsi.ninebotdash.core.vehicle.BrandSupport
import com.zyfzsi.ninebotdash.core.vehicle.ProtocolFamily
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattCodec
import com.zyfzsi.ninebotdash.core.vehicle.VehicleBrandCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 品牌识别与标准 GATT 解码。
 *
 * 这里守的是「别把别的牌子认错」和「读不到就说读不到」两件事。
 * 品牌名是启发式规则，所以正例、反例都要有：一个只写正例的匹配器，
 * 把规则改成 `startsWith("")` 也能全绿。
 */
class BrandMatcherTest {

    // ---- 九号：有硬证据才定案 ----

    @Test
    fun `九号 14 位车架号广播名识别为九号`() {
        val m = BrandMatcher.match("N2GSD123456789")
        assertEquals("ninebot", m.brand.id)
        assertEquals(80, m.confidence)
        assertEquals(BrandSupport.FULL, m.brand.support)
    }

    @Test
    fun `广播带 NUS 服务时即使名字为空也算九号`() {
        val m = BrandMatcher.match(
            name = "",
            serviceUuids = listOf("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),
        )
        assertEquals("ninebot", m.brand.id)
        assertEquals(95, m.confidence)
    }

    @Test
    fun `九号的 14 位 SN 不会被别的前缀规则抢走`() {
        // 就算车架号刚好以 NIU 开头，只要有九号证据就必须判九号
        val m = BrandMatcher.match("NIU1234567890AB", ninebotEvidence = true)
        assertEquals("ninebot", m.brand.id)
        assertEquals(100, m.confidence)
    }

    @Test
    fun `13 位名字不是九号 SN`() {
        val m = BrandMatcher.match("ABCDEF1234567")
        assertFalse(m.recognized)
    }

    // ---- 其他品牌：前缀启发式 ----

    @Test
    fun `小牛的各种广播名写法`() {
        listOf("NIU-2A3F", "Niu_88C1", "NIU", "niu1234", "NQi-GT", "UQi-2024").forEach {
            assertEquals("小牛没认出来：$it", "niu", BrandMatcher.match(it).brand.id)
        }
    }

    @Test
    fun `雅迪 爱玛 绿源 台铃 首驱 极核`() {
        val cases = mapOf(
            "Yadea-1234" to "yadea",
            "YD-88C1" to "yadea",
            "AIMA-8823" to "aima",
            "AM_2024" to "aima",
            "Luyuan-01" to "luyuan",
            "LY-7788" to "luyuan",
            "Tailg-99" to "tailg",
            "TL_0012" to "tailg",
            "SHOUQU-X" to "shouqu",
            "SQ-2233" to "shouqu",
            "ZEEHO-AE8" to "zeeho",
            "AE4i" to "zeeho",
        )
        cases.forEach { (name, brandId) ->
            assertEquals("$name 应识别为 $brandId", brandId, BrandMatcher.match(name).brand.id)
        }
    }

    @Test
    fun `极核的能力是部分支持而不是完整遥测`() {
        val zeeho = VehicleBrandCatalog.ZEEHO
        assertEquals(BrandSupport.PARTIAL, zeeho.support)
        assertTrue(zeeho.families.contains(ProtocolFamily.ZEEHO_PXC))
        // 没有 PXC 就不该有任何品牌被标成完整支持
        assertEquals(
            listOf("ninebot"),
            VehicleBrandCatalog.ALL.filter { it.support == BrandSupport.FULL }.map { it.id },
        )
    }

    // ---- 反例：不能把日常设备认成电动车 ----

    @Test
    fun `耳机和手环不会被当成车`() {
        listOf("WH-1000XM4", "Mi Band 7", "AirPods Pro", "JBL Flip 5").forEach {
            val m = BrandMatcher.match(it)
            assertFalse("$it 不该进列表", BrandMatcher.isWorthShowing(m))
        }
    }

    @Test
    fun `车牌形状的名字不会被误判成雅迪`() {
        // YD 后面必须跟分隔符再加编号，YD12345 这种裸串不匹配前缀规则
        val m = BrandMatcher.match("YD12345")
        assertFalse(m.recognized)
    }

    @Test
    fun `暴露标准轮速服务的未知设备仍然显示`() {
        val m = BrandMatcher.match(
            name = "Unknown-01",
            serviceUuids = listOf("00001816-0000-1000-8000-00805F9B34FB"),
        )
        assertFalse(m.recognized)
        assertEquals(45, m.confidence)
        assertTrue("暴露标准服务的设备应可尝试读取", BrandMatcher.isWorthShowing(m))
    }

    @Test
    fun `UUID 短写与补全`() {
        assertEquals("180F", BrandMatcher.shortUuid("0000180F-0000-1000-8000-00805F9B34FB"))
        assertEquals("180F", BrandMatcher.shortUuid("180F"))
        assertEquals(
            "0000180F00001000800000805F9B34FB",
            BrandMatcher.normalizeUuid("180F"),
        )
        assertEquals(
            "0000181600001000800000805F9B34FB",
            BrandMatcher.normalizeUuid("00001816"),
        )
    }

    // ---- 标准 GATT 解码 ----

    @Test
    fun `电量只接受 0 到 100`() {
        assertEquals(87, StandardGattCodec.decodeBatteryPercent(byteArrayOf(87)))
        assertNull(StandardGattCodec.decodeBatteryPercent(byteArrayOf(101.toByte())))
        assertNull(StandardGattCodec.decodeBatteryPercent(ByteArray(0)))
        assertNull(StandardGattCodec.decodeBatteryPercent(null))
    }

    @Test
    fun `设备信息字符串去掉尾部零`() {
        val bytes = "M5100\u0000\u0000".toByteArray(Charsets.UTF_8)
        assertEquals("M5100", StandardGattCodec.decodeUtf8(bytes))
        assertNull(StandardGattCodec.decodeUtf8(ByteArray(0)))
    }

    @Test
    fun `CSC 帧解析出累计转数与事件时间`() {
        // flags=0x01（有轮速）, revs=0x000004D2=1234, time=0x0400=1024
        val frame = byteArrayOf(
            0x01,
            0xD2.toByte(), 0x04, 0x00, 0x00,
            0x00, 0x04,
        )
        val s = StandardGattCodec.decodeCsc(frame)
        assertNotNull(s)
        assertEquals(1234L, s!!.wheelRevolutions)
        assertEquals(1024, s.wheelEventTime1024)
    }

    @Test
    fun `CSC 没有轮速位时返回 null`() {
        // 只有曲柄数据（bit1），算不出车速
        val frame = byteArrayOf(0x02, 0x01, 0x00, 0x00, 0x04)
        assertNull(StandardGattCodec.decodeCsc(frame))
    }

    @Test
    fun `轮速差换算成公里每小时`() {
        // 1 秒转 1 圈，轮周长 1.26 m ≈ 4.5 km/h
        val a = StandardGattCodec.CscSample(100, 0)
        val b = StandardGattCodec.CscSample(101, 1024)
        val kmh = StandardGattCodec.speedKmh(a, b, 1.26)
        assertNotNull(kmh)
        assertTrue("约 4.5 km/h，实际 $kmh", kmh!! > 4.4 && kmh < 4.6)
    }

    @Test
    fun `事件时间回绕不会算出荒唐速度`() {
        // 65024 → 512 是 16 位回绕，实际经过 1024 tick = 1 秒
        val a = StandardGattCodec.CscSample(500, 65024)
        val b = StandardGattCodec.CscSample(501, 512)
        val kmh = StandardGattCodec.speedKmh(a, b, 1.26)
        assertNotNull(kmh)
        assertTrue(kmh!! in 4.4..4.6)
    }

    @Test
    fun `时间差为零时返回 null 而不是无穷大`() {
        val a = StandardGattCodec.CscSample(10, 300)
        val b = StandardGattCodec.CscSample(11, 300)
        assertNull(StandardGattCodec.speedKmh(a, b, 1.26))
    }

    @Test
    fun `转数回退按无符号处理 不会出现负速度`() {
        val a = StandardGattCodec.CscSample(0xFFFFFFFFL, 0)
        val b = StandardGattCodec.CscSample(0L, 1024)
        // 回绕差值是 1 圈，应算出正常速度而不是负数
        val kmh = StandardGattCodec.speedKmh(a, b, 1.26)
        assertNotNull(kmh)
        assertTrue(kmh!! > 0)
    }
}
