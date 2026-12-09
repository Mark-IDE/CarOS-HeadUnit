package com.caros.headunit.data.rides

/**
 * 0–50km/h 加速计时。
 *
 * 自动起表：车停住（<1km/h）算「预位」，一过 1km/h 立刻开始计时，到 50km/h 停表。
 * 中途放弃（30 秒还没到 50，或者速度掉回 0 又重新起步）就作废重来。
 *
 * **精度说明**：计时精度受遥测刷新率限制，车端 BLE 大约 2–5Hz，
 * 所以成绩只能精确到约 ±0.2 秒。这是个玩具，不是测功机。
 */
class LaunchTimer {

    enum class Phase { IDLE, ARMED, RUNNING, DONE }

    data class State(
        val phase: Phase = Phase.IDLE,
        val elapsedSec: Double = 0.0,
        val resultSec: Double = 0.0,
        /** 预位之后的最快一次成绩，用于「再试一次」时对比。 */
        val lastResultSec: Double = 0.0,
        val aborted: Boolean = false,
    )

    private var phase = Phase.IDLE
    private var startMs = 0L
    private var elapsed = 0.0
    private var result = 0.0
    private var last = 0.0
    private var aborted = false

    fun state(): State = State(phase, elapsed, result, last, aborted)

    /**
     * 喂一次采样，返回新状态。到了 50km/h 时 [State.phase] 变成 DONE，
     * 调用方据此把 [State.resultSec] 存进 [RideStore.recordLaunch]。
     */
    fun tick(nowMs: Long, speedKmh: Double): State {
        when (phase) {
            Phase.IDLE -> if (speedKmh < ARM_SPEED_KMH) phase = Phase.ARMED

            Phase.ARMED -> if (speedKmh >= ARM_SPEED_KMH) {
                phase = Phase.RUNNING
                startMs = nowMs
                elapsed = 0.0
                aborted = false
            }

            Phase.RUNNING -> {
                elapsed = (nowMs - startMs) / 1000.0
                if (speedKmh >= TARGET_KMH) {
                    phase = Phase.DONE
                    result = elapsed
                    last = elapsed
                } else if (elapsed > TIMEOUT_SEC) {
                    // 回到 IDLE 而不是 ARMED：车还在 40km/h 跑着，ARMED 会立刻重新起表
                    phase = Phase.IDLE
                    aborted = true
                }
            }

            Phase.DONE -> Unit
        }
        return state()
    }

    /** 收表，回到等待状态（成绩保留在 lastResultSec）。 */
    fun reset() {
        phase = Phase.IDLE
        aborted = false
        elapsed = 0.0
        result = 0.0
    }

    companion object {
        const val ARM_SPEED_KMH = 1.0
        const val TARGET_KMH = 50.0
        const val TIMEOUT_SEC = 30.0
    }
}
