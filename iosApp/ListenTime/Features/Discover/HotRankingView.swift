import SwiftUI
import ListenTimeCore

struct HotRankingView: View {
    let ranking: HotRanking

    private var title: String {
        if ranking.wholeSite {
            return NSLocalizedString("discover.ranking.whole", comment: "")
        }
        if !ranking.section.title.isEmpty {
            return ranking.section.title
        }
        return NSLocalizedString("discover.ranking.default", comment: "")
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                ForEach(Array(ranking.section.albums.enumerated()), id: \.element.id) { index, album in
                    NavigationLink {
                        AlbumDetailView(albumId: album.id, initialTitle: album.title)
                    } label: {
                        RankAlbumRowView(
                            position: index + 1,
                            album: album,
                            stats: ranking.section.stats[album.id]
                        )
                        .padding(.horizontal, 16)
                    }
                    .buttonStyle(.plain)

                    if index < ranking.section.albums.count - 1 {
                        Divider().padding(.leading, 56)
                    }
                }
            }
            .padding(.top, 6)
            .padding(.bottom, 100)
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }
}
