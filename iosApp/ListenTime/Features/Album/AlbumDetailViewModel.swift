import Combine
import Foundation
import ListenTimeCore

@MainActor
final class AlbumDetailViewModel: ObservableObject {
    private let core: ListenTimeCoreContainer
    private let store: LocalPlaybackStore
    let albumId: String

    @Published private(set) var detail: AlbumDetail?
    @Published private(set) var tracks: [Track] = []
    @Published private(set) var ascending = true
    @Published private(set) var currentPage: Int32 = 1
    @Published private(set) var hasMore = false
    @Published private(set) var isLoading = false
    @Published private(set) var isLoadingMore = false
    @Published private(set) var lastProgress: SavedTrackProgress?
    @Published private(set) var skipConfig: SavedAlbumSkip?
    @Published private(set) var errorMessage: String?

    init(albumId: String, core: ListenTimeCoreContainer, store: LocalPlaybackStore) {
        self.albumId = albumId
        self.core = core
        self.store = store
    }

    func load() async {
        isLoading = true
        errorMessage = nil
        lastProgress = await store.lastProgress(in: albumId)
        skipConfig = await store.skip(for: albumId)

        do {
            let loadedDetail = try await core.loadAlbumDetail(albumId: albumId)
            detail = loadedDetail
            ascending = !loadedDetail.recordDescending

            if skipConfig == nil, let suggested = try? await core.loadSkipRecommendation(albumId: albumId) {
                let saved = SavedAlbumSkip(
                    introSeconds: Int(suggested.introSeconds),
                    outroSeconds: Int(suggested.outroSeconds)
                )
                skipConfig = saved
                await store.saveSkip(albumId: albumId, introSeconds: saved.introSeconds, outroSeconds: saved.outroSeconds)
            }

            try await fetchPage(1, reset: true)
            isLoading = false
        } catch {
            errorMessage = error.localizedDescription
            isLoading = false
        }
    }

    func toggleOrder() async {
        ascending.toggle()
        isLoading = true
        errorMessage = nil
        do {
            try await fetchPage(1, reset: true)
            isLoading = false
        } catch {
            errorMessage = error.localizedDescription
            isLoading = false
        }
    }

    func loadNextPage() async {
        guard hasMore, !isLoadingMore else { return }
        isLoadingMore = true
        do {
            try await fetchPage(currentPage + 1, reset: false)
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoadingMore = false
    }

    private func fetchPage(_ page: Int32, reset: Bool) async throws {
        let recordDescending = detail?.recordDescending ?? false
        let result = try await core.loadAlbumTracks(
            albumId: albumId,
            page: page,
            ascending: ascending,
            recordDescending: recordDescending
        )
        currentPage = result.page
        hasMore = result.hasMore
        if reset {
            tracks = result.items
        } else {
            let existing = Set(tracks.map(\.id))
            tracks.append(contentsOf: result.items.filter { !existing.contains($0.id) })
        }
    }
}
