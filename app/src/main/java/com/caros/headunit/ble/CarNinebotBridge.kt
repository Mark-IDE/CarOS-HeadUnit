package com.caros.headunit.ble

import android.app.Application
import android.os.Handler
import android.os.Looper
import com.caros.headunit.data.BleDevice
import com.caros.headunit.data.VehicleTelemetry
import com.zyfzsi.ninebotdash.ble.AndroidBleTransport
import com.zyfzsi.ninebotdash.ble.AndroidKeystoreCredentialStore
import com.zyfzsi.ninebotdash.core.ble.BLEDiscoveredDevice
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEConnectionState
import com.zyfzsi.ninebotdash.core.ble.NinebotBLECredentialPriorityResolver
import com.zyfzsi.ninebotdash.core.ble.NinebotBLECredentials
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEPairingClient
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEPairingState
import com.zyfzsi.ninebotdash.core.ble.NinebotBLEPairingTarget
import com.zyfzsi.ninebotdash.core.ble.NinebotBLETelemetryClient
import com.zyfzsi.ninebotdash.core.ble.NinebotBLETransportSwitch
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionMode
import com.zyfzsi.ninebotdash.core.ble.NinebotTFTProjectionState
import com.zyfzsi.ninebotdash.core.ble.NinebotVehicleProfile
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import com.zyfzsi.ninebotdash.core.vehicle.BrandMatch
import com.zyfzsi.ninebotdash.core.vehicle.BrandMatcher
import com.zyfzsi.ninebotdash.core.vehicle.BrandSupport
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattSnapshot
import com.zyfzsi.ninebotdash.core.vehicle.VehicleBrandCatalog

/**
 * 车机 <-> NinebotDash 真实 BLE 协议栈的桥接层。
 *
 * 底层直接复用上游 GPL-3.0 源码（core 协议栈 + AndroidBleTransport + Keystore 凭证存储），
 * 这里只负责：扫描结果聚合、一键配对状态转发、凭证连接、把 VehicleBLETelemetry 映射为车机 UI 模型。
 *
 * 除遥测读取外，只放行一条白名单指令：`0x23:0x71` 仪表投屏开屏 / 退屏（payload 仅 1 字节模式位）。
 * 这条指令只切仪表显示通道，不动电机、不动锁、不改参数。
 */
class CarNinebotBridge(app: Application) {

    private val ctx = app.applicationContext
    private val transport = AndroidBleTransport(ctx)

    /** 电池保护板侧（悦来等换电电池）走同一条 transport 的独立 BMS 通道。 */
    val bms: CarBmsBridge = CarBmsBridge(transport.bmsChannel)
    private val transportSwitch = NinebotBLETransportSwitch(transport)
    private val credentialStore = AndroidKeystoreCredentialStore(ctx)

    private val profile = NinebotVehicleProfile()

    private val telemetryClient = NinebotBLETelemetryClient(
        transport = transportSwitch.telemetryPort,
        clockSec = { System.nanoTime() / 1_000_000_000.0 }
    )
    private val pairingClient = NinebotBLEPairingClient(
        transport = transportSwitch.pairingPort,
        clockSec = { System.nanoTime() / 1_000_000_000.0 }
    )

    // ---- 对外回调（由 ViewModel 注册）----
    var onDevicesChanged: ((List<BleDevice>) -> Unit)? = null
    var onConnectionChanged: ((NinebotBLEConnectionState) -> Unit)? = null
    var onPairingChanged: ((NinebotBLEPairingState) -> Unit)? = null
    var onTelemetry: ((VehicleTelemetry) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null
    var onTftProjectionChanged: ((NinebotTFTProjectionState) -> Unit)? = null

    /** 仪表投屏通道的最后一次状态，供投屏页在注册回调前先拿一次。 */
    var tftProjectionState: NinebotTFTProjectionState = NinebotTFTProjectionState.Idle
        private set

    private val found = LinkedHashMap<String, BLEDiscoveredDevice>()

    /** 每个设备的品牌判定结果，和 [found] 同生命周期。 */
    private val matches = HashMap<String, BrandMatch>()

    private val genericReader = GenericGattReader(ctx)

    /** 标准 GATT 探测结果（九号以外的品牌）。 */
    var onGenericResult: ((StandardGattSnapshot) -> Unit)? = null

    init {
        transport.onDiscoveredDevice = { dev ->
            val match = BrandMatcher.match(
                name = dev.name,
                serviceUuids = dev.advertisedServiceUUIDs,
                manufacturerIds = dev.manufacturerIds,
                ninebotEvidence = dev.isNinebotCandidate,
            )
            // 扫描会带回耳机、手环、邻居的电视。只有认出品牌、或暴露了标准车辆服务的才收。
            if (BrandMatcher.isWorthShowing(match)) {
                found[dev.id] = dev
                matches[dev.id] = match
                onDevicesChanged?.invoke(
                    found.values.map { it.toUiDevice(matches[it.id] ?: BrandMatcher.match(it.name)) }
                )
            }
        }
        // 注意：transport 的三个核心回调由 transportSwitch 接管并分发到对应端口，
        // 这里不覆盖 transport.onLog，以免破坏 switch 的日志转发链。

        pairingClient.connectedDeviceIDProvider = { transport.connectedDeviceAddress }
        pairingClient.onStateChanged = { st ->
            onPairingChanged?.invoke(st)
            onMessage?.invoke(st.statusText)
        }
        pairingClient.onPairingSucceeded = { creds ->
            // 上游配对成功后凭证由 ViewModel 落库；这里仅转发
            onPairingSucceeded?.invoke(creds)
        }
        pairingClient.onLog = { msg -> onMessage?.invoke(msg) }

        telemetryClient.onStateChanged = { st ->
            onConnectionChanged?.invoke(st)
            onMessage?.invoke(st.statusText)
        }
        telemetryClient.onTelemetryUpdated = { tel ->
            onTelemetry?.invoke(tel.toUiTelemetry())
        }
        telemetryClient.onLog = { msg -> onMessage?.invoke(msg) }
        telemetryClient.onTFTProjectionStateChanged = { st ->
            tftProjectionState = st
            onTftProjectionChanged?.invoke(st)
        }
    }

    var onPairingSucceeded: ((NinebotBLECredentials) -> Unit)? = null

    fun hasPermissions(): Boolean = AndroidBleTransport.hasPermissions(ctx)

    fun startScan() {
        found.clear()
        matches.clear()
        onDevicesChanged?.invoke(emptyList())
        transport.startScan()
    }

    /**
     * 对非九号品牌做一次标准 GATT 探测。
     *
     * 只读 0x180F / 0x180A / 0x1816，不碰任何私有特征。读不到就说读不到，
     * 不拿 0 冒充电量——这条底线见 [StandardGattSnapshot.hasAnyReading]。
     */
    fun readGeneric(device: BleDevice) {
        val brand = VehicleBrandCatalog.byId(device.brandId)
        genericReader.read(device.address, brand) { snap ->
            onGenericResult?.invoke(snap)
        }
    }

    fun stopScan() = transport.stopScan()

    /** 扫描指定毫秒后自动停止并回调（主线程）。 */
    fun stopScanAfter(delayMs: Long, onStopped: () -> Unit) {
        Handler(Looper.getMainLooper()).postDelayed({
            transport.stopScan()
            onStopped()
        }, delayMs)
    }

    /** 一键配对：切到配对端口，用扫描到的设备名/SN 发起 P 键配对流程。 */
    fun startPairing(device: BleDevice) {
        val raw = device.name.trim()
        val src = found[device.address]
        transportSwitch.setActiveMode(NinebotBLETransportSwitch.Mode.PAIRING)
        val target = NinebotBLEPairingTarget(
            deviceID = device.address.ifBlank { null },
            bleName = raw,
            fallbackSN = if (src?.looksLikeNinebotSN == true) raw.uppercase() else null,
            bleBoard = profile.bleBoard,
            advertisedSNLength = src?.ninebotAdvertisement?.advertisedSNLength
        )
        pairingClient.startPairing(target)
    }

    fun cancelPairing() {
        pairingClient.cancelPairing()
        transportSwitch.setActiveMode(NinebotBLETransportSwitch.Mode.TELEMETRY)
    }

    /** 用本机 Keystore 中保存的凭证（配对密钥 / 手动离线凭证）连接车辆。 */
    fun connectSaved(): Boolean {
        val candidates = NinebotBLECredentialPriorityResolver.orderedCandidates(
            credentialStore.loadCredentials(),
            credentialStore.loadPairedCredentials()
        )
        if (candidates.isEmpty()) {
            onMessage?.invoke("尚未保存车辆凭证，请先一键配对或导入离线凭证")
            return false
        }
        transportSwitch.setActiveMode(NinebotBLETransportSwitch.Mode.TELEMETRY)
        telemetryClient.connect(candidates, profile)
        return true
    }

    fun disconnect() {
        stopDashProjection()
        telemetryClient.disconnect()
        transport.disconnect()
    }

    /**
     * 让仪表切进投屏接收态（`0x23:0x71 Start`）。
     *
     * 这一步是投屏的前提：仪表不会自己进接收态，只有收到这条指令才会把显示通道切给外部画面。
     * 必须在 BLE 已连接且 V2 认证通过时发，否则指令会被协议栈拦下（状态停在 Idle，日志里会写明原因）。
     */
    fun startDashProjection(mode: NinebotTFTProjectionMode = NinebotTFTProjectionMode.SIMPLE_NAVI) {
        telemetryClient.configureTFTProjection(enabled = true, mode = mode)
        telemetryClient.requestTFTProjectionStart(mode = mode, resetDashboardExit = true)
    }

    /** 退屏：仪表回到自己的界面。没开过屏的话不会发任何字节。 */
    fun stopDashProjection() {
        telemetryClient.cancelPendingOrStopTFTProjection()
        telemetryClient.configureTFTProjection(enabled = false, mode = NinebotTFTProjectionMode.SIMPLE_NAVI)
    }

    fun release() {
        runCatching { genericReader.cancel() }
        runCatching { bms.shutdown() }
        runCatching { telemetryClient.shutdown() }
        runCatching { pairingClient.shutdown() }
        runCatching { transport.release() }
    }

    companion object {
        fun savePairedCredentials(app: Application, creds: NinebotBLECredentials) {
            AndroidKeystoreCredentialStore(app.applicationContext).savePairedCredentials(creds)
        }
    }
}

private fun BLEDiscoveredDevice.toUiDevice(match: BrandMatch): BleDevice {
    val advertisedSN = ninebotAdvertisement?.advertisedSNBytes
        ?.let { bytes -> bytes.joinToString("") { "%02X".format(it) } }
        ?.takeIf { looksLikeNinebotSN }
    val brand = match.brand
    return BleDevice(
        address = id,
        name = name,
        rssi = rssi,
        sn = advertisedSN,
        profile = if (advertisesNUS) "NUS" else null,
        brandId = brand.id,
        brandName = brand.displayName,
        brandShort = brand.shortName,
        brandColor = brand.colorHex,
        support = brand.support.rawValue,
        supportsPairing = brand.support == BrandSupport.FULL,
        matchReason = match.reason,
        controllerId = if (VehicleBrandCatalog.isController(brand.id)) brand.id else null,
    )
}

/** 把上游真实遥测快照映射成车机 UI 模型；空值用 0 / 默认值呈现，UI 侧按连接态区分。 */
private fun com.zyfzsi.ninebotdash.core.ble.VehicleBLETelemetry.toUiTelemetry(): VehicleTelemetry {
    val tire: TirePressureReading = tirePressure
    return VehicleTelemetry(
        speedKmh = speedKmh ?: 0.0,
        powerWatts = (powerWatts ?: 0.0).toInt(),
        batteryPercent = batteryPercent ?: 0,
        batteryVoltage = packVoltageVolts ?: 0.0,
        rangeKm = preferredRangeKm ?: 0.0,
        tripDistanceKm = tripDistanceKm ?: 0.0,
        odometerKm = 0.0,
        motorRpm = 0,
        motorTempC = 0,
        frontTireBar = tire.frontPressureBar ?: 0.0,
        frontTireTempC = (tire.frontTemperatureC ?: 0.0).toInt(),
        rearTireBar = tire.rearPressureBar ?: 0.0,
        rearTireTempC = (tire.rearTemperatureC ?: 0.0).toInt(),
        runningTimeSec = (tripDurationSec ?: 0.0).toInt(),
        mainPowerOn = mainPowerRaw?.let { (it and 0x0002) == 0 } ?: (mainPowerRaw != 0),
        profile = "九号车辆",
        locked = disStatusRaw?.let { (it and 0x0002) != 0 } ?: false
    )
}
