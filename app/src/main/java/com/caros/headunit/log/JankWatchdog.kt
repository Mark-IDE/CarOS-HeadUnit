package com.caros.headunit.log

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.zyfzsi.ninebotdash.core.log.LogFormat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 主线程卡顿看门狗。
 *
 * 车机上「闪退」往往不是抛异常，而是主线程被 BLE 回调或绘制卡住十几秒，
 * 用户以为挂了、车机系统直接把进程杀了——这种情况没有堆栈可留。
 * 这里每 700ms 往主线程丢一个空任务，超时没执行就说明主线程被占着，
 * **从看门狗线程**抓一份主线程栈写进日志，事后能看出卡在哪一行。
 */
object JankWatchdog {

    private const val PROBE_INTERVAL_MS = 700L
    private const val TIMEOUT_MS = 1_500L
    private const val COOLDOWN_MS = 5_000L

    private var started = false
    private var lastReportAt = 0L

    fun start() {
        if (started) return
        started = true
        Thread({ loop() }, "caros-jank").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
            start()
        }
    }

    private fun loop() {
        val main = Looper.getMainLooper()
        val handler = Handler(main)
        while (true) {
            val sentAt = SystemClock.uptimeMillis()
            val latch = CountDownLatch(1)
            if (!handler.post { latch.countDown() }) {
                Thread.sleep(PROBE_INTERVAL_MS)
                continue
            }
            val answered = runCatching { latch.await(TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrDefault(true)
            if (!answered) {
                val now = SystemClock.uptimeMillis()
                if (now - lastReportAt >= COOLDOWN_MS) {
                    lastReportAt = now
                    val stack = runCatching { LogFormat.threadStack(main.thread, 16) }.getOrDefault("")
                    RunLog.w("JANK", "主线程无响应 ≥${TIMEOUT_MS}ms（卡顿 ${now - sentAt}ms）", stack)
                }
                // 等主线程缓过来再继续，否则会连着重报
                runCatching { latch.await(TIMEOUT_MS * 2, TimeUnit.MILLISECONDS) }
            } else {
                runCatching { Thread.sleep(PROBE_INTERVAL_MS) }
            }
        }
    }
}
