import Combine
import SwiftUI
import ListenTimeCore

struct CategoryAlbumsView: View {
    @EnvironmentObject private var env: AppEnvironment
    let groupId: Int32
    let groupTitle: String
    let channel: CategoryChannel?

    var body: some View {
        CategoryAlbumsHostView(
            groupId: groupId,
            groupTitle: groupTitle,
            channel: channel,
            core: env.core
        )
    }
}

private struct CategoryAlbumsHostView: View {
    @StateObject private var vm: CategoryAlbumsViewModel
    @State private var started = false
    let groupId: Int32
    let groupTitle: String
    let channel: CategoryChannel?

    init(groupId: Int32, groupTitle: String, channel: CategoryChannel?, core: ListenTimeCoreContainer) {
        self.groupId = groupId
        self.groupTitle = groupTitle
        self.channel = channel
        _vm = StateObject(wrappedValue: CategoryAlbumsViewModel(core: core))
    }

    private var title: String {
        if let channel {
            return channel.title
        }
        return String(format: NSLocalizedString("discover.category.featured", comment: ""), groupTitle)
    }

    var body: some View {
        CategoryAlbumsContentView(vm: vm)
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                guard !started else { return }
                started = true
                vm.start(groupId: groupId, metadataValueId: channel?.relationMetadataValueId ?? 0)
            }
    }
}

private struct CategoryAlbumsContentView: View {
    @EnvironmentObject private var env: AppEnvironment
    @ObservedObject var vm: CategoryAlbumsViewModel
    @State private var showFilterSheet = false

    private let columns = [
        GridItem(.adaptive(minimum: 104), spacing: 12)
    ]

    private let sortOptions: [(Int32, String)] = [
        (1, NSLocalizedString("discover.sort.default", comment: "")),
        (2, NSLocalizedString("discover.sort.newest", comment: "")),
        (3, NSLocalizedString("discover.sort.plays", comment: "")),
    ]

    var body: some View {
        VStack(spacing: 0) {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(sortOptions, id: \.0) { sortId, title in
                        DiscoverPillChip(title: title, selected: vm.selectedSort == sortId) {
                            vm.selectSort(sortId)
                        }
                    }

                    if let info = vm.info, !info.dimensions.isEmpty {
                        let filterTitle = vm.filters.isEmpty
                            ? NSLocalizedString("discover.category.filter", comment: "")
                            : String(format: NSLocalizedString("discover.category.filter_count", comment: ""), vm.filters.count)
                        DiscoverPillChip(
                            title: filterTitle,
                            selected: !vm.filters.isEmpty,
                            icon: "line.3.horizontal.decrease.circle"
                        ) {
                            showFilterSheet = true
                        }
                    } else if vm.infoFailed {
                        DiscoverPillChip(
                            title: NSLocalizedString("discover.category.filter_retry", comment: ""),
                            selected: false
                        ) {
                            vm.retryInfo()
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
            }

            ScrollView {
                LazyVStack(spacing: 16) {
                    if !vm.isLoaded && vm.errorMessage != nil {
                        DiscoverErrorView(message: vm.errorMessage ?? "") {
                            vm.retry()
                        }
                    } else if !vm.isLoaded {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else if vm.albums.isEmpty {
                        Text(NSLocalizedString("common.empty", comment: ""))
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else {
                        LazyVGrid(columns: columns, spacing: 14) {
                            ForEach(vm.albums, id: \.id) { album in
                                NavigationLink {
                                    AlbumDetailView(albumId: album.id, initialTitle: album.title)
                                } label: {
                                    AlbumGridCardView(album: album)
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.horizontal, 16)

                        if vm.hasMore {
                            Button {
                                vm.loadMore()
                            } label: {
                                if vm.isLoading {
                                    ProgressView()
                                } else {
                                    Text(NSLocalizedString("discover.load_more", comment: ""))
                                        .font(.subheadline.weight(.medium))
                                }
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 12)
                        } else if let error = vm.errorMessage {
                            DiscoverErrorView(message: error) {
                                vm.retry()
                            }
                        }
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, 100)
            }
            .refreshable {
                await vm.refreshAsync()
            }
        }
        .sheet(isPresented: $showFilterSheet) {
            if let info = vm.info {
                CategoryFilterSheet(
                    core: env.core,
                    info: info,
                    initialFilters: vm.filters
                ) { updated in
                    showFilterSheet = false
                    vm.applyFilters(updated)
                }
            }
        }
    }
}

private struct CategoryFilterSheet: View {
    @Environment(\.dismiss) private var dismiss
    let core: ListenTimeCoreContainer
    let info: CategoryChannelInfo
    @State private var draft: [FilterSelection]
    let onApply: ([FilterSelection]) -> Void

    private let columns = [
        GridItem(.adaptive(minimum: 84), spacing: 8)
    ]

    init(
        core: ListenTimeCoreContainer,
        info: CategoryChannelInfo,
        initialFilters: [FilterSelection],
        onApply: @escaping ([FilterSelection]) -> Void
    ) {
        self.core = core
        self.info = info
        _draft = State(initialValue: initialFilters)
        self.onApply = onApply
    }

    private func selectedValue(for dimensionId: Int32) -> Int32? {
        draft.first { $0.dimensionId == dimensionId }?.valueId
    }

    var body: some View {
        let dimensions = core.reachableCategoryDimensions(info: info, filters: draft)
        CompatNavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    ForEach(dimensions, id: \.id) { dimension in
                        let current = selectedValue(for: dimension.id)
                        VStack(alignment: .leading, spacing: 10) {
                            Text(dimension.title)
                                .font(.headline)

                            LazyVGrid(columns: columns, alignment: .leading, spacing: 8) {
                                DiscoverPillChip(
                                    title: NSLocalizedString("discover.category.all", comment: ""),
                                    selected: current == nil
                                ) {
                                    draft = core.selectCategoryFilterValue(
                                        info: info,
                                        filters: draft,
                                        dimensionId: dimension.id,
                                        valueId: 0
                                    )
                                }

                                ForEach(dimension.values, id: \.id) { value in
                                    DiscoverPillChip(
                                        title: value.title,
                                        selected: current == value.id
                                    ) {
                                        draft = core.selectCategoryFilterValue(
                                            info: info,
                                            filters: draft,
                                            dimensionId: dimension.id,
                                            valueId: value.id
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(16)
            }
            .navigationTitle(NSLocalizedString("discover.category.filter", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("discover.filter.reset", comment: "")) {
                        draft = []
                    }
                    .disabled(draft.isEmpty)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(NSLocalizedString("discover.filter.apply", comment: "")) {
                        onApply(draft)
                    }
                }
            }
        }
    }
}

@MainActor
private final class CategoryAlbumsViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private var generation = 0
    private var infoGeneration = 0
    private var pageTask: Task<Void, Never>?
    private var infoTask: Task<Void, Never>?
    private var groupId: Int32 = 0
    private var metadataValueId: Int32 = 0

    @Published private(set) var info: CategoryChannelInfo?
    @Published private(set) var infoFailed = false
    @Published private(set) var filters: [FilterSelection] = []
    @Published private(set) var selectedSort: Int32 = 1
    @Published private(set) var albums: [Album] = []
    @Published private(set) var page: Int32 = 0
    @Published private(set) var hasMore = false
    @Published private(set) var isLoading = false
    @Published private(set) var errorMessage: String?

    var isLoaded: Bool { page > 0 }

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    func start(groupId: Int32, metadataValueId: Int32) {
        self.groupId = groupId
        self.metadataValueId = metadataValueId
        infoGeneration += 1
        infoTask?.cancel()
        infoTask = nil
        info = nil
        infoFailed = false
        filters = []
        selectedSort = 1
        albums = []
        page = 0
        hasMore = false
        errorMessage = nil
        if metadataValueId > 0 {
            loadInfo()
        }
        loadPage(1)
    }

    func selectSort(_ sort: Int32) {
        guard selectedSort != sort else { return }
        selectedSort = sort
        albums = []
        page = 0
        hasMore = false
        errorMessage = nil
        loadPage(1)
    }

    func applyFilters(_ next: [FilterSelection]) {
        filters = next
        albums = []
        page = 0
        hasMore = false
        errorMessage = nil
        loadPage(1)
    }

    func loadMore() {
        guard isLoaded, hasMore, !isLoading, errorMessage == nil else { return }
        loadPage(page + 1)
    }

    func retry() {
        guard !isLoading else { return }
        loadPage(page + 1)
    }

    func retryInfo() {
        loadInfo()
    }

    func refreshAsync() async {
        loadPage(1)
        if let task = pageTask {
            await task.value
        }
    }

    private func loadInfo() {
        guard metadataValueId > 0, infoTask == nil else { return }
        infoFailed = false
        let currentGen = infoGeneration
        let targetId = metadataValueId
        infoTask = Task { [weak self] in
            guard let self else { return }
            do {
                let loaded = try await self.core.loadCategoryInfo(channelRelationMetadataId: targetId)
                guard !Task.isCancelled, self.infoGeneration == currentGen else { return }
                self.info = loaded
                self.infoFailed = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.infoGeneration == currentGen else { return }
                self.infoFailed = true
            }
            if self.infoGeneration == currentGen {
                self.infoTask = nil
            }
        }
    }

    private func loadPage(_ targetPage: Int32) {
        generation += 1
        let currentGen = generation
        pageTask?.cancel()
        isLoading = true
        errorMessage = nil
        let gid = groupId
        let mvid = metadataValueId
        let sort = selectedSort
        let activeFilters = filters

        pageTask = Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.core.loadCategoryAlbums(
                    groupId: gid,
                    metadataValueId: mvid,
                    page: targetPage,
                    sort: sort,
                    filters: activeFilters
                )
                guard !Task.isCancelled, self.generation == currentGen else { return }
                var nextAlbums = targetPage == 1 ? [] : self.albums
                var seen = Set(nextAlbums.map { $0.id })
                var addedCount = 0
                for album in result.items where seen.insert(album.id).inserted {
                    nextAlbums.append(album)
                    addedCount += 1
                }
                self.albums = nextAlbums
                self.page = result.page
                self.hasMore = result.hasMore && !result.items.isEmpty && (targetPage == 1 || addedCount > 0)
                self.isLoading = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled, self.generation == currentGen else { return }
                self.isLoading = false
                self.errorMessage = error.localizedDescription
            }
            if self.generation == currentGen {
                self.pageTask = nil
            }
        }
    }
}
