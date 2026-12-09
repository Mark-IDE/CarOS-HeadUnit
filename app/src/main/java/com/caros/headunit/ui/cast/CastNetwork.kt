package com.caros.headunit.ui.cast

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.PatternMatcher
import com.zyfzsi.ninebotdash.core.stream.NinebotPacketizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import kotlin.coroutines.resume

/** 手机当前的无线状态。 */
data class WifiStatus(
    /** 已去引号的 SSID；空字符串表示读不到（权限不足、定位关闭或没连 Wi-Fi）。 */
    val ssid: String = "",
    /** 本机在 Wi-Fi 上的 IPv4；空字符串表示没连。 */
    val localIp: String = "",
) {
    val connected: Boolean get() = localIp.isNotBlank()

    /** SSID 像不像九号车机热点。 */
    val looksLikeDash: Boolean get() = CastNetwork.looksLikeDashHotspot(ssid)

    /** 本机是否已经和车机在同一网段——真正决定能不能投的是这个。 */
    val inDashSubnet: Boolean get() = CastNetwork.isDashSubnet(localIp)
}

/**
 * 扫到的一个热点。
 * [maybeDash] 只是「名字像车机」，不是判定 —— 有些固件直接拿 SN 当 SSID，靠名字认不出来。
 */
data class NearbyWifi(val ssid: String, val level: Int, val maybeDash: Boolean)

/** 探测命中：谁回了心跳、多久、回了多少字节。 */
data class ProbeHit(val host: String, val rttMs: Long, val bytes: Int)

/**
 * 投屏链路的网络侧：找车机、连车机、判断连对没有。
 *
 * 为什么需要这一层：九号 TFT 仪表是 AP（自己开热点），手机当 STA 连上去。
 * 密码既不走 BLE（`0x23:0x71` 开屏指令的 payload 只有 1 字节模式位，没有 SSID/密码字段），
 * 也没在广播里暴露，所以只能靠「系统已保存的凭据」或「用户手动输入」。
 *
 * 这里的策略是**不猜密码**：优先拉起系统原生的 Wi-Fi 选择器（`setSsidPattern`），
 * 已保存的网络系统直接连，没保存的由系统弹输入框——密码校验交给系统，我们不存明文。
 */
object CastNetwork {

    /** 已知的车机网关（来自上游 NinebotDash 与 SingleCast 两处独立实现）。 */
    val KNOWN_GATEWAYS = listOf("192.168.1.1", "192.168.169.1", "192.168.49.1")

    /** 车机热点常见的 SSID 前缀。 */
    val HOTSPOT_PREFIXES = listOf("Segway-Ninebot", "Ninebot", "九号")

    private var activeCallback: ConnectivityManager.NetworkCallback? = null
    private var activeLink: HotspotLink? = null

    // ── 读状态 ────────────────────────────────────────────────────────────

    fun status(ctx: Context): WifiStatus = WifiStatus(
        ssid = readSsid(ctx),
        localIp = localIpv4() ?: "",
    )

    /**
     * 读当前 SSID。Android 10+ 必须走 `NetworkCapabilities.transportInfo`，
     * 且需要位置权限 + 系统定位开关；读不到时返回空串而不是 `"<unknown ssid>"`。
     */
    private fun readSsid(ctx: Context): String {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return ""
        val net = cm.activeNetwork ?: return ""
        val caps = cm.getNetworkCapabilities(net) ?: return ""
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return ""

        val info: WifiInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            caps.transportInfo as? WifiInfo
        } else {
            @Suppress("DEPRECATION")
            (ctx.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.connectionInfo
        }
        val raw = info?.ssid?.trim('"') ?: return ""
        return if (raw == "<unknown ssid>" || raw.isEmpty() || raw == "0x") "" else raw
    }

    /** 本机 Wi-Fi 的 IPv4，只认私有网段，避免把蜂窝的 10.x 当成车机网段。 */
    fun localIpv4(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .asSequence()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .mapNotNull { it as? java.net.Inet4Address }
            .mapNotNull { it.hostAddress }
            .firstOrNull { addr ->
                !addr.startsWith("127.") && addr != "0.0.0.0" &&
                    (addr.startsWith("192.168.") ||
                        addr.startsWith("10.") ||
                        is172Private(addr))
            }
    }.getOrNull()

    private fun is172Private(addr: String): Boolean {
        val parts = addr.split('.')
        if (parts.size != 4) return false
        val second = parts[1].toIntOrNull() ?: return false
        return parts[0] == "172" && second in 16..31
    }

    /** `192.168.1.37` → `192.168.1`；非法地址返回 null。 */
    fun subnetPrefix(ip: String): String? {
        val parts = ip.trim().split('.')
        if (parts.size != 4) return null
        if (parts.any { p -> p.toIntOrNull()?.let { it in 0..255 } != true }) return null
        if (parts[0] == "127" || parts[0] == "0") return null
        return "${parts[0]}.${parts[1]}.${parts[2]}"
    }

    fun looksLikeDashHotspot(ssid: String): Boolean {
        if (ssid.isBlank()) return false
        return HOTSPOT_PREFIXES.any { ssid.contains(it, ignoreCase = true) }
    }

    /** 本机 IP 是否落在车机常用的三个网段里。 */
    fun isDashSubnet(ip: String): Boolean {
        val prefix = subnetPrefix(ip) ?: return false
        return KNOWN_GATEWAYS.any { it.startsWith("$prefix.") }
    }

    /**
     * 探测候选地址：用户填的、三个已知网关、本机网段的 .1。
     * 顺序即优先级，探测结果会按延迟重排。
     */
    fun candidateHosts(localIp: String, preferredIp: String): List<String> {
        val out = LinkedHashSet<String>()
        preferredIp.trim().takeIf { it.isNotBlank() }?.let { out += it }
        out += KNOWN_GATEWAYS
        subnetPrefix(localIp)?.let { out += "$it.1" }
        return out.toList()
    }

    // ── 探测 ──────────────────────────────────────────────────────────────

    /**
     * 向候选地址发 20 字节心跳（UDP 5013），谁回 `85 CC` 开头就是车机。
     *
     * 用的是协议栈里同一份心跳构造，不是手搓的近似包：车机只认这个格式。
     * 并行发、统一收，1.4 秒内出结果。
     */
    suspend fun probe(
        hosts: List<String>,
        network: Network? = null,
        timeoutMs: Long = 1400L,
    ): List<ProbeHit> = withContext(Dispatchers.IO) {
        val targets = hosts.distinct().filter { it.isNotBlank() }
        if (targets.isEmpty()) return@withContext emptyList()

        val hits = LinkedHashMap<String, ProbeHit>()
        val socket = DatagramSocket()
        runCatching { socket.soTimeout = 150 }
        network?.let { n -> runCatching { n.bindSocket(socket) } }

        try {
            val probe = NinebotPacketizer.makeHeartbeat(1L)
            val startedAt = System.nanoTime()

            for (host in targets) {
                runCatching {
                    socket.send(DatagramPacket(probe, probe.size, InetAddress.getByName(host), 5013))
                }
            }

            val buf = ByteArray(128)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline && hits.size < targets.size) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val data = packet.data.copyOf(packet.length)
                if (data.size >= 2 && data[0] == 0x85.toByte() && data[1] == 0xCC.toByte()) {
                    val host = packet.address?.hostAddress ?: continue
                    if (host !in hits) {
                        hits[host] = ProbeHit(
                            host = host,
                            rttMs = (System.nanoTime() - startedAt) / 1_000_000L,
                            bytes = data.size,
                        )
                    }
                }
            }
        } finally {
            runCatching { socket.close() }
        }
        hits.values.sortedBy { it.rttMs }
    }

    // ── 连热点 ────────────────────────────────────────────────────────────

    /** 用系统 Wi-Fi 选择器连车机热点，密码由系统处理。 */
    suspend fun joinViaPicker(ctx: Context, ssidPrefix: String): Result<HotspotLink> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IllegalStateException("Android 10 以下没有应用内选网接口，请到系统 Wi-Fi 设置里手动连接"))
        }
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsidPattern(PatternMatcher(ssidPrefix, PatternMatcher.PATTERN_PREFIX))
            .build()
        return request(ctx, specifier, ssidPrefix)
    }

    /**
     * 连一个**完整名字**已知的热点。
     *
     * 和 [joinViaPicker] 的区别：前缀匹配漏得掉「名字不带 Ninebot」的固件（有些车机直接拿 SN 当 SSID）。
     * 从扫描列表里点选就是用这个 —— 名字是确定的，系统只管弹密码框或直接用已存凭据。
     */
    suspend fun joinBySsid(ctx: Context, ssid: String): Result<HotspotLink> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IllegalStateException("Android 10 以下没有应用内选网接口，请到系统 Wi-Fi 设置里手动连接"))
        }
        if (ssid.isBlank()) return Result.failure(IllegalArgumentException("热点名为空"))
        val specifier = WifiNetworkSpecifier.Builder().setSsid(ssid).build()
        return request(ctx, specifier, ssid)
    }

    // ── 看附近有什么热点 ──────────────────────────────────────────────────

    /**
     * 扫一圈附近的 Wi-Fi，把像车机的排前面。
     *
     * 这一条是排障用的：连不上时最先要确认的不是密码，而是**车机到底开没开热点**。
     * 车机只有在投屏接收态才开 AP，退回主界面就关；列表里没有它，再怎么输密码都没用。
     *
     * 注意 Android 10+ 拿扫描结果需要位置权限**且系统定位开关是开的**，
     * 关着的话系统会返回空列表而不是报错 —— 所以这里把「扫到 0 个」单独当成一种结果，
     * 由调用方提示去开定位，而不是让用户以为附近真的没热点。
     */
    suspend fun scanNearby(ctx: Context, timeoutMs: Long = 6_000L): Result<List<NearbyWifi>> {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return Result.failure(IllegalStateException("取不到 Wi-Fi 服务"))

        val results = withContext(Dispatchers.Default) {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<List<NearbyWifi>?> { cont ->
                    val receiver = object : android.content.BroadcastReceiver() {
                        override fun onReceive(c: Context, intent: Intent) {
                            if (intent.action != WifiManager.SCAN_RESULTS_AVAILABLE_ACTION) return
                            runCatching { ctx.unregisterReceiver(this) }
                            if (cont.isActive) cont.resume(readScanResults(wm))
                        }
                    }
                    val ok = runCatching {
                        ctx.registerReceiver(
                            receiver,
                            android.content.IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                        )
                    }.isSuccess
                    if (!ok) {
                        if (cont.isActive) cont.resume(emptyList())
                        return@suspendCancellableCoroutine
                    }
                    // startScan 返回 false 一般是限流（后台 2 分钟内 4 次），但缓存结果还能用
                    runCatching { wm.startScan() }
                    cont.invokeOnCancellation { runCatching { ctx.unregisterReceiver(receiver) } }
                }
            }
        }

        // 超时也要给个说法：先拿缓存，缓存也空就报没扫到
        val list = results ?: readScanResults(wm) ?: emptyList()
        if (list.isEmpty()) {
            return Result.failure(
                IllegalStateException("扫不到任何 Wi-Fi。多半是系统定位开关没开（Android 10 以上要求），或者这次扫描被限流了。")
            )
        }
        return Result.success(list)
    }

    private fun readScanResults(wm: WifiManager): List<NearbyWifi>? = runCatching {
        @Suppress("DEPRECATION")
        wm.scanResults
            .asSequence()
            .map { r -> r.SSID?.trim('"').orEmpty() to r.level }
            .filter { (ssid, _) -> ssid.isNotBlank() && ssid != "<unknown ssid>" }
            .distinctBy { it.first }
            .map { (ssid, level) -> NearbyWifi(ssid, level, looksLikeDashHotspot(ssid)) }
            .sortedWith(compareByDescending<NearbyWifi> { it.maybeDash }.thenByDescending { it.level })
            .toList()
    }.getOrNull()


    /** 已知密码时直接连（密码只在内存里停留，不落盘）。 */
    suspend fun joinWithPassword(ctx: Context, ssid: String, password: String): Result<HotspotLink> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IllegalStateException("Android 10 以下没有应用内选网接口，请到系统 Wi-Fi 设置里手动连接"))
        }
        if (ssid.isBlank()) return Result.failure(IllegalArgumentException("热点名为空"))
        if (password.length < 8) return Result.failure(IllegalArgumentException("Wi-Fi 密码至少 8 位"))
        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(password)
            .build()
        return request(ctx, specifier, ssid)
    }

    private suspend fun request(
        ctx: Context,
        specifier: WifiNetworkSpecifier,
        label: String,
    ): Result<HotspotLink> {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return Result.failure(IllegalStateException("取不到网络服务"))

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        release()

        val result = withTimeoutOrNull(45_000L) {
            suspendCancellableCoroutine<Result<HotspotLink>> { cont ->
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val link = HotspotLink(network, label)
                        activeCallback = this
                        activeLink = link
                        if (cont.isActive) cont.resume(Result.success(link))
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) {
                            cont.resume(
                                Result.failure(
                                    IllegalStateException(
                                        "没连上：密码不对，或车机还没进入投屏接收态（退回主界面会自动关闭热点）"
                                    )
                                )
                            )
                        }
                    }
                }
                runCatching { cm.requestNetwork(request, cb) }
                    .onFailure { if (cont.isActive) cont.resume(Result.failure(it)) }
                cont.invokeOnCancellation { runCatching { cm.unregisterNetworkCallback(cb) } }
            }
        }
        return result ?: Result.failure(IllegalStateException("等了 45 秒没有结果，确认车机热点开着再试"))
    }

    fun currentLink(): HotspotLink? = activeLink

    /** 放开网络回调；不调用会一直占着这个 Wi-Fi。 */
    fun release(ctx: Context? = null) {
        val cm = ctx?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val cb = activeCallback
        if (cm != null && cb != null) runCatching { cm.unregisterNetworkCallback(cb) }
        activeCallback = null
        activeLink = null
    }
}

/** 一次应用内网络连接的结果，投屏时用它把 socket 绑到车机热点上。 */
data class HotspotLink(val network: Network, val label: String)
