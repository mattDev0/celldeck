import SwiftUI
import CellDeckShared

func rsrpColor(_ rsrp: KotlinInt?) -> Color {
    guard let val = rsrp?.intValue else { return .secondary }
    if val >= -80 { return .green }
    if val >= -95 { return Color(red: 0.52, green: 0.80, blue: 0.09) }
    if val >= -108 { return .orange }
    return .red
}

func sinrColor(_ sinr: KotlinInt?) -> Color {
    guard let val = sinr?.intValue else { return .secondary }
    if val >= 15 { return .green }
    if val >= 5 { return Color(red: 0.52, green: 0.80, blue: 0.09) }
    if val >= 0 { return .orange }
    return .red
}

func formatMbps(_ mbps: Double) -> String {
    if mbps >= 100.0 { return String(format: "%.0f", mbps) }
    if mbps >= 10.0 { return String(format: "%.1f", mbps) }
    return String(format: "%.2f", mbps)
}

func formatBytesHuman(_ bytes: Int64) -> String {
    if bytes <= 0 { return "0 MB" }
    let gb = Double(bytes) / (1024.0 * 1024.0 * 1024.0)
    if gb >= 1.0 { return String(format: "%.2f GB", gb) }
    let mb = Double(bytes) / (1024.0 * 1024.0)
    return String(format: "%.0f MB", mb)
}

func formatMbHuman(_ mb: KotlinDouble?) -> String {
    guard let val = mb?.doubleValue else { return "—" }
    if val >= 1024.0 { return String(format: "%.1f GB", val / 1024.0) }
    return String(format: "%.0f MB", val)
}

func formatUptimeSeconds(_ seconds: Int64) -> String {
    if seconds <= 0 { return "—" }
    let d = seconds / 86400
    let h = (seconds % 86400) / 3600
    let m = (seconds % 3600) / 60
    if d > 0 { return "\(d)d \(h)h" }
    if h > 0 { return "\(h)h \(m)m" }
    return "\(m)m"
}

struct DeckCard<Content: View>: View {
    var tint: Color = Color(.secondarySystemGroupedBackground)
    @ViewBuilder var content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            content()
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(tint)
        .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
}

struct PillBadge: View {
    let text: String
    var background: Color = Color(.tertiarySystemFill)
    var foreground: Color = .primary
    var systemImage: String? = nil

    var body: some View {
        HStack(spacing: 4) {
            if let systemImage {
                Image(systemName: systemImage)
                    .font(.caption2.weight(.semibold))
            }
            Text(text)
                .font(.caption.weight(.semibold))
                .lineLimit(1)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 5)
        .background(background)
        .foregroundStyle(foreground)
        .clipShape(Capsule())
    }
}

struct MetricColumn: View {
    let label: String
    let value: String
    var valueColor: Color = .primary

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label)
                .font(.caption)
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Text(value.isEmpty ? "—" : value)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(valueColor)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct NetworkModeSheet: View {
    @EnvironmentObject private var store: CellDeckStore
    @Environment(\.dismiss) private var dismiss

    let model: RouterModel
    let currentCode: String

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(store.networkModeOptions(for: model, currentCode: currentCode), id: \.code) { option in
                        let selected = option.code.caseInsensitiveCompare(currentCode) == .orderedSame
                        Button {
                            store.setNetworkMode(option.code)
                            dismiss()
                        } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(option.label)
                                        .font(.body.weight(.medium))
                                        .foregroundStyle(.primary)
                                    Text(option.shortLabel)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if selected {
                                    Image(systemName: "checkmark")
                                        .font(.body.weight(.semibold))
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                        }
                        .disabled(store.busyAction || selected)
                    }
                } footer: {
                    Text("Switching network mode briefly reconnects the cellular modem.")
                }
            }
            .navigationTitle("Network Mode")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Close") { dismiss() }
                }
            }
        }
        .presentationDetents([.medium])
    }
}
