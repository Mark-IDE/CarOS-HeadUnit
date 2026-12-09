package com.caros.headunit.data.dashboard

import com.caros.headunit.data.VehicleTelemetry
import org.json.JSONObject

/**
 * CarOS 声明式仪表盘包。
 *
 * 一个包 = 一段 JSON：主题色 + 栅格 + 控件列表。
 * **包内没有任何可执行代码**，因此安装社区包不存在代码执行风险，
 * 最多只会显示成你不喜欢的样子（删掉即可）。
 */

data class DashboardTheme(
    val background: String = "#080B12",
    val card: String = "#111725",
    val accent: String = "#00E5FF",
    val text: String = "#EAF2FF",
    val muted: String = "#8FA3BF",
)

enum class DashWidgetType(val key: String) {
    SPEED("speed"),
    METRIC("metric"),
    BAR("bar"),
    RING("ring"),
    TEXT("text"),
    CLOCK("clock"),
    STATUS("status");

    companion object {
        fun of(raw: String?): DashWidgetType? =
            entries.firstOrNull { it.key == raw?.trim()?.lowercase() }
    }
}

data class DashWidget(
    val type: DashWidgetType,
    val x: Int = 0,
    val y: Int = 0,
    val w: Int = 1,
    val h: Int = 1,
    /** metric/bar/ring 绑定的遥测字段，见 [DashFields]。 */
    val field: String? = null,
    val label: String? = null,
    val unit: String? = null,
    val text: String? = null,
    /** 量表上限；ring/bar/speed 用。 */
    val max: Double? = null,
    /** speed 的样式：ring / plain / arc。 */
    val style: String? = null,
    val accent: String? = null,
    /** text/clock 的对齐：left / center / right。 */
    val align: String? = null,
    /** 是否绘制卡片底；false 时透明。 */
    val card: Boolean = true,
)

data class DashboardPack(
    val id: String,
    val name: String,
    val author: String = "社区作者",
    val version: String = "1.0.0",
    val description: String = "",
    val theme: DashboardTheme = DashboardTheme(),
    val cols: Int = 12,
    val rows: Int = 6,
    val widgets: List<DashWidget> = emptyList(),
    val builtIn: Boolean = false,
) {
    val summary: String
        get() = listOf(author, "v$version", "${widgets.size} 个组件").joinToString(" · ")
}

/** 仪表盘可引用的遥测字段；与 [VehicleTelemetry] 一一对应。 */
object DashFields {
    data class Def(val key: String, val label: String, val unit: String, val digits: Int, val max: Double)

    val all: List<Def> = listOf(
        Def("speed", "车速", "km/h", 0, 60.0),
        Def("battery", "电量", "%", 0, 100.0),
        Def("range", "续航", "km", 0, 120.0),
        Def("power", "功率", "W", 0, 2000.0),
        Def("voltage", "电压", "V", 1, 80.0),
        Def("odometer", "总里程", "km", 1, 10000.0),
        Def("trip", "单次里程", "km", 2, 100.0),
        Def("rpm", "电机转速", "rpm", 0, 6000.0),
        Def("motorTemp", "电机温度", "°C", 0, 120.0),
        Def("frontTire", "前胎压", "bar", 1, 4.0),
        Def("rearTire", "后胎压", "bar", 1, 4.0),
        Def("frontTireTemp", "前胎温", "°C", 0, 100.0),
        Def("rearTireTemp", "后胎温", "°C", 0, 100.0),
        Def("runTime", "骑行时长", "min", 0, 600.0),
    )

    private val map = all.associateBy { it.key }

    fun of(key: String?): Def? = map[key?.trim()?.lowercase() ?: ""]

    fun valueOf(key: String, t: VehicleTelemetry): Double = when (key.lowercase()) {
        "speed" -> t.speedKmh
        "battery" -> t.batteryPercent.toDouble()
        "range" -> t.rangeKm
        "power" -> t.powerWatts.toDouble()
        "voltage" -> t.batteryVoltage
        "odometer" -> t.odometerKm
        "trip" -> t.tripDistanceKm
        "rpm" -> t.motorRpm.toDouble()
        "motorTemp" -> t.motorTempC.toDouble()
        "frontTire" -> t.frontTireBar
        "rearTire" -> t.rearTireBar
        "frontTireTemp" -> t.frontTireTempC.toDouble()
        "rearTireTemp" -> t.rearTireTempC.toDouble()
        "runTime" -> t.runningTimeSec / 60.0
        else -> 0.0
    }

    fun format(def: Def, value: Double): String = "%.${def.digits}f".format(value)
}

object DashboardPackParser {

    const val SCHEMA = "caros.dashboard"
    const val SCHEMA_VERSION = 1
    const val MAX_JSON_BYTES = 512 * 1024
    const val MAX_WIDGETS = 48

    private val ID_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$")
    private val COLOR_RE = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    fun normalizeColor(raw: String?): String? =
        raw?.trim()?.takeIf { COLOR_RE.matches(it) }?.uppercase()

    /**
     * 解析并校验一个仪表盘包。
     *
     * 校验失败会抛出带中文说明的异常；非法组件（未知类型 / 未知字段）
     * 会被丢弃而不是让整包失效——社区包容错优先。
     */
    fun parse(raw: String): Result<DashboardPack> = runCatching {
        require(raw.toByteArray(Charsets.UTF_8).size <= MAX_JSON_BYTES) {
            "仪表盘包过大（上限 ${MAX_JSON_BYTES / 1024} KB）"
        }
        val root = JSONObject(raw)
        val schema = root.optString("schema", "")
        require(schema == SCHEMA) { "不是 CarOS 仪表盘包（schema=\"$schema\"）" }
        val schemaVersion = root.optInt("schemaVersion", 1)
        require(schemaVersion <= SCHEMA_VERSION) {
            "包格式版本 $schemaVersion 高于本机支持的 $SCHEMA_VERSION，请先升级 CarOS"
        }

        val id = root.optString("id", "").trim()
        require(ID_RE.matches(id)) { "包 id 不合法：只允许字母数字与 . _ -，长度 2-64" }
        val name = root.optString("name", "").trim()
        require(name.isNotEmpty()) { "包缺少名称 name" }
        require(name.length <= 32) { "包名称过长（上限 32 字）" }

        val themeObj = root.optJSONObject("theme") ?: JSONObject()
        val theme = DashboardTheme(
            background = normalizeColor(themeObj.optString("bg")) ?: DashboardTheme().background,
            card = normalizeColor(themeObj.optString("card")) ?: DashboardTheme().card,
            accent = normalizeColor(themeObj.optString("accent")) ?: DashboardTheme().accent,
            text = normalizeColor(themeObj.optString("text")) ?: DashboardTheme().text,
            muted = normalizeColor(themeObj.optString("muted")) ?: DashboardTheme().muted,
        )

        val grid = root.optJSONObject("grid") ?: JSONObject()
        val cols = grid.optInt("cols", 12).coerceIn(4, 24)
        val rows = grid.optInt("rows", 6).coerceIn(3, 16)

        val arr = root.optJSONArray("widgets")
            ?: throw IllegalArgumentException("包内没有 widgets 组件列表")
        require(arr.length() in 1..MAX_WIDGETS) { "组件数量需在 1-$MAX_WIDGETS 之间" }

        val widgets = buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = DashWidgetType.of(o.optString("type")) ?: continue
                var x = o.optInt("x", 0)
                var y = o.optInt("y", 0)
                if (x !in 0 until cols || y !in 0 until rows) continue
                val w = o.optInt("w", 1).coerceIn(1, cols - x)
                val h = o.optInt("h", 1).coerceIn(1, rows - y)
                val field = o.optString("field", "").trim().ifEmpty {
                    if (type == DashWidgetType.SPEED) "speed" else ""
                }
                if (type == DashWidgetType.METRIC || type == DashWidgetType.BAR || type == DashWidgetType.RING) {
                    if (DashFields.of(field) == null) continue
                }
                val max = if (o.has("max")) o.optDouble("max", 0.0).takeIf { it > 0.0 } else null
                add(
                    DashWidget(
                        type = type,
                        x = x,
                        y = y,
                        w = w,
                        h = h,
                        field = field.ifEmpty { null },
                        label = o.optString("label", "").ifBlank { null },
                        unit = o.optString("unit", "").ifBlank { null },
                        text = o.optString("text", "").ifBlank { null },
                        max = max,
                        style = o.optString("style", "").ifBlank { null },
                        accent = normalizeColor(o.optString("accent")),
                        align = o.optString("align", "").ifBlank { null },
                        card = o.optBoolean("card", true),
                    )
                )
            }
        }
        require(widgets.isNotEmpty()) { "组件全部无效，请检查 type / field 是否受支持" }

        DashboardPack(
            id = id,
            name = name,
            author = root.optString("author", "社区作者").ifBlank { "社区作者" }.take(24),
            version = root.optString("version", "1.0.0").ifBlank { "1.0.0" }.take(16),
            description = root.optString("description", "").take(120),
            theme = theme,
            cols = cols,
            rows = rows,
            widgets = widgets,
        )
    }
}

/** 内置兜底盘：任何包都加载失败时也不会出现空白页。 */
val FallbackDashboard = DashboardPack(
    id = "caros.fallback",
    name = "安全模式",
    author = "CarOS",
    version = "1.0.0",
    description = "仪表盘包加载失败时的兜底布局",
    cols = 12,
    rows = 6,
    widgets = listOf(
        DashWidget(DashWidgetType.SPEED, 0, 0, 5, 4, field = "speed", style = "ring", label = "车速"),
        DashWidget(DashWidgetType.METRIC, 5, 0, 3, 2, field = "battery", label = "电量"),
        DashWidget(DashWidgetType.METRIC, 8, 0, 4, 2, field = "range", label = "续航"),
        DashWidget(DashWidgetType.BAR, 5, 2, 7, 1, field = "battery", label = "电量"),
        DashWidget(DashWidgetType.METRIC, 0, 4, 4, 2, field = "trip", label = "单次里程"),
        DashWidget(DashWidgetType.CLOCK, 4, 4, 4, 2),
        DashWidget(DashWidgetType.STATUS, 8, 4, 4, 2),
        DashWidget(DashWidgetType.METRIC, 5, 3, 3, 1, field = "power", label = "功率"),
        DashWidget(DashWidgetType.METRIC, 8, 3, 4, 1, field = "voltage", label = "电压"),
    ),
    builtIn = true,
)
