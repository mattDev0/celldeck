package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.ClientDevice
import dev.mattdev0.celldeck.model.ConnectionInterface
import dev.mattdev0.celldeck.net.DhcpClientRecord
import dev.mattdev0.celldeck.net.WifiClientRecord

/**
 * Merges `cmd 402` DHCP leases with `cmd 224` (2.4 GHz) and `cmd 225` (5 GHz) radio client tables.
 * S200 returns the leases and both radio tables together in `cmd 1000`.
 */
object ClientMerger {

    fun merge(
        dhcpClients: List<DhcpClientRecord>,
        wifi24Clients: List<WifiClientRecord>,
        wifi5Clients: List<WifiClientRecord>,
        assumeWifi24FromInterface: Boolean = true,
    ): List<ClientDevice> {
        val byMac24 = wifi24Clients.associateBy { normalizeMac(it.mac) }
        val byMac5 = wifi5Clients.associateBy { normalizeMac(it.mac) }
        val seenMacs = HashSet<String>()
        val result = mutableListOf<ClientDevice>()

        for (dhcp in dhcpClients) {
            val norm = normalizeMac(dhcp.mac)
            seenMacs.add(norm)
            val w5 = byMac5[norm]
            val w24 = byMac24[norm]
            val iface = when {
                w5 != null -> ConnectionInterface.WIFI_5G
                w24 != null -> ConnectionInterface.WIFI_24G
                dhcp.iface.equals("lan", ignoreCase = true) ||
                    "eth" in dhcp.iface.lowercase() -> ConnectionInterface.LAN
                assumeWifi24FromInterface && "wlan" in dhcp.iface.lowercase() -> ConnectionInterface.WIFI_24G
                else -> ConnectionInterface.UNKNOWN
            }
            val wifi = w5 ?: w24
            result += ClientDevice(
                mac = norm,
                hostname = cleanHostname(dhcp.hostname),
                ip = dhcp.ip,
                iface = iface,
                ssid = wifi?.ssid.orEmpty(),
                rssiDbm = wifi?.rssiDbm,
                txRateMbps = wifi?.txRateMbps,
                rxRateMbps = wifi?.rxRateMbps,
            )
        }

        for (w5 in wifi5Clients) {
            val norm = normalizeMac(w5.mac)
            if (seenMacs.add(norm)) {
                result += ClientDevice(
                    mac = norm,
                    hostname = "Unknown Device",
                    ip = "",
                    iface = ConnectionInterface.WIFI_5G,
                    ssid = w5.ssid,
                    rssiDbm = w5.rssiDbm,
                    txRateMbps = w5.txRateMbps,
                    rxRateMbps = w5.rxRateMbps,
                )
            }
        }

        for (w24 in wifi24Clients) {
            val norm = normalizeMac(w24.mac)
            if (seenMacs.add(norm)) {
                result += ClientDevice(
                    mac = norm,
                    hostname = "Unknown Device",
                    ip = "",
                    iface = ConnectionInterface.WIFI_24G,
                    ssid = w24.ssid,
                    rssiDbm = w24.rssiDbm,
                    txRateMbps = w24.txRateMbps,
                    rxRateMbps = w24.rxRateMbps,
                )
            }
        }

        return result.sortedWith(
            compareBy<ClientDevice> { it.iface.ordinal }
                .thenBy { it.hostname.lowercase() },
        )
    }

    fun normalizeMac(mac: String): String = mac.trim().uppercase()

    fun cleanHostname(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed == "*") "Unknown Device" else trimmed
    }
}
