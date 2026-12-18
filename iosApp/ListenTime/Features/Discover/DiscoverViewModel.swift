import Combine
import Foundation
import ListenTimeCore

enum DiscoverMode: String, CaseIterable, Identifiable {
    case recommend
    case categories
    case rankings

    var id: String { rawValue }

    var localizedTitle: String {
        switch self {
        case .recommend:
            return NSLocalizedString("discover.mode.recommend", comment: "")
        case .categories:
            return NSLocalizedString("discover.mode.categories", comment: "")
        case .rankings:
            return NSLocalizedString("discover.mode.rankings", comment: "")
        }
    }
}

/// Per-channel cached content and hot ranking state so switching channels/sub-tabs is instant.
struct ChannelPageState {
    var tabs: [HomeTab] = []
    var selectedTabId: Int32 = 0
    var contents: [Int32: HomeContent] = [:]
    var isLoading = false
    var errorMessage: String?
    var ranking: HotRanking?
    var rankingLoading = false
    var rankingFailed = false

    var currentContent: HomeContent? {
        contents[selectedTabId]
    }
}

@MainActor
final class DiscoverViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private var generation = 0
    private var channelsTask: Task<Void, Never>?
    private var pageTasks: [Int32: Task<Void, Never>] = [:]
    private var rankingTasks: [Int32: Task<Void, Never>] = [:]

    @Published var mode: DiscoverMode = .recommend
    @Published private(set) var channels: [HomeChannel] = []
    @Published private(set) var selectedChannelId: Int32?
    @Published private(set) var pages: [Int32: ChannelPageState] = [:]
    @Published private(set) var isChannelsLoading = false
    @Published private(set) var channelsError: String?

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    var selectedChannel: HomeChannel? {
        guard let id = selectedChannelId else { return channels.first }
        return channels.first { $0.pageId == id }
    }

    var currentPageState: ChannelPageState {
        guard let id = selectedChannelId else { return ChannelPageState() }
        return pages[id] ?? ChannelPageState()
    }

    var isRecommendedChannel: Bool {
        guard let first = channels.first, let selected = selectedChannelId else { return true }
        return first.pageId == selected
    }

    func loadInitialIfNeeded() {
        guard channels.isEmpty, !isChannelsLoading, channelsTask == nil else { return }
        reloadChannels()
    }

    func reloadChannels() {
        generation += 1
        let currentGen = generation
        cancelAllTasks()
        isChannelsLoading = true
        channelsError = nil
        pages = [:]

        channelsTask = Task { [weak self] in
            guard let self else { return }
            do {
                let loaded = try await self.core.loadChannels()
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.channels = loaded
                self.isChannelsLoading = false
                if let target = self.selectedChannelId.flatMap({ id in loaded.first { $0.pageId == id } }) ?? loaded.first {
                    self.selectedChannelId = target.pageId
                    self.loadChannel(pageId: target.pageId, refresh: false)
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.isChannelsLoading = false
                self.channelsError = error.localizedDescription
            }
            if self.generation == currentGen {
                self.channelsTask = nil
            }
        }
    }

    func selectChannel(_ channel: HomeChannel) {
        selectedChannelId = channel.pageId
        loadChannel(pageId: channel.pageId, refresh: false)
    }

    func selectTab(_ tab: HomeTab) {
        guard let pageId = selectedChannelId else { return }
        var page = pages[pageId] ?? ChannelPageState()
        guard page.selectedTabId != tab.tabId else { return }
        page.selectedTabId = tab.tabId
        page.errorMessage = nil
        pages[pageId] = page
        if page.contents[tab.tabId] == nil {
            fetchChannelFeed(pageId: pageId, requestedTabId: tab.tabId)
        }
    }

    func loadChannel(pageId: Int32, refresh: Bool) {
        let page = pages[pageId]
        if refresh || (page?.currentContent == nil && pageTasks[pageId] == nil) {
            fetchChannelFeed(pageId: pageId, requestedTabId: page?.selectedTabId ?? 0)
        }
        if refresh || (page?.ranking == nil && rankingTasks[pageId] == nil) {
            fetchChannelRanking(pageId: pageId)
        }
    }

    func retryRanking(pageId: Int32) {
        fetchChannelRanking(pageId: pageId)
    }

    func refreshCurrentChannelAsync() async {
        if channels.isEmpty {
            reloadChannels()
            if let task = channelsTask {
                await task.value
            }
            return
        }
        guard let pageId = selectedChannelId else { return }
        loadChannel(pageId: pageId, refresh: true)
        if let feedTask = pageTasks[pageId] {
            await feedTask.value
        }
        if let rankTask = rankingTasks[pageId] {
            await rankTask.value
        }
    }

    private func fetchChannelFeed(pageId: Int32, requestedTabId: Int32) {
        let currentGen = generation
        pageTasks[pageId]?.cancel()
        updatePage(pageId) { page in
            page.isLoading = true
            page.errorMessage = nil
        }

        pageTasks[pageId] = Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.core.loadHomeWithAutoTab(pageId: pageId, tabId: requestedTabId)
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updatePage(pageId) { page in
                    let effectiveTabs = result.tabs.isEmpty ? (result.selectedTabId > 0 ? page.tabs : []) : result.tabs
                    page.tabs = effectiveTabs
                    page.selectedTabId = result.selectedTabId
                    page.contents[result.selectedTabId] = result.content
                    page.isLoading = false
                    page.errorMessage = nil
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updatePage(pageId) { page in
                    page.isLoading = false
                    page.errorMessage = error.localizedDescription
                }
            }
            if self.generation == currentGen {
                self.pageTasks[pageId] = nil
            }
        }
    }

    private func fetchChannelRanking(pageId: Int32) {
        let currentGen = generation
        let categoryId = channels.first { $0.pageId == pageId }?.categoryId?.int32Value ?? 0
        rankingTasks[pageId]?.cancel()
        updatePage(pageId) { page in
            page.rankingLoading = true
            page.rankingFailed = false
        }

        rankingTasks[pageId] = Task { [weak self] in
            guard let self else { return }
            do {
                let ranking = try await self.core.loadHotRanking(categoryId: categoryId)
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updatePage(pageId) { page in
                    page.ranking = ranking
                    page.rankingLoading = false
                    page.rankingFailed = false
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updatePage(pageId) { page in
                    page.rankingLoading = false
                    page.rankingFailed = true
                }
            }
            if self.generation == currentGen {
                self.rankingTasks[pageId] = nil
            }
        }
    }

    private func updatePage(_ pageId: Int32, mutate: (inout ChannelPageState) -> Void) {
        var page = pages[pageId] ?? ChannelPageState()
        mutate(&page)
        pages[pageId] = page
    }

    private func cancelAllTasks() {
        channelsTask?.cancel()
        channelsTask = nil
        for task in pageTasks.values { task.cancel() }
        pageTasks.removeAll()
        for task in rankingTasks.values { task.cancel() }
        rankingTasks.removeAll()
    }
}

// MARK: - Categories ViewModel

struct CategoryChannelListState {
    var items: [CategoryChannel] = []
    var page: Int32 = 0
    var hasMore = false
    var isLoading = false
    var errorMessage: String?

    var isLoaded: Bool { page > 0 }
}

@MainActor
final class CategoriesViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private var generation = 0
    private var groupsTask: Task<Void, Never>?
    private var channelTasks: [Int32: Task<Void, Never>] = [:]

    @Published private(set) var groups: [CategoryGroup] = []
    @Published private(set) var selectedGroupId: Int32?
    @Published private(set) var lists: [Int32: CategoryChannelListState] = [:]
    @Published private(set) var isGroupsLoading = false
    @Published private(set) var groupsError: String?

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    var selectedGroup: CategoryGroup? {
        guard let id = selectedGroupId else { return groups.first }
        return groups.first { $0.id == id }
    }

    var currentList: CategoryChannelListState {
        guard let id = selectedGroupId else { return CategoryChannelListState() }
        return lists[id] ?? CategoryChannelListState()
    }

    func ensureLoaded() {
        guard groups.isEmpty, !isGroupsLoading, groupsTask == nil else { return }
        loadGroups()
    }

    func loadGroups() {
        generation += 1
        let currentGen = generation
        groupsTask?.cancel()
        for task in channelTasks.values { task.cancel() }
        channelTasks.removeAll()
        isGroupsLoading = true
        groupsError = nil

        groupsTask = Task { [weak self] in
            guard let self else { return }
            do {
                let loaded = try await self.core.loadCategoryGroups()
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.groups = loaded
                self.isGroupsLoading = false
                let targetId = self.selectedGroupId.flatMap { id in loaded.first { $0.id == id }?.id } ?? loaded.first?.id
                self.selectedGroupId = targetId
                self.lists = [:]
                if let groupId = targetId {
                    self.loadChannels(groupId: groupId, page: 1)
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.isGroupsLoading = false
                self.groupsError = error.localizedDescription
            }
            if self.generation == currentGen {
                self.groupsTask = nil
            }
        }
    }

    func refreshAsync() async {
        loadGroups()
        if let task = groupsTask {
            await task.value
        }
        if let groupId = selectedGroupId, let chTask = channelTasks[groupId] {
            await chTask.value
        }
    }

    func selectGroup(_ group: CategoryGroup) {
        guard selectedGroupId != group.id else { return }
        selectedGroupId = group.id
        if lists[group.id] == nil {
            loadChannels(groupId: group.id, page: 1)
        }
    }

    func loadMore() {
        guard let groupId = selectedGroupId, let list = lists[groupId] else { return }
        guard list.isLoaded, list.hasMore, !list.isLoading, list.errorMessage == nil else { return }
        loadChannels(groupId: groupId, page: list.page + 1)
    }

    func retry() {
        if groups.isEmpty || selectedGroupId == nil {
            if !isGroupsLoading { loadGroups() }
            return
        }
        guard let groupId = selectedGroupId else { return }
        let list = lists[groupId]
        if list?.isLoading != true {
            loadChannels(groupId: groupId, page: (list?.page ?? 0) + 1)
        }
    }

    private func loadChannels(groupId: Int32, page: Int32) {
        let currentGen = generation
        channelTasks[groupId]?.cancel()
        updateList(groupId) { list in
            list.isLoading = true
            list.errorMessage = nil
        }

        channelTasks[groupId] = Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.core.loadCategoryChannels(groupId: groupId, page: page)
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updateList(groupId) { list in
                    var existing = page == 1 ? [] : list.items
                    var seen = Set(existing.map { $0.channelId })
                    for item in result.items where seen.insert(item.channelId).inserted {
                        existing.append(item)
                    }
                    list.items = existing
                    list.page = result.page
                    list.hasMore = result.hasMore && !result.items.isEmpty
                    list.isLoading = false
                    list.errorMessage = nil
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updateList(groupId) { list in
                    list.isLoading = false
                    list.errorMessage = error.localizedDescription
                }
            }
            if self.generation == currentGen {
                self.channelTasks[groupId] = nil
            }
        }
    }

    private func updateList(_ groupId: Int32, mutate: (inout CategoryChannelListState) -> Void) {
        var list = lists[groupId] ?? CategoryChannelListState()
        mutate(&list)
        lists[groupId] = list
    }
}

// MARK: - Rankings ViewModel

struct RankChartsState {
    var blocks: [RankBlock]?
    var isLoading = false
    var errorMessage: String?
}

@MainActor
final class RankingsViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private var generation = 0
    private var tabsTask: Task<Void, Never>?
    private var chartTasks: [Int32: Task<Void, Never>] = [:]

    @Published private(set) var categories: [RankCategory] = []
    @Published private(set) var selectedCategoryId: Int32?
    @Published private(set) var selectedRankingId: Int32?
    @Published private(set) var charts: [Int32: RankChartsState] = [:]
    @Published private(set) var isTabsLoading = false
    @Published private(set) var tabsError: String?

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    var selectedCategory: RankCategory? {
        guard let id = selectedCategoryId else { return categories.first }
        return categories.first { $0.id == id }
    }

    var selectedTab: RankTab? {
        guard let id = selectedRankingId else { return selectedCategory?.tabs.first }
        return selectedCategory?.tabs.first { $0.rankingId == id }
    }

    var currentChart: RankChartsState {
        guard let id = selectedRankingId else { return RankChartsState() }
        return charts[id] ?? RankChartsState()
    }

    func ensureLoaded() {
        guard categories.isEmpty, !isTabsLoading, tabsTask == nil else { return }
        loadTabs()
    }

    func loadTabs() {
        generation += 1
        let currentGen = generation
        tabsTask?.cancel()
        for task in chartTasks.values { task.cancel() }
        chartTasks.removeAll()
        isTabsLoading = true
        tabsError = nil

        tabsTask = Task { [weak self] in
            guard let self else { return }
            do {
                let loaded = try await self.core.loadRankTabs().filter { !$0.tabs.isEmpty }
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.categories = loaded
                self.isTabsLoading = false
                let category = self.selectedCategoryId.flatMap { id in loaded.first { $0.id == id } } ?? loaded.first
                let tab = self.selectedRankingId.flatMap { rid in category?.tabs.first { $0.rankingId == rid } } ?? category?.tabs.first
                self.selectedCategoryId = category?.id
                self.selectedRankingId = tab?.rankingId
                if let rid = tab?.rankingId {
                    self.loadCharts(rankingId: rid)
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.isTabsLoading = false
                self.tabsError = error.localizedDescription
            }
            if self.generation == currentGen {
                self.tabsTask = nil
            }
        }
    }

    func selectCategory(_ category: RankCategory) {
        guard selectedCategoryId != category.id, let firstTab = category.tabs.first else { return }
        selectedCategoryId = category.id
        selectedRankingId = firstTab.rankingId
        if charts[firstTab.rankingId]?.blocks == nil {
            loadCharts(rankingId: firstTab.rankingId)
        }
    }

    func selectTab(_ tab: RankTab) {
        guard selectedRankingId != tab.rankingId else { return }
        selectedRankingId = tab.rankingId
        if charts[tab.rankingId]?.blocks == nil {
            loadCharts(rankingId: tab.rankingId)
        }
    }

    func refreshAsync() async {
        if let rid = selectedRankingId {
            loadCharts(rankingId: rid)
            if let task = chartTasks[rid] {
                await task.value
            }
        } else {
            loadTabs()
            if let task = tabsTask {
                await task.value
            }
        }
    }

    func retry() {
        if categories.isEmpty || selectedRankingId == nil {
            if !isTabsLoading { loadTabs() }
        } else if let rid = selectedRankingId, charts[rid]?.isLoading != true {
            loadCharts(rankingId: rid)
        }
    }

    private func loadCharts(rankingId: Int32) {
        let currentGen = generation
        chartTasks[rankingId]?.cancel()
        updateChart(rankingId) { state in
            state.isLoading = true
            state.errorMessage = nil
        }

        chartTasks[rankingId] = Task { [weak self] in
            guard let self else { return }
            do {
                let blocks = try await self.core.loadRankElements(rankingId: rankingId)
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updateChart(rankingId) { state in
                    state.blocks = blocks
                    state.isLoading = false
                    state.errorMessage = nil
                }
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.updateChart(rankingId) { state in
                    state.isLoading = false
                    state.errorMessage = error.localizedDescription
                }
            }
            if self.generation == currentGen {
                self.chartTasks[rankingId] = nil
            }
        }
    }

    private func updateChart(_ rankingId: Int32, mutate: (inout RankChartsState) -> Void) {
        var state = charts[rankingId] ?? RankChartsState()
        mutate(&state)
        charts[rankingId] = state
    }
}
