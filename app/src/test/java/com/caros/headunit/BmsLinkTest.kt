package com.caros.headunit

import com.zyfzsi.ninebotdash.core.bms.BMSChecksum
import com.zyfzsi.ninebotdash.core.bms.BMSConfig
import com.zyfzsi.ninebotdash.core.bms.BMSKind
import com.zyfzsi.ninebotdash.core.bms.MockBMSBLETransport
import com.zyfzsi.ninebotdash.core.bms.SmartBMSBLEClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 验证「车机 → BLE → BMS 保护板 → 电量」这条链真的能通。
 *
 * 用 MockBMSBLETransport 冒充一块嘉佰达（JBD）保护板，按它的协议造一帧基本信息，
 * 看客户端能不能把 SOC 解出来。协议解析本身由 upstream 的 SmartBMSTest 覆盖，
 * 这里测的是 CarOS 这边接的客户端 + 配置 + 回调这一段有没有接错。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BmsLinkTest {

    /** JBD 0x03 基本信息帧（与 upstream 测试同一套构造方式）。 */
    private fun jbdBasicFrame(
        voltageCentiV: Int,
        currentRaw: Int,
        remainingRaw: Int,
        designRaw: Int,
        cycles: Int,
        soc: Int,
        cellCount: Int,
        tempsC: List<Double>,
    ): ByteArray {
        val payload = ByteArray(23 + tempsC.size * 2)
        putUInt16BE(payload, 0, voltageCentiV)
        putUInt16BE(payload, 2, currentRaw and 0xFFFF)
        putUInt16BE(payload, 4, remainingRaw)
        putUInt16BE(payload, 6, designRaw)
        putUInt16BE(payload, 8, cycles)
        payload[18] = 0x24
        payload[19] = soc.toByte()
        payload[20] = 0x03
        payload[21] = cellCount.toByte()
        payload[22] = tempsC.size.toByte()
        tempsC.forEachIndexed { i, t ->
            putUInt16BE(payload, 23 + i * 2, (t * 10.0 + 2731.0).roundToInt())
        }
        val head = byteArrayOf(0xDD.toByte(), 0x03, 0x00, payload.size.toByte())
        val body = head + payload
        val crc = BMSChecksum.jbdChecksum(body, 2, body.size)
        return body + byteArrayOf(((crc ushr 8) and 0xFF).toByte(), (crc and 0xFF).toByte(), 0x77)
    }

    private fun putUInt16BE(b: ByteArray, i: Int, v: Int) {
        b[i] = ((v ushr 8) and 0xFF).toByte()
        b[i + 1] = (v and 0xFF).toByte()
    }

    @Test
    fun jbdFrameEndsUpAsSocOnTheClient() {
        val transport = MockBMSBLETransport()
        val client = SmartBMSBLEClient(transport)

        val latch = CountDownLatch(1)
        var soc: Int? = null
        var voltage: Double? = null
        client.onTelemetryUpdated = { t ->
            if (t.socPercent != null) {
                soc = t.socPercent
                voltage = t.packVoltageVolts
                latch.countDown()
            }
        }

        client.connect(
            BMSConfig(
                enabled = true,
                kind = BMSKind.JBD,
                deviceNameHint = "JBD-SP04S010",
                preferredDeviceID = "AA:BB:CC:DD:EE:01",
            )
        )

        // 建链 → 握手 是在 client 自己的 worker 线程上推进的，给它一点时间
        var waited = 0
        while (transport.connectCount == 0 && waited < 3000) {
            Thread.sleep(20)
            waited += 20
        }
        assertTrue("客户端应当发起过一次连接", transport.connectCount >= 1)

        // 13S 48V 电池：48.1V、放电 5.2A、余量 6.4Ah / 设计 10Ah、61%、25℃
        transport.simulateNotification(
            jbdBasicFrame(
                voltageCentiV = 4810,
                currentRaw = (-52).let { if (it < 0) 0x10000 + it else it },
                remainingRaw = 640,
                designRaw = 1000,
                cycles = 27,
                soc = 61,
                cellCount = 13,
                tempsC = listOf(25.0, 26.0),
            )
        )

        assertTrue("应当在 3 秒内解出 SOC", latch.await(3, TimeUnit.SECONDS))
        assertEquals(61, soc)
        assertEquals(48.1, voltage ?: 0.0, 0.05)
        client.shutdown()
    }

    @Test
    fun autoDetectPicksJbdFromAdvertisedService() {
        // 广播 FF00/FF01 的通用 BMS 应当被认成嘉佰达/小象系，而不是别的
        val kind = com.zyfzsi.ninebotdash.core.bms.BMSDriverRegistry.inferKind(
            com.zyfzsi.ninebotdash.core.ble.BLEDiscoveredDevice(
                id = "AA:BB:CC:DD:EE:02",
                name = "JBD-SP04S010",
                rssi = -62,
                advertisesNUS = false,
                advertisedServiceUUIDs = listOf("FF00"),
            )
        )
        assertEquals(BMSKind.JBD, kind?.first)
    }
}
