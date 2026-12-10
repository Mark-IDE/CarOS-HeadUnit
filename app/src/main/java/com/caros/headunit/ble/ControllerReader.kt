package com.caros.headunit.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.caros.headunit.log.RunLog
import com.zyfzsi.ninebotdash.core.controller.ControllerCatalog
import com.zyfzsi.ninebotdash.core.controller.ControllerProfile
import com.zyfzsi.ninebotdash.core.controller.ControllerProtocol
import com.zyfzsi.ninebotdash.core.controller.ControllerTelemetry
import com.zyfzsi.ninebotdash.core.controller.JiazhouCodec
import com.zyfzsi.ninebotdash.core.controller.LingboCodec

/**
 * 外接控制器的只读长连接。
 *
 * 和 [GenericGattReader] 的区别是「一次读完就断」变成「连上一直问」：
 * 控制器的实时电流不会主动推给你，必须按协议周期发读请求。
 *
 * 三条设计约束：
 *
 * 1. **只写读请求**。所有下行帧都是「读某个参数」，没有一条是写配置的。
 *    改母线电流、改弱磁是能让人摔出去的事，不该出现在仪表盘上。
 * 2. **读不到就说读不到**。3 秒没收到任何通知就报 [ControllerLinkState.NO_DATA]，
 *    而不是继续显示上一次的电流——那条数字在几秒后就是假的。
 * 3. **原始帧留证**。最近若干帧的十六进制留在 [recentFrames] 里，可以整套复制出去，
 *    协议对不上时这是唯一能拿来说话的东西。
 */
@SuppressLint("MissingPermission")
class ControllerReader(private val ctx: Context) {

    enum class State { IDLE, CONNECTING, DISCOVERING, SUBSCRIBING, READING, NO_DATA, FAILED }

    private val main = Handler(Looper.getMainLooper())

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var profile: ControllerProfile = ControllerCatalog.LINGBO

    private val lingbo = LingboCodec()
    private val jiazhou = JiazhouCodec()

    private var pollRunnable: Runnable? = null
    private var watchdog: Runnable? = null
    private var lastFrameAt = 0L
    private var frameCount = 0
    private var connectedOnce = false

    /** 最近若干帧的十六进制，供界面复制。 */
    val recentFrames = ArrayDeque<String>()

    var onState: ((State, String?) -> Unit)? = null
    var onTelemetry: ((ControllerTelemetry) -> Unit)? = null
    var onFrame: ((String) -> Unit)? = null

    val currentProfile: ControllerProfile get() = profile
    val framesReceived: Int get() = frameCount

    fun connect(address: String, controllerProfile: ControllerProfile) {
        close()
        profile = controllerProfile
        lingbo.reset()
        jiazhou.reset()
        recentFrames.clear()
        frameCount = 0
        lastFrameAt = 0L
        connectedOnce = false

        val adapter = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            emit(State.FAILED, "蓝牙未开启")
            return
        }
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            emit(State.FAILED, "地址无效")
            return
        }

        emit(State.CONNECTING, null)
        RunLog.i("控制器", "连接 ${profile.displayName} · $address")
        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(ctx, false, callback, android.bluetooth.BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(ctx, false, callback)
        }
        main.postDelayed({ if (gatt != null && !connectedOnce) fail("连接超时") }, CONNECT_TIMEOUT_MS)
    }

    fun close() {
        stopPolling()
        val g = gatt
        gatt = null
        writeChar = null
        notifyChar = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
        emit(State.IDLE, null)
    }

    // ---------------- GATT ----------------

    private val callback = object : BluetoothGattCallback() {

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedOnce = true
                emit(State.DISCOVERING, null)
                main.postDelayed({ g.discoverServices() }, 250L)
            } else {
                // gatt 已被置空说明是我们自己 close 的，不该再报一次失败
                if (gatt == null) return
                if (connectedOnce) fail("连接断开（status=$status）") else fail("连不上（status=$status）")
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail("服务发现失败（status=$status）")
                return
            }
            val pair = pickCharacteristics(g, profile)
            if (pair == null) {
                val seen = g.services.joinToString { it.uuid.toString().take(8) }
                fail("没找到可写的特征（服务：$seen）")
                return
            }
            writeChar = pair.first
            notifyChar = pair.second
            RunLog.i("控制器", "特征 ${pair.first.uuid} / 通知 ${pair.second.uuid}")

            // MTU 越大越好，但控制器不一定接受；失败也继续，只是每帧更碎
            val requested = if (profile.protocol == ControllerProtocol.JIAZHOU) 500 else 247
            if (!g.requestMtu(requested)) subscribe(g)
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            // 控制器不接受大 MTU 也无所谓，只是每帧被拆得更碎，解析侧本来就支持分片
            subscribe(g)
        }

        override fun onDescriptorWrite(
            g: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int,
        ) {
            val cb = pendingDescriptorCallback
            pendingDescriptorCallback = null
            if (status == BluetoothGatt.GATT_SUCCESS) startPolling() else fail("写通知开关失败（status=$status）")
            cb?.invoke(status == BluetoothGatt.GATT_SUCCESS)
        }

        @Deprecated("旧回调")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            consume(ch.value ?: return)
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            ch: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            consume(value)
        }
    }

    private fun subscribe(g: BluetoothGatt) {
        val ch = notifyChar ?: return
        emit(State.SUBSCRIBING, null)
        if (!g.setCharacteristicNotification(ch, true)) {
            fail("订阅通知失败")
            return
        }
        val descriptor = ch.getDescriptor(CCCD_UUID)
        if (descriptor == null) {
            // 有些固件不需要写 CCCD 就能推数据，直接开始问
            startPolling()
            return
        }
        val value = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        writeDescriptor(g, descriptor, value) { ok ->
            if (ok) startPolling() else fail("写入通知开关失败")
        }
    }

    /**
     * 挑数据特征。
     *
     * 凌博是固定的 `FFF1` 通知 / `FFF2` 写入；甲胄的桥接芯片不固定，
     * 得遍历所有服务，找第一个能 notify 的和第一个能 write 的。
     * 找不到指定服务时**回退到全服务探测**——用户手动选了型号但选错，
     * 至少让协议自己撞一次，比直接报错有用。
     */
    private fun pickCharacteristics(
        g: BluetoothGatt,
        wanted: ControllerProfile,
    ): Pair<BluetoothGattCharacteristic, BluetoothGattCharacteristic>? {
        val target = wanted.serviceUuid()
        val services: List<BluetoothGattService> = if (target != null) {
            g.services.filter { it.uuid.toString().equals(target, ignoreCase = true) }
                .ifEmpty { g.services }
        } else {
            g.services
        }
        var writable: BluetoothGattCharacteristic? = null
        var notifiable: BluetoothGattCharacteristic? = null
        for (service in services) {
            for (ch in service.characteristics) {
                val props = ch.properties
                if (writable == null && (props and BluetoothGattCharacteristic.PROPERTY_WRITE != 0 ||
                        props and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
                ) {
                    writable = ch
                }
                if (notifiable == null && (props and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 ||
                        props and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0)
                ) {
                    notifiable = ch
                }
            }
        }
        val w = writable ?: return null
        // 有些控制器写在同一个特征上，通知也是它
        val n = notifiable ?: w
        return w to n
    }

    // ---------------- 轮询 ----------------

    private fun startPolling() {
        stopPolling()
        emit(State.READING, null)
        pollRunnable = object : Runnable {
            override fun run() {
                pollOnce()
                main.postDelayed(this, profile.pollIntervalMs)
            }
        }.also { main.post(it) }

        // 看门狗：连上了但一直没帧，说明协议对不上，不能装作在跑
        watchdog = object : Runnable {
            override fun run() {
                if (gatt == null) return
                val idle = System.currentTimeMillis() - (lastFrameAt.takeIf { it > 0 } ?: startAt)
                if (idle > NO_DATA_MS) {
                    emit(State.NO_DATA, "已连接但收不到数据帧，可能协议不匹配")
                }
                main.postDelayed(this, 1_000L)
            }
        }.also { main.postDelayed(it, NO_DATA_MS) }
        startAt = System.currentTimeMillis()
    }

    private var startAt = 0L

    private fun pollOnce() {
        val g = gatt ?: return
        val ch = writeChar ?: return
        val payload = when (profile.protocol) {
            ControllerProtocol.LINGBO -> {
                // 分母没拿到就先要标定；同时每拍补一帧实时请求，
                // 这样「有帧回来但缺标定」也能在原始帧区看出来
                if (lingbo.isCalibrated) lingbo.requestRealtime() else lingbo.requestCalibration()
            }
            ControllerProtocol.JIAZHOU -> jiazhou.nextRequest()
        }
        write(g, ch, payload)
        if (profile.protocol == ControllerProtocol.LINGBO && !lingbo.isCalibrated) {
            write(g, ch, lingbo.requestRealtime())
        }
    }

    private fun stopPolling() {
        pollRunnable?.let { main.removeCallbacks(it) }
        pollRunnable = null
        watchdog?.let { main.removeCallbacks(it) }
        watchdog = null
    }

    private fun consume(value: ByteArray) {
        if (value.isEmpty()) return
        lastFrameAt = System.currentTimeMillis()
        frameCount++
        val hex = value.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
        recentFrames.addLast(hex)
        while (recentFrames.size > MAX_KEPT_FRAMES) recentFrames.removeFirst()
        main.post { onFrame?.invoke(hex) }

        val updated = when (profile.protocol) {
            ControllerProtocol.LINGBO -> lingbo.feed(value)
            ControllerProtocol.JIAZHOU -> jiazhou.feed(value)
        }
        if (updated) {
            val telemetry = when (profile.protocol) {
                ControllerProtocol.LINGBO -> lingbo.telemetry()
                ControllerProtocol.JIAZHOU -> jiazhou.telemetry()
            }
            if (telemetry != null) {
                emit(State.READING, null)
                main.post { onTelemetry?.invoke(telemetry) }
            }
        }
        if (profile.protocol == ControllerProtocol.JIAZHOU) {
            val model = jiazhou.deviceModel
            if (model != null && model != lastModel) {
                lastModel = model
                RunLog.i("控制器", "甲胄型号 $model")
            }
        }
    }

    private var lastModel: String? = null

    // ---------------- 写入 ----------------

    private fun write(g: BluetoothGatt, ch: BluetoothGattCharacteristic, payload: ByteArray) {
        val type = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val ok = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(ch, payload, type) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = type
            @Suppress("DEPRECATION")
            ch.value = payload
            @Suppress("DEPRECATION")
            g.writeCharacteristic(ch)
        }
        if (!ok) RunLog.w("控制器", "写请求失败 ${payload.size}B")
    }

    private fun writeDescriptor(
        g: BluetoothGatt,
        descriptor: BluetoothGattDescriptor,
        value: ByteArray,
        done: (Boolean) -> Unit,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pendingDescriptorCallback = done
            val ok = g.writeDescriptor(descriptor, value) == BluetoothGatt.GATT_SUCCESS
            if (!ok) {
                pendingDescriptorCallback = null
                done(false)
            }
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            val ok = g.writeDescriptor(descriptor)
            pendingDescriptorCallback = done
            if (!ok) {
                pendingDescriptorCallback = null
                done(false)
            }
        }
    }

    private var pendingDescriptorCallback: ((Boolean) -> Unit)? = null

    override fun toString(): String = "ControllerReader(${profile.displayName})"

    private fun fail(reason: String) {
        RunLog.e("控制器", reason)
        stopPolling()
        emit(State.FAILED, reason)
        val g = gatt
        gatt = null
        if (g != null) {
            runCatching { g.disconnect() }
            runCatching { g.close() }
        }
    }

    private fun emit(state: State, detail: String?) {
        main.post { onState?.invoke(state, detail) }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 12_000L
        private const val NO_DATA_MS = 4_000L
        private const val MAX_KEPT_FRAMES = 40

        /** 标准 CCCD。 */
        private val CCCD_UUID =
            java.util.UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}
