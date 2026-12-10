package com.caros.headunit.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.caros.headunit.BuildConfig
import com.caros.headunit.R
import com.caros.headunit.ble.BmsDevice
import com.caros.headunit.ble.CarBmsBridge
import com.caros.headunit.ble.CarNinebotBridge
import com.caros.headunit.data.BleDevice
import com.caros.headunit.data.BmsPrefs
import com.caros.headunit.data.BleKeyExport
import com.caros.headunit.data.BleKeyExportPayload
import com.caros.headunit.data.CredentialInfo
import com.caros.headunit.data.VehicleTelemetry
import com.caros.headunit.data.rides.Badge
import com.caros.headunit.data.rides.BadgeEngine
import com.caros.headunit.data.rides.BadgeStore
import com.caros.headunit.data.rides.LaunchTimer
import com.caros.headunit.data.rides.RideRecord
import com.caros.headunit.data.rides.RideRecorder
import com.caros.headunit.data.rides.RideStore
import com.caros.headunit.data.rides.RideSummary
import com.caros.headunit.log.RunLog
import com.zyfzsi.ninebotdash.ble.AndroidBleTransport
import com.zyfzsi.ninebotdash.ble.AndroidKeystoreCredentialStore
import com.zyfzsi.ninebotdash.core.bms.BMSConnectionState
import com.zyfzsi.ninebotdash.core.bms.BMSKind
import com.zyfzsi.ninebotdash.core.bms.BMSTelemetry
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEConnectionState
import com.zyfzsi.ninebotdash.core.ble.NinebotBLECredentials
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEPairingState
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionState
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattSnapshot
import com.zyfzsi.ninebotdash.core.vehicle.VehicleBrandCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * CarOS 车辆状态的单一数据源。
 *
 * 它只做一件事：把 [CarNinebotBridge]（NinebotDash 蓝牙配对被协议栈的封装）
 * 的回调转换为 Compose 可观测的 [StateFlow]；自身不含任何车辆协议逻辑。
 */
class VehicleViewModel(app: Application) : AndroidViewModel(app) {

    private val bridge = CarNinebotBridge(app)
    private val credentialStore = AndroidKeystoreCredentialStore(app.applicationContext)

    private val _devices = MutableStateFlow<List<BleDevice>>(emptyList())
    val devices: StateFlow<List<BleDevice>> = _devices.asStateFlow()

    private val _connection = MutableStateFlow<NinebotBLEConnectionState>(NinebotBLEConnectionState.Disconnected)
    val connection: StateFlow<NinebotBLEConnectionState> = _connection.asStateFlow()

    private val _pairing = MutableStateFlow<NinebotBLEPairingState>(NinebotBLEPairingState.Idle)
    val pairing: StateFlow<NinebotBLEPairingState> = _pairing.asStateFlow()

    private val _telemetry = MutableStateFlow(VehicleTelemetry())
    val telemetry: StateFlow<VehicleTelemetry> = _telemetry.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    /** 非九号品牌的标准 GATT 探测结果；null 表示还没探测过。 */
    private val _genericResult = MutableStateFlow<StandardGattSnapshot?>(null)
    val genericResult: StateFlow<StandardGattSnapshot?> = _genericResult.asStateFlow()

    private val _hasSavedCredential = MutableStateFlow(loadHasCredential())
    val hasSavedCredential: StateFlow<Boolean> = _hasSavedCredential.asStateFlow()

    /** 已保存凭证的摘要（SN / 协议 / 设备名），设置页用来显示"这是哪台车的钥匙"。 */
    private val _credentialInfo = MutableStateFlow(loadCredentialInfo())
    val credentialInfo: StateFlow<CredentialInfo?> = _credentialInfo.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    /** 仪表投屏通道状态（0x23:0x71 开屏 / 退屏）。只有投屏页关心。 */
    private val _tftProjection = MutableStateFlow<NinebotTFTProjectionState>(NinebotTFTProjectionState.Idle)
    val tftProjection: StateFlow<NinebotTFTProjectionState> = _tftProjection.asStateFlow()

    // ---------------- 电池 BMS（换电电池保护板）----------------

    private val _bmsDevices = MutableStateFlow<List<BmsDevice>>(emptyList())
    val bmsDevices: StateFlow<List<BmsDevice>> = _bmsDevices.asStateFlow()

    private val _bmsScanning = MutableStateFlow(false)
    val bmsScanning: StateFlow<Boolean> = _bmsScanning.asStateFlow()

    private val _bmsState = MutableStateFlow<BMSConnectionState>(BMSConnectionState.Disconnected)
    val bmsState: StateFlow<BMSConnectionState> = _bmsState.asStateFlow()

    private val _bmsTelemetry = MutableStateFlow(BMSTelemetry())
    val bmsTelemetry: StateFlow<BMSTelemetry> = _bmsTelemetry.asStateFlow()

    private val _bmsKind = MutableStateFlow(BMSKind.AUTO)
    val bmsKind: StateFlow<BMSKind> = _bmsKind.asStateFlow()

    private val _bmsLog = MutableStateFlow<List<String>>(emptyList())
    val bmsLog: StateFlow<List<String>> = _bmsLog.asStateFlow()

    private val _bmsConnectedName = MutableStateFlow("")
    val bmsConnectedName: StateFlow<String> = _bmsConnectedName.asStateFlow()

    /** 上次连过的电池，电池页用来显示"一键重连"。 */
    var savedBms: BmsPrefs.Saved? = null
        private set

    // ---------------- 行程记录 / 成就 / 加速计时 ----------------

    private val appCtx: Application get() = getApplication()

    private val recorder = RideRecorder { r -> onRideFinished(r) }
    private val launchTimer = LaunchTimer()

    private val _rides = MutableStateFlow<List<RideRecord>>(emptyList())
    val rides: StateFlow<List<RideRecord>> = _rides.asStateFlow()

    private val _rideLive = MutableStateFlow(RideRecorder.Live())
    val rideLive: StateFlow<RideRecorder.Live> = _rideLive.asStateFlow()

    private val _rideSummary = MutableStateFlow(RideSummary())
    val rideSummary: StateFlow<RideSummary> = _rideSummary.asStateFlow()

    private val _badges = MutableStateFlow<List<BadgeStore.Unlocked>>(emptyList())
    val badges: StateFlow<List<BadgeStore.Unlocked>> = _badges.asStateFlow()

    /** 刚解锁、还没弹过提示的徽章。UI 弹完调 [dismissBadge]。 */
    private val _newBadges = MutableStateFlow<List<Badge>>(emptyList())
    val newBadges: StateFlow<List<Badge>> = _newBadges.asStateFlow()

    private val _launchState = MutableStateFlow(LaunchTimer.State())
    val launchState: StateFlow<LaunchTimer.State> = _launchState.asStateFlow()

    private val _bestLaunch = MutableStateFlow(0.0)
    val bestLaunch: StateFlow<Double> = _bestLaunch.asStateFlow()

    private val _launchHistory = MutableStateFlow<List<Double>>(emptyList())
    val launchHistory: StateFlow<List<Double>> = _launchHistory.asStateFlow()

    /** 已经记过账的那次成绩，避免 DONE 状态每 400ms 重复落库。 */
    private var recordedLaunchSec = 0.0
    private var disconnectedSince = 0L

    init {
        bridge.onDevicesChanged = { list -> _devices.value = list }
        bridge.onConnectionChanged = { st ->
            if (st != _connection.value) {
                // 连接状态变化是排查「连不上」的第一现场，必须进日志
                RunLog.i("BLE", "连接状态 ${describe(_connection.value)} → ${describe(st)}")
            }
            _connection.value = st
        }
        bridge.onPairingChanged = { st ->
            if (st != _pairing.value) RunLog.i("BLE", "配对状态 ${describe(st)}")
            _pairing.value = st
        }
        bridge.onTelemetry = { t -> _telemetry.value = t }
        bridge.onPairingSucceeded = { creds ->
            CarNinebotBridge.savePairedCredentials(getApplication(), creds)
            _hasSavedCredential.value = true
            _credentialInfo.value = loadCredentialInfo()
            appendLog("配对成功，凭证已加密保存")
            // 配对后自动用新凭证建立遥测连接，进入实时读数
            if (bridge.connectSaved()) appendLog("正在用新凭证连接车辆…")
        }
        bridge.onMessage = { msg -> appendLog(msg) }
        bridge.onTftProjectionChanged = { st -> _tftProjection.value = st }
        bridge.onGenericResult = { snap ->
            _genericResult.value = snap
            appendLog(snap.summary())
            if (!snap.hasAnyReading) {
                appendLog("${snap.brand.shortName}没有暴露标准 GATT 服务——私有协议未公开，本机读不到整车遥测")
            }
        }

        savedBms = BmsPrefs.load(getApplication())
        _bmsKind.value = savedBms?.kind ?: BMSKind.AUTO
        bridge.bms.onDevices = { list -> _bmsDevices.value = list }
        bridge.bms.onScanning = { on -> _bmsScanning.value = on }
        bridge.bms.onState = { st -> _bmsState.value = st }
        bridge.bms.onTelemetry = { t -> _bmsTelemetry.value = t }
        bridge.bms.onConnectedDevice = { name, _ -> _bmsConnectedName.value = name }
        bridge.bms.onLogLines = { lines -> _bmsLog.value = lines }

        // 记录与徽章从磁盘读一次；盘上最多 200 条，解析是毫秒级，放 IO 线程不挡首屏
        viewModelScope.launch(Dispatchers.IO) {
            _bestLaunch.value = RideStore.bestLaunchSec(appCtx)
            _launchHistory.value = RideStore.launchHistory(appCtx)
            _rides.value = RideStore.load(appCtx)
            _badges.value = BadgeStore.load(appCtx)
            _rideSummary.value = RideSummary.of(
                _rides.value, System.currentTimeMillis(), _bestLaunch.value,
            )
        }
        startRideTicker()
    }

    // ---------------- 行程记录 / 成就 / 加速计时 ----------------

    /**
     * 400ms 采一次。
     *
     * 比遥测推送（BLE 大约 2–5Hz）略快一点，保证不漏推送；再快就是空转。
     * 时间源用 `uptimeMillis()`：`currentTimeMillis()` 会被系统对时拽着跳，dt 会变负数。
     */
    private fun startRideTicker() {
        viewModelScope.launch {
            while (isActive) {
                tickRides()
                delay(400)
            }
        }
    }

    private fun tickRides() {
        val t = _telemetry.value
        val now = SystemClock.uptimeMillis()
        val connected = _connection.value is NinebotBLEConnectionState.Connected

        val sample = if (connected) {
            RideRecorder.Sample(
                speedKmh = t.speedKmh,
                powerW = t.powerWatts.toDouble(),
                socPercent = t.batteryPercent.takeIf { it in 0..100 },
                vehicleTripKm = t.tripDistanceKm,
            )
        } else {
            RideRecorder.Sample(0.0, null)
        }
        _rideLive.value = recorder.tick(now, sample)

        // 断连超过 60 秒还在记录：收尾。否则在车库里坐着，停车时间会一直算进骑行时长。
        if (!connected && recorder.isRecording) {
            if (disconnectedSince == 0L) {
                disconnectedSince = now
            } else if (now - disconnectedSince > 60_000L) {
                recorder.finishNow(now)
                disconnectedSince = 0L
            }
        } else {
            disconnectedSince = 0L
        }

        val ls = launchTimer.tick(now, if (connected) t.speedKmh else 0.0)
        _launchState.value = ls
        if (ls.phase == LaunchTimer.Phase.DONE && ls.resultSec > 0 && ls.resultSec != recordedLaunchSec) {
            recordedLaunchSec = ls.resultSec
            onLaunchFinished(ls.resultSec)
        }
    }

    private fun onLaunchFinished(sec: Double) {
        viewModelScope.launch(Dispatchers.IO) {
            val (best, isNew) = RideStore.recordLaunch(appCtx, sec)
            _bestLaunch.value = best
            _launchHistory.value = RideStore.launchHistory(appCtx)
            refreshBadges()
            appendLog(
                if (isNew) String.format(Locale.US, "0–50 新纪录 %.2fs", sec)
                else String.format(Locale.US, "0–50 完成 %.2fs（最佳 %.2fs）", sec, best),
            )
        }
    }

    private fun onRideFinished(r: RideRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            _rides.value = RideStore.append(appCtx, r)
            refreshBadges()
            appendLog("已记录一次骑行：%.2f km".format(r.distanceKm))
        }
    }

    /** 重算汇总与徽章。调用方可能在 IO 线程，StateFlow 写入本身是线程安全的。 */
    private fun refreshBadges(nowMs: Long = System.currentTimeMillis()) {
        val summary = RideSummary.of(_rides.value, nowMs, _bestLaunch.value)
        _rideSummary.value = summary
        val unlocked = _badges.value.map { it.badge.id }.toSet()
        val fresh = BadgeEngine.newlyUnlocked(summary, unlocked)
        if (fresh.isEmpty()) return
        _badges.value = BadgeStore.unlock(appCtx, fresh, nowMs)
        _newBadges.value = _newBadges.value + fresh
        fresh.forEach { appendLog("解锁徽章：${it.title}") }
    }

    fun dismissBadge(badge: Badge) {
        _newBadges.value = _newBadges.value.filterNot { it == badge }
    }

    fun deleteRide(startMs: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            _rides.value = RideStore.delete(appCtx, startMs)
            refreshBadges()
        }
    }

    fun resetLaunch() {
        recordedLaunchSec = 0.0
        launchTimer.reset()
        _launchState.value = launchTimer.state()
    }

    /** 清空全部行程与徽章（设置页的"清除骑行数据"）。 */
    fun clearRideData() {
        viewModelScope.launch(Dispatchers.IO) {
            RideStore.clear(appCtx)
            BadgeStore.clear(appCtx)
            _rides.value = emptyList()
            _badges.value = emptyList()
            _newBadges.value = emptyList()
            _bestLaunch.value = 0.0
            _launchHistory.value = emptyList()
            refreshBadges()
        }
    }

    // ---------------- 电池 BMS 操作 ----------------

    fun startBmsScan() {
        if (!bridge.hasPermissions()) {
            appendLog("缺少蓝牙权限，请先授权")
            return
        }
        bridge.bms.startScan()
    }

    fun stopBmsScan() = bridge.bms.stopScan()

    fun connectBms(device: BmsDevice, kind: BMSKind = _bmsKind.value) {
        _bmsKind.value = kind
        BmsPrefs.save(getApplication(), device.address, device.name, kind)
        savedBms = BmsPrefs.load(getApplication())
        bridge.bms.connect(device.address, device.name, kind)
    }

    fun switchBmsKind(kind: BMSKind) {
        _bmsKind.value = kind
        BmsPrefs.saveKind(getApplication(), kind)
        bridge.bms.switchKind(kind)
    }

    fun disconnectBms() = bridge.bms.disconnect()

    fun clearBmsLog() = bridge.bms.clearLog()

    /** 用上次记录的 MAC / 名字直接重连（不重新扫）。 */
    fun reconnectSavedBms(): Boolean {
        val saved = savedBms ?: return false
        val target = saved.address.ifBlank { saved.name }
        if (target.isBlank()) return false
        _bmsKind.value = saved.kind
        bridge.bms.connect(saved.address, saved.name, saved.kind)
        return true
    }

    fun forgetBms() {
        bridge.bms.disconnect()
        BmsPrefs.clear(getApplication())
        savedBms = null
        appendLog("已忘记这块电池")
    }

    /** 电池遥测里是否有可用的 SOC（首页据此决定用电池还是车身的电量）。 */
    fun bmsSocOrNull(): Int? {
        val soc = _bmsTelemetry.value.socPercent ?: return null
        return soc.takeIf { it in 0..100 && _bmsState.value is BMSConnectionState.Connected }
    }

    private fun loadHasCredential(): Boolean = runCatching {
        credentialStore.loadPairedCredentials() != null || credentialStore.loadCredentials() != null
    }.getOrDefault(false)

    private fun loadCredentialInfo(): CredentialInfo? = runCatching {
        val creds = credentialStore.loadPairedCredentials()
            ?: credentialStore.loadCredentials()
            ?: return null
        CredentialInfo(
            sn = creds.sn,
            protocolName = creds.protocolKind.displayName,
            deviceHint = creds.preferredDeviceName ?: creds.preferredDeviceAddress,
        )
    }.getOrNull()

    private fun appendLog(msg: String) {
        val line = msg.trim()
        if (line.isEmpty()) return
        _log.value = (_log.value + line).takeLast(40)
        // 车辆页那 40 条只在界面上滚动，进程一死就没了；同步落一份到运行日志，
        // 用户反馈「连不上」时才有上下文。
        RunLog.i("车辆", line)
    }

    /** 状态类名太啰嗦，日志里只留可读的部分。 */
    private fun describe(st: Any?): String = when (st) {
        null -> "null"
        is NinebotBLEConnectionState -> st::class.simpleName ?: st.toString()
        is NinebotBLEPairingState -> st::class.simpleName ?: st.toString()
        else -> st.toString()
    }

    fun hasBlePermissions(): Boolean = bridge.hasPermissions()

    fun requiredPermissions(): Array<String> = AndroidBleTransport.requiredPermissions()

    fun startScan() {
        if (!bridge.hasPermissions()) {
            appendLog("缺少蓝牙权限，请先授权")
            return
        }
        _devices.value = emptyList()
        _genericResult.value = null
        _scanning.value = true
        bridge.startScan()
        appendLog("开始扫描附近车辆（九号 / 小牛 / 极核 / 爱玛 / 雅迪 / 绿源 / 台铃 / 首驱）…")
        bridge.stopScanAfter(12_000L) {
            _scanning.value = false
            appendLog("扫描结束，共发现 ${_devices.value.size} 台候选设备")
        }
    }

    fun stopScan() {
        bridge.stopScan()
        _scanning.value = false
    }

    fun startPairing(device: BleDevice) {
        stopScan()
        appendLog("开始一键配对：${device.name}")
        bridge.startPairing(device)
    }

    /**
     * 非九号品牌：只做标准 GATT 探测。
     *
     * 不伪装成配对——这些品牌没有可用的配对握手实现，写「配对」会让用户
     * 以为已接入整车，实际只拿到型号和固件。
     */
    fun readGeneric(device: BleDevice) {
        stopScan()
        appendLog("探测 ${device.brandShort} · ${device.name}（标准 GATT，最多 8 秒）")
        bridge.readGeneric(device)
    }

    /** 设备点进去的统一入口：九号走配对，其余走探测。 */
    fun openDevice(device: BleDevice) {
        if (device.supportsPairing) startPairing(device) else readGeneric(device)
    }

    /** 品牌支持矩阵，设置页/关于页展示用。 */
    fun brandCatalog() = VehicleBrandCatalog.supported

    fun cancelPairing() {
        bridge.cancelPairing()
        appendLog("已取消配对")
    }

    /**
     * 让仪表切到投屏接收态。仪表自己不会进这个状态，只能靠这条 BLE 指令。
     * 未连接 / 未完成 V2 认证时协议栈会拒发，状态停在 Idle 并写日志。
     */
    fun startDashProjection() = bridge.startDashProjection()

    /** 退屏，把仪表还给车机自己。 */
    fun stopDashProjection() = bridge.stopDashProjection()

    fun connectSaved() {
        if (bridge.connectSaved()) appendLog("正在用已保存凭证连接车辆…")
    }

    fun disconnect() {
        bridge.disconnect()
        appendLog("已断开车辆连接")
    }

    fun forgetCredential() {
        runCatching {
            credentialStore.deletePairedCredentials()
            credentialStore.deleteCredentials()
        }
        _hasSavedCredential.value = false
        _credentialInfo.value = null
        disconnect()
        appendLog("已清除本机车辆凭证")
    }

    fun refreshCredentialState() {
        _hasSavedCredential.value = loadHasCredential()
        _credentialInfo.value = loadCredentialInfo()
    }

    /**
     * 构建蓝牙密钥导出载荷（文件名 + 明文 JSON）。
     *
     * 没有已保存凭证时返回 null。导出的 `bleKeyHex` 是明文——这是给用户
     * 备份/迁移使用的，调用方必须提示风险，且不要写入日志。
     */
    fun buildBleKeyExport(): BleKeyExportPayload? {
        val creds = runCatching {
            credentialStore.loadPairedCredentials() ?: credentialStore.loadCredentials()
        }.getOrNull() ?: return null
        val app = getApplication<Application>()
        return runCatching {
            BleKeyExport.build(
                credentials = creds,
                appName = app.getString(R.string.app_name),
                appVersion = BuildConfig.VERSION_NAME,
                appPackage = BuildConfig.APPLICATION_ID,
            )
        }.getOrNull()
    }

    override fun onCleared() {
        super.onCleared()
        bridge.release()
    }
}
