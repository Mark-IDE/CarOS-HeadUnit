package com.caros.headunit.data

/** 车机车辆遥测 UI 模型；由 CarNinebotBridge 从上游 VehicleBLETelemetry 映射而来。 */
data class VehicleTelemetry(
    val speedKmh: Double = 0.0,
    val powerWatts: Int = 0,
    val batteryPercent: Int = 0,
    val batteryVoltage: Double = 0.0,
    val rangeKm: Double = 0.0,
    val tripDistanceKm: Double = 0.0,
    val odometerKm: Double = 0.0,
    val motorRpm: Int = 0,
    val motorTempC: Int = 0,
    val frontTireBar: Double = 0.0,
    val frontTireTempC: Int = 0,
    val rearTireBar: Double = 0.0,
    val rearTireTempC: Int = 0,
    val runningTimeSec: Int = 0,
    val mainPowerOn: Boolean = false,
    val profile: String = "九号车辆",
    val locked: Boolean = false
)
