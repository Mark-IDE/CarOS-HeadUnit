package com.caros.headunit.media

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.browse.MediaBrowser
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * 免权限直连网易云的 `MediaBrowserService`。
 *
 * 为什么需要它：部分车机 ROM 的「通知使用权」表现为**系统显示已授权、但服务始终不绑定**，
 * 于是 `getActiveSessions` 永远拿不到会话，界面上就是「媒体服务未连接」。
 *
 * 而网易云为了支持 Android Auto / 车机投屏，通常实现了导出（exported）的
 * `MediaBrowserService`。直接 bind 它，就能拿到 `sessionToken`，
 * 进而建 `MediaController` 读写会话——**完全不需要通知使用权**。
 *
 * 找不到服务时状态置为 `unsupported`，由调用方回退到通知使用权那条路，不会抛异常。
 */
object NeteaseBrowser {

    private const val TAG = "CarOS.Browser"
    private const val SERVICE_INTERFACE = "android.media.browse.MediaBrowserService"

    private val main = Handler(Looper.getMainLooper())

    /** idle / unsupported / connecting / connected / suspended / failed */
    @Volatile
    var state: String = "idle"
        private set

    private var browser: MediaBrowser? = null
    private var lastTryMs = 0L

    private val connection = object : MediaBrowser.ConnectionCallback() {
        override fun onConnected() {
            state = "connected"
            val ctx = MediaBridge.appContext
            val token = runCatching { browser?.sessionToken }.getOrNull()
            Log.i(TAG, "connected, token=${token != null}")
            if (ctx != null && token != null) MediaBridge.attachToken(ctx, token)
        }

        override fun onConnectionSuspended() {
            state = "suspended"
        }

        override fun onConnectionFailed() {
            state = "failed"
            Log.w(TAG, "MediaBrowser connect failed")
        }
    }

    /**
     * 尝试连接。默认 8 秒内不重复尝试，避免每 3 秒轮询时反复 bind 拉起网易云进程。
     * [force] 用于用户点「修复连接」时强制重试。
     */
    fun connect(ctx: Context, force: Boolean = false) {
        val app = ctx.applicationContext
        main.post {
            if (!force && System.currentTimeMillis() - lastTryMs < 8_000L) return@post
            if (browser?.isConnected == true) return@post
            lastTryMs = System.currentTimeMillis()

            val comp = findService(app)
            if (comp == null) {
                state = "unsupported"
                Log.w(TAG, "网易云未向第三方导出 MediaBrowserService")
                return@post
            }

            state = "connecting"
            runCatching { browser?.disconnect() }
            val b = MediaBrowser(app, comp, connection, null)
            browser = b
            runCatching { b.connect() }.onFailure {
                state = "failed"
                Log.w(TAG, "connect threw: ${it.javaClass.simpleName} ${it.message}")
            }
        }
    }

    fun disconnect() {
        main.post {
            runCatching { browser?.disconnect() }
            browser = null
            state = "idle"
        }
    }

    /** 用 `queryIntentServices` 动态发现，不硬编码类名，换版本也能用。 */
    private fun findService(ctx: Context): ComponentName? {
        val list = runCatching {
            val intent = Intent(SERVICE_INTERFACE).setPackage(NeteaseMusic.PACKAGE_NAME)
            ctx.packageManager.queryIntentServices(intent, 0).orEmpty()
        }.getOrNull().orEmpty()
        val info = list.firstOrNull { it.serviceInfo.exported }?.serviceInfo ?: return null
        return ComponentName(info.packageName, info.name)
    }
}
