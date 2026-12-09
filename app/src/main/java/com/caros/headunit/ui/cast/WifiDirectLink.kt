package com.caros.headunit.ui.cast

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/** 搜索到的 Wi-Fi Direct 设备。 */
data class P2pPeer(
    val name: String,
    val address: String,
    /** 名字像不像车机（含 Ninebot / Segway / 九号）。像的排前面。 */
    val isLikelyDash: Boolean,
)

/** 直连建立后的结果：车机地址 + 该走哪个网络。 */
data class P2pLink(
    val groupOwnerIp: String,
    val network: Network?,
    val peerName: String,
)

/**
 * 九号车机的 Wi-Fi Direct 通道。
 *
 * 为什么需要它：车机自己开热点（AP）是给 iOS 用的，iOS 没有 P2P 公开 API。
 * 但 Android 上九号出行走的是直连 —— 设备之间自己协商建组，**不需要知道任何密码**。
 * 这也解释了为什么从没连过那个热点，手机里自然也没有它的凭据。
 *
 * 用系统标准 API，不依赖任何私有接口：
 * `discoverPeers` 找人 → `connect` 建组（车机当组长）→ `requestConnectionInfo`
 * 拿组长地址当车机 IP → 找到 `p2p*` 网络把 UDP socket 绑上去。
 *
 * 已知风险：各家 ROM 的 P2P 实现差异较大（尤其小米/华为），
 * 以及九号 5 寸车机是否真的做 P2P 组长，只能在真车上验证。
 */
class WifiDirectLink(private val ctx: Context) {

    private val manager: WifiP2pManager? =
        ctx.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager

    private var channel: WifiP2pManager.Channel? = null
    private val handler = Handler(Looper.getMainLooper())

    val available: Boolean get() = manager != null

    private fun ensureChannel(): WifiP2pManager.Channel? {
        channel?.let { return it }
        val m = manager ?: return null
        val ch = runCatching { m.initialize(ctx, Looper.getMainLooper(), null) }.getOrNull()
        channel = ch
        return ch
    }

    // ── 搜索 ──────────────────────────────────────────────────────────────

    /**
     * 搜索周围可直连的设备。
     *
     * 会一直收集到超时，但一旦发现名字像车机的设备就提前返回 ——
     * 现场没人愿意站着等满 10 秒。
     */
    suspend fun discover(timeoutMs: Long = 10_000L): List<P2pPeer> = withContext(Dispatchers.Main) {
        val m = manager ?: return@withContext emptyList()
        val ch = ensureChannel() ?: return@withContext emptyList()

        suspendCancellableCoroutine { cont ->
            val found = LinkedHashMap<String, P2pPeer>()
            var done = false

            fun finish() {
                if (done) return
                done = true
                if (cont.isActive) {
                    cont.resume(found.values.sortedByDescending { it.isLikelyDash })
                }
            }

            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION) return
                    runCatching {
                        m.requestPeers(ch) { peers ->
                            peers?.deviceList?.forEach { d ->
                                val name = d.deviceName?.trim().orEmpty()
                                if (name.isNotEmpty()) {
                                    found[d.deviceAddress] = P2pPeer(
                                        name = name,
                                        address = d.deviceAddress,
                                        isLikelyDash = CastNetwork.looksLikeDashHotspot(name),
                                    )
                                }
                            }
                            if (found.values.any { it.isLikelyDash }) finish()
                        }
                    }
                }
            }

            register(
                receiver,
                IntentFilter().apply {
                    addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                },
            )

            m.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = Unit
                override fun onFailure(reason: Int) {
                    unregister(receiver)
                    if (cont.isActive) cont.resume(emptyList())
                }
            })

            handler.postDelayed({
                runCatching { m.stopPeerDiscovery(ch, null) }
                unregister(receiver)
                finish()
            }, timeoutMs)

            cont.invokeOnCancellation {
                runCatching { m.stopPeerDiscovery(ch, null) }
                unregister(receiver)
            }
        }
    }

    // ── 建组 ──────────────────────────────────────────────────────────────

    /**
     * 与指定设备建组。手机主动把组长让给车机（`groupOwnerIntent = 0`），
     * 这样车机仍是 192.168.x.1，和它自己开热点时的地址一致。
     *
     * `connect` 返回 ERROR 时有两条很常见的原因，都在这里处理掉：
     * 1. 上一次建组没清干净，系统里还留着一个僵尸 group —— 先 `removeGroup` 再连；
     * 2. 系统偶发拒绝（部分 ROM 在 STA 已连接时第一次必失败）—— 清组后自动重试一次。
     * 两次都失败才把原因交给用户看。
     */
    suspend fun connect(peer: P2pPeer, timeoutMs: Long = 30_000L): Result<P2pLink> =
        withContext(Dispatchers.Main) {
            val m = manager ?: return@withContext Result.failure(IllegalStateException("这台设备没有 Wi-Fi Direct"))
            val ch = ensureChannel() ?: return@withContext Result.failure(IllegalStateException("Wi-Fi Direct 初始化失败"))

            var lastError = "建组失败"
            for (attempt in 1..2) {
                // 每次连之前都清一下残留组；第一次失败后多等一会儿，给系统时间回收接口
                clearGroup(m, ch)
                delay(if (attempt == 1) 250L else 900L)

                val r = connectOnce(m, ch, peer, timeoutMs)
                if (r.isSuccess) return@withContext r
                lastError = r.exceptionOrNull()?.message ?: lastError
                // 只有「系统内部错误」值得重试；用户被选成组长、超时这些重试也一样
                if (!isRetryable(lastError)) return@withContext r
            }
            Result.failure(
                IllegalStateException(
                    "$lastError（已清组重试一次）。常见原因：手机还连着别的 Wi-Fi 且不支持共存，" +
                        "或上次的直连组没放开 —— 关掉 Wi-Fi 再打开后重试"
                )
            )
        }

    private suspend fun connectOnce(
        m: WifiP2pManager,
        ch: WifiP2pManager.Channel,
        peer: P2pPeer,
        timeoutMs: Long,
    ): Result<P2pLink> = withTimeoutOrNullSuspend(timeoutMs) {
        suspendCancellableCoroutine<Result<P2pLink>> { cont ->
            var done = false

            fun finish(r: Result<P2pLink>) {
                if (done) return
                done = true
                if (cont.isActive) cont.resume(r)
            }

            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action != WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION) return
                    runCatching {
                        m.requestConnectionInfo(ch) { info ->
                            if (info == null || !info.groupFormed) return@requestConnectionInfo
                            if (info.isGroupOwner) {
                                // 手机被选成组长：车机成了客户端，地址语义反了，不要硬投
                                finish(
                                    Result.failure(
                                        IllegalStateException(
                                            "手机被选为组长，车机没接管。请在系统 Wi-Fi 里关掉「Wi-Fi 直连」后重试"
                                        )
                                    )
                                )
                            } else {
                                val ip = info.groupOwnerAddress?.hostAddress
                                if (!ip.isNullOrBlank()) {
                                    finish(Result.success(P2pLink(ip, findP2pNetwork(), peer.name)))
                                }
                            }
                        }
                    }
                }
            }

            register(
                receiver,
                IntentFilter().apply {
                    addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
                    addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
                },
            )

            val config = WifiP2pConfig().apply {
                deviceAddress = peer.address
                // 0 = 最不愿意当组长，把 GO 让给车机
                groupOwnerIntent = 0
                wps.setup = WpsInfo.PBC
            }

            m.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = Unit
                override fun onFailure(reason: Int) {
                    unregister(receiver)
                    finish(Result.failure(IllegalStateException("建组失败：${reasonText(reason)}")))
                }
            })

            cont.invokeOnCancellation { unregister(receiver) }
        }
    } ?: Result.failure(
        IllegalStateException("30 秒内没建起直连。车机可能已退出投屏接收态，或它只能当热点、不做直连")
    )

    /** 清掉残留的直连组。没有组时这个调用本来就会失败，所以忽略结果。 */
    private fun clearGroup(m: WifiP2pManager, ch: WifiP2pManager.Channel) {
        runCatching { m.removeGroup(ch, null) }
    }

    /** 断开直连，不留下一个僵尸 group 让下次连不上。 */
    fun disconnect() {
        val m = manager ?: return
        val ch = channel ?: return
        runCatching { m.removeGroup(ch, null) }
    }

    // ── 内部 ──────────────────────────────────────────────────────────────

    /** 找出 P2P 那张网卡对应的 Network，投屏 socket 必须绑它，否则包会走默认路由。 */
    private fun findP2pNetwork(): Network? = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        cm.allNetworks.firstOrNull { n ->
            cm.getLinkProperties(n)?.interfaceName?.startsWith("p2p") == true
        }
    }.getOrNull()

    private fun register(receiver: BroadcastReceiver, filter: IntentFilter) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(receiver, filter)
            }
        }
    }

    private fun unregister(receiver: BroadcastReceiver) {
        runCatching { ctx.unregisterReceiver(receiver) }
    }

    private fun reasonText(reason: Int): String = reasonTextOf(reason)

    /** 局部超时：不让协程一直挂着，超时返回 null 由调用方给提示。 */
    private suspend fun <T> withTimeoutOrNullSuspend(ms: Long, block: suspend () -> T): T? =
        kotlinx.coroutines.withTimeoutOrNull(ms) { block() }

    companion object {
        /**
         * 只有「系统内部错误」值得清组重试 —— 它多半是残留 group 或系统偶发拒绝。
         * 不支持、被选成组长、超时这三种重试一百次也一样，直接报给用户。
         */
        internal fun isRetryable(message: String): Boolean =
            message.endsWith(reasonTextOf(WifiP2pManager.ERROR))

        /** 把系统错误码翻成人话。抽出来是为了能单测——现场看到的都是这几句。 */
        internal fun reasonTextOf(reason: Int): String = when (reason) {
            WifiP2pManager.P2P_UNSUPPORTED -> "这台手机不支持 Wi-Fi Direct"
            WifiP2pManager.BUSY -> "系统正忙，等几秒再试"
            WifiP2pManager.ERROR -> "系统内部错误"
            else -> "错误码 $reason"
        }
    }
}
