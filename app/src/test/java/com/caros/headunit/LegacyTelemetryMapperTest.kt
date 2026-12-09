package com.caros.headunit

import com.caros.headunit.data.VehicleTelemetry
import com.caros.headunit.data.toTelemetrySnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 峰值功率的语义。
 *
 * 曾经这里直接用瞬时功率当峰值（`max(0, powerWatts)`），后果是功率主题的
 * 满量程跟着当前功率一起漂：顶部 76 格永远满格，刻度永远等于当前值，
 * 「离自己的上限还有多远」这个设计意图彻底失效。现在由页面按会话保持峰值。
 */
class LegacyTelemetryMapperTest {

    private fun telemetry(power: Int) = VehicleTelemetry(
        speedKmh = 36.0,
        powerWatts = power,
        batteryPercent = 76,
        batteryVoltage = 51.2,
        rangeKm = 41.5,
        tripDistanceKm = 8.42,
        runningTimeSec = 1_830,
    )

    @Test
    fun `会话峰值优先于瞬时功率`() {
        val snap = telemetry(2_840).toTelemetrySnapshot(
            connected = true,
            peakSpeedKmh = 47.0,
            sessionPeakWatts = 4_200.0,
        )
        assertEquals(4_200.0, snap.peakPowerWatts, 0.01)
        assertEquals(2_840.0, snap.vehiclePowerWatts!!, 0.01)
    }

    @Test
    fun `没给峰值时退回瞬时值 而不是 0`() {
        // 投屏预览这类调用点拿不到会话峰值，退回瞬时值至少能画出量程
        val snap = telemetry(1_200).toTelemetrySnapshot(connected = true)
        assertEquals(1_200.0, snap.peakPowerWatts, 0.01)
    }

    @Test
    fun `回充时峰值不被负数拉低`() {
        val snap = telemetry(-450).toTelemetrySnapshot(connected = true)
        assertEquals(0.0, snap.peakPowerWatts, 0.01)
        assertEquals(-450.0, snap.vehiclePowerWatts!!, 0.01)
    }

    @Test
    fun `未连接时瞬时功率为 null 但显式峰值仍生效`() {
        val snap = telemetry(0).toTelemetrySnapshot(connected = false, sessionPeakWatts = 4_200.0)
        assertEquals(4_200.0, snap.peakPowerWatts, 0.01) // 显式传入的峰值仍生效
        assertEquals(null, snap.vehiclePowerWatts)
    }
}
