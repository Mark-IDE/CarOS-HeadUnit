package com.caros.headunit.ble

import android.os.Handler
import android.os.Looper
import com.zyfzsi.ninebotdash.core.ble.BLEDiscoveredDevice
import com.zyfzsi.ninebotdash.core.ble.BLEAdapterState
import com.zyfzsi.ninebotdash.core.bms.BMSBLEProfile
import com.zyfzsi.ninebotdash.core.bms.BMSBLETransport
import com.zyfzsi.ninebotdash.core.bms.BMSConfig
import com.zyfzsi.ninebotdash.core.bms.BMSConnectionState
import com.zyfzsi.ninebotdash.core.bms.BMSDriverRegistry
import com.zyfzsi.ninebotdash.core.bms.BMSKind
import com.zyfzsi.ninebotdash.core.bms.BMSTelemetry
import com.zyfzsi.ninebotdash.core.bms.SmartBMSBLEClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 扫描到的一台候选 BMS / 计量模块。 */
data class BmsDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val services: List<String>,
    /** 按广播 UUID / 名字前缀猜出来的协议，null 表示没把握。 */
    val guessKind: BMSKind?,
    val confidence: Int,
    val connectable: Boolean,
) {
    val displayName: String get() = name.ifBlank { "未命名设备" }
    val looksLikeBms: Boolean get() = guessKind != null || confidence > 0
    val serviceSummary: String
        get() = services
            .map { raw ->
                val u = raw.uppercase()
                // 把 128 位标准短 UUID 收成 4 位，列表里放得下
                if (u.length == 36 && u.startsWith("0000") && u.endsWith("-0000-1000-8000-00805F9B34FB")) {
                    u.substring(4, 8)
                } else {
                    u
                }
            }
            .take(4)
            .joinToString(" ")
}

/**
 * 电池 BMS 侧桥接。
 *
 * 与车辆 BLE 走的是同一条 [com.zyfzsi.ninebotdash.ble.AndroidBleTransport]，
 * 但用的是独立的 BMS 通道（`transport.bmsChannel`），物理上同一次扫描、不同的 GATT 连接槽，
 * 所以可以"车连着、电池也连着"。
 *
 * 全部只读：只发驱动定义的查询帧，不发送任何写参数 / 解锁 / 均衡指令。
 */
class CarBmsBridge(private val channel: BMSBLETransport) {

    private val main = Handler(Looper.getMainLooper())
    private val tap = BmsFrameTap(channel)
    private val client = SmartBMSBLEClient(tap)

    private val found = LinkedHashMap<String, BLEDiscoveredDevice>()
    private val logLines = ArrayDeque<String>()
    private val stamp = SimpleDateFormat("HH:mm:ss", Locale.US)

    private var scanning = false
    private var scanStop: Runnable? = null
    private var activeKind: BMSKind = BMSKind.AUTO

    var onDevices: ((List<BmsDevice>) -> Unit)? = null
    var onScanning: ((Boolean) -> Unit)? = null
    var onState: ((BMSConnectionState) -> Unit)? = null
    var onTelemetry: ((BMSTelemetry) -> Unit)? = null
    var onConnectedDevice: ((name: String, address: String) -> Unit)? = null
    var onLogLines: ((List<String>) -> Unit)? = null

    val currentKind: BMSKind get() = activeKind
    val state: BMSConnectionState get() = client.state
    val telemetry: BMSTelemetry get() = client.telemetry
    val frameStats: Pair<Long, Long> get() = client.frameStats

    init {
        tap.onFrame = { dir, bytes -> appendLog("$dir ${hex(bytes)}") }

        tap.onDiscoveredDevice = found@{ dev ->
            if (dev.isNinebotCandidate) return@found
            val prev = found[dev.id]
            // RSSI 会抖，名字可能后到；合并而不是覆盖
            found[dev.id] = if (prev == null) dev else dev.copy(
                name = dev.name.ifBlank { prev.name },
                advertisedServiceUUIDs = (dev.advertisedServiceUUIDs + prev.advertisedServiceUUIDs).distinct(),
            )
            publishDevices()
        }

        client.onStateChanged = { st ->
            appendLog(st.statusText)
            if (st !is BMSConnectionState.Connected) {
                // 断开时把残留读数清掉会让人以为"掉数据"，这里保留最后值由 UI 标注过期
            }
            main.post { onState?.invoke(st) }
        }
        client.onTelemetryUpdated = { t -> main.post { onTelemetry?.invoke(t) } }
        client.onConnectedDeviceUpdated = { name, addr ->
            main.post { onConnectedDevice?.invoke(name, addr) }
        }
        client.onLog = { msg -> appendLog(msg) }
    }

    // ---------------------------------------------------------------- 扫描

    fun startScan(durationMs: Long = 9_000L) {
        if (scanning) return
        scanning = true
        found.clear()
        publishDevices()
        onScanning?.invoke(true)
        appendLog("开始扫描附近 BLE 设备（含电池保护板 / 计量模块）…")
        tap.startScan()
        scanStop?.let { main.removeCallbacks(it) }
        val stopper = Runnable {
            if (!scanning) return@Runnable
            scanning = false
            tap.stopScan()
            onScanning?.invoke(false)
            val n = found.size
            val bms = found.values.count { BMSDriverRegistry.inferKind(it) != null }
            appendLog("扫描结束：$n 台设备，其中 $bms 台像 BMS")
        }
        scanStop = stopper
        main.postDelayed(stopper, durationMs)
    }

    fun stopScan() {
        if (!scanning) return
        scanning = false
        scanStop?.let { main.removeCallbacks(it) }
        tap.stopScan()
        onScanning?.invoke(false)
    }

    private fun publishDevices() {
        val list = found.values
            .map { dev ->
                val guess = BMSDriverRegistry.inferKind(dev)
                BmsDevice(
                    address = dev.id,
                    name = dev.name,
                    rssi = dev.rssi,
                    services = dev.advertisedServiceUUIDs,
                    guessKind = guess?.first,
                    confidence = guess?.second ?: 0,
                    connectable = dev.isConnectable,
                )
            }
            .sortedWith(compareByDescending<BmsDevice> { it.looksLikeBms }.thenByDescending { it.rssi })
        main.post { onDevices?.invoke(list) }
    }

    // ---------------------------------------------------------------- 连接

    fun connect(address: String, name: String, kind: BMSKind = activeKind) {
        // 扫描和建链同时跑会互相抢 GATT，先收扫描
        stopScan()
        activeKind = kind
        appendLog("连接 ${name.ifBlank { address }}（${kind.displayName}）…")
        client.connect(
            BMSConfig(
                enabled = true,
                kind = kind,
                deviceNameHint = name.trim(),
                preferredDeviceID = address.trim().ifEmpty { null },
                pollIntervalSec = 3.0,
                autoConnectOnStream = false,
            )
        )
    }

    /** 协议猜错时换一种重连，不用重新扫。 */
    fun switchKind(kind: BMSKind) {
        activeKind = kind
        val st = client.state
        val name = if (st is BMSConnectionState.Connected) st.deviceName else ""
        appendLog("切换协议为 ${kind.displayName}，重连中…")
        client.updateConfig(BMSConfig(kind = kind, deviceNameHint = name))
    }

    fun disconnect() {
        client.disconnect()
    }

    fun shutdown() {
        stopScan()
        runCatching { client.shutdown() }
    }

    // ---------------------------------------------------------------- 日志

    fun clearLog() {
        synchronized(logLines) { logLines.clear() }
        onLogLines?.invoke(emptyList())
    }

    private fun appendLog(line: String) {
        val text = line.trim()
        if (text.isEmpty()) return
        val stamped = "[${stamp.format(Date())}] $text"
        val snapshot = synchronized(logLines) {
            logLines.addLast(stamped)
            while (logLines.size > 260) logLines.removeFirst()
            logLines.toList()
        }
        main.post { onLogLines?.invoke(snapshot) }
    }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString(" ") { String.format(Locale.US, "%02X", it) }
}

/**
 * 在真实通道和协议客户端之间插一层，把收发的原始字节抄一份给日志。
 *
 * 换电电池这类非标保护板经常是"连上了但解析不出"，这时候能给用户看到真实报文，
 * 才有可能按厂商协议补一个驱动；否则只能干瞪眼。
 */
private class BmsFrameTap(private val delegate: BMSBLETransport) : BMSBLETransport {

    var onFrame: ((dir: String, bytes: ByteArray) -> Unit)? = null

    override val adapterState: BLEAdapterState get() = delegate.adapterState
    override var onDiscoveredDevice: ((BLEDiscoveredDevice) -> Unit)? = null
    override var onConnected: ((deviceName: String, deviceID: String, activeServiceUUID: String?) -> Unit)? = null
    override var onDisconnected: ((String?) -> Unit)? = null
    override var onNotification: ((ByteArray) -> Unit)? = null
    override var onLog: ((String) -> Unit)? = null

    init {
        delegate.onDiscoveredDevice = { onDiscoveredDevice?.invoke(it) }
        delegate.onConnected = { n, id, s -> onConnected?.invoke(n, id, s) }
        delegate.onDisconnected = { r -> onDisconnected?.invoke(r) }
        delegate.onNotification = { bytes ->
            onFrame?.invoke("RX", bytes)
            onNotification?.invoke(bytes)
        }
        delegate.onLog = { msg -> onLog?.invoke(msg) }
    }

    override fun startScan() = delegate.startScan()
    override fun stopScan() = delegate.stopScan()

    override fun connect(deviceID: String?, nameHint: String, profile: BMSBLEProfile) {
        delegate.connect(deviceID, nameHint, profile)
    }

    override fun disconnect() = delegate.disconnect()

    override fun write(data: ByteArray, preferWithResponse: Boolean) {
        onFrame?.invoke("TX", data)
        delegate.write(data, preferWithResponse)
    }

    override fun tryNextReadChannel(): Boolean = delegate.tryNextReadChannel()
}
