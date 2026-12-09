package com.caros.headunit

import com.caros.headunit.ui.cast.CastNetwork
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.concurrent.thread

/**
 * 投屏网络层。
 *
 * `probe` 那两个用例是真的收发 UDP：本地起一个 5013 服务端，一个回标准心跳、
 * 一个回垃圾数据，验证判据既能命中车机也不会被别的包骗到。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class CastNetworkTest {

    @Test
    fun subnetPrefixAcceptsValidAndRejectsJunk() {
        assertEquals("192.168.1", CastNetwork.subnetPrefix("192.168.1.37"))
        assertEquals("10.0.0", CastNetwork.subnetPrefix("10.0.0.5"))
        assertNull(CastNetwork.subnetPrefix(""))
        assertNull(CastNetwork.subnetPrefix("192.168.1"))
        assertNull(CastNetwork.subnetPrefix("192.168.1.999"))
        assertNull(CastNetwork.subnetPrefix("127.0.0.1"))
        assertNull(CastNetwork.subnetPrefix("0.0.0.0"))
        assertNull(CastNetwork.subnetPrefix("not-an-ip"))
    }

    @Test
    fun candidateHostsPutsPreferredFirstAndDedupes() {
        val list = CastNetwork.candidateHosts("192.168.1.37", "192.168.1.1")
        assertEquals("192.168.1.1", list.first())
        assertEquals(list.size, list.distinct().size)
        assertTrue(list.contains("192.168.169.1"))
        assertTrue(list.contains("192.168.49.1"))
    }

    @Test
    fun candidateHostsAddsLocalSubnetGatewayForUnknownSegments() {
        val list = CastNetwork.candidateHosts("192.168.31.22", "")
        assertTrue("本机在 192.168.31.x 时应补上 192.168.31.1", list.contains("192.168.31.1"))
    }

    @Test
    fun candidateHostsSurvivesNoWifi() {
        val list = CastNetwork.candidateHosts("", "")
        assertEquals(CastNetwork.KNOWN_GATEWAYS.size, list.size)
    }

    @Test
    fun hotspotNameDetection() {
        assertTrue(CastNetwork.looksLikeDashHotspot("Segway-Ninebot-1234"))
        assertTrue(CastNetwork.looksLikeDashHotspot("Ninebot_5inch"))
        assertTrue(CastNetwork.looksLikeDashHotspot("九号仪表"))
        assertFalse(CastNetwork.looksLikeDashHotspot("CMCC-8888"))
        assertFalse(CastNetwork.looksLikeDashHotspot("TP-LINK_2.4G"))
        assertFalse(CastNetwork.looksLikeDashHotspot(""))
    }

    @Test
    fun dashSubnetDetection() {
        assertTrue(CastNetwork.isDashSubnet("192.168.1.37"))
        assertTrue(CastNetwork.isDashSubnet("192.168.169.20"))
        assertTrue(CastNetwork.isDashSubnet("192.168.49.5"))
        assertFalse(CastNetwork.isDashSubnet("192.168.31.22"))
        assertFalse(CastNetwork.isDashSubnet(""))
    }

    @Test
    fun probeFindsDashboardThatRepliesHeartbeat() = runBlocking {
        val server = DatagramSocket(5013, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            runCatching {
                val buf = ByteArray(64)
                val req = DatagramPacket(buf, buf.size)
                server.receive(req)
                val reply = ByteArray(20)
                reply[0] = 0x85.toByte()
                reply[1] = 0xCC.toByte()
                reply[3] = 0x04
                server.send(DatagramPacket(reply, reply.size, req.address, req.port))
            }
        }
        try {
            val hits = CastNetwork.probe(listOf("127.0.0.1"), null, 1_500L)
            assertEquals(1, hits.size)
            assertEquals("127.0.0.1", hits[0].host)
            assertEquals(20, hits[0].bytes)
        } finally {
            worker.join(1_500)
            server.close()
        }
    }

    @Test
    fun probeIgnoresRepliesThatAreNotHeartbeat() = runBlocking {
        val server = DatagramSocket(5013, InetAddress.getByName("127.0.0.1"))
        val worker = thread(isDaemon = true) {
            runCatching {
                val buf = ByteArray(64)
                val req = DatagramPacket(buf, buf.size)
                server.receive(req)
                val junk = "hello-udp".toByteArray()
                server.send(DatagramPacket(junk, junk.size, req.address, req.port))
            }
        }
        try {
            val hits = CastNetwork.probe(listOf("127.0.0.1"), null, 700L)
            assertTrue("不是 85 CC 开头的回包不能算车机", hits.isEmpty())
        } finally {
            worker.join(1_500)
            server.close()
        }
    }
}
