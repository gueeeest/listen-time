import SwiftUI
import ListenTimeCore

struct CategoriesView: View {
    @ObservedObject var vm: CategoriesViewModel

    private let columns = [
        GridItem(.adaptive(minimum: 150), spacing: 10)
    ]

    var body: some View {
        VStack(spacing: 0) {
            if !vm.groups.isEmpty {
                groupBar
            }

            let list = vm.currentList
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 12) {
                    if vm.isGroupsLoading && vm.groups.isEmpty {
                        ProgressView(NSLocalizedString("common.loading", comment: ""))
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    } else if let error = vm.groupsError, vm.groups.isEmpty {
                        DiscoverErrorView(message: error) {
                            vm.retry()
                        }
                    } else if let group = vm.selectedGroup {
                        if let error = list.errorMessage, !list.isLoaded {
                            DiscoverErrorView(message: error) {
                                vm.retry()
                            }
                        } else if !list.isLoaded && list.isLoading {
                            ProgressView(NSLocalizedString("common.loading", comment: ""))
                                .frame(maxWidth: .infinity)
                                .padding(.top, 56)
                        } else {
                            NavigationLink {
                                CategoryAlbumsView(
                                    groupId: group.id,
                                    groupTitle: group.title,
                                    channel: nil
                                )
                            } label: {
                                featuredRow(groupTitle: group.title)
                            }
                            .buttonStyle(.plain)
                            .padding(.horizontal, 16)

                            LazyVGrid(columns: columns, spacing: 10) {
                                ForEach(list.items, id: \.channelId) { channel in
                                    NavigationLink {
                                        CategoryAlbumsView(
                                            groupId: group.id,
                                            groupTitle: group.title,
                                            channel: channel
                                        )
                                    } label: {
                                        channelCard(channel)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                            .padding(.horizontal, 16)

                            if list.hasMore {
                                Button {
                                    vm.loadMore()
                                } label: {
                                    if list.isLoading {
                                        ProgressView()
                                    } else {
                                        Text(NSLocalizedString("discover.load_more", comment: ""))
                                            .font(.subheadline.weight(.medium))
                                    }
                                }
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                            } else if let error = list.errorMessage {
                                DiscoverErrorView(message: error) {
                                    vm.retry()
                                }
                            }
                        }
                    } else {
                        Text(NSLocalizedString("common.empty", comment: ""))
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                            .padding(.top, 56)
                    }
                }
                .padding(.top, 10)
                .padding(.bottom, 100)
            }
            .refreshable {
                await vm.refreshAsync()
            }
        }
        .onAppear {
            vm.ensureLoaded()
        }
    }

    private var groupBar: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(vm.groups, id: \.id) { group in
                    DiscoverPillChip(
                        title: group.title,
                        selected: vm.selectedGroupId == group.id
                    ) {
                        vm.selectGroup(group)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)
        }
    }

    private func featuredRow(groupTitle: String) -> some View {
        HStack(spacing: 12) {
            Image(systemName: "sparkles")
                .font(.subheadline.weight(.semibold))
                .foregroundColor(.accentColor)
                .frame(width: 34, height: 34)
                .background(Color.accentColor.opacity(0.14))
                .clipShape(RoundedRectangle(cornerRadius: 10))

            Text(String(format: NSLocalizedString("discover.category.featured", comment: ""), groupTitle))
                .font(.subheadline.weight(.semibold))
                .foregroundColor(.primary)
                .lineLimit(1)

            Spacer()

            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundColor(.secondary)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(Color(.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    private func channelCard(_ channel: CategoryChannel) -> some View {
        HStack(spacing: 10) {
            if let cover = channel.coverUrl {
                AlbumCoverView(urlString: cover, cornerRadius: 8)
                    .frame(width: 36, height: 36)
            }
            Text(channel.title)
                .font(.subheadline.weight(.medium))
                .foregroundColor(.primary)
                .lineLimit(2)
                .multilineTextAlignment(.leading)
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 10)
        .frame(minHeight: 54, alignment: .leading)
        .background(Color(.secondarySystemGroupedBackground))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}
