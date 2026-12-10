package com.caros.headunit.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.BuildConfig
import com.caros.headunit.log.RunLog
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.log.LogEntry
import com.zyfzsi.ninebotdash.core.log.LogFormat
import com.zyfzsi.ninebotdash.core.log.LogLevel
import java.util.Locale

/** 日志筛选。车机屏小，只给四个一眼能懂的档。 */
private enum class LogFilter(val label: String) {
    ALL("全部"),
    CRASH("崩溃"),
    CONNECT("连接"),
    WARN("警告"),
}

private val ConnectTags = setOf("BLE", "GATT", "车辆", "BMS")

@Composable
fun LogScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val entries by RunLog.entries.collectAsStateWithLifecycle()
    val lastCrash by RunLog.lastCrash.collectAsStateWithLifecycle()
    var filter by remember { mutableStateOf(LogFilter.ALL) }
    var confirmClear by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }   // 清空/导出后刷新统计
    val listState = rememberLazyListState()

    val shown = remember(entries, filter) {
        when (filter) {
            LogFilter.ALL -> entries
            LogFilter.CRASH -> entries.filter { it.level == LogLevel.CRASH }
            LogFilter.CONNECT -> entries.filter { it.tag in ConnectTags }
            LogFilter.WARN -> entries.filter { it.isBad }
        }
    }
    // 新日志进来自动贴底，否则停在中间看不出「刚发生了什么」
    LaunchedEffect(shown.size, filter, tick) {
        if (shown.isNotEmpty()) listState.scrollToItem(shown.lastIndex)
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use {
                it.write(RunLog.report().toByteArray(Charsets.UTF_8))
            } ?: error("无法创建文件")
        }.isSuccess
        Toast.makeText(ctx, if (ok) "日志已导出" else "导出失败，换个位置试试", Toast.LENGTH_SHORT).show()
    }

    Column(modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)) {
        // ── 标题行 ──
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.BugReport, null, tint = CarColors.Accent, modifier = Modifier.size(19.dp))
            Text("运行日志", color = CarColors.TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            // 条数并进副标题：848dp 宽的屏上再摆三个数字会把「返回」顶出去
            Text(
                "闪退自动留证 · 只存本机 · ${entries.size} 条",
                color = CarColors.TextTertiary, fontSize = 10.sp, maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            TopStat("崩溃", entries.count { it.level == LogLevel.CRASH }.toString())
            TopStat("错误", entries.count { it.level == LogLevel.ERROR }.toString())
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.clip(RoundedCornerShape(10.dp)).background(CarColors.SurfaceHigh)
                    .clickable(onClick = onBack).padding(horizontal = 11.dp, vertical = 6.dp),
            ) { Text("返回", color = CarColors.TextSecondary, fontSize = 11.sp) }
        }

        Spacer(Modifier.height(7.dp))

        // ── 筛选 ──
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            LogFilter.entries.forEach { f ->
                val on = f == filter
                val count = when (f) {
                    LogFilter.ALL -> entries.size
                    LogFilter.CRASH -> entries.count { it.level == LogLevel.CRASH }
                    LogFilter.CONNECT -> entries.count { it.tag in ConnectTags }
                    LogFilter.WARN -> entries.count { it.isBad }
                }
                Box(
                    Modifier.clip(CircleShape)
                        .background(if (on) CarColors.Accent.copy(alpha = 0.16f) else CarColors.Surface)
                        .clickable { filter = f }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        "${f.label} $count",
                        color = if (on) CarColors.Accent else CarColors.TextTertiary,
                        fontSize = 11.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            Text(
                "旧 → 新 · 等宽显示",
                color = CarColors.TextTertiary, fontSize = 9.5.sp,
            )
        }

        Spacer(Modifier.height(8.dp))

        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // ── 日志列表 ──
            CarCard(Modifier.weight(1f).fillMaxSize(), padding = 0) {
                if (shown.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "还没有日志。跑一次连接、探测或崩溃，记录会出现在这里。",
                            color = CarColors.TextTertiary, fontSize = 11.sp,
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                        contentPadding = PaddingValues(bottom = 4.dp),
                    ) {
                        itemsIndexed(shown) { i, e -> LogRow(e, i) }
                    }
                }
            }

            // ── 侧栏：崩溃卡片 + 操作 ──
            Column(
                Modifier.width(256.dp).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                if (lastCrash != null) {
                    CrashCard(
                        type = lastCrash?.type ?: "",
                        message = lastCrash?.message ?: "",
                        atMs = lastCrash?.atMs ?: 0L,
                        onCopy = {
                            val text = RunLog.latestCrashText() ?: RunLog.report()
                            copyToClipboard(ctx, "CarOS 崩溃报告", text)
                        },
                        onDismiss = { RunLog.acknowledgeCrash() },
                    )
                } else {
                    CarCard(Modifier.fillMaxWidth(), padding = 10) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier.size(26.dp).clip(CircleShape).background(CarColors.Success.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.BugReport, null, tint = CarColors.Success, modifier = Modifier.size(14.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text("没有检测到崩溃", color = CarColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "崩溃文件 ${RunLog.crashFileCount()} 个 · 占用 ${fmtSize(RunLog.diskBytes())}",
                                    color = CarColors.TextTertiary, fontSize = 9.5.sp,
                                )
                            }
                        }
                    }
                }

                // 三个操作
                Button(
                    onClick = { copyToClipboard(ctx, "CarOS 运行日志", RunLog.report()) },
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = CarColors.Accent, contentColor = Color(0xFF00141A)),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                ) {
                    Icon(Icons.Filled.ContentCopy, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("复制全部日志", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    OutlinedButton(
                        onClick = { exportLauncher.launch("CarOS-log-${stampForFile()}.txt") },
                        modifier = Modifier.weight(1f).height(32.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CarColors.Accent),
                    ) {
                        Icon(Icons.Filled.FileDownload, null, Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("导出", fontSize = 11.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            if (!confirmClear) {
                                confirmClear = true
                            } else {
                                RunLog.clear()
                                confirmClear = false
                                tick++
                                Toast.makeText(ctx, "日志已清空", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f).height(32.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (confirmClear) Color.White else CarColors.Danger,
                        ),
                        ) {
                        Icon(Icons.Filled.Delete, null, Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (confirmClear) "再点一次清空" else "清空", fontSize = 11.sp, maxLines = 1)
                    }
                }

                // 反馈指引
                CarCard(Modifier.fillMaxWidth().weight(1f), padding = 10) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("怎么反馈", color = CarColors.TextPrimary, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "① 复制全部日志 → ② 贴到邮件或 GitHub Issue\n③ 附一句「当时在做什么」，比猜快得多",
                            color = CarColors.TextSecondary, fontSize = 9.5.sp, lineHeight = 13.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("2123687442@qq.com", color = CarColors.Accent, fontSize = 8.5.sp, maxLines = 1)
                            Text("1684494081@qq.com", color = CarColors.Accent, fontSize = 8.5.sp, maxLines = 1)
                        }
                        Text("github.com/Mark-IDE/CarOS-HeadUnit", color = CarColors.TextTertiary, fontSize = 8.5.sp, maxLines = 1)
                        Text(
                            "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            color = CarColors.TextTertiary, fontSize = 8.5.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CrashCard(
    type: String,
    message: String,
    atMs: Long,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CarColors.Danger.copy(alpha = 0.10f))
            .border(1.dp, CarColors.Danger.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(10.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Warning, null, tint = CarColors.Danger, modifier = Modifier.size(14.dp))
                Text("上次异常退出", color = CarColors.Danger, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.weight(1f))
                Text(LogFormat.clock(atMs), color = CarColors.TextTertiary, fontSize = 9.sp)
            }
            Text(
                type.substringAfterLast('.'),
                color = CarColors.TextPrimary, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1,
            )
            Text(
                message.ifBlank { "（无异常信息）" },
                color = CarColors.TextSecondary, fontSize = 9.5.sp, maxLines = 1,
            )
            Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    Modifier.clip(RoundedCornerShape(7.dp))
                        .background(CarColors.Danger.copy(alpha = 0.18f))
                        .clickable(onClick = onCopy)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) { Text("复制崩溃详情", color = CarColors.Danger, fontSize = 10.sp, fontWeight = FontWeight.SemiBold) }
                Box(
                    Modifier.clip(RoundedCornerShape(7.dp))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                ) { Text("知道了", color = CarColors.TextTertiary, fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun LogRow(e: LogEntry, index: Int) {
    val color = when (e.level) {
        LogLevel.CRASH -> CarColors.Danger
        LogLevel.ERROR -> CarColors.Danger
        LogLevel.WARN -> CarColors.Warning
        LogLevel.INFO -> CarColors.TextSecondary
        LogLevel.DEBUG -> CarColors.TextTertiary
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            // 斑马纹：等宽小字密密麻麻，隔行压个底色才好数行
            .background(if (index % 2 == 0) Color.Transparent else CarColors.SurfaceHigh.copy(alpha = 0.5f))
            .padding(horizontal = 5.dp, vertical = 2.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            LogFormat.clock(e.atMs),
            color = CarColors.TextTertiary,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(56.dp),
            maxLines = 1,
        )
        Text(
            e.tag,
            color = color,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = if (e.isBad) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.width(40.dp),
            maxLines = 1,
        )
        Text(
            e.oneLine,
            color = if (e.isBad) CarColors.TextPrimary else color,
            fontSize = 9.5.sp,
            fontFamily = FontFamily.Monospace,
            lineHeight = 12.5.sp,
            maxLines = 3,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun TopStat(label: String, value: String) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(label, color = CarColors.TextTertiary, fontSize = 9.sp, modifier = Modifier.padding(end = 3.dp, bottom = 2.dp))
        Text(value, color = CarColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

private fun copyToClipboard(ctx: Context, label: String, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(ctx, "已复制 ${text.length} 字，粘贴发出去即可", Toast.LENGTH_SHORT).show()
}

private fun fmtSize(bytes: Long): String = when {
    bytes < 1024 -> "${bytes} B"
    bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0)
}

private fun stampForFile(): String =
    java.text.SimpleDateFormat("MMdd-HHmm", Locale.US).format(java.util.Date())
