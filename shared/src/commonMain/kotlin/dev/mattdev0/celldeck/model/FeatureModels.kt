package dev.mattdev0.celldeck.model

enum class ConnectionInterface {
    WIFI_5G,
    WIFI_24G,
    LAN,
    UNKNOWN,
}

data class ClientDevice(
    val mac: String,
    val hostname: String,
    val ip: String,
    val iface: ConnectionInterface,
    val ssid: String = "",
    val rssiDbm: Int? = null,
    val txRateMbps: Int? = null,
    val rxRateMbps: Int? = null,
)

data class WifiBandConfig(
    val is5GHz: Boolean,
    val enabled: Boolean,
    val ssid: String,
    val password: String,
    val broadcastSsid: Boolean,
    val authType: String,
    val wifiSames: String,
    val wifiWmm: String,
    val channel: String = "",
) {
    /** Both bands use one network name and password ("1", or "2" for multi-link). */
    val sharesNetwork: Boolean get() = wifiSames == "1" || wifiSames == "2"
}

data class WifiState(
    val band24: WifiBandConfig? = null,
    val band5: WifiBandConfig? = null,
    /** Why the last read failed, until one succeeds. */
    val loadError: String? = null,
    /** The band holding the shared network's settings, on routers where the app can turn sharing on or off. */
    val sharingOwnerIs5GHz: Boolean? = null,
) {
    /** Sharing can be turned off from either band, but turned on only from the one whose network is kept. */
    fun canChangeSharing(band: WifiBandConfig): Boolean =
        sharingOwnerIs5GHz != null && (band.sharesNetwork || band.is5GHz == sharingOwnerIs5GHz)

    /** Those routers don't switch one band on or off while both share a network. */
    fun canSwitchRadio(band: WifiBandConfig): Boolean = sharingOwnerIs5GHz == null || !band.sharesNetwork

    val bothBandsOn: Boolean get() = band24?.enabled == true && band5?.enabled == true
}

data class SmsMessage(
    val index: Int,
    val isRead: Boolean,
    val phoneNumber: String,
    val timestamp: String,
    val body: String,
    val isOutbox: Boolean,
)

data class SmsBoxState(
    val inbox: List<SmsMessage> = emptyList(),
    val outbox: List<SmsMessage> = emptyList(),
    val unreadCount: Int = 0,
    val inboxFull: Boolean = false,
    val outboxFull: Boolean = false,
    /** Set when the router can't read SMS at all; the SMS tab shows it in place of the inbox. */
    val unavailableReason: String? = null,
)

enum class DiagToolMode { PING, TRACEROUTE }

data class PingSummary(
    val transmitted: Int,
    val received: Int,
    val lossPercent: Int,
    val minMs: Double?,
    val avgMs: Double?,
    val maxMs: Double?,
)

data class DiagnosticState(
    val mode: DiagToolMode = DiagToolMode.PING,
    val targetHost: String = "8.8.8.8",
    val pingCount: Int = 4,
    val running: Boolean = false,
    val rawOutput: String = "",
    val summary: PingSummary? = null,
    val errorMessage: String? = null,
)

data class BandLockState(
    val band4gEnabled: Boolean = false,
    val supported4gBands: List<Int> = emptyList(),
    val locked4gBands: Set<Int> = emptySet(),
    val band5gEnabled: Boolean = false,
    val supported5gBands: List<Int> = emptyList(),
    val locked5gBands: Set<Int> = emptySet(),
    val restricted: Boolean = false,
)

data class CellLockEntry(
    val band: String = "",
    val freq: String,
    val pci: String,
)

data class CellLockState(
    val lteLockEnabled: Boolean = false,
    val lteStatus: String = "",
    val lteEntries: List<CellLockEntry> = emptyList(),
    val nrLockEnabled: Boolean = false,
    val nrStatus: String = "",
    val nrEntries: List<CellLockEntry> = emptyList(),
    val currentLteFreq: String = "",
    val currentLtePci: String = "",
    val currentNrBand: String = "",
    val currentNrFreq: String = "",
    val currentNrPci: String = "",
    /** The router only applies a saved lock after a reboot. */
    val requiresReboot: Boolean = false,
    val restricted: Boolean = false,
    /** 4G band of each cell the router reported (saved or current), by "EARFCN/PCI". */
    val lteBandByCell: Map<String, String> = emptyMap(),
    /** 5G subcarrier spacing code of each cell the router reported (saved or current), by "ARFCN/PCI". */
    val nrScsByCell: Map<String, String> = emptyMap(),
)

data class NetworkModeOption(
    val code: String,
    val label: String,
    val shortLabel: String,
)

object NetworkModes {
    private val X17U_OPTIONS = listOf(
        NetworkModeOption(code = "E", label = "Automatic (5G / 4G / 3G)", shortLabel = "Auto"),
        NetworkModeOption(code = "C", label = "5G NSA Only", shortLabel = "5G NSA"),
        NetworkModeOption(code = "4", label = "4G Only", shortLabel = "4G Only"),
        NetworkModeOption(code = "6", label = "3G / 4G Only", shortLabel = "3G/4G"),
    )

    private val STANDARD_OPTIONS = listOf(
        NetworkModeOption(code = "1E", label = "Automatic", shortLabel = "Auto"),
        NetworkModeOption(code = "C", label = "5G NSA Only", shortLabel = "5G NSA"),
        NetworkModeOption(code = "10", label = "5G SA Only", shortLabel = "5G SA"),
        NetworkModeOption(code = "4", label = "4G Only", shortLabel = "4G Only"),
        NetworkModeOption(code = "6", label = "3G / 4G Only", shortLabel = "3G/4G"),
    )

    private val S200_OPTIONS = listOf(
        NetworkModeOption(code = "E", label = "Automatic (5G NSA / 4G / 3G)", shortLabel = "Auto"),
        NetworkModeOption(code = "2", label = "3G Only", shortLabel = "3G Only"),
        NetworkModeOption(code = "4", label = "4G Only", shortLabel = "4G Only"),
        NetworkModeOption(code = "40", label = "4G TDD Only", shortLabel = "4G TDD"),
        NetworkModeOption(code = "20", label = "4G FDD Only", shortLabel = "4G FDD"),
        NetworkModeOption(code = "6", label = "3G / 4G Only", shortLabel = "3G/4G"),
    )

    /**
     * Inwi firmware 8: the modes its web UI offers for both Moroccan configurations. Auto is the
     * router's own automatic code, so [optionsFor] with the current code replaces 1E with it.
     */
    private val S200_V8_OPTIONS = listOf(
        NetworkModeOption(code = "1E", label = "Automatic (5G / 4G / 3G)", shortLabel = "Auto"),
        NetworkModeOption(code = "C", label = "5G NSA Only", shortLabel = "5G NSA"),
        NetworkModeOption(code = "4", label = "4G Only", shortLabel = "4G Only"),
        NetworkModeOption(code = "2", label = "3G Only", shortLabel = "3G Only"),
    )

    fun optionsFor(model: RouterModel): List<NetworkModeOption> = when (model) {
        RouterModel.X17U -> X17U_OPTIONS
        RouterModel.S200 -> S200_OPTIONS
        RouterModel.S200_V8 -> S200_V8_OPTIONS
        RouterModel.X20, RouterModel.X17M, RouterModel.GENERIC_ZLT -> STANDARD_OPTIONS
    }

    fun optionsFor(model: RouterModel, currentCode: String): List<NetworkModeOption> {
        // On Orange, display_mode 6E offers E as Auto even when the current mode is 1E.
        val options = optionsFor(model)
        if (model == RouterModel.S200_V8) {
            val auto = currentCode.trim().uppercase()
            if (auto.isEmpty() || options.any { it.code == auto }) return options
            return options.map { if (it.shortLabel == "Auto") it.copy(code = auto) else it }
        }
        if (model != RouterModel.S200 || !currentCode.equals("1E", ignoreCase = true)) return options
        val current = NetworkModeOption("1E", "Automatic (5G SA / NSA / 4G / 3G)", "Current mode")
        return listOf(current) + options
    }

    fun labelFor(code: String): String = when (code.trim().uppercase()) {
        "E", "1E", "1C", "131" -> "Automatic"
        "C" -> "5G NSA Only"
        "10" -> "5G SA Only"
        "4" -> "4G Only"
        "40" -> "4G TDD Only"
        "20" -> "4G FDD Only"
        "6" -> "3G / 4G Only"
        "2" -> "3G Only"
        "" -> ""
        else -> "Mode $code"
    }

    fun shortLabelFor(code: String): String = when (code.trim().uppercase()) {
        "E", "1E", "1C", "131" -> "Auto"
        "C" -> "5G NSA"
        "10" -> "5G SA"
        "4" -> "4G Only"
        "40" -> "4G TDD"
        "20" -> "4G FDD"
        "6" -> "3G/4G"
        "2" -> "3G Only"
        "" -> ""
        else -> code
    }
}
