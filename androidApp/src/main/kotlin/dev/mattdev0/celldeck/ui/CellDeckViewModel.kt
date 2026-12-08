package dev.mattdev0.celldeck.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.mattdev0.celldeck.domain.CellDeckRepository
import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.RouterModel
import dev.mattdev0.celldeck.model.RouterProbeResult
import dev.mattdev0.celldeck.model.RouterProfile
import dev.mattdev0.celldeck.model.WifiBandConfig
import dev.mattdev0.celldeck.platform.OkHttpRouterTransport
import dev.mattdev0.celldeck.platform.ProfileStore
import dev.mattdev0.celldeck.platform.WifiGatewayMonitor
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class OnboardingUiState(
    val hostInput: String = "192.168.0.1",
    val probing: Boolean = false,
    val probeResult: RouterProbeResult? = null,
    val probeError: String? = null,
    val nameInput: String = "",
    val usernameInput: String = "admin",
    val passwordInput: String = "",
    val saving: Boolean = false,
    val saveError: String? = null,
    val editingProfileId: String? = null,
)

class CellDeckViewModel(app: Application) : AndroidViewModel(app) {

    private val transport = OkHttpRouterTransport()
    private val store = ProfileStore(app)
    val repository = CellDeckRepository(
        transport = transport,
        persistence = store,
        scope = viewModelScope,
        nowMs = System::currentTimeMillis,
    )

    private val gatewayMonitor = WifiGatewayMonitor(app) { network, link ->
        transport.setWifiNetwork(network)
        viewModelScope.launch {
            if (link.connected) {
                repository.onNetworkChanged(link.gatewayIp)
                if (_onboarding.value.probeResult == null && !link.gatewayIp.isNullOrBlank()) {
                    _onboarding.value = _onboarding.value.copy(hostInput = link.gatewayIp)
                }
            }
        }
    }

    val wifiLink = gatewayMonitor.state

    private val _onboarding = MutableStateFlow(OnboardingUiState())
    val onboarding: StateFlow<OnboardingUiState> = _onboarding.asStateFlow()

    private val _showAddRouterSheet = MutableStateFlow(false)
    val showAddRouterSheet: StateFlow<Boolean> = _showAddRouterSheet.asStateFlow()

    private val _busyAction = MutableStateFlow(false)
    val busyAction: StateFlow<Boolean> = _busyAction.asStateFlow()

    init {
        gatewayMonitor.start()
        viewModelScope.launch {
            repository.initialize()
            val detectedGw = wifiLink.value.gatewayIp ?: "192.168.0.1"
            _onboarding.value = _onboarding.value.copy(hostInput = detectedGw)
            if (repository.activeProfile.value == null) {
                probeOnboardingHost(detectedGw)
            } else {
                repository.refreshHome()
            }
        }
    }

    override fun onCleared() {
        gatewayMonitor.stop()
        repository.stopPolling()
    }

    fun onForegroundChanged(active: Boolean) {
        if (active) {
            gatewayMonitor.refreshNow()
            // onStart runs before the saved profile finishes loading, so start the loop
            // unconditionally; it skips ticks while no profile is active.
            repository.startPolling(3_000L)
        } else {
            repository.stopPolling()
        }
    }

    fun openAddRouter(prefillProbe: RouterProbeResult? = null, editProfile: RouterProfile? = null) {
        val defaultHost = editProfile?.host
            ?: prefillProbe?.host
            ?: wifiLink.value.gatewayIp
            ?: "192.168.0.1"
        _onboarding.value = OnboardingUiState(
            hostInput = defaultHost,
            probeResult = prefillProbe,
            nameInput = editProfile?.name ?: prefillProbe?.let { buildSuggestedName(it) }.orEmpty(),
            usernameInput = editProfile?.username
                ?: prefillProbe?.model?.defaultUsername
                ?: "admin",
            passwordInput = editProfile?.password.orEmpty(),
            editingProfileId = editProfile?.id,
        )
        _showAddRouterSheet.value = true
        if (prefillProbe == null && editProfile == null) {
            probeOnboardingHost(defaultHost)
        }
    }

    fun closeAddRouter() {
        _showAddRouterSheet.value = false
    }

    fun updateOnboardingHost(host: String) {
        _onboarding.value = _onboarding.value.copy(hostInput = host, probeError = null, saveError = null)
    }

    fun updateOnboardingName(name: String) {
        _onboarding.value = _onboarding.value.copy(nameInput = name, saveError = null)
    }

    fun updateOnboardingUsername(user: String) {
        _onboarding.value = _onboarding.value.copy(usernameInput = user, saveError = null)
    }

    fun updateOnboardingPassword(pass: String) {
        _onboarding.value = _onboarding.value.copy(passwordInput = pass, saveError = null)
    }

    fun probeOnboardingHost(hostOverride: String? = null) {
        val host = (hostOverride ?: _onboarding.value.hostInput).trim()
        if (host.isBlank()) return
        viewModelScope.launch {
            _onboarding.value = _onboarding.value.copy(probing = true, probeError = null)
            val result = repository.probeHost(host)
            result.onSuccess { probe ->
                val cur = _onboarding.value
                val shouldUpdateUser = cur.editingProfileId == null &&
                    (cur.probeResult == null || cur.usernameInput == cur.probeResult.model.defaultUsername)
                _onboarding.value = cur.copy(
                    probing = false,
                    probeResult = probe,
                    probeError = null,
                    nameInput = cur.nameInput.ifBlank { buildSuggestedName(probe) },
                    usernameInput = if (shouldUpdateUser) probe.model.defaultUsername else cur.usernameInput,
                )
            }.onFailure { err ->
                _onboarding.value = _onboarding.value.copy(
                    probing = false,
                    probeResult = null,
                    probeError = err.message ?: "No ZLT router found at $host",
                )
            }
        }
    }

    fun saveOnboardingRouter() {
        val cur = _onboarding.value
        val host = cur.hostInput.trim()
        val user = cur.usernameInput.trim().ifBlank { "admin" }
        val pass = cur.passwordInput
        if (host.isBlank() || pass.isEmpty()) {
            _onboarding.value = cur.copy(saveError = "Enter router IP and password")
            return
        }
        viewModelScope.launch {
            _onboarding.value = cur.copy(saving = true, saveError = null)
            val probe = cur.probeResult ?: repository.probeHost(host).getOrNull()
            val model = probe?.model ?: RouterModel.GENERIC_ZLT
            val displayName = cur.nameInput.trim().ifBlank {
                probe?.let { buildSuggestedName(it) } ?: "Router ($host)"
            }
            val profile = RouterProfile(
                id = cur.editingProfileId ?: UUID.randomUUID().toString(),
                name = displayName,
                host = host,
                username = user,
                password = pass,
                model = model,
                deviceSn = probe?.deviceSn.orEmpty(),
                operatorName = probe?.operatorName.orEmpty(),
                iduModel = probe?.iduModel.orEmpty(),
            )
            val saved = repository.saveAndSelectProfile(profile, verifyLogin = true)
            saved.onSuccess {
                _onboarding.value = _onboarding.value.copy(saving = false, saveError = null)
                _showAddRouterSheet.value = false
                repository.startPolling(3_000L)
            }.onFailure { err ->
                _onboarding.value = _onboarding.value.copy(
                    saving = false,
                    saveError = err.message ?: "Login failed",
                )
            }
        }
    }

    fun refreshNow() {
        viewModelScope.launch {
            repository.refreshHome()
        }
    }

    /** Retries after the router rejected the saved password (automatic logins are paused). */
    fun retryConnection() {
        viewModelScope.launch {
            repository.retryConnection()
        }
    }

    fun editActiveRouter() {
        repository.activeProfile.value?.let { openAddRouter(editProfile = it) }
    }

    fun refreshSignal() {
        viewModelScope.launch {
            repository.refreshSignal()
        }
    }

    fun refreshWifi() {
        viewModelScope.launch {
            repository.refreshWifi()
        }
    }

    fun refreshSms() {
        viewModelScope.launch {
            repository.refreshSms()
        }
    }

    fun toggleMobileData(enabled: Boolean) {
        viewModelScope.launch {
            _busyAction.value = true
            repository.toggleMobileData(enabled)
            _busyAction.value = false
        }
    }

    fun setNetworkMode(modeCode: String) {
        viewModelScope.launch {
            _busyAction.value = true
            repository.setNetworkMode(modeCode)
            _busyAction.value = false
        }
    }

    fun rebootRouter() {
        viewModelScope.launch {
            _busyAction.value = true
            repository.rebootRouter()
            _busyAction.value = false
        }
    }

    fun saveWifi(config: WifiBandConfig, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            _busyAction.value = true
            val res = repository.saveWifiConfig(config)
            _busyAction.value = false
            onDone(res)
        }
    }

    fun sendSms(phone: String, text: String, onDone: (Result<Unit>) -> Unit = {}) {
        viewModelScope.launch {
            _busyAction.value = true
            val res = repository.sendSms(phone, text)
            _busyAction.value = false
            onDone(res)
        }
    }

    fun markSmsRead(index: Int) {
        viewModelScope.launch { repository.markSmsRead(index) }
    }

    fun deleteSms(index: Int?, isOutbox: Boolean, deleteAll: Boolean = false) {
        viewModelScope.launch { repository.deleteSms(index, isOutbox, deleteAll) }
    }

    fun selectProfile(profileId: String) {
        viewModelScope.launch { repository.selectProfile(profileId) }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch { repository.deleteProfile(profileId) }
    }

    fun saveBandLock(state: BandLockState) {
        viewModelScope.launch {
            _busyAction.value = true
            repository.saveBandLock(state)
            _busyAction.value = false
        }
    }

    fun saveCellLock(isNr: Boolean, enabled: Boolean, entries: List<CellLockEntry>) {
        viewModelScope.launch {
            _busyAction.value = true
            repository.saveCellLock(isNr, enabled, entries)
            _busyAction.value = false
        }
    }

    private fun buildSuggestedName(probe: RouterProbeResult): String {
        val op = probe.operatorName.substringBefore("-").trim()
        val dev = probe.boardType.ifBlank { probe.model.displayName }
        return if (op.isNotBlank()) "$op $dev" else dev
    }
}
