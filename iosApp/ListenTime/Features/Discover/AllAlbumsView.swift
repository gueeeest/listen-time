import Combine
import SwiftUI
import ListenTimeCore

struct AllAlbumsView: View {
    @EnvironmentObject private var env: AppEnvironment
    let initialCategoryId: Int32

    var body: some View {
        AllAlbumsHostView(initialCategoryId: initialCategoryId, core: env.core)
    }
}

private struct AllAlbumsHostView: View {
    @StateObject private var vm: AllAlbumsViewModel
    @State private var started = false
    let initialCategoryId: Int32

    init(initialCategoryId: Int32, core: ListenTimeCoreContainer) {
        self.initialCategoryId = initialCategoryId
        _vm = StateObject(wrappedValue: AllAlbumsViewModel(core: core))
    }

    var body: some View {
        AllAlbumsContentView(vm: vm)
            .navigationTitle(NSLocalizedString("discover.all_albums", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                guard !started else { return }
                started = true
                vm.start(categoryId: initialCategoryId)
            }
    }
}

private struct AllAlbumsContentView: View {
    @ObservedObject var vm: AllAlbumsViewModel

    private let columns = [
        GridItem(.adaptive(minimum: 104), spacing: 12)
    ]

    private let sortOptions: [(Int32, String)] = [
        (1, NSLocalizedString("discover.sort.default", comment: "")),
        (2, NSLocalizedString("discover.sort.recent", comment: "")),
        (3, NSLocalizedString("discover.sort.plays", comment: "")),
    ]

    var body: some View {
        VStack(spacing: 0) {
            if !vm.categories.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        DiscoverPillChip(
                            title: NSLocalizedString("discover.category.all", comment: ""),
                            selected: vm.selectedCategoryId == 0
                        ) {
                            vm.select(categoryId: 0)
                        }
                        ForEach(vm.categories, id: \.id) { category in
                            DiscoverPillChip(
                                title: category.title,
                                selected: vm.selectedCategoryId == category.id
                            ) {
                                vm.select(categoryId: category.id)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.top, 8)
                    .padding(.bottom, 4)
                }
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(sortOptions, id: \.0) { sortId, title in
                        DiscoverPillChip(title: title, selected: vm.selectedSort == sortId) {
                            vm.select(sort: sortId)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 6)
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
                                    AlbumGridCardView(album: album, stats: vm.stats[album.id])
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
    }
}

@MainActor
private final class AllAlbumsViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private var generation = 0
    private var pageTask: Task<Void, Never>?
    private var categoriesTask: Task<Void, Never>?

    @Published private(set) var categories: [BrowseCategory] = []
    @Published private(set) var selectedCategoryId: Int32 = 0
    @Published private(set) var selectedSort: Int32 = 1
    @Published private(set) var albums: [Album] = []
    @Published private(set) var stats: [String: AlbumStats] = [:]
    @Published private(set) var page: Int32 = 0
    @Published private(set) var hasMore = false
    @Published private(set) var isLoading = false
    @Published private(set) var errorMessage: String?

    var isLoaded: Bool { page > 0 }

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    func start(categoryId: Int32) {
        selectedCategoryId = max(0, categoryId)
        selectedSort = 1
        albums = []
        stats = [:]
        page = 0
        hasMore = false
        errorMessage = nil
        loadCategories()
        loadPage(1)
    }

    func select(categoryId: Int32? = nil, sort: Int32? = nil) {
        let nextCategory = categoryId ?? selectedCategoryId
        let nextSort = sort ?? selectedSort
        guard nextCategory != selectedCategoryId || nextSort != selectedSort else { return }
        selectedCategoryId = nextCategory
        selectedSort = nextSort
        albums = []
        stats = [:]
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

    func refreshAsync() async {
        loadPage(1)
        if let task = pageTask {
            await task.value
        }
    }

    private func loadCategories() {
        guard categories.isEmpty, categoriesTask == nil else { return }
        categoriesTask = Task { [weak self] in
            guard let self else { return }
            do {
                let loaded = try await self.core.loadBrowseCategories()
                guard !Task.isCancelled else { return }
                self.categories = loaded
                if self.selectedCategoryId != 0 && !loaded.contains(where: { $0.id == self.selectedCategoryId }) {
                    self.select(categoryId: 0)
                }
            } catch {
                // Non-fatal: albums still browse without the category bar.
            }
            self.categoriesTask = nil
        }
    }

    private func loadPage(_ targetPage: Int32) {
        generation += 1
        let currentGen = generation
        pageTask?.cancel()
        isLoading = true
        errorMessage = nil
        let categoryId = selectedCategoryId
        let sort = selectedSort

        pageTask = Task { [weak self] in
            guard let self else { return }
            do {
                let listing = try await self.core.loadAllAlbums(categoryId: categoryId, sort: sort, page: targetPage)
                guard !Task.isCancelled, self.generation == currentGen else { return }
                var nextAlbums = targetPage == 1 ? [] : self.albums
                var seen = Set(nextAlbums.map { $0.id })
                var addedCount = 0
                for album in listing.albums where seen.insert(album.id).inserted {
                    nextAlbums.append(album)
                    addedCount += 1
                }
                if targetPage == 1 {
                    self.stats = listing.stats
                } else {
                    for (key, value) in listing.stats {
                        self.stats[key] = value
                    }
                }
                self.albums = nextAlbums
                self.page = listing.page
                self.hasMore = listing.hasMore && (targetPage == 1 || addedCount > 0)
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
