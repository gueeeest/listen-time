import SwiftUI
import ListenTimeCore

struct SearchView: View {
    @EnvironmentObject private var env: AppEnvironment
    @State private var viewModel: SearchViewModel?

    var body: some View {
        Group {
            if let vm = viewModel {
                SearchContentView(vm: vm)
            } else {
                ProgressView(NSLocalizedString("common.loading", comment: ""))
            }
        }
        .navigationTitle(NSLocalizedString("search.title", comment: ""))
        .task {
            if viewModel == nil {
                let vm = SearchViewModel(core: env.core)
                viewModel = vm
                await vm.loadHotWordsIfNeeded()
            }
        }
    }
}

private struct SearchContentView: View {
    @EnvironmentObject private var player: AudioPlaybackEngine
    @ObservedObject var vm: SearchViewModel

    var body: some View {
        VStack(spacing: 0) {
            Picker("", selection: $vm.scope) {
                ForEach(SearchScopeTab.allCases) { tab in
                    Text(tab.title).tag(tab)
                }
            }
            .pickerStyle(.segmented)
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
            .onChange(of: vm.scope) { _ in
                if !vm.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                    Task { await vm.submitSearch() }
                }
            }

            if vm.isSearching {
                ProgressView(NSLocalizedString("common.loading", comment: ""))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if let error = vm.errorMessage {
                EmptyPlaceholderView(
                    title: NSLocalizedString("common.error", comment: ""),
                    systemImage: "exclamationmark.triangle",
                    description: error
                )
            } else if vm.query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                hotWordsList
            } else {
                resultsList
            }
        }
        .searchable(
            text: $vm.query,
            prompt: NSLocalizedString("search.placeholder", comment: "")
        )
        .onSubmit(of: .search) {
            Task { await vm.submitSearch() }
        }
    }

    private var hotWordsList: some View {
        List {
            if !vm.hotWords.isEmpty {
                Section(NSLocalizedString("search.hot_words", comment: "")) {
                    ForEach(vm.hotWords, id: \.word) { item in
                        Button(item.display) {
                            vm.query = item.word
                            Task { await vm.submitSearch() }
                        }
                    }
                }
            }
        }
        .listStyle(.insetGrouped)
    }

    private var resultsList: some View {
        List {
            switch vm.scope {
            case .album:
                ForEach(vm.albums, id: \.id) { album in
                    NavigationLink {
                        AlbumDetailView(albumId: album.id, initialTitle: album.title)
                    } label: {
                        HStack(spacing: 12) {
                            AsyncImage(url: album.coverUrl.flatMap(URL.init(string:))) { phase in
                                switch phase {
                                case .success(let image):
                                    image.resizable().scaledToFill()
                                default:
                                    Color.secondary.opacity(0.15)
                                }
                            }
                            .frame(width: 56, height: 56)
                            .clipShape(RoundedRectangle(cornerRadius: 8))

                            VStack(alignment: .leading, spacing: 4) {
                                Text(album.title).font(.headline).lineLimit(2)
                                if !album.artist.isEmpty {
                                    Text(album.artist).font(.caption).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
            case .track:
                ForEach(Array(vm.tracks.enumerated()), id: \.element.id) { index, track in
                    Button {
                        player.play(tracks: vm.tracks, startAt: index)
                    } label: {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(track.title).font(.body).foregroundStyle(.primary).lineLimit(2)
                            HStack(spacing: 8) {
                                if !track.albumTitle.isEmpty {
                                    Text(track.albumTitle)
                                }
                                Text(formatSeconds(track.durationSeconds))
                            }
                            .font(.caption)
                            .foregroundStyle(.secondary)
                        }
                    }
                }
            case .anchor:
                ForEach(vm.anchors, id: \.uid) { anchor in
                    HStack(spacing: 12) {
                        AsyncImage(url: anchor.avatarUrl.flatMap(URL.init(string:))) { phase in
                            switch phase {
                            case .success(let image):
                                image.resizable().scaledToFill()
                            default:
                                Color.secondary.opacity(0.15)
                            }
                        }
                        .frame(width: 44, height: 44)
                        .clipShape(Circle())

                        VStack(alignment: .leading, spacing: 2) {
                            Text(anchor.nickname).font(.headline)
                            if !anchor.intro.isEmpty {
                                Text(anchor.intro).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                            }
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
}

func formatSeconds(_ seconds: Double) -> String {
    guard seconds.isFinite && seconds >= 0 else { return "00:00" }
    let total = Int(seconds)
    let hours = total / 3600
    let minutes = (total % 3600) / 60
    let secs = total % 60
    if hours > 0 {
        return String(format: "%d:%02d:%02d", hours, minutes, secs)
    }
    return String(format: "%02d:%02d", minutes, secs)
}
