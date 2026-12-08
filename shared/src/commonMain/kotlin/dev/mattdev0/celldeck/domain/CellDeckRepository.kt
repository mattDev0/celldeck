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
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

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

    private fun JsonObject.failureReason(): String = str("message").ifBlank { "the router refused the change" }

    suspend fun probeHost(host: String): Result<RouterProbeResult> = probeService.probe(host)

    suspend fun saveAndSelectProfile(profile: RouterProfile, verifyLogin: Boolean = true): Result<Unit> {
        if (verifyLogin) {
            val verify = session.verifyCredentials(profile)
            if (verify.isFailure) {
                return Result.failure(verify.exceptionOrNull() ?: IllegalStateException("Login failed"))
            }
        }

        val updated = _profiles.value.toMutableList()
        val idx = updated.indexOfFirst { it.id == profile.id }
        if (idx >= 0) updated[idx] = profile else updated.add(profile)

        _profiles.value = updated
        _activeProfile.value = profile
        persistence.saveProfiles(updated, profile.id)
        resetRouterCaches()
        _mismatch.value = null
        _connectionStatus.value = ConnectionStatus.CONNECTING
        refreshHome()
        return Result.success(Unit)
    }

    suspend fun selectProfile(profileId: String) {
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: return
        val previous = _activeProfile.value
        if (previous != null && previous.id != target.id) {
            session.logout(previous)
        }
        _activeProfile.value = target
        persistence.saveProfiles(_profiles.value, target.id)
        resetRouterCaches()
        _mismatch.value = null
        _connectionStatus.value = ConnectionStatus.CONNECTING
        checkGatewayMismatch(target.host)
        if (_mismatch.value == null) {
            refreshHome()
        }
    }

    suspend fun deleteProfile(profileId: String) {
        val target = _profiles.value.firstOrNull { it.id == profileId } ?: return
        if (_activeProfile.value?.id == profileId) {
            session.logout(target)
        }
        val remaining = _profiles.value.filterNot { it.id == profileId }
        val nextActive = if (_activeProfile.value?.id == profileId) remaining.firstOrNull() else _activeProfile.value
        _profiles.value = remaining
        _activeProfile.value = nextActive
        persistence.saveProfiles(remaining, nextActive?.id)
        resetRouterCaches()
        _mismatch.value = null
        if (nextActive == null) {
            _connectionStatus.value = ConnectionStatus.NEEDS_SETUP
        } else {
            checkGatewayMismatch(nextActive.host)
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
        }
    }

    fun resetRouterCaches() {
        diagJob?.cancel()
        session.clearSession()
        speedEstimator.reset()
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

        try {
            coroutineScope {
                val d205 = async { session.getJson(profile, 205) }
                val d402 = async { runCatchingCancellable { session.getJson(profile, 402) }.getOrNull() }
                val d207 = async { runCatchingCancellable { session.getJson(profile, 207) }.getOrNull() }
                val d18 = async { runCatchingCancellable { session.getJson(profile, 18) }.getOrNull() }
                val d218 = async { runCatchingCancellable { session.getJson(profile, 218) }.getOrNull() }
                val d222 = async { runCatchingCancellable { session.getJson(profile, 222) }.getOrNull() }
                val d224 = async { runCatchingCancellable { session.getJson(profile, 224) }.getOrNull() }
                val d225 = async { runCatchingCancellable { session.getJson(profile, 225) }.getOrNull() }

                val c205 = ZltProtocol.parseCmd205(d205.await())
                val c402 = d402.await()?.let { ZltProtocol.parseCmd402(it) }
                val c207 = d207.await()?.let { ZltProtocol.parseCmd207(it) }
                val c18 = d18.await()?.let { ZltProtocol.parseCmd18(it) }
                val c218 = d218.await()
                val netModeCode = c218?.str("networkMode").orEmpty()
                val c222 = d222.await()?.let {
                    it.str("dialMode") == "1" || it.str("data_switch") == "1"
                } ?: c218?.let { it.str("dialMode") == "1" }
                val wifi24List = d224.await()?.let { ZltProtocol.parseWifiClients(it, "wlan24g_wifi_info") }
                    ?: emptyList()
                val wifi5List = d225.await()?.let { ZltProtocol.parseWifiClients(it, "wlan5g_wifi_info") }
                    ?: emptyList()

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

                _dashboard.value = existingDash.copy(
                    networkType = c205.networkType,
                    networkModeCode = resolvedModeCode,
                    networkModeLabel = resolvedModeLabel,
                    operatorName = c205.operatorName.ifBlank { profile.operatorName },
                    signalLevel = c205.signalLevel,
                    mobileDataEnabled = c222 ?: existingDash.mobileDataEnabled,
                    wanIp = c402?.wanIp ?: existingDash.wanIp,
                    lanIp = c402?.lanIp?.ifBlank { profile.host } ?: existingDash.lanIp.ifBlank { profile.host },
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
                    wifi24Enabled = c402?.wifi24Enabled ?: existingDash.wifi24Enabled,
                    wifi5Enabled = c402?.wifi5Enabled ?: existingDash.wifi5Enabled,
                    wifi24Ssid = c402?.ssid24 ?: existingDash.wifi24Ssid,
                    wifi5Ssid = c402?.ssid5 ?: existingDash.wifi5Ssid,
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

            probeLockCapabilitiesOnce(profile)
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
                val parsed = obj?.let { BandLockCodec.parseCmd161(it) }
                val supported = parsed != null && !parsed.restricted
                nextCaps = nextCaps.copy(
                    bandLockSupported = supported,
                    bandLockProbed = true,
                )
                if (supported) _bandLock.value = parsed
            }
        }
        if (!caps.cellLockProbed) {
            val raw = runCatchingCancellable { session.getRawText(profile, 160) }.getOrNull()
            if (raw != null) {
                val obj = JsonSanitizer.parseObjectOrNull(raw)
                val parsed = obj?.let { BandLockCodec.parseCmd160(it) }
                val supported = parsed != null && !parsed.restricted
                nextCaps = nextCaps.copy(
                    cellLockSupported = supported,
                    cellLockProbed = true,
                )
                if (supported) _cellLock.value = parsed
            }
        }
        _capabilities.value = nextCaps
    }

    suspend fun refreshSignal() {
        val profile = _activeProfile.value ?: return
        if (_mismatch.value != null) return
        // Failures here are surfaced by the Home poll's connection status, so they stay silent.
        runCatchingCancellable {
            coroutineScope {
                val d205 = async { session.getJson(profile, 205) }
                val d342 = async { runCatchingCancellable { session.getJson(profile, 342) }.getOrNull() }
                val d218 = async { runCatchingCancellable { session.getJson(profile, 218) }.getOrNull() }
                val c205 = ZltProtocol.parseCmd205(d205.await())
                val neighbours = d342.await()?.let { ZltProtocol.parseCmd342(it) } ?: emptyList()
                val modeCode = d218.await()?.str("networkMode").orEmpty()
                    .ifBlank { _signal.value.networkModeCode }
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
            probeLockCapabilitiesOnce(profile)
            if (_capabilities.value.bandLockSupported) {
                runCatchingCancellable { session.getJson(profile, 161) }.getOrNull()?.let {
                    _bandLock.value = BandLockCodec.parseCmd161(it)
                }
            }
            if (_capabilities.value.cellLockSupported) {
                runCatchingCancellable { session.getJson(profile, 160) }.getOrNull()?.let {
                    _cellLock.value = BandLockCodec.parseCmd160(it)
                }
            }
        }.onFailure { /* See comment above. */ }
    }

    suspend fun refreshWifi(): Result<WifiState> = userAction("Couldn't load Wi-Fi settings") {
        val profile = _activeProfile.value ?: error("no router selected")
        coroutineScope {
            val d2 = async { session.getJson(profile, 2, subcmd = 0) }
            val d211 = async { session.getJson(profile, 211, subcmd = 0) }
            val w24 = ZltProtocol.parseWifiConfig(d2.await(), is5GHz = false)
            val w5 = ZltProtocol.parseWifiConfig(d211.await(), is5GHz = true)
            WifiState(band24 = w24, band5 = w5).also { _wifi.value = it }
        }
    }

    suspend fun saveWifiConfig(config: WifiBandConfig): Result<Unit> = userAction("Couldn't save Wi-Fi") {
        val profile = _activeProfile.value ?: error("no router selected")
        (InputRules.ssidError(config.ssid) ?: InputRules.wifiPasswordError(config.authType, config.password))
            ?.let { error(it) }
        val cmd = if (config.is5GHz) 211 else 2
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = cmd,
            subcmd = 0,
            extra = ZltProtocol.buildWifiSaveExtra(config),
            timeoutMs = 15_000L,
        )
        if (!ZltProtocol.isSuccessOk(resp)) error(resp.failureReason())
        _actionBanner.value = "${if (config.is5GHz) "5 GHz" else "2.4 GHz"} Wi-Fi updated"
        refreshWifi()
        refreshHome()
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
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 218,
            extra = mapOf("networkMode" to JsonPrimitive(modeCode)),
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
            extra = mapOf("rebootType" to JsonPrimitive(1)),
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
            val inboxPage = SmsCodec.parseCmd12(dInbox.await(), isOutbox = false)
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
        val resp = session.postJsonWithToken(profile, 12, extra = mapOf("index" to JsonPrimitive(index)))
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
        val extra = if (isNr) {
            mapOf(
                "nr_lock_sw" to JsonPrimitive(if (enabled) "1" else "0"),
                "nr_lock_cell_band" to JsonPrimitive(if (enabled) entries.joinToString(",") { it.band } else ""),
                "nr_lock_freq" to JsonPrimitive(if (enabled) entries.joinToString(",") { it.freq } else ""),
                "nr_lock_pci" to JsonPrimitive(if (enabled) entries.joinToString(",") { it.pci } else ""),
            )
        } else {
            mapOf(
                "lte_lock_sw" to JsonPrimitive(if (enabled) "1" else "0"),
                "lte_lock_freq" to JsonPrimitive(if (enabled) entries.joinToString(",") { it.freq } else ""),
                "lte_lock_pci" to JsonPrimitive(if (enabled) entries.joinToString(",") { it.pci } else ""),
            )
        }
        val resp = session.postJsonWithToken(
            profile = profile,
            cmd = 160,
            subcmd = if (isNr) 1 else 0,
            extra = extra,
        )
        if (resp.isRejected()) error(resp.failureReason())
        _actionBanner.value = if (enabled) "Cell lock applied" else "Cell lock removed"
        refreshSignal()
    }
}
