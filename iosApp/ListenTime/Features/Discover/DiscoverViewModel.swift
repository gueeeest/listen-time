import Combine
import Foundation
import ListenTimeCore

@MainActor
final class DiscoverViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private var activeTask: Task<Void, Never>?

    @Published private(set) var channels: [HomeChannel] = []
    @Published private(set) var selectedChannelId: Int32?
    @Published private(set) var tabs: [HomeTab] = []
    @Published private(set) var selectedTabId: Int32 = 0
    @Published private(set) var sections: [AlbumSection] = []
    @Published private(set) var isLoading = false
    @Published private(set) var errorMessage: String?

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    func loadInitialIfNeeded() {
        guard channels.isEmpty, activeTask == nil else { return }
        reload()
    }

    func reload() {
        activeTask?.cancel()
        activeTask = Task { [weak self] in
            guard let self else { return }
            await self.performReload()
            self.activeTask = nil
        }
    }

    func reloadAsync() async {
        activeTask?.cancel()
        activeTask = nil
        await performReload()
    }

    func selectChannel(_ channel: HomeChannel) {
        selectedChannelId = channel.pageId
        selectedTabId = 0
        activeTask?.cancel()
        activeTask = Task { [weak self] in
            guard let self else { return }
            await self.loadChannelContent(pageId: channel.pageId, tabId: 0)
            self.activeTask = nil
        }
    }

    func selectTab(_ tab: HomeTab) {
        guard let pageId = selectedChannelId else { return }
        selectedTabId = tab.tabId
        activeTask?.cancel()
        activeTask = Task { [weak self] in
            guard let self else { return }
            await self.loadChannelContent(pageId: pageId, tabId: tab.tabId)
            self.activeTask = nil
        }
    }

    private func performReload() async {
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let loadedChannels = try await core.loadChannels()
            guard !Task.isCancelled else { return }
            channels = loadedChannels
            let targetPage = selectedChannelId ?? loadedChannels.first?.pageId
            selectedChannelId = targetPage
            if let pageId = targetPage {
                await loadChannelContent(pageId: pageId, tabId: selectedTabId)
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            errorMessage = error.localizedDescription
        }
    }

    private func loadChannelContent(pageId: Int32, tabId: Int32) async {
        isLoading = true
        errorMessage = nil
        defer { isLoading = false }
        do {
            let content = try await core.loadHome(pageId: pageId, tabId: tabId)
            guard !Task.isCancelled else { return }
            sections = content.sections
            if tabId == 0 {
                tabs = content.tabs
            }
        } catch is CancellationError {
            return
        } catch {
            guard !Task.isCancelled else { return }
            errorMessage = error.localizedDescription
        }
    }
}
