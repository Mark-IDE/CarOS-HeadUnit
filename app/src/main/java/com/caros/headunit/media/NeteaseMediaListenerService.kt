package com.caros.headunit.media

import android.app.Notification
import android.graphics.Bitmap
import android.content.ComponentName
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 媒体会话监听服务。
 *
 * 普通应用读取其它播放器（网易云）的 MediaSession 需要「通知使用权」，
 * 这是 Android 允许的唯一合规途径。用户授予后系统绑定本服务，
 * 我们便可拿到网易云的 [android.media.session.MediaController]，
 * 从而读取播放状态并下发控制指令。
 *
 * 车机上常见的两个坑，这里都兜住了：
 * 1. 服务被系统回收后不再回调 → [requestRefresh] 支持界面主动触发重新查询；
 * 2. 部分 ROM 的 `getActiveSessions` 不返回第三方播放器 → 从通知携带的
 *    `EXTRA_MEDIA_SESSION` token 直接建控制器（[MediaBridge.attachToken]）。
 */
class NeteaseMediaListenerService : NotificationListenerService() {

    companion object {
        @Volatile
        private var instance: NeteaseMediaListenerService? = null

        /** 界面调用的"重新检测"：服务在跑就让服务立刻重查一次会话。 */
        fun requestRefresh(): Boolean {
            val svc = instance ?: return false
            return runCatching {
                svc.refreshSessions()
                true
            }.getOrDefault(false)
        }
    }

    private var sessions: MediaSessionManager? = null

    private val component: ComponentName
        get() = ComponentName(this, NeteaseMediaListenerService::class.java)

    private val onSessionsChanged =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            MediaBridge.onSessions(controllers.orEmpty())
        }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        val manager = getSystemService(MediaSessionManager::class.java) ?: return
        sessions = manager
        runCatching { manager.addOnActiveSessionsChangedListener(onSessionsChanged, component) }
        refreshSessions()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        runCatching { sessions?.removeOnActiveSessionsChangedListener(onSessionsChanged) }
        if (instance === this) instance = null
        MediaBridge.markDisconnected()
    }

    override fun onDestroy() {
        runCatching { sessions?.removeOnActiveSessionsChangedListener(onSessionsChanged) }
        if (instance === this) instance = null
        super.onDestroy()
    }

    /**
     * 通知里可能带着播放器的会话 token。
     * 拿不到 active sessions 的车机上，这条路径是"能显示歌名"的救命通道。
     */
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        val notification = sbn.notification ?: return
        // 只处理网易云；别的播放器不抢显示。
        if (pkg != NeteaseMusic.PACKAGE_NAME) return

        // 1) 显示兜底：通知里就有歌名/歌手/封面，拿不到会话也能先显示出来。
        MediaBridge.offerNotification(
            packageName = pkg,
            title = notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            text = (
                notification.extras.getCharSequence(Notification.EXTRA_TEXT)
                    ?: notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
                )?.toString(),
            artwork = bigIcon(notification),
        )

        // 2) 有 token 就直接建控制器，这条路径能读到真实播放状态并能下发控制。
        extractToken(notification)?.let { MediaBridge.attachToken(this, it) }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (pkg == NeteaseMusic.PACKAGE_NAME) MediaBridge.clearNotification(pkg)
    }

    private fun bigIcon(notification: Notification): Bitmap? = runCatching {
        val extras = notification.extras
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG, Bitmap::class.java)
                ?: extras.getParcelable(Notification.EXTRA_LARGE_ICON, Bitmap::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable<Bitmap>(Notification.EXTRA_LARGE_ICON_BIG)
                ?: @Suppress("DEPRECATION") extras.getParcelable(Notification.EXTRA_LARGE_ICON)
        }
    }.getOrNull()

    private fun refreshSessions() {
        val manager = sessions ?: return
        val list = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        MediaBridge.onSessions(list)
    }

    private fun extractToken(notification: Notification): MediaSession.Token? = runCatching {
        val extras = notification.extras
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION)
        }
    }.getOrNull()
}
