package com.caros.headunit.data

import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import kotlin.math.max

/**
 * 把 CarOS 的 [VehicleTelemetry] 适配成 NinebotDash 主题渲染器要的 [TelemetrySnapshot]。
 *
 * 主题是一批纯绘制代码（renderer/generated 下的渲染器），只认 [TelemetrySnapshot]，
 * 并不知道数据从哪来。这层适配器的作用就是：**让 27 套上游主题与 3 套自研主题直接吃到本车的 BLE 遥测**。
 *
 * 未连接时相关字段一律传 null 而不是 0——主题遇到 null 会显示 `--`，
 * 传 0 会显示成"电量 0%、功率 0W"这种假数据。
 */
fun VehicleTelemetry.toTelemetrySnapshot(
    connected: Boolean,
    peakSpeedKmh: Double = 0.0,
    /**
     * 本次会话的峰值功率（W），由调用方按会话保持后传进来。
     *
     * 不传就退回瞬时值兜底——但那样满量程会跟着当前功率一起漂，
     * 「功率矩阵」顶部的 76 格永远显示满格，读不出「离上限还有多远」。
     */
    sessionPeakWatts: Double = 0.0,
): TelemetrySnapshot {
    val hasBattery = connected && batteryPercent in 0..100
    val hasVoltage = connected && batteryVoltage > 1.0
    val hasRange = connected && rangeKm > 0.0
    val hasPower = connected && powerWatts != 0
    val tireKnown = connected && (frontTireBar > 0.0 || rearTireBar > 0.0)

    return TelemetrySnapshot(
        speedKmh = if (connected) speedKmh else 0.0,
        maxSpeedKmh = max(peakSpeedKmh, if (connected) speedKmh else 0.0),
        tripDistanceKm = tripDistanceKm,
        tripDurationSec = runningTimeSec.toDouble(),
        telemetrySource = if (connected) TelemetrySource.VEHICLE_BLE else TelemetrySource.GPS_IMU,
        vehiclePowerWatts = if (hasPower) powerWatts.toDouble() else null,
        peakPowerWatts = when {
            sessionPeakWatts > 0.0 -> sessionPeakWatts
            hasPower -> max(0, powerWatts).toDouble()
            else -> 0.0
        },
        vehicleBatteryPercent = if (hasBattery) batteryPercent else null,
        vehicleBatteryVoltage = if (hasVoltage) batteryVoltage else null,
        batterySourceKind = if (hasBattery) BatterySourceKind.VEHICLE_BLE else BatterySourceKind.NONE,
        vehicleRangeKm = if (hasRange) rangeKm else null,
        vehicleMainPowerOn = if (connected) mainPowerOn else null,
        bleConnected = connected,
        batteryLevel = if (hasBattery) batteryPercent / 100.0 else -1.0,
        isCharging = false,
        isSimulated = false,
        dashboardConnected = connected,
        // 九号国标车 25km/h 封顶，但改装车能到 60+，量程留到 80 才不会顶表。
        maxScaleKmh = 80.0,
        tirePressure = if (tireKnown) {
            TirePressureReading(
                frontPressureBar = frontTireBar.takeIf { it > 0.0 },
                frontTemperatureC = frontTireTempC.takeIf { it != 0 }?.toDouble(),
                rearPressureBar = rearTireBar.takeIf { it > 0.0 },
                rearTemperatureC = rearTireTempC.takeIf { it != 0 }?.toDouble(),
            )
        } else {
            TirePressureReading()
        },
        vehicleTripDistanceKm = if (connected) tripDistanceKm else null,
        vehicleRunningTimeSec = if (connected) runningTimeSec.toDouble() else null,
    )
}
