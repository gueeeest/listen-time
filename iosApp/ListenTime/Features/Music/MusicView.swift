import SwiftUI

struct MusicView: View {
    @EnvironmentObject private var env: AppEnvironment

    var body: some View {
        MusicHostView(
            pluginManager: env.pluginManager,
            vm: env.musicBrowseVM
        )
        .navigationTitle(NSLocalizedString("tab.music", comment: ""))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            Task {
                await env.pluginManager.startIfNeeded()
                env.musicBrowseVM.ensureCurrentLoaded()
            }
        }
    }
}

private struct MusicHostView: View {
    @ObservedObject var pluginManager: PluginManager
    @ObservedObject var vm: MusicBrowseViewModel
    @State private var showAllTagsSheet = false

    private let columns = [
        GridItem(.adaptive(minimum: 106), spacing: 12)
    ]

    var body: some View {
        VStack(spacing: 0) {
            topBar
            Divider()

            if !pluginManager.isStarted {
                ProgressView(NSLocalizedString("common.loading", comment: ""))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if pluginManager.enabledPlugins.isEmpty {
                noPluginEmptyView
            } else {
                switch vm.mode {
                case .recommend:
                    recommendBody
                case .rankings:
                    rankingsBody
                }
            }
        }
        .onChange(of: pluginManager.plugins) { _ in
            vm.ensureCurrentLoaded()
        }
        .sheet(isPresented: $showAllTagsSheet) {
            if let platform = vm.activePlugin(for: .recommend)?.platform,
               let tags = vm.tagsByPlatform[platform] {
                SheetTagPickerSheet(
                    tags: tags,
                    selectedTag: vm.selectedTagByPlatform[platform]
                ) { picked in
                    showAllTagsSheet = false
                    vm.selectTag(picked, for: platform)
                }
            }
        }
    }

    private var topBar: some View {
        let supporting = vm.supportingPlugins(for: vm.mode)
        let active = vm.activePlugin(for: vm.mode)
        return HStack(spacing: 14) {
            ForEach(MusicBrowseMode.allCases) { mode in
                let selected = vm.mode == mode
                Button {
                    withAnimation(.easeInOut(duration: 0.18)) {
                        vm.mode = mode
                    }
                    vm.ensureCurrentLoaded()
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

            Spacer(minLength: 4)

            if let active, !supporting.isEmpty {
                Menu {
                    ForEach(supporting) { plugin in
                        Button {
                            vm.selectSource(plugin.platform)
                        } label: {
                            HStack {
                                Text(plugin.displayName)
                                if plugin.platform == active.platform {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(active.displayName)
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                        Image(systemName: "chevron.down")
                            .font(.system(size: 10, weight: .bold))
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.secondarySystemGroupedBackground))
                    .foregroundColor(.primary)
                    .clipShape(Capsule())
                }
            }

            if !pluginManager.enabledCatalogPlugins.isEmpty {
                NavigationLink {
                    MusicSearchView()
                } label: {
                    Image(systemName: "magnifyingglass")
                        .font(.body.weight(.medium))
                        .frame(width: 32, height: 32)
                }
                .buttonStyle(.plain)
            }

            NavigationLink {
                PluginsView()
            } label: {
                Image(systemName: "puzzlepiece.extension")
                    .font(.body.weight(.medium))
                    .frame(width: 32, height: 32)
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 16)
        .padding(.top, 8)
        .padding(.bottom, 6)
    }

    private var noPluginEmptyView: some View {
        VStack(spacing: 16) {
            Image(systemName: "music.note.list")
                .font(.system(size: 48))
                .foregroundStyle(.secondary)
            Text(NSLocalizedString("music.empty.title", comment: ""))
                .font(.headline)
            Text(NSLocalizedString("music.empty.desc", comment: ""))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
            NavigationLink {
                PluginsView()
            } label: {
                Text(NSLocalizedString("music.import_plugin", comment: ""))
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .background(Color.accentColor)
                    .foregroundColor(.white)
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.bottom, 80)
    }

    @ViewBuilder
    private var recommendBody: some View {
        if let active = vm.activePlugin(for: .recommend) {
            let platform = active.platform
            let state = vm.sheetsState(for: platform)
            let tags = vm.tagsByPlatform[platform]
            let selectedTag = vm.selectedTagByPlatform[platform]

            VStack(spacing: 0) {
                if let tags, !tags.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            DiscoverPillChip(
                                title: NSLocalizedString("discover.category.all", comment: ""),
                                selected: selectedTag == nil
                            ) {
                                vm.selectTag(nil, for: platform)
                            }
                            ForEach(tags.pinned) { tag in
                                DiscoverPillChip(
                                    title: tag.title,
                                    selected: selectedTag?.id == tag.id
                                ) {
                                    vm.selectTag(tag, for: platform)
                                }
                            }
                            if !tags.groups.isEmpty {
                                DiscoverPillChip(
                                    title: NSLocalizedString("discover.more", comment: ""),
                                    selected: selectedTag != nil && !tags.pinned.contains(where: { $0.id == selectedTag?.id }),
                                    icon: "line.3.horizontal.decrease"
                                ) {
                                    showAllTagsSheet = true
                                }
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                    }
                }

                ScrollView {
                    LazyVStack(spacing: 16) {
                        if !state.isLoaded && state.errorMessage != nil {
                            DiscoverErrorView(message: state.errorMessage ?? "") {
                                vm.retryCurrent()
                            }
                        } else if !state.isLoaded {
                            ProgressView(NSLocalizedString("common.loading", comment: ""))
                                .frame(maxWidth: .infinity)
                                .padding(.top, 56)
                        } else if state.items.isEmpty {
                            Text(NSLocalizedString("common.empty", comment: ""))
                                .foregroundStyle(.secondary)
                                .frame(maxWidth: .infinity)
                                .padding(.top, 56)
                        } else {
                            LazyVGrid(columns: columns, spacing: 14) {
                                ForEach(state.items, id: \.key) { sheet in
                                    NavigationLink {
                                        MusicDetailView(target: .sheet(sheet, isTopList: false))
                                    } label: {
                                        MusicSheetCardView(sheet: sheet)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)

                            if !state.isEnd {
                                Button {
                                    vm.loadMoreSheets(for: platform)
                                } label: {
                                    if state.isLoading {
                                        ProgressView()
                                    } else {
                                        Text(NSLocalizedString("discover.load_more", comment: ""))
                                            .font(.subheadline.weight(.medium))
                                    }
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                            } else if let error = state.errorMessage {
                                DiscoverErrorView(message: error) {
                                    vm.retryCurrent()
                                }
                            }
                        }
                    }
                    .padding(.top, 10)
                    .padding(.bottom, 100)
                }
                .refreshable {
                    await vm.refreshCurrentAsync()
                }
            }
        } else {
            unsupportedModeView
        }
    }

    @ViewBuilder
    private var rankingsBody: some View {
        if let active = vm.activePlugin(for: .rankings) {
            let platform = active.platform
            let state = vm.topListsState(for: platform)

            ScrollView {
                LazyVStack(alignment: .leading, spacing: 20) {
                    if !state.isLoaded && state.errorMessage != nil {
                        DiscoverErrorView(message: state.errorMessage ?? "") {
                            vm.retryCurrent()
                        }
                    } else if !state.isLoaded {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else if state.groups.isEmpty {
                        Text(NSLocalizedString("common.empty", comment: ""))
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else {
                        ForEach(state.groups) { group in
                            VStack(alignment: .leading, spacing: 10) {
                                if !group.title.isEmpty {
                                    Text(group.title)
                                        .font(.title3.bold())
                                        .padding(.horizontal, 16)
                                }
                                LazyVGrid(columns: columns, spacing: 14) {
                                    ForEach(group.sheets, id: \.key) { sheet in
                                        NavigationLink {
                                            MusicDetailView(target: .sheet(sheet, isTopList: true))
                                        } label: {
                                            MusicSheetCardView(sheet: sheet)
                                        }
                                        .buttonStyle(.plain)
                                    }
                                }
                                .padding(.horizontal, 16)
                            }
                        }
                    }
                }
                .padding(.top, 12)
                .padding(.bottom, 100)
            }
            .refreshable {
                await vm.refreshCurrentAsync()
            }
        } else {
            unsupportedModeView
        }
    }

    private var unsupportedModeView: some View {
        VStack(spacing: 14) {
            Image(systemName: "puzzlepiece.extension")
                .font(.system(size: 40))
                .foregroundStyle(.secondary)
            Text(NSLocalizedString("music.unsupported", comment: ""))
                .font(.subheadline)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 32)
            NavigationLink {
                PluginsView()
            } label: {
                Text(NSLocalizedString("plugins.title", comment: ""))
                    .font(.subheadline.weight(.semibold))
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(Color.secondary.opacity(0.14))
                    .clipShape(Capsule())
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .padding(.bottom, 80)
    }
}

struct MusicSheetCardView: View {
    let sheet: MusicSheet

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            ZStack(alignment: .bottomTrailing) {
                AlbumCoverView(urlString: sheet.coverUrl, cornerRadius: 12)
                    .aspectRatio(1, contentMode: .fit)

                if let count = sheet.playCount, count > 0 {
                    PlayCountPill(count: count)
                        .padding(5)
                }
            }
            Text(sheet.title)
                .font(.footnote.weight(.medium))
                .foregroundColor(.primary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)

            if !sheet.artist.isEmpty {
                Text(sheet.artist)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct SheetTagPickerSheet: View {
    @Environment(\.dismiss) private var dismiss
    let tags: SheetTags
    let selectedTag: SheetTag?
    let onSelect: (SheetTag?) -> Void

    private let columns = [
        GridItem(.adaptive(minimum: 84), spacing: 8)
    ]

    var body: some View {
        CompatNavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    DiscoverPillChip(
                        title: NSLocalizedString("discover.category.all", comment: ""),
                        selected: selectedTag == nil
                    ) {
                        onSelect(nil)
                    }

                    ForEach(tags.groups) { group in
                        VStack(alignment: .leading, spacing: 10) {
                            if !group.title.isEmpty {
                                Text(group.title)
                                    .font(.headline)
                            }
                            LazyVGrid(columns: columns, alignment: .leading, spacing: 8) {
                                ForEach(group.tags) { tag in
                                    DiscoverPillChip(
                                        title: tag.title,
                                        selected: selectedTag?.id == tag.id
                                    ) {
                                        onSelect(tag)
                                    }
                                }
                            }
                        }
                    }
                }
                .padding(16)
            }
            .navigationTitle(NSLocalizedString("music.tags.title", comment: ""))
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
