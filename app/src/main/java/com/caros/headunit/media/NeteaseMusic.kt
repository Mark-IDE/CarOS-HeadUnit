package com.caros.headunit.media

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast

/**
 * 网易云音乐接入桥。
 *
 * 两条通道，各司其职：
 * 1. **控制通道**（真状态、真控制）：授予「通知使用权」后由
 *    [NeteaseMediaListenerService] 读取网易云的 MediaSession，
 *    车机即可显示正在播放的歌名/歌手/封面/进度，并能播放、暂停、切歌。
 * 2. **跳转通道**（打开指定页面）：用网易云私有的 `orpheus://` scheme
 *    直达搜索/发现页；scheme 不被识别时回退到启动器，保证"点了有反应"。
 *
 * 说明：网易云未开放第三方曲库接口，车机无法在本进程内拉流播放，
 * 因此播放动作仍由网易云 App 完成，车机负责显示与遥控。
 */
object NeteaseMusic {

    const val PACKAGE_NAME = "com.netease.cloudmusic"
    private const val SCHEME_BASE = "orpheus://"

    /** 网易云音乐是否已安装（Android 11+ 需要 Manifest 中声明 <queries>）。 */
    fun isInstalled(ctx: Context): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ctx.packageManager.getPackageInfo(
                PACKAGE_NAME,
                android.content.pm.PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(PACKAGE_NAME, 0)
        }
        true
    }.getOrDefault(false)

    /** 「通知使用权」是否已授予——它是读取/控制其他播放器会话的前提。 */
    fun isMediaAccessGranted(ctx: Context): Boolean = runCatching {
        val component = ComponentName(ctx, NeteaseMediaListenerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm?.isNotificationListenerAccessGranted(component) == true
        } else {
            val enabled = Settings.Secure.getString(
                ctx.contentResolver,
                "enabled_notification_listeners",
            ).orEmpty()
            enabled.contains(ctx.packageName, ignoreCase = true)
        }
    }.getOrDefault(false)

    /** 跳到系统的「通知使用权」页面；部分车机把该页收在「特殊应用权限」里，故有兜底。 */
    fun openMediaAccessSettings(ctx: Context): Boolean {
        val direct = runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
        if (direct) return true
        return runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.isSuccess
    }

    /** 打开网易云主界面（启动器优先，最可靠）。 */
    fun launchHome(ctx: Context): Boolean {
        ctx.packageManager.getLaunchIntentForPackage(PACKAGE_NAME)?.let { intent ->
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(intent) }.isSuccess) return true
        }
        return startScheme(ctx, SCHEME_BASE)
    }

    /** 在网易云内搜索歌曲；scheme 失效则打开 App 并提示手动搜索。 */
    fun search(ctx: Context, keyword: String): Boolean {
        val q = keyword.trim()
        if (q.isEmpty()) return launchHome(ctx)
        val ok = startScheme(ctx, "$SCHEME_BASE" + "search?keyword=" + Uri.encode(q))
        if (!ok) {
            launchHome(ctx)
            toast(ctx, "已打开网易云，请在 App 内搜索「$q」")
        }
        return ok
    }

    fun dailyRecommend(ctx: Context): Boolean =
        openEntry(ctx, "$SCHEME_BASE" + "discover", "已打开网易云，请进入「每日推荐」")

    fun likedMusic(ctx: Context): Boolean =
        openEntry(ctx, "$SCHEME_BASE" + "mymusic", "已打开网易云，请进入「我喜欢的音乐」")

    fun personalFm(ctx: Context): Boolean =
        openEntry(ctx, "$SCHEME_BASE" + "personalfm", "已打开网易云，请进入「私人 FM」")

    /** 打开歌单（预留，供以后从密钥/配置里带出歌单 id）。 */
    fun openPlaylist(ctx: Context, id: String): Boolean =
        openEntry(ctx, "$SCHEME_BASE" + "playlist?id=" + Uri.encode(id), "已打开网易云")

    /** 下载页（未安装时引导，走浏览器）。 */
    fun downloadPage(ctx: Context): Boolean = runCatching {
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://music.163.com/#/download"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }.isSuccess

    /* ------------------------------ 内部 ------------------------------ */

    /** 先试 scheme，失败则回到首页并提示，绝不让点击"石沉大海"。 */
    private fun openEntry(ctx: Context, uri: String, fallbackHint: String): Boolean {
        if (startScheme(ctx, uri)) return true
        val launched = launchHome(ctx)
        if (launched) toast(ctx, fallbackHint)
        return launched
    }

    /**
     * 用 `orpheus://` 打开指定页面。
     * 先 `resolveActivity` 判断该 scheme 是否真被声明，避免抛 ActivityNotFoundException；
     * 未声明时返回 false，由调用方回退到启动器。
     */
    private fun startScheme(ctx: Context, uri: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
            setPackage(PACKAGE_NAME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (intent.resolveActivity(ctx.packageManager) == null) return false
        return runCatching { ctx.startActivity(intent) }.isSuccess
    }

    private fun toast(ctx: Context, message: String) {
        runCatching { Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show() }
    }
}
