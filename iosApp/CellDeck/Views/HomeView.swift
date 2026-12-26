import SwiftUI
import UniformTypeIdentifiers
import CellDeckShared

struct HomeView: View {
    @EnvironmentObject private var store: CellDeckStore
    let onOpenDevices: () -> Void
    let onOpenLocks: () -> Void
    let onOpenFullPingTrace: () -> Void

    @State private var showProfileSwitcher = false
    @State private var showMobileDataConfirm = false
    @State private var showNetworkModeSheet = false
    @State private var showWifiSheet = false
    @State private var showQuickPingSheet = false
    @State private var showRebootConfirm = false

    private var isConnected: Bool { store.status == .connected }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    if let mismatch = store.mismatch {
                        DeckCard(tint: Color.red.opacity(0.15)) {
                            Label("New router detected: \(mismatch.detectedProbe.boardType)", systemImage: "exclamationmark.triangle.fill")
                                .font(.headline)
                                .foregroundStyle(.red)
                            Text(mismatch.reason)
                                .font(.subheadline)
                            if let existing = store.profiles.first(where: {
                                $0.model == mismatch.detectedProbe.model && $0.host == mismatch.detectedProbe.host
                            }) {
                                Button("Switch to \(existing.name)") {
                                    store.selectProfile(existing.id)
                                }
                                .buttonStyle(.borderedProminent)
                            } else {
                                Button("Connect \(mismatch.detectedProbe.boardType)") {
                                    store.openAddRouter(prefillProbe: mismatch.detectedProbe)
                                }
                                .buttonStyle(.borderedProminent)
                            }
                        }
                    } else if store.status != .connected, let msg = store.statusMessage {
                        DeckCard(tint: Color.orange.opacity(0.15)) {
                            Text(msg)
                                .font(.subheadline)
                            if store.status == .authError || store.status == .lockoutCooldown {
                                HStack {
                                    Button("Retry") { store.retryConnection() }
                                        .buttonStyle(.borderedProminent)
                                    Button("Edit password") { store.editActiveRouter() }
                                        .buttonStyle(.bordered)
                                }
                            }
                        }
                    }

                    // Connection Hero Card
                    DeckCard {
                        HStack {
                            HStack(spacing: 6) {
                                PillBadge(
                                    text: isConnected && !store.dashboard.networkType.isEmpty
                                        ? store.dashboard.networkType
                                        : store.status.label,
                                    background: Color.accentColor.opacity(0.18),
                                    foreground: Color.accentColor,
                                    systemImage: "cellularbars"
                                )
                                if !store.dashboard.operatorName.isEmpty {
                                    PillBadge(text: store.dashboard.operatorName)
                                }
                            }
                            Spacer()
                            if let rsrp = store.dashboard.nrRsrpDbm ?? store.dashboard.lteRsrpDbm {
                                Text("\(rsrp.intValue) dBm")
                                    .font(.headline.monospacedDigit())
                                    .foregroundStyle(rsrpColor(rsrp))
                            }
                        }

                        let bands = [store.dashboard.lteBands, store.dashboard.nrBand]
                            .filter { !$0.isEmpty }
                            .joined(separator: " + ")
                        Text(bands.isEmpty ? "Waiting for radio telemetry..." : bands)
                            .font(.title2.bold())

                        let sub = [
                            store.dashboard.totalBandwidthLabel,
                            store.dashboard.wanIp.isEmpty ? "" : "WAN \(store.dashboard.wanIp)",
                            store.dashboard.onlineDuration.isEmpty ? "" : "Online \(store.dashboard.onlineDuration)",
                        ].filter { !$0.isEmpty }.joined(separator: " · ")
                        if !sub.isEmpty {
                            Text(sub)
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }

                        HStack(spacing: 12) {
                            if let nrRsrp = store.dashboard.nrRsrpDbm {
                                MetricColumn(label: "5G RSRP", value: "\(nrRsrp.intValue) dBm", valueColor: rsrpColor(nrRsrp))
                            }
                            if let nrSinr = store.dashboard.nrSinrDb {
                                MetricColumn(label: "5G SINR", value: "\(nrSinr.intValue) dB", valueColor: sinrColor(nrSinr))
                            }
                            if let lteRsrp = store.dashboard.lteRsrpDbm {
                                MetricColumn(label: "4G RSRP", value: "\(lteRsrp.intValue) dBm", valueColor: rsrpColor(lteRsrp))
                            }
                        }
                    }

                    // Live Speed & Usage
                    DeckCard {
                        HStack(spacing: 16) {
                            VStack(alignment: .leading, spacing: 2) {
                                Label("Download", systemImage: "arrow.down")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                HStack(alignment: .firstTextBaseline, spacing: 4) {
                                    Text(formatMbps(store.dashboard.downMbps))
                                        .font(.title.bold().monospacedDigit())
                                    Text("Mbps")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)

                            VStack(alignment: .leading, spacing: 2) {
                                Label("Upload", systemImage: "arrow.up")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                HStack(alignment: .firstTextBaseline, spacing: 4) {
                                    Text(formatMbps(store.dashboard.upMbps))
                                        .font(.title.bold().monospacedDigit())
                                    Text("Mbps")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }

                        Divider()

                        HStack {
                            MetricColumn(label: "Session RX", value: formatBytesHuman(store.dashboard.sessionRxBytes))
                            MetricColumn(label: "Session TX", value: formatBytesHuman(store.dashboard.sessionTxBytes))
                            MetricColumn(label: "Monthly", value: formatMbHuman(store.dashboard.monthlyTotalMb))
                        }
                    }

                    // Quick Access Grid
                    Text("Quick Access")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.leading, 4)

                    LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                        QuickAccessTile(
                            title: "Mobile Data",
                            subtitle: store.dashboard.mobileDataEnabled ? "Connected" : "Paused",
                            systemImage: "antenna.radiowaves.left.and.right",
                            active: store.dashboard.mobileDataEnabled,
                            disabled: store.busyAction || !isConnected
                        ) {
                            showMobileDataConfirm = true
                        }

                        QuickAccessTile(
                            title: "Network Mode",
                            subtitle: NetworkModes.shared.shortLabelFor(code: store.dashboard.networkModeCode).isEmpty
                                ? "Auto"
                                : NetworkModes.shared.shortLabelFor(code: store.dashboard.networkModeCode),
                            systemImage: "slider.horizontal.3",
                            active: false,
                            disabled: store.busyAction || !isConnected
                        ) {
                            showNetworkModeSheet = true
                        }

                        QuickAccessTile(
                            title: "Wi-Fi",
                            subtitle: wifiSubtitle,
                            systemImage: "qrcode",
                            active: store.dashboard.wifi5Enabled || store.dashboard.wifi24Enabled,
                            disabled: !isConnected
                        ) {
                            store.refreshWifi()
                            showWifiSheet = true
                        }

                        QuickAccessTile(
                            title: "Quick Ping",
                            subtitle: "Test 8.8.8.8",
                            systemImage: "waveform.path.ecg",
                            active: false,
                            disabled: !isConnected
                        ) {
                            showQuickPingSheet = true
                            store.startPing(host: "8.8.8.8", count: 4)
                        }

                        QuickAccessTile(
                            title: "Reboot",
                            subtitle: "Restart router",
                            systemImage: "arrow.clockwise.circle",
                            active: false,
                            disabled: store.busyAction || !isConnected
                        ) {
                            showRebootConfirm = true
                        }

                        if store.capabilities.anyLockSupported {
                            QuickAccessTile(
                                title: "Band / Cell Lock",
                                subtitle: "Lock LTE & 5G",
                                systemImage: "lock",
                                active: false,
                                disabled: !isConnected
                            ) {
                                onOpenLocks()
                            }
                        }
                    }

                    // Compact Health Strip
                    DeckCard {
                        HStack {
                            MetricColumn(
                                label: "ODU Temp",
                                value: store.dashboard.temperatureC.map { "\($0.intValue)°C" } ?? "—"
                            )
                            MetricColumn(
                                label: "CPU",
                                value: store.dashboard.cpuPercent.map { "\(Int($0.doubleValue))%" } ?? "—"
                            )
                            MetricColumn(
                                label: "Uptime",
                                value: formatUptimeSeconds(store.dashboard.uptimeSeconds)
                            )
                            Button(action: onOpenDevices) {
                                Label("\(store.dashboard.connectedCount)", systemImage: "laptopcomputer.and.iphone")
                                    .font(.subheadline.weight(.semibold).monospacedDigit())
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(Color(.tertiarySystemFill))
                                    .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            }
            .background(Color(.systemGroupedBackground))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        showProfileSwitcher = true
                    } label: {
                        HStack(spacing: 6) {
                            Circle()
                                .fill(statusColor)
                                .frame(width: 8, height: 8)
                            Text(store.activeProfile?.name ?? "CellDeck")
                                .font(.headline)
                                .foregroundStyle(.primary)
                            Image(systemName: "chevron.down")
                                .font(.caption2.weight(.bold))
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        store.refreshNow()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                }
            }
            .alert(
                store.dashboard.mobileDataEnabled ? "Pause Mobile Data?" : "Enable Mobile Data?",
                isPresented: $showMobileDataConfirm
            ) {
                Button(
                    store.dashboard.mobileDataEnabled ? "Pause Data" : "Enable",
                    role: store.dashboard.mobileDataEnabled ? .destructive : nil
                ) {
                    store.toggleMobileData(!store.dashboard.mobileDataEnabled)
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text(
                    store.dashboard.mobileDataEnabled
                        ? "Turning off mobile data will disconnect all devices on this router from the internet until re-enabled."
                        : "Reconnect this router to the cellular network?"
                )
            }
            .alert("Reboot \(store.activeProfile?.name ?? "Router")?", isPresented: $showRebootConfirm) {
                Button("Reboot", role: .destructive) {
                    store.rebootRouter()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("Connected Wi-Fi and cellular sessions will drop for ~2 minutes while the router restarts.")
            }
            .sheet(isPresented: $showProfileSwitcher) {
                ProfileSwitcherSheet()
            }
            .sheet(isPresented: $showNetworkModeSheet) {
                NetworkModeSheet(
                    model: store.activeProfile?.model ?? .genericZlt,
                    currentCode: store.dashboard.networkModeCode
                )
            }
            .sheet(isPresented: $showWifiSheet) {
                WifiSheet()
            }
            .sheet(isPresented: $showQuickPingSheet, onDismiss: { store.stopDiagnostic() }) {
                QuickPingSheet(onOpenFull: onOpenFullPingTrace)
            }
        }
    }

    private var wifiSubtitle: String {
        let parts = [
            store.dashboard.wifi5Enabled ? "5G" : nil,
            store.dashboard.wifi24Enabled ? "2.4G" : nil,
        ].compactMap { $0 }
        return parts.isEmpty ? "Off" : parts.joined(separator: " + ")
    }

    private var statusColor: Color {
        switch store.status {
        case .connected: return .green
        case .connecting: return .orange
        case .needsSetup: return .gray
        default: return .red
        }
    }
}

private struct QuickAccessTile: View {
    let title: String
    let subtitle: String
    let systemImage: String
    let active: Bool
    let disabled: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: systemImage)
                    .font(.body.weight(.semibold))
                    .foregroundStyle(active ? Color.accentColor : .primary)
                    .frame(width: 22)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.82)
                    Text(subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 13)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(active ? Color.accentColor.opacity(0.16) : Color(.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .buttonStyle(.plain)
        .disabled(disabled)
        .opacity(disabled ? 0.55 : 1.0)
    }
}

private struct ProfileSwitcherSheet: View {
    @EnvironmentObject private var store: CellDeckStore
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List {
                ForEach(store.profiles, id: \.id) { profile in
                    let active = profile.id == store.activeProfile?.id
                    Button {
                        dismiss()
                        store.selectProfile(profile.id)
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(profile.name).font(.headline).foregroundStyle(.primary)
                                Text("\(profile.model.displayName) · \(profile.host)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if active {
                                Image(systemName: "checkmark")
                                    .foregroundStyle(Color.accentColor)
                            }
                        }
                    }
                }
                Button {
                    dismiss()
                    store.openAddRouter()
                } label: {
                    Label("Add Another Router", systemImage: "plus.circle.fill")
                }
            }
            .navigationTitle("Saved Routers")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

private struct WifiSheet: View {
    @EnvironmentObject private var store: CellDeckStore
    @Environment(\.dismiss) private var dismiss
    @State private var show5g = true
    @State private var saveOutcome: ActionOutcome?
    @State private var saveAttempt = 0

    private var verifiesSave: Bool {
        store.activeProfile?.model.commands.wifiConfigStatus != nil
    }

    private func clearSaveOutcome() {
        saveAttempt += 1
        saveOutcome = nil
    }

    private func reload() {
        clearSaveOutcome()
        store.refreshWifi()
    }

    private var selectedBand: WifiBandConfig? {
        show5g ? (store.wifi.band5 ?? store.wifi.band24) : (store.wifi.band24 ?? store.wifi.band5)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    if store.wifi.band5 == nil && store.wifi.band24 == nil {
                        VStack(spacing: 12) {
                            if let loadError = store.wifi.loadError {
                                Text("Couldn't load Wi-Fi settings: \(loadError)")
                                    .font(.subheadline)
                                    .foregroundStyle(.red)
                                    .multilineTextAlignment(.center)
                            } else {
                                ProgressView()
                            }
                            Button("Retry", action: reload)
                                .buttonStyle(.bordered)
                        }
                        .padding(.vertical, 32)
                    } else {
                        if store.wifi.band5 != nil && store.wifi.band24 != nil {
                            Picker("Band", selection: $show5g) {
                                Text("5 GHz").tag(true)
                                Text("2.4 GHz").tag(false)
                            }
                            .pickerStyle(.segmented)
                            .onChange(of: show5g) { _, _ in clearSaveOutcome() }
                        }
                        if let band = selectedBand {
                            // A new identity resets the editor's fields whenever the router reports new settings.
                            WifiBandEditor(
                                band: band,
                                shared: verifiesSave && band.sharesNetwork,
                                canChangeSharing: store.wifi.canChangeSharing(band: band),
                                canSwitchRadio: store.wifi.canSwitchRadio(band: band),
                                bothBandsOn: store.wifi.bothBandsOn,
                                saveOutcome: verifiesSave || saveOutcome?.ok == false ? saveOutcome : nil,
                                onEdit: clearSaveOutcome
                            ) { config in
                                clearSaveOutcome()
                                let attempt = saveAttempt
                                store.saveWifi(config) { if attempt == saveAttempt { saveOutcome = $0 } }
                            }
                                .id("\(band.is5GHz)|\(band.enabled)|\(band.ssid)|\(band.password)|\(band.broadcastSsid)|\(band.wifiSames)")
                        }
                    }
                }
                .padding(16)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Wi-Fi")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        reload()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .accessibilityLabel("Reload Wi-Fi settings")
                }
            }
        }
    }
}

private struct WifiBandEditor: View {
    @EnvironmentObject private var store: CellDeckStore
    let band: WifiBandConfig
    let shared: Bool
    let canChangeSharing: Bool
    let canSwitchRadio: Bool
    let bothBandsOn: Bool
    let saveOutcome: ActionOutcome?
    let onEdit: () -> Void
    let onSave: (WifiBandConfig) -> Void

    @State private var radioOn: Bool
    @State private var ssid: String
    @State private var password: String
    @State private var broadcast: Bool
    @State private var sharing: Bool
    @State private var showPassword = false
    @State private var confirmSave = false

    init(
        band: WifiBandConfig,
        shared: Bool,
        canChangeSharing: Bool,
        canSwitchRadio: Bool,
        bothBandsOn: Bool,
        saveOutcome: ActionOutcome?,
        onEdit: @escaping () -> Void,
        onSave: @escaping (WifiBandConfig) -> Void
    ) {
        self.band = band
        self.shared = shared
        self.canChangeSharing = canChangeSharing
        self.canSwitchRadio = canSwitchRadio
        self.bothBandsOn = bothBandsOn
        self.saveOutcome = saveOutcome
        self.onEdit = onEdit
        self.onSave = onSave
        _radioOn = State(initialValue: band.enabled)
        _ssid = State(initialValue: band.ssid)
        _password = State(initialValue: band.password)
        _broadcast = State(initialValue: band.broadcastSsid)
        _sharing = State(initialValue: band.sharesNetwork)
    }

    private var bandLabel: String { band.is5GHz ? "5 GHz" : "2.4 GHz" }

    private var edited: WifiBandConfig {
        WifiBandConfig(
            is5GHz: band.is5GHz,
            enabled: radioOn,
            ssid: ssid == band.ssid ? ssid : ssid.trimmingCharacters(in: .whitespaces),
            password: password,
            broadcastSsid: broadcast,
            authType: band.authType,
            wifiSames: sharing == band.sharesNetwork ? band.wifiSames : (sharing ? "1" : "0"),
            wifiWmm: band.wifiWmm,
            channel: band.channel
        )
    }

    private var ssidError: String? { InputRules.shared.ssidError(ssid: edited.ssid) }
    private var passwordError: String? {
        InputRules.shared.wifiPasswordError(authType: band.authType, password: password)
    }
    private var changed: Bool { edited != band }
    private var turningOff: Bool { band.enabled && !radioOn }
    private var sharingChanged: Bool { sharing != band.sharesNetwork }
    private var sharingHint: String {
        if band.sharesNetwork { return "Turn this off and save to switch 2.4 GHz or 5 GHz on or off." }
        return bothBandsOn
            ? "Devices choose between 2.4 GHz and 5 GHz by themselves."
            : "Turn on both bands to use this."
    }
    private var credentialsChanged: Bool { edited.ssid != band.ssid || edited.password != band.password }

    var body: some View {
        VStack(spacing: 14) {
            DeckCard {
                Toggle(isOn: $radioOn) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("\(bandLabel) network").font(.headline)
                        if !canSwitchRadio {
                            Text("Locked while both bands share one network.")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                }
                .disabled(!canSwitchRadio)

                VStack(alignment: .leading, spacing: 4) {
                    TextField("Network name", text: $ssid)
                        .textFieldStyle(.roundedBorder)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    if let ssidError {
                        Text(ssidError).font(.caption).foregroundStyle(.red)
                    }
                }

                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Group {
                            if showPassword {
                                TextField("Password", text: $password)
                            } else {
                                SecureField("Password", text: $password)
                            }
                        }
                        .textFieldStyle(.roundedBorder)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        Button {
                            showPassword.toggle()
                        } label: {
                            Image(systemName: showPassword ? "eye.slash" : "eye")
                        }
                        .accessibilityLabel(showPassword ? "Hide password" : "Show password")
                    }
                    if let passwordError {
                        Text(passwordError).font(.caption).foregroundStyle(.red)
                    }
                }

                Toggle("Broadcast network name", isOn: $broadcast)

                if canChangeSharing {
                    Toggle(isOn: $sharing) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Same network for both bands")
                            Text(sharingHint).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .disabled(!band.sharesNetwork && !bothBandsOn)
                }

                Button {
                    confirmSave = true
                } label: {
                    Text("Save changes").frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .disabled(!changed || ssidError != nil || passwordError != nil || store.busyAction)
                if let result = saveOutcome {
                    Text(result.ok ? "Wi-Fi settings confirmed" : (result.errorMessage ?? "Could not verify Wi-Fi settings"))
                        .font(.footnote)
                        .foregroundStyle(result.ok ? Color.secondary : Color.red)
                }
            }
            .disabled(store.busyAction)
            .onChange(of: edited) { _, _ in if changed && !store.busyAction { onEdit() } }

            DeckCard {
                VStack(spacing: 10) {
                    Text("Scan to join").font(.headline)
                    QrCodeView(payload: store.formatWifiQr(band))
                    Text(band.ssid).font(.subheadline)
                    if !band.password.isEmpty {
                        Button {
                            copySecret(band.password)
                        } label: {
                            Label("Copy password", systemImage: "doc.on.doc")
                        }
                        .buttonStyle(.bordered)
                    }
                }
                .frame(maxWidth: .infinity)
            }
        }
        .alert(turningOff ? "Turn off \(bandLabel) Wi-Fi?" : "Apply Wi-Fi changes?", isPresented: $confirmSave) {
            Button(turningOff ? "Turn off" : "Apply", role: turningOff ? .destructive : nil) {
                onSave(edited)
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            if sharingChanged && sharing {
                Text("Both bands will use this network's name and password. Wi-Fi restarts, and devices on the other band must rejoin.")
            } else if sharingChanged {
                Text("2.4 GHz and 5 GHz become separate networks. Wi-Fi restarts, and some devices may need to rejoin.")
            } else if turningOff && shared && credentialsChanged {
                Text("This turns off \(bandLabel) Wi-Fi and disconnects its devices, possibly including this phone. Devices on the other band must rejoin with the new name or password.")
            } else if turningOff && shared && broadcast != band.broadcastSsid {
                Text("This turns off \(bandLabel) Wi-Fi and disconnects its devices, possibly including this phone. Name broadcasting also changes on the other band.")
            } else if turningOff {
                Text("Devices on the \(bandLabel) network, possibly including this phone, will disconnect.")
            } else if shared && credentialsChanged {
                Text("This changes the shared network on both bands. Devices must rejoin with the new name or password.")
            } else if shared && broadcast != band.broadcastSsid {
                Text("This changes name broadcasting on both bands.")
            } else if credentialsChanged {
                Text("The \(bandLabel) network restarts. Devices must rejoin with the new name or password.")
            } else {
                Text("The \(bandLabel) network restarts and connected devices drop for a few seconds.")
            }
        }
    }

    /// Copies the password to this device only and clears it from the clipboard after two minutes.
    private func copySecret(_ secret: String) {
        UIPasteboard.general.setItems(
            [[UTType.plainText.identifier: secret]],
            options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(120)]
        )
    }
}

private struct QuickPingSheet: View {
    @EnvironmentObject private var store: CellDeckStore
    @Environment(\.dismiss) private var dismiss
    let onOpenFull: () -> Void

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 12) {
                if let summary = store.diagnostics.summary {
                    HStack(spacing: 8) {
                        if let avg = summary.avgMs {
                            PillBadge(text: String(format: "Avg %.1f ms", avg.doubleValue))
                        }
                        PillBadge(text: "\(summary.lossPercent)% loss")
                        PillBadge(text: "\(summary.received)/\(summary.transmitted) rx")
                    }
                }

                ScrollView {
                    Text(store.diagnostics.errorMessage ?? (store.diagnostics.rawOutput.isEmpty ? "Starting ping..." : store.diagnostics.rawOutput))
                        .font(.system(.caption, design: .monospaced))
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                }
                .background(Color(.secondarySystemGroupedBackground))
                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                HStack {
                    Button("Open Full Ping & Trace") {
                        dismiss()
                        onOpenFull()
                    }
                    Spacer()
                    Button("Re-run") {
                        store.startPing(host: "8.8.8.8", count: 4)
                    }
                    .buttonStyle(.bordered)
                }
            }
            .padding(16)
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Quick Ping · \(store.diagnostics.targetHost)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Close") {
                        store.stopDiagnostic()
                        dismiss()
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}
