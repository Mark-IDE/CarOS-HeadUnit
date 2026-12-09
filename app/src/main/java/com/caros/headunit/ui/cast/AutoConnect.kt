package com.caros.headunit.ui.cast

import android.content.Context
import android.net.Network
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionState
import kotlinx.coroutines.delay

/**
 * 一键连车机：把四条可能的路串起来自动跑，哪条通算哪条。
 *
 * 为什么要有这个东西：投屏连不上时，原因分布极不均匀，而用户看到的永远是同一句
 * 「连不上」。按经验排序大致是 —— 仪表没进接收态（热点根本没开）> 手机还连着家里
 * Wi-Fi 导致直连建组失败 > 密码不对。前两条占了绝大多数，但界面上没法一眼看出来，
 * 用户就会反复在密码上耗时间。
 *
 * 所以这里的价值不是「试得更多」，而是**把卡点定位出来**：每一步都有明确的成功/失败，
 * 失败了直接说下一步该干什么。
 *
 * 顺序刻意这样排：
 * 1. 蓝牙 —— 所有唤醒都靠它，没连就什么都别谈
 * 2. 唤醒仪表 —— 等回执，不是等固定时间
 * 3. 连热点 —— 已在车机网段就跳过；否则扫到车机热点后用出厂口令试
 * 4. Wi-Fi 直连 —— 不需要密码，所以放在密码之后当兜底
 * 5. 找车机 —— 拿到网络后发心跳确认对方真在
 */
class AutoConnect(
    private val ctx: Context,
    private val serial: String?,
    private val wake: () -> Unit,
    private val projection: () -> NinebotTFTProjectionState,
    private val bleConnected: () -> Boolean,
    private val p2p: WifiDirectLink,
) {

    enum class State { PENDING, RUNNING, OK, FAIL, SKIP }

    data class Step(val title: String, val state: State, val detail: String = "")

    /** [network] 为空表示用默认路由（已经在车机网段时就是这样）。 */
    data class Outcome(val network: Network?, val host: String, val via: String)

    private val steps = mutableListOf<Step>()

    private suspend fun emit(onStep: (List<Step>) -> Unit) = onStep(steps.toList())

    private fun update(
        onStep: (List<Step>) -> Unit,
        index: Int,
        state: State,
        detail: String = steps[index].detail,
    ) {
        steps[index] = steps[index].copy(state = state, detail = detail)
        onStep(steps.toList())
    }

    suspend fun run(onStep: (List<Step>) -> Unit): Result<Outcome> {
        steps.clear()
        steps += Step("蓝牙链路", State.RUNNING)
        steps += Step("唤醒仪表", State.PENDING)
        steps += Step("连车机热点", State.PENDING)
        steps += Step("Wi-Fi 直连", State.PENDING)
        steps += Step("找到车机", State.PENDING)
        emit(onStep)

        // ── 1 蓝牙 ────────────────────────────────────────────────────────
        if (!bleConnected()) {
            update(onStep, 0, State.FAIL, "没连上车，开屏指令发不出去")
            return Result.failure(IllegalStateException("先去首页把车辆连上，再回来一键连"))
        }
        update(onStep, 0, State.OK, "已连接")

        // ── 2 唤醒仪表 ────────────────────────────────────────────────────
        update(onStep, 1, State.RUNNING, "发开屏指令…")
        wake()
        val reached = awaitProjection(9_000L)
        when (reached) {
            is NinebotTFTProjectionState.Active -> update(onStep, 1, State.OK, "仪表已回执")
            is NinebotTFTProjectionState.NoAckFallback -> {
                update(onStep, 1, State.FAIL, "仪表没回执，热点不会开")
                return Result.failure(
                    IllegalStateException("仪表没应答开屏指令。这台固件可能不支持外部投屏，密码试了也白试。")
                )
            }
            else -> {
                update(onStep, 1, State.FAIL, "9 秒没等到回执")
                return Result.failure(IllegalStateException("开屏指令没被接受，先确认仪表通着电、蓝牙没断"))
            }
        }

        // ── 3 连热点 ──────────────────────────────────────────────────────
        update(onStep, 2, State.RUNNING, "看当前网络…")
        var network: Network? = null
        var host = ""
        var via = ""

        val status = CastNetwork.status(ctx)
        if (status.inDashSubnet) {
            update(onStep, 2, State.SKIP, "已在 ${status.ssid.ifBlank { "车机网段" }}（${status.localIp}）")
            via = "已有的 Wi-Fi"
        } else {
            update(onStep, 2, State.RUNNING, "扫描车机热点…")
            val candidates = CastNetwork.scanNearby(ctx).getOrNull()
                ?.filter { CastNetwork.looksLikeDashHotspot(it.ssid) }
                .orEmpty()

            if (candidates.isEmpty()) {
                update(onStep, 2, State.FAIL, "附近没有车机热点")
            } else {
                // 只试前三个：出厂值命中的话第一个就中，试满十个是三十秒纯浪费
                val keys = DashKeys.build(serial).take(3)
                val probe = DashKeyProbe(ctx)
                var usedKey = ""
                val hit = probe.run(candidates.first().ssid, keys) { a ->
                    update(onStep, 2, State.RUNNING, "${candidates.first().ssid} · 试 ${a.candidate.value}（${a.index}/${a.total}）")
                }.onSuccess { h ->
                    usedKey = h.candidate.value
                }.getOrNull()

                if (hit != null) {
                    network = hit.network
                    via = "热点 ${candidates.first().ssid}（密码 $usedKey）"
                    update(onStep, 2, State.OK, via)
                } else {
                    update(onStep, 2, State.FAIL, "${candidates.first().ssid} 试了 ${keys.size} 个口令没成")
                }
            }
        }

        // ── 4 Wi-Fi 直连（不用密码，所以当兜底） ──────────────────────────
        if (network == null && !status.inDashSubnet) {
            update(onStep, 3, State.RUNNING, "搜设备…")
            val peers = p2p.discover()
            val peer = peers.firstOrNull { it.isLikelyDash } ?: peers.firstOrNull()
            if (peer == null) {
                update(onStep, 3, State.FAIL, "没搜到可直连的设备")
            } else {
                update(onStep, 3, State.RUNNING, "连 ${peer.name}…")
                p2p.connect(peer)
                    .onSuccess { link ->
                        network = link.network
                        host = link.groupOwnerIp
                        via = "直连 ${peer.name}"
                        update(onStep, 3, State.OK, "组长地址 $host")
                    }
                    .onFailure { t ->
                        update(onStep, 3, State.FAIL, t.message ?: "建组失败")
                    }
            }
        } else {
            update(onStep, 3, State.SKIP, "不需要")
        }

        // ── 5 找车机 ──────────────────────────────────────────────────────
        update(onStep, 4, State.RUNNING, "发心跳…")
        val hits = CastNetwork.probe(
            hosts = CastNetwork.candidateHosts(CastNetwork.localIpv4() ?: "", host),
            network = network,
        )
        if (hits.isEmpty()) {
            update(onStep, 4, State.FAIL, "没人回心跳")
            return Result.failure(
                IllegalStateException(
                    if (via.isBlank()) "网络和密码都没走通，看上面哪一步红的"
                    else "连上了网（$via）但车机没回心跳，可能是它又退出了接收态"
                )
            )
        }

        val best = hits.first()
        update(onStep, 4, State.OK, "${best.host} · ${best.rttMs}ms")
        return Result.success(Outcome(network, best.host, via))
    }

    /** 等仪表回执：`Active` 或 `NoAckFallback` 都算有结论，不用等满。 */
    private suspend fun awaitProjection(timeoutMs: Long): NinebotTFTProjectionState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val s = projection()
            if (s is NinebotTFTProjectionState.Active || s is NinebotTFTProjectionState.NoAckFallback) return s
            delay(300)
        }
        return projection()
    }
}
