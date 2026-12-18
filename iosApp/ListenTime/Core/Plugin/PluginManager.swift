import Combine
import Foundation

/// Manages installed MusicFree plugins, per-platform settings, and plugin subscriptions on iOS.
/// Mirrors Android's `PluginManager.kt` rules: atomic index storage, lazy JSContext mounting,
/// `.js` & `.json` subscription URL resolution, local file import, version comparison, variables & alternatives.
@MainActor
final class PluginManager: ObservableObject {
    private static let maxSourceBytes = 8 * 1024 * 1024

    private struct StoredRecord: Codable {
        let file: String
        let info: PluginInfo
    }

    private struct StoredIndex: Codable {
        let version: Int
        let plugins: [StoredRecord]
        let meta: [String: PluginMeta]
        let subscriptions: [PluginSubscription]
    }

    let runtime = MusicFreeJSRuntime()
    private let folderURL: URL
    private let indexURL: URL

    private var records: [StoredRecord] = []
    private var metas: [String: PluginMeta] = [:]
    private var hosts: [String: MusicFreePluginHost] = [:]

    @Published private(set) var plugins: [InstalledPlugin] = []
    @Published private(set) var subscriptions: [PluginSubscription] = []
    @Published private(set) var isStarted = false
    @Published private(set) var installProgress: InstallProgressState?

    init() {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.folderURL = appSupport.appendingPathComponent("ListenTime/plugins", isDirectory: true)
        self.indexURL = folderURL.appendingPathComponent("index.json")
    }

    func startIfNeeded() async {
        guard !isStarted else { return }
        readIndexFromDisk()
        publish()
        isStarted = true
    }

    var enabledPlugins: [InstalledPlugin] {
        plugins.filter { $0.enabled }
    }

    func installedPlugin(for platform: String) -> InstalledPlugin? {
        plugins.first { $0.platform == platform }
    }

    func host(for platform: String) -> MusicFreePluginHost? {
        guard let record = records.first(where: { $0.info.platform == platform }),
              record.info.usable,
              metas[platform]?.disabled != true else {
            return nil
        }
        if let existing = hosts[record.file] {
            return existing
        }
        let fileURL = folderURL.appendingPathComponent(record.file)
        guard let code = try? String(contentsOf: fileURL, encoding: .utf8) else {
            return nil
        }
        let capturedVars = metas[platform]?.variables ?? [:]
        let newHost = runtime.makeHost(code: code) {
            capturedVars
        }
        hosts[record.file] = newHost
        return newHost
    }

    // MARK: - Install & Subscriptions

    func installLink(_ rawUrl: String) async -> [InstallResult] {
        await installLinks([rawUrl])
    }

    func installLinks(_ links: [String]) async -> [InstallResult] {
        installProgress = InstallProgressState(done: 0, total: 0, current: nil)
        defer { installProgress = nil }

        var failures: [InstallResult] = []
        var pluginUrls: [String] = []
        for raw in links {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { continue }
            let resolved = await resolveLink(trimmed, failures: &failures)
            pluginUrls.append(contentsOf: resolved)
        }

        var results: [InstallResult] = []
        for (index, url) in pluginUrls.enumerated() {
            installProgress = InstallProgressState(done: index, total: pluginUrls.count, current: Self.linkName(url))
            let result = await installFromURL(url)
            results.append(result)
        }
        installProgress = InstallProgressState(done: pluginUrls.count, total: pluginUrls.count, current: nil)
        return results + failures
    }

    func installLocalFiles(_ files: [(name: String, content: String)]) async -> [InstallResult] {
        installProgress = InstallProgressState(done: 0, total: files.count, current: nil)
        defer { installProgress = nil }

        var results: [InstallResult] = []
        for (index, item) in files.enumerated() {
            installProgress = InstallProgressState(done: index, total: files.count, current: item.name)
            if item.name.lowercased().hasSuffix(".json") {
                var jsonFailures: [InstallResult] = []
                let urls = extractPluginUrls(fromJsonText: item.content, source: item.name, failures: &jsonFailures)
                for url in urls {
                    results.append(await installFromURL(url))
                }
                results.append(contentsOf: jsonFailures)
            } else {
                results.append(await installCode(item.content, source: item.name))
            }
        }
        return results
    }

    func update(platform: String) async -> InstallResult {
        guard let srcUrl = records.first(where: { $0.info.platform == platform })?.info.srcUrl,
              !srcUrl.isEmpty else {
            return .failed(reason: .badLink, source: platform)
        }
        return await installFromURL(srcUrl)
    }

    func updateAll() async -> [InstallResult] {
        let targets = records.compactMap { $0.info.srcUrl != nil ? $0.info.platform : nil }
        installProgress = InstallProgressState(done: 0, total: targets.count, current: nil)
        defer { installProgress = nil }

        var results: [InstallResult] = []
        for (index, platform) in targets.enumerated() {
            installProgress = InstallProgressState(done: index, total: targets.count, current: platform)
            results.append(await update(platform: platform))
        }
        return results
    }

    func updateSubscriptions() async -> [InstallResult] {
        await installLinks(subscriptions.map { $0.url })
    }

    func addSubscription(name: String, url: String) {
        let trimmedUrl = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedUrl.isEmpty else { return }
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let effectiveName = trimmedName.isEmpty ? Self.linkName(trimmedUrl) : trimmedName
        if let idx = subscriptions.firstIndex(where: { $0.url == trimmedUrl }) {
            subscriptions[idx] = PluginSubscription(name: effectiveName, url: trimmedUrl)
        } else {
            subscriptions.append(PluginSubscription(name: effectiveName, url: trimmedUrl))
        }
        saveIndexToDisk()
    }

    func removeSubscription(url: String) {
        subscriptions.removeAll { $0.url == url }
        saveIndexToDisk()
    }

    // MARK: - Manage Plugins

    func setEnabled(platform: String, enabled: Bool) async {
        guard var meta = metas[platform] else { return }
        meta.disabled = !enabled
        metas[platform] = meta
        if !enabled {
            await closeHosts(for: platform)
        }
        publish()
        saveIndexToDisk()
    }

    func setVariables(platform: String, values: [String: String]) async {
        guard var meta = metas[platform] else { return }
        meta.variables = values
        metas[platform] = meta
        await closeHosts(for: platform)
        publish()
        saveIndexToDisk()
    }

    func setAlternative(platform: String, alternative: String?) {
        guard var meta = metas[platform] else { return }
        meta.alternative = (alternative == platform) ? nil : alternative
        metas[platform] = meta
        publish()
        saveIndexToDisk()
    }

    func uninstall(platform: String) async {
        let matching = records.filter { $0.info.platform == platform }
        for rec in matching {
            await dropFile(rec.file)
        }
        records.removeAll { $0.info.platform == platform }
        metas.removeValue(forKey: platform)
        publish()
        saveIndexToDisk()
    }

    func movePlugins(from offsets: IndexSet, to destination: Int) {
        var ordered = plugins.map { $0.platform }
        let moving = offsets.sorted().map { ordered[$0] }
        let removedBeforeDestination = offsets.filter { $0 < destination }.count
        for index in offsets.sorted(by: >) {
            ordered.remove(at: index)
        }
        let insertIndex = max(0, min(destination - removedBeforeDestination, ordered.count))
        ordered.insert(contentsOf: moving, at: insertIndex)
        for (idx, platform) in ordered.enumerated() {
            if var meta = metas[platform] {
                meta.order = idx
                metas[platform] = meta
            }
        }
        publish()
        saveIndexToDisk()
    }

    // MARK: - Private Helpers

    private func resolveLink(_ link: String, failures: inout [InstallResult]) async -> [String] {
        let cleanPath = link
            .components(separatedBy: "?").first?
            .components(separatedBy: "#").first?
            .lowercased() ?? ""

        if cleanPath.hasSuffix(".json") {
            guard let text = await fetchText(from: link) else {
                failures.append(.failed(reason: .network, source: link))
                return []
            }
            return extractPluginUrls(fromJsonText: text, source: link, failures: &failures)
        } else if cleanPath.hasSuffix(".js") {
            return [link]
        } else {
            // Also tolerate URLs without extension by fetching and inspecting whether it's JSON or JS.
            guard let text = await fetchText(from: link) else {
                failures.append(.failed(reason: .badLink, source: link))
                return []
            }
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.hasPrefix("{") {
                var probeFailures: [InstallResult] = []
                let urls = extractPluginUrls(fromJsonText: text, source: link, failures: &probeFailures)
                if !urls.isEmpty { return urls }
            }
            // Attempt direct JS install via link
            return [link]
        }
    }

    private func extractPluginUrls(fromJsonText text: String, source: String, failures: inout [InstallResult]) -> [String] {
        guard let data = text.data(using: .utf8),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["plugins"] as? [[String: Any]] else {
            failures.append(.failed(reason: .cannotParse, source: source))
            return []
        }
        return list.compactMap { row in
            (row["url"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines)
        }.filter { !$0.isEmpty }
    }

    private func installFromURL(_ urlString: String) async -> InstallResult {
        guard let code = await fetchText(from: urlString) else {
            return .failed(reason: .network, source: urlString)
        }
        return await installCode(code, source: urlString)
    }

    private func installCode(_ code: String, source: String) async -> InstallResult {
        let probe = runtime.makeHost(code: code) { [:] }
        let info = await probe.load()
        await probe.close()

        guard !info.platform.isEmpty else {
            return .failed(reason: .cannotParse, source: source)
        }
        if records.contains(where: { $0.info.hash == info.hash }) {
            return .alreadyInstalled(platform: info.platform, version: info.version)
        }
        let existing = records.filter { $0.info.platform == info.platform }
        if existing.contains(where: { Self.compareVersions($0.info.version, info.version) > 0 }) {
            return .failed(reason: .lowerVersion, source: source)
        }

        let fileName = UUID().uuidString + ".js"
        do {
            try FileManager.default.createDirectory(at: folderURL, withIntermediateDirectories: true)
            let targetURL = folderURL.appendingPathComponent(fileName)
            try code.write(to: targetURL, atomically: true, encoding: .utf8)
        } catch {
            return .failed(reason: .cannotParse, source: source)
        }

        for old in existing {
            await dropFile(old.file)
        }
        records.removeAll { $0.info.platform == info.platform }
        records.append(StoredRecord(file: fileName, info: info))
        if metas[info.platform] == nil {
            let nextOrder = (metas.values.map(\.order).max() ?? -1) + 1
            metas[info.platform] = PluginMeta(order: nextOrder)
        }
        publish()
        saveIndexToDisk()
        return .installed(platform: info.platform, version: info.version)
    }

    private func closeHosts(for platform: String) async {
        for rec in records where rec.info.platform == platform {
            if let host = hosts.removeValue(forKey: rec.file) {
                await host.close()
            }
        }
    }

    private func dropFile(_ file: String) async {
        if let host = hosts.removeValue(forKey: file) {
            await host.close()
        }
        let url = folderURL.appendingPathComponent(file)
        try? FileManager.default.removeItem(at: url)
    }

    private func publish() {
        plugins = records
            .map { rec in InstalledPlugin(file: rec.file, info: rec.info, meta: metas[rec.info.platform] ?? PluginMeta()) }
            .sorted { $0.meta.order < $1.meta.order }
    }

    private func readIndexFromDisk() {
        guard let data = try? Data(contentsOf: indexURL),
              let decoded = try? JSONDecoder().decode(StoredIndex.self, from: data) else {
            records = []
            metas = [:]
            subscriptions = []
            return
        }
        records = decoded.plugins.filter { rec in
            FileManager.default.fileExists(atPath: folderURL.appendingPathComponent(rec.file).path)
        }
        metas = decoded.meta
        subscriptions = decoded.subscriptions
    }

    private func saveIndexToDisk() {
        let index = StoredIndex(version: 1, plugins: records, meta: metas, subscriptions: subscriptions)
        do {
            try FileManager.default.createDirectory(at: folderURL, withIntermediateDirectories: true)
            let data = try JSONEncoder().encode(index)
            try data.write(to: indexURL, options: [.atomic])
        } catch {
            // Non-fatal persistence failure.
        }
    }

    private func fetchText(from urlString: String) async -> String? {
        guard let url = URL(string: urlString) else { return nil }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 20)
        request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse,
                  (200..<300).contains(http.statusCode),
                  data.count <= Self.maxSourceBytes else {
                return nil
            }
            return String(data: data, encoding: .utf8) ?? String(decoding: data, as: UTF8.self)
        } catch {
            return nil
        }
    }

    static func linkName(_ source: String) -> String {
        guard source.contains("://") else { return source }
        let trimmed = source
            .components(separatedBy: "?").first?
            .components(separatedBy: "#").first?
            .trimmingCharacters(in: CharacterSet(charactersIn: "/")) ?? source
        let last = trimmed.components(separatedBy: "/").last ?? source
        return last.removingPercentEncoding ?? last
    }

    static func compareVersions(_ a: String?, _ b: String?) -> Int {
        if a == b { return 0 }
        let lhs = (a ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let rhs = (b ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if lhs.isEmpty { return -1 }
        if rhs.isEmpty { return 1 }

        let separators = CharacterSet(charactersIn: ".-+")
        let leftParts = lhs.replacingOccurrences(of: "^v", with: "", options: .regularExpression).components(separatedBy: separators)
        let rightParts = rhs.replacingOccurrences(of: "^v", with: "", options: .regularExpression).components(separatedBy: separators)
        let count = max(leftParts.count, rightParts.count)
        for i in 0..<count {
            let x = i < leftParts.count ? leftParts[i] : "0"
            let y = i < rightParts.count ? rightParts[i] : "0"
            if let nx = Int64(x), let ny = Int64(y) {
                if nx != ny { return nx < ny ? -1 : 1 }
            } else if x != y {
                return x < y ? -1 : 1
            }
        }
        return 0
    }
}
