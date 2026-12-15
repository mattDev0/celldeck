import Foundation
import SwiftUI
import CellDeckShared

struct OnboardingDraft {
    var hostInput: String = "192.168.0.1"
    var probing: Bool = false
    var probeResult: RouterProbeResult?
    var probeError: String?
    var nameInput: String = ""
    var usernameInput: String = "admin"
    var passwordInput: String = ""
    var saving: Bool = false
    var saveError: String?
    var editingProfileId: String?
}

@MainActor
final class CellDeckStore: ObservableObject {
    private let bridge: CellDeckIosBridge
    private var subscriptions: [FlowCloseable] = []
    private var wifiMonitor: WifiGatewayMonitor?

    @Published var profiles: [RouterProfile] = []
    @Published var activeProfile: RouterProfile?
    @Published var mismatch: RouterMismatch?
    @Published var status: ConnectionStatus = .needsSetup
    @Published var statusMessage: String?
    @Published var capabilities = CellDeckDefaults.shared.capabilities
    @Published var dashboard = CellDeckDefaults.shared.dashboard
    @Published var signal = CellDeckDefaults.shared.signal
    @Published var devices: [ClientDevice] = []
    @Published var wifi = CellDeckDefaults.shared.wifi
    @Published var sms = CellDeckDefaults.shared.sms
    @Published var diagnostics = CellDeckDefaults.shared.diagnostics
    @Published var bandLock: BandLockState?
    @Published var cellLock: CellLockState?
    @Published var banner: String?

    @Published var onboarding = OnboardingDraft()
    @Published var showAddRouterSheet = false
    @Published var busyAction = false

    init() {
        let transport = UrlSessionRouterTransport()
        let persistence = KeychainProfileStore()
        self.bridge = CellDeckIosBridge(transport: transport, persistence: persistence)
        bindFlows()

        let monitor = WifiGatewayMonitor { [weak self] connected in
            guard let self, connected else { return }
            Task { @MainActor in
                try? await self.bridge.onNetworkChanged(gatewayHost: nil)
            }
        }
        self.wifiMonitor = monitor
        monitor.start()

        Task {
            // Use the returned flag: the activeProfile observer may not have delivered yet.
            let hasActiveRouter = (try? await bridge.initialize())?.boolValue ?? false
            if !hasActiveRouter {
                probeOnboardingHost("192.168.0.1")
            } else {
                try? await bridge.refreshHome()
                bridge.startPolling(intervalMs: 3000)
            }
        }
    }

    deinit {
        wifiMonitor?.stop()
        subscriptions.forEach { $0.close() }
        bridge.dispose()
    }

    private func bindFlows() {
        subscriptions = [
            bridge.observeProfiles { [weak self] v in
                Task { @MainActor in self?.profiles = v }
            },
            bridge.observeActiveProfile { [weak self] v in
                Task { @MainActor in self?.activeProfile = v }
            },
            bridge.observeMismatch { [weak self] v in
                Task { @MainActor in self?.mismatch = v }
            },
            bridge.observeStatus { [weak self] v in
                Task { @MainActor in self?.status = v }
            },
            bridge.observeStatusMessage { [weak self] v in
                Task { @MainActor in self?.statusMessage = v }
            },
            bridge.observeCapabilities { [weak self] v in
                Task { @MainActor in self?.capabilities = v }
            },
            bridge.observeDashboard { [weak self] v in
                Task { @MainActor in self?.dashboard = v }
            },
            bridge.observeSignal { [weak self] v in
                Task { @MainActor in self?.signal = v }
            },
            bridge.observeDevices { [weak self] v in
                Task { @MainActor in self?.devices = v }
            },
            bridge.observeWifi { [weak self] v in
                Task { @MainActor in self?.wifi = v }
            },
            bridge.observeSms { [weak self] v in
                Task { @MainActor in self?.sms = v }
            },
            bridge.observeDiagnostics { [weak self] v in
                Task { @MainActor in self?.diagnostics = v }
            },
            bridge.observeBandLock { [weak self] v in
                Task { @MainActor in self?.bandLock = v }
            },
            bridge.observeCellLock { [weak self] v in
                Task { @MainActor in self?.cellLock = v }
            },
            bridge.observeBanner { [weak self] v in
                Task { @MainActor in self?.banner = v }
            },
        ]
    }

    func setActive(_ active: Bool) {
        if active {
            // The poll loop skips ticks while no profile is active, so start it unconditionally.
            bridge.startPolling(intervalMs: 3000)
        } else {
            bridge.stopPolling()
        }
    }

    func openAddRouter(prefillProbe: RouterProbeResult? = nil, editProfile: RouterProfile? = nil) {
        let host = editProfile?.host ?? prefillProbe?.host ?? "192.168.0.1"
        onboarding = OnboardingDraft(
            hostInput: host,
            probeResult: prefillProbe,
            nameInput: editProfile?.name ?? prefillProbe.map { suggestedName($0) } ?? "",
            usernameInput: editProfile?.username ?? prefillProbe?.model.defaultUsername ?? "admin",
            passwordInput: editProfile?.password ?? "",
            editingProfileId: editProfile?.id
        )
        showAddRouterSheet = true
        if prefillProbe == nil && editProfile == nil {
            probeOnboardingHost(host)
        }
    }

    func probeOnboardingHost(_ hostOverride: String? = nil) {
        let host = (hostOverride ?? onboarding.hostInput).trimmingCharacters(in: .whitespacesAndNewlines)
        guard !host.isEmpty else { return }
        onboarding.probing = true
        onboarding.probeError = nil

        Task {
            let outcome = try? await bridge.probeHost(host: host)
            if let probe = outcome?.probe {
                let prevDefault = onboarding.probeResult?.model.defaultUsername
                let shouldUpdateUser = onboarding.editingProfileId == nil &&
                    (onboarding.probeResult == nil || onboarding.usernameInput == prevDefault)
                onboarding.probing = false
                onboarding.probeResult = probe
                onboarding.probeError = nil
                if onboarding.nameInput.trimmingCharacters(in: .whitespaces).isEmpty {
                    onboarding.nameInput = suggestedName(probe)
                }
                if shouldUpdateUser {
                    onboarding.usernameInput = probe.model.defaultUsername
                }
            } else {
                onboarding.probing = false
                onboarding.probeResult = nil
                onboarding.probeError = outcome?.errorMessage ?? "No ZLT router found at \(host)"
            }
        }
    }

    func saveOnboardingRouter() {
        let host = onboarding.hostInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let user = onboarding.usernameInput.trimmingCharacters(in: .whitespacesAndNewlines)
        let pass = onboarding.passwordInput
        guard !host.isEmpty, !pass.isEmpty else {
            onboarding.saveError = "Enter router IP and password"
            return
        }

        onboarding.saving = true
        onboarding.saveError = nil

        Task {
            let probe: RouterProbeResult?
            if let existing = onboarding.probeResult {
                probe = existing
            } else {
                probe = (try? await bridge.probeHost(host: host))?.probe
            }
            let model = probe?.model ?? .genericZlt
            let trimmedName = onboarding.nameInput.trimmingCharacters(in: .whitespacesAndNewlines)
            let finalName = trimmedName.isEmpty ? (probe.map { suggestedName($0) } ?? "Router (\(host))") : trimmedName
            let profile = RouterProfile(
                id: onboarding.editingProfileId ?? UUID().uuidString,
                name: finalName,
                host: host,
                username: user.isEmpty ? "admin" : user,
                password: pass,
                model: model,
                deviceSn: probe?.deviceSn ?? "",
                operatorName: probe?.operatorName ?? "",
                iduModel: probe?.iduModel ?? ""
            )
            let outcome = try? await bridge.saveAndSelectProfile(profile: profile, verifyLogin: true)
            onboarding.saving = false
            if outcome?.ok == true {
                showAddRouterSheet = false
                bridge.startPolling(intervalMs: 3000)
            } else {
                onboarding.saveError = outcome?.errorMessage ?? "Login failed"
            }
        }
    }

    func refreshNow() { Task { try? await bridge.refreshHome() } }

    /// Retries after the router rejected the saved password (automatic logins are paused until then).
    func retryConnection() { Task { try? await bridge.retryConnection() } }

    func editActiveRouter() {
        guard let profile = activeProfile else { return }
        openAddRouter(editProfile: profile)
    }

    func refreshSignal() { Task { try? await bridge.refreshSignal() } }
    func refreshWifi() { Task { _ = try? await bridge.refreshWifi() } }
    func refreshSms() { Task { _ = try? await bridge.refreshSms() } }
    func selectProfile(_ id: String) { Task { try? await bridge.selectProfile(profileId: id) } }
    func deleteProfile(_ id: String) { Task { try? await bridge.deleteProfile(profileId: id) } }
    func clearBanner() { bridge.clearBanner() }

    func toggleMobileData(_ enabled: Bool) {
        Task {
            busyAction = true
            _ = try? await bridge.toggleMobileData(enabled: enabled)
            busyAction = false
        }
    }

    func setNetworkMode(_ modeCode: String) {
        Task {
            busyAction = true
            _ = try? await bridge.setNetworkMode(modeCode: modeCode)
            busyAction = false
        }
    }

    func rebootRouter() {
        Task {
            busyAction = true
            _ = try? await bridge.rebootRouter()
            busyAction = false
        }
    }

    func saveWifi(_ config: WifiBandConfig, onDone: @escaping (ActionOutcome) -> Void) {
        Task {
            busyAction = true
            let result = (try? await bridge.saveWifiConfig(config: config))
                ?? ActionOutcome(ok: false, errorMessage: "Could not verify Wi-Fi settings")
            busyAction = false
            onDone(result)
        }
    }

    func sendSms(phone: String, text: String, onDone: @escaping (ActionOutcome) -> Void) {
        Task {
            busyAction = true
            let res = (try? await bridge.sendSms(phoneNumber: phone, text: text))
                ?? ActionOutcome(ok: false, errorMessage: "Failed to send SMS")
            busyAction = false
            onDone(res)
        }
    }

    func markSmsRead(_ index: Int32) {
        Task { _ = try? await bridge.markSmsRead(index: index) }
    }

    func deleteSms(index: Int32?, isOutbox: Bool, deleteAll: Bool = false) {
        Task {
            let kIndex = index.map { KotlinInt(int: $0) }
            _ = try? await bridge.deleteSms(index: kIndex, isOutbox: isOutbox, deleteAll: deleteAll)
        }
    }

    func startPing(host: String, count: Int32 = 4) {
        bridge.startPing(host: host, count: count)
    }

    func startTraceroute(host: String) {
        bridge.startTraceroute(host: host)
    }

    func stopDiagnostic() { bridge.stopDiagnostic() }
    func clearDiagnostic() { bridge.clearDiagnostic() }

    func saveBandLock(_ state: BandLockState) {
        Task {
            busyAction = true
            _ = try? await bridge.saveBandLock(state: state)
            busyAction = false
        }
    }

    func saveCellLock(isNr: Bool, enabled: Bool, entries: [CellLockEntry]) {
        Task {
            busyAction = true
            _ = try? await bridge.saveCellLock(isNr: isNr, enabled: enabled, entries: entries)
            busyAction = false
        }
    }

    func networkModeOptions(for model: RouterModel, currentCode: String) -> [NetworkModeOption] {
        bridge.networkModeOptions(model: model, currentCode: currentCode)
    }

    func formatWifiQr(_ config: WifiBandConfig) -> String {
        bridge.formatWifiQr(config: config)
    }

    private func suggestedName(_ probe: RouterProbeResult) -> String {
        let op = probe.operatorName.components(separatedBy: "-").first?.trimmingCharacters(in: .whitespaces) ?? ""
        let dev = probe.boardType.isEmpty ? probe.model.displayName : probe.boardType
        return op.isEmpty ? dev : "\(op) \(dev)"
    }
}
