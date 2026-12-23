import CommonCrypto
import CryptoKit
import Foundation
import Security
import zlib

/// Native crypto and zlib bridge for LX Music (`globalThis.lx.utils`) and Ceru (`@ceru/crypto`, `@ceru/compression`)
/// scripts inside Apple JavaScriptCore. Mirrors Android's `PluginCrypto.kt`.
enum PluginCryptoBridge {
    private static let maxInflatedBytes = 16 * 1024 * 1024

    static func execute(requestJson: String) -> String {
        guard let reqData = requestJson.data(using: .utf8),
              let req = try? JSONSerialization.jsonObject(with: reqData) as? [String: Any],
              let op = req["op"] as? String else {
            return err("bad_request")
        }

        switch op {
        case "md5":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            let digest = Insecure.MD5.hash(data: data)
            return ok(digest.map { String(format: "%02x", $0) }.joined())

        case "sha256":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            let digest = SHA256.hash(data: data)
            return ok(digest.map { String(format: "%02x", $0) }.joined())

        case "sha1":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            let digest = Insecure.SHA1.hash(data: data)
            return ok(digest.map { String(format: "%02x", $0) }.joined())

        case "randomBytes":
            let rawSize = (req["size"] as? NSNumber)?.intValue ?? 0
            let size = max(0, min(65_536, rawSize))
            var bytes = [UInt8](repeating: 0, count: size)
            if size > 0 {
                let status = SecRandomCopyBytes(kSecRandomDefault, size, &bytes)
                if status != errSecSuccess {
                    return err("random_failed")
                }
            }
            return okBase64(Data(bytes))

        case "aesEncrypt":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            let key = extractBytes(req, base64Key: "keyBase64", textKey: "key")
            let iv = extractBytes(req, base64Key: "ivBase64", textKey: "iv")
            let mode = ((req["mode"] as? String) ?? "").lowercased()
            if let result = aesCrypt(encrypt: true, data: data, mode: mode, key: key, iv: iv) {
                return okBase64(result)
            }
            return err("aes_encrypt_failed")

        case "aesDecrypt":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            let key = extractBytes(req, base64Key: "keyBase64", textKey: "key")
            let iv = extractBytes(req, base64Key: "ivBase64", textKey: "iv")
            let mode = ((req["mode"] as? String) ?? "").lowercased()
            if let result = aesCrypt(encrypt: false, data: data, mode: mode, key: key, iv: iv) {
                return okBase64(result)
            }
            return err("aes_decrypt_failed")

        case "rsaEncrypt":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            let pem = (req["key"] as? String) ?? ""
            if let result = rsaEncryptNoPadding(data: data, pem: pem) {
                return okBase64(result)
            }
            return err("rsa_encrypt_failed")

        case "inflate":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            if let result = zlibInflate(data) {
                return okBase64(result)
            }
            return err("inflate_failed")

        case "deflate":
            let data = extractBytes(req, base64Key: "dataBase64", textKey: "text")
            if let result = zlibDeflate(data) {
                return okBase64(result)
            }
            return err("deflate_failed")

        default:
            return err("unsupported_op")
        }
    }

    // MARK: - AES (ECB / CBC / CTR)

    private static func aesCrypt(encrypt: Bool, data: Data, mode: String, key: Data, iv: Data) -> Data? {
        guard key.count == kCCKeySizeAES128 || key.count == kCCKeySizeAES192 || key.count == kCCKeySizeAES256 else {
            return nil
        }
        let operation: CCOperation = encrypt ? CCOperation(kCCEncrypt) : CCOperation(kCCDecrypt)

        if mode.contains("ctr") {
            var paddedIV = Data(count: kCCBlockSizeAES128)
            let copyCount = min(iv.count, kCCBlockSizeAES128)
            if copyCount > 0 {
                paddedIV.replaceSubrange(0..<copyCount, with: iv.prefix(copyCount))
            }
            var cryptor: CCCryptorRef?
            let createStatus = key.withUnsafeBytes { keyPtr in
                paddedIV.withUnsafeBytes { ivPtr in
                    CCCryptorCreateWithMode(
                        operation,
                        CCMode(kCCModeCTR),
                        CCAlgorithm(kCCAlgorithmAES),
                        CCPadding(ccNoPadding),
                        ivPtr.baseAddress,
                        keyPtr.baseAddress,
                        key.count,
                        nil,
                        0,
                        0,
                        CCModeOptions(kCCModeOptionCTR_BE),
                        &cryptor
                    )
                }
            }
            guard createStatus == kCCSuccess, let cryptor else { return nil }
            defer { CCCryptorRelease(cryptor) }

            let outCapacity = data.count + kCCBlockSizeAES128
            var out = Data(count: outCapacity)
            var outMoved = 0
            let updateStatus = out.withUnsafeMutableBytes { outPtr in
                data.withUnsafeBytes { inPtr in
                    CCCryptorUpdate(
                        cryptor,
                        inPtr.baseAddress,
                        data.count,
                        outPtr.baseAddress,
                        outCapacity,
                        &outMoved
                    )
                }
            }
            guard updateStatus == kCCSuccess else { return nil }
            out.count = outMoved
            return out
        }

        let isECB = mode.contains("ecb")
        let options: CCOptions = isECB ? CCOptions(kCCOptionPKCS7Padding | kCCOptionECBMode) : CCOptions(kCCOptionPKCS7Padding)
        var paddedIV = Data(count: kCCBlockSizeAES128)
        let copyCount = min(iv.count, kCCBlockSizeAES128)
        if copyCount > 0 {
            paddedIV.replaceSubrange(0..<copyCount, with: iv.prefix(copyCount))
        }

        let bufferSize = data.count + kCCBlockSizeAES128
        var out = Data(count: bufferSize)
        var outLength = 0

        let status = out.withUnsafeMutableBytes { outPtr in
            data.withUnsafeBytes { dataPtr in
                key.withUnsafeBytes { keyPtr in
                    paddedIV.withUnsafeBytes { ivPtr in
                        CCCrypt(
                            operation,
                            CCAlgorithm(kCCAlgorithmAES),
                            options,
                            keyPtr.baseAddress,
                            key.count,
                            isECB ? nil : ivPtr.baseAddress,
                            dataPtr.baseAddress,
                            data.count,
                            outPtr.baseAddress,
                            bufferSize,
                            &outLength
                        )
                    }
                }
            }
        }
        guard status == kCCSuccess else { return nil }
        out.count = outLength
        return out
    }

    // MARK: - RSA (RSA/ECB/NoPadding with zero left-padding, matching LX)

    private static func rsaEncryptNoPadding(data: Data, pem: String) -> Data? {
        let cleaned = pem
            .replacingOccurrences(of: "-----BEGIN PUBLIC KEY-----", with: "")
            .replacingOccurrences(of: "-----END PUBLIC KEY-----", with: "")
            .replacingOccurrences(of: "-----BEGIN RSA PUBLIC KEY-----", with: "")
            .replacingOccurrences(of: "-----END RSA PUBLIC KEY-----", with: "")
            .filter { !$0.isWhitespace }
        guard let der = Data(base64Encoded: cleaned) else { return nil }

        let attributes: [String: Any] = [
            kSecAttrKeyType as String: kSecAttrKeyTypeRSA,
            kSecAttrKeyClass as String: kSecAttrKeyClassPublic,
        ]
        var cfError: Unmanaged<CFError>?
        let key: SecKey
        if let direct = SecKeyCreateWithData(der as CFData, attributes as CFDictionary, &cfError) {
            key = direct
        } else if let stripped = stripX509PublicKeyHeader(der),
                  let parsed = SecKeyCreateWithData(stripped as CFData, attributes as CFDictionary, &cfError) {
            key = parsed
        } else {
            return nil
        }

        let blockSize = SecKeyGetBlockSize(key)
        guard blockSize > 0, data.count <= blockSize else { return nil }
        var padded = Data(count: blockSize - data.count)
        padded.append(data)

        guard let encrypted = SecKeyCreateEncryptedData(key, .rsaEncryptionRaw, padded as CFData, &cfError) as Data? else {
            return nil
        }
        return encrypted
    }

    /// Strips SubjectPublicKeyInfo (X.509) wrapper around PKCS#1 RSAPublicKey when present.
    private static func stripX509PublicKeyHeader(_ der: Data) -> Data? {
        let bytes = [UInt8](der)
        guard bytes.count > 24, bytes[0] == 0x30 else { return nil }
        // Search for RSA OID 1.2.840.113549.1.1.1 followed by NULL and BIT STRING (0x03)
        let rsaOid: [UInt8] = [0x06, 0x09, 0x2A, 0x86, 0x48, 0x86, 0xF7, 0x0D, 0x01, 0x01, 0x01, 0x05, 0x00]
        guard let oidIndex = findSubsequence(rsaOid, in: bytes) else { return nil }
        var idx = oidIndex + rsaOid.count
        while idx < bytes.count && bytes[idx] != 0x03 { idx += 1 }
        guard idx + 2 < bytes.count, bytes[idx] == 0x03 else { return nil }
        idx += 1
        // Skip ASN.1 length of BIT STRING
        if bytes[idx] & 0x80 != 0 {
            let lenBytes = Int(bytes[idx] & 0x7F)
            idx += 1 + lenBytes
        } else {
            idx += 1
        }
        // Skip unused-bits byte (0x00)
        guard idx < bytes.count, bytes[idx] == 0x00 else { return nil }
        idx += 1
        guard idx < bytes.count else { return nil }
        return Data(bytes[idx...])
    }

    private static func findSubsequence(_ needle: [UInt8], in haystack: [UInt8]) -> Int? {
        guard !needle.isEmpty, haystack.count >= needle.count else { return nil }
        for i in 0...(haystack.count - needle.count) {
            if Array(haystack[i..<(i + needle.count)]) == needle {
                return i
            }
        }
        return nil
    }

    // MARK: - Zlib Deflate / Inflate (RFC 1950)

    private static func zlibInflate(_ input: Data) -> Data? {
        guard !input.isEmpty else { return Data() }
        var stream = z_stream()
        let initStatus = inflateInit_(&stream, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initStatus == Z_OK else { return nil }
        defer { inflateEnd(&stream) }

        var output = Data()
        let chunkSize = 4096
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        let ok: Bool = input.withUnsafeBytes { inPtr in
            guard let base = inPtr.baseAddress?.assumingMemoryBound(to: Bytef.self) else { return false }
            stream.next_in = UnsafeMutablePointer(mutating: base)
            stream.avail_in = uInt(input.count)

            while true {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { bufPtr in
                    stream.next_out = bufPtr.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return zlib.inflate(&stream, Z_NO_FLUSH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(buffer, count: produced)
                    if output.count > maxInflatedBytes { return false }
                }
                if status == Z_STREAM_END { return true }
                if status != Z_OK { return false }
                if stream.avail_in == 0 && produced == 0 { return true }
            }
        }
        return ok ? output : nil
    }

    private static func zlibDeflate(_ input: Data) -> Data? {
        var stream = z_stream()
        let initStatus = deflateInit_(&stream, Z_DEFAULT_COMPRESSION, ZLIB_VERSION, Int32(MemoryLayout<z_stream>.size))
        guard initStatus == Z_OK else { return nil }
        defer { deflateEnd(&stream) }

        var output = Data()
        let chunkSize = 4096
        var buffer = [UInt8](repeating: 0, count: chunkSize)

        let ok: Bool = input.withUnsafeBytes { inPtr in
            if let base = inPtr.baseAddress?.assumingMemoryBound(to: Bytef.self) {
                stream.next_in = UnsafeMutablePointer(mutating: base)
            }
            stream.avail_in = uInt(input.count)

            while true {
                let status: Int32 = buffer.withUnsafeMutableBufferPointer { bufPtr in
                    stream.next_out = bufPtr.baseAddress
                    stream.avail_out = uInt(chunkSize)
                    return zlib.deflate(&stream, Z_FINISH)
                }
                let produced = chunkSize - Int(stream.avail_out)
                if produced > 0 {
                    output.append(buffer, count: produced)
                }
                if status == Z_STREAM_END { return true }
                if status != Z_OK && status != Z_BUF_ERROR { return false }
            }
        }
        return ok ? output : nil
    }

    // MARK: - Helpers

    private static func extractBytes(_ req: [String: Any], base64Key: String, textKey: String) -> Data {
        if let b64 = req[base64Key] as? String, let decoded = Data(base64Encoded: b64) {
            return decoded
        }
        if let text = req[textKey] as? String {
            return Data(text.utf8)
        }
        return Data()
    }

    private static func ok(_ value: String) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: ["value": value]),
              let str = String(data: data, encoding: .utf8) else {
            return "{\"error\":\"encode_failed\"}"
        }
        return str
    }

    private static func okBase64(_ bytes: Data) -> String {
        "{\"base64\":\"\(bytes.base64EncodedString())\"}"
    }

    private static func err(_ message: String) -> String {
        guard let data = try? JSONSerialization.data(withJSONObject: ["error": message]),
              let str = String(data: data, encoding: .utf8) else {
            return "{\"error\":\"crypto_error\"}"
        }
        return str
    }
}
