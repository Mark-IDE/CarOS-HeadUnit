package com.caros.headunit.data

/**
 * 车机 BLE 扫描结果的 UI 模型。
 *
 * [brandId] / [support] 由 core 的 `BrandMatcher` 算出，不是界面自己猜的。
 * [supportsPairing] 只有九号（或将来实现了配对握手的品牌）才为 true；
 * 其余品牌点进去只能做标准 GATT 探测，按钮文案也必须跟着变。
 */
data class BleDevice(
    val address: String,
    val name: String,
    val rssi: Int = 0,
    val sn: String? = null,
    val profile: String? = null,
    val brandId: String = "unknown",
    val brandName: String = "未识别设备",
    val brandShort: String = "未知",
    val brandColor: Long = 0xFF6B7684,
    val support: String = "identify",
    val supportsPairing: Boolean = false,
    /** 匹配依据，展开行时给用户看「凭什么认成这个牌子」。 */
    val matchReason: String = "",
    /**
     * 非空表示这是一台**外接电机控制器**（凌博 / 甲胄），点它走只读读数页。
     * 控制器不是整车，没有配对、没有投屏，只有一组实时参数。
     */
    val controllerId: String? = null,
)
