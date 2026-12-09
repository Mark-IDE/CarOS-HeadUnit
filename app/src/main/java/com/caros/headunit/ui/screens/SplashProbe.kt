package com.caros.headunit.ui.screens

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.caros.headunit.media.NeteaseMusic
import com.zyfzsi.ninebotdash.ble.AndroidBleTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 启动页上一行自检项的状态灯。
 *
 * 分四档不是为了好看，是为了让「能用」和「配好了」区分开：
 * 定位没开时蓝牙照样能连，但轨迹是空的；两者混成一个红点会误导。
 */
enum class ProbeLevel {
    /** 真的可用。 */
    OK,

    /** 有，但没配好/没打开，功能会退化。 */
    WARN,

    /** 缺权限或缺硬件，对应功能直接不可用。 */
    BAD,

    /** 参数，不分好坏。 */
    INFO,

    /** 还没检测完。 */
    WAIT,
}

data class ProbeRow(val label: String, val value: String, val level: ProbeLevel)

/** 左栏是自检结论，右栏是设备参数。 */
data class ProbeReport(val left: List<ProbeRow>, val right: List<ProbeRow>) {

    companion object {
        /**
         * 占位。行数和正式结果完全一致，检测结果回来时只换文字与颜色，
         * 不会因为行数变化让整个面板跳一下。
         */
        val Pending = ProbeReport(
            left = listOf(
                ProbeRow("定位服务", "检测中", ProbeLevel.WAIT),
                ProbeRow("蓝牙权限", "检测中", ProbeLevel.WAIT),
                ProbeRow("网易云音乐", "检测中", ProbeLevel.WAIT),
                ProbeRow("通知使用权", "检测中", ProbeLevel.WAIT),
            ),
            right = listOf(
                ProbeRow("屏幕", "…", ProbeLevel.WAIT),
                ProbeRow("系统", "…", ProbeLevel.WAIT),
                ProbeRow("机型", "…", ProbeLevel.WAIT),
                ProbeRow("密度", "…", ProbeLevel.WAIT),
            ),
        )
    }
}

/**
 * 启动页的系统自检。
 *
 * **全部是真实查询，没有任何演示值。** 四项分别走 LocationManager、运行时权限、
 * PackageManager、NotificationManager；任一项抛异常都落到最保守的那一档，不吞成"OK"。
 *
 * 放在 IO 线程跑：这几项都是 binder 调用，加起来通常十几毫秒，但车机的
 * PackageManager 在冷启动时可能卡上百毫秒，绝不能挂在主线程上。
 */
object SplashProbe {

    suspend fun collect(ctx: Context): ProbeReport = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        ProbeReport(
            left = listOf(
                location(app),
                bluetooth(app),
                netease(app),
                mediaAccess(app),
            ),
            right = device(app),
        )
    }

    // ---- 左栏：自检结论 ----

    /** 定位：权限和系统开关是两回事，缺一个都定位不了。 */
    fun location(ctx: Context): ProbeRow {
        val granted = hasPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
        if (!granted) return ProbeRow("定位服务", "无权限", ProbeLevel.BAD)

        val on = runCatching {
            val lm = ctx.getSystemService(LocationManager::class.java)
            lm?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true
        }.getOrDefault(false)

        return if (on) {
            ProbeRow("定位服务", "已开启", ProbeLevel.OK)
        } else {
            ProbeRow("定位服务", "系统未开", ProbeLevel.WARN)
        }
    }

    /**
     * 蓝牙权限。API 31 起是 SCAN/CONNECT 两条，之下是定位权限代行；
     * 权限给了但蓝牙关着，属于"能授权、用不了"，所以单列一档。
     */
    fun bluetooth(ctx: Context): ProbeRow {
        val granted = AndroidBleTransport.requiredPermissions().all { hasPermission(ctx, it) }
        if (!granted) return ProbeRow("蓝牙权限", "未授予", ProbeLevel.BAD)

        val adapter = runCatching {
            ctx.getSystemService(BluetoothManager::class.java)?.adapter
        }.getOrNull()

        if (adapter == null) return ProbeRow("蓝牙权限", "无适配器", ProbeLevel.BAD)

        // isEnabled 在 API 31+ 需要 BLUETOOTH_CONNECT，上面已经确认有权限，
        // 仍用 runCatching 兜住个别 ROM 的 SecurityException。
        val on = runCatching { adapter.isEnabled }.getOrDefault(false)
        return if (on) {
            ProbeRow("蓝牙权限", "已授予 · 开", ProbeLevel.OK)
        } else {
            ProbeRow("蓝牙权限", "已授予 · 关", ProbeLevel.WARN)
        }
    }

    /** 网易云：只判断有没有装。未装时车机仍能放本地音乐，所以是 WARN 不是 BAD。 */
    fun netease(ctx: Context): ProbeRow = if (NeteaseMusic.isInstalled(ctx)) {
        ProbeRow("网易云音乐", "已安装", ProbeLevel.OK)
    } else {
        ProbeRow("网易云音乐", "未安装", ProbeLevel.WARN)
    }

    /** 通知使用权：没它就读不到正在播什么，也发不出遥控指令。 */
    fun mediaAccess(ctx: Context): ProbeRow = if (NeteaseMusic.isMediaAccessGranted(ctx)) {
        ProbeRow("通知使用权", "已授权", ProbeLevel.OK)
    } else {
        ProbeRow("通知使用权", "未授权", ProbeLevel.WARN)
    }

    // ---- 右栏：设备参数 ----

    fun device(ctx: Context): List<ProbeRow> {
        val cfg = ctx.resources.configuration
        val dm = ctx.resources.displayMetrics
        return listOf(
            ProbeRow("屏幕", "${cfg.screenWidthDp} × ${cfg.screenHeightDp}", ProbeLevel.INFO),
            ProbeRow(
                "系统",
                "Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}",
                ProbeLevel.INFO,
            ),
            ProbeRow("机型", shorten(Build.MODEL), ProbeLevel.INFO),
            ProbeRow("密度", "${dm.densityDpi} dpi", ProbeLevel.INFO),
        )
    }

    /** 机型名有的 ROM 会塞进一串型号代码，右栏宽度只够十几个字符。 */
    fun shorten(model: String?, max: Int = 14): String {
        val m = model?.trim().orEmpty()
        if (m.isEmpty()) return "未知"
        return if (m.length <= max) m else m.take(max - 1) + "…"
    }

    private fun hasPermission(ctx: Context, perm: String): Boolean =
        ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
}
