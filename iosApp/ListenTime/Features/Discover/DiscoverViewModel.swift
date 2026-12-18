import Combine
import Foundation
import ListenTimeCore

@MainActor
final class DiscoverViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer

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

    func loadInitial() async {
        guard channels.isEmpty else { return }
        await reload()
    }

    func reload() async {
        isLoading = true
        errorMessage = nil
        do {
            let loadedChannels = try await core.loadChannels()
            channels = loadedChannels
            let targetPage = selectedChannelId ?? loadedChannels.first?.pageId
            selectedChannelId = targetPage
            if let pageId = targetPage {
                await loadChannelContent(pageId: pageId, tabId: selectedTabId)
            } else {
                isLoading = false
            }
        } catch {
            errorMessage = error.localizedDescription
            isLoading = false
        }
    }

    func selectChannel(_ channel: HomeChannel) async {
        selectedChannelId = channel.pageId
        selectedTabId = 0
        await loadChannelContent(pageId: channel.pageId, tabId: 0)
    }

    func selectTab(_ tab: HomeTab) async {
        guard let pageId = selectedChannelId else { return }
        selectedTabId = tab.tabId
        await loadChannelContent(pageId: pageId, tabId: tab.tabId)
    }

    private func loadChannelContent(pageId: Int32, tabId: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let content = try await core.loadHome(pageId: pageId, tabId: tabId)
            sections = content.sections
            if tabId == 0 {
                tabs = content.tabs
            }
            isLoading = false
        } catch {
            errorMessage = error.localizedDescription
            isLoading = false
        }
    }
}
