import Foundation
import Security
import ListenTimeCore

/// Stores the serialized account snapshot in the iOS Keychain, strictly bound to this device
/// (never synced via iCloud Keychain or iTunes backups).
final class KeychainAccountStore: NSObject, RawAccountStorage {
    private let service = "io.github.marckuku.listentime.accounts"
    private let account = "snapshot.v1"

    func readSnapshot() -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne,
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        if status == errSecItemNotFound {
            return nil
        }
        guard status == errSecSuccess, let data = item as? Data else {
            // Return invalid non-empty marker? Better: Keychain transient failure should not silently
            // impersonate a clean install; returning empty data triggers decode failure in codec if needed.
            return Data([0xFF])
        }
        return data
    }

    func writeSnapshot(bytes: Data) -> Bool {
        let baseQuery: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
        ]
        let attributes: [String: Any] = [
            kSecValueData as String: bytes,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]

        let updateStatus = SecItemUpdate(baseQuery as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess {
            return true
        }
        if updateStatus == errSecItemNotFound {
            var addQuery = baseQuery
            attributes.forEach { addQuery[$0.key] = $0.value }
            let addStatus = SecItemAdd(addQuery as CFDictionary, nil)
            return addStatus == errSecSuccess
        }
        return false
    }
}
