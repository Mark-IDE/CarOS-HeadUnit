package com.caros.headunit.ui.dashboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.exp

/**
 * 仪表渲染泵。
 *
 * 之前是「Compose 的 draw lambda 里直接调 renderFrame」——绘制跑在 UI 线程上，
 * 一套复杂主题 5–8ms，赶上列表滚动或主线程有别的活，这一帧就超时，观感就是一顿一顿。
 *
 * 现在拆成两段：
 *
 * - **渲染线程**（THREAD_PRIORITY_DISPLAY）拿最新的遥测快照画，能画多快画多快；
 * - **UI 线程**跟着 VSYNC 走，每帧只做一次 `drawBitmap`（1 张 848×480，不到 1ms）。
 *
 * 中间用三缓冲交接：渲染线程写自己的那份，写完 `commit` 成 ready；UI 每帧取最新 ready。
 * 三份轮转意味着两边永远不碰同一张位图，不需要互相等锁。
 */
internal object DashRenderLoop {

    private val thread: HandlerThread by lazy {
        HandlerThread("caros-dash-render", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    }

    private val renderHandler: Handler by lazy { Handler(thread.looper) }
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    private val pending = AtomicReference<Request?>(null)
    private val scheduled = AtomicBoolean(false)

    private class Request(
        val ctx: Context,
        val snapshot: TelemetrySnapshot,
        val ref: DashThemeRef,
        val buffer: DashBuffer,
        val timeMs: Long,
        val smoother: DashSmoother,
    )

    private fun submit(request: Request) {
        pending.set(request)
        if (scheduled.compareAndSet(false, true)) {
            renderHandler.post(task)
        }
    }

    fun request(
        ctx: Context,
        snapshot: TelemetrySnapshot,
        ref: DashThemeRef,
        buffer: DashBuffer,
        timeMs: Long,
        smoother: DashSmoother,
    ) = submit(Request(ctx, snapshot, ref, buffer, timeMs, smoother))

    private val task = object : Runnable {
        override fun run() {
            scheduled.set(false)
            val req = pending.getAndSet(null) ?: return
            try {
                draw(req)
            } catch (t: Throwable) {
                // 单帧异常不能把整个渲染线程带死：吞掉并继续下一帧，界面上顶多闪一帧。
                android.util.Log.w("CarOS/Dash", "render failed for ${req.ref.id}", t)
            }
            if (pending.get() != null && scheduled.compareAndSet(false, true)) {
                renderHandler.post(this)
            }
        }
    }

    private val blitPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private fun draw(req: Request) {
        val target = req.smoother.step(req.snapshot, req.timeMs)
        // 静态主题 + 还是同一套 + 数据没动 + 平滑已收敛 → 这帧和上一帧一模一样，跳过。
        // tag 是必须的：刚切过来的第一帧 tag 对不上，得画一次，否则切过去是空白。
        if (!req.ref.animated &&
            req.buffer.tag == req.ref.id &&
            target === req.snapshot &&
            req.smoother.settled
        ) {
            return
        }

        val canvas = req.buffer.beginWrite()
        val bmp = LegacyDashboard.renderFrame(req.ctx, target, req.ref, req.buffer.w, req.buffer.h, req.timeMs)
        if (bmp.width == req.buffer.w && bmp.height == req.buffer.h) {
            canvas.drawBitmap(bmp, 0f, 0f, null)
        } else {
            canvas.drawBitmap(bmp, null, req.buffer.destRect, blitPaint)
        }
        req.buffer.commit()
        req.buffer.tag = req.ref.id
    }

    /** 供 [DashLastFrame] 在切换主题时抓一帧，避免切过去先黑一下。 */
    fun postToMain(block: () -> Unit) = mainHandler.post(block)
}

/**
 * 三缓冲：渲染线程写 write，UI 读 display，ready 是中间态。
 *
 * 三张 848×480 共 4.6MB，换来的是两边零等待——渲染慢的时候 UI 继续显示上一帧，
 * 不会因为抢锁把主线程拖住。
 */
internal class DashBuffer(val w: Int, val h: Int) {

    private val bitmaps = Array(3) { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }
    private val canvases = Array(3) { Canvas(bitmaps[it]) }
    val destRect = android.graphics.Rect(0, 0, w, h)

    private var writeIdx = 0
    private var readyIdx = -1
    private var displayIdx = -1

    /** 最后画进去的是哪套主题；切主题时要靠它判断"这一帧必须重画"。 */
    @Volatile
    var tag: String? = null

    @Synchronized
    fun beginWrite(): Canvas = canvases[writeIdx]

    @Synchronized
    fun commit() {
        val stale = readyIdx
        readyIdx = writeIdx
        // 新 write 槽：既不是刚 ready 的，也不是正在显示的
        writeIdx = (0..2).first { it != readyIdx && it != displayIdx }
        // 有未读的旧 ready 就优先复用它，少绕一圈
        if (stale >= 0 && stale != readyIdx && stale != displayIdx) writeIdx = stale
    }

    /** UI 每帧取最新一帧；没有新帧返回 null，调用方继续用上一张。 */
    @Synchronized
    fun latest(): Bitmap? {
        if (readyIdx < 0) return null
        displayIdx = readyIdx
        readyIdx = -1
        return bitmaps[displayIdx]
    }

    /** 当前正在显示的那张（可能已经被上一次 latest 取过）。 */
    @Synchronized
    fun current(): Bitmap? = if (displayIdx >= 0) bitmaps[displayIdx] else null

    @Synchronized
    fun release() {
        // 不主动 recycle：退出页面那一刻渲染线程可能正拿着其中一张在画，
        // 这时候 recycle 会直接 SIGSEGV（native 里还在读像素）。交给 GC 就好，
        // Android 8+ 的 Bitmap 走 NativeAllocationRegistry，不会被漏掉。
        displayIdx = -1
        readyIdx = -1
        tag = null
    }
}

/**
 * 遥测平滑。
 *
 * BLE 遥测大概 5–10Hz，直接喂给仪表就是「100ms 跳一格」。120fps 渲染一个每 100ms 才变一次的数字，
 * 该跳还是跳。这里按真实时间做一阶低通（指数平滑），让指针/数字连续爬升，
 * 时间常数取 90ms——肉眼上跟手，又不至于把急刹车的读数拖慢到失真。
 */
internal class DashSmoother {

    private var primed = false
    private var lastMs = 0L

    private var speed = 0.0
    private var power = 0.0
    private var voltage = 0.0
    private var battery = 0.0
    private var lean = 0.0
    private var gForce = 0.0

    var settled = false
        private set

    fun reset() {
        primed = false
        settled = false
    }

    fun step(s: TelemetrySnapshot, nowMs: Long): TelemetrySnapshot {
        if (!primed || !s.bleConnected) {
            primed = true
            lastMs = nowMs
            speed = s.speedKmh
            power = s.vehiclePowerWatts ?: 0.0
            voltage = s.vehicleBatteryVoltage ?: 0.0
            battery = s.batteryLevel
            lean = s.leanAngleDeg
            gForce = s.longitudinalG
            settled = true
            return s
        }

        val dt = ((nowMs - lastMs).coerceIn(1L, 250L)) / 1000.0
        lastMs = nowMs
        // k 由时间算，跟帧率无关：120fps 和 30fps 出来的曲线一致
        val k = 1.0 - exp(-dt / TAU_SEC)
        speed += (s.speedKmh - speed) * k
        power += ((s.vehiclePowerWatts ?: power) - power) * k
        voltage += ((s.vehicleBatteryVoltage ?: voltage) - voltage) * k
        battery += (s.batteryLevel - battery) * k
        lean += (s.leanAngleDeg - lean) * k
        gForce += (s.longitudinalG - gForce) * k

        val speedSettled = abs(s.speedKmh - speed) < 0.01
        val powerSettled = abs((s.vehiclePowerWatts ?: power) - power) < 0.5
        val voltageSettled = abs((s.vehicleBatteryVoltage ?: voltage) - voltage) < 0.005
        val batterySettled = abs(s.batteryLevel - battery) < 0.0005
        val leanSettled = abs(s.leanAngleDeg - lean) < 0.02
        val gSettled = abs(s.longitudinalG - gForce) < 0.002
        settled = speedSettled && powerSettled && voltageSettled && batterySettled && leanSettled && gSettled

        if (settled) return s

        return s.copy(
            speedKmh = if (speedSettled) s.speedKmh else speed,
            vehiclePowerWatts = s.vehiclePowerWatts?.let { if (powerSettled) it else power },
            vehicleBatteryVoltage = s.vehicleBatteryVoltage?.let { if (voltageSettled) it else voltage },
            batteryLevel = if (batterySettled) s.batteryLevel else battery,
            leanAngleDeg = if (leanSettled) s.leanAngleDeg else lean,
            longitudinalG = if (gSettled) s.longitudinalG else gForce,
        )
    }

    private companion object {
        const val TAU_SEC = 0.09
    }
}

/**
 * 最近一帧的进程级快照。
 *
 * 从仪表盘页退出去再进来，或者切主题，第一帧要解码 sprite、建渐变，往往 100ms 起。
 * 留一张上一次的成品图垫着，进去先显示它，新帧到了再换——总比黑屏一下好。
 */
internal object DashLastFrame {

    private var frame: ImageBitmap? = null
    private var refId: String? = null
    private var w = 0
    private var h = 0

    fun capture(bitmap: Bitmap, ref: DashThemeRef) {
        if (bitmap.isRecycled) return
        val old = frame
        frame = bitmap.copy(Bitmap.Config.ARGB_8888, false)?.asImageBitmap()
        refId = ref.id
        w = bitmap.width
        h = bitmap.height
        // 旧的那张交给 GC；Bitmap 是 native 内存，不主动 recycle 也还好（下一帧就换掉了）
        @Suppress("unused")
        val drop = old
    }

    fun get(ref: DashThemeRef, width: Int, height: Int): ImageBitmap? {
        if (refId != ref.id) return null
        if (w != width || h != height) return null
        return frame
    }
}
