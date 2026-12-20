import SwiftUI
import CellDeckShared

enum ToolsSection: String, CaseIterable, Identifiable {
    case pingTrace = "Ping & Trace"
    case sms = "SMS"
    case routerInfo = "Router"

    var id: String { rawValue }
}

struct ToolsView: View {
    @EnvironmentObject private var store: CellDeckStore
    @Binding var selectedSection: ToolsSection

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                Picker("Tools", selection: $selectedSection) {
                    ForEach(ToolsSection.allCases) { sec in
                        if sec == .sms && store.sms.unreadCount > 0 {
                            Text("SMS (\(store.sms.unreadCount))").tag(sec)
                        } else {
                            Text(sec.rawValue).tag(sec)
                        }
                    }
                }
                .pickerStyle(.segmented)
                .padding(.horizontal, 16)
                .padding(.top, 8)

                ScrollView {
                    VStack(spacing: 12) {
                        switch selectedSection {
                        case .pingTrace: PingTracePane()
                        case .sms: SmsPane()
                        case .routerInfo: RouterInfoPane()
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 20)
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("Tools")
        }
    }
}

private struct PingTracePane: View {
    @EnvironmentObject private var store: CellDeckStore
    @State private var isTrace = false
    @State private var hostInput = "8.8.8.8"
    @State private var countInput = "4"

    var body: some View {
        DeckCard {
            Picker("Mode", selection: $isTrace) {
                Text("Ping").tag(false)
                Text("Traceroute").tag(true)
            }
            .pickerStyle(.segmented)

            HStack(spacing: 8) {
                ForEach(["8.8.8.8", "1.1.1.1", "google.com"], id: \.self) { preset in
                    Button(preset) { hostInput = preset }
                        .buttonStyle(.bordered)
                        .tint(hostInput == preset ? Color.accentColor : .secondary)
                        .font(.caption)
                }
            }

            HStack {
                TextField("Host or IP", text: $hostInput)
                    .textFieldStyle(.roundedBorder)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                if !isTrace {
                    TextField("Count", text: $countInput)
                        .textFieldStyle(.roundedBorder)
                        .keyboardType(.numberPad)
                        .frame(width: 72)
                }
            }

            HStack {
                Button {
                    if isTrace {
                        store.startTraceroute(host: hostInput)
                    } else {
                        store.startPing(host: hostInput, count: Int32(countInput) ?? 4)
                    }
                } label: {
                    Label("Run", systemImage: "play.fill")
                }
                .buttonStyle(.borderedProminent)
                .disabled(store.diagnostics.running || hostInput.trimmingCharacters(in: .whitespaces).isEmpty)

                if store.diagnostics.running {
                    Button { store.stopDiagnostic() } label: {
                        Label("Stop", systemImage: "stop.fill")
                    }
                    .buttonStyle(.bordered)
                } else if !store.diagnostics.rawOutput.isEmpty {
                    Button("Clear") { store.clearDiagnostic() }
                }
            }
        }

        if let summary = store.diagnostics.summary {
            HStack(spacing: 8) {
                if let avg = summary.avgMs {
                    PillBadge(text: String(format: "Avg %.1f ms", avg.doubleValue))
                }
                if let min = summary.minMs {
                    PillBadge(text: String(format: "Min %.1f ms", min.doubleValue))
                }
                PillBadge(text: "\(summary.lossPercent)% loss")
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }

        if !store.diagnostics.rawOutput.isEmpty || store.diagnostics.errorMessage != nil {
            DeckCard {
                if store.diagnostics.running {
                    HStack(spacing: 8) {
                        ProgressView()
                        Text("Running on router...").font(.caption)
                    }
                }
                Text(store.diagnostics.errorMessage ?? store.diagnostics.rawOutput)
                    .font(.system(.caption, design: .monospaced))
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }
}

private struct SmsPane: View {
    @EnvironmentObject private var store: CellDeckStore
    @State private var showOutbox = false
    @State private var showCompose = false
    @State private var selectedMessage: SmsMessage?

    private var messages: [SmsMessage] {
        showOutbox ? store.sms.outbox : store.sms.inbox
    }

    var body: some View {
        HStack {
            Picker("Mailbox", selection: $showOutbox) {
                Text("Inbox (\(store.sms.inbox.count))").tag(false)
                Text("Outbox (\(store.sms.outbox.count))").tag(true)
            }
            .pickerStyle(.segmented)

            Button { store.refreshSms() } label: {
                Image(systemName: "arrow.clockwise")
            }
            .buttonStyle(.bordered)

            Button { showCompose = true } label: {
                Image(systemName: "square.and.pencil")
            }
            .buttonStyle(.borderedProminent)
            .disabled(store.sms.outboxFull || store.sms.unavailableReason != nil)
        }
        .onAppear { store.refreshSms() }

        if messages.isEmpty {
            DeckCard {
                Text(store.sms.unavailableReason ?? (showOutbox ? "Outbox is empty." : "Inbox is empty."))
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }
        } else {
            ForEach(messages, id: \.index) { msg in
                Button {
                    selectedMessage = msg
                    if !msg.isRead { store.markSmsRead(msg.index) }
                } label: {
                    DeckCard {
                        HStack {
                            if !msg.isRead {
                                Circle().fill(Color.accentColor).frame(width: 8, height: 8)
                            }
                            Text(msg.phoneNumber)
                                .font(.headline)
                                .foregroundStyle(.primary)
                            Spacer()
                            Text(msg.timestamp)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        Text(msg.body)
                            .font(.subheadline)
                            .foregroundStyle(.primary)
                            .lineLimit(3)
                            .multilineTextAlignment(.leading)
                    }
                }
                .buttonStyle(.plain)
            }
        }

        Color.clear.frame(height: 0)
            .sheet(item: Binding(
                get: { selectedMessage.map { SmsSelection(msg: $0) } },
                set: { selectedMessage = $0?.msg }
            )) { item in
                NavigationStack {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 12) {
                            Text(item.msg.timestamp).font(.caption).foregroundStyle(.secondary)
                            Text(item.msg.body).font(.body)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(20)
                    }
                    .navigationTitle(item.msg.phoneNumber)
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .destructiveAction) {
                            Button("Delete", role: .destructive) {
                                store.deleteSms(index: item.msg.index, isOutbox: item.msg.isOutbox)
                                selectedMessage = nil
                            }
                        }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Done") { selectedMessage = nil }
                        }
                    }
                }
            }
            .sheet(isPresented: $showCompose) {
                ComposeSmsSheet()
            }
    }
}

private struct SmsSelection: Identifiable {
    let msg: SmsMessage
    var id: Int32 { msg.index }
}

private struct ComposeSmsSheet: View {
    @EnvironmentObject private var store: CellDeckStore
    @Environment(\.dismiss) private var dismiss
    @State private var phone = ""
    @State private var text = ""
    @State private var errorMsg: String?

    var body: some View {
        NavigationStack {
            Form {
                TextField("Recipient Number", text: $phone)
                    .keyboardType(.phonePad)
                TextField("Message", text: $text, axis: .vertical)
                    .lineLimit(4...8)
                if let errorMsg {
                    Text(errorMsg).foregroundStyle(.red).font(.caption)
                }
            }
            .navigationTitle("Send SMS")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Send") {
                        store.sendSms(phone: phone, text: text) { outcome in
                            if outcome.ok {
                                dismiss()
                            } else {
                                errorMsg = outcome.errorMessage ?? "Failed to send SMS"
                            }
                        }
                    }
                    .disabled(store.busyAction || phone.isEmpty || text.isEmpty)
                }
            }
        }
    }
}

private struct RouterInfoPane: View {
    @EnvironmentObject private var store: CellDeckStore
    @State private var pendingDelete: RouterProfile?

    var body: some View {
        DeckCard {
            HStack {
                Text("Saved Routers").font(.headline)
                Spacer()
                Button {
                    store.openAddRouter()
                } label: {
                    Label("Add", systemImage: "plus")
                }
                .buttonStyle(.bordered)
            }

            ForEach(Array(store.profiles.enumerated()), id: \.element.id) { idx, profile in
                if idx > 0 { Divider() }
                let isActive = profile.id == store.activeProfile?.id
                HStack {
                    Button {
                        store.selectProfile(profile.id)
                    } label: {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text(profile.name).font(.headline).foregroundStyle(.primary)
                                if isActive { PillBadge(text: "Active") }
                            }
                            Text("\(profile.model.displayName) · \(profile.host) · \(profile.username)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .buttonStyle(.plain)

                    Spacer()

                    Button {
                        store.openAddRouter(editProfile: profile)
                    } label: {
                        Image(systemName: "pencil")
                    }
                    if store.profiles.count > 1 {
                        Button(role: .destructive) {
                            pendingDelete = profile
                        } label: {
                            Image(systemName: "trash")
                        }
                    }
                }
            }
        }

        let info = store.dashboard.deviceInfo
        DeckCard {
            Text("Hardware & Firmware").font(.headline)
            HStack {
                MetricColumn(label: "ODU", value: info.boardType)
                MetricColumn(label: "ODU FW", value: info.firmwareVersion)
            }
            if !info.iduModel.isEmpty || !info.iduFirmwareVersion.isEmpty {
                HStack {
                    MetricColumn(label: "IDU", value: info.iduModel)
                    MetricColumn(label: "IDU FW", value: info.iduFirmwareVersion)
                }
            }
            HStack {
                MetricColumn(label: "WAN IP", value: store.dashboard.wanIp)
                MetricColumn(label: "LAN IP", value: store.dashboard.lanIp)
            }
            HStack {
                MetricColumn(label: "IMEI", value: info.imei)
                MetricColumn(label: "SIM Slot", value: info.simSlot)
            }
            if !info.iccid.isEmpty {
                MetricColumn(label: "ICCID", value: info.iccid)
            }
            if !info.eid.isEmpty {
                MetricColumn(label: "eSIM EID", value: info.eid)
            }
        }
        .alert(
            "Remove \(pendingDelete?.name ?? "router")?",
            isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }),
            presenting: pendingDelete
        ) { profile in
            Button("Remove", role: .destructive) { store.deleteProfile(profile.id) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("CellDeck forgets this router and its saved password. You can add it again later.")
        }
    }
}
