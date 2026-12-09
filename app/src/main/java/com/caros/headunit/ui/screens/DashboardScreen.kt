package com.caros.headunit.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.caros.headunit.data.dashboard.CommunityEntry
import com.caros.headunit.data.dashboard.DashboardPack
import com.caros.headunit.data.dashboard.DashboardStore
import com.caros.headunit.data.dashboard.FallbackDashboard
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.components.StatusPill
import com.caros.headunit.ui.dashboard.DashboardRenderer
import com.caros.headunit.ui.theme.CarColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEConnectionState

/**
 * 仪表盘页：整屏渲染当前仪表盘包，顶部可切换 / 安装 / 浏览社区。
 *
 * 仪表盘包是声明式 JSON（见 [DashboardPack]），安装只写本地文件，
 * 不加载 dex、不执行脚本，所以「社区包」不会碰到系统权限或车辆数据之外的任何东西。
 */
@Composable
fun DashboardScreen(
    vm: VehicleViewModel,
    onOpenLegacy: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val store = remember { DashboardStore(ctx) }
    val scope = rememberCoroutineScope()

    val connection by vm.connection.collectAsStateWithLifecycle()
    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val connected = connection is NinebotBLEConnectionState.Connected

    var packs by remember { mutableStateOf<List<DashboardPack>>(emptyList()) }
    var current by remember { mutableStateOf<DashboardPack?>(null) }
    var showCommunity by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var preferId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(reloadKey) {
        val list = withContext(Dispatchers.IO) { store.all() }
        packs = list
        val wanted = preferId ?: store.selectedId()
        current = list.firstOrNull { it.id == wanted }
            ?: list.firstOrNull()
            ?: FallbackDashboard
        preferId = null
    }

    fun applyPack(pack: DashboardPack) {
        store.select(pack.id)
        current = pack
    }

    val installLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) { store.installFromUri(uri) }
            result.onSuccess { pack ->
                preferId = pack.id
                reloadKey++
                Toast.makeText(ctx, "已安装「${pack.name}」", Toast.LENGTH_SHORT).show()
            }.onFailure { e ->
                Toast.makeText(ctx, "安装失败：${e.message ?: "包格式不正确"}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Column(modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp)) {
        // 顶部：标题 + 当前包信息 + 操作
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("仪表盘", color = CarColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    current?.let {
                        StatusPill(
                            if (it.builtIn) "内置" else "已安装",
                            if (it.builtIn) CarColors.TextSecondary else CarColors.Success,
                        )
                    }
                }
                Text(
                    current?.let { "${it.name} · ${it.author} · v${it.version}" } ?: "正在载入…",
                    color = CarColors.TextTertiary,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                SmallAction("导入包", Icons.Filled.FileOpen, CarColors.TextSecondary) {
                    installLauncher.launch(arrayOf("*/*"))
                }
                SmallAction("社区", Icons.Filled.Apps, CarColors.Accent, filled = true) {
                    showCommunity = true
                }
                SmallAction("经典主题", Icons.Filled.Palette, CarColors.TextSecondary) {
                    onOpenLegacy()
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 已安装包切换条（横向滚动，不占竖向空间）
        LazyRow(
            Modifier.fillMaxWidth().height(30.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(end = 4.dp),
        ) {
            items(packs, key = { it.id }) { pack ->
                PackChip(
                    pack = pack,
                    selected = pack.id == current?.id,
                    onSelect = { applyPack(pack) },
                    onDelete = if (pack.builtIn) null else {
                        {
                            val ok = store.uninstall(pack.id)
                            if (ok) {
                                Toast.makeText(ctx, "已移除「${pack.name}」", Toast.LENGTH_SHORT).show()
                                reloadKey++
                            }
                        }
                    },
                )
            }
            item {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .background(CarColors.SurfaceHigh)
                        .clickable { showCommunity = true }
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("＋ 社区", color = CarColors.TextTertiary, fontSize = 10.5.sp)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 仪表盘主体
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(18.dp)),
        ) {
            DashboardRenderer(
                pack = current ?: FallbackDashboard,
                telemetry = telemetry,
                connected = connected,
                modifier = Modifier.fillMaxSize(),
            )
            if (!connected) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(14.dp)
                        .clip(CircleShape)
                        .background(Color(0xCC1A2333))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(
                        "离线预览 · 连接车辆后显示实时数据",
                        color = CarColors.TextSecondary,
                        fontSize = 9.5.sp,
                    )
                }
            }
        }
    }

    if (showCommunity) {
        CommunityDialog(
            store = store,
            onDismiss = { showCommunity = false },
            onInstalled = { pack ->
                showCommunity = false
                preferId = pack.id
                reloadKey++
                Toast.makeText(ctx, "已安装「${pack.name}」", Toast.LENGTH_SHORT).show()
            },
            onApply = { id ->
                packs.firstOrNull { it.id == id }?.let { applyPack(it) }
                showCommunity = false
            },
        )
    }
}

@Composable
private fun SmallAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    filled: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (filled) tint.copy(alpha = 0.16f) else CarColors.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Text(label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun PackChip(
    pack: DashboardPack,
    selected: Boolean,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) CarColors.Accent.copy(alpha = 0.16f) else CarColors.SurfaceHigh)
            .clickable(onClick = onSelect)
            .padding(start = 10.dp, end = if (onDelete != null) 4.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            pack.name,
            color = if (selected) CarColors.Accent else CarColors.TextSecondary,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
        if (onDelete != null) {
            Box(
                Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "移除 ${pack.name}",
                    tint = CarColors.TextTertiary,
                    modifier = Modifier.size(11.dp),
                )
            }
        }
    }
}

@Composable
private fun CommunityDialog(
    store: DashboardStore,
    onDismiss: () -> Unit,
    onInstalled: (DashboardPack) -> Unit,
    onApply: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf(store.communitySource()) }
    var entries by remember { mutableStateOf<List<CommunityEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var installingId by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadKey) {
        loading = true
        error = null
        store.loadIndex(source)
            .onSuccess { entries = it; loading = false }
            .onFailure { error = it.message ?: "社区源读取失败"; loading = false }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.9f),
            shape = RoundedCornerShape(20.dp),
            color = CarColors.Surface,
        ) {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("社区仪表盘", color = CarColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "声明式布局包 · 不含可执行代码 · 仅读取本机遥测",
                            color = CarColors.TextTertiary,
                            fontSize = 9.5.sp,
                            maxLines = 1,
                        )
                    }
                    Box(
                        Modifier.size(30.dp).clip(CircleShape).background(CarColors.SurfaceHigh).clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Close, "关闭", tint = CarColors.TextSecondary, modifier = Modifier.size(16.dp)) }
                }

                Spacer(Modifier.height(10.dp))

                // 社区源地址：内置示例是 asset://，也可以换成任意 https 索引
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = source,
                        onValueChange = { source = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 10.5.sp),
                        label = { Text("社区源（https://… 或 asset://）", fontSize = 9.5.sp) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    )
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(CarColors.Accent.copy(alpha = 0.16f))
                            .clickable {
                                store.setCommunitySource(source)
                                reloadKey++
                            },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.Refresh, "刷新", tint = CarColors.Accent, modifier = Modifier.size(17.dp)) }
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        if (source.startsWith("asset://")) "当前：内置示例源（离线可用）" else "当前：自定义网络源",
                        color = CarColors.TextTertiary,
                        fontSize = 9.sp,
                    )
                    TextButton(
                        onClick = { source = DashboardStore.DEFAULT_INDEX; store.setCommunitySource(""); reloadKey++ },
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.height(20.dp),
                    ) { Text("恢复默认源", fontSize = 9.sp, color = CarColors.Accent) }
                }

                Spacer(Modifier.height(6.dp))

                Box(Modifier.fillMaxWidth().weight(1f)) {
                    when {
                        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = CarColors.Accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                        }
                        error != null -> Column(
                            Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("读取失败", color = CarColors.Danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(error ?: "", color = CarColors.TextTertiary, fontSize = 10.sp, maxLines = 3)
                            Spacer(Modifier.height(10.dp))
                            TextButton(onClick = { reloadKey++ }) {
                                Text("重试", color = CarColors.Accent, fontSize = 11.sp)
                            }
                        }
                        entries.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("这个源里还没有仪表盘", color = CarColors.TextTertiary, fontSize = 11.sp)
                        }
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(entries, key = { it.id }) { entry ->
                                CommunityRow(
                                    entry = entry,
                                    busy = installingId == entry.id,
                                    onInstall = {
                                        scope.launch {
                                            installingId = entry.id
                                            store.download(entry)
                                                .onSuccess { pack -> onInstalled(pack) }
                                                .onFailure {
                                                    installingId = null
                                                    Toast.makeText(
                                                        ctx,
                                                        "安装失败：${it.message ?: "请检查网络或包格式"}",
                                                        Toast.LENGTH_LONG,
                                                    ).show()
                                                }
                                        }
                                    },
                                    onApply = { onApply(entry.id) },
                                )
                            }
                        }
                    }
                }

                Text(
                    "安装后会出现在上方切换条；再次点击可切换。第三方包由社区作者提供，CarOS 不做内容审核。",
                    color = CarColors.TextTertiary,
                    fontSize = 9.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun CommunityRow(
    entry: CommunityEntry,
    busy: Boolean,
    onInstall: () -> Unit,
    onApply: () -> Unit,
) {
    val accent = com.caros.headunit.ui.dashboard.parseDashColor(entry.accent, CarColors.Accent)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CarColors.SurfaceHigh)
            .padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp)).background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(entry.name.take(1), color = accent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(entry.name, color = CarColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(
                    "  ${entry.author} · v${entry.version}",
                    color = CarColors.TextTertiary,
                    fontSize = 9.sp,
                    maxLines = 1,
                )
            }
            Text(
                entry.description.ifBlank { "作者未填写说明" },
                color = CarColors.TextSecondary,
                fontSize = 9.5.sp,
                maxLines = 2,
            )
            if (entry.tags.isNotEmpty()) {
                Text(
                    entry.tags.joinToString(" · "),
                    color = accent.copy(alpha = 0.85f),
                    fontSize = 9.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
        if (busy) {
            CircularProgressIndicator(color = accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        } else {
            Row(
                Modifier
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.16f))
                    .clickable { if (entry.installed) onApply() else onInstall() }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    if (entry.installed) Icons.Filled.Check else Icons.Filled.Download,
                    null,
                    tint = accent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    if (entry.installed) "应用" else "安装",
                    color = accent,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

