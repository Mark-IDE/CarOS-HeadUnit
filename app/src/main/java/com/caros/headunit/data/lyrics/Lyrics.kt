package com.caros.headunit.data.lyrics

/**
 * 一行歌词。[timeMs] 为该行开始时间（毫秒）。
 */
data class LyricLine(val timeMs: Long, val text: String)

/**
 * 一首歌的歌词。[synced] 为 false 时表示只有纯文本（无时间戳），
 * 此时界面不做跟随高亮，避免"乱跳"。
 */
data class Lyrics(
    val lines: List<LyricLine>,
    val synced: Boolean,
    val source: Source,
    val title: String = "",
    val artist: String = "",
) {

    enum class Source(val label: String) {
        LOCAL("本地 LRC"),
        EMBEDDED("文件内嵌"),
        NETEASE("网易云"),
        ONLINE("LRCLIB"),
        NONE(""),
    }

    /**
     * 当前播放位置对应的歌词行。返回 -1 表示还没到第一句（前奏）。
     * 二分查找，每帧调用也无压力。
     */
    fun indexAt(positionMs: Long): Int {
        if (!synced || lines.isEmpty()) return -1
        var lo = 0
        var hi = lines.size - 1
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (lines[mid].timeMs <= positionMs) {
                ans = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return ans
    }
}

/**
 * LRC 解析器。
 *
 * 支持：
 * - `[mm:ss]`、`[mm:ss.xx]`、`[mm:ss.xxx]`、`[mm:ss:xx]`；
 * - 同一行多个时间标签（副歌复用同一句歌词）；
 * - `[offset:±ms]`（正值表示歌词提前）；
 * - 无时间戳的纯文本，按时长均分成行。
 */
object LrcParser {

    private val TIME_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val OFFSET_TAG = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)

    /**
     * 制作信息行。网易云返回的 LRC 开头常常是「作词 : 周杰伦」「编曲 : 某某」这类
     * 署名，占了前十几行且都带时间戳，会让歌词一开始就狂滚。这些不是歌词正文，
     * 统一丢掉。
     */
    private val CREDIT_TAG = Regex(
        """^\s*(作词|作曲|编曲|编曲制作|制作人|执行制作|制作助理|音乐总监|制作总监|""" +
            """和声|和声编写|和音|伴唱|配唱|人声|合声|声乐指导|""" +
            """吉他|吉他手|吉他编写|贝斯|贝斯手|贝斯编写|鼓|鼓手|键盘|键盘手|""" +
            """弦乐|小提琴|中提琴|大提琴|长笛|萨克斯|小号|长号|打击乐|""" +
            """录音|录音师|录音工程|录音助理|录音棚|录音室|""" +
            """混音|混音师|混音工程|母带|母带师|母带工程|""" +
            """监制|监制人|出品|发行|统筹|企划|企划统筹|策划|宣传|宣传总监|""" +
            """后期|艺术指导|视觉|设计|封面设计|插画|字体|导演|MV导演|""" +
            """词曲|词|曲|演唱|原唱|翻唱|制作|OP|SP)\s*[:：]""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(
        raw: String,
        source: Lyrics.Source,
        title: String = "",
        artist: String = "",
        durationMs: Long = 0L,
    ): Lyrics? {
        val text = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.isEmpty()) return null

        val offset = OFFSET_TAG.find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val out = ArrayList<LyricLine>()

        for (line in text.lineSequence()) {
            val tags = TIME_TAG.findAll(line).toList()
            if (tags.isEmpty()) continue
            val content = line.substring(tags.last().range.last + 1).trim()
            if (content.isEmpty() || CREDIT_TAG.containsMatchIn(content)) continue
            for (tag in tags) {
                val min = tag.groupValues[1].toLongOrNull() ?: continue
                val sec = tag.groupValues[2].toLongOrNull() ?: continue
                val frac = fractionMs(tag.groupValues[3])
                val ms = min * 60_000L + sec * 1_000L + frac - offset
                if (ms >= 0L) out.add(LyricLine(ms, content))
            }
        }

        if (out.isEmpty()) return fromPlain(text, source, title, artist, durationMs)

        // 清掉最早一批「同刻多行」的残留（个别歌词把署名拆成两行、第二行没有前缀）
        out.eraseTrailingCredits()
        if (out.isEmpty()) return fromPlain(text, source, title, artist, durationMs)
        out.sortBy { it.timeMs }
        return Lyrics(lines = out, synced = true, source = source, title = title, artist = artist)
    }

    /** 纯文本歌词：按总时长平均铺开，只用于显示，不做高亮。 */
    fun fromPlain(
        raw: String,
        source: Lyrics.Source,
        title: String,
        artist: String,
        durationMs: Long,
    ): Lyrics? {
        val rows = raw.replace("\r\n", "\n").replace('\r', '\n')
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (rows.isEmpty()) return null
        val step = if (durationMs > 0L) (durationMs / rows.size).coerceAtLeast(1_000L) else 5_000L
        val lines = rows.mapIndexed { i, s -> LyricLine(i * step, s) }
        return Lyrics(lines = lines, synced = false, source = source, title = title, artist = artist)
    }

    /**
     * 开头若有一串「相隔不到 1.5 秒」的短句（典型是制作名单），把它们剔掉。
     * 真正的歌词不会在开头 15 秒内挤十几句。
     */
    private fun MutableList<LyricLine>.eraseTrailingCredits() {
        var cut = 0
        for (i in indices) {
            val gap = if (i == 0) 0L else this[i].timeMs - this[i - 1].timeMs
            if (gap <= 1_500L && this[i].timeMs <= 15_000L && this[i].text.length <= 24) {
                cut = i + 1
            } else {
                break
            }
        }
        if (cut >= 3 && cut < size) {
            subList(0, cut).clear()
        }
    }

    private fun fractionMs(raw: String): Long = when {
        raw.isEmpty() -> 0L
        raw.length == 1 -> raw.toLong() * 100L
        raw.length == 2 -> raw.toLong() * 10L
        else -> raw.take(3).toLong()
    }
}
