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

/// Loads the bundled MusicFree 0.6.2 JS prelude once and creates isolated JavaScriptCore plugin hosts.
final class MusicFreeJSRuntime {
    let http = PluginHttpBridge()
    private let preludeLock = NSLock()
    private var cachedPrelude: String?

    private func loadPrelude() -> String {
        preludeLock.lock()
        defer { preludeLock.unlock() }
        if let cachedPrelude { return cachedPrelude }

        let packages = readBundledJS(named: "packages") ?? ""
        let host = readBundledJS(named: "host") ?? ""
        let combined = packages + "\n;\n" + host
        cachedPrelude = combined
        return combined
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

    func makeHost(code: String, variablesProvider: @escaping () -> [String: String]) -> MusicFreePluginHost {
        MusicFreePluginHost(
            code: code,
            prelude: loadPrelude(),
            http: http,
            variablesProvider: variablesProvider
        )
    }
}

/// One MusicFree plugin running in its own Apple JavaScriptCore `JSVirtualMachine` on a dedicated serial queue.
final class MusicFreePluginHost: @unchecked Sendable {
    private static let callTimeoutSeconds: TimeInterval = 30
    private static let declaredFields: Set<String> = [
        "primaryKey", "cacheControl", "defaultSearchType", "supportedSearchType", "hints"
    ]

    private let code: String
    private let prelude: String
    private let http: PluginHttpBridge
    private let variablesProvider: () -> [String: String]
    private let queue: DispatchQueue

    private var vm: JSVirtualMachine?
    private var context: JSContext?
    private var loadedInfo: PluginInfo?

    let hash: String

    init(
        code: String,
        prelude: String,
        http: PluginHttpBridge,
        variablesProvider: @escaping () -> [String: String]
    ) {
        self.code = code
        self.prelude = prelude
        self.http = http
        self.variablesProvider = variablesProvider
        self.hash = Self.sha256Hex(code)
        self.queue = DispatchQueue(label: "io.github.marckuku.listentime.plugin.\(String(self.hash.prefix(8)))")
    }

    func load() async -> PluginInfo {
        await withCheckedContinuation { continuation in
            queue.async { [weak self] in
                guard let self else {
                    continuation.resume(returning: Self.failedInfo(message: "deallocated"))
                    return
                }
                if let existing = self.loadedInfo {
                    continuation.resume(returning: existing)
                    return
                }
                let info = self.mountOnQueue()
                self.loadedInfo = info
                continuation.resume(returning: info)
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

    private func mountOnQueue() -> PluginInfo {
        guard !prelude.isEmpty else {
            return Self.failedInfo(message: "MusicFree runtime assets missing")
        }
        let newVM = JSVirtualMachine()
        guard let ctx = JSContext(virtualMachine: newVM) else {
            return Self.failedInfo(message: "Failed to initialize JSContext")
        }
        self.vm = newVM
        self.context = ctx

        var lastException: String?
        ctx.exceptionHandler = { _, exception in
            lastException = exception?.toString()
        }

        ctx.setObject(reportedMusicFreeVersion, forKeyedSubscript: "__mfAppVersion" as NSString)

        let logBlock: @convention(block) (String, String) -> Void = { _, _ in
            // Keep logs quiet in production while preserving host API contract.
        }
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
            return Self.failedInfo(message: err)
        }

        let loadResult = ctx.evaluateScript("__mfLoad()")
        if let err = lastException {
            unmountOnQueue()
            return Self.failedInfo(message: err)
        }
        guard let replyText = loadResult?.toString(),
              let replyData = replyText.data(using: .utf8),
              let rootAny = try? JSONSerialization.jsonObject(with: replyData) as? [String: Any] else {
            unmountOnQueue()
            return Self.failedInfo(message: "Invalid __mfLoad response")
        }

        let root = JSONValue.fromAny(rootAny).objectValue ?? [:]
        let platform = root["platform"]?.strictString ?? ""
        let methods = root.array("methods").compactMap { $0.strictString }
        let variables: [PluginVariable] = root.array("userVariables").compactMap { element in
            guard let row = element.objectValue, let key = row["key"]?.strictString, !key.isEmpty else { return nil }
            return PluginVariable(key: key, name: row["name"]?.strictString, hint: row["hint"]?.strictString)
        }
        var declared: [String: JSONValue] = [:]
        for (k, v) in root where Self.declaredFields.contains(k) {
            declared[k] = v
        }

        let parsedError = root["error"]?.strictString.flatMap(PluginErrorReason.init(rawValue:))
            ?? (platform.isEmpty ? .cannotParse : nil)

        let info = PluginInfo(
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
            message: root["message"]?.strictString
        )

        if !info.usable {
            unmountOnQueue()
        }
        return info
    }

    private func unmountOnQueue() {
        if let ctx = context {
            ctx.setObject(nil, forKeyedSubscript: "__mfLog" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfUserVariables" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfSource" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfHttp" as NSString)
            ctx.setObject(nil, forKeyedSubscript: "__mfDelay" as NSString)
            ctx.exceptionHandler = nil
        }
        context = nil
        vm = nil
    }

    private static func failedInfo(message: String?) -> PluginInfo {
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
            message: message
        )
    }

    private static func sha256Hex(_ text: String) -> String {
        let digest = SHA256.hash(data: Data(text.utf8))
        return digest.map { String(format: "%02x", $0) }.joined()
    }
}
