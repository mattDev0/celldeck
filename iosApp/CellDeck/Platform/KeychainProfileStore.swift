import Foundation
import Security
import CellDeckShared

private struct StoredProfileMeta: Codable {
    let id: String
    let name: String
    let host: String
    let username: String
    let modelName: String
    let deviceSn: String
    let operatorName: String
    let iduModel: String
}

final class KeychainProfileStore: IosProfilePersistence {
    private let defaults = UserDefaults.standard
    private let profilesKey = "celldeck.profiles.v1"
    private let activeIdKey = "celldeck.activeProfileId.v1"
    private let service = "dev.mattdev0.celldeck"

    func loadProfiles() async throws -> SavedProfilesSnapshot {
        let activeId = defaults.string(forKey: activeIdKey)
        guard let data = defaults.data(forKey: profilesKey),
              let metas = try? JSONDecoder().decode([StoredProfileMeta].self, from: data) else {
            return SavedProfilesSnapshot(profiles: [], activeId: activeId)
        }
        let profiles = metas.map { meta in
            let pass = readPassword(for: meta.id) ?? ""
            return RouterProfile(
                id: meta.id,
                name: meta.name,
                host: meta.host,
                username: meta.username,
                password: pass,
                model: modelFromName(meta.modelName),
                deviceSn: meta.deviceSn,
                operatorName: meta.operatorName,
                iduModel: meta.iduModel
            )
        }
        return SavedProfilesSnapshot(profiles: profiles, activeId: activeId)
    }

    func saveProfiles(profiles: [RouterProfile], activeId: String?) async throws {
        // Forget the passwords of routers that were removed.
        let keptIds = Set(profiles.map { $0.id })
        for staleId in storedIds() where !keptIds.contains(staleId) {
            deletePassword(for: staleId)
        }
        let metas = profiles.map { p -> StoredProfileMeta in
            writePassword(p.password, for: p.id)
            return StoredProfileMeta(
                id: p.id,
                name: p.name,
                host: p.host,
                username: p.username,
                modelName: nameFromModel(p.model),
                deviceSn: p.deviceSn,
                operatorName: p.operatorName,
                iduModel: p.iduModel
            )
        }
        if let encoded = try? JSONEncoder().encode(metas) {
            defaults.set(encoded, forKey: profilesKey)
        }
        if let activeId {
            defaults.set(activeId, forKey: activeIdKey)
        } else {
            defaults.removeObject(forKey: activeIdKey)
        }
    }

    private func storedIds() -> [String] {
        guard let data = defaults.data(forKey: profilesKey),
              let metas = try? JSONDecoder().decode([StoredProfileMeta].self, from: data) else {
            return []
        }
        return metas.map { $0.id }
    }

    private func deletePassword(for accountId: String) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: accountId,
        ]
        SecItemDelete(query as CFDictionary)
    }

    private func writePassword(_ password: String, for accountId: String) {
        let data = Data(password.utf8)
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: accountId,
        ]
        SecItemDelete(query as CFDictionary)
        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(addQuery as CFDictionary, nil)
    }

    private func readPassword(for accountId: String) -> String? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: accountId,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var result: AnyObject?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private func modelFromName(_ name: String) -> RouterModel {
        switch name.uppercased() {
        case "X17U": return .x17u
        case "X20": return .x20
        case "X17M": return .x17m
        case "S200": return .s200
        case "S200_V8": return .s200V8
        default: return .genericZlt
        }
    }

    private func nameFromModel(_ model: RouterModel) -> String {
        switch model {
        case .x17u: return "X17U"
        case .x20: return "X20"
        case .x17m: return "X17M"
        case .s200: return "S200"
        case .s200V8: return "S200_V8"
        default: return "GENERIC_ZLT"
        }
    }
}
