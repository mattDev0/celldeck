package dev.mattdev0.celldeck.net

import dev.mattdev0.celldeck.crypto.Base64Codec
import dev.mattdev0.celldeck.model.DeviceHardwareInfo
import dev.mattdev0.celldeck.model.NeighbourCell
import dev.mattdev0.celldeck.model.RadioMetrics
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProbeResult
import dev.mattdev0.celldeck.model.WifiBandConfig
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class Cmd205Data(
    val networkType: String,
    val operatorName: String,
    val signalLevel: Int,
    val lte: RadioMetrics,
    val nr: RadioMetrics,
    val flowDlMb: Double?,
    val flowUlMb: Double?,
    val monthlyTotalMb: Double?,
    val onlineDuration: String,
    val onlineTime: String,
)

data class DhcpClientRecord(
    val mac: String,
    val ip: String,
    val hostname: String,
    val iface: String,
)

data class WifiClientRecord(
    val mac: String,
    val rssiDbm: Int?,
    val txRateMbps: Int?,
    val rxRateMbps: Int?,
    val ssid: String,
)

data class Cmd402Data(
    val lanIp: String,
    val wanIp: String,
    val ssid24: String,
    val ssid5: String,
    val wifi24Enabled: Boolean,
    val wifi5Enabled: Boolean,
    val dhcpClients: List<DhcpClientRecord>,
    val uptimeSeconds: Long,
    val fakeVersion: String,
    val hwVersion: String,
    val imei: String,
    val imsi: String,
    val deviceSn: String,
)

data class Cmd207Data(
    val uptimeSeconds: Long,
    val cpuPercent: Double?,
    val memoryTotalKb: Long?,
    val memoryFreeKb: Long?,
    val temperatureC: Int?,
    val hardwareInfo: DeviceHardwareInfo,
)

data class Cmd18Data(
    val rxBytes: Long?,
    val txBytes: Long?,
    val uptimeSeconds: Long,
)

object ZltProtocol {

    fun endpointUrl(host: String): String {
        val clean = host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
        return "http://$clean/cgi-bin/http.cgi"
    }

    fun buildRequest(
        cmd: Int,
        method: String,
        sessionId: String,
        token: String? = null,
        subcmd: Int? = null,
        extra: Map<String, JsonElement> = emptyMap(),
        /** The command's UUID on firmware that names commands that way; replaces the number in `cmd`. */
        commandId: String? = null,
    ): String {
        val obj = buildJsonObject {
            if (commandId != null) put("cmd", commandId) else put("cmd", cmd)
            put("method", method)
            put("sessionId", sessionId)
            if (token != null) put("token", token)
            if (subcmd != null) put("subcmd", subcmd)
            extra.forEach { (k, v) -> put(k, v) }
        }
        return obj.toString()
    }

    /** Shown when the app knows no way to send a command on this router's firmware. */
    const val UNSUPPORTED_ON_FIRMWARE = "Not supported on this router's firmware yet"

    /** The answer for a command this firmware has no known ID for, built without contacting the router. */
    fun unsupportedResponse(cmd: Int): JsonObject = buildJsonObject {
        put("cmd", cmd)
        put("success", false)
        put("message", UNSUPPORTED_ON_FIRMWARE)
    }

    fun isLimitedAccess(obj: JsonObject): Boolean {
        val success = obj.boolOrNull("success")
        val msg = obj.str("message").uppercase()
        return success == false && ("LIMITED_ACCESS" in msg || "NO_PERMISSION" in msg)
    }

    fun isNoAuth(obj: JsonObject): Boolean {
        val success = obj.boolOrNull("success")
        val msg = obj.str("message").uppercase()
        val auth = obj.str("AUTH").uppercase()
        return (success == false && ("NO_AUTH" in msg || "TIMEOUT" in msg || "NOT_LOGIN" in msg)) ||
            auth == "NO_AUTH"
    }

    fun isSuccessOk(obj: JsonObject): Boolean {
        val success = obj.boolOrNull("success") ?: true
        val msg = obj.str("message")
        return success && (msg.isEmpty() || msg == "0" || msg.equals("ok", ignoreCase = true))
    }

    fun parseProbeResult(host: String, cmd80: JsonObject, cmd113: JsonObject?): RouterProbeResult {
        val boardType = cmd80.str("board_type").ifBlank { cmd113?.str("board_type").orEmpty() }
        val realDevice = cmd80.str("real_device").ifBlank { cmd80.str("REAL_DEVICE_5G") }
        val iduModel = cmd80.str("idu_dev_type").ifBlank { cmd113?.str("idu_dev_type").orEmpty() }
        val model = RouterModel.detect(boardType, realDevice, cmd80.str("REAL_DEVICE_5G"))

        val plmn = cmd80.str("PLMN").ifBlank { cmd80.str("lock_operator_list") }
        val logo = cmd80.str("web_logo_path")
        val rawOp = cmd113?.str("network_operator").orEmpty()
        val operatorName = resolveOperator(rawOp, plmn, logo)

        val simStatus = cmd113?.str("sim_status").orEmpty().ifBlank { cmd80.str("sim_status") }

        return RouterProbeResult(
            host = host,
            boardType = boardType.ifBlank { model.displayName },
            iduModel = iduModel,
            model = model,
            operatorName = operatorName,
            plmn = plmn,
            networkType = cmd113?.str("network_type_str").orEmpty(),
            signalLevel = cmd113?.intOrNull("signal_lvl") ?: 0,
            firmwareVersion = cmd113?.str("fake_version").orEmpty()
                .ifBlank { cmd80.str("displayedVersion") }
                .ifBlank { cmd80.str("version") },
            deviceSn = cmd80.str("device_sn"),
            webLogoPath = logo,
            simPresent = simStatus != "0",
            dataSwitchOn = cmd113?.str("data_switch") == "1",
        )
    }

    fun resolveOperator(rawOperator: String, plmn: String, webLogoPath: String): String {
        if (rawOperator.isNotBlank()) return rawOperator
        return when {
            plmn == "62130" || "mtn" in webLogoPath.lowercase() -> "MTN-NG"
            plmn == "62120" || "airtel" in webLogoPath.lowercase() -> "Airtel-NG"
            plmn.isNotBlank() -> "PLMN $plmn"
            else -> ""
        }
    }

    fun parseCmd205(obj: JsonObject): Cmd205Data {
        val lte = RadioMetrics(
            band = formatBands(obj.str("currentband"), prefix = "B"),
            bandwidthMhz = obj.str("bandwidth"),
            rsrpDbm = obj.intOrNull("RSRP"),
            rsrqDb = obj.intOrNull("RSRQ"),
            sinrDb = obj.intOrNull("SINR"),
            rssiDbm = obj.intOrNull("RSSI"),
            pci = obj.str("PCI"),
            earfcnOrArfcn = obj.str("FREQ"),
            enbId = obj.str("ENODEBID"),
            cellId = obj.str("CELL_ID"),
            cqi = obj.str("CQI"),
            dlMcs = obj.str("dl_mcs"),
            ulMcs = obj.str("ul_mcs"),
            dlQam = obj.str("max_dl_qam"),
            ulQam = obj.str("max_ul_qam"),
            rank = obj.str("rank_4g"),
            bler = obj.str("bler_4g"),
            mimo = obj.str("mimo_status"),
        )
        val nr = RadioMetrics(
            band = formatBands(obj.str("currentband_5g"), prefix = "n"),
            bandwidthMhz = obj.str("bandwidth_5g"),
            rsrpDbm = obj.intOrNull("RSRP_5G"),
            rsrqDb = obj.intOrNull("RSRQ_5G"),
            sinrDb = obj.intOrNull("SINR_5G"),
            rssiDbm = obj.intOrNull("RSSI_5G"),
            pci = obj.str("PCI_5G"),
            earfcnOrArfcn = obj.str("FREQ_5G"),
            cqi = obj.str("CQI_5G"),
            dlMcs = obj.str("dl_mcs_5g"),
            ulMcs = obj.str("ul_mcs_5g"),
            dlQam = obj.str("max_dl_qam_5g"),
            ulQam = obj.str("max_ul_qam_5g"),
            rank = obj.str("rank_5g"),
            bler = obj.str("bler_5g"),
            mimo = obj.str("mimo_status"),
        )
        return Cmd205Data(
            networkType = obj.str("network_type_str"),
            operatorName = obj.str("network_operator"),
            signalLevel = obj.intOrNull("signal_lvl") ?: 0,
            lte = lte,
            nr = nr,
            flowDlMb = obj.doubleOrNull("flow_dl"),
            flowUlMb = obj.doubleOrNull("flow_ul"),
            monthlyTotalMb = obj.doubleOrNull("mon_total_flow"),
            onlineDuration = formatOnlineDuration(obj.str("onlineDuration")),
            onlineTime = obj.str("onlineTime"),
        )
    }

    fun parseCmd402(obj: JsonObject): Cmd402Data {
        val dhcpArray = obj["dhcp_list_info"] as? JsonArray ?: JsonArray(emptyList())
        val clients = dhcpArray.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            val mac = item.str("mac")
            if (mac.isBlank()) return@mapNotNull null
            DhcpClientRecord(
                mac = mac,
                ip = item.str("ip"),
                hostname = item.str("hostname"),
                iface = item.str("interface"),
            )
        }
        return Cmd402Data(
            lanIp = obj.str("lanIp"),
            wanIp = obj.str("wan_ip"),
            ssid24 = obj.str("ssid24"),
            ssid5 = obj.str("ssid58"),
            wifi24Enabled = obj.str("wifi24gSwitch") == "1",
            wifi5Enabled = obj.str("wifi58gSwitch") == "1",
            dhcpClients = clients,
            uptimeSeconds = obj.longOrNull("uptime") ?: 0L,
            fakeVersion = obj.str("fake_version"),
            hwVersion = obj.str("hwversion"),
            imei = obj.str("module_imei"),
            imsi = obj.str("IMSI"),
            deviceSn = obj.str("device_sn"),
        )
    }

    fun parseCmd207(obj: JsonObject): Cmd207Data {
        val memRaw = obj.str("memory")
        val memParts = memRaw.split(",").map { part ->
            part.trim().replace("kB", "", ignoreCase = true).trim().toLongOrNull()
        }
        val totalKb = memParts.getOrNull(0)
        val freeKb = obj.str("memoryFree")
            .replace("kB", "", ignoreCase = true)
            .trim()
            .toLongOrNull()
            ?: memParts.getOrNull(1)

        return Cmd207Data(
            uptimeSeconds = obj.longOrNull("uptime") ?: 0L,
            cpuPercent = obj.doubleOrNull("cpu_usage"),
            memoryTotalKb = totalKb,
            memoryFreeKb = freeKb,
            temperatureC = obj.intOrNull("device_temperature"),
            hardwareInfo = DeviceHardwareInfo(
                boardType = obj.str("board_type").ifBlank { obj.str("real_device") },
                iduModel = obj.str("idu_dev_type"),
                firmwareVersion = obj.str("real_fwversion")
                    .ifBlank { obj.str("fake_version") }
                    .ifBlank { obj.str("version") },
                hardwareVersion = obj.str("hwversion"),
                iduFirmwareVersion = obj.str("idu_firmware_version"),
                iduHardwareVersion = obj.str("idu_hardware_version"),
                moduleType = obj.str("module_type"),
                imei = obj.str("module_imei"),
                imsi = obj.str("IMSI"),
                iccid = obj.str("ICCID"),
                eid = obj.str("eid").ifBlank { obj.str("EID") },
                simSlot = obj.str("sim_slot"),
                deviceSn = obj.str("device_sn"),
                linkSpeedMbps = obj.str("negotiatton_speed").ifBlank { obj.str("eth_negotiation_rate") },
            ),
        )
    }

    fun parseCmd18(obj: JsonObject): Cmd18Data {
        val rx = obj.longOrNull("rxBytes") ?: obj.longOrNull("wanRxBytes") ?: obj.longOrNull("wan_rx_bytes")
        val tx = obj.longOrNull("txBytes") ?: obj.longOrNull("wanTxBytes") ?: obj.longOrNull("wan_tx_bytes")
        return Cmd18Data(
            rxBytes = rx?.takeIf { it >= 0 },
            txBytes = tx?.takeIf { it >= 0 },
            uptimeSeconds = obj.longOrNull("uptime") ?: 0L,
        )
    }

    fun parseWifiClients(obj: JsonObject, arrayKey: String): List<WifiClientRecord> {
        val arr = obj[arrayKey] as? JsonArray ?: return emptyList()
        return arr.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val mac = item.str("mac")
            if (mac.isBlank()) return@mapNotNull null
            WifiClientRecord(
                mac = mac,
                rssiDbm = item.intOrNull("rssi"),
                txRateMbps = item.intOrNull("txrate"),
                rxRateMbps = item.intOrNull("rxrate"),
                ssid = item.str("ssid"),
            )
        }
    }

    fun parseCmd342(obj: JsonObject): List<NeighbourCell> {
        val result = mutableListOf<NeighbourCell>()
        val pcids4g = obj.str("pcid_4g").splitCsv()
        val rsrps4g = obj.str("rsrp_4g").splitCsv()
        val earfcns4g = obj.str("earfcn_4g").splitCsv()
        val count4g = maxOf(pcids4g.size, rsrps4g.size, earfcns4g.size)
        for (i in 0 until count4g) {
            val pci = pcids4g.getOrNull(i).orEmpty()
            val rsrp = rsrps4g.getOrNull(i)?.toIntOrNull()
            val freq = earfcns4g.getOrNull(i).orEmpty()
            if (pci.isNotBlank() || freq.isNotBlank()) {
                result += NeighbourCell(rat = "4G LTE", pci = pci, rsrpDbm = rsrp, frequency = freq)
            }
        }

        val pcids5g = obj.str("pcid_5g").splitCsv()
        val rsrps5g = obj.str("rsrp_5g").splitCsv()
        val earfcns5g = obj.str("earfcn_5g").splitCsv()
        val count5g = maxOf(pcids5g.size, rsrps5g.size, earfcns5g.size)
        for (i in 0 until count5g) {
            val pci = pcids5g.getOrNull(i).orEmpty()
            val rsrp = rsrps5g.getOrNull(i)?.toIntOrNull()
            val freq = earfcns5g.getOrNull(i).orEmpty()
            if (pci.isNotBlank() || freq.isNotBlank()) {
                result += NeighbourCell(rat = "5G NR", pci = pci, rsrpDbm = rsrp, frequency = freq)
            }
        }
        return result
    }

    fun parseCmd1004(obj: JsonObject): List<NeighbourCell> =
        parseNeighbourRows(obj.str("lte_info"), "4G LTE") +
            parseNeighbourRows(obj.str("nr_info"), "5G NR")

    private fun parseNeighbourRows(rows: String, rat: String): List<NeighbourCell> =
        rows.split(';').mapNotNull { row ->
            val columns = row.split(',').map(String::trim)
            if (columns.size != 5) return@mapNotNull null
            val (frequency, pci, rsrp) = columns
            if (frequency.toIntOrNull() == null && pci.toIntOrNull() == null) return@mapNotNull null
            NeighbourCell(rat = rat, pci = pci, rsrpDbm = rsrp.toIntOrNull(), frequency = frequency)
        }

    fun parseWifiConfig(obj: JsonObject, is5GHz: Boolean): WifiBandConfig {
        val rawSsid = obj.str("ssid")
        val decodedSsid = Base64Codec.decodeOrOriginal(rawSsid)
        return WifiBandConfig(
            is5GHz = is5GHz,
            enabled = obj.str("wifiOpen") == "1",
            ssid = decodedSsid,
            password = obj.str("key"),
            broadcastSsid = obj.str("broadcast") != "0",
            authType = obj.str("authenticationType"),
            wifiSames = obj.str("wifiSames").ifBlank { "0" },
            wifiWmm = obj.str("wifiwmm").ifBlank { "1" },
            channel = if (is5GHz) obj.str("wifi5Channel") else obj.str("wifi24Channel"),
        )
    }

    fun buildWifiSaveExtra(
        config: WifiBandConfig,
        includeWifiSames: Boolean = true,
        includeWifiWmm: Boolean = true,
    ): Map<String, JsonElement> = buildMap {
        put("wifiOpen", JsonPrimitive(if (config.enabled) "1" else "0"))
        put("ssid", JsonPrimitive(Base64Codec.encode(config.ssid)))
        put("key", JsonPrimitive(config.password))
        put("broadcast", JsonPrimitive(if (config.broadcastSsid) "1" else "0"))
        // Leave the security type out when the router did not report one, so it keeps its own.
        if (config.authType.isNotBlank()) put("authenticationType", JsonPrimitive(config.authType))
        if (includeWifiSames) put("wifiSames", JsonPrimitive(config.wifiSames))
        if (includeWifiWmm) put("wifiwmm", JsonPrimitive(config.wifiWmm))
    }

    fun formatBands(raw: String, prefix: String): String {
        if (raw.isBlank()) return ""
        return raw.split("+")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" + ") { part ->
                if (part.startsWith(prefix, ignoreCase = true)) part else "$prefix$part"
            }
    }

    /**
     * Converts "0-3-23-34" (days-hours-mins-secs) into "3h 23m" or "1d 4h".
     */
    fun formatOnlineDuration(raw: String): String {
        val parts = raw.trim().split("-").mapNotNull { it.toLongOrNull() }
        if (parts.size != 4) return raw
        val (d, h, m, s) = parts
        return when {
            d > 0 -> "${d}d ${h}h ${m}m"
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    private fun String.splitCsv(): List<String> =
        if (isBlank()) emptyList() else split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

fun JsonObject.str(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim() ?: ""

fun JsonObject.intOrNull(key: String): Int? =
    str(key).toIntOrNull()

fun JsonObject.longOrNull(key: String): Long? =
    str(key).toLongOrNull()

fun JsonObject.doubleOrNull(key: String): Double? =
    str(key).toDoubleOrNull()

fun JsonObject.boolOrNull(key: String): Boolean? {
    val prim = this[key] as? JsonPrimitive ?: return null
    val content = prim.contentOrNull ?: return null
    return when {
        content.equals("true", ignoreCase = true) || content == "1" -> true
        content.equals("false", ignoreCase = true) || content == "0" -> false
        else -> null
    }
}
