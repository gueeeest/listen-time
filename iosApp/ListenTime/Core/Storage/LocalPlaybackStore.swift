import Foundation

struct SavedTrackProgress: Codable, Equatable {
    let albumId: String
    let trackId: String
    let trackTitle: String
    let positionSeconds: Double
    let durationSeconds: Double
    let updatedAt: TimeInterval
}

struct SavedAlbumSkip: Codable, Equatable {
    let introSeconds: Int
    let outroSeconds: Int
}

/// Lightweight local JSON store for playback positions and per-album intro/outro skip preferences.
actor LocalPlaybackStore {
    private struct Snapshot: Codable {
        var trackProgress: [String: SavedTrackProgress] = [:]
        var albumLastTrack: [String: String] = [:]
        var albumSkip: [String: SavedAlbumSkip] = [:]
    }

    private let fileURL: URL
    private var snapshot: Snapshot

    init() {
        let support = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        let dir = support.appendingPathComponent("ListenTime", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        self.fileURL = dir.appendingPathComponent("playback_state.json")
        if let data = try? Data(contentsOf: fileURL),
           let decoded = try? JSONDecoder().decode(Snapshot.self, from: data) {
            self.snapshot = decoded
        } else {
            self.snapshot = Snapshot()
        }
    }

    func progress(for trackId: String) -> SavedTrackProgress? {
        snapshot.trackProgress[trackId]
    }

    func lastProgress(in albumId: String) -> SavedTrackProgress? {
        guard let trackId = snapshot.albumLastTrack[albumId] else { return nil }
        return snapshot.trackProgress[trackId]
    }

    func saveProgress(
        albumId: String,
        trackId: String,
        trackTitle: String,
        positionSeconds: Double,
        durationSeconds: Double
    ) {
        let entry = SavedTrackProgress(
            albumId: albumId,
            trackId: trackId,
            trackTitle: trackTitle,
            positionSeconds: max(0, positionSeconds),
            durationSeconds: max(0, durationSeconds),
            updatedAt: Date().timeIntervalSince1970
        )
        snapshot.trackProgress[trackId] = entry
        if !albumId.isEmpty {
            snapshot.albumLastTrack[albumId] = trackId
        }
        persist()
    }

    func skip(for albumId: String) -> SavedAlbumSkip? {
        snapshot.albumSkip[albumId]
    }

    func saveSkip(albumId: String, introSeconds: Int, outroSeconds: Int) {
        snapshot.albumSkip[albumId] = SavedAlbumSkip(introSeconds: introSeconds, outroSeconds: outroSeconds)
        persist()
    }

    private func persist() {
        guard let encoded = try? JSONEncoder().encode(snapshot) else { return }
        try? encoded.write(to: fileURL, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
    }
}
