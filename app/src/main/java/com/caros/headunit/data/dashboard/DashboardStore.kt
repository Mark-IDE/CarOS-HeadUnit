package com.caros.headunit.data.dashboard

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * 仪表盘包的本地仓库：内置包（assets）+ 已安装包（filesDir）+ 社区源。
 *
 * 目录结构：
 * ```
 * filesDir/dashboards/<packId>/pack.json
 * ```
 * 安装 = 校验后写一份 JSON；卸载 = 删目录。没有 dex / 脚本，因此不存在远程代码执行面。
 */
class DashboardStore(private val context: Context) {

    companion object {
        const val INDEX_SCHEMA = "caros.dashboard.index"
        const val DEFAULT_INDEX = "asset://community/index.json"
        private const val ASSET_DIR = "dashboards"
        private const val PREFS = "caros_dash"
        private const val KEY_SELECTED = "selected_id"
        private const val KEY_SOURCE = "community_source"
        private const val MAX_PACKAGE_BYTES = 3 * 1024 * 1024
        private const val MAX_DOWNLOAD_BYTES = 2 * 1024 * 1024
        private const val MAX_ENTRY_BYTES = 512 * 1024
    }

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val root: File
        get() = File(context.filesDir, "dashboards").apply { if (!exists()) mkdirs() }

    // ---------------------------------------------------------------- 读取

    /** 随包内置的仪表盘：assets/dashboards 下的 JSON 文件。 */
    fun builtIns(): List<DashboardPack> {
        val names = runCatching { context.assets.list(ASSET_DIR)?.toList() }.getOrNull().orEmpty()
        return names.filter { it.endsWith(".json", ignoreCase = true) }.sorted().mapNotNull { file ->
            runCatching {
                context.assets.open("$ASSET_DIR/$file").bufferedReader().use { it.readText() }
            }.mapCatching { text -> DashboardPackParser.parse(text).getOrThrow() }
                .getOrNull()
                ?.copy(builtIn = true)
        }
    }

    /** 用户安装的包（后装覆盖同名内置包）。 */
    fun installed(): List<DashboardPack> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val f = File(dir, "pack.json")
            if (!f.isFile) return@mapNotNull null
            runCatching { DashboardPackParser.parse(f.readText()).getOrThrow() }.getOrNull()
        }.sortedBy { it.name }
    }

    /** 全部可用包：已安装优先，同 id 覆盖内置。 */
    fun all(): List<DashboardPack> {
        val user = installed()
        val userIds = user.map { it.id }.toSet()
        return user + builtIns().filter { it.id !in userIds }
    }

    fun isUserInstalled(id: String): Boolean = File(root, id).isDirectory

    fun selectedId(): String? = prefs.getString(KEY_SELECTED, null)

    fun select(id: String) {
        prefs.edit().putString(KEY_SELECTED, id).apply()
    }

    /** 当前生效的仪表盘；选择失效时回退到第一个可用包。 */
    fun current(): DashboardPack {
        val list = all()
        return list.firstOrNull { it.id == selectedId() }
            ?: list.firstOrNull()
            ?: FallbackDashboard
    }

    // ---------------------------------------------------------------- 安装

    fun installJson(raw: String): Result<DashboardPack> = runCatching {
        val pack = DashboardPackParser.parse(raw).getOrThrow()
        val dir = File(root, pack.id).apply { mkdirs() }
        File(dir, "pack.json").writeText(raw)
        File(dir, "installed_at").writeText(System.currentTimeMillis().toString())
        select(pack.id)
        pack
    }

    /** 自动识别：zip（.carosdash，PK 头）或纯 JSON 文本。 */
    fun installBytes(bytes: ByteArray): Result<DashboardPack> {
        if (bytes.size > MAX_PACKAGE_BYTES) {
            return Result.failure(IllegalArgumentException("文件过大（上限 ${MAX_PACKAGE_BYTES / 1024 / 1024} MB）"))
        }
        val isZip = bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()
        return if (isZip) installZip(bytes) else installJson(String(bytes, Charsets.UTF_8))
    }

    fun installZip(bytes: ByteArray): Result<DashboardPack> = runCatching {
        var manifest: String? = null
        var total = 0
        var entries = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries++
                require(entries <= 64) { "压缩包条目过多（上限 64），已拒绝" }
                if (entry.isDirectory) continue
                val name = entry.name.substringAfterLast('/').lowercase()
                if (name !in setOf("manifest.json", "dashboard.json", "pack.json")) continue
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8 * 1024)
                while (true) {
                    val n = zip.read(buf)
                    if (n <= 0) break
                    total += n
                    require(total <= MAX_ENTRY_BYTES) { "包内清单过大（上限 ${MAX_ENTRY_BYTES / 1024} KB）" }
                    out.write(buf, 0, n)
                }
                manifest = String(out.toByteArray(), Charsets.UTF_8)
                break
            }
        }
        val text = manifest ?: throw IllegalArgumentException("压缩包里没有 manifest.json")
        installJson(text).getOrThrow()
    }

    fun installFromUri(uri: Uri): Result<DashboardPack> = runCatching {
        val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                require(total <= MAX_PACKAGE_BYTES) { "文件过大（上限 ${MAX_PACKAGE_BYTES / 1024 / 1024} MB）" }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } ?: throw IllegalArgumentException("无法读取所选文件")
        installBytes(bytes).getOrThrow()
    }

    fun uninstall(id: String): Boolean {
        val dir = File(root, id)
        val ok = dir.exists() && dir.deleteRecursively()
        if (ok && selectedId() == id) prefs.edit().remove(KEY_SELECTED).apply()
        return ok
    }

    // ---------------------------------------------------------------- 社区

    fun communitySource(): String =
        prefs.getString(KEY_SOURCE, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_INDEX

    fun setCommunitySource(url: String) {
        val v = url.trim()
        if (v.isEmpty() || v == DEFAULT_INDEX) prefs.edit().remove(KEY_SOURCE).apply()
        else prefs.edit().putString(KEY_SOURCE, v).apply()
    }

    /** 读取社区索引并合并本地安装状态。 */
    suspend fun loadIndex(source: String = communitySource()): Result<List<CommunityEntry>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val text = readText(source, 512 * 1024)
                val rootObj = JSONObject(text)
                require(rootObj.optString("schema", INDEX_SCHEMA) == INDEX_SCHEMA) {
                    "社区源格式不正确：schema 应为 $INDEX_SCHEMA"
                }
                val arr: JSONArray = rootObj.optJSONArray("packs")
                    ?: throw IllegalArgumentException("社区源里没有 packs 列表")
                val installedIds = all().map { it.id }.toSet()
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val id = o.optString("id", "").trim()
                        val url = o.optString("downloadUrl", "").trim()
                        if (id.isEmpty() || url.isEmpty()) continue
                        add(
                            CommunityEntry(
                                id = id,
                                name = o.optString("name", id).take(32),
                                author = o.optString("author", "社区作者").take(24),
                                version = o.optString("version", "1.0.0").take(16),
                                description = o.optString("description", "").take(120),
                                downloadUrl = url,
                                accent = DashboardPackParser.normalizeColor(o.optString("accent"))
                                    ?: "#00E5FF",
                                tags = o.optJSONArray("tags")?.let { tags ->
                                    (0 until tags.length()).mapNotNull { tags.optString(it).ifBlank { null } }.take(4)
                                }.orEmpty(),
                                installed = id in installedIds,
                            )
                        )
                    }
                }
            }
        }

    suspend fun download(entry: CommunityEntry): Result<DashboardPack> = withContext(Dispatchers.IO) {
        runCatching {
            val bytes = readBytes(entry.downloadUrl, MAX_DOWNLOAD_BYTES)
            installBytes(bytes).getOrThrow()
        }
    }

    // ---------------------------------------------------------------- IO

    private fun readText(source: String, limit: Int): String = String(readBytes(source, limit), Charsets.UTF_8)

    private fun readBytes(source: String, limit: Int): ByteArray {
        if (source.startsWith("asset://")) {
            val path = source.removePrefix("asset://").trimStart('/')
            return context.assets.open(path).use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                    require(total <= limit) { "内容过大" }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }
        require(source.startsWith("http://") || source.startsWith("https://")) {
            "只支持 https:// 或 asset:// 源"
        }
        val conn = URL(source).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 8000
            conn.readTimeout = 12000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "CarOS-Dash/1.4")
            conn.setRequestProperty("Accept", "application/json, application/zip, */*")
            val code = conn.responseCode
            require(code in 200..299) { "服务器返回 HTTP $code" }
            conn.inputStream.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                    require(total <= limit) { "下载内容过大" }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}

/** 社区索引中的一个条目（尚未安装）。 */
data class CommunityEntry(
    val id: String,
    val name: String,
    val author: String,
    val version: String,
    val description: String,
    val downloadUrl: String,
    val accent: String,
    val tags: List<String> = emptyList(),
    val installed: Boolean = false,
)
