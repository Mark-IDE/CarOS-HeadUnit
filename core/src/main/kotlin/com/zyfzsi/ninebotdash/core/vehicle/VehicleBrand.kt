// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.vehicle

/**
 * 一个品牌「现在到底能做什么」。
 *
 * 这个字段的作用是防吹牛：九号能读全量遥测是因为它的寄存器表有实测依据；
 * 小牛、雅迪这些品牌的应用层协议没有公开文档，只能靠广播名认出来，
 * 再去试标准 GATT 服务。把它们标成 FULL 就是在骗用户。
 */
enum class BrandSupport(val rawValue: String, val label: String) {
    /** 有实测依据的完整协议栈：车速、功率、电量、里程都能读。 */
    FULL("full", "完整遥测"),

    /** 有部分专用通道（例如极核的 PXC 投屏），但 BLE 侧读不到整车遥测。 */
    PARTIAL("partial", "部分能力"),

    /** 只能认出品牌、建立连接，读数依赖设备是否暴露标准 GATT 服务。 */
    IDENTIFY("identify", "仅识别"),
}

/** 遥测从哪条路来。决定连上之后走哪个客户端。 */
enum class ProtocolFamily(val label: String) {
    /** 九号 BLE 寄存器读（board:register），已有实测寄存器表。 */
    NINEBOT_REGISTER("九号寄存器"),

    /** 极核 PXC / MotoPlay 反向投屏（Wi-Fi），BLE 只负责配对与唤醒。 */
    ZEEHO_PXC("极核 PXC"),

    /** Bluetooth SIG 标准服务：0x180F 电量、0x180A 设备信息、0x1816 车轮转速。 */
    STANDARD_GATT("标准 GATT"),

    /** 厂商私有，协议未公开。只能连接，读不到结构化数据。 */
    VENDOR_LOCKED("厂商私有"),

    /**
     * 外接电机控制器的只读通道：已内置帧格式，能读电流/电压/温度，
     * **不能也不该**写参数（改限流、改弱磁是能让人摔车的事）。
     */
    CONTROLLER_READONLY("控制器只读"),
}

/**
 * 一个整车品牌。
 *
 * [namePatterns] 是**启发式**匹配：各品牌 App 给车机起的 BLE 广播名有自己的习惯前缀，
 * 这些规则来自实际扫描到的设备名分布，不是厂商文档。命中只说明「大概是这个牌子」，
 * 不代表协议能通。改规则时优先保留「前缀 + 分隔符 + 编号」的形状，避免把
 * `YD-ABC123` 这种车牌读成雅迪手机支架。
 */
data class VehicleBrand(
    val id: String,
    val displayName: String,
    val shortName: String,
    /** 品牌印象色，UI 上的小徽标用。 */
    val colorHex: Long,
    val namePatterns: List<Regex>,
    /** 该品牌设备可能广播的服务 UUID（短 UUID 或 128 位全写都可）。 */
    val serviceUuids: List<String> = emptyList(),
    val families: List<ProtocolFamily> = listOf(ProtocolFamily.VENDOR_LOCKED),
    val support: BrandSupport = BrandSupport.IDENTIFY,
    /** 给用户看的一句话，说明为什么是这一档。 */
    val note: String = "",
) {
    /** 默认走哪条通道。 */
    val primaryFamily: ProtocolFamily get() = families.first()
}

/** 匹配结果。confidence 0 表示没认出来。 */
data class BrandMatch(
    val brand: VehicleBrand,
    val confidence: Int,
    val reason: String,
) {
    val recognized: Boolean get() = brand.id != VehicleBrandCatalog.UNKNOWN_ID
}

/**
 * 品牌目录。
 *
 * 只收录**用户点名要的**和默认的九号，不做「支持 200 个品牌」的列表式吹嘘。
 * 每加一个品牌必须同时回答三个问题：广播名长什么样、服务 UUID 有没有公开资料、
 * 连上之后靠什么读数据。答不上第三个就只能是 [BrandSupport.IDENTIFY]。
 */
object VehicleBrandCatalog {

    const val UNKNOWN_ID = "unknown"

    val NINEBOT = VehicleBrand(
        id = "ninebot",
        displayName = "九号 Segway-Ninebot",
        shortName = "九号",
        colorHex = 0xFF00E0D0,
        namePatterns = listOf(
            Regex("""(?i)^(ninebot|segway)([\s\-_]|$)"""),
            Regex("""^[0-9A-Z]{14}$"""),   // 九号广播名就是 14 位车架号
        ),
        serviceUuids = listOf("6E400001-B5A3-F393-E0A9-E50E24DCCA9E"),  // NUS
        families = listOf(ProtocolFamily.NINEBOT_REGISTER, ProtocolFamily.STANDARD_GATT),
        support = BrandSupport.FULL,
        note = "寄存器表有真车实测依据，车速/功率/电量/里程全可读，支持仪表投屏",
    )

    val NIU = VehicleBrand(
        id = "niu",
        displayName = "小牛 NIU",
        shortName = "小牛",
        colorHex = 0xFFE60012,
        namePatterns = listOf(
            Regex("""(?i)^niu([\s\-_]|$)"""),
            Regex("""(?i)^niu[0-9A-Z]{4,}"""),
            Regex("""(?i)^(nqi|uqi|mqi|gova)[\s\-_]"""),
        ),
        families = listOf(ProtocolFamily.STANDARD_GATT, ProtocolFamily.VENDOR_LOCKED),
        support = BrandSupport.IDENTIFY,
        note = "应用层协议未公开，靠广播名识别；读数取决于是否暴露标准 GATT 服务",
    )

    val ZEEHO = VehicleBrand(
        id = "zeeho",
        displayName = "极核 ZEEHO",
        shortName = "极核",
        colorHex = 0xFFFF6A00,
        namePatterns = listOf(
            Regex("""(?i)^zeeho([\s\-_]|$)"""),
            Regex("""(?i)^pxc[\s\-_]"""),
            Regex("""(?i)^ae[0-9]i?([\s\-_]|$)"""),
        ),
        families = listOf(ProtocolFamily.ZEEHO_PXC, ProtocolFamily.STANDARD_GATT),
        support = BrandSupport.PARTIAL,
        note = "已内置 PXC / MotoPlay 投屏协议（走 Wi-Fi 反连），BLE 侧仍读不到整车遥测",
    )

    val AIMA = VehicleBrand(
        id = "aima",
        displayName = "爱玛 AIMA",
        shortName = "爱玛",
        colorHex = 0xFFE6007E,
        namePatterns = listOf(
            Regex("""(?i)^aima([\s\-_]|$)"""),
            Regex("""(?i)^am[\s\-_][0-9A-Z]{3,}"""),
        ),
        families = listOf(ProtocolFamily.STANDARD_GATT, ProtocolFamily.VENDOR_LOCKED),
        support = BrandSupport.IDENTIFY,
        note = "应用层协议未公开，靠广播名识别；读数取决于是否暴露标准 GATT 服务",
    )

    val YADEA = VehicleBrand(
        id = "yadea",
        displayName = "雅迪 Yadea",
        shortName = "雅迪",
        colorHex = 0xFFF5A300,
        namePatterns = listOf(
            Regex("""(?i)^yadea([\s\-_]|$)"""),
            Regex("""(?i)^yd[\s\-_][0-9A-Z]{3,}"""),
        ),
        families = listOf(ProtocolFamily.STANDARD_GATT, ProtocolFamily.VENDOR_LOCKED),
        support = BrandSupport.IDENTIFY,
        note = "应用层协议未公开，靠广播名识别；读数取决于是否暴露标准 GATT 服务",
    )

    val LUYUAN = VehicleBrand(
        id = "luyuan",
        displayName = "绿源 Luyuan",
        shortName = "绿源",
        colorHex = 0xFF00A651,
        namePatterns = listOf(
            Regex("""(?i)^luyuan([\s\-_]|$)"""),
            Regex("""(?i)^ly[\s\-_][0-9A-Z]{3,}"""),
        ),
        families = listOf(ProtocolFamily.STANDARD_GATT, ProtocolFamily.VENDOR_LOCKED),
        support = BrandSupport.IDENTIFY,
        note = "应用层协议未公开，靠广播名识别；读数取决于是否暴露标准 GATT 服务",
    )

    val TAILG = VehicleBrand(
        id = "tailg",
        displayName = "台铃 Tailg",
        shortName = "台铃",
        colorHex = 0xFF005BAC,
        namePatterns = listOf(
            Regex("""(?i)^tailg([\s\-_]|$)"""),
            Regex("""(?i)^tl[\s\-_][0-9A-Z]{3,}"""),
        ),
        families = listOf(ProtocolFamily.STANDARD_GATT, ProtocolFamily.VENDOR_LOCKED),
        support = BrandSupport.IDENTIFY,
        note = "应用层协议未公开，靠广播名识别；读数取决于是否暴露标准 GATT 服务",
    )

    val SHOUQU = VehicleBrand(
        id = "shouqu",
        displayName = "首驱 SHOUQU",
        shortName = "首驱",
        colorHex = 0xFF6C5CE7,
        namePatterns = listOf(
            Regex("""(?i)^shouqu([\s\-_]|$)"""),
            Regex("""(?i)^sq[\s\-_][0-9A-Z]{3,}"""),
        ),
        families = listOf(ProtocolFamily.STANDARD_GATT, ProtocolFamily.VENDOR_LOCKED),
        support = BrandSupport.IDENTIFY,
        note = "应用层协议未公开，靠广播名识别；读数取决于是否暴露标准 GATT 服务",
    )

    val LINGBO_CONTROLLER = VehicleBrand(
        id = "ctrl_lingbo",
        displayName = "凌博控制器 Lingbo",
        shortName = "凌博",
        colorHex = 0xFF2F6BFF,
        namePatterns = listOf(
            Regex("""(?i)^lbmc"""),
            Regex("""(?i)^lb([\s\-_]|\d)"""),
            Regex("""(?i)lingbo"""),
        ),
        serviceUuids = listOf("FFF0"),
        families = listOf(ProtocolFamily.CONTROLLER_READONLY),
        support = BrandSupport.PARTIAL,
        note = "读母线电压/电流、相电流、转速、温度、故障位图；只读，不写任何参数",
    )

    val JIAZHOU_CONTROLLER = VehicleBrand(
        id = "ctrl_jiazhou",
        displayName = "甲胄控制器 JiaZhou",
        shortName = "甲胄",
        colorHex = 0xFFFF6A2F,
        namePatterns = listOf(
            Regex("""(?i)^jz([\s\-_]|\d)"""),
            Regex("""(?i)jiazhou"""),
            Regex("""(?i)^ds1[0-9]([\s\-_]|$)"""),
            Regex("""(?i)^e[23]\d{2}([\s\-_]|max|promax|$)"""),
        ),
        families = listOf(ProtocolFamily.CONTROLLER_READONLY),
        support = BrandSupport.PARTIAL,
        note = "读电压/电流/相电流/转速/温度；缩放未实车标定，界面同时显示原始值",
    )

    val UNKNOWN = VehicleBrand(
        id = UNKNOWN_ID,
        displayName = "未识别设备",
        shortName = "未知",
        colorHex = 0xFF6B7684,
        namePatterns = emptyList(),
        families = listOf(ProtocolFamily.STANDARD_GATT),
        support = BrandSupport.IDENTIFY,
        note = "不是已知品牌；仍可尝试标准 GATT 读取电量与设备信息",
    )

    /** 顺序即匹配优先级：九号在最前，避免它的 14 位 SN 被别的前缀规则吃掉。 */
    val ALL: List<VehicleBrand> = listOf(
        NINEBOT, NIU, ZEEHO, AIMA, YADEA, LUYUAN, TAILG, SHOUQU,
        LINGBO_CONTROLLER, JIAZHOU_CONTROLLER,
    )

    /** 控制器品牌：设备列表里点它走只读读数页，不走配对/探测。 */
    val CONTROLLERS: List<VehicleBrand> = listOf(LINGBO_CONTROLLER, JIAZHOU_CONTROLLER)

    fun isController(id: String?): Boolean = CONTROLLERS.any { it.id == id }

    fun byId(id: String?): VehicleBrand = ALL.firstOrNull { it.id == id } ?: UNKNOWN

    /** 界面「支持品牌」列表用；不含 UNKNOWN。 */
    val supported: List<VehicleBrand> get() = ALL
}

/**
 * 广播名 + 服务 UUID → 品牌。
 *
 * 只做纯判断，不碰 Android：这样匹配规则能在 JVM 单测里穷举，
 * 不用真车也能验证「换个名字会不会认错」。
 */
object BrandMatcher {

    /** 标准 GATT 里与车辆强相关的服务：电量、车轮转速、设备信息。 */
    private val STANDARD_VEHICLE_UUIDS = setOf(
        "180F", "1816", "180A", "1818"
    )

    fun match(
        name: String,
        serviceUuids: List<String> = emptyList(),
        manufacturerIds: List<Int> = emptyList(),
        ninebotEvidence: Boolean = false,
    ): BrandMatch {
        val trimmed = name.trim()
        val normalizedUuids = serviceUuids.map { normalizeUuid(it) }

        // 九号有硬证据（解析出广播包 / 14 位 SN / NUS 服务）时直接定案，
        // 不让后面的前缀规则抢走——九号的广播名就是一个裸 SN。
        if (ninebotEvidence) {
            return BrandMatch(VehicleBrandCatalog.NINEBOT, 100, "九号广播特征")
        }
        if (normalizedUuids.any { it == normalizeUuid("6E400001-B5A3-F393-E0A9-E50E24DCCA9E") }) {
            return BrandMatch(VehicleBrandCatalog.NINEBOT, 95, "广播 NUS 服务")
        }

        if (trimmed.isNotEmpty()) {
            for (brand in VehicleBrandCatalog.ALL) {
                if (brand.namePatterns.any { it.containsMatchIn(trimmed) }) {
                    return BrandMatch(brand, 80, "广播名匹配 ${brand.shortName}")
                }
            }
        }

        val standard = normalizedUuids.filter { shortUuid(it) in STANDARD_VEHICLE_UUIDS }
        if (standard.isNotEmpty()) {
            return BrandMatch(
                VehicleBrandCatalog.UNKNOWN, 45,
                "暴露标准服务 ${standard.joinToString { shortUuid(it) }}",
            )
        }

        return BrandMatch(VehicleBrandCatalog.UNKNOWN, 0, "无匹配特征")
    }

    /**
     * 是否值得显示在列表里。
     *
     * 扫描会带回耳机、手环、邻居的电视。整车品牌命中、九号证据、
     * 或暴露了标准车辆服务，三者占一条才显示。
     */
    fun isWorthShowing(match: BrandMatch): Boolean = when {
        match.recognized -> true
        match.confidence >= 45 -> true
        else -> false
    }

    /** 把 128 位 UUID 压成 8 位短写，方便比对；短 UUID 原样返回大写。 */
    fun shortUuid(uuid: String): String {
        val n = normalizeUuid(uuid)
        return if (n.length == 32 && n.startsWith("0000") && n.endsWith("00001000800000805F9B34FB")) {
            n.substring(4, 8)
        } else {
            n
        }
    }

    private const val BASE_SUFFIX = "00001000800000805F9B34FB"

    /** 统一成 32 位大写无连字符形式，短 UUID 补成 128 位。 */
    fun normalizeUuid(uuid: String): String {
        val hex = uuid.replace("-", "").uppercase()
        return when (hex.length) {
            4 -> "0000$hex$BASE_SUFFIX"
            8 -> "$hex$BASE_SUFFIX"
            else -> hex
        }
    }
}
