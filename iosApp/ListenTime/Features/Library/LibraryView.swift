import Combine
import SwiftUI
import ListenTimeCore

struct LibraryView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        LibraryHostView(library: env.libraryStore)
            .navigationTitle(NSLocalizedString("tab.library", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                Task { await env.bootstrapIfNeeded() }
            }
    }
}

private struct LibraryHostView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var library: UserLibraryStore

    private var isSignedIn: Bool {
        !env.accountsSnapshot.accounts.isEmpty
    }

    var body: some View {
        List {
            recentHistorySection
            audiobookCollectionSection
            musicCollectionSection
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) {
            Color.clear.frame(height: 80)
        }
    }

    // MARK: - 1. Recent History (Unified Audiobook + Music)

    private var recentHistorySection: some View {
        Section {
            if library.history.isEmpty {
                Text(NSLocalizedString("library.recent.empty", comment: ""))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.vertical, 6)
            } else {
                ForEach(library.history.prefix(6)) { entry in
                    historyRow(entry)
                }
                if library.history.count > 6 {
                    NavigationLink {
                        RecentHistoryView(library: library)
                    } label: {
                        HStack {
                            Text(String(format: NSLocalizedString("library.recent.view_all", comment: ""), library.history.count))
                                .font(.subheadline)
                                .foregroundColor(.accentColor)
                            Spacer()
                        }
                    }
                }
            }
        } header: {
            HStack {
                Text(NSLocalizedString("library.recent.title", comment: ""))
                Spacer()
                if !library.history.isEmpty {
                    NavigationLink(NSLocalizedString("discover.more", comment: "")) {
                        RecentHistoryView(library: library)
                    }
                    .font(.caption)
                    .textCase(nil)
                }
            }
        }
    }

    @ViewBuilder
    private func historyRow(_ entry: ListenHistoryEntry) -> some View {
        if entry.kind == .music, let song = entry.song {
            Button {
                player.playMusic(songs: [song], startAt: 0)
            } label: {
                historyRowContent(entry: entry, isMusic: true)
            }
            .buttonStyle(.plain)
        } else if let albumId = entry.albumId, !albumId.isEmpty {
            NavigationLink {
                AlbumDetailView(albumId: albumId, initialTitle: entry.subtitle.isEmpty ? entry.title : entry.subtitle)
            } label: {
                historyRowContent(entry: entry, isMusic: false)
            }
        } else {
            historyRowContent(entry: entry, isMusic: false)
        }
    }

    private func historyRowContent(entry: ListenHistoryEntry, isMusic: Bool) -> some View {
        HStack(spacing: 12) {
            AlbumCoverView(urlString: entry.coverUrl, cornerRadius: 10)
                .frame(width: 48, height: 48)

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(entry.title)
                        .font(.subheadline.weight(.medium))
                        .foregroundColor(.primary)
                        .lineLimit(1)
                    Text(NSLocalizedString(isMusic ? "tab.music" : "tab.listen", comment: ""))
                        .font(.system(size: 10, weight: .semibold))
                        .padding(.horizontal, 6)
                        .padding(.vertical, 2)
                        .background(isMusic ? Color.purple.opacity(0.14) : Color.accentColor.opacity(0.15))
                        .foregroundColor(isMusic ? .purple : .accentColor)
                        .clipShape(Capsule())
                }

                if !entry.subtitle.isEmpty {
                    Text(entry.subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }

                if !isMusic, let pos = entry.positionSeconds, let dur = entry.durationSeconds, dur > 0 {
                    Text("\(formatSeconds(pos)) / \(formatSeconds(dur))")
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 4)
        }
        .padding(.vertical, 2)
    }

    // MARK: - 2. Audiobook Cloud Collections

    private var audiobookCollectionSection: some View {
        Section(NSLocalizedString("library.audiobook.section", comment: "")) {
            if isSignedIn {
                NavigationLink {
                    XimalayaSubscriptionsView()
                } label: {
                    Label(NSLocalizedString("library.subscriptions", comment: ""), systemImage: "bookmark.circle")
                }

                NavigationLink {
                    XimalayaFavoritesView()
                } label: {
                    Label(NSLocalizedString("library.favorite_tracks", comment: ""), systemImage: "star.circle")
                }

                NavigationLink {
                    XimalayaCloudHistoryView()
                } label: {
                    Label(NSLocalizedString("library.cloud_history", comment: ""), systemImage: "icloud")
                }
            } else {
                NavigationLink {
                    AccountView()
                } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        Label(NSLocalizedString("library.sign_in_prompt", comment: ""), systemImage: "person.crop.circle.badge.plus")
                            .font(.subheadline.weight(.medium))
                        Text(NSLocalizedString("library.sign_in_hint", comment: ""))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 4)
                }
            }
        }
    }

    // MARK: - 3. Music Collections

    private var musicCollectionSection: some View {
        Section(NSLocalizedString("library.music.section", comment: "")) {
            NavigationLink {
                LikedSongsView(library: library)
            } label: {
                HStack {
                    Label(NSLocalizedString("library.liked_songs", comment: ""), systemImage: "heart.fill")
                        .foregroundColor(.pink)
                    Spacer()
                    Text("\(library.likedSongs.count)")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }

            if library.starredSheets.isEmpty {
                HStack {
                    Label(NSLocalizedString("library.starred_sheets", comment: ""), systemImage: "music.note.list")
                    Spacer()
                    Text("0")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } else {
                ForEach(library.starredSheets, id: \.key) { sheet in
                    NavigationLink {
                        MusicDetailView(target: .sheet(sheet, isTopList: false))
                    } label: {
                        HStack(spacing: 12) {
                            AlbumCoverView(urlString: sheet.coverUrl, cornerRadius: 8)
                                .frame(width: 44, height: 44)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(sheet.title)
                                    .font(.subheadline.weight(.medium))
                                    .lineLimit(1)
                                Text(sheet.platform)
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .onDelete { indices in
                    for idx in indices {
                        library.toggleStar(library.starredSheets[idx])
                    }
                }
            }
        }
    }
}

// MARK: - Full Recent History Screen

struct RecentHistoryView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var library: UserLibraryStore
    @State private var confirmClear = false

    var body: some View {
        List {
            if library.history.isEmpty {
                Text(NSLocalizedString("library.recent.empty", comment: ""))
                    .foregroundStyle(.secondary)
            } else {
                ForEach(library.history) { entry in
                    if entry.kind == .music, let song = entry.song {
                        Button {
                            player.playMusic(songs: [song], startAt: 0)
                        } label: {
                            row(entry, isMusic: true)
                        }
                        .buttonStyle(.plain)
                    } else if let albumId = entry.albumId, !albumId.isEmpty {
                        NavigationLink {
                            AlbumDetailView(albumId: albumId, initialTitle: entry.subtitle.isEmpty ? entry.title : entry.subtitle)
                        } label: {
                            row(entry, isMusic: false)
                        }
                    } else {
                        row(entry, isMusic: false)
                    }
                }
                .onDelete { indices in
                    for idx in indices {
                        library.removeHistory(id: library.history[idx].id)
                    }
                }
            }
        }
        .listStyle(.plain)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("library.recent.title", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !library.history.isEmpty {
                ToolbarItem(placement: .navigationBarTrailing) {
                    Button(NSLocalizedString("library.recent.clear", comment: ""), role: .destructive) {
                        confirmClear = true
                    }
                }
            }
        }
        .alert(NSLocalizedString("library.recent.clear_confirm", comment: ""), isPresented: $confirmClear) {
            Button(NSLocalizedString("common.cancel", comment: ""), role: .cancel) {}
            Button(NSLocalizedString("common.confirm", comment: ""), role: .destructive) {
                library.clearHistory()
            }
        }
    }

    private func row(_ entry: ListenHistoryEntry, isMusic: Bool) -> some View {
        HStack(spacing: 12) {
            AlbumCoverView(urlString: entry.coverUrl, cornerRadius: 8)
                .frame(width: 48, height: 48)
            VStack(alignment: .leading, spacing: 3) {
                Text(entry.title).font(.subheadline.weight(.medium)).lineLimit(1)
                Text(entry.subtitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
            }
            Spacer()
            Text(NSLocalizedString(isMusic ? "tab.music" : "tab.listen", comment: ""))
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
    }
}

// MARK: - Liked Songs Screen

struct LikedSongsView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var library: UserLibraryStore

    var body: some View {
        List {
            if library.likedSongs.isEmpty {
                Text(NSLocalizedString("library.liked_songs.empty", comment: ""))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .padding(.vertical, 16)
            } else {
                Section {
                    Button {
                        player.playMusic(songs: library.likedSongs, startAt: 0)
                    } label: {
                        Label(NSLocalizedString("music.play_all", comment: ""), systemImage: "play.fill")
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                }

                Section {
                    ForEach(Array(library.likedSongs.enumerated()), id: \.element.key) { idx, song in
                        Button {
                            player.playMusic(songs: library.likedSongs, startAt: idx)
                        } label: {
                            MusicSongRowView(
                                index: idx + 1,
                                song: song,
                                isCurrent: player.activeKind == .music && player.currentSong?.key == song.key
                            )
                        }
                        .buttonStyle(.plain)
                    }
                    .onDelete { indices in
                        for idx in indices {
                            library.toggleLike(library.likedSongs[idx])
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("library.liked_songs", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
    }
}

// MARK: - Ximalaya Cloud Subscriptions

struct XimalayaSubscriptionsView: View {
    @EnvironmentObject private var env: AppEnvironment
    @State private var items: [SubscribedAlbum] = []
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var isLoading = false
    @State private var errorMessage: String?

    var body: some View {
        List {
            if isLoading && items.isEmpty {
                HStack { Spacer(); ProgressView(NSLocalizedString("common.loading", comment: "")); Spacer() }
                    .padding(.vertical, 24)
            } else if let error = errorMessage, items.isEmpty {
                DiscoverErrorView(message: error) { Task { await loadPage(1) } }
            } else if items.isEmpty {
                Text(NSLocalizedString("common.empty", comment: "")).foregroundStyle(.secondary)
            } else {
                ForEach(items, id: \.album.id) { sub in
                    NavigationLink {
                        AlbumDetailView(albumId: sub.album.id, initialTitle: sub.album.title)
                    } label: {
                        HStack(spacing: 12) {
                            AlbumCoverView(urlString: sub.album.coverUrl, cornerRadius: 10)
                                .frame(width: 54, height: 54)
                            VStack(alignment: .leading, spacing: 4) {
                                Text(sub.album.title).font(.subheadline.weight(.medium)).lineLimit(1)
                                if !sub.latestTitle.isEmpty {
                                    Text(sub.latestTitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                }
                                if sub.unreadCount > 0 {
                                    Text(String(format: NSLocalizedString("library.unread_count", comment: ""), sub.unreadCount))
                                        .font(.caption2.weight(.semibold))
                                        .foregroundColor(.accentColor)
                                }
                            }
                        }
                        .padding(.vertical, 2)
                    }
                }

                if hasMore {
                    Button {
                        Task { await loadPage(page + 1) }
                    } label: {
                        HStack {
                            Spacer()
                            if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                            Spacer()
                        }
                    }
                }
            }
        }
        .listStyle(.plain)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("library.subscriptions", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await loadPage(1) }
        .onAppear {
            if page == 0 && !isLoading {
                Task { await loadPage(1) }
            }
        }
    }

    private func loadPage(_ target: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.core.loadSubscriptions(page: target)
            if target == 1 {
                items = res.items
            } else {
                let existing = Set(items.map(\.album.id))
                items.append(contentsOf: res.items.filter { !existing.contains($0.album.id) })
            }
            page = target
            hasMore = res.hasMore
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }
}

// MARK: - Ximalaya Cloud Favorite Tracks

struct XimalayaFavoritesView: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @State private var tracks: [Track] = []
    @State private var page: Int32 = 0
    @State private var hasMore = false
    @State private var isLoading = false
    @State private var errorMessage: String?

    var body: some View {
        List {
            if isLoading && tracks.isEmpty {
                HStack { Spacer(); ProgressView(NSLocalizedString("common.loading", comment: "")); Spacer() }
                    .padding(.vertical, 24)
            } else if let error = errorMessage, tracks.isEmpty {
                DiscoverErrorView(message: error) { Task { await loadPage(1) } }
            } else if tracks.isEmpty {
                Text(NSLocalizedString("common.empty", comment: "")).foregroundStyle(.secondary)
            } else {
                ForEach(Array(tracks.enumerated()), id: \.element.id) { idx, track in
                    Button {
                        player.play(tracks: tracks, startAt: idx)
                    } label: {
                        HStack(spacing: 12) {
                            AlbumCoverView(urlString: track.coverUrl, cornerRadius: 8)
                                .frame(width: 48, height: 48)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(track.title)
                                    .font(.subheadline.weight(.medium))
                                    .foregroundColor(player.currentTrack?.id == track.id ? .accentColor : .primary)
                                    .lineLimit(2)
                                Text(track.albumTitle.isEmpty ? track.artist : track.albumTitle)
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                            Spacer()
                            if track.durationSeconds > 0 {
                                Text(formatSeconds(track.durationSeconds))
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                }

                if hasMore {
                    Button {
                        Task { await loadPage(page + 1) }
                    } label: {
                        HStack {
                            Spacer()
                            if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                            Spacer()
                        }
                    }
                }
            }
        }
        .listStyle(.plain)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("library.favorite_tracks", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await loadPage(1) }
        .onAppear {
            if page == 0 && !isLoading {
                Task { await loadPage(1) }
            }
        }
    }

    private func loadPage(_ target: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.core.loadFavoriteTracks(page: target)
            if target == 1 {
                tracks = res.tracks
            } else {
                let existing = Set(tracks.map(\.id))
                tracks.append(contentsOf: res.tracks.filter { !existing.contains($0.id) })
            }
            page = target
            hasMore = res.hasMore
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }
}

// MARK: - Ximalaya Cloud History

struct XimalayaCloudHistoryView: View {
    @EnvironmentObject private var env: AppEnvironment
    @State private var items: [CloudListen] = []
    @State private var nextPage: Int32? = 1
    @State private var isLoading = false
    @State private var errorMessage: String?

    var body: some View {
        List {
            if isLoading && items.isEmpty {
                HStack { Spacer(); ProgressView(NSLocalizedString("common.loading", comment: "")); Spacer() }
                    .padding(.vertical, 24)
            } else if let error = errorMessage, items.isEmpty {
                DiscoverErrorView(message: error) { Task { await loadPage(1) } }
            } else if items.isEmpty {
                Text(NSLocalizedString("common.empty", comment: "")).foregroundStyle(.secondary)
            } else {
                ForEach(items, id: \.trackId) { item in
                    NavigationLink {
                        AlbumDetailView(albumId: item.albumId, initialTitle: item.albumTitle)
                    } label: {
                        HStack(spacing: 12) {
                            AlbumCoverView(urlString: item.coverUrl, cornerRadius: 8)
                                .frame(width: 50, height: 50)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(item.trackTitle).font(.subheadline.weight(.medium)).lineLimit(2)
                                Text(item.albumTitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                if item.durationSeconds > 0 {
                                    Text("\(formatSeconds(Double(item.progress.positionMs) / 1000.0)) / \(formatSeconds(Double(item.durationSeconds)))")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                        .padding(.vertical, 2)
                    }
                }

                if let next = nextPage {
                    Button {
                        Task { await loadPage(next) }
                    } label: {
                        HStack {
                            Spacer()
                            if isLoading { ProgressView() } else { Text(NSLocalizedString("discover.load_more", comment: "")) }
                            Spacer()
                        }
                    }
                }
            }
        }
        .listStyle(.plain)
        .safeAreaInset(edge: .bottom) { Color.clear.frame(height: 80) }
        .navigationTitle(NSLocalizedString("library.cloud_history", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .refreshable { await loadPage(1) }
        .onAppear {
            if items.isEmpty && !isLoading {
                Task { await loadPage(1) }
            }
        }
    }

    private func loadPage(_ target: Int32) async {
        isLoading = true
        errorMessage = nil
        do {
            let res = try await env.core.loadCloudHistory(page: target)
            if target == 1 {
                items = res.items
            } else {
                let existing = Set(items.map(\.trackId))
                items.append(contentsOf: res.items.filter { !existing.contains($0.trackId) })
            }
            nextPage = res.nextPage?.int32Value
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }
}
