package dev.mattdev0.celldeck.domain

import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.CellLockState
import dev.mattdev0.celldeck.model.ClientDevice
import dev.mattdev0.celldeck.model.DashboardState
import dev.mattdev0.celldeck.model.DiagToolMode
import dev.mattdev0.celldeck.model.DiagnosticState
import dev.mattdev0.celldeck.model.NetworkModes
import dev.mattdev0.celldeck.model.RouterCapabilities
import dev.mattdev0.celldeck.model.RouterCommands
import dev.mattdev0.celldeck.model.RouterMismatch
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProbeResult
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.model.SignalState
import dev.mattdev0.celldeck.model.SmsBoxState
import dev.mattdev0.celldeck.model.WifiBandConfig
import dev.mattdev0.celldeck.model.WifiState
import dev.mattdev0.celldeck.net.JsonSanitizer
import dev.mattdev0.celldeck.net.RouterAuthException
import dev.mattdev0.celldeck.net.RouterHttpTransport
import dev.mattdev0.celldeck.net.RouterNetworkException
import dev.mattdev0.celldeck.net.ZltProtocol
import dev.mattdev0.celldeck.net.boolOrNull
import dev.mattdev0.celldeck.net.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

enum class ConnectionStatus(val label: String) {
    NEEDS_SETUP("Setup"),
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    AUTH_ERROR("Login failed"),
    LOCKOUT_COOLDOWN("Login locked"),
    MISMATCH_BLOCKED("Other router"),
    OFFLINE("Offline"),
}

interface ProfilePersistence {
    suspend fun loadProfiles(): Pair<List<RouterProfile>, String?>
    suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?)
}

/**
 * Shared reactive repository powering both Android and iOS CellDeck apps.
 */
class CellDeckRepository(
    private val transport: RouterHttpTransport,
    private val persistence: ProfilePersistence,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
) {
    private val probeService = RouterIdentityProbe(transport)
    private val speedEstimator = SpeedEstimator()
    // Set once the active router rejects the traffic command as unknown; cleared when the router changes.
    private var trafficUsesFallback = false

    private val _profiles = MutableStateFlow<List<RouterProfile>>(emptyList())
    val profiles: StateFlow<List<RouterProfile>> = _profiles.asStateFlow()

    private val _activeProfile = MutableStateFlow<RouterProfile?>(null)
    val activeProfile: StateFlow<RouterProfile?> = _activeProfile.asStateFlow()

    private val _mismatch = MutableStateFlow<RouterMismatch?>(null)
    val mismatch: StateFlow<RouterMismatch?> = _mismatch.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.NEEDS_SETUP)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _capabilities = MutableStateFlow(RouterCapabilities())
    val capabilities: StateFlow<RouterCapabilities> = _capabilities.asStateFlow()

    private val _dashboard = MutableStateFlow(DashboardState())
    val dashboard: StateFlow<DashboardState> = _dashboard.asStateFlow()

    private val _signal = MutableStateFlow(SignalState())
    val signal: StateFlow<SignalState> = _signal.asStateFlow()

    private val _devices = MutableStateFlow<List<ClientDevice>>(emptyList())
    val devices: StateFlow<List<ClientDevice>> = _devices.asStateFlow()

    private val _wifi = MutableStateFlow(WifiState())
    val wifi: StateFlow<WifiState> = _wifi.asStateFlow()
    private val wifiMutex = Mutex()
    private val profilesMutex = Mutex()

    private val _sms = MutableStateFlow(SmsBoxState())
    val sms: StateFlow<SmsBoxState> = _sms.asStateFlow()

    private val _diagnostics = MutableStateFlow(DiagnosticState())
    val diagnostics: StateFlow<DiagnosticState> = _diagnostics.asStateFlow()

    private val _bandLock = MutableStateFlow<BandLockState?>(null)
    val bandLock: StateFlow<BandLockState?> = _bandLock.asStateFlow()

    private val _cellLock = MutableStateFlow<CellLockState?>(null)
    val cellLock: StateFlow<CellLockState?> = _cellLock.asStateFlow()

    private val _actionBanner = MutableStateFlow<String?>(null)
    val actionBanner: StateFlow<String?> = _actionBanner.asStateFlow()

    private val session = RouterSession(
        transport = transport,
        nowMs = nowMs,
        loginBlockReason = { _mismatch.value?.reason },
    )

    private var diagJob: Job? = null
    private var pollJob: Job? = null
    private var initialized = false

    suspend fun initialize() {
        if (initialized) return
        initialized = true
        val (loaded, activeId) = persistence.loadProfiles()
        _profiles.value = loaded
        val chosen = loaded.firstOrNull { it.id == activeId } ?: loaded.firstOrNull()
        _activeProfile.value = chosen
        _connectionStatus.value = if (chosen == null) {
            ConnectionStatus.NEEDS_SETUP
        } else {
            ConnectionStatus.CONNECTING
        }
        if (chosen != null) {
            checkGatewayMismatch(chosen.host)
        }
    }

    fun startPolling(intervalMs: Long = 3_000L) {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                val current = _activeProfile.value
                if (current != null && _mismatch.value == null) {
                    refreshHome()
                }
                delay(intervalMs)
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    fun clearBanner() {
        _actionBanner.value = null
    }

    /** User-initiated retry after a login failure; lifts the pause on automatic logins. */
    suspend fun retryConnection() {
        session.allowLoginRetry()
        _connectionStatus.value = ConnectionStatus.CONNECTING
        _statusMessage.value = null
        refreshHome()
    }

    private fun reportFailure(action: String, error: Throwable) {
        _actionBanner.value = "$action: ${error.message ?: "unknown error"}"
    }

    /** Runs a user action; on failure the reason is shown in the banner on both apps. */
    private inline fun <T> userAction(failureLabel: String, block: () -> T): Result<T> =
        runCatchingCancellable(block).onFailure { reportFailure(failureLabel, it) }

    private fun JsonObject.isRejected(): Boolean = boolOrNull("success") == false

    private fun JsonObject.isUnsupported(): Boolean = isRejected() &&
        (str("message").equals("Parameters of the CMD can't identify", ignoreCase = true) ||
            str("message") == ZltProtocol.UNSUPPORTED_ON_FIRMWARE ||
            str("message").uppercase() in setOf("NOT_SUPPORTED", "UNSUPPORTED"))

    private fun JsonObject.isLockProbeResponse(): Boolean =
        !ZltProtocol.isNoAuth(this) && (!isRejected() || isUnsupported() || ZltProtocol.isLimitedAccess(this))

    private suspend fun readOptional(profile: RouterProfile, cmd: Int): JsonObject? =
        runCatchingCancellable { session.getJson(profile, cmd) }.getOrNull()
            ?.takeUnless { it.isRejected() || ZltProtocol.isNoAuth(it) }

    /**
     * Reads the WAN byte counters behind live speed and session totals. Some firmware (the X17U, for
     * one) rejects the usual command as unknown but reports the same counters in the fallback one, so
     * switch to it once and stay there for this router.
     */
    private suspend fun readTraffic(profile: RouterProfile, commands: RouterCommands): JsonObject? {
        val fallback = commands.trafficFallback
        if (trafficUsesFallback && fallback != null) return readOptional(profile, fallback)
        val primary = commands.traffic ?: return null
        val json = runCatchingCancellable { session.getJson(profile, primary) }.getOrNull() ?: return null
        if (json.isUnsupported() && fallback != null) {
            trafficUsesFallback = true
            return readOptional(profile, fallback)
        }
        return json.takeUnless { it.isRejected() || ZltProtocol.isNoAuth(it) }
    }

    private fun JsonObject.failureReason(): String = str("message").ifBlank { "the router refused the change" }

    suspend fun probeHost(host: String): Result<RouterProbeResult> = probeService.probe(host)

    suspend fun saveAndSelectProfile(profile: RouterProfile, verifyLogin: Boolean = true): Result<Unit> {
        if (verifyLogin) {
            val verify = session.verifyCredentials(profile)
            if (verify.isFailure) {
                return Result.failure(verify.exceptionOrNull() ?: IllegalStateException("Login failed"))
            }
        }

        profilesMutex.withLock {
            val updated = _profiles.value.toMutableList()
            val idx = updated.indexOfFirst { it.id == profile.id }
            if (idx >= 0) updated[idx] = profile else updated.add(profile)
            _profiles.value = updated
            _activeProfile.value = profile
            persistence.saveProfiles(updated, profile.id)
            resetRouterCaches()
            _mismatch.value = null
            _connectionStatus.value = ConnectionStatus.CONNECTING
        }
        refreshHome()
        return Result.success(Unit)
    }

    suspend fun selectProfile(profileId: String) {
        val host = profilesMutex.withLock {
            val target = _profiles.value.firstOrNull { it.id == profileId } ?: return
            val previous = _activeProfile.value
            if (previous != null && previous.id != target.id) session.logout(previous)
            _activeProfile.value = target
            persistence.saveProfiles(_profiles.value, target.id)
            resetRouterCaches()
            _mismatch.value = null
            _connectionStatus.value = ConnectionStatus.CONNECTING
            target.host
        }
        checkGatewayMismatch(host)
        if (_mismatch.value == null) {
            refreshHome()
        }
    }

    suspend fun deleteProfile(profileId: String) {
        val host = profilesMutex.withLock {
            val target = _profiles.value.firstOrNull { it.id == profileId } ?: return
            val wasActive = _activeProfile.value?.id == profileId
            if (wasActive) session.logout(target)
            val remaining = _profiles.value.filterNot { it.id == profileId }
            val nextActive = if (wasActive) remaining.firstOrNull() else _activeProfile.value
            _profiles.value = remaining
            _activeProfile.value = nextActive
            persistence.saveProfiles(remaining, nextActive?.id)
            resetRouterCaches()
            _mismatch.value = null
            if (nextActive == null) _connectionStatus.value = ConnectionStatus.NEEDS_SETUP
            nextActive?.host
        }
        if (host != null) {
            checkGatewayMismatch(host)
            if (_mismatch.value == null) refreshHome()
        }
    }

    /**
     * Called when Wi-Fi network changes or switches between routers sharing an IP (e.g. 192.168.0.1).
     */
    suspend fun onNetworkChanged(gatewayHost: String?) {
        val active = _activeProfile.value ?: return
        val host = gatewayHost?.takeIf { it.isNotBlank() } ?: active.host
        if (host != active.host) {
            // Check if a saved profile matches this gateway host unambiguously.
            val matching = _profiles.value.filter { it.host == host }
            if (matching.size == 1) {
                selectProfile(matching.first().id)
                return
            }
        }
        checkGatewayMismatch(host)
    }

    suspend fun checkGatewayMismatch(host: String) {
        val active = _activeProfile.value ?: return
        val probe = probeService.probe(host).getOrNull() ?: return
        profilesMutex.withLock { applyGatewayProbe(host, active, probe) }
    }

    private suspend fun applyGatewayProbe(host: String, active: RouterProfile, probe: RouterProbeResult) {
        if (_activeProfile.value != active) return

        val modelMismatch = active.model != RouterModel.GENERIC_ZLT &&
            probe.model != RouterModel.GENERIC_ZLT &&
            probe.model != active.model
        val snMismatch = active.deviceSn.isNotBlank() &&
            probe.deviceSn.isNotBlank() &&
            !active.deviceSn.equals(probe.deviceSn, ignoreCase = true)

        if (modelMismatch || snMismatch) {
            session.clearSession()
            _mismatch.value = RouterMismatch(
                expectedProfile = active,
                detectedProbe = probe,
                reason = "Detected ${probe.boardType} (${probe.operatorName.ifBlank { "LAN" }}) at $host instead of ${active.name}. Login paused to prevent lockout.",
            )
            _connectionStatus.value = ConnectionStatus.MISMATCH_BLOCKED
            _statusMessage.value = _mismatch.value?.reason
        } else {
            _mismatch.value = null
            if (host == active.host && active.model == RouterModel.GENERIC_ZLT &&
                probe.model.commands != active.model.commands &&
                (active.deviceSn.isBlank() || active.deviceSn.equals(probe.deviceSn, ignoreCase = true))
            ) {
                val updated = active.copy(model = probe.model, deviceSn = probe.deviceSn.ifBlank { active.deviceSn })
                val profiles = _profiles.value.map { if (it.id == active.id) updated else it }
                persistence.saveProfiles(profiles, active.id)
                _profiles.value = profiles
                _activeProfile.value = updated
                speedEstimator.reset()
            }
        }
    }

    fun resetRouterCaches() {
        diagJob?.cancel()
        session.clearSession()
        speedEstimator.reset()
        trafficUsesFallback = false
        _capabilities.value = RouterCapabilities()
        _dashboard.value = DashboardState()
        _signal.value = SignalState()
        _devices.value = emptyList()
        _wifi.value = WifiState()
        _sms.value = SmsBoxState()
        _diagnostics.value = DiagnosticState()
        _bandLock.value = null
        _cellLock.value = null
        _statusMessage.value = null
    }

    suspend fun refreshHome() {
        val profile = _activeProfile.value ?: return
        if (_mismatch.value != null) return
        val commands = profile.model.commands

        try {
            coroutineScope {
                val signalRequest = async { session.getJson(profile, commands.signal) }
                val clientRequest = async { readOptional(profile, commands.clients) }
                val systemRequest = async { readOptional(profile, commands.system) }
                val trafficRequest = commands.traffic?.let { async { readTraffic(profile, commands) } }
                val modeRequest = async { readOptional(profile, commands.networkMode) }
                val mobileDataRequest = async { readOptional(profile, commands.mobileDataStatus) }
                val wifi24Request = commands.wifiClients24?.let { cmd -> async { readOptional(profile, cmd) } }
                val wifi5Request = commands.wifiClients5?.let { cmd -> async { readOptional(profile, cmd) } }
                val statusRequest = commands.wifiStatus?.let { cmd -> async { readOptional(profile, cmd) } }

                val signalJson = signalRequest.await()
                if (ZltProtocol.isNoAuth(signalJson)) throw RouterAuthException("Router session expired")
                if (signalJson.isRejected()) error(signalJson.failureReason())
                val c205 = ZltProtocol.parseCmd205(signalJson)
                val clientJson = clientRequest.await()
                val systemJson = systemRequest.await()
                val statusJson = statusRequest?.await()
                val c402 = clientJson?.let(ZltProtocol::parseCmd402)
                val c207 = systemJson?.let(ZltProtocol::parseCmd207)
                val trafficJson = if (trafficRequest == null) signalJson else trafficRequest.await()
                val c18 = trafficJson?.let(ZltProtocol::parseCmd18)
                val mode = modeRequest.await()
                val netModeCode = mode?.str("networkMode").orEmpty()
                val mobileData = mobileDataRequest.await()
                val dialMode = mobileData?.boolOrNull("dialMode")
                val dataSwitch = mobileData?.boolOrNull("data_switch")
                val mobileDataEnabled = if (dialMode != null || dataSwitch != null) {
                    dialMode == true || dataSwitch == true
                } else {
                    mode?.boolOrNull("dialMode")
                }
                val wifi24Json = if (wifi24Request == null) clientJson else wifi24Request.await()
                val wifi5Json = if (wifi5Request == null) clientJson else wifi5Request.await()
                val wifi24List = wifi24Json?.let { ZltProtocol.parseWifiClients(it, "wlan24g_wifi_info") }.orEmpty()
                val wifi5List = wifi5Json?.let { ZltProtocol.parseWifiClients(it, "wlan5g_wifi_info") }.orEmpty()

                if (_activeProfile.value != profile || _mismatch.value != null) return@coroutineScope

                val now = nowMs()
                val speed = speedEstimator.update(
                    model = profile.model,
                    timestampMs = now,
                    rxBytes = c18?.rxBytes,
                    txBytes = c18?.txBytes,
                    flowDlMb = c205.flowDlMb,
                    flowUlMb = c205.flowUlMb,
                )

                val mergedClients = if (c402 != null || wifi24List.isNotEmpty() || wifi5List.isNotEmpty()) {
                    ClientMerger.merge(
                        dhcpClients = c402?.dhcpClients ?: emptyList(),
                        wifi24Clients = wifi24List,
                        wifi5Clients = wifi5List,
                        assumeWifi24FromInterface = commands.wifiClients24 != null,
                    )
                } else {
                    _devices.value
                }
                _devices.value = mergedClients

                val bandWidthParts = listOfNotNull(
                    c205.nr.bandwidthMhz.takeIf { it.isNotBlank() }?.let { "${it}MHz NR" },
                    c205.lte.bandwidthMhz.takeIf { it.isNotBlank() }?.let { "${it}MHz LTE" },
                )

                val existingDash = _dashboard.value
                val resolvedModeCode = netModeCode.ifBlank { existingDash.networkModeCode }
                val resolvedModeLabel = if (resolvedModeCode.isNotBlank()) {
                    NetworkModes.labelFor(resolvedModeCode)
                } else {
                    existingDash.networkModeLabel
                }
                val hasCombinedStatus = commands.wifiStatus != null
                val wifiSettings = _wifi.value
                val wanIp = if (!hasCombinedStatus) {
                    c402?.wanIp ?: existingDash.wanIp
                } else {
                    val primaryWan = (signalJson["wan_ip"] as? JsonPrimitive)
                        ?.takeIf { it.isString }?.contentOrNull?.trim()
                    if (primaryWan == "" || primaryWan == "0.0.0.0") ""
                    else primaryWan.validWanIpv4() ?: statusJson?.str("wan_ip").validWanIpv4()
                        ?: c402?.wanIp.validWanIpv4().orEmpty()
                }
                val lanIp = if (hasCombinedStatus) systemJson?.str("lan_ip").orEmpty() else c402?.lanIp.orEmpty()

                _dashboard.value = existingDash.copy(
                    networkType = c205.networkType,
                    networkModeCode = resolvedModeCode,
                    networkModeLabel = resolvedModeLabel,
                    operatorName = c205.operatorName.ifBlank { profile.operatorName },
                    signalLevel = c205.signalLevel,
                    mobileDataEnabled = mobileDataEnabled ?: existingDash.mobileDataEnabled,
                    wanIp = wanIp,
                    lanIp = lanIp.ifBlank {
                        if (!hasCombinedStatus && c402 != null) profile.host
                        else existingDash.lanIp.ifBlank { profile.host }
                    },
                    onlineDuration = c205.onlineDuration,
                    uptimeSeconds = c207?.uptimeSeconds ?: c402?.uptimeSeconds ?: existingDash.uptimeSeconds,
                    lteBands = c205.lte.band,
                    nrBand = c205.nr.band,
                    totalBandwidthLabel = bandWidthParts.joinToString(" · "),
                    lteRsrpDbm = c205.lte.rsrpDbm,
                    nrRsrpDbm = c205.nr.rsrpDbm,
                    nrSinrDb = c205.nr.sinrDb,
                    lteSinrDb = c205.lte.sinrDb,
                    downMbps = speed.downMbps,
                    upMbps = speed.upMbps,
                    sessionRxBytes = c18?.rxBytes ?: existingDash.sessionRxBytes,
                    sessionTxBytes = c18?.txBytes ?: existingDash.sessionTxBytes,
                    monthlyTotalMb = c205.monthlyTotalMb,
                    wifi24Enabled = if (commands.wifiStatus == null) c402?.wifi24Enabled ?: existingDash.wifi24Enabled
                        else statusJson?.boolOrNull("wlan2g_switch") ?: existingDash.wifi24Enabled,
                    wifi5Enabled = if (commands.wifiStatus == null) c402?.wifi5Enabled ?: existingDash.wifi5Enabled
                        else statusJson?.boolOrNull("wlan5g_switch") ?: existingDash.wifi5Enabled,
                    wifi24Ssid = if (hasCombinedStatus) signalJson.wifiSsid("wlanSsid_2g")
                        .ifBlank { wifiSettings.band24?.ssid.orEmpty() }
                        .ifBlank { c402?.ssid24.orEmpty() }
                    else c402?.ssid24 ?: existingDash.wifi24Ssid,
                    wifi5Ssid = if (hasCombinedStatus) signalJson.wifiSsid("wlanSsid_5g")
                        .ifBlank { wifiSettings.band5?.ssid.orEmpty() }
                        .ifBlank { c402?.ssid5.orEmpty() }
                    else c402?.ssid5 ?: existingDash.wifi5Ssid,
                    connectedCount = mergedClients.size,
                    temperatureC = c207?.temperatureC ?: existingDash.temperatureC,
                    cpuPercent = c207?.cpuPercent ?: existingDash.cpuPercent,
                    memoryFreeKb = c207?.memoryFreeKb ?: existingDash.memoryFreeKb,
                    memoryTotalKb = c207?.memoryTotalKb ?: existingDash.memoryTotalKb,
                    deviceInfo = c207?.hardwareInfo ?: existingDash.deviceInfo,
                    lastUpdatedMs = now,
                )

                val currentSig = _signal.value
                _signal.value = currentSig.copy(
                    networkType = c205.networkType,
                    networkModeCode = resolvedModeCode,
                    networkModeLabel = resolvedModeLabel,
                    operatorName = c205.operatorName.ifBlank { profile.operatorName },
                    lte = c205.lte,
                    nr = c205.nr,
                )

                _connectionStatus.value = ConnectionStatus.CONNECTED
                _statusMessage.value = null
            }

            if (_activeProfile.value == profile && _mismatch.value == null) probeLockCapabilitiesOnce(profile)
        } catch (e: CancellationException) {
            throw e
        } catch (e: RouterAuthException) {
            _connectionStatus.value = if (e.lockoutRemainingSeconds > 0) {
                ConnectionStatus.LOCKOUT_COOLDOWN
            } else {
                ConnectionStatus.AUTH_ERROR
            }
            _statusMessage.value = e.message
        } catch (e: Exception) {
            _connectionStatus.value = ConnectionStatus.OFFLINE
            _statusMessage.value = e.message ?: "Router unreachable at ${profile.host}"
        }
    }

    private suspend fun probeLockCapabilitiesOnce(profile: RouterProfile) {
        val caps = _capabilities.value
        if (caps.bandLockProbed && caps.cellLockProbed) return

        var nextCaps = caps
        if (!caps.bandLockProbed) {
            val raw = runCatchingCancellable { session.getRawText(profile, 161) }.getOrNull()
            if (raw != null) {
                val obj = JsonSanitizer.parseObjectOrNull(raw)
                val parsed = obj?.takeIf { it.isLockProbeResponse() && !it.isUnsupported() }
                    ?.let(BandLockCodec::parseCmd161)
                val supported = parsed != null && !parsed.restricted
                nextCaps = nextCaps.copy(
                    bandLockSupported = supported,
                    bandLockProbed = raw.isBlank() || obj?.isLockProbeResponse() == true,
                )
                if (supported) _bandLock.value = parsed
            }
        }
        if (!caps.cellLockProbed) {
            val raw = runCatchingCancellable { session.getRawText(profile, 160) }.getOrNull()
            if (raw != null) {
                val obj = JsonSanitizer.parseObjectOrNull(raw)
                val parsed = obj?.takeIf { it.isLockProbeResponse() && !it.isUnsupported() }
                    ?.let(BandLockCodec::parseCmd160)
                val supported = parsed != null && !parsed.restricted
                nextCaps = nextCaps.copy(
                    cellLockSupported = supported,
                    cellLockProbed = raw.isBlank() || obj?.isLockProbeResponse() == true,
                )
                if (supported) _cellLock.value = parsed
            }
        }
        _capabilities.value = nextCaps
    }

    suspend fun refreshSignal() {
        val profile = _activeProfile.value ?: return
        if (_mismatch.value != null) return
        val commands = profile.model.commands
        // Failures here are surfaced by the Home poll's connection status, so they stay silent.
        runCatchingCancellable {
            coroutineScope {
                val signalRequest = async { readOptional(profile, commands.signal) }
                val neighboursRequest = async { readOptional(profile, commands.neighbours) }
                val modeRequest = async { readOptional(profile, commands.networkMode) }
                val c205 = signalRequest.await()?.let(ZltProtocol::parseCmd205) ?: return@coroutineScope
                val neighbours = neighboursRequest.await()?.let { json ->
                    // The S200 reports `lte_info` / `nr_info` in cmd 1004 (Orange) or 1009 (Inwi firmware 8).
                    if (commands.neighbours == 342) ZltProtocol.parseCmd342(json) else ZltProtocol.parseCmd1004(json)
                }.orEmpty()
                val modeCode = modeRequest.await()?.str("networkMode").orEmpty()
                    .ifBlank { _signal.value.networkModeCode }
                if (_activeProfile.value != profile || _mismatch.value != null) return@coroutineScope
                _signal.value = SignalState(
                    networkType = c205.networkType,
                    networkModeCode = modeCode,
                    networkModeLabel = NetworkModes.labelFor(modeCode),
                    operatorName = c205.operatorName.ifBlank { profile.operatorName },
                    lte = c205.lte,
                    nr = c205.nr,
                    neighbours = neighbours,
                )
            }
            if (_activeProfile.value != profile || _mismatch.value != null) return@runCatchingCancellable
            probeLockCapabilitiesOnce(profile)
            if (_capabilities.value.bandLockSupported) {
                readOptional(profile, 161)?.let {
                    _bandLock.value = BandLockCodec.parseCmd161(it)
                }
            }
            if (_capabilities.value.cellLockSupported) {
                readOptional(profile, 160)?.let {
                    _cellLock.value = BandLockCodec.parseCmd160(it)
                }
            }
        }.onFailure { /* See comment above. */ }
    }

    suspend fun refreshWifi(): Result<WifiState> = userAction("Couldn't load Wi-Fi settings") {
        val profile = _activeProfile.value ?: error("no router selected")
        wifiMutex.withLock {
            _wifi.update { it.copy(loadError = null) }
            runCatchingCancellable {
                val state = when {
                    profile.model == RouterModel.S200_V8 -> readFirmware8Wifi(profile).state
                    profile.model.commands.wifiConfigStatus != null -> readS200Wifi(profile).state
                    else -> readLegacyWifi(profile)
                }
                checkWifiProfile(profile)
                state.also { _wifi.value = it }
            }.onFailure { failure ->
                if (_activeProfile.value == profile) {
                    _wifi.update { it.copy(loadError = failure.message ?: "Couldn't load Wi-Fi settings") }
                }
            }.getOrThrow()
        }
    }

    private fun wifiCommand(is5GHz: Boolean): Int = if (is5GHz) 211 else 2

    private suspend fun readLegacyWifi(profile: RouterProfile): WifiState = coroutineScope {
        val band24 = async { ZltProtocol.parseWifiConfig(session.getJson(profile, 2, subcmd = 0), is5GHz = false) }
        val band5 = async { ZltProtocol.parseWifiConfig(session.getJson(profile, 211, subcmd = 0), is5GHz = true) }
        WifiState(band24 = band24.await(), band5 = band5.await())
    }

    suspend fun saveWifiConfig(config: WifiBandConfig): Result<Unit> = runCatchingCancellable {
        val profile = _activeProfile.value ?: error("no router selected")
        wifiMutex.withLock {
            checkWifiProfile(profile)
            if (profile.model == RouterModel.S200_V8) {
                saveFirmware8Wifi(profile, config)
            } else if (profile.model.commands.wifiConfigStatus != null) {
                saveS200Wifi(profile, config)
            } else {
                validateWifi(config)
                val response = session.postJsonWithToken(
                    profile, wifiCommand(config.is5GHz), subcmd = 0,
                    extra = ZltProtocol.buildWifiSaveExtra(config), timeoutMs = 15_000L,
                )
                if (!ZltProtocol.isSuccessOk(response)) error(response.failureReason())
                checkWifiProfile(profile)
                _actionBanner.value = "${if (config.is5GHz) "5 GHz" else "2.4 GHz"} Wi-Fi updated"
                userAction("Couldn't load Wi-Fi settings") {
                    val state = readLegacyWifi(profile)
                    checkWifiProfile(profile)
                    _wifi.value = state
                }
            }
        }
        refreshHome()
    }.onFailure {
        if (it is WifiSaveUnverified) _actionBanner.value = it.message else reportFailure("Couldn't save Wi-Fi", it)
    }

    private fun checkWifiProfile(profile: RouterProfile) {
        check(_activeProfile.value == profile && _mismatch.value == null) { "The active router changed" }
    }

    private fun validateWifi(config: WifiBandConfig) {
        (InputRules.ssidError(config.ssid) ?: InputRules.wifiPasswordError(config.authType, config.password))
            ?.let { error(it) }
    }

    private suspend fun readWifiCommand(
        profile: RouterProfile,
        cmd: Int,
        subcmd: Int? = null,
        extra: Map<String, JsonElement> = emptyMap(),
    ): JsonObject {
        val response = runCatchingCancellable {
            session.getJson(profile, cmd, subcmd, extra, timeoutMs = 3_000L)
        }.getOrElse {
            if (it is RouterAuthException || it is RouterNetworkException) throw it
            throw RouterNetworkException("Couldn't reach the router to read Wi-Fi settings", it)
        }
        if (ZltProtocol.isNoAuth(response)) throw RouterAuthException("The router session expired")
        if (response.isRejected()) error(response.failureReason())
        return response
    }

    private suspend fun readS200Wifi(profile: RouterProfile): S200WifiSnapshot = coroutineScope {
        checkWifiProfile(profile)
        val configCmd = checkNotNull(profile.model.commands.wifiConfigStatus)
        val config = async { readWifiCommand(profile, configCmd) }
        val low = async { readWifiCommand(profile, 2, 0) }
        val high = async { readWifiCommand(profile, 211, 0) }
        S200WifiSnapshot(config.await(), low.await(), high.await())
    }

    private suspend fun readFirmware8Wifi(profile: RouterProfile): Firmware8Wifi = coroutineScope {
        checkWifiProfile(profile)
        val configCmd = checkNotNull(profile.model.commands.wifiConfigStatus)
        val config = async { readWifiCommand(profile, configCmd) }
        val low = async { readWifiCommand(profile, 2, 0, Firmware8Wifi.READ_FIELDS) }
        val high = async { readWifiCommand(profile, 211, 0, Firmware8Wifi.READ_FIELDS) }
        Firmware8Wifi(config.await(), low.await(), high.await())
    }

    private suspend fun saveFirmware8Wifi(profile: RouterProfile, draft: WifiBandConfig) {
        val before = readFirmware8Wifi(profile)
        checkWifiProfile(profile)
        val current = before.band(draft.is5GHz)
        val original = (if (draft.is5GHz) _wifi.value.band5 else _wifi.value.band24) ?: current
        _wifi.value = before.state
        val requested = current.withEdits(original, draft)
            .copy(wifiSames = if (draft.wifiSames != original.wifiSames) draft.wifiSames else current.wifiSames)
        if (requested == current) {
            _actionBanner.value = "Wi-Fi settings confirmed"
            return
        }
        validateWifi(requested)

        val target = before.targetFor(current, requested)
        val sharingChanged = current.sharesNetwork != requested.sharesNetwork
        val otherEnabled = before.band(!target.is5GHz).enabled
        writeAndVerifyWifi(profile, target, before.payload(target), ::readFirmware8Wifi) {
            val saved = it.band(target.is5GHz)
            saved.enabled == target.enabled && saved.sharesNetwork == target.sharesNetwork && saved.sameWifiNetwork(target) &&
                (sharingChanged || it.band(!target.is5GHz).enabled == otherEnabled)
        }
        _actionBanner.value = "Wi-Fi settings confirmed"
    }

    private suspend fun saveS200Wifi(profile: RouterProfile, draft: WifiBandConfig) {
        val before = readS200Wifi(profile)
        checkWifiProfile(profile)
        val current = before.band(draft.is5GHz)
        val original = (if (draft.is5GHz) _wifi.value.band5 else _wifi.value.band24) ?: current
        _wifi.value = before.state
        if (draft.wifiSames != current.wifiSames) error("Wi-Fi sharing changed. Review the current settings and try again")

        val requested = current.withEdits(original, draft)
        if (requested.authType == "0" && requested.password != current.password) {
            error("A password can only be changed for a secured Wi-Fi network")
        }
        check(requested.authType in S200_WIFI_AUTH_TYPES) { "The router reported an unknown Wi-Fi authentication type" }
        if (requested == current) {
            _actionBanner.value = "Wi-Fi settings confirmed"
            return
        }
        validateWifi(requested)

        val changeNetwork = !current.sameWifiNetwork(requested)
        val changeRadio = current.enabled != requested.enabled
        val owner = if (before.shared) before.ownerIs5GHz else draft.is5GHz
        val separateRadioWrite = before.shared && changeRadio && (!changeNetwork || draft.is5GHz != owner)
        if (separateRadioWrite) before.radio(draft.is5GHz)
        var applied = before
        if (!before.shared || changeNetwork) {
            val target = requested.copy(
                is5GHz = owner,
                enabled = if (before.shared && draft.is5GHz != owner) before.band(owner).enabled else requested.enabled,
            )
            applied = writeAndVerifyS200Wifi(profile, target, includeWifiSames = owner == before.ownerIs5GHz) {
                it.shared == before.shared && it.band(owner).sameWifiNetwork(target) &&
                    it.band(owner).enabled == target.enabled && it.band(!owner).enabled == before.band(!owner).enabled
            }
        }
        if (separateRadioWrite) {
            val updateRadio = runCatchingCancellable {
                val radio = applied.radio(draft.is5GHz).copy(enabled = requested.enabled)
                val otherEnabled = applied.band(!draft.is5GHz).enabled
                val network = applied.band(draft.is5GHz)
                writeAndVerifyS200Wifi(profile, radio, includeWifiSames = false) {
                    it.shared && it.band(draft.is5GHz).enabled == radio.enabled &&
                        it.band(!draft.is5GHz).enabled == otherEnabled && it.band(draft.is5GHz).sameWifiNetwork(network)
                }
            }
            updateRadio.exceptionOrNull()?.let {
                if (!changeNetwork) throw it
                val partial = "Shared Wi-Fi settings were saved. ${it.message}"
                if (it is RouterAuthException) {
                    throw RouterAuthException(partial, it.lockoutRemainingSeconds, it.credentialsRejected)
                }
                if (it is WifiSaveUnverified) throw WifiSaveUnverified(partial)
                error(partial)
            }
        }
        _actionBanner.value = "Wi-Fi settings confirmed"
    }

    private suspend fun writeAndVerifyS200Wifi(
        profile: RouterProfile,
        target: WifiBandConfig,
        includeWifiSames: Boolean,
        matches: (S200WifiSnapshot) -> Boolean,
    ): S200WifiSnapshot = writeAndVerifyWifi(
        profile, target, ZltProtocol.buildWifiSaveExtra(target, includeWifiSames, includeWifiWmm = false),
        ::readS200Wifi, matches,
    )

    private suspend fun <S : WifiSnapshot> writeAndVerifyWifi(
        profile: RouterProfile,
        target: WifiBandConfig,
        payload: Map<String, JsonElement>,
        read: suspend (RouterProfile) -> S,
        matches: (S) -> Boolean,
    ): S {
        if (!wifiReady(profile)) {
            error("Wi-Fi is restarting. Try again once it reconnects")
        }
        checkWifiProfile(profile)
        // The radio can disconnect before acknowledging the write. Retry only the reads.
        val response = runCatchingCancellable {
            session.postJsonWithToken(
                profile, wifiCommand(target.is5GHz), subcmd = 0, timeoutMs = 6_000L, extra = payload,
            )
        }
        (response.exceptionOrNull() as? RouterAuthException)?.let { throw it }
        response.getOrNull()?.let {
            if (ZltProtocol.isNoAuth(it)) throw RouterAuthException("The router session expired")
            if (!ZltProtocol.isSuccessOk(it)) {
                val reason = it.failureReason()
                error(if (target.password.isNotEmpty() && target.password in reason) "The router refused the change" else reason)
            }
        }
        var lastReadAvailable = false
        val verified = withTimeoutOrNull(18_000L) {
            // Back off while the radio restarts. The timeout includes time spent on reads.
            for (pause in listOf(0L, 750L, 1_500L, 3_000L, 4_500L, 4_500L, 3_000L)) {
                delay(pause)
                checkWifiProfile(profile)
                lastReadAvailable = false
                val snapshot = try {
                    if (wifiReady(profile)) read(profile) else null
                } catch (_: RouterNetworkException) {
                    null
                }
                if (snapshot != null) {
                    checkWifiProfile(profile)
                    lastReadAvailable = true
                    _wifi.value = snapshot.state
                    if (matches(snapshot)) return@withTimeoutOrNull snapshot
                }
            }
            null
        }
        return verified ?: if (lastReadAvailable) {
            error("The router did not apply the Wi-Fi changes")
        } else {
            throw WifiSaveUnverified("Could not verify the Wi-Fi changes. Reconnect and reload Wi-Fi settings")
        }
    }

    private suspend fun wifiReady(profile: RouterProfile): Boolean {
        val cmd = profile.model.commands.wifiReadyStatus ?: return true
        return readWifiCommand(profile, cmd).boolOrNull("wifiStatus")
            ?: error("The router did not report Wi-Fi readiness")
    }

    suspend fun toggleMobileData(enabled: Boolean): Result<Unit> =
        userAction(if (enabled) "Couldn't enable mobile data" else "Couldn't pause mobile data") {
        val profile = _activeProfile.value ?: error("no router selected")
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 222,
            extra = mapOf("dialMode" to JsonPrimitive(if (enabled) "1" else "0")),
        )
        if (!ZltProtocol.isSuccessOk(resp)) error(resp.failureReason())
        _dashboard.value = _dashboard.value.copy(mobileDataEnabled = enabled)
        _actionBanner.value = if (enabled) "Mobile data enabled" else "Mobile data paused"
        refreshHome()
    }

    suspend fun setNetworkMode(modeCode: String): Result<Unit> = userAction("Couldn't change network mode") {
        val profile = _activeProfile.value ?: error("no router selected")
        val extra = buildMap {
            put("networkMode", JsonPrimitive(modeCode))
            if (profile.model == RouterModel.S200_V8) {
                // Like its web UI: keep the RedCap setting it reports and send mode5g 0.
                val current = session.getJson(profile, profile.model.commands.networkMode)
                if (current.isRejected()) error(current.failureReason())
                put("redCap", JsonPrimitive(current.str("redCap").ifBlank { "0" }))
                put("mode5g", JsonPrimitive("0"))
            }
        }
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = profile.model.commands.networkMode,
            extra = extra,
            timeoutMs = 15_000L,
        )
        if (!ZltProtocol.isSuccessOk(resp)) error(resp.failureReason())
        val label = NetworkModes.labelFor(modeCode)
        _dashboard.value = _dashboard.value.copy(networkModeCode = modeCode, networkModeLabel = label)
        _signal.value = _signal.value.copy(networkModeCode = modeCode, networkModeLabel = label)
        _actionBanner.value = "Network mode set to $label"
        refreshHome()
    }

    suspend fun rebootRouter(): Result<Unit> = userAction("Couldn't reboot the router") {
        val profile = _activeProfile.value ?: error("no router selected")
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 6,
            extra = mapOf("rebootType" to JsonPrimitive(profile.model.rebootType)),
            timeoutMs = 15_000L,
        )
        if (resp.isRejected()) error(resp.failureReason())
        session.clearSession()
        _actionBanner.value = "Router is rebooting..."
    }

    suspend fun refreshSms(): Result<SmsBoxState> = userAction("Couldn't load SMS") {
        val profile = _activeProfile.value ?: error("no router selected")
        coroutineScope {
            val dInbox = async {
                session.getJson(profile, 12, subcmd = 0, extra = mapOf("page_num" to JsonPrimitive(1)))
            }
            val dOutbox = async {
                runCatchingCancellable {
                    session.getJson(profile, 12, subcmd = 1, extra = mapOf("page_num" to JsonPrimitive(1)))
                }.getOrNull()
            }
            val inbox = dInbox.await()
            if (inbox.isUnsupported()) {
                dOutbox.cancel()
                return@coroutineScope SmsBoxState(unavailableReason = SMS_UNSUPPORTED).also { _sms.value = it }
            }
            val inboxPage = SmsCodec.parseCmd12(inbox, isOutbox = false)
            val outboxPage = dOutbox.await()?.let { SmsCodec.parseCmd12(it, isOutbox = true) }
            SmsBoxState(
                inbox = inboxPage.messages,
                outbox = outboxPage?.messages ?: emptyList(),
                unreadCount = inboxPage.messages.count { !it.isRead },
                inboxFull = inboxPage.receiveFull || inboxPage.flashFull,
                outboxFull = inboxPage.sendFull || inboxPage.flashFull,
            ).also { _sms.value = it }
        }
    }

    suspend fun markSmsRead(index: Int): Result<Unit> = runCatchingCancellable {
        val profile = _activeProfile.value ?: error("no router selected")
        // Firmware 8's web UI sends the index as text, as it does for delete.
        val value = if (profile.model == RouterModel.S200_V8) JsonPrimitive(index.toString()) else JsonPrimitive(index)
        val resp = session.postJsonWithToken(profile, 12, extra = mapOf("index" to value))
        if (resp.isRejected()) error(resp.failureReason())
        val updated = _sms.value.inbox.map { if (it.index == index) it.copy(isRead = true) else it }
        _sms.value = _sms.value.copy(
            inbox = updated,
            unreadCount = updated.count { !it.isRead },
        )
    }

    suspend fun sendSms(phoneNumber: String, text: String): Result<Unit> = runCatchingCancellable {
        val profile = _activeProfile.value ?: error("no router selected")
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 13,
            extra = mapOf(
                "phoneNo" to JsonPrimitive(phoneNumber.trim()),
                "content" to JsonPrimitive(SmsCodec.encodeBody(text)),
            ),
            timeoutMs = 15_000L,
        )
        if (!ZltProtocol.isSuccessOk(resp)) error(resp.str("message").ifBlank { "Failed to send SMS" })
        _actionBanner.value = "SMS sent to $phoneNumber"
        refreshSms()
    }

    suspend fun deleteSms(index: Int?, isOutbox: Boolean, deleteAll: Boolean = false): Result<Unit> =
        userAction("Couldn't delete SMS") {
        val profile = _activeProfile.value ?: error("no router selected")
        val idxVal = if (deleteAll) "DELETE ALL" else index?.toString() ?: error("missing message index")
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 14,
            subcmd = if (isOutbox) 1 else 0,
            extra = mapOf("index" to JsonPrimitive(idxVal)),
        )
        if (!ZltProtocol.isSuccessOk(resp)) error(resp.failureReason())
        refreshSms()
    }

    fun startPing(host: String, count: Int = 4) {
        val cleanHost = host.trim().ifBlank { "8.8.8.8" }
        val safeCount = count.coerceIn(1, 20)
        val profile = _activeProfile.value ?: return
        diagJob?.cancel()
        _diagnostics.value = DiagnosticState(
            mode = DiagToolMode.PING,
            targetHost = cleanHost,
            pingCount = safeCount,
            running = true,
            rawOutput = "Pinging $cleanHost ($safeCount packets)...",
            summary = null,
            errorMessage = null,
        )
        diagJob = scope.launch {
            try {
                val startResp = session.postJsonWithToken(
                    profile = profile,
                    cmd = 168,
                    subcmd = 0,
                    extra = mapOf(
                        "pingTimes" to JsonPrimitive(safeCount.toString()),
                        "url" to JsonPrimitive(cleanHost),
                    ),
                )
                if (startResp.isRejected()) {
                    _diagnostics.value = _diagnostics.value.copy(
                        running = false,
                        errorMessage = startResp.str("message").ifBlank { "Ping start failed" },
                    )
                    return@launch
                }

                val urlArg = if (profile.model.usesNumericDiagUrl) "1" else "/tmp/tzwww/pingrt"
                repeat(45) {
                    delay(1_000L)
                    val raw = session.getRawText(
                        profile = profile,
                        cmd = 204,
                        subcmd = 168,
                        extra = mapOf("url" to JsonPrimitive(urlArg)),
                    )
                    val text = if (raw.contains("\"success\"")) "Running..." else raw.trim()
                    val done = text.isNotBlank() && PingTraceParser.isPingComplete(text)
                    val summary = if (done) PingTraceParser.parsePingSummary(text) else null
                    _diagnostics.value = _diagnostics.value.copy(
                        rawOutput = text,
                        summary = summary,
                        running = !done,
                    )
                    if (done) {
                        runCatchingCancellable {
                            session.postJsonWithToken(
                                profile, 168, subcmd = 0,
                                extra = mapOf("pingTimes" to JsonPrimitive(0), "url" to JsonPrimitive("")),
                            )
                        }.onFailure { /* The router stops the ping by itself. */ }
                        return@launch
                    }
                }
                _diagnostics.value = _diagnostics.value.copy(running = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _diagnostics.value = _diagnostics.value.copy(
                    running = false,
                    errorMessage = e.message ?: "Ping error",
                )
            }
        }
    }

    fun startTraceroute(host: String) {
        val cleanHost = host.trim().ifBlank { "8.8.8.8" }
        val profile = _activeProfile.value ?: return
        diagJob?.cancel()
        _diagnostics.value = DiagnosticState(
            mode = DiagToolMode.TRACEROUTE,
            targetHost = cleanHost,
            running = true,
            rawOutput = "Tracing route to $cleanHost...",
            summary = null,
            errorMessage = null,
        )
        diagJob = scope.launch {
            try {
                val startResp = session.postJsonWithToken(
                    profile = profile,
                    cmd = 168,
                    subcmd = 2,
                    extra = mapOf(
                        "stopped" to JsonPrimitive("0"),
                        "port" to JsonPrimitive(-1),
                        "url" to JsonPrimitive(cleanHost),
                    ),
                )
                if (startResp.isRejected()) {
                    _diagnostics.value = _diagnostics.value.copy(
                        running = false,
                        errorMessage = startResp.str("message").ifBlank { "Traceroute failed" },
                    )
                    return@launch
                }

                val urlArg = if (profile.model.usesNumericDiagUrl) "2" else "/tmp/tzwww/tracepathrt"
                for (pollCount in 1..40) {
                    delay(2_000L)
                    val raw = session.getRawText(
                        profile = profile,
                        cmd = 204,
                        subcmd = 168,
                        extra = mapOf("url" to JsonPrimitive(urlArg)),
                    )
                    if (!raw.contains("\"success\"") && raw.isNotBlank()) {
                        _diagnostics.value = _diagnostics.value.copy(rawOutput = raw.trim())
                    }
                    // Router trace process status lags on pollCount == 1; skip checking until pollCount >= 2.
                    if (pollCount >= 2) {
                        val status = runCatchingCancellable { session.getJson(profile, 168, subcmd = 2) }.getOrNull()
                        val stillRunning = status?.str("message")?.toIntOrNull() == 1
                        if (!stillRunning) {
                            _diagnostics.value = _diagnostics.value.copy(running = false)
                            return@launch
                        }
                    }
                }
                _diagnostics.value = _diagnostics.value.copy(running = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _diagnostics.value = _diagnostics.value.copy(
                    running = false,
                    errorMessage = e.message ?: "Traceroute error",
                )
            }
        }
    }

    fun stopDiagnostic() {
        val currentMode = _diagnostics.value.mode
        val profile = _activeProfile.value
        diagJob?.cancel()
        diagJob = null
        _diagnostics.value = _diagnostics.value.copy(running = false)
        if (profile != null) {
            scope.launch {
                runCatchingCancellable {
                    if (currentMode == DiagToolMode.PING) {
                        session.postJsonWithToken(
                            profile, 168, subcmd = 0,
                            extra = mapOf("pingTimes" to JsonPrimitive(0), "url" to JsonPrimitive("")),
                        )
                    } else {
                        session.postJsonWithToken(
                            profile, 168, subcmd = 2,
                            extra = mapOf(
                                "stopped" to JsonPrimitive("1"),
                                "port" to JsonPrimitive(-1),
                                "url" to JsonPrimitive(""),
                            ),
                        )
                    }
                }.onFailure { /* Best effort: the router ends diagnostics on its own. */ }
            }
        }
    }

    fun clearDiagnostic() {
        _diagnostics.value = _diagnostics.value.copy(
            rawOutput = "",
            summary = null,
            errorMessage = null,
        )
    }

    suspend fun saveBandLock(state: BandLockState): Result<Unit> = userAction("Couldn't apply band lock") {
        val profile = _activeProfile.value ?: error("no router selected")
        InputRules.bandLockError(state)?.let { error(it) }
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 161,
            extra = BandLockCodec.buildCmd161Payload(state),
        )
        if (resp.isRejected()) error(resp.failureReason())
        _actionBanner.value = "Band lock updated"
        refreshSignal()
    }

    suspend fun saveCellLock(
        isNr: Boolean,
        enabled: Boolean,
        entries: List<CellLockEntry>,
    ): Result<Unit> = userAction("Couldn't apply cell lock") {
        val profile = _activeProfile.value ?: error("no router selected")
        InputRules.cellLockError(isNr, enabled, entries)?.let { error(it) }
        val state = _cellLock.value
        val isFirmware8 = profile.model == RouterModel.S200_V8
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 160,
            subcmd = if (isNr) 1 else 0,
            extra = BandLockCodec.buildCmd160Payload(
                isNr, enabled, entries, webUiState = if (isFirmware8) state ?: CellLockState() else null,
            ),
        )
        if (resp.isRejected()) error(resp.failureReason())
        // Firmware 8 doesn't restart by itself: its web UI sends the reboot after saving.
        if (isFirmware8 && state?.requiresReboot == true) {
            rebootRouter().onFailure {
                error("the lock was saved, but the router didn't restart (${it.message}). Reboot it to apply the lock")
            }
            return@userAction
        }
        _actionBanner.value = if (enabled) "Cell lock applied" else "Cell lock removed"
        refreshSignal()
    }
}

private class S200WifiSnapshot(
    private val status: JsonObject,
    private val low: JsonObject,
    private val high: JsonObject,
) : WifiSnapshot {
    val shared = status.wifiFlag("wifiSames")
    // Orange exposes the shared editor on 2.4 GHz when this flag is 1.
    val ownerIs5GHz = status.wifiText("wlan5g_preferred") != "1"
    override val state = WifiState(band24 = effectiveBand(false), band5 = effectiveBand(true))

    private fun effectiveBand(is5GHz: Boolean): WifiBandConfig {
        val networkIs5GHz = if (shared) ownerIs5GHz else is5GHz
        val source = if (networkIs5GHz) high else low
        val suffix = if (is5GHz) "5" else "24"
        val auth = source.wifiAuth("authenticationType")
        check(source.wifiText("ssid").isNotEmpty()) { "The router did not report a Wi-Fi name" }
        return ZltProtocol.parseWifiConfig(source, is5GHz).copy(
            enabled = status.wifiFlag("wifi_switch_$suffix"),
            password = source.wifiKey("key", auth),
            broadcastSsid = source.wifiFlag("broadcast"),
            authType = auth,
            wifiSames = if (shared) "1" else "0",
        )
    }

    fun radio(is5GHz: Boolean): WifiBandConfig {
        val suffix = if (is5GHz) "5" else "24"
        val auth = status.wifiAuth("authenticationType_$suffix")
        val keySource = if (is5GHz) low else high
        return band(is5GHz).copy(
            // CMD 1003 reports plain SSIDs. CMD 2/211 encode them when writing.
            ssid = status.wifiText("wifi_ssid_$suffix").also {
                check(it.isNotEmpty()) { "The router did not report the radio's Wi-Fi name" }
            },
            password = keySource.wifiKey(if (is5GHz) "wifi_key_5" else "wifi_key_2", auth),
            broadcastSsid = status.wifiFlag("wifi_broadcast_$suffix"),
            authType = auth,
        )
    }

    private fun JsonObject.wifiFlag(field: String): Boolean =
        boolOrNull(field) ?: error("The router did not report $field")

    private fun JsonObject.wifiText(field: String): String =
        (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            ?: error("The router did not report $field")

    private fun JsonObject.wifiAuth(field: String): String =
        wifiText(field).also {
            check(it in S200_WIFI_AUTH_TYPES) { "The router did not report a supported Wi-Fi authentication type" }
        }

    private fun JsonObject.wifiKey(field: String, auth: String): String {
        val value = wifiText(field)
        check(auth == "0" || value.isNotEmpty()) { "The router did not report a Wi-Fi password" }
        return value
    }
}

private class WifiSaveUnverified(message: String) : Exception(message)

/** Applies what the user changed since [original] was shown, keeping newer values from the router. */
private fun WifiBandConfig.withEdits(original: WifiBandConfig, draft: WifiBandConfig): WifiBandConfig = copy(
    enabled = if (draft.enabled != original.enabled) draft.enabled else enabled,
    ssid = if (draft.ssid != original.ssid) draft.ssid else ssid,
    password = if (draft.password != original.password) draft.password else password,
    broadcastSsid = if (draft.broadcastSsid != original.broadcastSsid) draft.broadcastSsid else broadcastSsid,
    authType = if (draft.authType != original.authType) draft.authType else authType,
)

private const val SMS_UNSUPPORTED = "SMS isn't supported on this router's firmware yet."

private val S200_WIFI_AUTH_TYPES = setOf("0", "2", "3", "4", "5")

private fun String?.validWanIpv4(): String? {
    if (isNullOrBlank() || this == "0.0.0.0") return null
    val octets = split('.')
    return takeIf {
        octets.size == 4 && octets.all { octet -> octet.toIntOrNull()?.let { it in 0..255 } == true }
    }
}

private fun JsonObject.wifiSsid(field: String): String =
    (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        ?.takeIf { it.encodeToByteArray().size <= 32 }.orEmpty()
