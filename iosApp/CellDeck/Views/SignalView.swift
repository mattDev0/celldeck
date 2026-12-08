import SwiftUI
import CellDeckShared

struct SignalView: View {
    @EnvironmentObject private var store: CellDeckStore
    @State private var showModeSheet = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    DeckCard {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("Network Mode").font(.headline)
                                Text(store.signal.networkModeLabel.isEmpty ? "Automatic" : store.signal.networkModeLabel)
                                    .font(.subheadline)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button("Change") {
                                showModeSheet = true
                            }
                            .buttonStyle(.bordered)
                            .disabled(store.busyAction)
                        }
                    }

                    if store.signal.nr.hasData {
                        RadioMetricsCard(title: "5G NR", radio: store.signal.nr)
                    }
                    if store.signal.lte.hasData {
                        RadioMetricsCard(title: "4G LTE Anchor", radio: store.signal.lte)
                    }
                    if !store.signal.nr.hasData && !store.signal.lte.hasData {
                        DeckCard {
                            Text("No cellular RF telemetry available yet.")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                    }

                    if !store.signal.neighbours.isEmpty {
                        DeckCard {
                            Text("Neighbour Cells (\(store.signal.neighbours.count))")
                                .font(.headline)
                            ForEach(Array(store.signal.neighbours.enumerated()), id: \.offset) { idx, cell in
                                if idx > 0 { Divider() }
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("\(cell.rat) · PCI \(cell.pci.isEmpty ? "—" : cell.pci)")
                                            .font(.subheadline.weight(.semibold))
                                        Text("Freq \(cell.frequency.isEmpty ? "—" : cell.frequency)")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Text(cell.rsrpDbm.map { "\($0.intValue) dBm" } ?? "—")
                                        .font(.subheadline.weight(.semibold).monospacedDigit())
                                        .foregroundStyle(rsrpColor(cell.rsrpDbm))
                                }
                            }
                        }
                    }

                    if store.capabilities.bandLockSupported, let bandLock = store.bandLock, !bandLock.restricted {
                        BandLockCard(state: bandLock)
                            .id(bandLock.hash)
                    }

                    if store.capabilities.cellLockSupported, let cellLock = store.cellLock, !cellLock.restricted {
                        CellLockCard(
                            isNr: true,
                            lockEnabled: cellLock.nrLockEnabled,
                            status: cellLock.nrStatus,
                            saved: cellLock.nrEntries.first,
                            current: CellLockEntry(
                                band: cellLock.currentNrBand,
                                freq: cellLock.currentNrFreq,
                                pci: cellLock.currentNrPci
                            ),
                            requiresReboot: cellLock.requiresReboot
                        )
                        .id("nr-\(cellLock.hash)")
                        CellLockCard(
                            isNr: false,
                            lockEnabled: cellLock.lteLockEnabled,
                            status: cellLock.lteStatus,
                            saved: cellLock.lteEntries.first,
                            current: CellLockEntry(band: "", freq: cellLock.currentLteFreq, pci: cellLock.currentLtePci),
                            requiresReboot: cellLock.requiresReboot
                        )
                        .id("lte-\(cellLock.hash)")
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Radio & Signal")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button { store.refreshSignal() } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                }
            }
            .onAppear { store.refreshSignal() }
            .sheet(isPresented: $showModeSheet) {
                NetworkModeSheet(
                    model: store.activeProfile?.model ?? .genericZlt,
                    currentCode: store.signal.networkModeCode
                )
            }
        }
    }
}

private struct RadioMetricsCard: View {
    let title: String
    let radio: RadioMetrics

    var body: some View {
        DeckCard {
            HStack {
                Text(title).font(.headline)
                Spacer()
                if !radio.band.isEmpty {
                    PillBadge(
                        text: radio.band,
                        background: Color.accentColor.opacity(0.18),
                        foreground: Color.accentColor
                    )
                }
                if !radio.bandwidthMhz.isEmpty {
                    PillBadge(text: "\(radio.bandwidthMhz) MHz")
                }
            }

            HStack {
                MetricColumn(label: "RSRP", value: radio.rsrpDbm.map { "\($0.intValue) dBm" } ?? "—", valueColor: rsrpColor(radio.rsrpDbm))
                MetricColumn(label: "SINR", value: radio.sinrDb.map { "\($0.intValue) dB" } ?? "—", valueColor: sinrColor(radio.sinrDb))
                MetricColumn(label: "RSRQ", value: radio.rsrqDb.map { "\($0.intValue) dB" } ?? "—")
                MetricColumn(label: "RSSI", value: radio.rssiDbm.map { "\($0.intValue) dBm" } ?? "—")
            }

            Divider()

            HStack {
                MetricColumn(label: "PCI", value: radio.pci)
                MetricColumn(label: "Freq", value: radio.earfcnOrArfcn)
                MetricColumn(label: "CQI", value: radio.cqi)
                MetricColumn(label: "Rank", value: radio.rank)
            }

            HStack {
                let mcs = (radio.dlMcs.isEmpty && radio.ulMcs.isEmpty) ? "—" : "\(radio.dlMcs.isEmpty ? "-" : radio.dlMcs) / \(radio.ulMcs.isEmpty ? "-" : radio.ulMcs)"
                let qam = (radio.dlQam.isEmpty && radio.ulQam.isEmpty) ? "—" : "\(radio.dlQam.isEmpty ? "-" : radio.dlQam) / \(radio.ulQam.isEmpty ? "-" : radio.ulQam)"
                MetricColumn(label: "DL / UL MCS", value: mcs)
                MetricColumn(label: "QAM", value: qam)
                MetricColumn(label: "BLER", value: radio.bler.isEmpty ? "—" : "\(radio.bler)%")
            }

            if !radio.enbId.isEmpty || !radio.cellId.isEmpty || !radio.mimo.isEmpty {
                HStack {
                    if !radio.enbId.isEmpty { MetricColumn(label: "eNodeB", value: radio.enbId) }
                    if !radio.cellId.isEmpty { MetricColumn(label: "Cell ID", value: radio.cellId) }
                    if !radio.mimo.isEmpty { MetricColumn(label: "MIMO", value: radio.mimo) }
                }
            }
        }
    }
}

private struct BandLockCard: View {
    @EnvironmentObject private var store: CellDeckStore
    let state: BandLockState
    @State private var nrEnabled: Bool
    @State private var lteEnabled: Bool
    @State private var nrSelected: Set<Int32>
    @State private var lteSelected: Set<Int32>
    @State private var confirm = false

    init(state: BandLockState) {
        self.state = state
        _nrEnabled = State(initialValue: state.band5gEnabled)
        _lteEnabled = State(initialValue: state.band4gEnabled)
        _nrSelected = State(initialValue: Set(state.locked5gBands.map { $0.int32Value }))
        _lteSelected = State(initialValue: Set(state.locked4gBands.map { $0.int32Value }))
    }

    private var draft: BandLockState {
        BandLockState(
            band4gEnabled: lteEnabled,
            supported4gBands: state.supported4gBands,
            locked4gBands: Set(lteSelected.map { KotlinInt(int: $0) }),
            band5gEnabled: nrEnabled,
            supported5gBands: state.supported5gBands,
            locked5gBands: Set(nrSelected.map { KotlinInt(int: $0) }),
            restricted: false
        )
    }

    private var error: String? { InputRules.shared.bandLockError(state: draft) }

    var body: some View {
        DeckCard {
            Text("Band Lock").font(.headline)
            if !state.supported5gBands.isEmpty {
                Toggle("5G NR bands", isOn: $nrEnabled)
                if nrEnabled {
                    BandChips(bands: state.supported5gBands, prefix: "n", selected: $nrSelected)
                }
            }
            if !state.supported4gBands.isEmpty {
                Toggle("4G LTE bands", isOn: $lteEnabled)
                if lteEnabled {
                    BandChips(bands: state.supported4gBands, prefix: "B", selected: $lteSelected)
                }
            }
            if let error {
                Text(error).font(.caption).foregroundStyle(.red)
            }
            Button {
                confirm = true
            } label: {
                Text("Apply band lock").frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .disabled(store.busyAction || draft == state || error != nil)
        }
        .alert("Apply band lock?", isPresented: $confirm) {
            Button("Apply") { store.saveBandLock(draft) }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The router re-attaches to the network, so the internet drops for a few seconds.")
        }
    }
}

private struct BandChips: View {
    let bands: [KotlinInt]
    let prefix: String
    @Binding var selected: Set<Int32>

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack {
                ForEach(bands, id: \.self) { band in
                    let val = band.int32Value
                    let picked = selected.contains(val)
                    Button("\(prefix)\(val)") {
                        if picked { selected.remove(val) } else { selected.insert(val) }
                    }
                    .buttonStyle(.bordered)
                    .tint(picked ? Color.accentColor : .secondary)
                }
            }
        }
    }
}

/// Locks the modem to one physical cell: 5G NR (band + ARFCN + PCI) or 4G LTE (EARFCN + PCI).
private struct CellLockCard: View {
    @EnvironmentObject private var store: CellDeckStore
    let isNr: Bool
    let lockEnabled: Bool
    let status: String
    let saved: CellLockEntry?
    let current: CellLockEntry
    let requiresReboot: Bool

    @State private var enabled: Bool
    @State private var band: String
    @State private var freq: String
    @State private var pci: String
    @State private var confirm = false

    init(
        isNr: Bool,
        lockEnabled: Bool,
        status: String,
        saved: CellLockEntry?,
        current: CellLockEntry,
        requiresReboot: Bool
    ) {
        self.isNr = isNr
        self.lockEnabled = lockEnabled
        self.status = status
        self.saved = saved
        self.current = current
        self.requiresReboot = requiresReboot
        let initial = saved ?? current
        _enabled = State(initialValue: lockEnabled)
        _band = State(initialValue: initial.band)
        _freq = State(initialValue: initial.freq)
        _pci = State(initialValue: initial.pci)
    }

    private var entry: CellLockEntry {
        CellLockEntry(
            band: band.trimmingCharacters(in: .whitespaces),
            freq: freq.trimmingCharacters(in: .whitespaces),
            pci: pci.trimmingCharacters(in: .whitespaces)
        )
    }

    private var error: String? {
        InputRules.shared.cellLockError(isNr: isNr, enabled: enabled, entries: [entry])
    }

    private var changed: Bool { enabled != lockEnabled || (enabled && entry != saved) }

    var body: some View {
        DeckCard {
            Toggle(isOn: $enabled) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(isNr ? "5G cell lock" : "4G cell lock").font(.headline)
                    if !status.isEmpty {
                        Text(status).font(.caption).foregroundStyle(.secondary)
                    }
                }
            }

            if enabled {
                HStack {
                    if isNr {
                        TextField("Band", text: $band)
                            .textFieldStyle(.roundedBorder)
                            .keyboardType(.numberPad)
                    }
                    TextField(isNr ? "ARFCN" : "EARFCN", text: $freq)
                        .textFieldStyle(.roundedBorder)
                        .keyboardType(.numberPad)
                    TextField("PCI", text: $pci)
                        .textFieldStyle(.roundedBorder)
                        .keyboardType(.numberPad)
                }
                if !current.freq.isEmpty && !current.pci.isEmpty {
                    Button("Use current cell (\(current.freq) / PCI \(current.pci))") {
                        band = current.band
                        freq = current.freq
                        pci = current.pci
                    }
                    .font(.caption)
                }
                if let error {
                    Text(error).font(.caption).foregroundStyle(.red)
                }
            }

            Button {
                confirm = true
            } label: {
                Text(enabled ? "Apply cell lock" : "Remove cell lock").frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .disabled(store.busyAction || !changed || error != nil)
        }
        .alert(enabled ? "Lock to this cell?" : "Remove the cell lock?", isPresented: $confirm) {
            Button(enabled ? "Lock" : "Remove") {
                store.saveCellLock(isNr: isNr, enabled: enabled, entries: enabled ? [entry] : [])
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The internet drops while the router re-attaches to the network."
                + (requiresReboot ? " The router restarts to apply it." : ""))
        }
    }
}
