package com.caros.headunit.ui.cast

import com.caros.headunit.log.RunLog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Network
import android.os.SystemClock
import android.view.Surface
import com.caros.headunit.ui.dashboard.DashSmoother
import com.caros.headunit.ui.dashboard.DashThemeRef
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.zyfzsi.ninebotdash.core.stream.NinebotDashboardModel
import com.zyfzsi.ninebotdash.core.stream.NinebotJPEGPacketizer
import com.zyfzsi.ninebotdash.core.stream.NinebotPacketizer
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max
import kotlin.math.min

enum class CastPhase { IDLE, STARTING, STREAMING, STOPPED, ERROR }

/** 投屏运行时状态，直接喂给 UI。 */
data class CastStats(
    val phase: CastPhase = CastPhase.IDLE,
    val message: String = "未启动",
    val fps: Double = 0.0,
    val kbps: Double = 0.0,
    val rttMs: Double = 0.0,
    val framesSent: Long = 0L,
    val packetsSent: Long = 0L,
    val bytesSent: Long = 0L,
    val droppedFrames: Long = 0L,
    val localIp: String = "",
    val receiverHint: String? = null,
) {
    val running: Boolean get() = phase == CastPhase.STARTING || phase == CastPhase.STREAMING
}

/**
 * 把仪表盘推到九号 TFT 车机的会话。
 *
 * 链路（和九号出行 App 的投屏走同一条）：
 * ```
 * 主题渲染 → Bitmap → 编码器 Surface → H.264/JPEG → RTP 分片 → UDP 5012 → 车机解码
 *                                                        ↕ UDP 5013 心跳/反压
 * ```
 * 车机连的是手机热点（或手机连车机热点），双方在同一个 192.168.x.0/24 里。
 *
 * 线程模型刻意分成三条：
 * - **render**：按目标帧率渲染主题并塞进编码器，卡了就丢帧，绝不排队；
 * - **net**：抽编码器输出、打包、发 UDP，同时收心跳回包；
 * - **UI**：只读 [stats]，不参与任何耗时操作。
 */
class NinebotCastSession(
    private val ctx: Context,
    private val snapshotProvider: () -> TelemetrySnapshot,
    private val themeProvider: () -> DashThemeRef,
) {

    private val _stats = MutableStateFlow(CastStats())
    val stats: StateFlow<CastStats> = _stats.asStateFlow()

    private val running = AtomicBoolean(false)
    private val framesSent = AtomicLong(0)
    private val packetsSent = AtomicLong(0)
    private val bytesSent = AtomicLong(0)
    private val droppedFrames = AtomicLong(0)

    private var renderThread: Thread? = null
    private var netThread: Thread? = null
    private var heartbeatThread: Thread? = null

    private var socket: DatagramSocket? = null
    private var destination: InetAddress? = null

    /**
     * 应用内连上的车机热点。非空时把 UDP socket 绑到这个网络——
     * 只影响投屏流量，手机的其他请求（天气、地图）继续走原来的网。
     * 为空说明用户是手动在系统设置里连的热点，走默认路由即可。
     */
    @Volatile private var boundNetwork: Network? = null

    private var encoder: H264Encoder? = null
    private var config: CastConfig = CastConfig()

    private val h264Packetizer = NinebotPacketizer()
    private val jpegPacketizer = NinebotJPEGPacketizer()

    // 统计窗口
    private var windowStartMs = 0L
    private var windowFrames = 0L
    private var windowBytes = 0L

    /** 心跳计数与 RTT。车机回包里的 counter 就是上一次我们发出去的值。 */
    private val heartbeatCounter = AtomicLong(0)
    private val pendingHeartbeatAt = AtomicLong(0)
    @Volatile private var lastRttMs = 0.0

    /** 车机反压：让降低码率/帧率时记一笔，UI 上能看见「车机说降」而不是无声无息变糊。 */
    @Volatile private var receiverHint: String? = null

    fun start(config: CastConfig, network: Network? = null) {
        if (!running.compareAndSet(false, true)) return
        boundNetwork = network
        val cfg = config.sanitized()
        this.config = cfg
        framesSent.set(0); packetsSent.set(0); bytesSent.set(0); droppedFrames.set(0)
        receiverHint = null
        lastRttMs = 0.0

        _stats.value = CastStats(phase = CastPhase.STARTING, message = "正在建立连接…")

        if (!cfg.supported) {
            fail("${cfg.model.displayName} 需要 KCP 可靠层，当前版本未接入")
            return
        }

        netThread = Thread({ netLoop() }, "caros-cast-net").also { it.start() }
        renderThread = Thread({ renderLoop() }, "caros-cast-render").also { it.start() }
        heartbeatThread = Thread({ heartbeatLoop() }, "caros-cast-hb").also { it.start() }
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        renderThread?.interrupt(); netThread?.interrupt(); heartbeatThread?.interrupt()
        renderThread = null; netThread = null; heartbeatThread = null

        // 通知车机「我走了」，别让它停在最后一帧当屏保
        runCatching {
            val s = socket ?: return@runCatching
            val d = destination ?: return@runCatching
            s.send(DatagramPacket(NinebotPacketizer.BYE_PACKET, 4, d, NinebotPacketizer.CONTROL_PORT))
        }
        runCatching { encoder?.stop() }
        encoder = null
        runCatching { socket?.close() }
        socket = null
        destination = null

        if (_stats.value.phase != CastPhase.ERROR) {
            _stats.value = _stats.value.copy(phase = CastPhase.STOPPED, message = "已停止")
        }
    }

    private fun fail(message: String) {
        // 投屏失败是用户最常来问的问题，失败原因必须落日志
        RunLog.e("投屏", message)
        running.set(false)
        runCatching { encoder?.stop() }
        encoder = null
        runCatching { socket?.close() }
        socket = null
        _stats.value = _stats.value.copy(phase = CastPhase.ERROR, message = message)
    }

    // ── 网络 ─────────────────────────────────────────────────────────────

    private fun netLoop() {
        val cfg = config
        try {
            destination = InetAddress.getByName(cfg.targetIp)
            val udp = DatagramSocket().apply { soTimeout = 300 }
            socket = udp
            // 应用内连的车机热点没有外网，系统默认路由不会指向它，必须显式绑定这个 socket。
            val net = boundNetwork
            if (net != null) {
                try {
                    net.bindSocket(udp)
                } catch (t: Throwable) {
                    fail("绑定车机网络失败：${t.message ?: t.javaClass.simpleName}")
                    return
                }
            }
        } catch (t: Throwable) {
            fail("无法解析目标 ${cfg.targetIp}：${t.message ?: t.javaClass.simpleName}")
            return
        }

        _stats.value = _stats.value.copy(
            localIp = localIpv4() ?: "",
            phase = CastPhase.STREAMING,
            message = "已连接 ${cfg.targetIp}",
        )

        if (!cfg.usesJpeg) {
            val enc = H264Encoder(cfg.width, cfg.height, cfg.fps, cfg.effectiveBitrate)
            try {
                enc.start()
                encoder = enc
                enc.requestKeyframe()
            } catch (t: Throwable) {
                fail("编码器启动失败：${t.message ?: t.javaClass.simpleName}")
                return
            }
        }

        windowStartMs = SystemClock.uptimeMillis()
        val pollTimeout = H264Encoder.pollTimeoutUs(cfg.fps)

        // 收包（心跳回包/反压）也放在这条线程：UDP 一收一发，不需要锁
        val rxBuf = ByteArray(1500)

        while (running.get()) {
            try {
                val s = socket ?: break
                val d = destination ?: break

                if (!cfg.usesJpeg) {
                    val frame = encoder?.poll(pollTimeout)
                    if (frame != null) {
                        val packets = h264Packetizer.makeVideoPackets(
                            annexB = frame.annexB,
                            timestampMs = frame.ptsMs,
                            isKeyframe = frame.keyframe,
                            // 关键帧重发一遍：无线环境下第一个 IDR 丢了就是一片黑，
                            // 多花一帧带宽换「点亮即有画面」
                            repeatKeyframe = frame.keyframe,
                        )
                        for (p in packets) {
                            s.send(DatagramPacket(p, p.size, d, NinebotPacketizer.VIDEO_PORT))
                            packetsSent.incrementAndGet()
                            bytesSent.addAndGet(p.size.toLong())
                        }
                        framesSent.incrementAndGet()
                        windowFrames++
                        windowBytes += packets.sumOf { it.size }
                    }
                }

                // 非阻塞收：车机会把心跳回包打到我们的源端口
                runCatching {
                    val pkt = DatagramPacket(rxBuf, rxBuf.size)
                    s.receive(pkt)
                    val copy = rxBuf.copyOfRange(0, pkt.length)
                    onControl(copy)
                }

                publishStats(cfg, force = false)
            } catch (_: InterruptedException) {
                break
            } catch (t: Throwable) {
                if (running.get()) fail("网络异常：${t.message ?: t.javaClass.simpleName}")
                break
            }
        }
    }

    private fun onControl(data: ByteArray) {
        when (val msg = NinebotPacketizer.parseControlMessage(data)) {
            is NinebotPacketizer.ControlMessage.HeartbeatReply -> {
                val sentAt = pendingHeartbeatAt.get()
                if (sentAt > 0) {
                    lastRttMs = (SystemClock.uptimeMillis() - sentAt).toDouble()
                }
            }

            is NinebotPacketizer.ControlMessage.AppRequestBitrate -> {
                val bps = msg.bps.toInt().coerceIn(200_000, 8_000_000)
                receiverHint = "车机请求码率 ${bps / 1000} kbps"
                encoder?.let { applyBitrate(it, bps) }
            }

            is NinebotPacketizer.ControlMessage.AppRequestFps -> {
                receiverHint = "车机请求 ${msg.fps} fps"
            }

            is NinebotPacketizer.ControlMessage.AppLossReport -> {
                receiverHint = "车机报告丢包 ${msg.value}"
                // 丢包说明关键帧大概率已经废了，补一个 IDR 让画面重新干净
                encoder?.requestKeyframe()
            }

            else -> Unit
        }
    }

    private fun applyBitrate(enc: H264Encoder, bps: Int) {
        // H264Encoder 没有暴露 setParameters 的码率入口，这里通过反射式的公开 API 处理
        enc.applyBitrate(bps)
    }

    private fun heartbeatLoop() {
        val cfg = config
        var counter = 1L
        while (running.get()) {
            try {
                val s = socket
                val d = destination
                if (s != null && d != null) {
                    counter++
                    heartbeatCounter.set(counter)
                    pendingHeartbeatAt.set(SystemClock.uptimeMillis())
                    if (cfg.usesJpeg) {
                        val hb = NinebotJPEGPacketizer.makeHeartbeat(counter)
                        s.send(DatagramPacket(hb, hb.size, d, NinebotPacketizer.CONTROL_PORT))
                    } else {
                        val hb = NinebotPacketizer.makeHeartbeat(counter)
                        s.send(DatagramPacket(hb, hb.size, d, NinebotPacketizer.CONTROL_PORT))
                    }
                }
                Thread.sleep(1_000L)
            } catch (_: InterruptedException) {
                break
            } catch (_: Throwable) {
                if (!running.get()) break
                Thread.sleep(500L)
            }
        }
    }

    // ── 渲染 ─────────────────────────────────────────────────────────────

    private fun renderLoop() {
        val cfg = config
        val smoother = DashSmoother()
        val intervalMs = 1000L / cfg.fps.coerceAtLeast(1)
        val destRect = Rect(0, 0, cfg.width, cfg.height)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var lastFrameAt = 0L

        while (running.get()) {
            val started = SystemClock.uptimeMillis()
            try {
                val snapshot = snapshotProvider()
                val ref = themeProvider()

                // 编码器还没好就先不动渲染，避免空转烧 CPU
                if (!cfg.usesJpeg && encoder?.inputSurface == null) {
                    Thread.sleep(16L)
                    continue
                }

                val bmp = LegacyDashboard.renderFrame(
                    ctx = ctx,
                    snapshot = smoother.step(snapshot, started),
                    ref = ref,
                    widthPx = cfg.width,
                    heightPx = cfg.height,
                    timeMs = started,
                )

                if (cfg.usesJpeg) {
                    pushJpeg(bmp, started)
                } else {
                    pushToSurface(bmp, encoder?.inputSurface, destRect, paint)
                }

                // 停车且画面没变化时降频到 2fps：车机 FIFO 很小，
                // 静止时还 15fps 灌进去只会让队列堆积、恢复骑行时先播一坨旧帧
                val idle = snapshot.speedKmh < 0.5 && kotlin.math.abs(snapshot.vehiclePowerWatts ?: 0.0) < 30.0
                val nextAt = if (idle) lastFrameAt + 500L else started + intervalMs
                lastFrameAt = started
                val sleep = nextAt - SystemClock.uptimeMillis()
                if (sleep > 0) Thread.sleep(min(sleep, intervalMs))
            } catch (_: InterruptedException) {
                break
            } catch (t: Throwable) {
                droppedFrames.incrementAndGet()
                if (running.get()) {
                    // 单帧渲染失败不能把整条投屏带停：主题偶尔会在极端尺寸下抛异常
                    RunLog.w("投屏", "渲染异常：${t.javaClass.simpleName}: ${t.message ?: ""}")
                    _stats.value = _stats.value.copy(message = "渲染异常：${t.javaClass.simpleName}")
                    runCatching { Thread.sleep(50L) }
                } else {
                    break
                }
            }
        }
    }

    private fun pushToSurface(bmp: Bitmap, surface: Surface?, destRect: Rect, paint: Paint) {
        if (surface == null) return
        val canvas = try {
            surface.lockCanvas(null)
        } catch (t: Throwable) {
            fail("编码器输入面不可用：${t.message ?: t.javaClass.simpleName}")
            return
        } ?: return
        try {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bmp, null, destRect, paint)
        } finally {
            runCatching { surface.unlockCanvasAndPost(canvas) }
        }
    }

    private fun pushJpeg(bmp: Bitmap, tsMs: Long) {
        val s = socket ?: return
        val d = destination ?: return
        val jpeg = ByteArrayOutputStream(64 * 1024).use { out ->
            // 4.3 寸屏只有 480×272，q60 就能看清，再高只是白占带宽
            bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
            out.toByteArray()
        }
        val packets = try {
            jpegPacketizer.makeVideoPackets(jpeg, tsMs)
        } catch (_: Throwable) {
            droppedFrames.incrementAndGet()
            return
        }
        for (p in packets) {
            s.send(DatagramPacket(p, p.size, d, NinebotPacketizer.VIDEO_PORT))
            packetsSent.incrementAndGet()
            bytesSent.addAndGet(p.size.toLong())
        }
        framesSent.incrementAndGet()
        windowFrames++
        windowBytes += packets.sumOf { it.size }
    }

    private fun publishStats(cfg: CastConfig, force: Boolean) {
        val now = SystemClock.uptimeMillis()
        val elapsed = now - windowStartMs
        if (!force && elapsed < 500L) return
        val fps = if (elapsed > 0) windowFrames * 1000.0 / elapsed else 0.0
        val kbps = if (elapsed > 0) windowBytes * 8.0 / elapsed else 0.0
        windowFrames = 0
        windowBytes = 0
        windowStartMs = now
        _stats.value = _stats.value.copy(
            phase = CastPhase.STREAMING,
            message = "正在投送到 ${cfg.model.compactTitle}",
            fps = fps,
            kbps = kbps,
            rttMs = lastRttMs,
            framesSent = framesSent.get(),
            packetsSent = packetsSent.get(),
            bytesSent = bytesSent.get(),
            droppedFrames = droppedFrames.get(),
            receiverHint = receiverHint,
        )
    }

    /** 手机当前 Wi-Fi 地址，用来提示「车机要连到哪个网段」。 */
    private fun localIpv4(): String? = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .asSequence()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList().asSequence() }
            .firstOrNull { !it.isLoopbackAddress && it is java.net.Inet4Address }
            ?.hostAddress
    }.getOrNull()

    companion object {
        /** 车机侧端口固定；手机侧随机。 */
        const val VIDEO_PORT = NinebotPacketizer.VIDEO_PORT
        const val CONTROL_PORT = NinebotPacketizer.CONTROL_PORT

        fun modelSummary(model: NinebotDashboardModel): String =
            "${model.resolutionText} · ${if (model == NinebotDashboardModel.FOUR_THREE_INCH) "JPEG" else "H.264"}"
    }
}
