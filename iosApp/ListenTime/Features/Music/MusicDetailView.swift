import Combine
import SwiftUI

enum MusicDetailTarget {
    case sheet(MusicSheet, isTopList: Bool)
    case album(MusicAlbum)
    case artist(MusicArtist)

    var title: String {
        switch self {
        case .sheet(let s, _): return s.title
        case .album(let a): return a.title
        case .artist(let ar): return ar.name
        }
    }
}

struct MusicDetailView: View {
    @EnvironmentObject private var env: AppEnvironment
    let target: MusicDetailTarget

    var body: some View {
        MusicDetailHostView(target: target, catalog: env.musicCatalog, library: env.libraryStore)
    }
}

private struct MusicDetailHostView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var library: UserLibraryStore
    @StateObject private var vm: MusicDetailViewModel
    @State private var started = false
    let target: MusicDetailTarget

    init(target: MusicDetailTarget, catalog: MusicCatalogService, library: UserLibraryStore) {
        self.target = target
        self.library = library
        _vm = StateObject(wrappedValue: MusicDetailViewModel(target: target, catalog: catalog))
    }

    var body: some View {
        List {
            Section {
                headerView
            }

            if case .artist = target {
                Section {
                    Picker("", selection: $vm.artistTab) {
                        Text(NSLocalizedString("music.search.songs", comment: "")).tag(0)
                        Text(NSLocalizedString("music.search.albums", comment: "")).tag(1)
                    }
                    .pickerStyle(.segmented)
                    .onChange(of: vm.artistTab) { _ in
                        vm.ensureArtistTabLoaded()
                    }
                }
            }

            if case .artist = target, vm.artistTab == 1 {
                artistAlbumsSection
            } else {
                songsSection
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) {
            Color.clear.frame(height: 80)
        }
        .navigationTitle(vm.displayTitle)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            guard !started else { return }
            started = true
            vm.loadInitial()
        }
    }

    private var headerView: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 14) {
                AlbumCoverView(urlString: vm.displayCover, cornerRadius: 14)
                    .frame(width: 96, height: 96)

                VStack(alignment: .leading, spacing: 6) {
                    Text(vm.displayTitle)
                        .font(.headline)
                        .lineLimit(2)
                    if !vm.displaySubtitle.isEmpty {
                        Text(vm.displaySubtitle)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Text(vm.platformName)
                        .font(.caption2.weight(.semibold))
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color.accentColor.opacity(0.15))
                        .foregroundColor(.accentColor)
                        .clipShape(Capsule())
                }
            }

            if !vm.displayDescription.isEmpty {
                Text(vm.displayDescription)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(3)
            }

            HStack(spacing: 10) {
                if !vm.songs.isEmpty {
                    Button {
                        player.playMusic(songs: vm.songs, startAt: 0)
                    } label: {
                        Label(NSLocalizedString("music.play_all", comment: ""), systemImage: "play.fill")
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                }

                if case .sheet(let sheet, _) = target {
                    let starred = library.isStarred(sheet)
                    Button {
                        library.toggleStar(sheet)
                    } label: {
                        Label(
                            NSLocalizedString(starred ? "library.starred" : "library.star_sheet", comment: ""),
                            systemImage: starred ? "star.fill" : "star"
                        )
                        .font(.subheadline.weight(.medium))
                    }
                    .buttonStyle(.bordered)
                }
            }
        }
        .padding(.vertical, 4)
    }

    @ViewBuilder
    private var songsSection: some View {
        if vm.isLoading && vm.songs.isEmpty {
            Section {
                HStack {
                    Spacer()
                    ProgressView(NSLocalizedString("common.loading", comment: ""))
                    Spacer()
                }
                .padding(.vertical, 20)
            }
        } else if let error = vm.errorMessage, vm.songs.isEmpty {
            Section {
                DiscoverErrorView(message: error) {
                    vm.loadInitial()
                }
            }
        } else if vm.songs.isEmpty {
            Section {
                Text(NSLocalizedString("common.empty", comment: ""))
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 20)
            }
        } else {
            Section {
                ForEach(Array(vm.songs.enumerated()), id: \.element.key) { index, song in
                    HStack(spacing: 8) {
                        Button {
                            player.playMusic(songs: vm.songs, startAt: index)
                        } label: {
                            MusicSongRowView(
                                index: index + 1,
                                song: song,
                                isCurrent: player.activeKind == .music && player.currentSong?.key == song.key
                            )
                        }
                        .buttonStyle(.plain)

                        Button {
                            library.toggleLike(song)
                        } label: {
                            let liked = library.isLiked(song)
                            Image(systemName: liked ? "heart.fill" : "heart")
                                .font(.subheadline)
                                .foregroundColor(liked ? .pink : .secondary)
                                .frame(width: 28, height: 28)
                        }
                        .buttonStyle(.plain)
                    }
                }

                if !vm.isEnd {
                    Button {
                        vm.loadMoreSongs()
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
    }

    @ViewBuilder
    private var artistAlbumsSection: some View {
        if vm.albumsLoading && vm.artistAlbums.isEmpty {
            Section {
                HStack {
                    Spacer()
                    ProgressView(NSLocalizedString("common.loading", comment: ""))
                    Spacer()
                }
                .padding(.vertical, 20)
            }
        } else if vm.artistAlbums.isEmpty {
            Section {
                Text(NSLocalizedString("common.empty", comment: ""))
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 20)
            }
        } else {
            Section {
                ForEach(vm.artistAlbums, id: \.key) { album in
                    NavigationLink {
                        MusicDetailView(target: .album(album))
                    } label: {
                        HStack(spacing: 12) {
                            AlbumCoverView(urlString: album.artwork, cornerRadius: 8)
                                .frame(width: 50, height: 50)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(album.title)
                                    .font(.subheadline.weight(.medium))
                                    .lineLimit(1)
                                Text([album.artist, album.date].filter { !$0.isEmpty }.joined(separator: " · "))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                    }
                }

                if !vm.albumsEnd {
                    Button {
                        vm.loadMoreAlbums()
                    } label: {
                        HStack {
                            Spacer()
                            if vm.albumsLoading {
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
    }
}

struct MusicSongRowView: View {
    var index: Int? = nil
    let song: MusicItem
    let isCurrent: Bool

    var body: some View {
        HStack(spacing: 12) {
            if let index {
                Text("\(index)")
                    .font(.caption.monospacedDigit())
                    .foregroundColor(isCurrent ? .accentColor : .secondary)
                    .frame(width: 26, alignment: .center)
            } else {
                AlbumCoverView(urlString: song.artwork, cornerRadius: 8)
                    .frame(width: 44, height: 44)
            }

            VStack(alignment: .leading, spacing: 3) {
                Text(song.title)
                    .font(.body)
                    .foregroundColor(isCurrent ? .accentColor : .primary)
                    .lineLimit(1)
                let sub = [song.artist, song.album].filter { !$0.isEmpty }.joined(separator: " · ")
                if !sub.isEmpty {
                    Text(sub)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 4)

            if isCurrent {
                Image(systemName: "waveform")
                    .foregroundColor(.accentColor)
            } else if song.durationSeconds > 0 {
                Text(formatSeconds(song.durationSeconds))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.vertical, 3)
        .contentShape(Rectangle())
    }
}

@MainActor
private final class MusicDetailViewModel: ObservableObject {
    private let catalog: MusicCatalogService
    private var target: MusicDetailTarget
    private var songsTask: Task<Void, Never>?
    private var albumsTask: Task<Void, Never>?

    @Published var artistTab: Int = 0
    @Published private(set) var displayTitle: String
    @Published private(set) var displaySubtitle: String
    @Published private(set) var displayCover: String?
    @Published private(set) var displayDescription: String
    @Published private(set) var platformName: String

    @Published private(set) var songs: [MusicItem] = []
    @Published private(set) var page: Int = 0
    @Published private(set) var isEnd = false
    @Published private(set) var isLoading = false
    @Published private(set) var errorMessage: String?

    @Published private(set) var artistAlbums: [MusicAlbum] = []
    @Published private(set) var albumsPage: Int = 0
    @Published private(set) var albumsEnd = false
    @Published private(set) var albumsLoading = false

    init(target: MusicDetailTarget, catalog: MusicCatalogService) {
        self.target = target
        self.catalog = catalog
        switch target {
        case .sheet(let s, _):
            self.displayTitle = s.title
            self.displaySubtitle = s.artist
            self.displayCover = s.coverUrl
            self.displayDescription = s.description
            self.platformName = s.platform
        case .album(let a):
            self.displayTitle = a.title
            self.displaySubtitle = [a.artist, a.date].filter { !$0.isEmpty }.joined(separator: " · ")
            self.displayCover = a.artwork
            self.displayDescription = a.description
            self.platformName = a.platform
        case .artist(let ar):
            self.displayTitle = ar.name
            self.displaySubtitle = ar.fans.map { String(format: NSLocalizedString("discover.anchor.fans", comment: ""), formatCompactCount($0)) } ?? ""
            self.displayCover = ar.avatar
            self.displayDescription = ar.description
            self.platformName = ar.platform
        }
    }

    func loadInitial() {
        loadSongs(page: 1)
    }

    func loadMoreSongs() {
        guard !isLoading, !isEnd else { return }
        loadSongs(page: page + 1)
    }

    func ensureArtistTabLoaded() {
        if artistTab == 1 && albumsPage == 0 && !albumsLoading {
            loadAlbums(page: 1)
        }
    }

    func loadMoreAlbums() {
        guard !albumsLoading, !albumsEnd else { return }
        loadAlbums(page: albumsPage + 1)
    }

    private func loadSongs(page targetPage: Int) {
        songsTask?.cancel()
        isLoading = true
        errorMessage = nil

        songsTask = Task { [weak self] in
            guard let self else { return }
            do {
                let pageResult: PluginPage<MusicItem>
                switch self.target {
                case .sheet(let sheet, let isTopList):
                    let detail = isTopList
                        ? try await self.catalog.topListDetail(sheet: sheet, page: targetPage)
                        : try await self.catalog.sheetDetail(sheet: sheet, page: targetPage)
                    self.target = .sheet(detail.item, isTopList: isTopList)
                    self.displayTitle = detail.item.title
                    if !detail.item.artist.isEmpty { self.displaySubtitle = detail.item.artist }
                    if let c = detail.item.coverUrl { self.displayCover = c }
                    if !detail.item.description.isEmpty { self.displayDescription = detail.item.description }
                    pageResult = detail.songs
                case .album(let album):
                    let detail = try await self.catalog.albumDetail(album: album, page: targetPage)
                    self.target = .album(detail.item)
                    self.displayTitle = detail.item.title
                    if let c = detail.item.artwork { self.displayCover = c }
                    if !detail.item.description.isEmpty { self.displayDescription = detail.item.description }
                    pageResult = detail.songs
                case .artist(let artist):
                    pageResult = try await self.catalog.artistSongs(artist: artist, page: targetPage)
                }
                guard !Task.isCancelled else { return }
                var next = targetPage == 1 ? [] : self.songs
                var seen = Set(next.map { $0.key })
                var added = 0
                for song in pageResult.items where seen.insert(song.key).inserted {
                    next.append(song)
                    added += 1
                }
                self.songs = next
                self.page = targetPage
                self.isEnd = pageResult.isEnd || (targetPage > 1 && added == 0)
                self.isLoading = false
            } catch is CancellationError {
                return
            } catch {
                guard !Task.isCancelled else { return }
                self.isLoading = false
                self.errorMessage = error.localizedDescription
            }
            self.songsTask = nil
        }
    }

    private func loadAlbums(page targetPage: Int) {
        guard case .artist(let artist) = target else { return }
        albumsTask?.cancel()
        albumsLoading = true

        albumsTask = Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.catalog.artistAlbums(artist: artist, page: targetPage)
                guard !Task.isCancelled else { return }
                var next = targetPage == 1 ? [] : self.artistAlbums
                var seen = Set(next.map { $0.key })
                var added = 0
                for item in result.items where seen.insert(item.key).inserted {
                    next.append(item)
                    added += 1
                }
                self.artistAlbums = next
                self.albumsPage = targetPage
                self.albumsEnd = result.isEnd || (targetPage > 1 && added == 0)
                self.albumsLoading = false
            } catch {
                guard !Task.isCancelled else { return }
                self.albumsLoading = false
            }
            self.albumsTask = nil
        }
    }
}
