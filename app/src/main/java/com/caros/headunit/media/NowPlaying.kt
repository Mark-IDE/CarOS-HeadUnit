package com.caros.headunit.media

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 系统媒体会话当前播放内容（只读快照）。
 *
 * 数据来自 [MediaController]，因此显示的是**播放器真实状态**：
 * 网易云在被操控时（用户点 App 或车机按钮）会更新 MediaSession，
 * 这里随即收到回调，不存在"播放了但界面没反应"。
 */
data class NowPlaying(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val artwork: Bitmap?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val updatedAtMs: Long,
    val stateLabel: String,
    val canPrev: Boolean,
    val canNext: Boolean,
    val canSeek: Boolean,
    /**
     * 播放器上报的歌曲 id（网易云即 songId）。多数曲目能从 `MediaMetadata` 里读到，
     * 读不到时为 null，歌词会退化为按歌名搜索。
     */
    val songId: Long? = null,
) {
    val isNetease: Boolean get() = packageName == NeteaseMusic.PACKAGE_NAME
    val isBuffering: Boolean get() = stateLabel == "缓冲中"
    val hasContent: Boolean get() = title.isNotBlank()

    /** 播放中按经过时间推算进度，避免界面卡在回调那一刻。 */
    fun estimatedPositionMs(now: Long = System.currentTimeMillis()): Long {
        if (!playing) return positionMs
        val advanced = positionMs + (now - updatedAtMs).coerceAtLeast(0L)
        return if (durationMs > 0L) advanced.coerceAtMost(durationMs) else advanced
    }
}

/**
 * 媒体会话桥：把系统里任何实现了 MediaSession 的播放器（这里是网易云）
 * 的状态与控制暴露给 Compose。
 *
 * 三条通道，依次兜底：
 * 1. 通知使用权 + [android.media.session.MediaSessionManager.getActiveSessions]（标准路径）；
 * 2. 通知里的 `EXTRA_MEDIA_SESSION` token —— 有些车机/ROM 不把第三方播放器暴露在
 *    active sessions 里，但通知里带着 token，可以据此直接建 [MediaController]；
 * 3. 媒体按键（[AudioManager.dispatchMediaKeyEvent]）—— 连会话都拿不到时，
 *    至少还能让播放/暂停/切歌真正生效。
 */
object MediaBridge {

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    /** 监听服务是否已被系统绑定（等价于通知使用权已授予且服务在跑）。 */
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    /** 当前可见的媒体会话数量，用于界面诊断「到底有没有会话」。 */
    private val _sessionCount = MutableStateFlow(0)
    val sessionCount: StateFlow<Int> = _sessionCount.asStateFlow()

    /** 最近一次拿到会话的方式：session / token / none，界面用来解释状态。 */
    private val _channel = MutableStateFlow("none")
    val channel: StateFlow<String> = _channel.asStateFlow()

    private var controller: MediaController? = null

    /** 供 [NeteaseBrowser] 建控制器时复用，避免到处传 Context。 */
    @Volatile
    var appContext: Context? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private var lastRebindMs = 0L

    /** 会话快照与通知快照分开存：会话拿不到时，至少还能显示通知里的歌名。 */
    private var sessionSnap: NowPlaying? = null
    private var notifSnap: NowPlaying? = null

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onSessionDestroyed() {
            controller = null
            sessionSnap = null
            emit()
        }
    }

    /** 会话列表变化（切换播放器、被系统回收等）。优先选网易云，其次选正在播的。 */
    fun onSessions(controllers: List<MediaController>) {
        _connected.value = true
        _sessionCount.value = controllers.size
        val target = controllers.firstOrNull { it.packageName == NeteaseMusic.PACKAGE_NAME }
            ?: controllers.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: controllers.firstOrNull()
        if (target == null) {
            if (controller == null) {
                sessionSnap = null
                emit()
            }
            return
        }
        if (controller?.sessionToken == target.sessionToken && controller?.packageName == target.packageName) {
            publish()
            return
        }
        attach(target, "session")
    }

    /**
     * 从通知携带的 token 建控制器。
     *
     * 部分车机 ROM 的 `getActiveSessions` 只返回系统播放器，但网易云通知里带着
     * `Notification.EXTRA_MEDIA_SESSION`，拿到 token 后同样能读状态、发控制指令。
     */
    fun attachToken(context: Context, token: MediaSession.Token) {
        if (controller?.sessionToken == token) {
            publish()
            return
        }
        val c = runCatching { MediaController(context, token) }.getOrNull() ?: return
        attach(c, "token")
    }

    /**
     * 主动探测一次：界面每次进入、以及每 3 秒轮询时调用。
     *
     * 解决两类"播放了但没反应"：
     * - 服务被系统回收，回调不再来 → 请求 rebind；
     * - 会话在服务连上之后才创建，监听器没触发 → 直接再查一次 active sessions。
     */
    fun probe(context: Context) {
        appContext = context.applicationContext

        // 通道一：直连网易云的 MediaBrowserService（不需要任何权限）。
        NeteaseBrowser.connect(context)

        // 通道二：通知使用权 + 监听服务。
        val refreshed = NeteaseMediaListenerService.requestRefresh()

        if (controller != null) {
            publish()
            return
        }
        if (!refreshed && System.currentTimeMillis() - lastRebindMs > 10_000L) {
            lastRebindMs = System.currentTimeMillis()
            runCatching {
                NotificationListenerService.requestRebind(
                    ComponentName(context, NeteaseMediaListenerService::class.java)
                )
            }
        }
    }

    /**
     * 用户点「修复连接」：清掉旧控制器，强制重建两条通道。
     * 有些 ROM 只在服务被重新绑定时才刷新会话列表，所以这里 bypass 节流。
     */
    fun reconnect(context: Context) {
        appContext = context.applicationContext
        detach()
        _channel.value = "none"
        _connected.value = false
        lastRebindMs = 0L
        runCatching {
            NotificationListenerService.requestRebind(
                ComponentName(context, NeteaseMediaListenerService::class.java)
            )
        }
        NeteaseBrowser.disconnect()
        NeteaseBrowser.connect(context, force = true)
        NeteaseMediaListenerService.requestRefresh()
    }

    /**
     * 通知兜底：部分车机 ROM 的 active sessions 里根本没有第三方播放器，
     * 但网易云的通知里带着歌名/歌手/封面。这里只做"显示"，不猜播放状态。
     */
    fun offerNotification(packageName: String, title: String?, text: String?, artwork: Bitmap?) {
        if (sessionSnap?.hasContent == true) return
        if (title.isNullOrBlank()) return
        notifSnap = NowPlaying(
            packageName = packageName,
            title = title,
            artist = text.orEmpty(),
            album = "",
            artwork = artwork,
            playing = false,
            positionMs = 0L,
            durationMs = 0L,
            updatedAtMs = System.currentTimeMillis(),
            stateLabel = "通知同步",
            canPrev = true,
            canNext = true,
            canSeek = false,
        )
        _channel.value = "notification"
        emit()
    }

    fun clearNotification(packageName: String) {
        if (notifSnap?.packageName != packageName) return
        notifSnap = null
        if (sessionSnap == null) _channel.value = "none"
        emit()
    }

    fun markDisconnected() {
        _connected.value = false
        _sessionCount.value = 0
        _channel.value = "none"
        detach()
    }

    private fun attach(target: MediaController, via: String) {
        if (controller?.sessionToken == target.sessionToken) {
            controller = target
            publish()
            return
        }
        controller?.let { runCatching { it.unregisterCallback(callback) } }
        controller = target
        _channel.value = via
        runCatching { target.registerCallback(callback, main) }
        publish()
    }

    private fun detach() {
        controller?.let { runCatching { it.unregisterCallback(callback) } }
        controller = null
        sessionSnap = null
        emit()
    }

    /** 会话优先，通知兜底；两者都没有才真正空。 */
    private fun emit() {
        _nowPlaying.value = sessionSnap?.takeIf { it.hasContent } ?: notifSnap
    }

    private fun publish() {
        val c = controller ?: return
        val md = c.metadata
        val ps = c.playbackState
        val actions = ps?.actions ?: 0L

        fun text(key: String): String = md?.getString(key).orEmpty()
        val artist = text(MediaMetadata.METADATA_KEY_ARTIST)
            .ifBlank { text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST) }

        sessionSnap = NowPlaying(
            packageName = c.packageName,
            title = text(MediaMetadata.METADATA_KEY_TITLE),
            artist = artist.ifBlank { text(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) },
            album = text(MediaMetadata.METADATA_KEY_ALBUM),
            artwork = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON),
            playing = ps?.state == PlaybackState.STATE_PLAYING,
            positionMs = ps?.position ?: 0L,
            durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
            updatedAtMs = System.currentTimeMillis(),
            stateLabel = stateLabel(ps?.state),
            canPrev = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
            songId = extractSongId(md),
        )
        if (sessionSnap?.hasContent == true &&
            (_channel.value == "none" || _channel.value == "notification")
        ) {
            _channel.value = "session"
        }
        emit()
    }

    /**
     * 从元数据里挖歌曲 id。三条常见位置，从标准到私有依次尝试：
     *
     * 1. `METADATA_KEY_MEDIA_ID` —— 官方约定的媒体 id 字段，网易云一般往里写 songId；
     * 2. `METADATA_KEY_MEDIA_URI` —— 形如 `orpheus://song/186016`，末尾数字即 songId；
     * 3. extras 里的私有键 —— 各家写法不同（songId / song_id / trackId / mediaId…），
     *    按名字模糊匹配，拿到候选值后由歌词层再做一次歌曲校验。
     */
    private fun extractSongId(md: MediaMetadata?): Long? {
        md ?: return null

        md.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
            ?.trim()
            ?.toLongOrNull()
            ?.takeIf { it > 0L }
            ?.let { return it }

        md.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)?.let { uri ->
            Regex("""(\d{3,})""").findAll(uri).lastOrNull()?.value?.toLongOrNull()
                ?.takeIf { it > 0L }
                ?.let { return it }
        }

        // extras 挂在 MediaDescription 上（MediaMetadata 自身只有 getString/getLong/getBitmap）
        val extras: android.os.Bundle = md.description?.extras ?: return null
        for (key in extras.keySet()) {
            val k = key.lowercase()
            val nameHit = (k.contains("song") || k.contains("track") || k.contains("music")) &&
                k.contains("id")
            if (!nameHit) continue
            val value = runCatching { extras.get(key) }.getOrNull()
            val n = when (value) {
                is Long -> value
                is Int -> value.toLong()
                is String -> value.trim().toLongOrNull()
                else -> null
            }
            if (n != null && n > 0L && n < 10_000_000_000L) return n
        }
        return null
    }

    private fun stateLabel(state: Int?): String = when (state) {
        PlaybackState.STATE_PLAYING -> "播放中"
        PlaybackState.STATE_PAUSED -> "已暂停"
        PlaybackState.STATE_BUFFERING -> "缓冲中"
        PlaybackState.STATE_STOPPED -> "已停止"
        PlaybackState.STATE_ERROR -> "播放出错"
        PlaybackState.STATE_NONE -> "未在播放"
        PlaybackState.STATE_FAST_FORWARDING -> "快进"
        PlaybackState.STATE_REWINDING -> "快退"
        PlaybackState.STATE_SKIPPING_TO_NEXT -> "切歌中"
        PlaybackState.STATE_SKIPPING_TO_PREVIOUS -> "切歌中"
        else -> "未知"
    }

    /* ------------------------------ 控制 ------------------------------ */

    fun toggle(context: Context) {
        if (_nowPlaying.value?.playing == true) pause(context) else play(context)
    }

    /**
     * 暂停。三重保障，专治「能切歌但暂停没反应」：
     * 1. 有会话 → `transportControls.pause()`（精确、同步）；
     * 2. 没会话 → 发**明确的** `KEYCODE_MEDIA_PAUSE`（不是 PLAY_PAUSE token）；
     * 3. 400ms 后若仍在播 → 再补一次 `KEYCODE_MEDIA_PLAY_PAUSE`，
     *    兼容那些只实现了 toggle 的播放器。
     */
    fun pause(context: Context) = command(context, wantPlay = false)

    fun play(context: Context) = command(context, wantPlay = true)

    private fun command(context: Context, wantPlay: Boolean) {
        appContext = context.applicationContext
        val c = controller
        val ps = c?.playbackState
        val controls = c?.transportControls
        if (c != null && ps != null && controls != null) {
            val ok = runCatching {
                if (wantPlay) controls.play() else controls.pause()
                true
            }.getOrDefault(false)
            if (ok) {
                publish()
                return
            }
        }
        dispatchMediaKey(
            context,
            if (wantPlay) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE,
        )
        // 明确按键被忽略（只认 PLAY_PAUSE 的播放器）时补一次。
        main.postDelayed({
            val stillWrong = if (wantPlay) _nowPlaying.value?.playing != true
            else _nowPlaying.value?.playing == true
            if (stillWrong) dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        }, 400L)
    }

    fun next(context: Context) {
        val c = controller
        if (c != null && (c.playbackState?.actions ?: 0L) and PlaybackState.ACTION_SKIP_TO_NEXT != 0L) {
            if (runCatching { c.transportControls?.skipToNext() }.isSuccess) return
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
    }

    fun previous(context: Context) {
        val c = controller
        if (c != null && (c.playbackState?.actions ?: 0L) and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L) {
            if (runCatching { c.transportControls?.skipToPrevious() }.isSuccess) return
        }
        dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
    }

    fun seekTo(ms: Long) {
        controller?.transportControls?.seekTo(ms.coerceAtLeast(0L))
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        runCatching {
            val ctx = appContext ?: context.applicationContext ?: context
            val am = ctx.getSystemService(AudioManager::class.java) ?: return
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
    }
}
