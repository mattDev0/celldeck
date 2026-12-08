package dev.mattdev0.celldeck.platform

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address

data class WifiLinkState(
    val connected: Boolean = false,
    val gatewayIp: String? = null,
    val networkHandle: Long? = null,
)

class WifiGatewayMonitor(
    context: Context,
    private val onWifiNetworkChanged: (Network?, WifiLinkState) -> Unit,
) {
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val _state = MutableStateFlow(WifiLinkState())
    val state: StateFlow<WifiLinkState> = _state.asStateFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            updateFromNetwork(network)
        }

        override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            updateFromNetwork(network, linkProperties)
        }

        override fun onLost(network: Network) {
            val activeWifi = findCurrentWifiNetwork()
            if (activeWifi == null) {
                val disconnected = WifiLinkState(connected = false, gatewayIp = null, networkHandle = null)
                _state.value = disconnected
                onWifiNetworkChanged(null, disconnected)
            } else {
                updateFromNetwork(activeWifi)
            }
        }
    }

    fun start() {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        try {
            cm.registerNetworkCallback(request, callback)
        } catch (e: RuntimeException) {
            // Too many callbacks registered app-wide; refreshNow() still covers foreground checks.
            Log.w("CellDeckWifi", "Wi-Fi monitoring unavailable", e)
        }
        findCurrentWifiNetwork()?.let { updateFromNetwork(it) }
    }

    fun stop() {
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
            // Never registered.
        }
    }

    fun refreshNow() {
        val net = findCurrentWifiNetwork()
        if (net != null) {
            updateFromNetwork(net)
        } else {
            val disconnected = WifiLinkState()
            _state.value = disconnected
            onWifiNetworkChanged(null, disconnected)
        }
    }

    private fun findCurrentWifiNetwork(): Network? {
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull { net ->
            val caps = cm.getNetworkCapabilities(net) ?: return@firstOrNull false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        }
    }

    private fun updateFromNetwork(
        network: Network,
        knownProps: LinkProperties? = null,
    ) {
        val props = knownProps ?: cm.getLinkProperties(network)
        val gw = props?.routes
            ?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway
            ?.hostAddress
            ?: props?.routes
                ?.firstOrNull { it.gateway is Inet4Address }
                ?.gateway
                ?.hostAddress

        val next = WifiLinkState(
            connected = true,
            gatewayIp = gw,
            networkHandle = network.networkHandle,
        )
        val changed = _state.value != next
        _state.value = next
        if (changed) {
            onWifiNetworkChanged(network, next)
        }
    }
}
