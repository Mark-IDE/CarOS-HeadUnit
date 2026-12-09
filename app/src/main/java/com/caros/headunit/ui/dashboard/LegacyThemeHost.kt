package com.caros.headunit.ui.dashboard

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.zyfzsi.ninebotdash.core.telemetry.DashboardBrand
import com.zyfzsi.ninebotdash.core.telemetry.DashboardScreenSize
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.renderer.AndroidDashboardRenderer
import com.zyfzsi.ninebotdash.renderer.DashScreenProfile
import com.zyfzsi.ninebotdash.renderer.KeepoutAnchor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * NinebotDash 原生主题的宿主。
 *
 * 主题本身是 renderer/generated 下的渲染器 里的纯绘制代码，输入 [TelemetrySnapshot]、
 * 输出一张 ARGB_8888 位图。这里负责三件事：
 *
 * 1. 持有唯一的 [AndroidDashboardRenderer]（它内部有位图与精灵缓存，不能多实例）；
 * 2. 按控件实际像素生成 [DashScreenProfile]，1:1 渲染、不重采样；
 * 3. 把绘制交给 [DashRenderLoop] 的后台线程，UI 只负责每帧贴图。
 */
object LegacyDashboard {

    @Volatile
    private var renderer: AndroidDashboardRenderer? = null

    fun renderer(ctx: Context): AndroidDashboardRenderer {
        renderer?.let { return it }
        return synchronized(this) {
            renderer ?: AndroidDashboardRenderer(ctx.applicationContext).also { renderer = it }
        }
    }

    /**
     * 实际渲染像素。
     *
     * 之前固定按 960 宽渲染再缩到屏幕，等于白画 28% 的像素，还要多一次重采样（画面发虚）。
     * 现在直接按控件像素画：848×480 的屏就是 848×480，正好是上游主题的原生坐标系，
     * legacy 主题连视口缩放分支都不用走。
     *
     * 上限 1600 宽是给 2K 屏兜底——再大也不会画得更多，只做一次硬件缩放。
     */
    fun renderSize(widthPx: Int, heightPx: Int): Pair<Int, Int> {
        val sw = widthPx.coerceAtLeast(64)
        val sh = heightPx.coerceAtLeast(64)
        val w = sw.coerceIn(480, 1600)
        val h = (w * sh.toDouble() / sw).roundToInt().coerceIn(240, 1000)
        return w to h
    }

    private val profiles = HashMap<Long, DashScreenProfile>()

    fun profile(widthPx: Int, heightPx: Int): DashScreenProfile {
        val (w, h) = renderSize(widthPx, heightPx)
        val key = (w.toLong() shl 32) or h.toLong()
        synchronized(profiles) {
            profiles[key]?.let { return it }
            val created = DashScreenProfile(
                id = "caros-${w}x$h",
                displayName = "CarOS 车机",
                width = w.toDouble(),
                height = h.toDouble(),
                physicalInches = 9.0,
                // 全屏应用已隐藏系统栏，主题不需要给顶部状态栏让位。
                topInset = 0.0,
                floatingAnchor = KeepoutAnchor.NONE,
                floatingKeepout = null,
                brand = DashboardBrand.NINEBOT,
                screenSize = DashboardScreenSize.FIVE_INCH,
            )
            profiles[key] = created
            return created
        }
    }

    /** 渲染器不是线程安全的（共用一张画布），所有绘制串行化。 */
    private val renderLock = Any()

    fun renderFrame(
        ctx: Context,
        snapshot: TelemetrySnapshot,
        ref: DashThemeRef,
        widthPx: Int,
        heightPx: Int,
        timeMs: Long = System.currentTimeMillis(),
    ): Bitmap = synchronized(renderLock) {
        when (ref) {
            is DashThemeRef.Car -> ref.theme.render(snapshot, widthPx.coerceAtLeast(64), heightPx.coerceAtLeast(64), timeMs)
            is DashThemeRef.Upstream -> {
                val theme = ref.theme
                // 钛曜巨盘已换成 CarOS 自研渲染器（不再走上游 GPL 代码）
                if (theme == DashboardTheme.APEX_DIAL) {
                    CarApexDial.render(ctx, snapshot, widthPx, heightPx)
                } else {
                    renderer(ctx).renderFrame(snapshot, theme, profile(widthPx, heightPx))
                }
            }
        }
    }

    fun renderStandalone(
        ctx: Context,
        snapshot: TelemetrySnapshot,
        ref: DashThemeRef,
        widthPx: Int,
        heightPx: Int,
        timeMs: Long = System.currentTimeMillis(),
    ): Bitmap = synchronized(renderLock) {
        when (ref) {
            is DashThemeRef.Car -> ref.theme.render(snapshot, widthPx.coerceAtLeast(64), heightPx.coerceAtLeast(64), timeMs)
            is DashThemeRef.Upstream -> {
                val theme = ref.theme
                if (theme == DashboardTheme.APEX_DIAL) {
                    CarApexDial.render(ctx, snapshot, widthPx, heightPx)
                } else {
                    renderer(ctx).renderStandaloneBitmap(snapshot, theme, profile(widthPx, heightPx))
                }
            }
        }
    }
}

/**
 * 全屏绘制一套主题。
 *
 * 帧率不设上限：跟着屏幕 VSYNC 走（60Hz 屏就是 60fps，120Hz 屏就是 120fps）。
 * 每帧只做两件事——把最新快照丢给渲染线程、把渲染线程画好的那一张贴上去。
 * 绘制本身在后台，主线程一帧的工作量不到 1ms，所以即便某套主题一帧要 20ms，
 * 界面也不会卡：只是画面停在上一帧，滑动手感和按钮反馈照常跟手。
 */
@Composable
fun LegacyThemeCanvas(
    snapshot: TelemetrySnapshot,
    ref: DashThemeRef,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
) {
    var sizePx by remember { mutableStateOf(IntSize.Zero) }

    Box(modifier.onSizeChanged { sizePx = it }) {
        if (sizePx.width >= 64 && sizePx.height >= 64) {
            LiveThemeSurface(
                snapshot = snapshot,
                ref = ref,
                widthPx = sizePx.width,
                heightPx = sizePx.height,
                paused = paused,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun LiveThemeSurface(
    snapshot: TelemetrySnapshot,
    ref: DashThemeRef,
    widthPx: Int,
    heightPx: Int,
    paused: Boolean,
    modifier: Modifier,
) {
    val ctx = LocalContext.current
    val live by rememberUpdatedState(snapshot)
    val liveRef by rememberUpdatedState(ref)

    val (renderW, renderH) = remember(widthPx, heightPx) { LegacyDashboard.renderSize(widthPx, heightPx) }
    val buffer = remember(renderW, renderH) { DashBuffer(renderW, renderH) }
    val smoother = remember(ref) { DashSmoother() }

    var tick by remember { mutableLongStateOf(0L) }

    // 退到后台 / 被系统弹窗盖住时停帧：车机上这类应用经常整晚亮着，
    // 看不见的时候还在 120fps 空转没有意义。
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val onScreen = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)

    // 离开页面时留一张成品图，下次进来先垫着，不至于黑屏一下
    DisposableEffect(buffer) {
        onDispose {
            buffer.current()?.let { DashLastFrame.capture(it, liveRef) }
            buffer.release()
        }
    }

    LaunchedEffect(buffer, ref, paused, onScreen) {
        if (paused || !onScreen) return@LaunchedEffect
        smoother.reset()
        while (true) {
            withFrameNanos { now ->
                tick = now
                DashRenderLoop.request(ctx, live, liveRef, buffer, now / 1_000_000L, smoother)
            }
        }
    }

    // 切主题时抓一张旧画面垫底，新主题从它上面淡入
    var curtain by remember { mutableStateOf<Bitmap?>(null) }
    val fade = remember(ref) { Animatable(0f) }

    LaunchedEffect(ref) {
        val captured = buffer.current()?.copy(Bitmap.Config.ARGB_8888, false)
            ?: DashLastFrame.get(ref, renderW, renderH)?.asAndroidBitmap()
        curtain = captured
        fade.snapTo(0f)
        fade.animateTo(1f, tween(durationMillis = 240, easing = LinearEasing))
        curtain = null
    }

    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val dest = remember { Rect() }
    val fxTracker = remember { DriveFx() }

    Canvas(modifier) {
        tick // 建立与每帧重绘的依赖
        buffer.latest()
        val bmp = buffer.current() ?: return@Canvas

        val dw = size.width.toInt()
        val dh = size.height.toInt()
        if (dw < 2 || dh < 2) return@Canvas
        dest.set(0, 0, dw, dh)

        val alpha = fade.value.coerceIn(0f, 1f)
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val base = curtain
            if (base != null && alpha < 0.999f) {
                paint.alpha = 255
                native.drawBitmap(base, null, dest, paint)
            }
            paint.alpha = (alpha * 255f).roundToInt()
            native.drawBitmap(bmp, null, dest, paint)
            paint.alpha = 255
        }

        // 驾驶状态光效：叠在主题之上，不改任何一套主题的绘制代码，
        // 所以上游那 26 套也能一起「有反应」。
        drawDriveFx(fxTracker.update(live.vehiclePowerWatts, tick / 1_000_000L))
    }
}

/**
 * 驾驶状态光效的画法。
 *
 * 抽成 [androidx.compose.ui.graphics.drawscope.DrawScope] 的扩展，是为了能在测试里
 * 单独叠到一张渲染好的仪表上验证——不然只能靠肉眼在车机上看。
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawDriveFx(fx: DriveFx.State) {
    if (fx.launch > 0.01f) {
        // 急加速：底部升起一层暖光，像油门把画面点着了
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0xFFFF7A18).copy(alpha = 0.16f * fx.launch)),
                startY = size.height * 0.52f,
                endY = size.height,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFFFFB067).copy(alpha = 0.10f * fx.launch), Color.Transparent),
                center = Offset(size.width * 0.5f, size.height * 0.92f),
                radius = size.width * 0.55f,
            ),
            topLeft = Offset(size.width * 0.18f, size.height * 0.45f),
            size = Size(size.width * 0.64f, size.height * 0.55f),
        )
    }
    if (fx.regen > 0.01f) {
        // 回充：底部一层青，冷色，和加速的暖色完全分开
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0xFF56D8FF).copy(alpha = 0.22f * fx.regen)),
                startY = size.height * 0.60f,
                endY = size.height,
            ),
        )
    }
}

/**
 * 从功率序列里读出「刚刚是不是狠拉了一把」「是不是在回充」。
 *
 * 只看功率的跳变，不依赖 IMU：BLE 遥测只给功率，没有加速度。
 * 判定阈值 1200W / 0.5s 是保守值——正常巡航的功率起伏远到不了这个量级，
 * 只有真的拧到底才会有这么陡的斜率。
 */
internal class DriveFx {

    data class State(val launch: Float = 0f, val regen: Float = 0f)

    private var lastPower = 0.0

    /** -1 = 还没喂过数据。别用 0 当哨兵：uptime 的 0 是一个合法时间点。 */
    private var lastMs = -1L
    private var launch = 0f
    private var regen = 0f

    fun update(power: Double?, nowMs: Long): State {
        val dt = if (lastMs >= 0L) (nowMs - lastMs).coerceIn(0L, 500L) else 0L

        if (power == null) {
            // 断连：光效快速退掉
            launch = (launch - dt / 400f).coerceAtLeast(0f)
            regen = (regen - dt / 400f).coerceAtLeast(0f)
            lastMs = nowMs
            return State(launch, regen)
        }

        // 先衰减上一帧的余量，再判定这一帧的跳变——
        // 否则刚触发就被扣掉一帧，峰值只剩 0.78，光效「打不满」
        launch = (launch - dt / 900f).coerceAtLeast(0f)
        if (lastMs >= 0L && dt in 1..500L) {
            val jump = power - lastPower
            if (jump > LAUNCH_JUMP_W) launch = 1f
        }
        regen = if (power < -REGEN_W) {
            ((-power / 1600.0).toFloat()).coerceIn(0.25f, 1f)
        } else {
            (regen - dt / 400f).coerceAtLeast(0f)
        }

        lastPower = power
        lastMs = nowMs
        return State(launch, regen)
    }

    companion object {
        const val LAUNCH_JUMP_W = 1200.0
        const val REGEN_W = 120.0
    }
}

/**
 * 画廊缩略图缓存。
 *
 * 每套主题渲染一帧再缩到 240×136，一次性生成、进程内复用。
 * 不这么做的话，画廊里 30 个格子同时逐帧重绘会把车机 CPU 打满。
 */
object LegacyThumbnails {

    private const val THUMB_W = 240
    private const val THUMB_H = 136

    // 缩略图最终只有 240 宽，按 480 渲染完全够——像素少 3/4，首屏铺开快得多
    private const val RENDER_W = 480
    private const val RENDER_H = 272

    private val cache = HashMap<String, ImageBitmap>()

    fun cached(ref: DashThemeRef): ImageBitmap? = synchronized(cache) { cache[ref.id] }

    suspend fun get(ctx: Context, snapshot: TelemetrySnapshot, ref: DashThemeRef): ImageBitmap =
        withContext(Dispatchers.Default) {
            synchronized(cache) { cache[ref.id] }?.let { return@withContext it }

            val full = runCatching {
                LegacyDashboard.renderStandalone(ctx, snapshot, ref, RENDER_W, RENDER_H)
            }.getOrNull() ?: return@withContext withContext(Dispatchers.Main) { blankThumb() }

            val scaled = Bitmap.createScaledBitmap(full, THUMB_W, THUMB_H, true)
            if (scaled !== full) full.recycle()
            val image = scaled.asImageBitmap()
            synchronized(cache) { cache[ref.id] = image }
            image
        }

    private fun blankThumb(): ImageBitmap {
        val bmp = Bitmap.createBitmap(THUMB_W, THUMB_H, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(0xFF0B0F16.toInt())
        return bmp.asImageBitmap()
    }
}
