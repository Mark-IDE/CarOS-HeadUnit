package com.caros.headunit.ui.cast

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * 逐个试连车机热点。
 *
 * 只做一件事：给定一个 SSID 和一串口令，一个一个交给系统去连，连上就停。
 * 密码不落盘、不打印到日志、不拼进任何字符串——[Attempt] 里只有命中与否。
 *
 * 三个现实约束，代码里都留了应对：
 * 1. `onUnavailable` **分不清**「密码错」和「热点根本不在范围」。所以调用方必须先扫到
 *    这个 SSID 再进来，否则每次都在等一个不存在的目标。
 * 2. 系统对同一个 SSID 的重复请求有内部退避，连着发会被直接打回 ERROR_BUSY，
 *    所以每次之间要留 [gapMs]。
 * 3. 连上之后必须**留着** NetworkCallback 不放，一旦 unregister 连接就断了 ——
 *    这里用 [liveCallback] 持住，交给 [close] 释放。
 */
class DashKeyProbe(context: Context) {

    private val appCtx = context.applicationContext
    private val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /** 一次尝试的结果，回给界面做进度显示。 */
    data class Attempt(
        val index: Int,
        val total: Int,
        val candidate: KeyCandidate,
        val ok: Boolean,
        val detail: String,
    )

    /** 命中：口令 + 那条已经建立的网络，投屏 socket 要绑它。 */
    data class Hit(val candidate: KeyCandidate, val network: Network)

    private var liveCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * 顺序试 [candidates]，命中即返回。
     *
     * 必须在主线程调用（[onAttempt] 直接改 Compose 状态）。整个流程可被协程取消。
     */
    suspend fun run(
        ssid: String,
        candidates: List<KeyCandidate>,
        timeoutMs: Long = 8_000L,
        gapMs: Long = 900L,
        onAttempt: (Attempt) -> Unit,
    ): Result<Hit> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return Result.failure(IllegalStateException("Android 10 以下没有应用内连网接口，只能去系统设置里手输密码"))
        }
        val manager = cm ?: return Result.failure(IllegalStateException("取不到网络服务"))
        if (ssid.isBlank()) return Result.failure(IllegalArgumentException("没有确定的热点名"))
        if (candidates.isEmpty()) return Result.failure(IllegalArgumentException("没有可试的口令"))

        val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        if (wm != null && !wm.isWifiEnabled) {
            return Result.failure(IllegalStateException("Wi-Fi 是关着的，先打开再试"))
        }

        candidates.forEachIndexed { i, cand ->
            val (network, detail) = tryOne(manager, ssid, cand.value, timeoutMs)
            onAttempt(Attempt(i + 1, candidates.size, cand, network != null, detail))
            if (network != null) return Result.success(Hit(cand, network))
            if (i < candidates.lastIndex) delay(gapMs)
        }
        return Result.failure(IllegalStateException("${candidates.size} 个口令都试过了，没连上"))
    }

    /** 释放最后一次尝试占用的回调；已经连上的网络会随之断开。 */
    fun close() {
        liveCallback?.let { cb -> cm?.let { runCatching { it.unregisterNetworkCallback(cb) } } }
        liveCallback = null
    }

    private suspend fun tryOne(
        manager: ConnectivityManager,
        ssid: String,
        password: String,
        timeoutMs: Long,
    ): Pair<Network?, String> {
        // 上一次失败的请求要先放掉，不然这次会因为"还有未完成的请求"被打回
        close()

        val specifier = WifiNetworkSpecifier.Builder()
            .setSsid(ssid)
            .setWpa2Passphrase(password)
            .build()
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(specifier)
            .build()

        var callback: ConnectivityManager.NetworkCallback? = null
        val outcome = try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Pair<Network?, String>> { cont ->
                    val cb = object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            liveCallback = this
                            if (cont.isActive) cont.resume(network to "连上了")
                        }

                        override fun onUnavailable() {
                            if (cont.isActive) cont.resume(null to "没通过（密码不对，或热点已关）")
                        }
                    }
                    callback = cb
                    val issued = runCatching { manager.requestNetwork(request, cb) }
                    issued.exceptionOrNull()?.let { e ->
                        if (cont.isActive) cont.resume(null to (e.message ?: "系统拒绝了这次请求"))
                    }
                    cont.invokeOnCancellation { runCatching { manager.unregisterNetworkCallback(cb) } }
                }
            }
        } catch (e: CancellationException) {
            callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
            throw e
        }

        val result = outcome ?: (null to "${timeoutMs / 1000} 秒没响应（热点可能不在范围）")
        if (result.first == null) {
            callback?.let { runCatching { manager.unregisterNetworkCallback(it) } }
        }
        return result
    }
}
