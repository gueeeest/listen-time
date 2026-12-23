import Combine
import Foundation

enum MusicBrowseMode: String, CaseIterable, Identifiable {
    case recommend
    case rankings

    var id: String { rawValue }

    var requiredMethod: String {
        switch self {
        case .recommend: return "getRecommendSheetsByTag"
        case .rankings: return "getTopLists"
        }
    }

    var localizedTitle: String {
        switch self {
        case .recommend: return NSLocalizedString("music.mode.recommend", comment: "")
        case .rankings: return NSLocalizedString("music.mode.rankings", comment: "")
        }
    }
}

struct MusicSheetsPageState {
    var items: [MusicSheet] = []
    var page: Int = 0
    var isEnd: Bool = false
    var isLoading: Bool = false
    var errorMessage: String?

    var isLoaded: Bool { page > 0 }
}

struct MusicTopListsState {
    var groups: [SheetGroup] = []
    var isLoaded: Bool = false
    var isLoading: Bool = false
    var errorMessage: String?
}

@MainActor
final class MusicBrowseViewModel: ObservableObject {
    private let pluginManager: PluginManager
    private let catalog: MusicCatalogService

    private var tagsTasks: [String: Task<Void, Never>] = [:]
    private var sheetsTasks: [String: Task<Void, Never>] = [:]
    private var topListsTasks: [String: Task<Void, Never>] = [:]

    @Published var mode: MusicBrowseMode = .recommend
    @Published var preferredSource: String?
    @Published private(set) var tagsByPlatform: [String: SheetTags] = [:]
    @Published private(set) var selectedTagByPlatform: [String: SheetTag] = [:]
    @Published private(set) var sheetsByKey: [String: MusicSheetsPageState] = [:]
    @Published private(set) var topListsByPlatform: [String: MusicTopListsState] = [:]

    init(pluginManager: PluginManager, catalog: MusicCatalogService) {
        self.pluginManager = pluginManager
        self.catalog = catalog
    }

    func supportingPlugins(for mode: MusicBrowseMode) -> [InstalledPlugin] {
        pluginManager.enabledCatalogPlugins.filter { $0.supportsMethod(mode.requiredMethod) }
    }

    func activePlugin(for mode: MusicBrowseMode) -> InstalledPlugin? {
        let list = supportingPlugins(for: mode)
        if let preferredSource, let found = list.first(where: { $0.platform == preferredSource }) {
            return found
        }
        return list.first
    }

    func selectSource(_ platform: String) {
        preferredSource = platform
        ensureCurrentLoaded()
    }

    func ensureCurrentLoaded() {
        switch mode {
        case .recommend:
            guard let platform = activePlugin(for: .recommend)?.platform else { return }
            loadTagsIfNeeded(platform: platform)
            let tag = selectedTagByPlatform[platform]
            let key = sheetKey(platform: platform, tag: tag)
            let state = sheetsByKey[key]
            if state == nil || (!state!.isLoaded && !state!.isLoading && state!.errorMessage == nil) {
                loadSheets(platform: platform, tag: tag, page: 1)
            }
        case .rankings:
            guard let platform = activePlugin(for: .rankings)?.platform else { return }
            let state = topListsByPlatform[platform]
            if state == nil || (!state!.isLoaded && !state!.isLoading && state!.errorMessage == nil) {
                loadTopLists(platform: platform)
            }
        }
    }

    func selectTag(_ tag: SheetTag?, for platform: String) {
        if let tag {
            selectedTagByPlatform[platform] = tag
        } else {
            selectedTagByPlatform.removeValue(forKey: platform)
        }
        let key = sheetKey(platform: platform, tag: tag)
        if sheetsByKey[key]?.isLoaded != true {
            loadSheets(platform: platform, tag: tag, page: 1)
        }
    }

    func sheetsState(for platform: String) -> MusicSheetsPageState {
        let key = sheetKey(platform: platform, tag: selectedTagByPlatform[platform])
        return sheetsByKey[key] ?? MusicSheetsPageState()
    }

    func topListsState(for platform: String) -> MusicTopListsState {
        topListsByPlatform[platform] ?? MusicTopListsState()
    }

    func loadMoreSheets(for platform: String) {
        let tag = selectedTagByPlatform[platform]
        let key = sheetKey(platform: platform, tag: tag)
        guard let state = sheetsByKey[key], state.isLoaded, !state.isEnd, !state.isLoading, state.errorMessage == nil else {
            return
        }
        loadSheets(platform: platform, tag: tag, page: state.page + 1)
    }

    func retryCurrent() {
        switch mode {
        case .recommend:
            guard let platform = activePlugin(for: .recommend)?.platform else { return }
            let tag = selectedTagByPlatform[platform]
            let key = sheetKey(platform: platform, tag: tag)
            let nextPage = (sheetsByKey[key]?.page ?? 0) + 1
            loadSheets(platform: platform, tag: tag, page: max(1, nextPage))
        case .rankings:
            guard let platform = activePlugin(for: .rankings)?.platform else { return }
            loadTopLists(platform: platform)
        }
    }

    func refreshCurrentAsync() async {
        switch mode {
        case .recommend:
            guard let platform = activePlugin(for: .recommend)?.platform else { return }
            let tag = selectedTagByPlatform[platform]
            loadTagsIfNeeded(platform: platform, force: true)
            loadSheets(platform: platform, tag: tag, page: 1)
            let key = sheetKey(platform: platform, tag: tag)
            if let task = sheetsTasks[key] {
                await task.value
            }
        case .rankings:
            guard let platform = activePlugin(for: .rankings)?.platform else { return }
            loadTopLists(platform: platform)
            if let task = topListsTasks[platform] {
                await task.value
            }
        }
    }

    private func loadTagsIfNeeded(platform: String, force: Bool = false) {
        guard force || tagsByPlatform[platform] == nil else { return }
        guard let plugin = pluginManager.installedPlugin(for: platform),
              plugin.supportsMethod("getRecommendSheetTags") else { return }
        tagsTasks[platform]?.cancel()
        tagsTasks[platform] = Task { [weak self] in
            guard let self else { return }
            if let tags = try? await self.catalog.sheetTags(platform: platform), !Task.isCancelled {
                self.tagsByPlatform[platform] = tags
            }
            self.tagsTasks[platform] = nil
        }
    }

    private func loadSheets(platform: String, tag: SheetTag?, page: Int) {
        let key = sheetKey(platform: platform, tag: tag)
        sheetsTasks[key]?.cancel()
        var current = sheetsByKey[key] ?? MusicSheetsPageState()
        current.isLoading = true
        current.errorMessage = nil
        sheetsByKey[key] = current

        sheetsTasks[key] = Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.catalog.sheets(platform: platform, tag: tag, page: page)
                guard !Task.isCancelled else { return }
                var next = self.sheetsByKey[key] ?? MusicSheetsPageState()
                var list = page == 1 ? [] : next.items
                var seen = Set(list.map { $0.key })
                var added = 0
                for item in result.items where seen.insert(item.key).inserted {
                    list.append(item)
                    added += 1
                }
                next.items = list
                next.page = page
                next.isEnd = result.isEnd || (page > 1 && added == 0)
                next.isLoading = false
                next.errorMessage = nil
                self.sheetsByKey[key] = next
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                var next = self.sheetsByKey[key] ?? MusicSheetsPageState()
                next.isLoading = false
                next.errorMessage = error.localizedDescription
                self.sheetsByKey[key] = next
            }
            self.sheetsTasks[key] = nil
        }
    }

    private func loadTopLists(platform: String) {
        topListsTasks[platform]?.cancel()
        var current = topListsByPlatform[platform] ?? MusicTopListsState()
        current.isLoading = true
        current.errorMessage = nil
        topListsByPlatform[platform] = current

        topListsTasks[platform] = Task { [weak self] in
            guard let self else { return }
            do {
                let groups = try await self.catalog.topLists(platform: platform)
                guard !Task.isCancelled else { return }
                self.topListsByPlatform[platform] = MusicTopListsState(
                    groups: groups,
                    isLoaded: true,
                    isLoading: false,
                    errorMessage: nil
                )
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                var next = self.topListsByPlatform[platform] ?? MusicTopListsState()
                next.isLoading = false
                next.errorMessage = error.localizedDescription
                self.topListsByPlatform[platform] = next
            }
            self.topListsTasks[platform] = nil
        }
    }

    private func sheetKey(platform: String, tag: SheetTag?) -> String {
        "\(platform)::\(tag?.id ?? "")"
    }
}
