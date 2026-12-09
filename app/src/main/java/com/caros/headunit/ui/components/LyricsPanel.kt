package com.caros.headunit.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.caros.headunit.data.lyrics.Lyrics
import com.caros.headunit.ui.theme.CarColors

private val LINE_HEIGHT = 32.dp

/**
 * 歌词面板：标题行 + 逐行歌词。
 *
 * 有逐行时间戳时按播放进度自动滚动并高亮当前行；只有纯文本时只做静态展示，
 * 不假装同步（错误的高亮比不高亮更糟）。点某一行可跳转到该句。
 */
@Composable
fun LyricsPanel(
    lyrics: Lyrics?,
    loading: Boolean,
    positionMs: Long,
    modifier: Modifier = Modifier,
    emptyTitle: String = "暂无歌词",
    emptyHint: String = "",
    onSeek: ((Long) -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Box(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CarColors.Surface),
    ) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "歌词",
                    color = CarColors.TextTertiary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium,
                    letterSpacing = 0.8.sp,
                )
                lyrics?.source?.label?.takeIf { it.isNotEmpty() }?.let {
                    Text(
                        "· $it",
                        color = CarColors.TextTertiary.copy(alpha = 0.75f),
                        fontSize = 9.sp,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                actions()
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when {
                    lyrics == null && loading -> LyricsEmpty("正在匹配歌词…", "按歌名 + 歌手 + 时长在公开歌词库中查找")
                    lyrics == null -> LyricsEmpty(emptyTitle, emptyHint)
                    else -> LyricList(lyrics, positionMs, onSeek, Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun LyricList(
    lyrics: Lyrics,
    positionMs: Long,
    onSeek: ((Long) -> Unit)?,
    modifier: Modifier,
) {
    val current = lyrics.indexAt(positionMs)
    val scroll = rememberScrollState()
    val density = LocalDensity.current
    val lineHeightPx = with(density) { LINE_HEIGHT.toPx() }
    var viewportPx by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(current) {
        if (current >= 0 && viewportPx > 0f) {
            val target = current * lineHeightPx - viewportPx / 2f + lineHeightPx / 2f
            scroll.animateScrollTo(target.coerceAtLeast(0f).toInt())
        }
    }

    val halfViewport = with(density) { (viewportPx / 2f).toDp() }

    Box(modifier.onSizeChanged { viewportPx = it.height.toFloat() }) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Spacer(Modifier.height(halfViewport))
            lyrics.lines.forEachIndexed { index, line ->
                val active = index == current
                val clickable = onSeek != null && lyrics.synced && line.timeMs >= 0
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(LINE_HEIGHT)
                        .clickable(enabled = clickable) { onSeek?.invoke(line.timeMs) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        line.text.ifBlank { "♪" },
                        color = if (active) CarColors.Accent else CarColors.TextTertiary,
                        fontSize = if (active) 16.sp else 12.5.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Spacer(Modifier.height(halfViewport))
        }
    }
}

@Composable
private fun LyricsEmpty(title: String, hint: String) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Filled.MusicNote,
            null,
            tint = CarColors.TextTertiary.copy(alpha = 0.7f),
            modifier = Modifier.size(26.dp),
        )
        Spacer(Modifier.height(6.dp))
        Text(title, color = CarColors.TextSecondary, fontSize = 12.sp)
        if (hint.isNotEmpty()) {
            Spacer(Modifier.height(3.dp))
            Text(
                hint,
                color = CarColors.TextTertiary,
                fontSize = 9.5.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}
