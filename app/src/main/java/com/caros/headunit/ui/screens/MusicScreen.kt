package com.caros.headunit.ui.screens

import android.content.ContentUris
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.media.MediaPlayer
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.media.MediaBridge
import com.caros.headunit.media.NeteaseBrowser
import com.caros.headunit.data.lyrics.Lyrics
import com.caros.headunit.data.lyrics.LyricsRepository
import com.caros.headunit.media.NeteaseMusic
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.components.LyricsPanel
import com.caros.headunit.ui.components.SectionTitle
import com.caros.headunit.ui.components.StatusPill
import com.caros.headunit.ui.theme.CarColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private data class Track(val title: String, val artist: String, val uri: String, val durationMs: Long)

private enum class MusicSource(val label: String) { LOCAL("本地"), NETEASE("网易云") }

private val NeteaseRed = Color(0xFFE60026)
private val NeteasePink = Color(0xFFFF6B81)

private fun loadTracks(ctx: Context): List<Track> {
    val out = mutableListOf<Track>()
    runCatching {
        val cursor = ctx.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION),
            "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            null,
            "${MediaStore.Audio.Media.TITLE} ASC",
        )
        cursor?.use { c ->
            val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            while (c.moveToNext()) {
                val id = c.getLong(idCol)
                val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                out.add(
                    Track(
                        title = c.getString(titleCol) ?: "未知曲目",
                        artist = c.getString(artistCol) ?: "未知艺术家",
                        uri = uri.toString(),
                        durationMs = c.getLong(durCol),
                    )
                )
            }
        }
    }
    return out
}

@Composable
fun MusicScreen(modifier: Modifier = Modifier) {
    var source by remember { mutableStateOf(MusicSource.LOCAL) }

    Column(
        modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitle("音乐", modifier = Modifier.weight(1f), compact = true)
            SourceTabs(source) { source = it }
        }

        when (source) {
            MusicSource.LOCAL -> LocalMusicPane(Modifier.weight(1f), onOpenNetease = { source = MusicSource.NETEASE })
            MusicSource.NETEASE -> NeteasePane(Modifier.weight(1f))
        }
    }
}

@Composable
private fun SourceTabs(current: MusicSource, onPick: (MusicSource) -> Unit) {
    Row(
        Modifier.clip(CircleShape).background(CarColors.Surface).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        MusicSource.entries.forEach { s ->
            val active = s == current
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (active) CarColors.Accent else Color.Transparent)
                    .clickable { onPick(s) }
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            ) {
                Text(
                    s.label,
                    color = if (active) Color(0xFF00141A) else CarColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/* ------------------------------ 本地音乐 ------------------------------ */

@Composable
private fun LocalMusicPane(modifier: Modifier, onOpenNetease: () -> Unit) {
    val ctx = LocalContext.current
    val tracks = remember { loadTracks(ctx) }
    var currentIndex by remember { mutableStateOf(-1) }
    var playing by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { player?.release() }
            player = null
        }
    }

    fun playAt(index: Int) {
        if (index !in tracks.indices) return
        runCatching {
            player?.release()
            val mp = MediaPlayer().apply {
                setDataSource(ctx, android.net.Uri.parse(tracks[index].uri))
                prepare()
                setOnCompletionListener { playing = false }
                start()
            }
            player = mp
            currentIndex = index
            playing = true
        }.onFailure { playing = false }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CarCard(Modifier.fillMaxWidth(), padding = 12) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(50.dp).clip(RoundedCornerShape(14.dp)).background(CarColors.AccentDim.copy(alpha = 0.25f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Filled.MusicNote, null, tint = CarColors.Accent, modifier = Modifier.size(24.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(
                        if (currentIndex in tracks.indices) tracks[currentIndex].title else "未选择曲目",
                        color = CarColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (currentIndex in tracks.indices) tracks[currentIndex].artist else "从下方列表选择一首播放",
                        color = CarColors.TextSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { if (currentIndex > 0) playAt(currentIndex - 1) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.SkipPrevious, "上一首", tint = CarColors.TextPrimary, modifier = Modifier.size(22.dp))
                }
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(CarColors.Accent).clickable {
                        if (playing) { player?.pause(); playing = false }
                        else if (player != null) { player?.start(); playing = true }
                        else if (tracks.isNotEmpty()) playAt(if (currentIndex in tracks.indices) currentIndex else 0)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        "播放",
                        tint = Color(0xFF00141A),
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(onClick = {
                    if (currentIndex < tracks.size - 1) playAt(currentIndex + 1) else if (tracks.isNotEmpty()) playAt(0)
                }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.SkipNext, "下一首", tint = CarColors.TextPrimary, modifier = Modifier.size(22.dp))
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            CarCard(Modifier.weight(1.15f).fillMaxHeight(), padding = 10) {
                if (tracks.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(Icons.Filled.MusicNote, null, tint = CarColors.TextTertiary, modifier = Modifier.size(30.dp))
                        Text("车机未发现本地音乐", color = CarColors.TextSecondary, fontSize = 12.sp)
                        Row(
                            Modifier
                                .clip(CircleShape)
                                .background(CarColors.Accent.copy(alpha = 0.14f))
                                .clickable(onClick = onOpenNetease)
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("切到「网易云」遥控播放", color = CarColors.Accent, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                            Text("›", color = CarColors.Accent, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    itemsIndexed(tracks) { index, t ->
                        val active = index == currentIndex
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (active) CarColors.Accent.copy(alpha = 0.12f) else Color.Transparent)
                                .clickable { playAt(index) }
                                .padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                "%02d".format(index + 1),
                                color = if (active) CarColors.Accent else CarColors.TextTertiary,
                                fontSize = 10.5.sp,
                            )
                            Column(Modifier.weight(1f)) {
                                Text(t.title, color = CarColors.TextPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(t.artist, color = CarColors.TextTertiary, fontSize = 9.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(formatMs(t.durationMs), color = CarColors.TextSecondary, fontSize = 9.5.sp)
                        }
                    }
                }
            }
            }
            LocalLyricsCard(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                ctx = ctx,
                track = tracks.getOrNull(currentIndex),
                player = player,
                playing = playing,
            )
        }
    }
}

/* ------------------------------ 网易云音乐 ------------------------------ */

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun NeteasePane(modifier: Modifier) {
    val ctx = LocalContext.current
    val installed = remember { NeteaseMusic.isInstalled(ctx) }
    var keyword by remember { mutableStateOf("") }
    val keyboard = LocalSoftwareKeyboardController.current

    // 通知使用权在系统设置里授予，回到本页时需要重新检查。
    val lifecycleOwner = LocalLifecycleOwner.current
    var mediaAccess by remember { mutableStateOf(NeteaseMusic.isMediaAccessGranted(ctx)) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                mediaAccess = NeteaseMusic.isMediaAccessGranted(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var browserState by remember { mutableStateOf(NeteaseBrowser.state) }
    val bridgeOn by MediaBridge.connected.collectAsStateWithLifecycle()
    val sessionCount by MediaBridge.sessionCount.collectAsStateWithLifecycle()
    val channel by MediaBridge.channel.collectAsStateWithLifecycle()
    val np by MediaBridge.nowPlaying.collectAsStateWithLifecycle()

    // 进入本页后每 3 秒探测一次：服务被系统回收、会话在连接后才创建，都能自愈。
    LaunchedEffect(Unit) {
        while (true) {
            withContext(Dispatchers.IO) { MediaBridge.probe(ctx) }
            browserState = NeteaseBrowser.state
            delay(3000)
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        NowPlayingCard(installed = installed, mediaAccess = mediaAccess, ctx = ctx)

        // 诊断条：把"到底卡在哪一步"直接写在界面上，不用猜
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val (dotColor, label) = when {
                !installed -> CarColors.Danger to "未安装网易云"
                np != null && channel == "notification" -> CarColors.Warning to "仅读到通知 · 会话不可见"
                np != null -> CarColors.Success to "会话已接管"
                bridgeOn -> CarColors.Warning to "已授权，但系统未暴露会话"
                !mediaAccess && browserState == "unsupported" -> CarColors.Warning to "未授权 · 免权限通道不可用"
                !mediaAccess -> CarColors.Warning to "未授予通知使用权"
                else -> CarColors.Warning to "已授权 · 服务未绑定"
            }
            StatusPill(label, dotColor)
            Text(
                when {
                    !installed -> "装好并登录后即可遥控"
                    np != null && channel == "notification" -> "歌名来自通知，播放/切歌仍可用"
                    np != null -> "状态来自系统会话，实时同步"
                    !mediaAccess && browserState == "unsupported" ->
                        "网易云没有开放车机接口，只能走通知使用权"
                    !mediaAccess -> "点右侧开启，或先试「修复连接」"
                    bridgeOn -> "先在网易云里点一次播放，再回来"
                    else -> "点「修复连接」重建；仍不行就把通知使用权开关关掉再打开"
                },
                color = CarColors.TextTertiary,
                fontSize = 9.5.sp,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(
                        if (!bridgeOn) CarColors.Warning.copy(alpha = 0.16f) else CarColors.SurfaceHigh
                    )
                    .clickable {
                        if (bridgeOn) {
                            MediaBridge.probe(ctx)
                        } else {
                            // 强制清空旧会话、重建两条通道，并立刻复查授权状态
                            MediaBridge.reconnect(ctx)
                            mediaAccess = NeteaseMusic.isMediaAccessGranted(ctx)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    if (bridgeOn) "重新检测" else "修复连接",
                    color = if (bridgeOn) CarColors.TextSecondary else CarColors.Warning,
                    fontSize = 9.5.sp,
                    fontWeight = if (bridgeOn) FontWeight.Normal else FontWeight.SemiBold,
                )
            }
            if (sessionCount > 0) {
                Text("$sessionCount 个会话", color = CarColors.TextTertiary, fontSize = 9.sp)
            }
            // 网易云歌词靠 songId 才能精准命中，读不到时会退化为按歌名搜索。
            val songId = np?.songId
            Text(
                if (songId != null) "歌曲ID $songId" else "未读到歌曲ID",
                color = if (songId != null) CarColors.Success.copy(alpha = 0.85f)
                else CarColors.TextTertiary,
                fontSize = 9.sp,
            )
        }

        if (!installed) {
            MediaAccessBanner(
                text = "车机未安装网易云音乐，装好并登录后即可在此遥控播放",
                actionLabel = "去下载",
                onAction = { NeteaseMusic.downloadPage(ctx) },
            )
        }
        if (installed && !mediaAccess && np == null && !bridgeOn) {
            MediaAccessBanner(
                text = "免权限通道没接通，可开启「通知使用权」作为第二条通道",
                actionLabel = "去开启",
                onAction = { NeteaseMusic.openMediaAccessSettings(ctx) },
            )
        }

        // 快捷入口
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NeteaseEntry("每日推荐", Icons.Filled.Today, Modifier.weight(1f)) { NeteaseMusic.dailyRecommend(ctx) }
            NeteaseEntry("我喜欢的", Icons.Filled.Favorite, Modifier.weight(1f)) { NeteaseMusic.likedMusic(ctx) }
            NeteaseEntry("私人 FM", Icons.Filled.Radio, Modifier.weight(1f)) { NeteaseMusic.personalFm(ctx) }
            NeteaseEntry("打开 App", Icons.Filled.Cloud, Modifier.weight(1f)) { NeteaseMusic.launchHome(ctx) }
        }

        // 搜索
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(CarColors.Surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Filled.Search, null, tint = CarColors.TextTertiary, modifier = Modifier.size(18.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (keyword.isEmpty()) {
                    Text("在网易云搜索歌曲 / 歌手", color = CarColors.TextTertiary, fontSize = 12.sp)
                }
                BasicTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    textStyle = TextStyle(color = CarColors.TextPrimary, fontSize = 13.sp),
                    cursorBrush = SolidColor(CarColors.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(if (keyword.isBlank()) CarColors.SurfaceHigh else NeteaseRed)
                    .clickable {
                        if (keyword.isNotBlank()) {
                            keyboard?.hide()
                            NeteaseMusic.search(ctx, keyword)
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                Text(
                    "搜索",
                    color = if (keyword.isBlank()) CarColors.TextTertiary else Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // 歌词：整块剩余空间给歌词，说明文字收进空态
        LyricsCard(
            modifier = Modifier.fillMaxWidth().weight(1f),
            np = np,
            installed = installed,
            bridgeOn = bridgeOn,
        )
    }
}

/**
 * 歌词卡片：负责取词、导入、跟随。
 *
 * 来源顺序为「内存/磁盘缓存 → 文件内嵌 → LRCLIB 公开库」，
 * 取不到就如实显示空态，并给出手动导入 .lrc 的入口。
 */
@Composable
private fun LyricsCard(
    modifier: Modifier,
    np: com.caros.headunit.media.NowPlaying?,
    installed: Boolean,
    bridgeOn: Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var lyrics by remember { mutableStateOf<Lyrics?>(null) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableStateOf(0) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    val title = np?.title?.takeIf { it.isNotBlank() }
    val artist = np?.artist.orEmpty()

    // 500ms 推进一次，高亮跟手且开销可忽略
    LaunchedEffect(np?.playing, title) {
        while (np?.playing == true) {
            nowMs = System.currentTimeMillis()
            delay(500)
        }
        nowMs = System.currentTimeMillis()
    }

    // songId 变了也要重取：同名的现场版/录音室版 id 不同，歌词也不同。
    LaunchedEffect(title, artist, np?.songId, reload) {
        val t = title
        if (t == null) {
            lyrics = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        lyrics = LyricsRepository.load(
            title = t,
            artist = artist,
            durationMs = np?.durationMs ?: 0L,
            neteaseId = np?.songId,
        )
        loading = false
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val t = title
        if (uri != null && t != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use {
                            LyricsRepository.decode(it.readBytes())
                        }
                    }.getOrNull()
                }
                if (!raw.isNullOrBlank()) {
                    LyricsRepository.saveLocal(t, artist, raw)?.let { lyrics = it }
                }
            }
        }
    }

    LyricsPanel(
        lyrics = lyrics,
        loading = loading,
        positionMs = np?.estimatedPositionMs(nowMs) ?: 0L,
        modifier = modifier,
        emptyTitle = when {
            !installed -> "未安装网易云音乐"
            title == null -> "还没有正在播放的歌曲"
            else -> "没找到这首歌的歌词"
        },
        emptyHint = when {
            !installed -> "装好并播放后，这里会自动匹配歌词"
            title == null -> "在网易云里播放后会自动匹配；也可以导入 .lrc"
            bridgeOn -> "依次尝试网易云、LRCLIB，都没有时可手动导入 .lrc"
            else -> "先让上面的播放状态同步过来，歌词才会跟着走"
        },
        onSeek = { ms -> if (np?.canSeek == true) MediaBridge.seekTo(ms) },
        actions = {
            if (title != null) {
                TextChip("导入 LRC") { importer.launch(arrayOf("*/*")) }
            }
            if (title != null && lyrics == null && !loading) {
                TextChip("重试") { reload++ }
            }
        },
    )
}

/** 本地音乐的歌词：优先读文件内嵌，其次查公开库。 */
@Composable
private fun LocalLyricsCard(
    modifier: Modifier,
    ctx: Context,
    track: Track?,
    player: MediaPlayer?,
    playing: Boolean,
) {
    var lyrics by remember { mutableStateOf<Lyrics?>(null) }
    var loading by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    val currentPlayer by rememberUpdatedState(player)
    val scope = rememberCoroutineScope()

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val t = track
        if (uri != null && t != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use {
                            LyricsRepository.decode(it.readBytes())
                        }
                    }.getOrNull()
                }
                if (!raw.isNullOrBlank()) {
                    LyricsRepository.saveLocal(t.title, t.artist, raw)?.let { lyrics = it }
                }
            }
        }
    }

    LaunchedEffect(track?.uri) {
        val t = track
        if (t == null) {
            lyrics = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        lyrics = LyricsRepository.load(t.title, t.artist, t.durationMs)
        loading = false
    }

    val isPlaying by rememberUpdatedState(playing)
    LaunchedEffect(track?.uri) {
        while (true) {
            if (isPlaying) {
                pos = runCatching { currentPlayer?.currentPosition?.toLong() ?: 0L }.getOrDefault(0L)
            }
            delay(500)
        }
    }

    LyricsPanel(
        lyrics = lyrics,
        loading = loading,
        positionMs = pos,
        modifier = modifier,
        emptyTitle = if (track == null) "未选择曲目" else "没找到这首歌的歌词",
        emptyHint = if (track == null) "从左边选一首开始播放" else "按歌名和歌手匹配公开歌词库，也可手动导入 .lrc",
        actions = {
            if (track != null) {
                TextChip("导入 LRC") { importer.launch(arrayOf("*/*")) }
            }
        },
    )
}

/** 歌词面板头部的轻量按钮。 */
@Composable
private fun TextChip(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(CircleShape)
            .background(CarColors.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = CarColors.TextSecondary, fontSize = 9.sp)
    }
}

/** 正在播放卡片：真实读取 MediaSession；未播放时显示占位，避免布局跳动。 */
@Composable
private fun NowPlayingCard(installed: Boolean, mediaAccess: Boolean, ctx: Context) {
    val np by MediaBridge.nowPlaying.collectAsStateWithLifecycle()
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(np?.playing, np?.title) {
        while (np?.playing == true) {
            nowMs = System.currentTimeMillis()
            delay(1000)
        }
    }

    val duration = np?.durationMs ?: 0L
    val position = np?.estimatedPositionMs(nowMs) ?: 0L
    val fraction = if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
    val title = np?.title?.takeIf { it.isNotBlank() }
    val artist = np?.artist?.takeIf { it.isNotBlank() }

    CarCard(Modifier.fillMaxWidth(), padding = 10) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier.size(48.dp).clip(RoundedCornerShape(12.dp))
                        .background(NeteaseRed.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    val art = np?.artwork
                    if (art != null) {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Icon(Icons.Filled.Cloud, null, tint = NeteasePink, modifier = Modifier.size(22.dp))
                    }
                }

                Column(Modifier.weight(1f)) {
                    Text(
                        title ?: "网易云未在播放",
                        color = CarColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        artist ?: when {
                            !installed -> "未安装网易云音乐"
                            !mediaAccess -> "开启通知使用权后自动同步"
                            else -> "打开网易云播放，这里会同步"
                        },
                        color = CarColors.TextSecondary,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                IconButton(
                    onClick = { MediaBridge.previous(ctx) },
                    enabled = np != null || mediaAccess,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Filled.SkipPrevious, "上一首",
                        tint = if (np != null || mediaAccess) CarColors.TextPrimary else CarColors.TextTertiary,
                        modifier = Modifier.size(19.dp),
                    )
                }
                val snap = np
                if (snap != null) {
                    Box(
                        Modifier.size(38.dp).clip(CircleShape)
                            .background(NeteaseRed)
                            .clickable { MediaBridge.toggle(ctx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (snap.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            "播放/暂停",
                            tint = Color.White,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                } else {
                    // 状态未知时不给「猜」的按钮：播放、暂停各一个，语义明确，发的是
                    // KEYCODE_MEDIA_PLAY / KEYCODE_MEDIA_PAUSE 而不是 toggle。
                    Box(
                        Modifier.size(34.dp).clip(CircleShape)
                            .background(CarColors.SurfaceHigh)
                            .clickable { MediaBridge.play(ctx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.PlayArrow, "播放",
                            tint = CarColors.TextPrimary, modifier = Modifier.size(19.dp),
                        )
                    }
                    Box(
                        Modifier.size(34.dp).clip(CircleShape)
                            .background(CarColors.SurfaceHigh)
                            .clickable { MediaBridge.pause(ctx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.Pause, "暂停",
                            tint = CarColors.TextPrimary, modifier = Modifier.size(19.dp),
                        )
                    }
                }
                IconButton(
                    onClick = { MediaBridge.next(ctx) },
                    enabled = np != null || mediaAccess,
                    modifier = Modifier.size(30.dp),
                ) {
                    Icon(
                        Icons.Filled.SkipNext, "下一首",
                        tint = if (np != null || mediaAccess) CarColors.TextPrimary else CarColors.TextTertiary,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }

            // 进度：点击可跳转（需播放器支持 ACTION_SEEK_TO）
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(formatMs(position), color = CarColors.TextTertiary, fontSize = 9.sp)
                Box(
                    Modifier
                        .weight(1f)
                        .height(12.dp)
                        .pointerInput(duration, np?.canSeek) {
                            if (duration > 0L && np?.canSeek == true) {
                                detectTapGestures { offset ->
                                    val f = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    MediaBridge.seekTo((duration * f).toLong())
                                }
                            }
                        },
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Box(
                        Modifier.fillMaxWidth().height(3.dp).clip(CircleShape)
                            .background(CarColors.SurfaceHigh),
                    ) {
                        Box(
                            Modifier.fillMaxWidth(fraction).fillMaxHeight().clip(CircleShape)
                                .background(NeteasePink),
                        )
                    }
                }
                Text(formatMs(duration), color = CarColors.TextTertiary, fontSize = 9.sp)
            }
        }
    }
}

/** 未授予通知使用权时的引导条。 */
@Composable
private fun MediaAccessBanner(text: String, actionLabel: String, onAction: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CarColors.Warning.copy(alpha = 0.12f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Info, null, tint = CarColors.Warning, modifier = Modifier.size(15.dp))
        Text(
            text,
            color = CarColors.TextSecondary,
            fontSize = 10.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(
            Modifier
                .clip(CircleShape)
                .background(CarColors.Warning)
                .clickable(onClick = onAction)
                .padding(horizontal = 12.dp, vertical = 5.dp),
        ) {
            Text(actionLabel, color = Color(0xFF1A1200), fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun NeteaseEntry(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(CarColors.Surface)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = NeteasePink, modifier = Modifier.size(20.dp))
        Text(label, color = CarColors.TextPrimary, fontSize = 10.5.sp, maxLines = 1)
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000).toInt()
    val m = totalSec / 60
    val s = totalSec % 60
    return "%d:%02d".format(m, s)
}
