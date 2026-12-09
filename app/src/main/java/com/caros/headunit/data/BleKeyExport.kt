package com.caros.headunit.data

import com.zyfzsi.ninebotdash.core.ble.NinebotBLECredentials
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 已保存凭证的可展示摘要，供设置页显示「这是哪台车的钥匙」。 */
data class CredentialInfo(
    val sn: String,
    val protocolName: String,
    val deviceHint: String?,
)

/** 一次导出的结果：建议文件名 + 待写入的 JSON 文本。 */
data class BleKeyExportPayload(
    val fileName: String,
    val json: String,
)

/**
 * 蓝牙配对密钥的导出格式。
 *
 * 导出内容为**明文** `bleKeyHex`（这是车辆 BLE 认证所必需的原始密钥，
 * 加密只保护本机静态存储，导出时必须还原为明文才能在其他设备使用）。
 * 因此调用方需向用户明示风险，且绝不能把结果写进日志。
 *
 * JSON 带 `schema` / `version`，为将来「从文件恢复」预留解析入口。
 */
object BleKeyExport {

    const val SCHEMA = "caros.ble-key"
    const val VERSION = 1

    private const val NOTICE =
        "本文件含明文蓝牙配对密钥，请仅保存于可信设备。泄露后他人可连接该车辆并读取其数据。"

    fun build(
        credentials: NinebotBLECredentials,
        appName: String,
        appVersion: String,
        appPackage: String,
        now: Long = System.currentTimeMillis(),
    ): BleKeyExportPayload {
        val payload = JSONObject().apply {
            put("schema", SCHEMA)
            put("version", VERSION)
            put("exportedAt", isoTime(now))
            put("exportedAtEpochSec", now / 1000L)
            put("app", JSONObject().apply {
                put("name", appName)
                put("version", appVersion)
                put("package", appPackage)
            })
            put("notice", NOTICE)
            put("credentials", JSONObject().apply {
                put("sn", credentials.sn)
                put("bleKeyHex", credentials.bleKeyHex)
                put("protocolKind", credentials.protocolKind.rawValue)
                put("protocolName", credentials.protocolKind.displayName)
                credentials.preferredDeviceAddress?.let { put("preferredDeviceAddress", it) }
                credentials.preferredDeviceName?.let { put("preferredDeviceName", it) }
                credentials.advertisedSNLength?.let { put("advertisedSNLength", it) }
                credentials.issuedAtEpochSec?.let { put("issuedAtEpochSec", it) }
                credentials.validityDurationRaw?.let { put("validityDurationRaw", it) }
                credentials.refreshWindowMinutes?.let { put("refreshWindowMinutes", it) }
            })
        }
        return BleKeyExportPayload(
            fileName = fileNameFor(credentials.sn, now),
            json = payload.toString(2),
        )
    }

    /** `CarOS-BLE-<SN>-yyyyMMdd-HHmmss.json`，SN 仅保留字母数字，避免非法路径字符。 */
    fun fileNameFor(sn: String, now: Long = System.currentTimeMillis()): String {
        val safeSn = sn.filter { it.isLetterOrDigit() }.ifEmpty { "unknown" }.take(32)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        return "CarOS-BLE-$safeSn-$stamp.json"
    }

    private fun isoTime(now: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date(now))
}
