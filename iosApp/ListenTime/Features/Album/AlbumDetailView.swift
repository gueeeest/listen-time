import SwiftUI
import ListenTimeCore

struct AlbumDetailView: View {
    @EnvironmentObject private var env: AppEnvironment
    let albumId: String
    let initialTitle: String

    var body: some View {
        AlbumDetailHost(albumId: albumId, initialTitle: initialTitle, core: env.core, store: env.playbackStore)
    }
}

private struct AlbumDetailHost: View {
    let initialTitle: String
    @StateObject private var vm: AlbumDetailViewModel
    @State private var loaded = false

    init(albumId: String, initialTitle: String, core: ListenTimeCoreContainer, store: LocalPlaybackStore) {
        self.initialTitle = initialTitle
        _vm = StateObject(wrappedValue: AlbumDetailViewModel(albumId: albumId, core: core, store: store))
    }

    var body: some View {
        AlbumDetailContent(vm: vm)
            .navigationTitle(vm.detail?.album.title ?? initialTitle)
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                guard !loaded else { return }
                loaded = true
                Task { await vm.load() }
            }
    }
}

private struct AlbumDetailContent: View {
    @EnvironmentObject private var env: AppEnvironment
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var vm: AlbumDetailViewModel
    @State private var subscribed = false
    @State private var subBusy = false

    var body: some View {
        List {
            if let detail = vm.detail {
                Section {
                    header(detail)
                }
            }

            if vm.isLoading && vm.tracks.isEmpty {
                Section {
                    HStack {
                        Spacer()
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                        Spacer()
                    }
                    .padding(.vertical, 20)
                }
            } else if let error = vm.errorMessage, vm.tracks.isEmpty {
                Section {
                    VStack(spacing: 12) {
                        Text(error).foregroundStyle(.secondary)
                        Button(NSLocalizedString("common.retry", comment: "")) {
                            Task { await vm.load() }
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 20)
                }
            } else {
                Section {
                    ForEach(Array(vm.tracks.enumerated()), id: \.element.id) { index, track in
                        Button {
                            player.play(tracks: vm.tracks, startAt: index, skip: vm.skipConfig)
                        } label: {
                            HStack(spacing: 12) {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(track.title)
                                        .font(.body)
                                        .foregroundStyle(player.currentTrack?.id == track.id ? Color.accentColor : .primary)
                                        .lineLimit(2)
                                    HStack(spacing: 8) {
                                        Text(formatSeconds(track.durationSeconds))
                                        if track.paid?.boolValue == true {
                                            Text(NSLocalizedString("album.paid", comment: ""))
                                                .font(.caption2.bold())
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 2)
                                                .background(Color.orange.opacity(0.18))
                                                .foregroundStyle(.orange)
                                                .clipShape(Capsule())
                                        }
                                    }
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if player.currentTrack?.id == track.id {
                                    Image(systemName: player.isPlaying ? "waveform" : "pause.circle")
                                        .foregroundStyle(Color.accentColor)
                                }
                            }
                        }
                    }

                    if vm.hasMore {
                        Button {
                            Task { await vm.loadNextPage() }
                        } label: {
                            HStack {
                                Spacer()
                                if vm.isLoadingMore {
                                    ProgressView()
                                } else {
                                    Text(NSLocalizedString("album.load_more", comment: ""))
                                }
                                Spacer()
                            }
                        }
                    }
                } header: {
                    HStack {
                        Text(NSLocalizedString("album.episodes", comment: ""))
                        Spacer()
                        Button {
                            Task { await vm.toggleOrder() }
                        } label: {
                            Label(
                                NSLocalizedString(vm.ascending ? "album.sort.asc" : "album.sort.desc", comment: ""),
                                systemImage: "arrow.up.arrow.down"
                            )
                            .font(.caption)
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
        .safeAreaInset(edge: .bottom) {
            Color.clear.frame(height: 80)
        }
    }

    private func header(_ detail: AlbumDetail) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(alignment: .top, spacing: 14) {
                AsyncImage(url: detail.album.coverUrl.flatMap(URL.init(string:))) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        Color.secondary.opacity(0.15)
                    }
                }
                .frame(width: 96, height: 96)
                .clipShape(RoundedRectangle(cornerRadius: 12))

                VStack(alignment: .leading, spacing: 6) {
                    Text(detail.album.title).font(.headline).lineLimit(3)
                    if !detail.album.artist.isEmpty {
                        Text(detail.album.artist).font(.subheadline).foregroundStyle(.secondary)
                    }
                    if let skip = vm.skipConfig, (skip.introSeconds > 0 || skip.outroSeconds > 0) {
                        Text(String(format: NSLocalizedString("album.skip_applied", comment: ""), skip.introSeconds, skip.outroSeconds))
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
            }

            if !detail.album.intro.isEmpty {
                Text(detail.album.intro)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .lineLimit(4)
            }

            HStack(spacing: 10) {
                if !vm.tracks.isEmpty {
                    let resumeIndex = vm.lastProgress.flatMap { saved in
                        vm.tracks.firstIndex { $0.id == saved.trackId }
                    } ?? 0
                    Button {
                        player.play(tracks: vm.tracks, startAt: resumeIndex, skip: vm.skipConfig)
                    } label: {
                        Label(
                            NSLocalizedString(vm.lastProgress != nil ? "album.resume" : "album.play_first", comment: ""),
                            systemImage: "play.fill"
                        )
                        .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                }

                if !env.accountsSnapshot.accounts.isEmpty {
                    Button {
                        subBusy = true
                        let next = !subscribed
                        Task {
                            do {
                                try await env.core.setAlbumSubscribed(albumId: detail.album.id, subscribed: next)
                                subscribed = next
                            } catch {
                                // Keep existing state on network error.
                            }
                            subBusy = false
                        }
                    } label: {
                        Label(
                            NSLocalizedString(subscribed ? "album.subscribed" : "album.subscribe", comment: ""),
                            systemImage: subscribed ? "bookmark.fill" : "bookmark"
                        )
                    }
                    .buttonStyle(.bordered)
                    .disabled(subBusy)
                }

                NavigationLink {
                    AlbumReviewsView(albumId: detail.album.id, albumTitle: detail.album.title)
                } label: {
                    Label(NSLocalizedString("comments.reviews_short", comment: ""), systemImage: "bubble.left.and.bubble.right")
                }
                .buttonStyle(.bordered)
            }
        }
        .padding(.vertical, 4)
    }
}
