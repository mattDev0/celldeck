package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.crypto.Base64Codec
import dev.mattdev0.celldeck.model.WifiBandConfig
import dev.mattdev0.celldeck.model.WifiState
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Wi-Fi settings as one consistent read, so a save can be compared with what the router kept. */
internal interface WifiSnapshot {
    val state: WifiState

    fun band(is5GHz: Boolean): WifiBandConfig = checkNotNull(if (is5GHz) state.band5 else state.band24)
}

/**
 * Wi-Fi on the Inwi S200's firmware 8.x, following its web UI: each band has its own settings, and the
 * password travels in Base64. While both bands share one network, the owner band holds its settings and
 * neither band can be switched on or off until they are separated.
 */
internal class Firmware8Wifi(
    private val config: JsonObject,
    private val low: JsonObject,
    private val high: JsonObject,
) : WifiSnapshot {
    /** Null when neither of these bands holds the shared network, so the app can't change it. */
    private val ownerIs5GHz: Boolean? = when (config.str("wlan5g_preferred")) {
        "1" -> false
        "2" -> null
        else -> true
    }
    private val sharing = page(ownerIs5GHz ?: true).str("wifiSames").ifBlank { "0" }

    override val state = WifiState(
        band24 = readBand(false),
        band5 = readBand(true),
        sharingOwnerIs5GHz = ownerIs5GHz,
    )

    private fun page(is5GHz: Boolean): JsonObject = if (is5GHz) high else low

    private fun readBand(is5GHz: Boolean): WifiBandConfig {
        val shared = sharing != "0"
        val network = page(if (shared) ownerIs5GHz ?: is5GHz else is5GHz)
        return ZltProtocol.parseWifiConfig(network, is5GHz).copy(
            enabled = page(is5GHz).str("wifiOpen") == "1",
            password = Base64Codec.decodeOrOriginal(network.str("key")),
            wifiSames = sharing,
        )
    }

    /**
     * The settings to write so that [current] becomes [requested]: the owner band's while the network is
     * shared or sharing changes, otherwise the band's own. Fails with the reason when the web UI wouldn't
     * allow the change either.
     */
    fun targetFor(current: WifiBandConfig, requested: WifiBandConfig): WifiBandConfig {
        val separating = current.sharesNetwork && !requested.sharesNetwork
        val joining = !current.sharesNetwork && requested.sharesNetwork
        val owner = ownerIs5GHz
        if (config.str("mesh_switch") == "1" && config.str("mesh_status") == "1" && config.str("mesh_role") == "2") {
            error("This router belongs to a mesh. Change Wi-Fi on the main router")
        }
        if ((current.sharesNetwork || joining) && owner == null) {
            error("Change the shared network on the router's own page")
        }
        if (current.sharesNetwork && requested.enabled != current.enabled) {
            error("Both bands share one network. Separate them first, then turn a band on or off")
        }
        if (joining && owner != requested.is5GHz) {
            error("Turn on sharing from the ${bandLabel(!requested.is5GHz)} tab")
        }
        if (joining && !(requested.enabled && band(!requested.is5GHz).enabled)) {
            error("Turn on both bands before sharing one network")
        }
        if (separating && owner != requested.is5GHz && !current.sameWifiNetwork(requested)) {
            error("Separate the bands first, then change this band's name or password")
        }
        val writesTo = if (current.sharesNetwork) checkNotNull(owner) else requested.is5GHz
        checkWritable(writesTo)
        checkEdits(current, requested)
        return requested.copy(is5GHz = writesTo, enabled = if (current.sharesNetwork) band(writesTo).enabled else requested.enabled)
    }

    /** The fields the band's page in the web UI sends. Only the owner's page carries `wifiSames`. */
    fun payload(target: WifiBandConfig): Map<String, JsonElement> = buildMap {
        put("wifiOpen", flag(target.enabled))
        if (!target.is5GHz) low["wifiIsolate"]?.let { put("wifiIsolate", it) }
        put("broadcast", flag(target.broadcastSsid))
        put("ssid", JsonPrimitive(Base64Codec.encode(target.ssid)))
        put("key", JsonPrimitive(Base64Codec.encode(target.password)))
        put("authenticationType", JsonPrimitive(target.authType))
        putAll(READ_FIELDS)
        if (target.is5GHz == ownerIs5GHz) put("wifiSames", JsonPrimitive(target.wifiSames))
    }

    /** A save sends every field, so one the router didn't report would be overwritten with a guess. */
    private fun checkWritable(is5GHz: Boolean) {
        val page = page(is5GHz)
        if (page.str("wifiMode") == "1") {
            error("${bandLabel(is5GHz)} Wi-Fi is in client mode. Change it on the router's own page")
        }
        for (field in listOf("wifiOpen", "broadcast", "ssid", "authenticationType")) {
            check(page.str(field).isNotEmpty()) { "The router did not report $field" }
        }
        if (page.str("authenticationType") == AUTH_WEP) {
            error("This network uses WEP. Change it on the router's own page")
        }
    }

    /** The web UI's own rules, applied to edited values only so an existing name or password still saves. */
    private fun checkEdits(current: WifiBandConfig, requested: WifiBandConfig) {
        if (requested.ssid != current.ssid) {
            val refused = requested.ssid.filter {
                (it !in ' '..'~' && it !in '\u4E00'..'\u9FA5') || it in config.str("wifi_ssid_forbid")
            }
            if (refused.isNotEmpty()) error("The router doesn't allow these in a network name: ${refused.listed()}")
        }
        if (requested.password != current.password) {
            if (requested.password.any { it.isWhitespace() }) error("The router doesn't allow spaces in the password")
            val refused = requested.password.filter { it in PASSWORD_FORBIDDEN || it in config.str("wifi_pwd_forbid") }
            if (refused.isNotEmpty()) error("The router doesn't allow these in a password: ${refused.listed()}")
        }
    }

    private fun String.listed() = toSet().joinToString(" ")

    private fun flag(on: Boolean) = JsonPrimitive(if (on) "1" else "0")

    private fun bandLabel(is5GHz: Boolean) = if (is5GHz) "5 GHz" else "2.4 GHz"

    companion object {
        /** Makes the router send the password in Base64, and marks it as Base64 in a save. */
        val READ_FIELDS: Map<String, JsonElement> = mapOf("base64_key" to JsonPrimitive("1"))
        private const val AUTH_WEP = "1"
        private const val PASSWORD_FORBIDDEN = "\"'\\/$;,"
    }
}

internal fun WifiBandConfig.sameWifiNetwork(other: WifiBandConfig): Boolean =
    ssid == other.ssid && broadcastSsid == other.broadcastSsid && authType == other.authType &&
        (!InputRules.usesWifiPassword(authType) || password == other.password)
