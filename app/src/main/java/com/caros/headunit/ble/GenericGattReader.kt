package com.caros.headunit.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattCodec
import com.zyfzsi.ninebotdash.core.vehicle.StandardGattSnapshot
import com.zyfzsi.ninebotdash.core.vehicle.VehicleBrand

/**
 * 标准 GATT 探测：连上去、把能读的标准特征读一遍、断开。
 *
 * 这是给九号以外的品牌准备的**唯一**通用通道。它不猜任何私有协议，
 * 只读 Bluetooth SIG 定义的四个服务：
 *
 * ```
 * 0x180F  Battery Service        → 0x2A19 电量 %
 * 0x180A  Device Information     → 型号 / SN / 固件 / 厂商
 * 0x1816  Cycling Speed & Cadence→ 0x2A5B 车轮累计转数
 * ```
 *
 * 大多数整车厂根本不暴露这些服务，接上会读到空。这不是 bug，
 * 是「厂商私有协议未公开」的必然结果——[StandardGattSnapshot.hasAnyReading]
 * 为 false 时界面会直说，不会拿 0 冒充读数。
 *
 * 一次探测最多 8 秒：车机的 GATT 栈在服务发现阶段容易拖，必须有硬超时。
 */
class GenericGattReader(private val ctx: Context) {

    private val main = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null
    private val queue = ArrayDeque<BluetoothGattCharacteristic>()
    private var snapshot = StandardGattSnapshot()
    private var finished = false
    private var onDone: ((StandardGattSnapshot) -> Unit)? = null
    private var cscFirst: StandardGattCodec.CscSample? = null

    private val timeoutTask = Runnable { finish("探测超时") }

    fun read(address: String, brand: VehicleBrand, done: (StandardGattSnapshot) -> Unit) {
        finishInternal()
        snapshot = StandardGattSnapshot(brand = brand)
        finished = false
        onDone = done
        cscFirst = null
        queue.clear()

        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            finished = true
            done(snapshot)
            return
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            finished = true
            done(snapshot)
            return
        }

        main.postDelayed(timeoutTask, TIMEOUT_MS)
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(ctx, false, callback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(ctx, false, callback)
        }
    }

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices()
            } else {
                finish("连接断开（status=$status）")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                finish("服务发现失败（status=$status）")
                return
            }
            val seen = mutableListOf<String>()
            val targets = mutableListOf<BluetoothGattCharacteristic>()
            for (service in g.services) {
                val svc = service.uuid.toString().uppercase()
                if (svc in INTERESTING_SERVICES) seen.add(shortLabel(svc))
                collect(service, targets)
            }
            snapshot = snapshot.copy(servicesSeen = seen)

            queue.clear()
            queue.addAll(targets)
            if (queue.isEmpty()) {
                // 连上了但一个能读的标准特征都没有——立刻交结果，别让用户等超时
                finish("未暴露标准服务")
            } else {
                readNext(g)
            }
        }

        @Deprecated("旧回调，Android 13 以下走这里")
        override fun onCharacteristicRead(
            g: BluetoothGatt,
            ch: BluetoothGattCharacteristic,
            status: Int,
        ) {
            handleRead(g, ch, if (status == BluetoothGatt.GATT_SUCCESS) ch.value else null)
        }

        override fun onCharacteristicRead(
            g: BluetoothGatt,
            ch: BluetoothGattCharacteristic,
            value: ByteArray,
            status: Int,
        ) {
            handleRead(g, ch, if (status == BluetoothGatt.GATT_SUCCESS) value else null)
        }
    }

    private fun collect(service: BluetoothGattService, out: MutableList<BluetoothGattCharacteristic>) {
        for (ch in service.characteristics) {
            val uuid = ch.uuid.toString().uppercase()
            if (uuid in READABLE_CHARS && ch.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) {
                out.add(ch)
            }
        }
        // 电量有时挂在厂商自定义服务下，但 UUID 仍是标准 0x2A19；上面按 UUID 收，不会漏。
    }

    @SuppressLint("MissingPermission")
    private fun readNext(g: BluetoothGatt) {
        val next = queue.removeFirstOrNull()
        if (next == null) {
            finish(null)
            return
        }
        if (!g.readCharacteristic(next)) {
            readNext(g)
        }
    }

    private fun handleRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray?) {
        val uuid = ch.uuid.toString().uppercase()
        when (uuid) {
            StandardGattCodec.CHAR_BATTERY_LEVEL -> {
                StandardGattCodec.decodeBatteryPercent(value)?.let {
                    snapshot = snapshot.copy(batteryPercent = it)
                }
            }
            StandardGattCodec.CHAR_MODEL_NUMBER -> {
                StandardGattCodec.decodeUtf8(value)?.let { snapshot = snapshot.copy(model = it) }
            }
            StandardGattCodec.CHAR_SERIAL_NUMBER -> {
                StandardGattCodec.decodeUtf8(value)?.let { snapshot = snapshot.copy(serial = it) }
            }
            StandardGattCodec.CHAR_FIRMWARE_REVISION -> {
                StandardGattCodec.decodeUtf8(value)?.let { snapshot = snapshot.copy(firmware = it) }
            }
            StandardGattCodec.CHAR_MANUFACTURER_NAME -> {
                StandardGattCodec.decodeUtf8(value)?.let { snapshot = snapshot.copy(manufacturer = it) }
            }
            StandardGattCodec.CHAR_CSC_MEASUREMENT -> {
                val sample = StandardGattCodec.decodeCsc(value)
                if (sample != null) {
                    val first = cscFirst
                    if (first == null) {
                        cscFirst = sample
                    } else {
                        StandardGattCodec.speedKmh(first, sample, DEFAULT_WHEEL_M)?.let {
                            snapshot = snapshot.copy(advertisedSpeedKmh = it)
                        }
                    }
                }
            }
        }
        readNext(g)
    }

    private fun finish(reason: String?) {
        if (finished) return
        finished = true
        main.removeCallbacks(timeoutTask)
        val g = gatt
        gatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
        val cb = onDone
        onDone = null
        cb?.invoke(snapshot)
    }

    private fun finishInternal() {
        main.removeCallbacks(timeoutTask)
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        onDone = null
        finished = true
        queue.clear()
    }

    fun cancel() = finishInternal()

    private fun shortLabel(uuid: String): String = when (uuid) {
        StandardGattCodec.SERVICE_BATTERY -> "电量"
        StandardGattCodec.SERVICE_DEVICE_INFO -> "设备信息"
        StandardGattCodec.SERVICE_CSC -> "轮速"
        else -> uuid.substring(4, 8)
    }

    companion object {
        private const val TIMEOUT_MS = 8_000L

        /** 默认 10 寸轮，周长约 1.26 m；只用于把轮转数换成速度的粗估。 */
        private const val DEFAULT_WHEEL_M = 1.26

        private val INTERESTING_SERVICES = setOf(
            StandardGattCodec.SERVICE_BATTERY,
            StandardGattCodec.SERVICE_DEVICE_INFO,
            StandardGattCodec.SERVICE_CSC,
        )

        private val READABLE_CHARS = setOf(
            StandardGattCodec.CHAR_BATTERY_LEVEL,
            StandardGattCodec.CHAR_MODEL_NUMBER,
            StandardGattCodec.CHAR_SERIAL_NUMBER,
            StandardGattCodec.CHAR_FIRMWARE_REVISION,
            StandardGattCodec.CHAR_MANUFACTURER_NAME,
            StandardGattCodec.CHAR_CSC_MEASUREMENT,
        ).map { it.uppercase() }.toSet()

    }
}
