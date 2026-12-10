package com.zyfzsi.ninebotdash.core.log

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LogFormatTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val base = 1_766_000_000_000L // 2025-12 附近，随便一个固定时刻

    private fun entry(msg: String, level: LogLevel = LogLevel.INFO, tag: String = "BLE") =
        LogEntry(base, level, tag, msg)

    @Test
    fun lineAndParseRoundTrip() {
        listOf(
            "连接超时：0x23 无响应",
            "speed 21.4 km/h · power -320 W",
            "多行\n消息第二行",
        ).forEach { msg ->
            val line = LogFormat.line(entry(msg), zone)
            val back = LogFormat.parse(line)
            assertNotNull(back, "解析失败：$line")
            assertEquals("BLE", back.tag)
            assertEquals(LogLevel.INFO, back.level)
            assertEquals(msg.replace("\n", " ⏎ "), back.message)
            // 落盘只存 MM-dd，年份按当年补回，所以比对的是格式化后的时间而不是毫秒
            assertEquals(LogFormat.timestamp(base, zone), LogFormat.timestamp(back.atMs, zone))
        }
    }

    @Test
    fun parseFiveCharTagKeepsMessage() {
        // 五字符 tag 补位后只剩一个空格，早先按双空格切分会把消息吞进 tag
        val line = LogFormat.line(LogEntry(base, LogLevel.CRASH, "CRASH", "java.lang.IllegalStateException: boom"), zone)
        val back = LogFormat.parse(line)
        assertNotNull(back)
        assertEquals("CRASH", back.tag)
        assertEquals("java.lang.IllegalStateException: boom", back.message)
    }

    @Test
    fun parseRejectsGarbage() {
        assertNull(LogFormat.parse(""))
        assertNull(LogFormat.parse("不是日志"))
        assertNull(LogFormat.parse("12-10 17:41:33.201"))
        assertNull(LogFormat.parse("12-10 17:41:33.201 I BLE 缺斜杠"))
    }

    @Test
    fun filterByLevelTagAndQuery() {
        val list = listOf(
            entry("开始扫描", LogLevel.INFO, "BLE"),
            entry("连接失败", LogLevel.ERROR, "BLE"),
            entry("主线程无响应", LogLevel.WARN, "JANK"),
            entry("缩放 90%", LogLevel.INFO, "界面"),
        )
        assertEquals(4, LogFormat.filter(list).size)
        assertEquals(2, LogFormat.filter(list, minLevel = LogLevel.WARN).size)
        assertEquals(2, LogFormat.filter(list, tags = setOf("BLE")).size)
        assertEquals(1, LogFormat.filter(list, query = "主线程").size)
        assertEquals(1, LogFormat.filter(list, tags = setOf("BLE"), query = "失败").size)
    }

    @Test
    fun reportWithoutCrashSaysSo() {
        val report = LogFormat.report(
            entries = listOf(entry("开始扫描"), entry("扫描结束", tag = "BLE")),
            meta = listOf("应用: CarOS 1.23.0 (34)", "机型: Xiaomi SU7"),
            zone = zone,
            nowMs = base,
        )
        assertTrue(report.startsWith("# CarOS 运行日志"))
        assertTrue(report.contains("- 机型: Xiaomi SU7"))
        assertTrue(report.contains("本次记录中没有崩溃"))
        assertTrue(report.contains("统计: 崩溃 0 · 错误 0 · 警告 0 · 共 2 条"))
        assertTrue(report.contains("开始扫描"))
    }

    @Test
    fun reportPutsCrashAndStackFirst() {
        val crash = LogEntry(
            base, LogLevel.CRASH, "CRASH",
            "java.lang.NullPointerException: lateinit",
            "java.lang.NullPointerException: lateinit\n    at com.caros.Foo.bar(Foo.kt:12)",
        )
        val report = LogFormat.report(listOf(entry("扫描"), crash), zone = zone, nowMs = base)
        assertTrue(report.contains("统计: 崩溃 1"))
        assertTrue(report.contains("### ") && report.contains("NullPointerException: lateinit"))
        assertTrue(report.contains("at com.caros.Foo.bar(Foo.kt:12)"))
        // 标题一次 + 堆栈里一次；时间线里不该再出现第三条
        assertEquals(2, Regex("NullPointerException: lateinit").findAll(report).count())
    }

    @Test
    fun reportTruncatesHugeHistory() {
        val many = (0 until 4000).map {
            LogEntry(base + it, LogLevel.INFO, "BLE", "第 $it 条：这是一段用来撑长度的日志内容，重复重复重复重复")
        }
        val report = LogFormat.report(many, zone = zone, nowMs = base)
        assertTrue(report.length < LogFormat.MAX_REPORT_CHARS + 3000, "报告过长：${report.length}")
        assertTrue(report.contains("仅保留末尾部分"))
        assertTrue(report.contains("第 3999 条"))
    }

    @Test
    fun throwableKeepsCauseChain() {
        val t = IllegalStateException("外层", RuntimeException("根因"))
        val text = LogFormat.throwable(t)
        assertTrue(text.startsWith("java.lang.IllegalStateException: 外层"))
        assertTrue(text.contains("Caused by: java.lang.RuntimeException: 根因"))
        assertTrue(text.contains("at com.zyfzsi.ninebotdash.core.log.LogFormatTest"))
    }
}
