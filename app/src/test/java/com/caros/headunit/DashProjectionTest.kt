package com.caros.headunit

import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionCommand
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionMode
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionState
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 锁定 `0x23:0x71` 开屏帧的字节布局。
 *
 * 这组断言的意义不在于「enum 有几个字段」，而在于：投屏页点开始时会真的把这几帧发到车上。
 * 一旦有人改错模式位或索引位，车机会收下这条指令但什么也不做（不报错、不应答之外没别的信号），
 * 现场表现为「帧数在涨、车机黑屏」，极难反查。所以在这里钉死。
 */
class DashProjectionTest {

    @Test
    fun `标准模式是索引 0 加单字节 01`() {
        val cmd = NinebotTFTProjectionCommand.Start(NinebotTFTProjectionMode.SIMPLE_NAVI)
        assertEquals(0x00, cmd.indexByte)
        assertArrayEquals(byteArrayOf(0x01), cmd.payloadBytes)
        assertTrue("开屏必须等应答，否则不知道仪表收没收到", cmd.expectsAck)
    }

    @Test
    fun `兼容模式是索引 0 加单字节 02`() {
        val cmd = NinebotTFTProjectionCommand.Start(NinebotTFTProjectionMode.MAP_NAVI)
        assertEquals(0x00, cmd.indexByte)
        assertArrayEquals(byteArrayOf(0x02), cmd.payloadBytes)
    }

    @Test
    fun `退屏是索引 0 加全零`() {
        val cmd = NinebotTFTProjectionCommand.Stop
        assertEquals(0x00, cmd.indexByte)
        assertArrayEquals(byteArrayOf(0x00), cmd.payloadBytes)
        assertTrue(cmd.expectsAck)
    }

    @Test
    fun `探活应答与退屏确认不占开屏索引`() {
        // 这两帧是仪表主动来问的应答，索引不同：0x30 / 0xFF。
        // 若误用 0x00 会变成又发一次「开屏/退屏」，把车机切来切去。
        assertEquals(0x30, NinebotTFTProjectionCommand.KeepaliveReply.indexByte)
        assertArrayEquals(byteArrayOf(0x01), NinebotTFTProjectionCommand.KeepaliveReply.payloadBytes)
        assertFalse(NinebotTFTProjectionCommand.KeepaliveReply.expectsAck)

        assertEquals(0xFF, NinebotTFTProjectionCommand.ExitAck.indexByte)
        assertEquals(0, NinebotTFTProjectionCommand.ExitAck.payloadBytes.size)
        assertFalse(NinebotTFTProjectionCommand.ExitAck.expectsAck)
    }

    @Test
    fun `默认模式是标准投屏`() {
        // 上游把 SIMPLE_NAVI 定为默认；兼容模式是给个别固件的退路。
        assertEquals(NinebotTFTProjectionMode.SIMPLE_NAVI, NinebotTFTProjectionMode.fromRaw(null))
        assertEquals(NinebotTFTProjectionMode.MAP_NAVI, NinebotTFTProjectionMode.fromRaw("map_navi"))
    }

    @Test
    fun `只有开屏与启动中算占用通道`() {
        // 这个判据决定退屏时要不要真的发字节：Idle 状态下发 Stop 是多余的，
        // 而 Starting 状态下必须发（指令还在队列里，得撤掉）。
        assertFalse(NinebotTFTProjectionState.Idle.isActiveOrStarting)
        assertTrue(NinebotTFTProjectionState.Starting(NinebotTFTProjectionMode.SIMPLE_NAVI, 1, 3).isActiveOrStarting)
        assertTrue(NinebotTFTProjectionState.Active(NinebotTFTProjectionMode.SIMPLE_NAVI, 0).isActiveOrStarting)
        assertFalse(NinebotTFTProjectionState.DashboardExited.isActiveOrStarting)
        assertFalse(NinebotTFTProjectionState.Stopping.isActiveOrStarting)
    }

    @Test
    fun `每种状态都有能看懂的中文，不会在页面上留空行`() {
        val states = listOf(
            NinebotTFTProjectionState.Idle,
            NinebotTFTProjectionState.Starting(NinebotTFTProjectionMode.SIMPLE_NAVI, 2, 3),
            NinebotTFTProjectionState.Active(NinebotTFTProjectionMode.SIMPLE_NAVI, 0),
            NinebotTFTProjectionState.Active(NinebotTFTProjectionMode.SIMPLE_NAVI, 5),
            NinebotTFTProjectionState.Stopping,
            NinebotTFTProjectionState.DashboardExited,
            NinebotTFTProjectionState.NoAckFallback("仪表没应答"),
        )
        states.forEach { st ->
            val text = st.statusText
            assertTrue("状态 $st 的文案是空的", text.isNotBlank())
            assertTrue("状态 $st 的文案里混进了英文枚举名：$text", !text.contains("Companion"))
        }
    }
}
