package com.caros.headunit.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionState
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.caros.headunit.data.toTelemetrySnapshot
import com.caros.headunit.ui.VehicleViewModel
import com.caros.headunit.ui.cast.CastConfig
import com.caros.headunit.ui.cast.CastPhase
import com.caros.headunit.ui.cast.CastNetwork
import com.caros.headunit.ui.cast.CastPrefs
import com.caros.headunit.ui.cast.NearbyWifi
import com.caros.headunit.ui.cast.P2pPeer
import com.caros.headunit.ui.cast.ProbeHit
import com.caros.headunit.ui.cast.WifiDirectLink
import com.caros.headunit.ui.cast.CastStats
import com.caros.headunit.ui.cast.AutoConnect
import com.caros.headunit.ui.cast.NinebotCastSession
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.components.SectionTitle
import com.caros.headunit.ui.dashboard.LegacyDashboard
import com.caros.headunit.ui.theme.CarColors
import com.zyfzsi.ninebotdash.core.stream.NinebotDashboardModel

/**
 * 投屏到九号 TFT 仪表。
 *
 * 页面本身很轻：它只是配置 + 状态面板，真正干活的是 [NinebotCastSession] 的三条后台线程。
 * 退出页面即停投，避免用户以为「关掉界面就不推了」而实际还在烧电。
 *
 * 布局分两套：车机是 848×480 的横屏，单列怎么压都放不下「按钮 + 状态」，
 * 所以宽屏走左右双列（左配置右状态），手机竖屏保持单列滚动。
 */
@Composable
fun CastScreen(
    vm: VehicleViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onBack() }
    val ctx = LocalContext.current
    val view = LocalView.current

    val telemetry by vm.telemetry.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val projection by vm.tftProjection.collectAsStateWithLifecycle()
    // 车架号只用来生成候选口令，不参与连接
    val credential by vm.credentialInfo.collectAsStateWithLifecycle()

    // 闭包里必须读 State 而不是捕获当时的值，否则投出去的是进页面那一刻的画面
    val liveTelemetry = rememberUpdatedState(telemetry)
    val liveConnected = rememberUpdatedState(connection.isConnected)
    val liveTheme = rememberUpdatedState(LegacyThemePrefs.load(ctx))

    var config by remember { mutableStateOf(CastPrefs.load(ctx)) }

    val session = remember {
        NinebotCastSession(
            ctx = ctx.applicationContext,
            snapshotProvider = {
                liveTelemetry.value.toTelemetrySnapshot(liveConnected.value)
            },
            themeProvider = { liveTheme.value },
        )
    }
    val stats by session.stats.collectAsStateWithLifecycle()

    // 投屏时别让屏幕灭掉；离开页面恢复系统默认
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            session.stop()
            // 不停在这里退屏的话，车机会停在最后一帧，看着像死机
            vm.stopDashProjection()
        }
    }

    val supported = remember { NinebotDashboardModel.entries.filter { CastConfig(model = it).supported } }

    val pickModel: (NinebotDashboardModel) -> Unit = { model ->
        config = CastPrefs.applyModel(ctx, model)
    }
    val pickFps: (Int) -> Unit = { fps ->
        config = config.copy(fps = fps).also { CastPrefs.save(ctx, it) }
    }
    // 直连（Wi-Fi Direct）建组后拿到的网络，投屏 socket 要绑它
    var directNetwork by remember { mutableStateOf<android.net.Network?>(null) }
    val pickTarget: (String) -> Unit = { ip ->
        if (ip.isNotBlank() && ip != config.targetIp) {
            config = config.copy(targetIp = ip).also { CastPrefs.save(ctx, it) }
        }
    }
    val toggle: () -> Unit = {
        if (stats.running) {
            session.stop()
            // 只停推流不退屏，车机会冻在最后一帧，看着像死机
            vm.stopDashProjection()
        } else {
            CastPrefs.save(ctx, config)
            // 先让仪表切进接收态：仪表自己不会进这个状态，必须靠 BLE 指令唤醒
            vm.startDashProjection()
            // 直连 / 应用内连上的热点都不在默认路由上，不绑 socket 的话包会走手机原来的网，车机收不到
            session.start(config, directNetwork ?: CastNetwork.currentLink()?.network)
        }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth > 700.dp
        Column(Modifier.fillMaxSize().padding(if (wide) 10.dp else 12.dp)) {
            Header(stats = stats, onBack = onBack)
            Spacer(Modifier.height(if (wide) 7.dp else 10.dp))

            if (wide) {
                Row(
                    Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 开始按钮钉在列底、不参与滚动：车机上不该出现"要滑动才能按到主操作"
                    Column(Modifier.weight(1.12f).fillMaxSize()) {
                        Column(
                            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            NetworkCard(
                                config, stats, compact = true,
                                serial = credential?.sn,
                                projection = projection,
                                bleConnected = connection.isConnected,
                                onPickTarget = pickTarget,
                                onDirectNetwork = { directNetwork = it },
                                onWakeDash = { vm.startDashProjection() },
                            )
                            TargetSection(config, supported, stats.running, pickModel, compact = true)
                            FpsSection(config, stats.running, pickFps, compact = true)
                        }
                        Spacer(Modifier.height(6.dp))
                        StartButton(stats.running, toggle, height = 44)
                    }
                    Column(
                        Modifier.weight(1f).fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PreviewCard(config = config, snapshot = telemetry.toTelemetrySnapshot(connection.isConnected))
                        StatusCard(stats, config, compact = true, projection = projection)
                        HintText(compact = true)
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NetworkCard(
                        config, stats, compact = false,
                        serial = credential?.sn,
                        projection = projection,
                        bleConnected = connection.isConnected,
                        onPickTarget = pickTarget,
                        onDirectNetwork = { directNetwork = it },
                        onWakeDash = { vm.startDashProjection() },
                    )
                    TargetSection(config, supported, stats.running, pickModel, compact = false)
                    FpsSection(config, stats.running, pickFps, compact = false)
                    StartButton(stats.running, toggle, height = 50)
                    StatusCard(stats, config, compact = false, projection = projection)
                    HintText(compact = false)
                }
            }
        }
    }
}

/**
 * 投送画面的实时预览。
 *
 * 直接调投屏用的同一个 [LegacyDashboard.renderFrame]，按目标分辨率出图再等比缩到卡片里 ——
 * 所以「预览里长什么样，车机上就长什么样」，不是另画一版示意图。
 *
 * 600ms 一帧：预览是给人确认「投对了」用的，不需要跟投屏本身一样流畅，
 * 更快的刷新只会让这条渲染和投屏线程抢 renderLock。
 */
@Composable
private fun PreviewCard(config: CastConfig, snapshot: TelemetrySnapshot) {
    val ctx = LocalContext.current
    val ref = remember { LegacyThemePrefs.load(ctx) }
    val liveSnap = rememberUpdatedState(snapshot)
    var frame by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(ref, config.model) {
        while (true) {
            frame = runCatching {
                LegacyDashboard.renderFrame(
                    ctx = ctx,
                    snapshot = liveSnap.value,
                    ref = ref,
                    widthPx = config.width,
                    heightPx = config.height,
                    timeMs = System.currentTimeMillis(),
                )
            }.getOrNull()
            delay(600)
        }
    }

    CarCard(Modifier.fillMaxWidth(), padding = 8) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "投送画面",
                    color = CarColors.TextSecondary, fontSize = 9.sp, fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "${config.width}×${config.height}",
                    color = CarColors.TextTertiary, fontSize = 8.sp,
                )
            }
            val bmp = frame
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(config.width.toFloat() / config.height.toFloat())
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "投送预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text("预览生成中", color = CarColors.TextTertiary, fontSize = 9.sp)
                }
            }
        }
    }
}

@Composable
private fun Header(stats: CastStats, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(CarColors.SurfaceHigh)
                .clickable { onBack() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.AutoMirrored.Filled.ArrowBack, "返回",
                tint = CarColors.TextPrimary, modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("投屏到车机", color = CarColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text("把当前仪表盘推到九号 TFT 屏上显示", color = CarColors.TextTertiary, fontSize = 10.sp)
        }
        StatusPill(stats)
    }
}

private enum class NetAction { P2P_SCAN, P2P_CONNECT, AP_JOIN, PROBE, SCAN_WIFI }

/**
 * 车机网络卡：把「连热点 + 找车机」这两步做成能点的，而不是让你去系统设置里翻。
 *
 * 密码这件事不靠猜：走系统原生选网（`setSsidPattern`），该热点如果之前被九号出行
 * 连过、凭据已在系统里，点一下就直连；没有凭据的系统会弹自己的输入框。
 * 我们既不存明文密码，也不假装知道它。
 */
@Composable
private fun NetworkCard(
    config: CastConfig,
    stats: CastStats,
    compact: Boolean,
    serial: String?,
    projection: NinebotTFTProjectionState,
    bleConnected: Boolean,
    onPickTarget: (String) -> Unit,
    onDirectNetwork: (android.net.Network?) -> Unit,
    onWakeDash: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var wifi by remember { mutableStateOf(CastNetwork.status(ctx)) }
    var hits by remember { mutableStateOf<List<ProbeHit>>(emptyList()) }
    var busy by remember { mutableStateOf<NetAction?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }

    // 直连（Wi-Fi Direct）：这条路不需要密码，所以放在第一位
    val p2p = remember { WifiDirectLink(ctx.applicationContext) }
    var peers by remember { mutableStateOf<List<P2pPeer>>(emptyList()) }
    var showPeers by remember { mutableStateOf(false) }

    // 附近 Wi-Fi 列表：连不上时先看车机到底开没开热点，比反复输密码有用
    var showNearby by remember { mutableStateOf(false) }
    var nearby by remember { mutableStateOf<List<NearbyWifi>>(emptyList()) }
    var scanNote by remember { mutableStateOf<String?>(null) }

    // 一键连：蓝牙 → 唤醒 → 热点 → 直连 → 探测，串起来自动跑，卡在哪一步标红
    var showAuto by remember { mutableStateOf(false) }
    var autoSteps by remember { mutableStateOf<List<AutoConnect.Step>>(emptyList()) }
    var autoBusy by remember { mutableStateOf(false) }
    var autoNote by remember { mutableStateOf<String?>(null) }
    var autoJob by remember { mutableStateOf<Job?>(null) }

    // 自动流程跑在协程里，闭包会一直持有启动那一刻的值——必须读 State 才能拿到最新状态
    val liveProjection = rememberUpdatedState(projection)
    val liveBle = rememberUpdatedState(bleConnected)

    DisposableEffect(Unit) {
        onDispose { autoJob?.cancel() }
    }

    // 投屏中网络不会变，降频刷新；空闲时 2 秒一次，连上车机热点能立刻反映出来
    LaunchedEffect(stats.running) {
        while (true) {
            wifi = CastNetwork.status(ctx)
            delay(if (stats.running) 5_000 else 2_000)
        }
    }

    val runProbe: suspend (android.net.Network?) -> Unit = { net ->
        val found = CastNetwork.probe(
            hosts = CastNetwork.candidateHosts(wifi.localIp, config.targetIp),
            network = net,
        )
        hits = found
        if (found.isEmpty()) {
            notice = "车机没应答。先看上面「仪表」那行：没回执就说明它没开门。"
        } else {
            notice = null
            found.firstOrNull()?.let { onPickTarget(it.host) }
        }
    }

    if (showPeers) {
        AlertDialog(
            onDismissRequest = { showPeers = false },
            title = { Text("选择车机", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (peers.isEmpty()) {
                        Text("没搜到设备。仪表得先接受开屏指令才会建组。", fontSize = 11.sp)
                    } else {
                        peers.forEach { peer ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (busy == NetAction.P2P_CONNECT) CarColors.SurfaceHigh
                                        else Color.Transparent
                                    )
                                    .clickable(enabled = busy == null) {
                                        showPeers = false
                                        busy = NetAction.P2P_CONNECT
                                        notice = null
                                        scope.launch {
                                            p2p.connect(peer).onSuccess { link ->
                                                onDirectNetwork(link.network)
                                                onPickTarget(link.groupOwnerIp)
                                                busy = NetAction.PROBE
                                                runProbe(link.network)
                                            }.onFailure { t ->
                                                notice = t.message ?: "直连失败"
                                            }
                                            busy = null
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    peer.name,
                                    color = CarColors.TextPrimary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                if (peer.isLikelyDash) {
                                    Text("像车机", color = CarColors.Success, fontSize = 8.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPeers = false }) { Text("取消", fontSize = 12.sp) }
            },
        )
    }

    if (showNearby) {
        AlertDialog(
            onDismissRequest = { showNearby = false },
            title = { Text("附近 Wi-Fi", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    when {
                        busy == NetAction.SCAN_WIFI -> Text("正在扫描…", fontSize = 11.sp)
                        scanNote != null -> Text(scanNote.orEmpty(), fontSize = 10.sp, lineHeight = 14.sp)
                        nearby.isEmpty() -> Text("没扫到热点", fontSize = 11.sp)
                        else -> {
                            Text(
                                "列表里没有车机热点，多半是它没接受开屏指令——跟密码无关。",
                                fontSize = 9.sp,
                                lineHeight = 13.sp,
                                color = CarColors.TextTertiary,
                            )
                            Spacer(Modifier.height(4.dp))
                            nearby.forEach { ap ->
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (ap.maybeDash) CarColors.Success.copy(alpha = 0.10f)
                                            else Color.Transparent
                                        )
                                        .clickable(enabled = busy == null) {
                                            showNearby = false
                                            notice = null
                                            busy = NetAction.AP_JOIN
                                            scope.launch {
                                                CastNetwork.joinBySsid(ctx, ap.ssid)
                                                    .onSuccess { link ->
                                                        onDirectNetwork(link.network)
                                                        wifi = CastNetwork.status(ctx)
                                                        busy = NetAction.PROBE
                                                        runProbe(link.network)
                                                    }
                                                    .onFailure { t -> notice = t.message ?: "连接失败" }
                                                busy = null
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    // 信号用条数表示，比 dBm 直观
                                    Text(
                                        "▮".repeat(signalBars(ap.level)) + "▯".repeat(4 - signalBars(ap.level)),
                                        color = if (signalBars(ap.level) >= 3) CarColors.Success else CarColors.TextTertiary,
                                        fontSize = 8.sp,
                                    )
                                    Text(
                                        ap.ssid,
                                        color = CarColors.TextPrimary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (ap.maybeDash) {
                                        Text("像车机", color = CarColors.Success, fontSize = 8.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showNearby = false }) { Text("关闭", fontSize = 12.sp) }
            },
        )
    }

    if (showAuto) {
        AlertDialog(
            onDismissRequest = { if (!autoBusy) showAuto = false },
            title = { Text("一键连车机", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (autoSteps.isEmpty()) {
                        Text(
                            "依次试：蓝牙 → 唤醒仪表 → 连热点（含出厂密码）→ Wi-Fi 直连 → 找车机。" +
                                "哪一步红了，卡点就在哪。",
                            color = CarColors.TextSecondary, fontSize = 10.sp, lineHeight = 14.sp,
                        )
                    } else {
                        autoSteps.forEach { st ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    stepMark(st.state),
                                    color = stepTint(st.state),
                                    fontSize = 11.sp,
                                    modifier = Modifier.width(12.dp),
                                )
                                Text(
                                    st.title,
                                    color = CarColors.TextPrimary,
                                    fontSize = 10.sp,
                                    modifier = Modifier.width(74.dp),
                                )
                                Text(
                                    st.detail,
                                    color = CarColors.TextTertiary,
                                    fontSize = 9.sp,
                                    lineHeight = 12.sp,
                                    maxLines = 2,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    autoNote?.let {
                        Spacer(Modifier.height(2.dp))
                        Text(it, color = CarColors.Warning, fontSize = 9.sp, lineHeight = 13.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (autoBusy) {
                            autoJob?.cancel()
                            autoBusy = false
                        } else {
                            autoBusy = true
                            autoNote = null
                            autoSteps = emptyList()
                            autoJob = scope.launch {
                                AutoConnect(
                                    ctx = ctx.applicationContext,
                                    serial = serial,
                                    wake = onWakeDash,
                                    projection = { liveProjection.value },
                                    bleConnected = { liveBle.value },
                                    p2p = p2p,
                                ).run { steps -> autoSteps = steps }
                                    .onSuccess { out ->
                                        onDirectNetwork(out.network)
                                        onPickTarget(out.host)
                                        wifi = CastNetwork.status(ctx)
                                        hits = CastNetwork.probe(
                                            CastNetwork.candidateHosts(
                                                CastNetwork.localIpv4() ?: "", out.host,
                                            ),
                                            out.network,
                                        )
                                        autoNote = "通了：${out.via} · 车机 ${out.host}"
                                    }
                                    .onFailure { t -> autoNote = t.message ?: "没连上" }
                                autoBusy = false
                            }
                        }
                    },
                ) {
                    Text(
                        when {
                            autoBusy -> "停止"
                            autoNote != null -> "重试"
                            else -> "开始"
                        },
                        fontSize = 12.sp,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    autoJob?.cancel()
                    autoBusy = false
                    showAuto = false
                }) { Text("关闭", fontSize = 12.sp) }
            },
        )
    }

    CarCard(Modifier.fillMaxWidth(), padding = if (compact) 8 else 12) {
        Column(verticalArrangement = Arrangement.spacedBy((if (compact) 4 else 7).dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Icon(
                    Icons.Filled.Wifi, null,
                    tint = if (wifi.inDashSubnet) CarColors.Success else CarColors.Accent,
                    modifier = Modifier.size(if (compact) 14.dp else 16.dp),
                )
                Text(
                    "车机网络",
                    color = CarColors.TextPrimary,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    when {
                        wifi.inDashSubnet -> "已在车机网段"
                        wifi.connected -> "不在车机网段"
                        else -> "未连 Wi-Fi"
                    },
                    color = when {
                        wifi.inDashSubnet -> CarColors.Success
                        wifi.connected -> CarColors.Warning
                        else -> CarColors.TextTertiary
                    },
                    fontSize = 9.sp,
                )
            }

            Text(
                "${wifi.ssid.ifBlank { "SSID 读不到" }} · ${wifi.localIp.ifBlank { "无地址" }}",
                color = CarColors.TextSecondary,
                fontSize = if (compact) 9.sp else 10.sp,
                maxLines = 1,
            )

            OpenStateRow(projection, bleConnected, compact)

            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                ActionChip(
                    text = "直连车机",
                    busy = busy == NetAction.P2P_SCAN || busy == NetAction.P2P_CONNECT,
                    compact = compact,
                ) {
                    busy = NetAction.P2P_SCAN
                    notice = null
                    // 车机只有在投屏接收态才建直连组，所以必须先发开屏指令把它叫醒，
                    // 否则 discover 扫到的永远是空气。等 500ms 让它把组开起来。
                    onWakeDash()
                    scope.launch {
                        delay(500)
                        peers = if (p2p.available) p2p.discover() else emptyList()
                        busy = null
                        if (peers.isEmpty()) {
                            notice = "没搜到可直连的设备。先看「仪表」那行是不是没回执，再确认没有别的手机连着它。"
                        } else {
                            showPeers = true
                        }
                    }
                }
                ActionChip(
                    text = "Wi-Fi 热点",
                    busy = busy == NetAction.AP_JOIN,
                    compact = compact,
                ) {
                    busy = NetAction.AP_JOIN
                    notice = null
                    // 热点同样只在接收态才开；叫不醒就只剩系统里那个"连上了却不通"的旧热点
                    onWakeDash()
                    scope.launch {
                        delay(500)
                        CastNetwork.joinViaPicker(ctx, CastNetwork.HOTSPOT_PREFIXES.first())
                            .onSuccess { link ->
                                onDirectNetwork(link.network)
                                wifi = CastNetwork.status(ctx)
                                busy = NetAction.PROBE
                                runProbe(link.network)
                            }
                            .onFailure { t -> notice = t.message ?: "连接失败" }
                        busy = null
                    }
                }
                ActionChip(
                    text = "探测",
                    busy = busy == NetAction.PROBE,
                    compact = compact,
                ) {
                    busy = NetAction.PROBE
                    notice = null
                    scope.launch {
                        runProbe(CastNetwork.currentLink()?.network)
                        busy = null
                    }
                }
            }

            if (hits.isNotEmpty()) {
                Text(
                    "命中 " + hits.joinToString("、") { "${it.host}（${it.rttMs}ms）" },
                    color = CarColors.Success,
                    fontSize = if (compact) 9.sp else 10.sp,
                    maxLines = 1,
                )
            }

            notice?.let {
                Text(
                    it,
                    color = CarColors.Warning,
                    fontSize = if (compact) 9.sp else 10.sp,
                    lineHeight = if (compact) 12.sp else 14.sp,
                )
            }

            if (notice == null && hits.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (compact) "连不上？" else "连不上先看车机开没开热点",
                        color = CarColors.TextTertiary,
                        fontSize = 9.sp,
                        maxLines = 1,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        if (busy == NetAction.SCAN_WIFI) "扫描中…" else "附近 Wi-Fi ›",
                        color = CarColors.Accent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = busy == null) {
                                showNearby = true
                                scanNote = null
                                busy = NetAction.SCAN_WIFI
                                scope.launch {
                                    CastNetwork.scanNearby(ctx)
                                        .onSuccess { nearby = it }
                                        .onFailure { t ->
                                            nearby = emptyList()
                                            scanNote = t.message
                                        }
                                    busy = null
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    // 连不上时的主入口：一个按钮把四条路都跑一遍
                    if (!stats.running) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "一键连 ›",
                            color = CarColors.Accent,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = busy == null) { showAuto = true }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun stepMark(state: AutoConnect.State): String = when (state) {
    AutoConnect.State.OK -> "✓"
    AutoConnect.State.FAIL -> "✕"
    AutoConnect.State.RUNNING -> "…"
    AutoConnect.State.SKIP -> "–"
    AutoConnect.State.PENDING -> "·"
}

private fun stepTint(state: AutoConnect.State): Color = when (state) {
    AutoConnect.State.OK -> CarColors.Success
    AutoConnect.State.FAIL -> CarColors.Warning
    AutoConnect.State.RUNNING -> CarColors.Accent
    else -> CarColors.TextTertiary
}

/** -50dBm 以上满格，-90 以下一格。只用来给人一个直观感受，不参与任何判断。 */
private fun signalBars(level: Int): Int = when {
    level >= -55 -> 4
    level >= -67 -> 3
    level >= -78 -> 2
    else -> 1
}

@Composable
private fun ActionChip(
    text: String,
    busy: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(CarColors.SurfaceHigh)
            .clickable(enabled = !busy) { onClick() }
            .padding(horizontal = if (compact) 9.dp else 11.dp, vertical = if (compact) 5.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (busy) "处理中…" else text,
            color = if (busy) CarColors.TextTertiary else CarColors.TextPrimary,
            fontSize = if (compact) 9.sp else 10.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun TargetSection(
    config: CastConfig,
    supported: List<NinebotDashboardModel>,
    running: Boolean,
    onPick: (NinebotDashboardModel) -> Unit,
    compact: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SectionTitle("目标屏幕", compact = true)
        supported.forEach { model ->
            ModelRow(
                model = model,
                selected = model == config.model,
                enabled = !running,
                compact = compact,
                onClick = { onPick(model) },
            )
        }
    }
}

@Composable
private fun FpsSection(
    config: CastConfig,
    running: Boolean,
    onPick: (Int) -> Unit,
    compact: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        SectionTitle("帧率", compact = true, trailing = "${config.fps} fps")
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            config.model.availableFpsOptions.forEach { fps ->
                val on = fps == config.fps
                Box(
                    Modifier
                        .weight(1f)
                        .height(if (compact) 30.dp else 34.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (on) CarColors.Accent.copy(alpha = 0.16f) else CarColors.SurfaceHigh)
                        .border(1.dp, if (on) CarColors.Accent else Color.Transparent, RoundedCornerShape(9.dp))
                        .clickable(enabled = !running) { onPick(fps) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "$fps",
                        color = if (on) CarColors.Accent else CarColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        // 车机宽屏高度紧张，这条注脚只在手机竖屏上显示；宽屏把它并进 trailing
        if (!compact) {
            Text(
                "码率 ${config.effectiveBitrate / 1000} kbps · ${if (config.usesJpeg) "JPEG 逐帧" else "H.264 Baseline"}",
                color = CarColors.TextTertiary, fontSize = 9.sp,
            )
        }
    }
}

@Composable
private fun StartButton(running: Boolean, onClick: () -> Unit, height: Int) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (running) CarColors.Danger.copy(alpha = 0.18f) else CarColors.Accent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.Cast, null,
                tint = if (running) CarColors.Danger else Color(0xFF04121A),
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (running) "停止投送" else "开始投送",
                color = if (running) CarColors.Danger else Color(0xFF04121A),
                fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun StatusCard(
    stats: CastStats,
    config: CastConfig,
    compact: Boolean,
    projection: NinebotTFTProjectionState,
) {
    if (stats.phase == CastPhase.IDLE) {
        // 还没开始时用一张占位卡，避免右侧一列空着，也让用户知道点了之后会出现什么
        CarCard(Modifier.fillMaxWidth(), padding = if (compact) 10 else 12) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("还没有开始投送", color = CarColors.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "点「开始投送」后这里会显示帧率、码率、延迟和已发帧数。",
                    color = CarColors.TextTertiary, fontSize = 9.sp, lineHeight = 14.sp,
                )
                ProjectionRow(projection, compact)
            }
        }
        return
    }
    CarCard(Modifier.fillMaxWidth(), padding = if (compact) 10 else 12) {
        Column(verticalArrangement = Arrangement.spacedBy((if (compact) 6 else 8).dp)) {
            Text(stats.message, color = CarColors.TextSecondary, fontSize = 10.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TinyStat("帧率", "%.1f fps".format(stats.fps))
                TinyStat("码率", "%.0f kbps".format(stats.kbps))
                TinyStat("延迟", if (stats.rttMs > 0) "%.0f ms".format(stats.rttMs) else "—")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TinyStat("已发帧", "${stats.framesSent}")
                TinyStat("丢帧", "${stats.droppedFrames}")
                TinyStat("流量", "%.1f MB".format(stats.bytesSent / 1024.0 / 1024.0))
            }
            stats.receiverHint?.let {
                Text("车机反馈：$it", color = CarColors.Warning, fontSize = 9.sp)
            }
            ProjectionRow(projection, compact)
            if (stats.phase == CastPhase.STREAMING && stats.framesSent == 0L) {
                Text(
                    "还没发出画面。车机若仍停在主界面，说明开屏指令没被接受（多半是 BLE 没连或没认证）。",
                    color = CarColors.Warning, fontSize = 9.sp,
                )
            }
        }
    }
}

/**
 * 仪表到底有没有「开门」。
 *
 * 部分车型的仪表没有投屏入口、没有 Wi-Fi 开关，唯一能进接收态的方式就是 BLE 的
 * `0x23:0x71`。所以判断依据只能是**仪表回不回执**，不是车机上有没有某个界面。
 * 这一行放在网络卡里，是因为「连不上」九成不是密码问题，而是卡在这。
 */
@Composable
private fun OpenStateRow(
    projection: NinebotTFTProjectionState,
    bleConnected: Boolean,
    compact: Boolean,
) {
    val (text, tint) = when {
        projection is NinebotTFTProjectionState.Active ->
            "已接受开屏，热点跟它一起来" to CarColors.Success
        projection is NinebotTFTProjectionState.Starting ->
            "正在唤醒，等它回执…" to CarColors.Warning
        projection is NinebotTFTProjectionState.NoAckFallback ->
            "没回执，这代固件可能不支持" to CarColors.Warning
        projection is NinebotTFTProjectionState.DashboardExited ->
            "仪表自己退出了投屏" to CarColors.Warning
        projection is NinebotTFTProjectionState.Stopping -> "正在退屏…" to CarColors.TextSecondary
        !bleConnected -> "蓝牙没连，指令发不出去" to CarColors.Warning
        else -> "还没叫醒（开始投送时会自动发）" to CarColors.TextTertiary
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("仪表", color = CarColors.TextTertiary, fontSize = if (compact) 9.sp else 10.sp)
        Text(text, color = tint, fontSize = if (compact) 9.sp else 10.sp, maxLines = 1)
    }
}

/**
 * 仪表开屏状态。
 *
 * 这一行是排查「有帧但车机黑屏」的关键：帧数在涨、这里却是「待命」，
 * 说明画面推到了网上但没有人在收 —— 仪表还没被切进接收态。
 */
@Composable
private fun ProjectionRow(projection: NinebotTFTProjectionState, compact: Boolean) {
    val (label, tint) = when (projection) {
        is NinebotTFTProjectionState.Active -> "已切到投屏接收态" to CarColors.Success
        is NinebotTFTProjectionState.Starting -> "正在唤醒仪表…" to CarColors.Warning
        is NinebotTFTProjectionState.Stopping -> "正在退屏…" to CarColors.TextSecondary
        is NinebotTFTProjectionState.DashboardExited -> "车机上按了退出" to CarColors.Warning
        is NinebotTFTProjectionState.NoAckFallback -> "仪表没应答" to CarColors.Warning
        NinebotTFTProjectionState.Idle -> "待命（未发开屏指令）" to CarColors.TextTertiary
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("仪表", color = CarColors.TextTertiary, fontSize = if (compact) 9.sp else 10.sp)
        Text(label, color = tint, fontSize = if (compact) 9.sp else 10.sp, maxLines = 1)
    }
}

@Composable
private fun HintText(compact: Boolean) {
    Text(
        if (compact) {
            "车机屏只认自己的解码格式，这里推的是画面而非系统镜像；换主题即时生效。"
        } else {
            "车机屏只认自己的解码格式，所以这里推的是画面而不是系统镜像；" +
                "换主题会即时生效，因为每帧都按当前主题重画。"
        },
        color = CarColors.TextTertiary, fontSize = 9.sp, lineHeight = 14.sp,
    )
}

@Composable
private fun ModelRow(
    model: NinebotDashboardModel,
    selected: Boolean,
    enabled: Boolean,
    compact: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(if (selected) CarColors.Accent.copy(alpha = 0.13f) else CarColors.SurfaceHigh)
            .border(1.dp, if (selected) CarColors.Accent else Color.Transparent, RoundedCornerShape(11.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = (if (compact) 6 else 9).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                model.compactTitle,
                color = if (selected) CarColors.Accent else CarColors.TextPrimary,
                fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(model.pickerSubtitle, color = CarColors.TextTertiary, fontSize = 9.sp)
        }
        Text(
            if (model == NinebotDashboardModel.FOUR_THREE_INCH) "JPEG" else "H.264",
            color = CarColors.TextSecondary, fontSize = 9.sp,
        )
    }
}

@Composable
private fun StatusPill(stats: CastStats) {
    val (text, tint) = when (stats.phase) {
        CastPhase.STREAMING -> "投送中" to CarColors.Success
        CastPhase.STARTING -> "连接中" to CarColors.Warning
        CastPhase.ERROR -> "出错" to CarColors.Danger
        CastPhase.STOPPED -> "已停止" to CarColors.TextTertiary
        CastPhase.IDLE -> "未启动" to CarColors.TextTertiary
    }
    Row(
        Modifier
            .clip(RoundedCornerShape(20.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(tint))
        Spacer(Modifier.width(5.dp))
        Text(text, color = tint, fontSize = 9.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TinyStat(label: String, value: String) {
    Column {
        Text(label, color = CarColors.TextTertiary, fontSize = 8.sp)
        Text(value, color = CarColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}
