// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.controller

import com.zyfzsi.ninebotdash.core.vehicle.BrandMatcher
import com.zyfzsi.ninebotdash.core.vehicle.ProtocolFamily
import com.zyfzsi.ninebotdash.core.vehicle.VehicleBrandCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 控制器型号识别。
 *
 * 广播名猜错不会「连不上」那么简单：它会让人在错误的协议下等十几秒，
 * 然后看到一个「连上但没数据」。所以每条规则都要知道它**不该**匹配什么。
 */
class ControllerCatalogTest {

    @Test
    fun `凌博的常见广播名能认出来`() {
        listOf("LBMC123456", "LBMC", "LB-72", "LB_5", "LingBo-01", "lingbo").forEach { name ->
            assertEquals(name, ControllerProtocol.LINGBO, ControllerCatalog.match(name)?.protocol)
        }
    }

    @Test
    fun `甲胄的常见广播名能认出来`() {
        listOf("JZ-01", "JZ01", "JiaZhou", "DS11_1", "DS15", "E300 Pro Max", "E260max", "JZ-E300").forEach { name ->
            assertEquals(name, ControllerProtocol.JIAZHOU, ControllerCatalog.match(name)?.protocol)
        }
    }

    @Test
    fun `不相干的名字不会被认成控制器`() {
        // 耳机、手环、九号车架号都不该命中
        listOf("AirPods Pro", "Mi Band 7", "Ninebot", "", "E", "LBK-1").forEach { name ->
            assertNull("不该把 $name 认成控制器", ControllerCatalog.match(name))
        }
    }

    @Test
    fun `空名字不匹配`() {
        assertNull(ControllerCatalog.match(null))
        assertNull(ControllerCatalog.match("   "))
    }

    @Test
    fun `凌博走固定服务 甲胄走全服务探测`() {
        assertEquals("FFF0", ControllerCatalog.LINGBO.serviceShort)
        assertEquals(
            "0000FFF0-0000-1000-8000-00805F9B34FB",
            ControllerCatalog.LINGBO.serviceUuid(),
        )
        assertNull("甲胄的桥接芯片不固定，只能全服务探测", ControllerCatalog.JIAZHOU.serviceUuid())
    }

    @Test
    fun `品牌目录里的控制器条目能被整车识别器认出来`() {
        // 设备列表走的还是 BrandMatcher，控制器必须在那条路上也能命中，
        // 否则列表里根本没有入口
        val match = BrandMatcher.match("LBMC20240001")
        assertEquals(VehicleBrandCatalog.LINGBO_CONTROLLER.id, match.brand.id)
        assertTrue(VehicleBrandCatalog.isController(match.brand.id))
        assertEquals(ProtocolFamily.CONTROLLER_READONLY, match.brand.primaryFamily)

        val jz = BrandMatcher.match("JZ-E300")
        assertEquals(VehicleBrandCatalog.JIAZHOU_CONTROLLER.id, jz.brand.id)
    }

    @Test
    fun `整车品牌不会被误判成控制器`() {
        assertFalse(VehicleBrandCatalog.isController(VehicleBrandCatalog.NINEBOT.id))
        assertFalse(VehicleBrandCatalog.isController(VehicleBrandCatalog.NIU.id))
        assertEquals(
            VehicleBrandCatalog.NINEBOT.id,
            BrandMatcher.match("NINEBOT_1234").brand.id,
        )
    }
}
