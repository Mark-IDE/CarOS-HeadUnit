package com.caros.headunit.log

import android.content.Context
import android.os.Build
import com.caros.headunit.BuildConfig
import com.zyfzsi.ninebotdash.core.log.LogEntry
import com.zyfzsi.ninebotdash.core.log.LogFormat
import com.zyfzsi.ninebotdash.core.log.LogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 运行日志：内存环形缓冲 + 落盘 + 崩溃自动留证。
 *
 * 设计的出发点是「闪退之后怎么把现场交出去」：
 * 1. 崩溃时把设备信息、异常栈、崩溃前 120 条日志写成 `crash-*.log`，**同步**落盘，
 *    不依赖进程还活着；
 * 2. 下次启动把这些内容读回内存，日志页里能直接看到上一次为什么挂的；
 * 3. 一键复制成 Markdown，粘给开发者就能看，不用教用户找 `/Android/data`。
 *
 * 写盘全在单线程里做，日志调用只入队，不阻塞 UI 线程。
 */
object RunLog {

    /** 内存里最多留多少条，够回看一次会话，再多的意义不大。 */
    private const val MAX_MEMORY = 600

    /** 单个文件上限，超了另起一个 part，避免日志把车机存储撑爆。 */
    private const val MAX_FILE_BYTES = 512 * 1024L

    private const val KEEP_SESSION_FILES = 6
    private const val KEEP_CRASH_FILES = 5

    /** 崩溃前回灌多少条到崩溃文件里。 */
    private const val CRASH_TAIL = 120

    private const val PREF = "caros_log"
    private const val KEY_PENDING = "crash_pending"
    private const val KEY_TIME = "crash_time"
    private const val KEY_TYPE = "crash_type"
    private const val KEY_MSG = "crash_msg"

    private val _entries = MutableStateFlow<List<LogEntry>>(emptyList())
    val entries: StateFlow<List<LogEntry>> = _entries.asStateFlow()

    /** 上次运行是否崩溃退出；用户点过「知道了」就清空。 */
    private val _lastCrash = MutableStateFlow<CrashStamp?>(null)
    val lastCrash: StateFlow<CrashStamp?> = _lastCrash.asStateFlow()

    private var appCtx: Context? = null
    private var sessionStartMs = 0L
    private var currentFile: File? = null
    private var partIndex = 1

    private val ioLock = Object()
    private var out: BufferedWriter? = null
    private val started = AtomicBoolean(false)
    private val installed = AtomicBoolean(false)
    private val crashing = AtomicBoolean(false)

    data class CrashStamp(val atMs: Long, val type: String, val message: String)

    // ── 生命周期 ──────────────────────────────────────────────────────────

    /**
     * 必须在 `Application.onCreate` 里调用：越早越好。
     * 崩溃处理、上次会话回读、会话头都在这做，所以它必须先于任何界面代码。
     */
    fun init(ctx: Context) {
        val app = appCtx ?: ctx.applicationContext.also {
            appCtx = it
            sessionStartMs = System.currentTimeMillis()
        }
        // 目录建不出来（极早期 filesDir 还没就绪）也不能把整条日志链废掉：
        // 下次 init 再试一次，内存日志始终可用。
        if (currentFile == null) {
            runCatching {
                val dir = logDir(app)?.also { it.mkdirs() } ?: return@runCatching
                prune(dir, KEEP_SESSION_FILES)
                currentFile = File(dir, "caros-${stamp(sessionStartMs)}.log")
            }
        }
        if (started.compareAndSet(false, true)) {
            readCrashFlag(app)
            installCrashHandler()
            i("APP", "启动 CarOS ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            metaLines().forEach { i("APP", it) }
            loadPreviousSession()
            _lastCrash.value?.let {
                w("APP", "上次运行异常退出：${it.type}（可在日志页复制完整堆栈）")
            }
        }
    }

    // ── 写入 ─────────────────────────────────────────────────────────────

    fun d(tag: String, msg: String) = append(LogLevel.DEBUG, tag, msg, null)
    fun i(tag: String, msg: String) = append(LogLevel.INFO, tag, msg, null)
    fun w(tag: String, msg: String, stack: String? = null) = append(LogLevel.WARN, tag, msg, stack)
    fun e(tag: String, msg: String, t: Throwable? = null) =
        append(LogLevel.ERROR, tag, msg, t?.let { LogFormat.throwable(it, 6) })

    private fun append(level: LogLevel, tag: String, msg: String, stack: String?) {
        val text = msg.trim()
        if (text.isEmpty()) return
        val entry = LogEntry(System.currentTimeMillis(), level, tag, text, stack)
        _entries.update { (it + entry).takeLast(MAX_MEMORY) }
        // 日志量本来就低（只有事件，没有逐帧数据），直接同步写：
        // 异步队列在「崩溃瞬间还要把队列刷干净」这件事上只会添乱，
        // 而且真崩了那一刻谁也保证不了后台线程还活着。
        writeLine(LogFormat.line(entry) + (stack?.let { "\n" + it.trimEnd().prependIndent("    ") } ?: ""))
    }

    private fun writeLine(line: String) {
        if (appCtx == null) return
        synchronized(ioLock) {
            val file = currentFile ?: return
            val w = out ?: runCatching { BufferedWriter(FileWriter(file, true)) }.getOrNull()
                ?.also { out = it } ?: return
            runCatching {
                w.write(line)
                w.write("\n")
                w.flush()
                if (file.length() > MAX_FILE_BYTES) rotate()
            }
        }
    }

    private fun rotate() {
        runCatching { out?.close() }
        out = null
        val dir = currentFile?.parentFile ?: return
        partIndex++
        val f = File(dir, "caros-${stamp(System.currentTimeMillis())}-$partIndex.log")
        currentFile = f
        prune(dir, KEEP_SESSION_FILES)
    }

    /** 把缓冲刷到磁盘。当前实现每次写都 flush，留着是为了崩溃路径可读。 */
    fun flush() {
        synchronized(ioLock) { runCatching { out?.flush() } }
    }

    // ── 崩溃 ─────────────────────────────────────────────────────────────

    private fun installCrashHandler() {
        if (!installed.compareAndSet(false, true)) return
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // 崩溃处理器自己再崩就彻底没救了，直接交回系统
            if (crashing.compareAndSet(false, true)) {
                runCatching { recordCrash(t, e) }
            }
            if (prev != null) {
                prev.uncaughtException(t, e)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun recordCrash(t: Thread, e: Throwable) {
        val now = System.currentTimeMillis()
        val stack = LogFormat.throwable(e, 24)
        // 先按普通条目记一条，界面上才有「崩溃」这条时间线
        val entry = LogEntry(
            now, LogLevel.CRASH, "CRASH",
            "${e.javaClass.name}${e.message?.let { ": $it" } ?: ""}",
            stack,
        )
        _entries.update { (it + entry).takeLast(MAX_MEMORY) }
        writeLine(LogFormat.line(entry))
        flush()

        val app = appCtx
        val dir = app?.let { crashDir(it) }
        val body = buildString {
            appendLine("# CarOS 崩溃报告")
            metaLines().forEach { appendLine("- $it") }
            appendLine("- 线程: ${t.name} (id=${t.id})")
            appendLine("- 时间: ${LogFormat.fullTimestamp(now)}")
            appendLine()
            appendLine("## 异常")
            appendLine("```")
            appendLine(stack)
            appendLine("```")
            appendLine()
            appendLine("## 崩溃前日志（最近 $CRASH_TAIL 条，旧 → 新）")
            appendLine("```")
            // 崩溃条目本身不重复写：堆栈就在上面那一节，
            // 否则重启回灌时会多出一条「崩溃」，统计从 1 变 2
            _entries.value.filter { it.level != LogLevel.CRASH }
                .takeLast(CRASH_TAIL)
                .forEach { appendLine(LogFormat.line(it)) }
            appendLine("```")
        }
        if (dir != null) {
            runCatching {
                dir.mkdirs()
                File(dir, "crash-${stamp(now)}.log").writeText(body)
                prune(dir, KEEP_CRASH_FILES)
            }
        }
        // 标记留给下一次启动读
        runCatching {
            app?.getSharedPreferences(PREF, Context.MODE_PRIVATE)?.edit()
                ?.putBoolean(KEY_PENDING, true)
                ?.putLong(KEY_TIME, now)
                ?.putString(KEY_TYPE, e.javaClass.name)
                ?.putString(KEY_MSG, e.message?.take(300) ?: "")
                ?.commit()
        }
    }

    private fun readCrashFlag(ctx: Context) {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        if (!p.getBoolean(KEY_PENDING, false)) return
        val at = p.getLong(KEY_TIME, 0L)
        val type = p.getString(KEY_TYPE, "未知异常") ?: "未知异常"
        val msg = p.getString(KEY_MSG, "") ?: ""
        _lastCrash.value = CrashStamp(atMs = at, type = type, message = msg)

        // 崩溃文件内容回灌：时间线里能看到崩溃前那几十条，堆栈也顺手捡回来，
        // 这样「复制全部日志」不用再去翻文件就是完整的一份
        val lines = runCatching {
            crashDir(ctx)?.listFiles()
                ?.filter { it.name.startsWith("crash-") }
                ?.maxByOrNull { it.lastModified() }
                ?.readLines() ?: emptyList()
        }.getOrDefault(emptyList())

        val before = runCatching {
            val start = lines.indexOfFirst { it.startsWith("## 崩溃前日志") }
            if (start < 0) emptyList() else lines.drop(start + 2)
                .takeWhile { !it.startsWith("```") }
                .mapNotNull { LogFormat.parse(it) }
        }.getOrDefault(emptyList())

        val stack = runCatching {
            val start = lines.indexOfFirst { it == "## 异常" }
            if (start < 0) null else lines.drop(start + 1)
                .dropWhile { !it.startsWith("```") }
                .drop(1)
                .takeWhile { !it.startsWith("```") }
                .joinToString("\n")
                .takeIf { it.isNotBlank() }
        }.getOrNull()

        // 崩溃本身也补一条进时间线：否则列表里只有崩溃前的日志，看着像没崩
        val crashEntry = LogEntry(
            at, LogLevel.CRASH, "CRASH",
            "$type${if (msg.isBlank()) "" else ": $msg"}",
            stack,
        )
        _entries.update { (before + listOf(crashEntry) + it).takeLast(MAX_MEMORY) }

        p.edit().putBoolean(KEY_PENDING, false).apply()
    }

    /**
     * 仅测试用：不经过系统 handler，直接走一遍崩溃留证。
     * 真的去改 `Thread.setDefaultUncaughtExceptionHandler` 会让测试进程被杀。
     */
    internal fun debugRecordCrash(thread: Thread, e: Throwable) = recordCrash(thread, e)

    /**
     * 仅测试用：清掉进程级状态。
     *
     * 单例在同一个 JVM 里会被多个测试类共用，而 Robolectric 每个测试方法的
     * `filesDir` 都不一样；不清掉的话第二个类会往上一个类的目录里写。
     * 崩溃处理器不重装——它读的是 [appCtx]，重新 init 后自然指向新目录。
     */
    internal fun resetForTest() {
        flush()
        synchronized(ioLock) {
            runCatching { out?.close() }
            out = null
        }
        _entries.value = emptyList()
        _lastCrash.value = null
        appCtx = null
        currentFile = null
        sessionStartMs = 0L
        started.set(false)
    }

    /** 用户看过就算处理完，横幅不再弹（崩溃文件仍留着，日志页还能翻）。 */
    fun acknowledgeCrash() {
        _lastCrash.value = null
        runCatching {
            appCtx?.getSharedPreferences(PREF, Context.MODE_PRIVATE)?.edit()
                ?.remove(KEY_TIME)?.remove(KEY_TYPE)?.remove(KEY_MSG)?.apply()
        }
    }

    // ── 报告 / 清理 ───────────────────────────────────────────────────────

    /** 本次会话到目前为止的完整报告（Markdown），复制、导出都用它。 */
    fun report(): String = LogFormat.report(
        entries = _entries.value,
        meta = metaLines() + listOf("会话开始: ${LogFormat.fullTimestamp(sessionStartMs)}"),
    )

    fun clear() {
        _entries.value = emptyList()
        synchronized(ioLock) {
            runCatching { out?.close() }
            out = null
            currentFile?.let { runCatching { it.writeText("") } }
        }
        runCatching {
            appCtx?.let { ctx ->
                (logDir(ctx)?.listFiles() ?: emptyArray())
                    .filter { it != currentFile && it.name.startsWith("caros-") }
                    .forEach { it.delete() }
                (crashDir(ctx)?.listFiles() ?: emptyArray()).forEach { it.delete() }
            }
        }
        acknowledgeCrash()
        i("APP", "日志已清空")
    }

    /** 磁盘占用（所有日志 + 崩溃文件），设置页/日志页显示用。 */
    fun diskBytes(): Long {
        val ctx = appCtx ?: return 0
        return listOfNotNull(logDir(ctx), crashDir(ctx))
            .flatMap { it.listFiles()?.toList() ?: emptyList() }
            .sumOf { it.length() }
    }

    fun crashFileCount(): Int {
        val ctx = appCtx ?: return 0
        return crashDir(ctx)?.listFiles()?.count { it.name.startsWith("crash-") } ?: 0
    }

    /** 最近一次崩溃的完整文本（含崩溃前日志），复制给开发者用。 */
    fun latestCrashText(): String? {
        val ctx = appCtx ?: return null
        val f = crashDir(ctx)?.listFiles()
            ?.filter { it.name.startsWith("crash-") }
            ?.maxByOrNull { it.lastModified() } ?: return null
        return runCatching { f.readText() }.getOrNull()
    }

    // ── 设备信息 ─────────────────────────────────────────────────────────

    fun metaLines(): List<String> {
        val ctx = appCtx ?: return emptyList()
        val dm = ctx.resources.displayMetrics
        val density = String.format(Locale.US, "%.2f", dm.density)
        return listOf(
            "应用: CarOS ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            "包名: ${BuildConfig.APPLICATION_ID}",
            "机型: ${Build.MANUFACTURER} ${Build.MODEL} · ${Build.DEVICE}",
            "系统: Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ABI: ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}",
            "屏幕: ${dm.widthPixels}×${dm.heightPixels} @$density · ${dm.densityDpi}dpi",
            "内存上限: ${Runtime.getRuntime().maxMemory() / 1024 / 1024} MB",
        )
    }

    // ── 文件 ─────────────────────────────────────────────────────────────

    private fun logDir(ctx: Context): File? = runCatching { File(ctx.filesDir, "logs") }.getOrNull()
    private fun crashDir(ctx: Context): File? = runCatching { File(ctx.filesDir, "crashes") }.getOrNull()

    private fun prune(dir: File, keep: Int) {
        runCatching {
            dir.listFiles()?.filter { it.isFile }
                ?.sortedByDescending { it.lastModified() }
                ?.drop(keep)
                ?.forEach { it.delete() }
        }
    }

    private fun stamp(at: Long): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(at))

    /** 把上一次会话的尾部读回来，重启后仍能看到「崩之前发生了什么」。 */
    private fun loadPreviousSession() {
        val ctx = appCtx ?: return
        runCatching {
            val prev = logDir(ctx)?.listFiles()
                ?.filter { it.isFile && it.name.startsWith("caros-") && it != currentFile }
                ?.maxByOrNull { it.lastModified() } ?: return
            val parsed = prev.readLines().takeLast(150).mapNotNull { LogFormat.parse(it) }
            if (parsed.isEmpty()) return
            _entries.update { (parsed + it).takeLast(MAX_MEMORY) }
        }
    }
}
