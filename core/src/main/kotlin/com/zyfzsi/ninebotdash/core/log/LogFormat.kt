package com.zyfzsi.ninebotdash.core.log

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 日志级别。字母用于落盘/解析，[weight] 用于「只要异常」这类筛选。 */
enum class LogLevel(val letter: Char, val weight: Int) {
    DEBUG('D', 0),
    INFO('I', 1),
    WARN('W', 2),
    ERROR('E', 3),
    CRASH('X', 4);

    companion object {
        fun ofLetter(c: Char): LogLevel = entries.firstOrNull { it.letter == c } ?: INFO
    }
}

/**
 * 一条日志。
 *
 * [stack] 只给崩溃/异常用，多行文本，不参与单行格式；落盘时跟在行尾换行追加。
 */
data class LogEntry(
    val atMs: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val stack: String? = null,
) {
    val isBad: Boolean get() = level.weight >= LogLevel.WARN.weight

    /** 单行消息：把换行压成「 ⏎ 」，免得一条日志在列表里霸屏。 */
    val oneLine: String get() = message.replace("\r\n", " ⏎ ").replace("\n", " ⏎ ").trim()
}

/**
 * 日志的文本格式与报告拼装。**纯 Kotlin、无 Android 依赖**，方便单测。
 *
 * 落盘每行形如：
 * ```
 * 12-10 17:41:33.201 E/BLE  连接超时：0x23 无响应
 * ```
 * 行后若带堆栈，则缩进跟随若干行（以 4 空格开头），[parse] 会一并吞掉。
 */
object LogFormat {

    private val LINE_TIME: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS", Locale.US)
    private val FULL_TIME: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)
    private val CLOCK: DateTimeFormatter =
        DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

    /** 单条报告的长度上限（字符）。超出只保留最近部分，避免复制出几万字。 */
    const val MAX_REPORT_CHARS = 14000

    fun timestamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        LINE_TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun fullTimestamp(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        FULL_TIME.format(Instant.ofEpochMilli(atMs).atZone(zone))

    fun clock(atMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        CLOCK.format(Instant.ofEpochMilli(atMs).atZone(zone))

    /** 一行正文。tag 左对齐到 5 字符，方便在等宽字体里对齐。 */
    fun line(e: LogEntry, zone: ZoneId = ZoneId.systemDefault()): String =
        "${timestamp(e.atMs, zone)} ${e.level.letter}/${e.tag.padEnd(5).take(5)} ${e.oneLine}"

    /** 解析一行；带堆栈的后续行（4 空格缩进）被并进 [LogEntry.stack]。 */
    fun parse(line: String, zone: ZoneId = ZoneId.systemDefault()): LogEntry? {
        if (line.length < 24) return null
        // "MM-dd HH:mm:ss.SSS X/TAG   msg"
        val stamp = line.substring(0, 18)
        if (line.getOrNull(18) != ' ') return null
        val levelChar = line.getOrNull(19) ?: return null
        if (line.getOrNull(20) != '/') return null
        val rest = line.substring(21)
        // tag 里不含空格，所以第一个空格就是分界；不能找双空格，
        // 五字符的 tag（CRASH）补位后只剩一个空格，那样会把消息并进 tag。
        val sep = rest.indexOf(' ')
        val tag = if (sep >= 0) rest.substring(0, sep) else rest
        val msg = if (sep >= 0) rest.substring(sep + 1).trim() else ""
        val atMs = runCatching {
            val now = java.time.ZonedDateTime.now()
            val md = stamp.substring(0, 5)          // MM-dd
            val time = stamp.substring(6)           // HH:mm:ss.SSS
            val year = now.year
            val zdt = java.time.LocalDateTime.parse(
                "$year-$md $time",
                DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US),
            ).atZone(zone)
            zdt.toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return LogEntry(atMs, LogLevel.ofLetter(levelChar), tag.trim(), msg.trim())
    }

    /** 按级别 / 标签 / 关键字过滤，顺序保持原样。 */
    fun filter(
        entries: List<LogEntry>,
        minLevel: LogLevel? = null,
        tags: Set<String> = emptySet(),
        query: String = "",
    ): List<LogEntry> {
        val q = query.trim().lowercase(Locale.US)
        return entries.filter { e ->
            (minLevel == null || e.level.weight >= minLevel.weight) &&
                (tags.isEmpty() || tags.contains(e.tag)) &&
                (q.isEmpty() || e.message.lowercase(Locale.US).contains(q) ||
                    e.tag.lowercase(Locale.US).contains(q))
        }
    }

    /**
     * 拼一份可以直接粘给别人的 Markdown 报告。
     *
     * 顺序刻意按「先结论、后细节」：设备信息 → 崩溃 → 时间线。
     * 没有崩溃时也明确写「本次无崩溃」，否则对方无法判断是没崩还是没抓到。
     */
    fun report(
        entries: List<LogEntry>,
        meta: List<String> = emptyList(),
        zone: ZoneId = ZoneId.systemDefault(),
        nowMs: Long = System.currentTimeMillis(),
        title: String = "CarOS 运行日志",
    ): String {
        val crashes = entries.count { it.level == LogLevel.CRASH }
        val errors = entries.count { it.level == LogLevel.ERROR }
        val warns = entries.count { it.level == LogLevel.WARN }

        val head = StringBuilder()
        head.append("# ").append(title).append('\n')
        head.append("> 由 CarOS 自动生成，整段复制即可用于排查。\n\n")
        if (meta.isNotEmpty()) {
            head.append("## 设备\n")
            meta.forEach { head.append("- ").append(it).append('\n') }
        }
        head.append("- 导出时间: ").append(fullTimestamp(nowMs, zone)).append('\n')
        head.append("- 统计: 崩溃 ").append(crashes)
            .append(" · 错误 ").append(errors)
            .append(" · 警告 ").append(warns)
            .append(" · 共 ").append(entries.size).append(" 条\n\n")

        // 崩溃单独拎出来，贴日志的人往往只关心这个
        val crashEntries = entries.filter { it.level == LogLevel.CRASH }
        head.append("## 崩溃\n")
        if (crashEntries.isEmpty()) {
            head.append("本次记录中没有崩溃。\n\n")
        } else {
            crashEntries.forEach { e ->
                head.append("### ").append(timestamp(e.atMs, zone)).append(' ').append(e.oneLine).append('\n')
                e.stack?.takeIf { it.isNotBlank() }?.let { head.append("```\n").append(it.trimEnd()).append("\n```\n") }
                head.append('\n')
            }
        }

        head.append("## 时间线（旧 → 新）\n```\n")
        val body = entries.filter { it.level != LogLevel.CRASH }.joinToString("\n") { line(it, zone) }
        val room = (MAX_REPORT_CHARS - head.length).coerceAtLeast(2000)
        if (body.length > room) {
            val cut = body.takeLast(room)
            val firstBreak = cut.indexOf('\n')
            val trimmed = if (firstBreak in 0 until cut.length - 1) cut.substring(firstBreak + 1) else cut
            head.append("（较早 ").append(entries.size).append(" 条中仅保留末尾部分）\n")
            head.append(trimmed)
        } else {
            head.append(body)
        }
        head.append("\n```\n")

        val text = head.toString()
        return if (text.length > MAX_REPORT_CHARS + 3000) text.take(MAX_REPORT_CHARS + 3000) else text
    }

    /** 异常链：`Outer: msg ← Caused by: Inner` + 顶几帧栈。 */
    fun throwable(t: Throwable, frameLimit: Int = 10): String {
        val head = buildString {
            append(t.javaClass.name)
            t.message?.takeIf { it.isNotBlank() }?.let { append(": ").append(it) }
        }
        val frames = t.stackTrace.take(frameLimit).joinToString("\n") { "    at $it" }
        val cause = t.cause?.takeIf { it !== t }?.let {
            val name = it.javaClass.name
            "  Caused by: $name" + (it.message?.takeIf { m -> m.isNotBlank() }?.let { m -> ": $m" } ?: "")
        }
        return listOfNotNull(head, frames.takeIf { it.isNotBlank() }, cause).joinToString("\n")
    }

    /** 其它线程的调用栈快照（主线程卡死时用它抓「卡在哪」）。 */
    fun threadStack(thread: Thread, frameLimit: Int = 14): String =
        thread.stackTrace.take(frameLimit).joinToString("\n") { "    at $it" }
}
