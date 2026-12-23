import CryptoKit
import Foundation
@preconcurrency import JavaScriptCore

enum PluginCallError: LocalizedError {
    case unavailable
    case timeout
    case empty
    case jsException(String)

    var errorDescription: String? {
        switch self {
        case .unavailable: return NSLocalizedString("music.error.plugin_unavailable", comment: "")
        case .timeout: return NSLocalizedString("music.error.timeout", comment: "")
        case .empty: return NSLocalizedString("music.error.empty", comment: "")
        case .jsException(let msg): return msg
        }
    }
}

/// Loads bundled JS runtimes once and creates isolated JavaScriptCore plugin hosts
/// supporting MusicFree, LX Music (`lx`), and Ceru v2/v3 (`ceru`) plugins.
final class MusicFreeJSRuntime {
    let http = PluginHttpBridge()
    private let cacheLock = NSLock()
    private var packagesJS: String?
    private var hostScripts: [PluginProtocol: String] = [:]
    private let storageDirURL: URL

    init() {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.storageDirURL = appSupport.appendingPathComponent("ListenTime/plugin-storage", isDirectory: true)
    }

    func detectProtocol(code: String) -> PluginProtocol {
        let head = String(code.prefix(16_384))
        // Ceru v2/v3 single-file container exports `exports.manifest` with `manifestVersion: 2 | 3`
        if matches(head, pattern: #"\b(?:module\.)?exports\.manifest\s*="#),
           matches(head, pattern: #"["']?manifestVersion["']?\s*:\s*[23]\b"#) {
            return .ceru
        }

        // LX custom source: globalThis.lx / lx.EVENT_NAMES / @name JSDoc without MusicFree exports
        let hasMusicFreeExport = matches(head, pattern: #"\bplatform\s*:\s*["'][^"']+["']"#)
            || matches(code, pattern: #"\bmodule\.exports\b"#)
        let hasLxGlobal = matches(code, pattern: #"\b(?:globalThis|window|global)\.lx\b|\blx\.EVENT_NAMES\b|\blx\.on\s*\(|\blx\.send\s*\("#)
        let hasLxHeader = matches(head, pattern: #"^\s*/\*\*[\s\S]*?@name\s+\S+"#, options: [.anchorsMatchLines])
        let hasLxEventOrAccess = matches(code, pattern: #"\bEVENT_NAMES\b|\binited\b|\blx\s*[\[.]"#)
        if hasLxGlobal || (hasLxHeader && (!hasMusicFreeExport || hasLxEventOrAccess)) {
            return .lx
        }
        return .musicFree
    }

    func makeHost(
        code: String,
        protocolType: PluginProtocol? = nil,
        storageKey: String? = nil,
        variablesProvider: @escaping () -> [String: String]
    ) -> MusicFreePluginHost {
        let resolvedProtocol = protocolType ?? detectProtocol(code: code)
        let prelude = loadPrelude(for: resolvedProtocol)
        let storageFileURL: URL? = storageKey.flatMap { key in
            guard !key.isEmpty else { return nil }
            let safe = key.replacingOccurrences(of: #"[^a-zA-Z0-9._-]"#, with: "_", options: .regularExpression)
            return storageDirURL.appendingPathComponent("\(safe).json")
        }
        return MusicFreePluginHost(
            code: code,
            protocolType: resolvedProtocol,
            prelude: prelude,
            http: http,
            storageFileURL: storageFileURL,
            variablesProvider: variablesProvider
        )
    }

    private func loadPrelude(for protocolType: PluginProtocol) -> String {
        cacheLock.lock()
        defer { cacheLock.unlock() }
        if packagesJS == nil {
            packagesJS = readBundledJS(named: "packages") ?? ""
        }
        if hostScripts[protocolType] == nil {
            let fileName: String
            switch protocolType {
            case .musicFree: fileName = "host"
            case .lx: fileName = "lx_host"
            case .ceru: fileName = "ceru_host"
            }
            hostScripts[protocolType] = readBundledJS(named: fileName) ?? ""
        }
        let pkgs = packagesJS ?? ""
        let host = hostScripts[protocolType] ?? ""
        guard !pkgs.isEmpty, !host.isEmpty else { return "" }
        return pkgs + "\n;\n" + host
    }

    private func readBundledJS(named name: String) -> String? {
        if let url = Bundle.main.url(forResource: name, withExtension: "js", subdirectory: "musicfree"),
           let text = try? String(contentsOf: url, encoding: .utf8) {
            return text
        }
        if let url = Bundle.main.url(forResource: name, withExtension: "js"),
           let text = try? String(contentsOf: url, encoding: .utf8) {
            return text
        }
        return nil
    }

    private func matches(_ text: String, pattern: String, options: NSRegularExpression.Options = []) -> Bool {
        guard let regex = try? NSRegularExpression(pattern: pattern, options: options) else { return false }
        let range = NSRange(text.startIndex..., in: text)
        return regex.firstMatch(in: text, range: range) != nil
    }
}

/// One music plugin (MusicFree / LX / Ceru) running in its own Apple JavaScriptCore `JSVirtualMachine`
/// on a dedicated serial queue. Supports both sync and async `__mfLoad()` and async `__mfCall()`.
final class MusicFreePluginHost: @unchecked Sendable {
    private static let callTimeoutSeconds: TimeInterval = 30
    private static let declaredFields: Set<String> = [
        "primaryKey", "cacheControl", "defaultSearchType", "supportedSearchType", "hints"
    ]

    private let code: String
    let protocolType: PluginProtocol
    private let prelude: String
    private let http: PluginHttpBridge
    private let storageFileURL: URL?
    private let variablesProvider: () -> [String: String]
    private let queue: DispatchQueue

    private var vm: JSVirtualMachine?
    private var context: JSContext?
    private var loadedInfo: PluginInfo?

    let hash: String

    init(
        code: String,
        protocolType: PluginProtocol,
        prelude: String,
        http: PluginHttpBridge,
        storageFileURL: URL?,
        variablesProvider: @escaping () -> [String: String]
    ) {
        self.code = code
        self.protocolType = protocolType
        self.prelude = prelude
        self.http = http
        self.storageFileURL = storageFileURL
        self.variablesProvider = variablesProvider
        self.hash = Self.sha256Hex(code)
        self.queue = DispatchQueue(label: "io.github.marckuku.listentime.plugin.\(String(self.hash.prefix(8)))")
    }

    func load() async -> PluginInfo {
        await withCheckedContinuation { continuation in
            let stateLock = NSLock()
            var finished = false
            func finish(_ info: PluginInfo) {
                stateLock.lock()
                guard !finished else {
                    stateLock.unlock()
                    return
                }
                finished = true
                stateLock.unlock()
                continuation.resume(returning: info)
            }

            queue.asyncAfter(deadline: .now() + Self.callTimeoutSeconds) { [weak self] in
                guard let self else { return }
                let failed = self.failedInfo(message: "timeout")
                stateLock.lock()
                let alreadyDone = finished
                stateLock.unlock()
                if !alreadyDone {
                    self.unmountOnQueue()
                    self.loadedInfo = failed
                    finish(failed)
                }
            }

            queue.async { [weak self] in
                guard let self else {
                    finish(PluginInfo(
                        platform: "", version: nil, appVersion: nil, author: nil, description: nil, srcUrl: nil,
                        methods: [], variables: [], declared: [:], hash: "", error: .cannotParse, message: "deallocated"
                    ))
                    return
                }
                if let existing = self.loadedInfo {
                    finish(existing)
                    return
                }
                self.mountOnQueue { info in
                    self.loadedInfo = info
                    finish(info)
                }
            }
        }
    }

    func call(method: String, args: [JSONValue]) async throws -> JSONValue? {
        let info = await load()
        guard info.usable, info.methodSet.contains(method) else {
            return nil
        }
        let argsAny = args.map { $0.toAny() }
        guard let argsData = try? JSONSerialization.data(withJSONObject: argsAny),
              let argsJson = String(data: argsData, encoding: .utf8) else {
            throw PluginCallError.jsException("Failed to serialize arguments")
        }

        let replyJson: String = try await withCheckedThrowingContinuation { continuation in
            let stateLock = NSLock()
            var finished = false
            func finish(_ result: Result<String, Error>) {
                stateLock.lock()
                guard !finished else {
                    stateLock.unlock()
                    return
                }
                finished = true
                stateLock.unlock()
                continuation.resume(with: result)
            }

            queue.asyncAfter(deadline: .now() + Self.callTimeoutSeconds) {
                finish(.failure(PluginCallError.timeout))
            }

            queue.async { [weak self] in
                guard let self, let ctx = self.context else {
                    finish(.failure(PluginCallError.unavailable))
                    return
                }
                ctx.exception = nil
                guard let fn = ctx.objectForKeyedSubscript("__mfCall"),
                      let promise = fn.call(withArguments: [method, argsJson]) else {
                    let err = ctx.exception?.toString() ?? "Missing __mfCall"
                    finish(.failure(PluginCallError.jsException(err)))
                    return
                }
                if let exc = ctx.exception {
                    finish(.failure(PluginCallError.jsException(exc.toString() ?? "JS error")))
                    return
                }

                let onResolve: @convention(block) (JSValue) -> Void = { value in
                    finish(.success(value.toString() ?? "{}"))
                }
                let onReject: @convention(block) (JSValue) -> Void = { reason in
                    let message = reason.objectForKeyedSubscript("message")?.toString()
                        ?? reason.toString()
                        ?? "Plugin error"
                    finish(.failure(PluginCallError.jsException(message)))
                }
                promise.invokeMethod("then", withArguments: [
                    unsafeBitCast(onResolve, to: AnyObject.self),
                    unsafeBitCast(onReject, to: AnyObject.self),
                ])
            }
        }

        guard let data = replyJson.data(using: .utf8),
              let parsed = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw PluginCallError.empty
        }
        if parsed["missing"] != nil {
            return nil
        }
        return JSONValue.fromAny(parsed["value"])
    }

    func close() async {
        await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                self?.unmountOnQueue()
                self?.loadedInfo = nil
                continuation.resume()
            }
        }
    }

    // MARK: - Private (always runs on `queue`)

    private func mountOnQueue(completion: @escaping (PluginInfo) -> Void) {
        guard !prelude.isEmpty else {
            completion(failedInfo(message: "Plugin runtime assets missing"))
            return
        }
        let newVM = JSVirtualMachine()
        guard let ctx = JSContext(virtualMachine: newVM) else {
            completion(failedInfo(message: "Failed to initialize JSContext"))
            return
        }
        self.vm = newVM
        self.context = ctx

        var lastException: String?
        ctx.exceptionHandler = { _, exception in
            lastException = exception?.toString()
        }

        ctx.setObject(reportedMusicFreeVersion, forKeyedSubscript: "__mfAppVersion" as NSString)

        let logBlock: @convention(block) (String, String) -> Void = { _, _ in }
        ctx.setObject(unsafeBitCast(logBlock, to: AnyObject.self), forKeyedSubscript: "__mfLog" as NSString)

        let varsBlock: @convention(block) () -> String = { [weak self] in
            let vars = self?.variablesProvider() ?? [:]
            guard let data = try? JSONSerialization.data(withJSONObject: vars),
                  let text = String(data: data, encoding: .utf8) else {
                return "{}"
            }
            return text
        }
        ctx.setObject(unsafeBitCast(varsBlock, to: AnyObject.self), forKeyedSubscript: "__mfUserVariables" as NSString)

        let sourceBlock: @convention(block) () -> String = { [weak self] in
            self?.code ?? ""
        }
        ctx.setObject(unsafeBitCast(sourceBlock, to: AnyObject.self), forKeyedSubscript: "__mfSource" as NSString)

        let cryptoBlock: @convention(block) (String) -> String = { requestJson in
            PluginCryptoBridge.execute(requestJson: requestJson)
        }
        ctx.setObject(unsafeBitCast(cryptoBlock, to: AnyObject.self), forKeyedSubscript: "__lxCrypto" as NSString)

        let storageGetBlock: @convention(block) () -> String = { [weak self] in
            self?.readStorage() ?? "{}"
        }
        ctx.setObject(unsafeBitCast(storageGetBlock, to: AnyObject.self), forKeyedSubscript: "__ceruStorageGet" as NSString)

        let storageSetBlock: @convention(block) (String) -> Void = { [weak self] content in
            self?.writeStorage(content)
        }
        ctx.setObject(unsafeBitCast(storageSetBlock, to: AnyObject.self), forKeyedSubscript: "__ceruStorageSet" as NSString)

        let httpBlock: @convention(block) (String) -> JSValue? = { [weak self, weak ctx] requestJson in
            guard let self, let ctx else { return nil }
            return JSValue(newPromiseIn: ctx) { resolve, _ in
                Task {
                    let reply = await self.http.execute(requestJson: requestJson)
                    self.queue.async {
                        _ = resolve?.call(withArguments: [reply])
                    }
                }
            }
        }
        ctx.setObject(unsafeBitCast(httpBlock, to: AnyObject.self), forKeyedSubscript: "__mfHttp" as NSString)

        let delayBlock: @convention(block) (Double) -> JSValue? = { [weak self, weak ctx] ms in
            guard let self, let ctx else { return nil }
            let delaySeconds = max(0, ms / 1000.0)
            return JSValue(newPromiseIn: ctx) { resolve, _ in
                self.queue.asyncAfter(deadline: .now() + delaySeconds) {
                    _ = resolve?.call(withArguments: [])
                }
            }
        }
        ctx.setObject(unsafeBitCast(delayBlock, to: AnyObject.self), forKeyedSubscript: "__mfDelay" as NSString)

        ctx.evaluateScript(prelude)
        if let err = lastException {
            unmountOnQueue()
            completion(failedInfo(message: err))
            return
        }

        // Support both synchronous (MusicFree) and async (LX / Ceru) __mfLoad() via Promise.resolve(__mfLoad()).
        guard let promise = ctx.evaluateScript("Promise.resolve(__mfLoad())") else {
            let err = lastException ?? "Invalid __mfLoad"
            unmountOnQueue()
            completion(failedInfo(message: err))
            return
        }
        if let err = lastException {
            unmountOnQueue()
            completion(failedInfo(message: err))
            return
        }

        let onResolve: @convention(block) (JSValue) -> Void = { [weak self] value in
            guard let self else { return }
            let info = self.parseLoadReply(value.toString())
            if !info.usable {
                self.unmountOnQueue()
            }
            completion(info)
        }
        let onReject: @convention(block) (JSValue) -> Void = { [weak self] reason in
            guard let self else { return }
            let message = reason.objectForKeyedSubscript("message")?.toString() ?? reason.toString() ?? "Load failed"
            self.unmountOnQueue()
            completion(self.failedInfo(message: message))
        }
        promise.invokeMethod("then", withArguments: [
            unsafeBitCast(onResolve, to: AnyObject.self),
            unsafeBitCast(onReject, to: AnyObject.self),
        ])
    }

    private func parseLoadReply(_ replyText: String?) -> PluginInfo {
        guard let replyText,
              let replyData = replyText.data(using: .utf8),
              let rootAny = try? JSONSerialization.jsonObject(with: replyData) as? [String: Any] else {
            return failedInfo(message: "Invalid __mfLoad response")
        }

        let root = JSONValue.fromAny(rootAny).objectValue ?? [:]
        let platform = root["platform"]?.strictString ?? ""
        let displayName = root["displayName"]?.strictString ?? platform
        let resolvedProtocol = root["protocol"]?.strictString.flatMap(PluginProtocol.init(rawValue:)) ?? protocolType
        let role = root["role"]?.strictString.flatMap(PluginRole.init(rawValue:)) ?? .catalog
        let methods = root.array("methods").compactMap { $0.strictString }
        let variables: [PluginVariable] = root.array("userVariables").compactMap { element in
            guard let row = element.objectValue, let key = row["key"]?.strictString, !key.isEmpty else { return nil }
            return PluginVariable(key: key, name: row["name"]?.strictString, hint: row["hint"]?.strictString)
        }
        var declared: [String: JSONValue] = [:]
        for (k, v) in root where Self.declaredFields.contains(k) {
            declared[k] = v
        }

        var resolverSources: [String: [String]] = [:]
        if let srcObj = root.object("resolverSources") {
            for (k, v) in srcObj where !k.isEmpty {
                let list = v.arrayValue?.compactMap { $0.strictString } ?? []
                resolverSources[k] = list
            }
        }

        var providerNames: [String: String] = [:]
        if let namesObj = root.object("providerNames") {
            for (k, v) in namesObj where !k.isEmpty {
                if let label = v.strictString, !label.isEmpty {
                    providerNames[k] = label
                }
            }
        }

        var updateAlert: PluginUpdateAlert?
        if let alertObj = root.object("updateAlert") {
            let logText = alertObj["log"]?.strictString ?? ""
            let url = alertObj["updateUrl"]?.strictString
            if !logText.isEmpty || !(url ?? "").isEmpty {
                updateAlert = PluginUpdateAlert(log: logText, updateUrl: url)
            }
        }

        let parsedError = root["error"]?.strictString.flatMap(PluginErrorReason.init(rawValue:))
            ?? (platform.isEmpty ? .cannotParse : nil)

        return PluginInfo(
            platform: platform,
            version: root["version"]?.stringValue,
            appVersion: root["appVersion"]?.strictString,
            author: root["author"]?.strictString,
            description: root["description"]?.strictString,
            srcUrl: root["srcUrl"]?.strictString,
            methods: methods,
            variables: variables,
            declared: declared,
            hash: platform.isEmpty ? "" : hash,
            error: parsedError,
            message: root["message"]?.strictString,
            protocolType: resolvedProtocol,
            role: role,
            displayName: displayName,
            resolverSources: resolverSources,
            providerNames: providerNames,
            updateAlert: updateAlert
        )
    }

    private func readStorage() -> String {
        guard let url = storageFileURL,
              let text = try? String(contentsOf: url, encoding: .utf8),
              !text.isEmpty else {
            return "{}"
        }
        return text
    }

    private func writeStorage(_ content: String) {
        guard let url = storageFileURL else { return }
        do {
            try FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
            try content.write(to: url, atomically: true, encoding: .utf8)
        } catch {
            // Non-fatal plugin storage error.
        }
    }

    private func unmountOnQueue() {
        if let ctx = context {
            ctx.setObject(nil, forKeyedSubscript: "__mfLog" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfUserVariables" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfSource" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__lxCrypto" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__ceruStorageGet" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__ceruStorageSet" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfHttp" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfDelay" as NSString)
            ctx.exceptionHandler = nil
        }
        context = nil
        vm = nil
    }

    private func failedInfo(message: String?) -> PluginInfo {
        PluginInfo(
            platform: "",
            version: nil,
            appVersion: nil,
            author: nil,
            description: nil,
            srcUrl: nil,
            methods: [],
            variables: [],
            declared: [:],
            hash: "",
            error: .cannotParse,
            message: message,
            protocolType: protocolType
        )
    }

    private static func sha256Hex(_ text: String) -> String {
        let digest = SHA256.hash(data: Data(text.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
