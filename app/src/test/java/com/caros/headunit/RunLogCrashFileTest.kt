package com.caros.headunit

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.caros.headunit.log.RunLog
import com.zyfzsi.ninebotdash.core.log.LogLevel
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 崩溃留证这条链路：写文件 → 标记 → 重启读回。
 *
 * 这是整个日志功能最要紧的一环：闪退时进程马上就没了，
 * 文件必须**在崩溃那一刻**就完整落盘，不能指望「下次启动再整理」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w848dp-h480dp-mdpi")
class RunLogCrashFileTest {

    @Test
    fun crashIsWrittenSynchronouslyAndRestoredOnNextStart() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        RunLog.resetForTest()
        RunLog.init(app)
        RunLog.i("BLE", "崩溃前：正在探测 0x23")

        val t = IllegalStateException("boom", RuntimeException("root-cause"))
        RunLog.debugRecordCrash(Thread.currentThread(), t)

        // 1) 崩溃文件立刻存在，带堆栈链和崩溃前日志
        val crashes = File(app.filesDir, "crashes")
        val crashFile = crashes.listFiles()?.maxByOrNull { it.lastModified() }
        assertNotNull("崩溃文件没写出来", crashFile)
        val body = crashFile!!.readText()
        assertTrue("缺异常信息", body.contains("java.lang.IllegalStateException: boom"))
        assertTrue("缺 Caused by", body.contains("Caused by: java.lang.RuntimeException: root-cause"))
        assertTrue("缺崩溃前日志", body.contains("崩溃前：正在探测 0x23"))
        assertTrue("缺机型信息", body.contains("机型:"))

        // 2) 标记已经同步落盘（commit，而不是 apply）
        val prefs = app.getSharedPreferences("caros_log", Application.MODE_PRIVATE)
        assertTrue("崩溃标记没落盘", prefs.getBoolean("crash_pending", false))
        assertEquals("java.lang.IllegalStateException", prefs.getString("crash_type", null))

        // 3) 模拟重启：清状态再 init，应该把崩溃读回来
        RunLog.resetForTest()
        RunLog.init(app)

        val stamp = RunLog.lastCrash.value
        assertNotNull("重启后没认出上次崩溃", stamp)
        assertEquals("java.lang.IllegalStateException", stamp!!.type)
        assertTrue("异常消息没带回来", stamp.message.contains("boom"))
        assertTrue(
            "崩溃条目没进时间线",
            RunLog.entries.value.any { it.level == LogLevel.CRASH && it.message.contains("boom") },
        )
        assertTrue(
            "崩溃前的日志没回灌",
            RunLog.entries.value.any { it.message.contains("崩溃前：正在探测") },
        )
        // 报告里必须有崩溃一节，且统计正确
        val report = RunLog.report()
        assertTrue(report.contains("统计: 崩溃 1"))
        assertTrue(report.contains("Caused by"))
    }
}
