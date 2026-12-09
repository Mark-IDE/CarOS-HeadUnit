package com.caros.headunit

import com.caros.headunit.ui.cast.DashKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 候选口令表。
 *
 * 这组断言钉的是**顺序和边界**：出厂值必须第一个试（命中率最高、最省时间），
 * 长度不合规的必须被丢掉（不然每次白等一个 8 秒超时），重复值必须只留一份。
 */
class DashKeysTest {

    @Test
    fun `出厂值排在第一`() {
        val list = DashKeys.build()
        assertEquals("12345678", list.first().value)
        assertEquals("出厂默认", list.first().note)
    }

    @Test
    fun `没有序列号也能出候选`() {
        val list = DashKeys.build(serial = null, mac = null)
        assertTrue(list.size >= 8)
        assertTrue(list.any { it.value == "12345678" })
        assertTrue(list.any { it.value == "88888888" })
    }

    @Test
    fun `车架号派生后八位`() {
        val list = DashKeys.build(serial = "DEMO0000ABCD5678")
        // 后 8 位是 ABCD5678，含字母也照试——很多固件直接截 SN 尾巴
        assertTrue(list.any { it.value == "ABCD5678" })
        assertTrue(list.any { it.note == "SN 后 8 位" })
    }

    @Test
    fun `序列号里的数字段被单独取出`() {
        // AB12345678CD 的纯数字段是 12345678，且与出厂值撞车，只能留一份
        val list = DashKeys.build(serial = "AB12345678CD")
        assertEquals(1, list.count { it.value == "12345678" })
    }

    @Test
    fun `MAC 派生大小写两份`() {
        val list = DashKeys.build(mac = "AA:BB:CC:DD:EE:FF:01:23")
        assertTrue(list.any { it.value == "eeff0123" })
        assertTrue(list.any { it.value == "EEFF0123" })
    }

    @Test
    fun `手填的排最前且去重`() {
        val list = DashKeys.build(
            serial = null,
            mac = null,
            extra = listOf("mypass1234", "12345678"),
        )
        assertEquals("mypass1234", list.first().value)
        // 手填里重复了出厂值，最终只能留一份
        assertEquals(1, list.count { it.value == "12345678" })
    }

    @Test
    fun `长度不合规的直接丢掉`() {
        val list = DashKeys.build(serial = null, mac = null, extra = listOf("123", "  ", "a".repeat(64)))
        assertFalse(list.any { it.value == "123" })
        assertFalse(list.any { it.value.length > 63 })
        assertTrue(list.all { it.value.length in 8..63 })
    }

    @Test
    fun `候选里没有空值`() {
        val list = DashKeys.build(serial = "SHORT", mac = "x")
        assertTrue(list.isNotEmpty())
        assertTrue(list.none { it.value.isBlank() })
    }
}
