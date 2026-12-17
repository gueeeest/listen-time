import Foundation
import Observation
import ListenTimeCore

enum SearchScopeTab: CaseIterable, Identifiable {
    case album
    case track
    case anchor

    var id: Self { self }

    var kind: SearchKind {
        switch self {
        case .album: return .album
        case .track: return .track
        case .anchor: return .anchor
        }
    }

    var title: String {
        switch self {
        case .album: return NSLocalizedString("search.kind.album", comment: "")
        case .track: return NSLocalizedString("search.kind.track", comment: "")
        case .anchor: return NSLocalizedString("search.kind.anchor", comment: "")
        }
    }
}

@MainActor
@Observable
final class SearchViewModel {
    private let core: ListenTimeCoreContainer

    var query: String = ""
    var scope: SearchScopeTab = .album

    private(set) var hotWords: [HotWord] = []
    private(set) var albums: [Album] = []
    private(set) var tracks: [Track] = []
    private(set) var anchors: [AnchorProfile] = []
    private(set) var isSearching = false
    private(set) var errorMessage: String?

    init(core: ListenTimeCoreContainer) {
        self.core = core
    }

    func loadHotWordsIfNeeded() async {
        guard hotWords.isEmpty else { return }
        if let words = try? await core.loadHotWords() {
            hotWords = words
        }
    }

    func submitSearch() async {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        isSearching = true
        errorMessage = nil
        do {
            let page = try await core.searchCatalog(
                keyword: trimmed,
                kind: scope.kind,
                page: 1,
                pageSize: 20
            )
            albums = page.albums
            tracks = page.tracks
            anchors = page.anchors
            isSearching = false
        } catch {
            errorMessage = error.localizedDescription
            isSearching = false
        }
    }
}
