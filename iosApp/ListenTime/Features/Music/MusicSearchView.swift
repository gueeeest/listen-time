import Combine
import SwiftUI

private let aggregateSearchKey = "__aggregate__"

struct MusicSearchView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        MusicSearchHostView(pluginManager: env.pluginManager, catalog: env.musicCatalog)
    }
}

private struct MusicSearchHostView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var pluginManager: PluginManager
    @StateObject private var vm: MusicSearchViewModel
    @State private var showScopeSheet = false

    private let searchTypes: [(MusicSearchType, String)] = [
        (.music, NSLocalizedString("music.search.songs", comment: "")),
        (.album, NSLocalizedString("music.search.albums", comment: "")),
        (.artist, NSLocalizedString("music.search.artists", comment: "")),
        (.sheet, NSLocalizedString("music.search.sheets", comment: "")),
    ]

    init(pluginManager: PluginManager, catalog: MusicCatalogService) {
        self.pluginManager = pluginManager
        _vm = StateObject(wrappedValue: MusicSearchViewModel(pluginManager: pluginManager, catalog: catalog))
    }

    var body: some View {
        let platforms = pluginManager.enabledCatalogPlugins.filter { $0.supportsSearch(vm.selectedType) }
        let showAggregate = platforms.count >= 2
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                HStack {
                    Image(systemName: "magnifyingglass")
                        .foregroundStyle(.secondary)
                    TextField(NSLocalizedString("music.search.placeholder", comment: ""), text: $vm.query)
                        .submitLabel(.search)
                        .onSubmit {
                            vm.submitSearch()
                        }
                    if !vm.query.isEmpty {
                        Button {
                            vm.query = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundStyle(.secondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(Color(.secondarySystemGroupedBackground))
                .clipShape(RoundedRectangle(cornerRadius: 12))

                Button(NSLocalizedString("search.title", comment: "")) {
                    vm.submitSearch()
                }
                .buttonStyle(.borderedProminent)
                .disabled(vm.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(searchTypes, id: \.0) { type, label in
                        DiscoverPillChip(title: label, selected: vm.selectedType == type) {
                            vm.selectType(type)
                        }
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
            }

            if !platforms.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        if showAggregate {
                            let isAgg = vm.activePlatform == aggregateSearchKey
                            Button {
                                vm.selectPlatform(aggregateSearchKey)
                            } label: {
                                HStack(spacing: 4) {
                                    Image(systemName: "square.stack.3d.up.fill")
                                        .font(.system(size: 10))
                                    Text(NSLocalizedString("music.search.aggregate", comment: ""))
                                }
                                .font(.caption.weight(isAgg ? .semibold : .regular))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(isAgg ? Color.accentColor.opacity(0.20) : Color.secondary.opacity(0.08))
                                .foregroundColor(isAgg ? .accentColor : .secondary)
                                .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)

                            if isAgg {
                                Button {
                                    showScopeSheet = true
                                } label: {
                                    Image(systemName: "slider.horizontal.3")
                                        .font(.caption.weight(.semibold))
                                        .padding(6)
                                        .background(Color.secondary.opacity(0.10))
                                        .foregroundColor(.secondary)
                                        .clipShape(Circle())
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        ForEach(platforms) { plugin in
                            let selected = vm.activePlatform == plugin.platform
                            Button {
                                vm.selectPlatform(plugin.platform)
                            } label: {
                                Text(plugin.displayName)
                                    .font(.caption.weight(selected ? .semibold : .regular))
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 6)
                                    .background(selected ? Color.accentColor.opacity(0.18) : Color.secondary.opacity(0.08))
                                    .foregroundColor(selected ? .accentColor : .secondary)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }
            }

            Divider()

            List {
                if platforms.isEmpty {
                    Text(NSLocalizedString("music.unsupported", comment: ""))
                        .foregroundStyle(.secondary)
                } else if vm.isLoading && vm.isEmptyResults {
                    HStack {
                        Spacer()
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                        Spacer()
                    }
                    .padding(.vertical, 24)
                } else if let error = vm.errorMessage, vm.isEmptyResults {
                    DiscoverErrorView(message: error) {
                        vm.submitSearch()
                    }
                } else if !vm.hasSearched {
                    Text(NSLocalizedString("music.search.hint", comment: ""))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 32)
                } else if vm.isEmptyResults {
                    Text(NSLocalizedString("common.empty", comment: ""))
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 32)
                } else {
                    let isAggregate = vm.activePlatform == aggregateSearchKey
                    switch vm.selectedType {
                    case .music, .lyric:
                        ForEach(Array(vm.songs.enumerated()), id: \.element.key) { index, song in
                            HStack(spacing: 8) {
                                Button {
                                    player.playMusic(songs: vm.songs, startAt: index)
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        MusicSongRowView(
                                            song: song,
                                            isCurrent: player.activeKind == .music && player.currentSong?.key == song.key
                                        )
                                        if isAggregate {
                                            sourceTag(for: song.platform)
                                                .padding(.leading, 56)
                                        }
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    case .album:
                        ForEach(vm.albums, id: \.key) { album in
                            NavigationLink {
                                MusicDetailView(target: .album(album))
                            } label: {
                                HStack(spacing: 12) {
                                    AlbumCoverView(urlString: album.artwork, cornerRadius: 8)
                                        .frame(width: 48, height: 48)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(album.title).font(.body).lineLimit(1)
                                        Text([album.artist, album.date].filter { !$0.isEmpty }.joined(separator: " · "))
                                            .font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                        if isAggregate {
                                            sourceTag(for: album.platform)
                                        }
                                    }
                                }
                            }
                        }
                    case .artist:
                        ForEach(vm.artists, id: \.key) { artist in
                            NavigationLink {
                                MusicDetailView(target: .artist(artist))
                            } label: {
                                HStack(spacing: 12) {
                                    AlbumCoverView(urlString: artist.avatar, cornerRadius: 24)
                                        .frame(width: 48, height: 48)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(artist.name).font(.body).lineLimit(1)
                                        if let fans = artist.fans, fans > 0 {
                                            Text(String(format: NSLocalizedString("discover.anchor.fans", comment: ""), formatCompactCount(fans)))
                                                .font(.caption).foregroundStyle(.secondary)
                                        }
                                        if isAggregate {
                                            sourceTag(for: artist.platform)
                                        }
                                    }
                                }
                            }
                        }
                    case .sheet:
                        ForEach(vm.sheets, id: \.key) { sheet in
                            NavigationLink {
                                MusicDetailView(target: .sheet(sheet, isTopList: false))
                            } label: {
                                HStack(spacing: 12) {
                                    AlbumCoverView(urlString: sheet.coverUrl, cornerRadius: 8)
                                        .frame(width: 48, height: 48)
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(sheet.title).font(.body).lineLimit(1)
                                        if !sheet.artist.isEmpty {
                                            Text(sheet.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                        }
                                        if isAggregate {
                                            sourceTag(for: sheet.platform)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if !vm.isEnd {
                        Button {
                            vm.loadMore()
                        } label: {
                            HStack {
                                Spacer()
                                if vm.isLoading {
                                    ProgressView()
                                } else {
                                    Text(NSLocalizedString("discover.load_more", comment: ""))
                                }
                                Spacer()
                            }
                        }
                    }
                }
            }
            .listStyle(.plain)
            .safeAreaInset(edge: .bottom) {
                Color.clear.frame(height: 80)
            }
        }
        .navigationTitle(NSLocalizedString("music.search.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            vm.ensurePlatformSelected()
        }
        .sheet(isPresented: $showScopeSheet) {
            AggregateScopeSheet(
                candidates: platforms,
                selectedPlatforms: vm.effectiveAggregateScope(from: platforms)
            ) { updated in
                showScopeSheet = false
                vm.setAggregateScope(updated)
            }
        }
    }

    private func sourceTag(for platform: String) -> some View {
        let name = pluginManager.installedPlugin(for: platform)?.displayName ?? platform
        return Text(name)
            .font(.system(size: 10, weight: .semibold))
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color.accentColor.opacity(0.14))
            .foregroundColor(.accentColor)
            .clipShape(Capsule())
    }
}

private struct AggregateScopeSheet: View {
    @Environment(\.dismiss) private var dismiss
    let candidates: [InstalledPlugin]
    @State private var selected: Set<String>
    let onApply: (Set<String>) -> Void

    init(candidates: [InstalledPlugin], selectedPlatforms: Set<String>, onApply: @escaping (Set<String>) -> Void) {
        self.candidates = candidates
        _selected = State(initialValue: selectedPlatforms)
        self.onApply = onApply
    }

    var body: some View {
        CompatNavigationStack {
            List {
                ForEach(candidates) { plugin in
                    Button {
                        if selected.contains(plugin.platform) {
                            if selected.count > 1 {
                                selected.remove(plugin.platform)
                            }
                        } else {
                            selected.insert(plugin.platform)
                        }
                    } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(plugin.displayName).foregroundColor(.primary)
                                Text(plugin.protocolType.badgeLabel).font(.caption2).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if selected.contains(plugin.platform) {
                                Image(systemName: "checkmark.circle.fill").foregroundColor(.accentColor)
                            } else {
                                Image(systemName: "circle").foregroundStyle(.secondary)
                            }
                        }
                    }
                }
            }
            .navigationTitle(NSLocalizedString("music.search.aggregate_scope", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("common.cancel", comment: "")) { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(NSLocalizedString("common.confirm", comment: "")) {
                        onApply(selected)
                    }
                }
            }
        }
    }
}

@MainActor
private final class MusicSearchViewModel: ObservableObject {
    private let pluginManager: PluginManager
    private let catalog: MusicCatalogService
    private var task: Task<Void, Never>?

    @Published var query: String = ""
    @Published private(set) var selectedType: MusicSearchType = .music
    @Published private(set) var activePlatform: String?
    @Published private(set) var customAggregateScope: Set<String>?
    @Published private(set) var songs: [MusicItem] = []
    @Published private(set) var albums: [MusicAlbum] = []
    @Published private(set) var artists: [MusicArtist] = []
    @Published private(set) var sheets: [MusicSheet] = []
    @Published private(set) var page: Int = 0
    @Published private(set) var isEnd = true
    @Published private(set) var isLoading = false
    @Published private(set) var hasSearched = false
    @Published private(set) var errorMessage: String?

    var isEmptyResults: Bool {
        switch selectedType {
        case .music, .lyric: return songs.isEmpty
        case .album: return albums.isEmpty
        case .artist: return artists.isEmpty
        case .sheet: return sheets.isEmpty
        }
    }

    init(pluginManager: PluginManager, catalog: MusicCatalogService) {
        self.pluginManager = pluginManager
        self.catalog = catalog
    }

    func effectiveAggregateScope(from supported: [InstalledPlugin]) -> Set<String> {
        if let custom = customAggregateScope {
            let valid = Set(supported.map(\.platform)).intersection(custom)
            if !valid.isEmpty { return valid }
        }
        return Set(supported.prefix(5).map(\.platform))
    }

    func setAggregateScope(_ scope: Set<String>) {
        customAggregateScope = scope
        if hasSearched && activePlatform == aggregateSearchKey {
            submitSearch()
        }
    }

    func ensurePlatformSelected() {
        let supported = pluginManager.enabledCatalogPlugins.filter { $0.supportsSearch(selectedType) }
        if activePlatform == aggregateSearchKey {
            if supported.count >= 2 { return }
            activePlatform = supported.first?.platform
            return
        }
        if let active = activePlatform, supported.contains(where: { $0.platform == active }) {
            return
        }
        // Default to Aggregate Search whenever 2+ catalog plugins are enabled!
        activePlatform = supported.count >= 2 ? aggregateSearchKey : supported.first?.platform
    }

    func selectType(_ type: MusicSearchType) {
        guard selectedType != type else { return }
        selectedType = type
        ensurePlatformSelected()
        if hasSearched {
            submitSearch()
        }
    }

    func selectPlatform(_ platform: String) {
        guard activePlatform != platform else { return }
        activePlatform = platform
        if hasSearched {
            submitSearch()
        }
    }

    func submitSearch() {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        ensurePlatformSelected()
        guard let platform = activePlatform else { return }
        hasSearched = true
        clearResults()
        if platform == aggregateSearchKey {
            runAggregateSearch(keyword: trimmed)
        } else {
            runSingleSearch(platform: platform, keyword: trimmed, targetPage: 1)
        }
    }

    func loadMore() {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !isLoading, !isEnd, let platform = activePlatform, platform != aggregateSearchKey else { return }
        runSingleSearch(platform: platform, keyword: trimmed, targetPage: page + 1)
    }

    private func clearResults() {
        songs = []
        albums = []
        artists = []
        sheets = []
        page = 0
        isEnd = true
        errorMessage = nil
    }

    private func runAggregateSearch(keyword: String) {
        task?.cancel()
        let supported = pluginManager.enabledCatalogPlugins.filter { $0.supportsSearch(selectedType) }
        let scope = effectiveAggregateScope(from: supported)
        let targetPlatforms = supported.map(\.platform).filter { scope.contains($0) }
        guard !targetPlatforms.isEmpty else {
            isLoading = false
            isEnd = true
            return
        }

        isLoading = true
        errorMessage = nil
        let type = selectedType

        task = Task { [weak self] in
            guard let self else { return }
            var songBuckets: [String: [MusicItem]] = [:]
            var albumBuckets: [String: [MusicAlbum]] = [:]
            var artistBuckets: [String: [MusicArtist]] = [:]
            var sheetBuckets: [String: [MusicSheet]] = [:]
            var anySucceeded = false

            await withTaskGroup(of: (String, [MusicItem], [MusicAlbum], [MusicArtist], [MusicSheet], Bool).self) { group in
                for platform in targetPlatforms {
                    group.addTask { [catalog] in
                        do {
                            switch type {
                            case .music, .lyric:
                                let res = try await catalog.searchSongs(platform: platform, query: keyword, page: 1)
                                return (platform, res.items, [], [], [], true)
                            case .album:
                                let res = try await catalog.searchAlbums(platform: platform, query: keyword, page: 1)
                                return (platform, [], res.items, [], [], true)
                            case .artist:
                                let res = try await catalog.searchArtists(platform: platform, query: keyword, page: 1)
                                return (platform, [], [], res.items, [], true)
                            case .sheet:
                                let res = try await catalog.searchSheets(platform: platform, query: keyword, page: 1)
                                return (platform, [], [], [], res.items, true)
                            }
                        } catch {
                            return (platform, [], [], [], [], false)
                        }
                    }
                }

                for await (platform, s, al, ar, sh, ok) in group {
                    if Task.isCancelled { break }
                    if ok { anySucceeded = true }
                    songBuckets[platform] = s
                    albumBuckets[platform] = al
                    artistBuckets[platform] = ar
                    sheetBuckets[platform] = sh
                }
            }

            guard !Task.isCancelled else { return }
            switch type {
            case .music, .lyric:
                self.songs = Self.interleave(order: targetPlatforms, buckets: songBuckets, keyOf: \.key)
            case .album:
                self.albums = Self.interleave(order: targetPlatforms, buckets: albumBuckets, keyOf: \.key)
            case .artist:
                self.artists = Self.interleave(order: targetPlatforms, buckets: artistBuckets, keyOf: \.key)
            case .sheet:
                self.sheets = Self.interleave(order: targetPlatforms, buckets: sheetBuckets, keyOf: \.key)
            }
            self.page = 1
            self.isEnd = true
            self.isLoading = false
            if !anySucceeded && self.isEmptyResults {
                self.errorMessage = NSLocalizedString("music.error.empty", comment: "")
            }
            self.task = nil
        }
    }

    private static func interleave<T>(order: [String], buckets: [String: [T]], keyOf: (T) -> String) -> [T] {
        var result: [T] = []
        var seen = Set<String>()
        let maxCount = order.map { buckets[$0]?.count ?? 0 }.max() ?? 0
        for row in 0..<maxCount {
            for platform in order {
                guard let items = buckets[platform], row < items.count else { continue }
                let item = items[row]
                if seen.insert(keyOf(item)).inserted {
                    result.append(item)
                }
            }
        }
        return result
    }

    private func runSingleSearch(platform: String, keyword: String, targetPage: Int) {
        task?.cancel()
        isLoading = true
        errorMessage = nil
        let type = selectedType

        task = Task { [weak self] in
            guard let self else { return }
            do {
                switch type {
                case .music, .lyric:
                    let res = try await self.catalog.searchSongs(platform: platform, query: keyword, page: targetPage)
                    guard !Task.isCancelled else { return }
                    var list = targetPage == 1 ? [] : self.songs
                    var seen = Set(list.map { $0.key })
                    var added = 0
                    for item in res.items where seen.insert(item.key).inserted {
                        list.append(item)
                        added += 1
                    }
                    self.songs = list
                    self.isEnd = res.isEnd || (targetPage > 1 && added == 0)
                case .album:
                    let res = try await self.catalog.searchAlbums(platform: platform, query: keyword, page: targetPage)
                    guard !Task.isCancelled else { return }
                    var list = targetPage == 1 ? [] : self.albums
                    var seen = Set(list.map { $0.key })
                    var added = 0
                    for item in res.items where seen.insert(item.key).inserted {
                        list.append(item)
                        added += 1
                    }
                    self.albums = list
                    self.isEnd = res.isEnd || (targetPage > 1 && added == 0)
                case .artist:
                    let res = try await self.catalog.searchArtists(platform: platform, query: keyword, page: targetPage)
                    guard !Task.isCancelled else { return }
                    var list = targetPage == 1 ? [] : self.artists
                    var seen = Set(list.map { $0.key })
                    var added = 0
                    for item in res.items where seen.insert(item.key).inserted {
                        list.append(item)
                        added += 1
                    }
                    self.artists = list
                    self.isEnd = res.isEnd || (targetPage > 1 && added == 0)
                case .sheet:
                    let res = try await self.catalog.searchSheets(platform: platform, query: keyword, page: targetPage)
                    guard !Task.isCancelled else { return }
                    var list = targetPage == 1 ? [] : self.sheets
                    var seen = Set(list.map { $0.key })
                    var added = 0
                    for item in res.items where seen.insert(item.key).inserted {
                        list.append(item)
                        added += 1
                    }
                    self.sheets = list
                    self.isEnd = res.isEnd || (targetPage > 1 && added == 0)
                }
                self.page = targetPage
                self.isLoading = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoading = false
                self.errorMessage = error.localizedDescription
            }
            self.task = nil
        }
    }
}
