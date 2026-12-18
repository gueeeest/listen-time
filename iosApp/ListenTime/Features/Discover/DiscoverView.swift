import SwiftUI
import ListenTimeCore

struct DiscoverView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        DiscoverContentView(vm: env.discoverVM)
            .navigationTitle(NSLocalizedString("discover.title", comment: ""))
            .onAppear {
                env.discoverVM.loadInitialIfNeeded()
            }
    }
}

private struct DiscoverContentView: View {
    @ObservedObject var vm: DiscoverViewModel

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 20) {
                if !vm.channels.isEmpty {
                    channelBar
                }
                if !vm.tabs.isEmpty {
                    tabBar
                }

                if vm.isLoading && vm.sections.isEmpty {
                    ProgressView(NSLocalizedString("common.loading", comment: ""))
                        .frame(maxWidth: .infinity)
                        .padding(.top, 48)
                } else if let error = vm.errorMessage, vm.sections.isEmpty {
                    VStack(spacing: 12) {
                        Text(error)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 24)
                        Button(NSLocalizedString("common.retry", comment: "")) {
                            vm.reload()
                        }
                        .buttonStyle(.borderedProminent)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 48)
                } else if vm.sections.isEmpty {
                    VStack(spacing: 12) {
                        Text(NSLocalizedString("common.empty", comment: ""))
                            .foregroundStyle(.secondary)
                        Button(NSLocalizedString("common.retry", comment: "")) {
                            vm.reload()
                        }
                        .buttonStyle(.bordered)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.top, 48)
                } else {
                    ForEach(Array(vm.sections.enumerated()), id: \.offset) { _, section in
                        AlbumSectionRow(section: section)
                    }
                }
            }
            .padding(.bottom, 100)
        }
        .refreshable {
            await vm.reloadAsync()
        }
    }

    private var channelBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(vm.channels, id: \.pageId) { channel in
                    let selected = vm.selectedChannelId == channel.pageId
                    Button(channel.title) {
                        vm.selectChannel(channel)
                    }
                    .font(.subheadline.weight(selected ? .semibold : .regular))
                    .padding(.horizontal, 14)
                    .padding(.vertical, 8)
                    .background(selected ? Color.accentColor : Color.secondary.opacity(0.12))
                    .foregroundStyle(selected ? .white : .primary)
                    .clipShape(Capsule())
                }
            }
            .padding(.horizontal, 16)
            .padding(.top, 8)
        }
    }

    private var tabBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(vm.tabs, id: \.tabId) { tab in
                    let selected = vm.selectedTabId == tab.tabId
                    Button(tab.title) {
                        vm.selectTab(tab)
                    }
                    .font(.caption.weight(selected ? .semibold : .regular))
                    .padding(.horizontal, 12)
                    .padding(.vertical, 6)
                    .background(selected ? Color.accentColor.opacity(0.18) : Color.secondary.opacity(0.08))
                    .foregroundStyle(selected ? Color.accentColor : .secondary)
                    .clipShape(Capsule())
                }
            }
            .padding(.horizontal, 16)
        }
    }
}

private struct AlbumSectionRow: View {
    let section: AlbumSection

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if !section.title.isEmpty {
                Text(section.title)
                    .font(.title3.bold())
                    .padding(.horizontal, 16)
            }
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(section.albums, id: \.id) { album in
                        NavigationLink {
                            AlbumDetailView(albumId: album.id, initialTitle: album.title)
                        } label: {
                            AlbumCardView(album: album)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

struct AlbumCardView: View {
    let album: Album

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            AsyncImage(url: album.coverUrl.flatMap(URL.init(string:))) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().scaledToFill()
                default:
                    RoundedRectangle(cornerRadius: 12)
                        .fill(Color.secondary.opacity(0.15))
                        .overlay {
                            Image(systemName: "book.closed")
                                .foregroundStyle(.secondary)
                        }
                }
            }
            .frame(width: 120, height: 120)
            .clipShape(RoundedRectangle(cornerRadius: 12))

            Text(album.title)
                .font(.footnote.weight(.medium))
                .lineLimit(2)
                .frame(width: 120, alignment: .leading)

            if !album.artist.isEmpty {
                Text(album.artist)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .frame(width: 120, alignment: .leading)
            }
        }
    }
}
