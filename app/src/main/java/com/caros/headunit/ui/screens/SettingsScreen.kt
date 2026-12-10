package com.caros.headunit.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.BuildConfig
import com.caros.headunit.data.BleKeyExportPayload
import com.caros.headunit.data.UiPrefs
import com.caros.headunit.log.RunLog
import com.caros.headunit.media.NeteaseMusic
import com.caros.headunit.data.rides.Badge
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.components.SectionTitle
import com.caros.headunit.ui.components.StatusPill
import com.caros.headunit.ui.theme.CarColors
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    vm: VehicleViewModel,
    modifier: Modifier = Modifier,
    onRequestPermissions: () -> Unit,
    uiScale: Float,
    onScaleChange: (Float) -> Unit,
    onOpenCast: () -> Unit = {},
    onOpenLogs: () -> Unit = {},
    onOpenVehicle: () -> Unit = {},
) {
    val hasPerm = vm.hasBlePermissions()
    val hasSaved by vm.hasSavedCredential.collectAsStateWithLifecycle()
    val credInfo by vm.credentialInfo.collectAsStateWithLifecycle()
    val lastCrash by RunLog.lastCrash.collectAsStateWithLifecycle()
    val ctx = LocalContext.current

    val rides by vm.rides.collectAsStateWithLifecycle()
    val rideSummary by vm.rideSummary.collectAsStateWithLifecycle()
    val badges by vm.badges.collectAsStateWithLifecycle()
    var confirmClearRides by remember { mutableStateOf(false) }

    // 通知使用权在系统设置里开关，回到本页需重新读取。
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

    // 导出目标由系统文件选择器决定；这里暂存待写入内容，选完路径后落盘。
    var pendingExport by remember { mutableStateOf<BleKeyExportPayload?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val payload = pendingExport
        pendingExport = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            val stream = ctx.contentResolver.openOutputStream(uri) ?: error("无法创建目标文件")
            stream.use { it.write(payload.json.toByteArray(Charsets.UTF_8)) }
        }.isSuccess
        Toast.makeText(
            ctx,
            if (ok) "密钥已导出，请妥善保管" else "导出失败，请换一个位置重试",
            Toast.LENGTH_SHORT,
        ).show()
    }

    // 双列铺满，整页不滚动。
    Row(
        modifier.fillMaxSize().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SectionTitle("设置", compact = true)

            // 投屏到九号 TFT 仪表：二级页，放设置里是因为它属于「一次性配置」而不是日常操作
            CarCard(
                Modifier.fillMaxWidth().clickable { onOpenCast() },
                padding = 12,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(CarColors.Accent.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Cast, null, tint = CarColors.Accent, modifier = Modifier.size(17.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text("投屏到车机仪表", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "把当前仪表盘推到九号 TFT 屏 · 需同一 Wi-Fi",
                            color = CarColors.TextTertiary, fontSize = 9.sp,
                        )
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = CarColors.TextTertiary, modifier = Modifier.size(17.dp))
                }
            }

            // 蓝牙权限
            CarCard(Modifier.fillMaxWidth(), padding = 12) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(CarColors.Accent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Bluetooth, null, tint = CarColors.Accent, modifier = Modifier.size(17.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text("蓝牙权限", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("扫描与连接九号车辆所需", color = CarColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
                        }
                        if (hasPerm) StatusPill("已授权", CarColors.Success) else StatusPill("未授权", CarColors.Warning)
                    }
                    if (!hasPerm) {
                        Button(
                            onClick = onRequestPermissions,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = CarColors.Accent, contentColor = Color(0xFF00141A)),
                        ) { Text("申请蓝牙权限", fontSize = 12.sp) }
                    }
                }
            }

            // 外接控制器：做成一条窄条而不是标准卡。
            // 左列在 480dp 高的屏上本来就放不下，多一张整卡会把下面的密钥卡切成两半。
            CarCard(Modifier.fillMaxWidth().clickable { onOpenVehicle() }, padding = 8) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.Bolt, null, tint = Color(0xFFFF6A2F), modifier = Modifier.size(14.dp))
                    Text("外接控制器", color = CarColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    StatusPill("只读", CarColors.Success)
                    Text(
                        "凌博 / 甲胄",
                        color = CarColors.TextTertiary, fontSize = 9.sp, maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Filled.ChevronRight, null, tint = CarColors.TextTertiary, modifier = Modifier.size(14.dp))
                }
            }

            // 本地配置密钥：查看 / 导出 / 清除
            CarCard(Modifier.fillMaxWidth(), padding = 12) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(
                                (if (hasSaved) CarColors.Success else CarColors.TextTertiary).copy(alpha = 0.15f)
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (hasSaved) Icons.Filled.CheckCircle else Icons.Filled.Warning,
                                null,
                                tint = if (hasSaved) CarColors.Success else CarColors.TextTertiary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text("本地配置密钥", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (hasSaved) "已加密保存 · 可导出明文备份" else "尚未配对，请到车辆页配对",
                                color = CarColors.TextSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                    }
                    if (hasSaved) {
                        credInfo?.let { info ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(CarColors.SurfaceHigh)
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("SN · ${info.protocolName}", color = CarColors.TextTertiary, fontSize = 9.5.sp, maxLines = 1)
                                Text(info.sn, color = CarColors.TextPrimary, fontSize = 9.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val payload = vm.buildBleKeyExport()
                                    if (payload == null) {
                                        Toast.makeText(ctx, "没有可导出的密钥，请先配对", Toast.LENGTH_SHORT).show()
                                    } else {
                                        pendingExport = payload
                                        exportLauncher.launch(payload.fileName)
                                    }
                                },
                                modifier = Modifier.weight(1f).height(32.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CarColors.Accent),
                            ) {
                                Icon(Icons.Filled.FileDownload, null, Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("导出密钥", fontSize = 11.sp, maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val payload = vm.buildBleKeyExport()
                                    if (payload == null) {
                                        Toast.makeText(ctx, "没有可复制的密钥，请先配对", Toast.LENGTH_SHORT).show()
                                    } else {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("CarOS BLE Key", payload.json))
                                        Toast.makeText(ctx, "密钥已复制到剪贴板", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f).height(32.dp),
                                contentPadding = PaddingValues(horizontal = 4.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = CarColors.Accent),
                            ) {
                                Icon(Icons.Filled.ContentCopy, null, Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制", fontSize = 11.sp, maxLines = 1)
                            }
                        }
                        OutlinedButton(
                            onClick = { vm.forgetCredential() },
                            modifier = Modifier.fillMaxWidth().height(32.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CarColors.Danger),
                        ) {
                            Icon(Icons.Filled.Delete, null, Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("清除本机凭证", fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }

            // 界面缩放：车机屏幕固定，靠它保证一屏放下
            CarCard(Modifier.fillMaxWidth(), padding = 12) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(CarColors.SurfaceHigh),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Info, null, tint = CarColors.TextSecondary, modifier = Modifier.size(17.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text("界面缩放", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("内容超出屏幕时可调小", color = CarColors.TextSecondary, fontSize = 10.sp, maxLines = 1)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        ScaleStep(Icons.Filled.Remove) {
                            onScaleChange((uiScale - 0.05f).coerceAtLeast(UiPrefs.MIN_SCALE))
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "${(uiScale * 100).roundToInt()}%",
                                color = CarColors.Accent,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Box(Modifier.clickable { onScaleChange(UiPrefs.autoScale(ctx)) }) {
                                Text("自动适配", color = CarColors.TextTertiary, fontSize = 9.sp)
                            }
                        }
                        ScaleStep(Icons.Filled.Add) {
                            onScaleChange((uiScale + 0.05f).coerceAtMost(UiPrefs.MAX_SCALE))
                        }
                    }
                }
            }

            // 骑行数据：压成两行，左列本来就快满了，再放一张大卡片「关于」会被顶出屏幕
            CarCard(Modifier.fillMaxWidth(), padding = 10) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Timeline, null, tint = CarColors.Warning,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            " 骑行数据", color = CarColors.TextPrimary,
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${rides.size} 次 · ${"%.1f".format(rideSummary.totalKm)} km",
                            color = CarColors.TextSecondary, fontSize = 10.sp, maxLines = 1,
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "成就 ${badges.size}/${Badge.entries.size}",
                            color = CarColors.TextTertiary, fontSize = 9.5.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        if (!confirmClearRides) {
                            Text(
                                "清除",
                                color = CarColors.Danger, fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { confirmClearRides = true }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        } else {
                            Text(
                                "取消",
                                color = CarColors.TextTertiary, fontSize = 10.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { confirmClearRides = false }
                                    .padding(horizontal = 6.dp, vertical = 3.dp),
                            )
                            Text(
                                "确认清除",
                                color = CarColors.Danger, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(CarColors.Danger.copy(alpha = 0.12f))
                                    .clickable {
                                        vm.clearRideData()
                                        confirmClearRides = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            // 运行日志：闪退自动留证，复制出来就能反馈
            CarCard(Modifier.fillMaxWidth().clickable { onOpenLogs() }, padding = 10) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(
                            (if (lastCrash != null) CarColors.Danger else CarColors.TextTertiary).copy(alpha = 0.14f)
                        ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Filled.BugReport, null,
                            tint = if (lastCrash != null) CarColors.Danger else CarColors.TextSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Text("运行日志", color = CarColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            if (lastCrash != null) StatusPill("上次异常退出", CarColors.Danger)
                        }
                        Text(
                            if (lastCrash != null) "点开看崩溃堆栈 · 一键复制反馈" else "闪退与卡顿自动记录 · 可复制反馈",
                            color = CarColors.TextTertiary, fontSize = 9.sp, maxLines = 1,
                        )
                    }
                    Icon(Icons.Filled.ChevronRight, null, tint = CarColors.TextTertiary, modifier = Modifier.size(16.dp))
                }
            }
        }

        Column(Modifier.weight(1f).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 网易云媒体控制（通知使用权）
            CarCard(Modifier.fillMaxWidth(), padding = 12) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(
                                (if (mediaAccess) CarColors.Success else CarColors.TextTertiary).copy(alpha = 0.15f)
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.MusicNote, null,
                                tint = if (mediaAccess) CarColors.Success else CarColors.TextTertiary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text("网易云媒体控制", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (mediaAccess) "已授权 · 音乐页可同步并遥控播放" else "需通知使用权，用于读取播放状态",
                                color = CarColors.TextSecondary,
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                        if (mediaAccess) StatusPill("已授权", CarColors.Success) else StatusPill("未授权", CarColors.Warning)
                    }
                    if (!mediaAccess) {
                        OutlinedButton(
                            onClick = { NeteaseMusic.openMediaAccessSettings(ctx) },
                            modifier = Modifier.fillMaxWidth().height(30.dp),
                            contentPadding = PaddingValues(horizontal = 4.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CarColors.Accent),
                        ) { Text("开启通知使用权", fontSize = 11.sp, maxLines = 1) }
                    }
                }
            }

            // 关于
            CarCard(Modifier.fillMaxWidth(), padding = 12) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).background(CarColors.SurfaceHigh),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Info, null, tint = CarColors.TextSecondary, modifier = Modifier.size(17.dp)) }
                        Text("关于 CarOS", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    InfoLine("应用版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                    InfoLine("包名", BuildConfig.APPLICATION_ID)
                    InfoLine("蓝牙协议", "NinebotDash V2 加密协议栈")
                    InfoLine("许可", "GPL-3.0-only · 只读遥测")
                    InfoLine("商标声明", "Ninebot/Segway 为各自权利人商标")
                }
            }
        }
    }
}

@Composable
private fun ScaleStep(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(CarColors.SurfaceHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = CarColors.TextPrimary, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CarColors.SurfaceHigh)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = CarColors.TextTertiary, fontSize = 10.5.sp, maxLines = 1)
        Text(value, color = CarColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
