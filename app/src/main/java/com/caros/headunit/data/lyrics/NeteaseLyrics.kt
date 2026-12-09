package com.caros.headunit.data.lyrics

import android.util.Log
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 网易云歌词客户端。
 *
 * 网易云没有公开的歌词 API 文档，但客户端本身在用的两个接口长期可用：
 *
 * - `GET /api/song/lyric?id=<songId>&lv=1&kv=1&tv=-1` —— 按 songId 取 LRC；
 * - `GET /api/search/get?s=<关键词>&type=1` —— 按关键词搜歌，返回 songId。
 *
 * 关键难点不是接口，而是 **songId 从哪来**：
 * 搜索接口对版权曲目做了降权（周杰伦原版搜不到，前排全是翻唱），
 * 所以「按歌名搜」只对非版权曲目可靠。真正准确的路子是从播放器的
 * `MediaMetadata` 里拿 id（见 [com.caros.headunit.media.MediaBridge]），
 * 拿不到时这里才退化为搜索 + 严格校验。
 *
 * 全程只读歌词文本，不涉及音频。
 */
object NeteaseLyrics {

    private const val TAG = "CarOS.NeteaseLyric"
    private const val HOST = "https://music.163.com"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"

    /**
     * 按 songId 取歌词。返回 null 表示没有（纯音乐、接口失败、或该曲无词）。
     * 优先原文 LRC，没有逐行时间戳时退回纯文本。
     */
    fun fetch(songId: Long): String? {
        if (songId <= 0L) return null
        val body = get("$HOST/api/song/lyric?id=$songId&lv=1&kv=1&tv=-1") ?: return null
        val obj = runCatching { JSONObject(body) }.getOrNull() ?: return null

        val lrc = obj.optJSONObject("lrc")?.optString("lyric").orEmpty()
        if (lrc.isNotBlank() && !isInstrumental(lrc)) return lrc

        // 少数曲目只有逐字歌词（klyric），行结构与 LRC 一致，可直接用。
        val klyric = obj.optJSONObject("klyric")?.optString("lyric").orEmpty()
        if (klyric.isNotBlank() && !isInstrumental(klyric)) return klyric

        val tlyric = obj.optJSONObject("tlyric")?.optString("lyric").orEmpty()
        if (tlyric.isNotBlank() && !isInstrumental(tlyric)) return tlyric

        return null
    }

    /**
     * 按「歌名 + 歌手 + 时长」搜 songId。
     *
     * 校验很严：歌名归一化后必须相等（或互相包含），歌手必须对得上，
     * 时长差不超过 5 秒。宁可返回 null 让上层去试 LRCLIB，也不配错歌——
     * 配错的歌词比没有歌词更糟糕。
     */
    fun searchSongId(title: String, artist: String, durationMs: Long): Long? {
        val candidates = searchCandidates(title, artist) ?: return null
        val wantTitle = norm(title)
        val wantArtist = norm(artist)
        val wantSec = durationMs / 1000L

        var best: Long? = null
        var bestScore = -1
        for (c in candidates) {
            val cTitle = norm(c.name)
            if (cTitle.isEmpty()) continue

            val titleOk = cTitle == wantTitle ||
                (wantTitle.length >= 4 && (cTitle.contains(wantTitle) || wantTitle.contains(cTitle)))
            if (!titleOk) continue

            if (wantArtist.isNotEmpty() && c.artistNorm.isNotEmpty() &&
                !c.artistNorm.contains(wantArtist) && !wantArtist.contains(c.artistNorm)
            ) {
                continue
            }

            var score = 10
            if (cTitle == wantTitle) score += 6
            if (wantArtist.isNotEmpty() && c.artistNorm.contains(wantArtist)) score += 4
            if (wantSec > 0 && c.durationSec > 0) {
                val diff = kotlin.math.abs(c.durationSec - wantSec)
                if (diff > 5) continue
                if (diff <= 2) score += 3
            }
            if (score > bestScore) {
                bestScore = score
                best = c.id
            }
        }
        return best
    }

    /**
     * 校验一批候选 id 是否与目标歌曲相符（用于从播放器 extras 里挖到的 id）。
     * 返回第一个通过校验的 id。
     */
    fun pickMatchingId(ids: List<Long>, title: String, artist: String, durationMs: Long): Long? {
        if (ids.isEmpty() || title.isBlank()) return null
        val wantTitle = norm(title)
        val wantArtist = norm(artist)
        for (id in ids.distinct().take(8)) {
            val detail = detail(id) ?: continue
            val cTitle = norm(detail.first)
            val titleOk = cTitle.isNotEmpty() &&
                (cTitle == wantTitle || cTitle.contains(wantTitle) || wantTitle.contains(cTitle))
            if (!titleOk) continue
            if (wantArtist.isNotEmpty() && detail.second.isNotEmpty()) {
                val cArtist = norm(detail.second)
                if (!cArtist.contains(wantArtist) && !wantArtist.contains(cArtist)) continue
            }
            return id
        }
        return null
    }

    /* ------------------------------ 内部 ------------------------------ */

    private data class Candidate(
        val id: Long,
        val name: String,
        val artistNorm: String,
        val durationSec: Long,
    )

    private fun searchCandidates(title: String, artist: String): List<Candidate>? {
        val keyword = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val url = "$HOST/api/search/get?s=${enc(keyword)}&type=1&limit=20&offset=0"
        val body = get(url) ?: return null
        val songs = runCatching {
            JSONObject(body).optJSONObject("result")?.optJSONArray("songs")
        }.getOrNull() ?: return null

        val out = ArrayList<Candidate>(songs.length())
        for (i in 0 until songs.length()) {
            val o = songs.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0L)
            if (id <= 0L) continue
            val artists = o.optJSONArray("artists")
            val names = buildList {
                if (artists != null) {
                    for (j in 0 until artists.length()) {
                        artists.optJSONObject(j)?.optString("name")?.let { add(it) }
                    }
                }
            }
            out.add(
                Candidate(
                    id = id,
                    name = o.optString("name"),
                    artistNorm = norm(names.joinToString("")),
                    durationSec = o.optLong("duration", 0L) / 1000L,
                )
            )
        }
        return out
    }

    /** 歌曲详情：返回 (歌名, 歌手串)。 */
    private fun detail(id: Long): Pair<String, String>? {
        val body = get("$HOST/api/song/detail?ids=%5B$id%5D") ?: return null
        val songs = runCatching {
            JSONObject(body).optJSONArray("songs")
        }.getOrNull() ?: return null
        val o = songs.optJSONObject(0) ?: return null
        val artists = o.optJSONArray("artists")
        val names = buildList {
            if (artists != null) {
                for (j in 0 until artists.length()) {
                    artists.optJSONObject(j)?.optString("name")?.let { add(it) }
                }
            }
        }
        return o.optString("name") to names.joinToString("/")
    }

    private fun isInstrumental(lrc: String): Boolean {
        val body = lrc.lineSequence()
            .map { it.replace(Regex("""\[[^\]]*]"""), "").trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (body.isEmpty()) return true
        // 只有一行且写着"纯音乐"/"此歌曲为没有填词的纯音乐"
        return body.size <= 2 && body.all { it.contains("纯音乐") || it.contains("没有填词") }
    }

    /** 归一化：去空白、标点、括号，小写。中英文混排下这是最稳的相等判断。 */
    private fun norm(s: String): String = s.lowercase()
        .replace(Regex("""[\s\p{P}\p{S}（）()【】\[\]·・、,，.。!！?？'"“”‘’\-—_/]+"""), "")

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun get(url: String): String? {
        var conn: HttpURLConnection? = null
        return runCatching {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", UA)
                setRequestProperty("Referer", HOST)
                setRequestProperty("Accept", "application/json, text/plain, */*")
            }
            if (conn!!.responseCode !in 200..299) return@runCatching null
            conn!!.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.onFailure {
            Log.w(TAG, "请求失败 ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull().also {
            runCatching { conn?.disconnect() }
        }
    }
}
