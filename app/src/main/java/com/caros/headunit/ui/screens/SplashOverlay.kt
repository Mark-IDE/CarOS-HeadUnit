package com.caros.headunit.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caros.headunit.ui.theme.CarColors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 启动动画的时间轴。
 *
 * **时序是被真机现象倒逼出来的，不是审美选择。**
 *
 * 主界面首次组合（建导航、读偏好、初始化列表）要占住主线程几百毫秒。
 * 只要动画还在跑，这几百毫秒就是「圆环扫到一半突然钉住」——1.21.2 的真机表现。
 * 所以动画必须在组合开始前播完，组合期间画面已经静止，
 * 静止画面没有帧率概念，用户看到的是「启动页停留」，不是卡顿。
 *
 * 这个约束由 [MOUNT_DELAY_MS] 保证：MainActivity 只认它，不自己算时长，
 * 改 [ANIM_MS] 时挂载点自动跟着走，两边不会错位。
 *
 * 1.21.4 起动画由 300ms 放宽到 850ms——初版是被卡顿逼短的自保值，
 * 修好「组合抢占主线程」之后就没必要那么急了。缓动也换成 S 形：
 * 原来的 easeOutQuint 在长时长下会「前 1/4 冲完、后 3/4 几乎不动」，
 * 看着像卡住；S 形起步缓、中段顺、收尾轻，慢下来才不显拖。
 *
 * 所有效果压成一条 0..1 的进度：一条进度只让绘制层失效一次。
 */
object SplashTimeline {
    /** logo 浮现的全部时长。主界面在这之后才挂载，见 [MOUNT_DELAY_MS]。 */
    const val ANIM_MS = 850

    /** 主界面开始组合的时刻。必须晚于 [ANIM_MS]，否则圆环会被钉在半路。 */
    const val MOUNT_DELAY_MS = ANIM_MS + 40

    /** 淡出时长。纯透明度，不做缩放。 */
    const val OUT_MS = 300

    /** 等主界面上屏的上限，超时就直接交权，不能让用户对着 logo 干等。 */
    const val MAX_WAIT_MS = 3_000

    /** 轨道淡入结束点。 */
    private const val RING_END_MS = 260

    /** 进度弧的起止。收尾留 30ms 静止，让弧「停稳」再进入挂载。 */
    const val SWEEP_FROM_MS = 90
    const val SWEEP_TO_MS = 820

    /** 字标起止。 */
    private const val WORD_FROM_MS = 240
    private const val WORD_TO_MS = 780

    private fun seg(t: Float, fromMs: Int, toMs: Int): Float =
        ((t * ANIM_MS - fromMs) / (toMs - fromMs).toFloat()).coerceIn(0f, 1f)

    /** 0 → 260ms：轨道整体淡入。 */
    fun ring(t: Float): Float = seg(t, 0, RING_END_MS)

    /**
     * 90 → 820ms：进度弧扫过 300°，easeInOutCubic。
     *
     * S 形：起步缓缓加速，中段一次扫过去，末段轻收。850ms 的时长下，
     * 纯 easeOut 会让前四分之一时间就跑完九成角度，剩下的看着像停住了。
     */
    fun sweep(t: Float): Float {
        val x = seg(t, SWEEP_FROM_MS, SWEEP_TO_MS)
        return if (x < 0.5f) {
            4f * x * x * x
        } else {
            val u = -2f * x + 2f
            1f - u * u * u / 2f
        }
    }

    /** 240 → 780ms：字标浮现。 */
    fun word(t: Float): Float = seg(t, WORD_FROM_MS, WORD_TO_MS)

    /**
     * 自检行逐条点亮，300ms 起每行错开 45ms。
     *
     * 错开是为了让"正在自检"这件事看得见：四个点同时亮只是装饰，
     * 依次亮才像真的在挨个查。区间整体压在 850ms 内，不拖长启动。
     */
    fun row(t: Float, index: Int): Float =
        seg(t, 300 + index * 45, 640 + index * 45)
}

private val RING_SIZE = 168.dp

/** 虚线内圈的几何是固定的，路径效果只建一次。 */
private val dashEffect: PathEffect by lazy {
    PathEffect.dashPathEffect(floatArrayOf(2f, 11f))
}

/**
 * 启动动画。
 *
 * 性能上有三处是刻意为之，都是为了让车机那种弱 GPU 也别掉帧：
 *
 * 1. **不随时间改字距**。原来的 `letterSpacing` 随进度变化，等于每帧重建一次
 *    Paragraph（文字测量 + 排版 + 断行），一屏两个字就是每帧两次，60fps 下每秒
 *    上百次文本重排——这是「不流畅」最主要的来源。现在字距写死，只做透明度和
 *    6dp 上移，两者都能交给 RenderNode 合成，不碰文本排版。
 * 2. **圆环在绘制阶段读进度**。`Canvas` 的 draw lambda 里读 `progress.value`，
 *    进度变化只让绘制失效，不触发重组、不重新测量布局。
 * 3. **淡出只改透明度，不做缩放**。全屏 RenderNode 改 scale 会让内容重新栅格化，
 *    改 alpha 只是合成一次，成本差一个量级。
 *
 * 任意位置轻触可立刻跳过。
 */
@Composable
fun SplashOverlay(
    contentReady: Boolean,
    onFinish: () -> Unit,
    report: ProbeReport = ProbeReport.Pending,
) {
    val scope = rememberCoroutineScope()
    val finished = remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val out = remember { Animatable(1f) }

    // 参数是 Boolean，闭包里捕获的是启动那一刻的值。必须经 State 转一手才能被观察。
    val ready by rememberUpdatedState(contentReady)

    val ctx = LocalContext.current
    val version = remember(ctx) {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }

    fun finishNow() {
        if (finished.value) return
        finished.value = true
        scope.launch {
            out.animateTo(0f, tween(140))
            onFinish()
        }
    }

    LaunchedEffect(Unit) {
        // 线性推进，让 SplashTimeline 里的毫秒区间和真实时间一一对应
        progress.animateTo(1f, tween(SplashTimeline.ANIM_MS, easing = LinearEasing))

        // 到这里画面已经静止。主界面此时才由 MainActivity 挂载，
        // 组合占住主线程的几百毫秒落在这段静止期里，看不出来。
        withTimeoutOrNull(SplashTimeline.MAX_WAIT_MS.toLong()) {
            snapshotFlow { ready }.first { it }
        }

        // 布局完成到真正上屏还差一两帧，等过去再淡出，避免露出未绘制的一帧
        repeat(3) { withFrameNanos { } }

        out.animateTo(0f, tween(SplashTimeline.OUT_MS))
        if (!finished.value) {
            finished.value = true
            onFinish()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(CarColors.Background)
            // 只在绘制阶段读 out：淡出期间不重组、不重新布局
            .graphicsLayer { alpha = out.value }
            .pointerInput(Unit) {
                detectTapGestures { finishNow() }
            },
        contentAlignment = Alignment.Center,
    ) {
        SplashLive(progress)

        // 左右两栏自检：左栏结论、右栏设备参数。两栏都贴着屏幕两侧，
        // 中间 168dp 留给圆环，互不重叠（见 SplashPanel 的宽度约束）
        SplashPanel({ SplashTimeline.row(progress.value, it) }, report)

        Text(
            if (version.isBlank()) "" else "v$version",
            color = CarColors.TextTertiary.copy(alpha = 0.55f),
            fontSize = 8.sp,
            letterSpacing = 1.5.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 14.dp)
                .graphicsLayer { alpha = SplashTimeline.word(progress.value) },
        )
    }
}

private val PANEL_SIDE = 44.dp
private val PANEL_COLUMN = 208.dp

/**
 * 启动页的系统参数面板。
 *
 * 刻意做得很轻：9sp、低对比、只在绘制阶段改透明度。它是"顺带看一眼"的信息，
 * 不该抢圆环的注意力；也不参与布局动画，位置一次算死。
 */
@Composable
private fun SplashPanel(alphaAt: (Int) -> Float, report: ProbeReport) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = PANEL_SIDE),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ProbeColumn("SELF-CHECK", report.left, alphaAt, Modifier.width(PANEL_COLUMN))
        Spacer(Modifier.weight(1f))
        ProbeColumn("DEVICE", report.right, alphaAt, Modifier.width(PANEL_COLUMN))
    }
}

@Composable
private fun ProbeColumn(
    title: String,
    rows: List<ProbeRow>,
    alphaAt: (Int) -> Float,
    modifier: Modifier,
) {
    Column(modifier) {
        Text(
            title,
            color = CarColors.TextTertiary.copy(alpha = 0.62f),
            fontSize = 7.sp,
            letterSpacing = 2.sp,
            modifier = Modifier.graphicsLayer { alpha = alphaAt(0) },
        )
        Spacer(Modifier.height(7.dp))
        rows.forEachIndexed { i, row ->
            ProbeLine(row) { alphaAt(i) }
        }
    }
}

@Composable
private fun ProbeLine(row: ProbeRow, alpha: () -> Float) {
    val tint = when (row.level) {
        ProbeLevel.OK -> CarColors.Success
        ProbeLevel.WARN -> CarColors.Warning
        ProbeLevel.BAD -> CarColors.Danger
        ProbeLevel.INFO -> CarColors.TextSecondary
        ProbeLevel.WAIT -> CarColors.TextTertiary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .graphicsLayer {
                val a = alpha()
                this.alpha = a
                translationY = (1f - a) * 4.dp.toPx()
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 状态点统一在行首：两栏都靠它扫读，挂在值后面会像被截断的标点
        Box(
            Modifier
                .size(4.dp)
                .background(tint, CircleShape),
        )
        Spacer(Modifier.width(7.dp))
        Text(
            row.label,
            color = CarColors.TextTertiary,
            fontSize = 9.sp,
            letterSpacing = 0.3.sp,
        )
        Spacer(Modifier.weight(1f))
        Text(
            row.value,
            color = tint,
            fontSize = 9.sp,
            letterSpacing = 0.2.sp,
            maxLines = 1,
        )
    }
}

/** 运行时那一份：所有随时间变化的量都在绘制阶段读，不产生重组。 */
@Composable
private fun SplashLive(progress: Animatable<Float, AnimationVector1D>) {
    Box(contentAlignment = Alignment.Center) {
        // 静态几何，只绘制一次
        Canvas(Modifier.size(RING_SIZE)) { drawDashedInner() }

        Canvas(Modifier.size(RING_SIZE)) {
            val t = progress.value
            drawRings(SplashTimeline.ring(t), SplashTimeline.sweep(t))
        }

        Box(
            Modifier.graphicsLayer {
                val w = SplashTimeline.word(progress.value)
                alpha = w
                translationY = (1f - w) * 6.dp.toPx()
            },
        ) {
            SplashWord()
        }
    }
}

/** 截图测试用的那一份：固定帧，直接给值。 */
@Composable
fun SplashMark(
    ringAlpha: Float,
    sweep: Float,
    wordAlpha: Float,
    report: ProbeReport? = null,
    rowAlpha: (Int) -> Float = { 1f },
) {
    Box(contentAlignment = Alignment.Center) {
        if (report != null) SplashPanel(rowAlpha, report)
        Canvas(Modifier.size(RING_SIZE)) { drawDashedInner() }
        Canvas(Modifier.size(RING_SIZE)) { drawRings(ringAlpha, sweep) }
        Box(
            Modifier.graphicsLayer {
                alpha = wordAlpha
                translationY = (1f - wordAlpha) * 6.dp.toPx()
            },
        ) {
            SplashWord()
        }
    }
}

@Composable
private fun SplashWord() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            "CAROS",
            color = CarColors.TextPrimary,
            fontSize = 21.sp,
            fontWeight = FontWeight.SemiBold,
            // 字距固定。让它随动画变化等于每帧重建 Paragraph，是上一版卡顿的主因
            letterSpacing = 6.sp,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "车机仪表盘",
            color = CarColors.TextSecondary.copy(alpha = 0.82f),
            fontSize = 8.sp,
            letterSpacing = 3.sp,
        )
    }
}

private fun DrawScope.drawRings(ringAlpha: Float, sweep: Float) {
    val track = 2.dp.toPx()
    val rect = Rect(track, track, size.width - track, size.height - track)

    // 底层轨道：整圈，压得很淡，只用来交代「还差多少」
    drawArc(
        color = CarColors.Outline.copy(alpha = 0.40f * ringAlpha),
        startAngle = -90f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = rect.topLeft,
        size = rect.size,
        style = Stroke(width = track),
    )

    // 进度弧：300° 收口，留 60° 缺口，避免看起来像在转圈的加载态
    drawArc(
        color = CarColors.Accent.copy(alpha = ringAlpha),
        startAngle = -90f,
        sweepAngle = 300f * sweep.coerceIn(0f, 1f),
        useCenter = false,
        topLeft = rect.topLeft,
        size = rect.size,
        style = Stroke(width = track * 1.7f, cap = StrokeCap.Round),
    )
}

private fun DrawScope.drawDashedInner() {
    val inset = 16.dp.toPx()
    val inner = Rect(inset, inset, size.width - inset, size.height - inset)
    drawArc(
        color = CarColors.Accent.copy(alpha = 0.14f),
        startAngle = 0f,
        sweepAngle = 360f,
        useCenter = false,
        topLeft = inner.topLeft,
        size = inner.size,
        style = Stroke(width = 1.dp.toPx(), pathEffect = dashEffect),
    )
}
