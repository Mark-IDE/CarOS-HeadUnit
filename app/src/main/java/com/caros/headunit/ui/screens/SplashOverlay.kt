package com.caros.headunit.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caros.headunit.ui.theme.CarColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 启动动画。
 *
 * 时间刻意压在 1.5 秒内：这是「上车就要走」的场景，动画再好也不该让人等。
 * 主界面在它下面已经组合完成，淡出后是直接露出来，不是再加载一次。
 * 任意位置轻触可立刻跳过。
 */
@Composable
fun SplashOverlay(onFinish: () -> Unit) {
    val scope = rememberCoroutineScope()
    val finished = remember { mutableStateOf(false) }

    val ringAlpha = remember { Animatable(0f) }
    val sweep = remember { Animatable(0f) }
    val wordAlpha = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }

    val ctx = LocalContext.current
    val version = remember(ctx) {
        runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull().orEmpty()
    }

    fun finishNow(animated: Boolean) {
        if (finished.value) return
        finished.value = true
        if (!animated) {
            onFinish()
            return
        }
        scope.launch {
            fade.animateTo(0f, tween(180))
            onFinish()
        }
    }

    LaunchedEffect(Unit) {
        launch { ringAlpha.animateTo(1f, tween(240)) }
        launch {
            sweep.animateTo(
                1f,
                tween(
                    durationMillis = 900,
                    delayMillis = 120,
                    easing = CubicBezierEasing(0.22f, 1f, 0.32f, 1f),
                ),
            )
        }
        launch { wordAlpha.animateTo(1f, tween(560, delayMillis = 420)) }
        delay(1_200)
        fade.animateTo(0f, tween(360))
        // 主动淡出跑完再交权，避免动画被中途掐断
        if (!finished.value) {
            finished.value = true
            onFinish()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(CarColors.Background)
            .graphicsLayer {
                alpha = fade.value
                val s = 1f + (1f - fade.value) * 0.04f
                scaleX = s
                scaleY = s
            }
            .pointerInput(Unit) {
                detectTapGestures { finishNow(animated = true) }
            },
        contentAlignment = Alignment.Center,
    ) {
        SplashMark(
            ringAlpha = ringAlpha.value,
            sweep = sweep.value,
            wordAlpha = wordAlpha.value,
        )

        Text(
            if (version.isBlank()) "" else "v$version",
            color = CarColors.TextTertiary.copy(alpha = 0.55f * wordAlpha.value),
            fontSize = 8.sp,
            letterSpacing = 1.5.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 18.dp, bottom = 14.dp),
        )
    }
}

/** 拆出来是为了能被截图测试单独渲染某一帧（动画本身没法在单测里跑）。 */
@Composable
fun SplashMark(ringAlpha: Float, sweep: Float, wordAlpha: Float) {
    Box(contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(168.dp)) {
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

            // 内圈虚线：给动画一层机械表盘的质感，不做装饰性光晕
            val inset = 16.dp.toPx()
            val inner = Rect(inset, inset, size.width - inset, size.height - inset)
            drawArc(
                color = CarColors.Accent.copy(alpha = 0.14f * ringAlpha),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = inner.topLeft,
                size = inner.size,
                style = Stroke(
                    width = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 11f)),
                ),
            )
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                "CAROS",
                color = CarColors.TextPrimary.copy(alpha = wordAlpha),
                fontSize = 21.sp,
                fontWeight = FontWeight.SemiBold,
                // 字距从 12 收到 5：比单纯淡入更有「锁定」的感觉
                letterSpacing = (12f - 7f * wordAlpha).sp,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "车机仪表盘",
                color = CarColors.TextSecondary.copy(alpha = wordAlpha * 0.82f),
                fontSize = 8.sp,
                letterSpacing = 3.sp,
            )
        }
    }
}
