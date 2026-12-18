import Combine
import SwiftUI

struct MusicSearchView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        MusicSearchHostView(pluginManager: env.pluginManager, catalog: env.musicCatalog)
    }
}

private struct MusicSearchHostView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var pluginManager: PluginManager
    @StateObject private var vm: MusicSearchViewModel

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
        let platforms = pluginManager.enabledPlugins.filter { $0.supportsSearch(vm.selectedType) }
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
                        ForEach(platforms) { plugin in
                            let selected = vm.activePlatform == plugin.platform
                            Button {
                                vm.selectPlatform(plugin.platform)
                            } label: {
                                Text(plugin.platform)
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
                    switch vm.selectedType {
                    case .music, .lyric:
                        ForEach(Array(vm.songs.enumerated()), id: \.element.key) { index, song in
                            Button {
                                player.playMusic(songs: vm.songs, startAt: index)
                            } label: {
                                MusicSongRowView(
                                    song: song,
                                    isCurrent: player.activeKind == .music && player.currentSong?.key == song.key
                                )
                            }
                            .buttonStyle(.plain)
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

    func ensurePlatformSelected() {
        let supported = pluginManager.enabledPlugins.filter { $0.supportsSearch(selectedType) }
        if let active = activePlatform, supported.contains(where: { $0.platform == active }) {
            return
        }
        activePlatform = supported.first?.platform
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
        runSearch(platform: platform, keyword: trimmed, targetPage: 1)
    }

    func loadMore() {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, !isLoading, !isEnd, let platform = activePlatform else { return }
        runSearch(platform: platform, keyword: trimmed, targetPage: page + 1)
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

    private func runSearch(platform: String, keyword: String, targetPage: Int) {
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
