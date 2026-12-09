package com.caros.headunit.data

/** 车机 BLE 扫描结果的 UI 模型。 */
data class BleDevice(
    val address: String,
    val name: String,
    val rssi: Int = 0,
    val sn: String? = null,
    val profile: String? = null
)
