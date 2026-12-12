package dev.mattdev0.celldeck

import dev.mattdev0.celldeck.domain.CellDeckRepository
import dev.mattdev0.celldeck.domain.ConnectionStatus
import dev.mattdev0.celldeck.domain.ProfilePersistence
import dev.mattdev0.celldeck.domain.WifiQrFormatter
import dev.mattdev0.celldeck.model.BandLockState
import dev.mattdev0.celldeck.model.CellLockEntry
import dev.mattdev0.celldeck.model.CellLockState
import dev.mattdev0.celldeck.model.ClientDevice
import dev.mattdev0.celldeck.model.DashboardState
import dev.mattdev0.celldeck.model.DiagnosticState
import dev.mattdev0.celldeck.model.NetworkModeOption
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
import dev.mattdev0.celldeck.net.RouterHttpTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

interface FlowCloseable {
    fun close()
}

data class ActionOutcome(
    val ok: Boolean,
    val errorMessage: String? = null,
)

data class ProbeOutcome(
    val probe: RouterProbeResult? = null,
    val errorMessage: String? = null,
)

data class SavedProfilesSnapshot(
    val profiles: List<RouterProfile>,
    val activeId: String? = null,
)

interface IosProfilePersistence {
    suspend fun loadProfiles(): SavedProfilesSnapshot
    suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?)
}

/**
 * Empty initial values for Swift, which cannot see Kotlin default arguments.
 */
object CellDeckDefaults {
    val dashboard = DashboardState()
    val signal = SignalState()
    val capabilities = RouterCapabilities()
    val wifi = WifiState()
    val sms = SmsBoxState()
    val diagnostics = DiagnosticState()
}

/**
 * Swift-friendly facade over [CellDeckRepository] without `kotlin.Result` or `Pair` in public signatures.
 *
 * Every call runs on one serial dispatcher, so the repository and router session are never touched
 * by two threads at once (Swift calls arrive on the main actor while polling runs in the background).
 * Suspend functions declare [Throws] so an unexpected Kotlin exception becomes a Swift error
 * instead of terminating the app.
 */
class CellDeckIosBridge(
    transport: RouterHttpTransport,
    persistence: IosProfilePersistence,
    nowMs: () -> Long = ::currentEpochMs,
) {
    constructor(
        transport: RouterHttpTransport,
        persistence: IosProfilePersistence,
    ) : this(transport, persistence, ::currentEpochMs)

    private val serial = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + serial)
    private val repository = CellDeckRepository(
        transport = transport,
        persistence = object : ProfilePersistence {
            override suspend fun loadProfiles(): Pair<List<RouterProfile>, String?> {
                val snap = persistence.loadProfiles()
                return snap.profiles to snap.activeId
            }

            override suspend fun saveProfiles(profiles: List<RouterProfile>, activeId: String?) {
                persistence.saveProfiles(profiles, activeId)
            }
        },
        scope = scope,
        nowMs = nowMs,
    )

    fun observeProfiles(onEach: (List<RouterProfile>) -> Unit): FlowCloseable =
        subscribe(repository.profiles, onEach)

    fun observeActiveProfile(onEach: (RouterProfile?) -> Unit): FlowCloseable =
        subscribe(repository.activeProfile, onEach)

    fun observeMismatch(onEach: (RouterMismatch?) -> Unit): FlowCloseable =
        subscribe(repository.mismatch, onEach)

    fun observeStatus(onEach: (ConnectionStatus) -> Unit): FlowCloseable =
        subscribe(repository.connectionStatus, onEach)

    fun observeStatusMessage(onEach: (String?) -> Unit): FlowCloseable =
        subscribe(repository.statusMessage, onEach)

    fun observeCapabilities(onEach: (RouterCapabilities) -> Unit): FlowCloseable =
        subscribe(repository.capabilities, onEach)

    fun observeDashboard(onEach: (DashboardState) -> Unit): FlowCloseable =
        subscribe(repository.dashboard, onEach)

    fun observeSignal(onEach: (SignalState) -> Unit): FlowCloseable =
        subscribe(repository.signal, onEach)

    fun observeDevices(onEach: (List<ClientDevice>) -> Unit): FlowCloseable =
        subscribe(repository.devices, onEach)

    fun observeWifi(onEach: (WifiState) -> Unit): FlowCloseable =
        subscribe(repository.wifi, onEach)

    fun observeSms(onEach: (SmsBoxState) -> Unit): FlowCloseable =
        subscribe(repository.sms, onEach)

    fun observeDiagnostics(onEach: (DiagnosticState) -> Unit): FlowCloseable =
        subscribe(repository.diagnostics, onEach)

    fun observeBandLock(onEach: (BandLockState?) -> Unit): FlowCloseable =
        subscribe(repository.bandLock, onEach)

    fun observeCellLock(onEach: (CellLockState?) -> Unit): FlowCloseable =
        subscribe(repository.cellLock, onEach)

    fun observeBanner(onEach: (String?) -> Unit): FlowCloseable =
        subscribe(repository.actionBanner, onEach)

    /** Loads saved routers; returns true when one is active. */
    @Throws(Exception::class)
    suspend fun initialize(): Boolean = onSerial {
        repository.initialize()
        repository.activeProfile.value != null
    }

    fun startPolling(intervalMs: Long = 3_000L) = post { repository.startPolling(intervalMs) }

    fun stopPolling() = post { repository.stopPolling() }

    fun clearBanner() = post { repository.clearBanner() }

    @Throws(Exception::class)
    suspend fun probeHost(host: String): ProbeOutcome = onSerial {
        repository.probeHost(host).fold(
            onSuccess = { ProbeOutcome(probe = it) },
            onFailure = { ProbeOutcome(errorMessage = it.message ?: "Router probe failed") },
        )
    }

    @Throws(Exception::class)
    suspend fun saveAndSelectProfile(profile: RouterProfile, verifyLogin: Boolean = true): ActionOutcome =
        onSerial { repository.saveAndSelectProfile(profile, verifyLogin).toOutcome("Failed to save router") }

    @Throws(Exception::class)
    suspend fun selectProfile(profileId: String) = onSerial { repository.selectProfile(profileId) }

    @Throws(Exception::class)
    suspend fun deleteProfile(profileId: String) = onSerial { repository.deleteProfile(profileId) }

    @Throws(Exception::class)
    suspend fun onNetworkChanged(gatewayHost: String?) = onSerial { repository.onNetworkChanged(gatewayHost) }

    @Throws(Exception::class)
    suspend fun refreshHome() = onSerial { repository.refreshHome() }

    @Throws(Exception::class)
    suspend fun retryConnection() = onSerial { repository.retryConnection() }

    @Throws(Exception::class)
    suspend fun refreshSignal() = onSerial { repository.refreshSignal() }

    @Throws(Exception::class)
    suspend fun refreshWifi(): ActionOutcome =
        onSerial { repository.refreshWifi().map { }.toOutcome("Failed to load Wi-Fi settings") }

    @Throws(Exception::class)
    suspend fun saveWifiConfig(config: WifiBandConfig): ActionOutcome =
        onSerial { repository.saveWifiConfig(config).toOutcome("Failed to save Wi-Fi settings") }

    @Throws(Exception::class)
    suspend fun toggleMobileData(enabled: Boolean): ActionOutcome =
        onSerial { repository.toggleMobileData(enabled).toOutcome("Failed to toggle mobile data") }

    @Throws(Exception::class)
    suspend fun setNetworkMode(modeCode: String): ActionOutcome =
        onSerial { repository.setNetworkMode(modeCode).toOutcome("Failed to change network mode") }

    @Throws(Exception::class)
    suspend fun rebootRouter(): ActionOutcome =
        onSerial { repository.rebootRouter().toOutcome("Failed to reboot router") }

    @Throws(Exception::class)
    suspend fun refreshSms(): ActionOutcome =
        onSerial { repository.refreshSms().map { }.toOutcome("Failed to load SMS") }

    @Throws(Exception::class)
    suspend fun markSmsRead(index: Int): ActionOutcome =
        onSerial { repository.markSmsRead(index).toOutcome("Failed to mark SMS read") }

    @Throws(Exception::class)
    suspend fun sendSms(phoneNumber: String, text: String): ActionOutcome =
        onSerial { repository.sendSms(phoneNumber, text).toOutcome("Failed to send SMS") }

    @Throws(Exception::class)
    suspend fun deleteSms(index: Int?, isOutbox: Boolean, deleteAll: Boolean = false): ActionOutcome =
        onSerial { repository.deleteSms(index, isOutbox, deleteAll).toOutcome("Failed to delete SMS") }

    fun startPing(host: String, count: Int = 4) = post { repository.startPing(host, count) }

    fun startTraceroute(host: String) = post { repository.startTraceroute(host) }

    fun stopDiagnostic() = post { repository.stopDiagnostic() }

    fun clearDiagnostic() = post { repository.clearDiagnostic() }

    @Throws(Exception::class)
    suspend fun saveBandLock(state: BandLockState): ActionOutcome =
        onSerial { repository.saveBandLock(state).toOutcome("Failed to update band lock") }

    @Throws(Exception::class)
    suspend fun saveCellLock(isNr: Boolean, enabled: Boolean, entries: List<CellLockEntry>): ActionOutcome =
        onSerial { repository.saveCellLock(isNr, enabled, entries).toOutcome("Failed to update cell lock") }

    fun networkModeOptions(model: RouterModel, currentCode: String): List<NetworkModeOption> =
        NetworkModes.optionsFor(model, currentCode)

    fun formatWifiQr(config: WifiBandConfig): String =
        WifiQrFormatter.format(config)

    fun dispose() {
        scope.cancel()
    }

    private suspend fun <T> onSerial(block: suspend () -> T): T = withContext(serial) { block() }

    private fun post(block: () -> Unit) {
        scope.launch { block() }
    }

    private fun <T> subscribe(flow: StateFlow<T>, onEach: (T) -> Unit): FlowCloseable {
        val job: Job = scope.launch {
            flow.collect { value -> onEach(value) }
        }
        return object : FlowCloseable {
            override fun close() {
                job.cancel()
            }
        }
    }

    private fun Result<Unit>.toOutcome(defaultError: String): ActionOutcome = fold(
        onSuccess = { ActionOutcome(ok = true) },
        onFailure = { ActionOutcome(ok = false, errorMessage = it.message ?: defaultError) },
    )
}
