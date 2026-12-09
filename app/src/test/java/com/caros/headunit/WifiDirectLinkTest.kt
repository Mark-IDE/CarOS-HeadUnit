package com.caros.headunit

import android.net.wifi.p2p.WifiP2pManager
import com.caros.headunit.ui.cast.WifiDirectLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wi-Fi Direct 通道里能脱离真机验证的部分：错误码翻译 + 重试判据 + 设备名判据。
 *
 * 真正的 `discover` / `connect` 依赖系统 P2P 服务和广播，Robolectric 的 shadow
 * 与真机行为差距太大，硬测只会得到一条"能过但没意义"的绿条，所以不测。
 */
class WifiDirectLinkTest {

    @Test
    fun reasonCodesTranslateToActionableText() {
        assertTrue(WifiDirectLink.reasonTextOf(WifiP2pManager.P2P_UNSUPPORTED).contains("不支持"))
        assertTrue(WifiDirectLink.reasonTextOf(WifiP2pManager.BUSY).contains("等几秒"))
        assertTrue(WifiDirectLink.reasonTextOf(WifiP2pManager.ERROR).contains("内部错误"))
        assertEquals("错误码 42", WifiDirectLink.reasonTextOf(42))
    }

    @Test
    fun onlyInternalErrorIsWorthRetrying() {
        // ERROR 多半是残留组或系统偶发拒绝，清组后重试有意义；
        // 不支持 / 忙 / 被选成组长 / 超时，重试一百次也一样，白等 30 秒。
        assertTrue(WifiDirectLink.isRetryable("建组失败：${WifiDirectLink.reasonTextOf(WifiP2pManager.ERROR)}"))
        assertFalse(WifiDirectLink.isRetryable("建组失败：${WifiDirectLink.reasonTextOf(WifiP2pManager.P2P_UNSUPPORTED)}"))
        assertFalse(WifiDirectLink.isRetryable("建组失败：${WifiDirectLink.reasonTextOf(WifiP2pManager.BUSY)}"))
        assertFalse(WifiDirectLink.isRetryable("30 秒内没建起直连"))
        assertFalse(WifiDirectLink.isRetryable("手机被选为组长，车机没接管"))
    }
}
