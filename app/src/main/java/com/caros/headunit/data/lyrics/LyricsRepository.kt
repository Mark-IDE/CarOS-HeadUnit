package com.caros.headunit.data.lyrics

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/**
 * 歌词仓库：四级来源，命中即止。
 *
 * 1. **内存 / 磁盘缓存**：同一首歌只拉一次，断网也能再显示；
 * 2. **文件内嵌**：播放器把歌词写进 `MediaMetadata` 时直接用；
 * 3. **网易云**：能拿到 songId 时最准（华语曲库最全）；拿不到就按歌名搜索，
 *    但搜索结果对版权曲目被降权，所以搜索只当兜底；
 * 4. **LRCLIB**（<https://lrclib.net>）：开放歌词库，补网易云搜不到的部分。
 *
 * 全部失败返回 null，由界面显示空态——不编造歌词。
 */
object LyricsRepository {

    private const val TAG = "CarOS.Lyrics"
    private const val BASE = "https://lrclib.net/api"
    private const val UA = "CarOS-Headunit/1.6.0 (Android headunit client)"
    private const val DIR = "lyrics"

    private val memory = object : LinkedHashMap<String, Lyrics>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics>?) = size > 16
    }

    private var appCtx: Context? = null

    /** 已经为哪些歌尝试过「升级到网易云」，避免每次都重试造成无谓请求。 */
    private val upgradedToNetease = HashSet<String>()

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
    }

    /**
     * 取歌词。返回值 null 表示"确实没有"，调用方据此显示空态，不要伪造内容。
     * [embedded] 为播放器上报的内嵌歌词，可为空。
     */
    suspend fun load(
        title: String,
        artist: String,
        durationMs: Long,
        embedded: String? = null,
        neteaseId: Long? = null,
    ): Lyrics? = withContext(Dispatchers.IO) {
        val t = title.trim()
        if (t.isEmpty()) return@withContext null
        val key = keyOf(t, artist)

        memory[key]?.let { return@withContext it }

        readCache(key, t, artist)?.let { cached ->
            // 之前用 LRCLIB 兜底缓存过的歌，一旦读到了网易云 id，就该升级成网易云版
            // （网易云的华语歌词更准）。手动导入的 LRC 优先级最高，不覆盖。
            val canUpgrade = neteaseId != null && neteaseId > 0L &&
                cached.source == Lyrics.Source.ONLINE &&
                upgradedToNetease.add(key)
            if (!canUpgrade) {
                memory[key] = cached
                return@withContext cached
            }
            fetchNetease(t, artist, durationMs, neteaseId)?.let {
                memory[key] = it
                writeCache(key, it)
                return@withContext it
            }
            memory[key] = cached
            return@withContext cached
        }

        if (!embedded.isNullOrBlank()) {
            LrcParser.parse(embedded, Lyrics.Source.EMBEDDED, t, artist, durationMs)?.let {
                memory[key] = it
                return@withContext it
            }
        }

        // 网易云优先：能拿到 songId 时命中率最高，搜索兜底后再交给 LRCLIB。
        fetchNetease(t, artist, durationMs, neteaseId)?.let {
            memory[key] = it
            writeCache(key, it)
            return@withContext it
        }

        val online = fetchOnline(t, artist, durationMs) ?: return@withContext null
        memory[key] = online
        writeCache(key, online)
        online
    }

    /** 用户手动导入的 LRC：解析成功才落盘，return null 表示文件内容不是歌词。 */
    suspend fun saveLocal(title: String, artist: String, raw: String): Lyrics? =
        withContext(Dispatchers.IO) {
            val t = title.trim()
            if (t.isEmpty() || raw.isBlank()) return@withContext null
            val parsed = LrcParser.parse(raw, Lyrics.Source.LOCAL, t, artist) ?: return@withContext null
            val key = keyOf(t, artist)
            memory[key] = parsed
            writeCache(key, parsed)
            parsed
        }

    /** 解码文本：先按 UTF-8 严格解，失败再按 GBK（国内 LRC 常见编码）。 */
    fun decode(bytes: ByteArray): String {
        strictDecode(bytes, Charsets.UTF_8)?.let { return it }
        strictDecode(bytes, charset("GBK"))?.let { return it }
        return String(bytes, Charsets.UTF_8)
    }

    private fun strictDecode(bytes: ByteArray, cs: java.nio.charset.Charset): String? = runCatching {
        cs.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    }.getOrNull()

    /* ------------------------------ 网络 ------------------------------ */

    /**
     * 网易云取词。有 [songId] 时直接拉，唯一风险是 id 与歌不符，所以仍校验一次歌名；
     * 没有 id 时走搜索，严格匹配后再说。
     */
    private fun fetchNetease(
        title: String,
        artist: String,
        durationMs: Long,
        songId: Long?,
    ): Lyrics? {
        val id = songId?.takeIf { it > 0L }?.let { candidate ->
            if (NeteaseLyrics.pickMatchingId(listOf(candidate), title, artist, durationMs) != null) {
                candidate
            } else {
                null
            }
        } ?: NeteaseLyrics.searchSongId(title, artist, durationMs) ?: return null

        val lrc = NeteaseLyrics.fetch(id) ?: return null
        return LrcParser.parse(lrc, Lyrics.Source.NETEASE, title, artist, durationMs)
    }

    private fun fetchOnline(title: String, artist: String, durationMs: Long): Lyrics? {
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8") }
        val durationSec = (durationMs / 1000L).takeIf { it > 0 }

        // 1) 精确匹配：歌名 + 歌手 + 时长，最准
        if (durationSec != null && artist.isNotBlank()) {
            httpGet("$BASE/get?track_name=${enc(title)}&artist_name=${enc(artist)}&duration=$durationSec")
                ?.let { parseJson(it, title, artist) }
                ?.let { return it }
        }

        // 2) 搜索：带歌手
        if (artist.isNotBlank()) {
            searchList("$BASE/search?track_name=${enc(title)}&artist_name=${enc(artist)}", title, artist)
                ?.let { return it }
        }

        // 3) 搜索：只按歌名，容忍歌手写法差异（"周杰伦" vs "Jay Chou"）
        searchList("$BASE/search?track_name=${enc(title)}", title, artist)?.let { return it }

        return null
    }

    private fun searchList(url: String, title: String, artist: String): Lyrics? {
        val body = httpGet(url) ?: return null
        val arr = runCatching { JSONArray(body) }.getOrNull() ?: return null
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            parseJson(obj, title, artist)?.let { return it }
        }
        return null
    }

    private fun parseJson(json: String, title: String, artist: String): Lyrics? {
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
        return parseJson(obj, title, artist)
    }

    private fun parseJson(obj: JSONObject, title: String, artist: String): Lyrics? {
        val synced = obj.optString("syncedLyrics").takeIf { it.isNotBlank() }
        if (synced != null) {
            LrcParser.parse(synced, Lyrics.Source.ONLINE, title, artist)?.let { return it }
        }
        val plain = obj.optString("plainLyrics").takeIf { it.isNotBlank() } ?: return null
        return LrcParser.fromPlain(
            plain,
            Lyrics.Source.ONLINE,
            title,
            artist,
            (obj.optDouble("duration", 0.0) * 1000).toLong(),
        )
    }

    private fun httpGet(url: String): String? {
        var conn: HttpURLConnection? = null
        return runCatching {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Accept", "application/json")
            }
            if (conn!!.responseCode !in 200..299) return@runCatching null
            conn!!.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.onFailure {
            Log.w(TAG, "歌词请求失败: ${it.javaClass.simpleName} ${it.message}")
        }.getOrNull().also {
            runCatching { conn?.disconnect() }
        }
    }

    /* ------------------------------ 缓存 ------------------------------ */

    private fun keyOf(title: String, artist: String): String {
        val digest = MessageDigest.getInstance("MD5")
            .digest("$title|$artist".lowercase().toByteArray())
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun dir(): File? {
        val ctx = appCtx ?: return null
        return File(ctx.filesDir, DIR).apply { if (!exists()) mkdirs() }
    }

    private fun cacheFile(key: String): File? = dir()?.let { File(it, "$key.lrc") }

    private fun readCache(key: String, title: String, artist: String): Lyrics? {
        val file = cacheFile(key) ?: return null
        if (!file.isFile || file.length() == 0L) return null
        return runCatching {
            val text = decode(file.readBytes())
            val tag = Regex("""\[by:CarOS-([A-Z]+)]""").find(text)?.groupValues?.get(1)
            val source = runCatching { Lyrics.Source.valueOf(tag ?: "LOCAL") }
                .getOrDefault(Lyrics.Source.LOCAL)
            LrcParser.parse(text, source, title, artist)
        }.getOrNull()
    }

    private fun writeCache(key: String, lyrics: Lyrics) {
        runCatching {
            val text = if (lyrics.synced) {
                buildString {
                    append("[by:CarOS-${lyrics.source.name}]\n")
                    for (line in lyrics.lines) {
                        val mm = line.timeMs / 60_000
                        val ss = (line.timeMs % 60_000) / 1_000
                        val cs = (line.timeMs % 1_000) / 10
                        append("[%02d:%02d.%02d]".format(mm, ss, cs))
                        append(line.text)
                        append('\n')
                    }
                }
            } else {
                lyrics.lines.joinToString("\n") { it.text }
            }
            cacheFile(key)?.writeText(text)
        }
    }
}
