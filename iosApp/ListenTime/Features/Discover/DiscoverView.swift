import SwiftUI
import ListenTimeCore

struct DiscoverView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        DiscoverHostView(
            vm: env.discoverVM,
            categoriesVM: env.categoriesVM,
            rankingsVM: env.rankingsVM
        )
        .navigationTitle(NSLocalizedString("tab.listen", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            env.discoverVM.loadInitialIfNeeded()
        }
    }
}

private struct DiscoverHostView: View {
    @ObservedObject var vm: DiscoverViewModel
    @ObservedObject var categoriesVM: CategoriesViewModel
    @ObservedObject var rankingsVM: RankingsViewModel

    var body: some View {
        VStack(spacing: 0) {
            modeBar
            Divider()
            switch vm.mode {
            case .recommend:
                RecommendFeedContainer(vm: vm)
            case .categories:
                CategoriesView(vm: categoriesVM)
            case .rankings:
                RankingsView(vm: rankingsVM)
            }
        }
    }

    private var modeBar: some View {
        HStack(spacing: 20) {
            ForEach(DiscoverMode.allCases) { mode in
                let selected = vm.mode == mode
                Button {
                    withAnimation(.easeInOut(duration: 0.18)) {
                        vm.mode = mode
                    }
                    switch mode {
                    case .recommend:
                        vm.loadInitialIfNeeded()
                    case .categories:
                        categoriesVM.ensureLoaded()
                    case .rankings:
                        rankingsVM.ensureLoaded()
                    }
                } label: {
                    VStack(spacing: 5) {
                        Text(mode.localizedTitle)
                            .font(selected ? .title3.bold() : .headline.weight(.medium))
                            .foregroundColor(selected ? .primary : .secondary)
                        Capsule()
                            .fill(selected ? Color.accentColor : Color.clear)
                            .frame(width: 22, height: 3)
                    }
                }
                .buttonStyle(.plain)
            }
            Spacer()

            NavigationLink {
                SearchView()
            } label: {
                Image(systemName: "magnifyingglass")
                    .font(.body.weight(.medium))
                    .frame(width: 32, height: 32)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }
}

private struct RecommendFeedContainer: View {
    @ObservedObject var vm: DiscoverViewModel

    var body: some View {
        VStack(spacing: 0) {
            if !vm.channels.isEmpty {
                channelBar
            }

            let page = vm.currentPageState
            if !page.tabs.isEmpty {
                subTabBar(tabs: page.tabs, selectedTabId: page.selectedTabId)
            }

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 20) {
                    if vm.isChannelsLoading && vm.channels.isEmpty {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else if let error = vm.channelsError, vm.channels.isEmpty {
                        DiscoverErrorView(message: error) {
                            vm.reloadChannels()
                        }
                    } else if let content = page.currentContent {
                        ChannelFeedBody(
                            content: content,
                            ranking: page.ranking,
                            rankingFailed: page.rankingFailed,
                            recommended: vm.isRecommendedChannel,
                            pageId: vm.selectedChannelId ?? 0,
                            onRetryRanking: {
                                if let pageId = vm.selectedChannelId {
                                    vm.retryRanking(pageId: pageId)
                                }
                            }
                        )
                    } else if let error = page.errorMessage {
                        DiscoverErrorView(message: error) {
                            if let pageId = vm.selectedChannelId {
                                vm.loadChannel(pageId: pageId, refresh: true)
                            }
                        }
                    } else {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    }
                }
                .padding(.top, 10)
                .padding(.bottom, 100)
            }
            .refreshable {
                await vm.refreshCurrentChannelAsync()
            }
        }
    }

    private var channelBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(vm.channels, id: \.pageId) { channel in
                    let selected = vm.selectedChannelId == channel.pageId
                    DiscoverPillChip(title: channel.title, selected: selected) {
                        vm.selectChannel(channel)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
    }

    private func subTabBar(tabs: [HomeTab], selectedTabId: Int32) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(tabs, id: \.tabId) { tab in
                    let selected = selectedTabId == tab.tabId
                    Button {
                        vm.selectTab(tab)
                    } label: {
                        Text(tab.title)
                            .font(.caption.weight(selected ? .semibold : .regular))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(selected ? Color.accentColor.opacity(0.18) : Color.secondary.opacity(0.08))
                            .foregroundColor(selected ? Color.accentColor : .secondary)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 6)
        }
    }
}

private struct ChannelFeedBody: View {
    let content: HomeContent
    let ranking: HotRanking?
    let rankingFailed: Bool
    let recommended: Bool
    let pageId: Int32
    let onRetryRanking: () -> Void

    var body: some View {
        let regularSections = content.sections.filter { !$0.ranking && !$0.albums.isEmpty }
        let fallbackRankingSections = content.sections.filter { $0.ranking && !$0.albums.isEmpty }
        let featured: AlbumSection? = recommended
            ? regularSections.first
            : (regularSections.first.flatMap { $0.albums.count >= 3 ? $0 : nil })
        let shelves: [AlbumSection] = featured != nil ? Array(regularSections.dropFirst()) : regularSections

        if let featured {
            if recommended {
                RecommendedFeaturedSectionView(section: featured)
            } else {
                HeroFeaturedSectionView(section: featured)
            }
        }

        if let ranking, !ranking.section.albums.isEmpty {
            HotRankingCardSectionView(ranking: ranking)
        } else if !fallbackRankingSections.isEmpty {
            ForEach(Array(fallbackRankingSections.enumerated()), id: \.offset) { _, rankSection in
                HotRankingCardSectionView(ranking: HotRanking(section: rankSection, wholeSite: false))
            }
        } else if rankingFailed {
            HStack {
                Button {
                    onRetryRanking()
                } label: {
                    Label(NSLocalizedString("discover.ranking.retry", comment: ""), systemImage: "arrow.clockwise")
                        .font(.caption.weight(.medium))
                }
                .buttonStyle(.bordered)
                Spacer()
            }
            .padding(.horizontal, 16)
        }

        ForEach(Array(shelves.enumerated()), id: \.offset) { _, section in
            AlbumShelfSectionView(section: section)
        }

        if regularSections.isEmpty && ranking == nil && fallbackRankingSections.isEmpty {
            Text(NSLocalizedString("common.empty", comment: ""))
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.top, 48)
        }
    }
}

private struct SectionTitleHeader: View {
    let title: String
    let moreCategoryId: Int32?

    var body: some View {
        HStack {
            Text(title.isEmpty ? NSLocalizedString("discover.section.default", comment: "") : title)
                .font(.title3.bold())
                .lineLimit(1)
            Spacer()
            if let categoryId = moreCategoryId {
                NavigationLink {
                    AllAlbumsView(initialCategoryId: categoryId)
                } label: {
                    HStack(spacing: 3) {
                        Text(NSLocalizedString("discover.all_albums", comment: ""))
                            .font(.subheadline)
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundColor(.secondary)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
    }
}

private struct RecommendedFeaturedSectionView: View {
    let section: AlbumSection

    private var pairs: [[Album]] {
        var result: [[Album]] = []
        var index = 0
        while index < section.albums.count {
            let end = min(index + 2, section.albums.count)
            result.append(Array(section.albums[index..<end]))
            index += 2
        }
        return result
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionTitleHeader(title: section.title, moreCategoryId: section.moreCategoryId?.int32Value)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(Array(pairs.enumerated()), id: \.offset) { _, pair in
                        VStack(alignment: .leading, spacing: 12) {
                            ForEach(pair, id: \.id) { album in
                                NavigationLink {
                                    AlbumDetailView(albumId: album.id, initialTitle: album.title)
                                } label: {
                                    AlbumCardView(
                                        album: album,
                                        stats: section.stats[album.id],
                                        width: 112,
                                        singleLineTitle: true
                                    )
                                }
                                .buttonStyle(.plain)
                            }
                        }
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

private struct HeroFeaturedSectionView: View {
    let section: AlbumSection

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionTitleHeader(title: section.title, moreCategoryId: section.moreCategoryId?.int32Value)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(spacing: 12) {
                    ForEach(section.albums, id: \.id) { album in
                        NavigationLink {
                            AlbumDetailView(albumId: album.id, initialTitle: album.title)
                        } label: {
                            FeaturedHeroCardView(album: album, stats: section.stats[album.id])
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}

private struct HotRankingCardSectionView: View {
    let ranking: HotRanking

    private var heading: String {
        if ranking.wholeSite {
            return NSLocalizedString("discover.ranking.whole", comment: "")
        }
        if !ranking.section.title.isEmpty {
            return ranking.section.title
        }
        return NSLocalizedString("discover.ranking.default", comment: "")
    }

    var body: some View {
        let topFive = Array(ranking.section.albums.prefix(5))
        VStack(alignment: .leading, spacing: 10) {
            HStack {
                Text(heading)
                    .font(.title3.bold())
                    .lineLimit(1)
                Spacer()
                NavigationLink {
                    HotRankingView(ranking: ranking)
                } label: {
                    HStack(spacing: 3) {
                        Text(NSLocalizedString("discover.ranking.full", comment: ""))
                            .font(.subheadline)
                        Image(systemName: "chevron.right")
                            .font(.caption.weight(.semibold))
                    }
                    .foregroundColor(.secondary)
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 16)

            VStack(spacing: 0) {
                ForEach(Array(topFive.enumerated()), id: \.element.id) { index, album in
                    NavigationLink {
                        AlbumDetailView(albumId: album.id, initialTitle: album.title)
                    } label: {
                        RankAlbumRowView(
                            position: index + 1,
                            album: album,
                            stats: ranking.section.stats[album.id]
                        )
                        .padding(.horizontal, 12)
                    }
                    .buttonStyle(.plain)

                    if index < topFive.count - 1 {
                        Divider()
                            .padding(.leading, 52)
                    }
                }
            }
            .padding(.vertical, 6)
            .background(Color(.secondarySystemGroupedBackground))
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .padding(.horizontal, 16)
        }
    }
}

private struct AlbumShelfSectionView: View {
    let section: AlbumSection

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionTitleHeader(title: section.title, moreCategoryId: section.moreCategoryId?.int32Value)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(section.albums, id: \.id) { album in
                        NavigationLink {
                            AlbumDetailView(albumId: album.id, initialTitle: album.title)
                        } label: {
                            AlbumCardView(
                                album: album,
                                stats: section.stats[album.id],
                                width: 116
                            )
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}
