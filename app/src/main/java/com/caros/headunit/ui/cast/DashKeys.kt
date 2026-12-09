package com.caros.headunit.ui.cast

/**
 * 一个待试的口令。
 *
 * [note] 不是给用户看的装饰，是**排错线索**：命中哪个能反推车机固件用的是哪套命名规则，
 * 下次换车就能直接猜。
 */
data class KeyCandidate(val value: String, val note: String)

/**
 * 车机热点口令候选表。
 *
 * 这里做的不是「破解」——WPA2 是 8 位以上随机串的话，手机上按次试连根本试不完
 * （系统还限流），任何宣称能「爆破」Wi-Fi 密码的手机 App 都是骗人的。
 *
 * 真正有用的是另一件事：**厂商默认值**。九号车机热点出厂是固定口令，
 * 社区与售后口径里最一致的就是 `12345678`，且大量固件默认从不改。
 * 所以这里按「出厂值 → 通用弱口令 → SN / MAC 派生」的顺序排一张短表，
 * 逐个试连，命中即停。通常第一个就中。
 *
 * 只对**用户自己扫描到的、自己车上的**热点使用。
 */
object DashKeys {

    /** 九号车机热点出厂值。放在第一位，因为绝大多数车根本没改过。 */
    const val FACTORY_DEFAULT = "12345678"

    private val BUILTIN: List<KeyCandidate> = listOf(
        KeyCandidate(FACTORY_DEFAULT, "出厂默认"),
        KeyCandidate("88888888", "全 8"),
        KeyCandidate("00000000", "全 0"),
        KeyCandidate("11111111", "全 1"),
        KeyCandidate("66666666", "全 6"),
        KeyCandidate("123456789", "顺延 9 位"),
        KeyCandidate("1234567890", "顺延 10 位"),
        KeyCandidate("ninebot123", "品牌+数字"),
        KeyCandidate("Ninebot123", "品牌+数字·大写"),
        KeyCandidate("ninebot1234", "品牌+数字·长"),
        KeyCandidate("segway1234", "Segway+数字"),
        KeyCandidate("12345678a", "默认值+字母"),
    )

    /**
     * 生成候选表。
     *
     * [serial] 是车架号（BLE 凭据里的 SN），[mac] 是车机蓝牙 MAC。
     * 两者都允许为空——只试通用弱口令也是有意义的，因为出厂值跟 SN 无关。
     * [extra] 是用户手填的，排最前：他自己知道的比他以为的多。
     */
    fun build(
        serial: String? = null,
        mac: String? = null,
        extra: List<String> = emptyList(),
    ): List<KeyCandidate> {
        val out = ArrayList<KeyCandidate>(24)

        // WPA2 只接受 8..63 个可打印 ASCII，越界的直接丢掉，不然会白等一个超时
        fun add(value: String?, note: String) {
            val s = value?.trim().orEmpty()
            if (s.length !in 8..63) return
            if (s.any { it.code !in 33..126 }) return
            if (out.any { it.value == s }) return
            out += KeyCandidate(s, note)
        }

        extra.forEach { add(it, "手动填写") }
        BUILTIN.forEach { add(it.value, it.note) }

        val sn = serial.orEmpty().uppercase().filter { it.isLetterOrDigit() }
        if (sn.length >= 8) {
            add(sn.takeLast(8), "SN 后 8 位")
            add(sn.takeLast(8).lowercase(), "SN 后 8 位·小写")
            add(sn.takeLast(6) + "00", "SN 后 6 位+00")
            add(sn.takeLast(4) + sn.takeLast(4), "SN 后 4 位×2")
            add(sn.takeLast(4) + "0000", "SN 后 4 位+0000")
            add(sn.take(8), "SN 前 8 位")
        }
        // 车架号里常有一段连续数字，比截取整串更像"密码"
        Regex("[0-9]{8,}")
            .findAll(sn)
            .maxByOrNull { it.value.length }
            ?.let { m ->
                add(m.value.takeLast(8), "SN 数字段后 8 位")
                add(m.value.take(8), "SN 数字段前 8 位")
            }

        val hex = mac.orEmpty().filter { it.isLetterOrDigit() }
        if (hex.length >= 8) {
            add(hex.takeLast(8).lowercase(), "MAC 后 8 位")
            add(hex.takeLast(8).uppercase(), "MAC 后 8 位·大写")
        }

        return out
    }
}
