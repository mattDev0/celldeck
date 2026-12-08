package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.WifiBandConfig

/**
 * Formats ZXing/Android/iOS standard `WIFI:...;;` QR payloads matching the router Web UI.
 */
object WifiQrFormatter {

    fun format(config: WifiBandConfig): String {
        val ssid = escape(config.ssid)
        val pass = escape(config.password)
        val hidden = if (config.broadcastSsid) "" else "H:true;"
        return when (config.authType) {
            "0" -> "WIFI:T:nopass;S:$ssid;$hidden;"
            "4" -> "WIFI:T:SAE;S:$ssid;P:$pass;$hidden;"
            else -> "WIFI:T:WPA;S:$ssid;P:$pass;$hidden;"
        }
    }

    fun escape(value: String): String = buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\', ';', ',', ':', '"' -> {
                    append('\\')
                    append(ch)
                }
                else -> append(ch)
            }
        }
    }
}
