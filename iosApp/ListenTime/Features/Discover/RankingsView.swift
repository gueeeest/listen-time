import SwiftUI
import ListenTimeCore

struct RankingsView: View {
    @ObservedObject var vm: RankingsViewModel
    @State private var showCategorySheet = false

    var body: some View {
        VStack(spacing: 0) {
            if let category = vm.selectedCategory {
                tabStrip(category: category)
            }

            let chart = vm.currentChart
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 14) {
                    if vm.isTabsLoading && vm.categories.isEmpty {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else if let error = vm.tabsError, vm.categories.isEmpty {
                        DiscoverErrorView(message: error) {
                            vm.retry()
                        }
                    } else if vm.categories.isEmpty {
                        Text(NSLocalizedString("common.empty", comment: ""))
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else if let blocks = chart.blocks {
                        RankBlocksListView(blocks: blocks, fallbackTitle: vm.selectedTab?.title ?? "")
                    } else if let error = chart.errorMessage {
                        DiscoverErrorView(message: error) {
                            vm.retry()
                        }
                    } else {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, 100)
            }
            .refreshable {
                await vm.refreshAsync()
            }
        }
        .onAppear {
            vm.ensureLoaded()
        }
        .sheet(isPresented: $showCategorySheet) {
            RankCategoryPickerSheet(
                categories: vm.categories,
                selectedId: vm.selectedCategoryId
            ) { picked in
                showCategorySheet = false
                vm.selectCategory(picked)
            }
        }
    }

    private func tabStrip(category: RankCategory) -> some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                Button {
                    showCategorySheet = true
                } label: {
                    HStack(spacing: 4) {
                        Text(category.title)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(1)
                        Image(systemName: "chevron.down")
                            .font(.caption2.weight(.bold))
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background(Color(.secondarySystemGroupedBackground))
                    .foregroundColor(.primary)
                    .clipShape(Capsule())
                }
                .buttonStyle(.plain)

                ForEach(category.tabs, id: \.rankingId) { tab in
                    DiscoverPillChip(
                        title: tab.title,
                        selected: vm.selectedRankingId == tab.rankingId
                    ) {
                        vm.selectTab(tab)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
    }
}

private struct RankBlocksListView: View {
    let blocks: [RankBlock]
    let fallbackTitle: String

    var body: some View {
        let shown = blocks.filter {
            ($0.contentType == 2 && !$0.albums.isEmpty) || ($0.contentType == 3 && !$0.anchors.isEmpty)
        }
        if shown.isEmpty {
            Text(NSLocalizedString("common.empty", comment: ""))
                .foregroundStyle(.secondary)
                .frame(maxWidth: .infinity)
                .padding(.top, 48)
        } else {
            ForEach(Array(shown.enumerated()), id: \.offset) { blockIndex, block in
                let heading = block.title.isEmpty ? (blockIndex == 0 ? fallbackTitle : "") : block.title
                VStack(alignment: .leading, spacing: 8) {
                    if !heading.isEmpty {
                        Text(heading)
                            .font(.title3.bold())
                            .padding(.horizontal, 16)
                            .padding(.top, blockIndex == 0 ? 0 : 8)
                    }

                    if block.contentType == 2 {
                        VStack(spacing: 0) {
                            ForEach(Array(block.albums.enumerated()), id: \.element.id) { rowIndex, album in
                                let pos = block.positions[album.id]?.intValue ?? (rowIndex + 1)
                                NavigationLink {
                                    AlbumDetailView(albumId: album.id, initialTitle: album.title)
                                } label: {
                                    RankAlbumRowView(
                                        position: pos,
                                        album: album,
                                        stats: block.stats[album.id]
                                    )
                                    .padding(.horizontal, 16)
                                }
                                .buttonStyle(.plain)

                                if rowIndex < block.albums.count - 1 {
                                    Divider().padding(.leading, 56)
                                }
                            }
                        }
                    } else {
                        VStack(spacing: 0) {
                            ForEach(Array(block.anchors.enumerated()), id: \.element.uid) { rowIndex, anchor in
                                let pos = block.positions[anchor.uid]?.intValue ?? (rowIndex + 1)
                                AnchorRankRowView(position: pos, anchor: anchor)
                                    .padding(.horizontal, 16)
                                if rowIndex < block.anchors.count - 1 {
                                    Divider().padding(.leading, 56)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private struct AnchorRankRowView: View {
    let position: Int
    let anchor: AnchorProfile

    var body: some View {
        HStack(spacing: 12) {
            RankPositionBadge(position: position)

            AlbumCoverView(urlString: anchor.avatarUrl, cornerRadius: 24)
                .frame(width: 48, height: 48)

            VStack(alignment: .leading, spacing: 4) {
                Text(anchor.nickname)
                    .font(.subheadline.weight(.semibold))
                    .foregroundColor(.primary)
                    .lineLimit(1)

                HStack(spacing: 10) {
                    if let fans = anchor.fans?.int64Value, fans > 0 {
                        Text(String(format: NSLocalizedString("discover.anchor.fans", comment: ""), formatCompactCount(fans)))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    if let albums = anchor.albums?.int32Value, albums > 0 {
                        Text(String(format: NSLocalizedString("discover.anchor.albums", comment: ""), albums))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            Spacer(minLength: 4)
        }
        .padding(.vertical, 8)
    }
}

private struct RankCategoryPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let categories: [RankCategory]
    let selectedId: Int32?
    let onSelect: (RankCategory) -> Void

    private let columns = [
        GridItem(.adaptive(minimum: 96), spacing: 8)
    ]

    var body: some View {
        CompatNavigationStack {
            ScrollView {
                LazyVGrid(columns: columns, spacing: 10) {
                    ForEach(categories, id: \.id) { category in
                        DiscoverPillChip(
                            title: category.title,
                            selected: category.id == selectedId
                        ) {
                            onSelect(category)
                        }
                    }
                }
                .padding(16)
            }
            .navigationTitle(NSLocalizedString("discover.ranking.pick_category", comment: ""))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(NSLocalizedString("common.cancel", comment: "")) {
                        dismiss()
                    }
                }
            }
        }
    }
}
