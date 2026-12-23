import Combine
import Foundation

enum ListenHistoryKind: String, Codable {
    case audiobook
    case music
}

struct ListenHistoryEntry: Codable, Identifiable, Equatable {
    let id: String
    let kind: ListenHistoryKind
    let title: String
    let subtitle: String
    let coverUrl: String?
    let updatedAt: TimeInterval

    // Audiobook fields
    let albumId: String?
    let trackId: String?
    let positionSeconds: Double?
    let durationSeconds: Double?

    // Music field
    let song: MusicItem?
}

struct AppBackupDocument: Codable {
    let version: Int
    let exportedAt: TimeInterval
    let settings: SettingsBackupPayload?
    let likedSongs: [MusicItem]
    let starredSheets: [MusicSheet]
    let history: [ListenHistoryEntry]
    let subscriptions: [PluginSubscription]
    let pluginSnapshot: PluginBackupSnapshot?
}

/// Persists local unified listening history (audiobook + music), liked songs, and starred music sheets.
@MainActor
final class UserLibraryStore: ObservableObject {
    private static let maxHistoryCount = 200

    private struct StoredLibrary: Codable {
        var history: [ListenHistoryEntry]
        var likedSongs: [MusicItem]
        var starredSheets: [MusicSheet]
    }

    private let fileURL: URL

    @Published private(set) var history: [ListenHistoryEntry] = []
    @Published private(set) var likedSongs: [MusicItem] = []
    @Published private(set) var starredSheets: [MusicSheet] = []

    init() {
        let appSupport = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first
            ?? FileManager.default.temporaryDirectory
        self.fileURL = appSupport.appendingPathComponent("ListenTime/user-library.json")
        loadFromDisk()
    }

    // MARK: - Listening History

    func recordAudiobook(
        albumId: String,
        albumTitle: String,
        trackId: String,
        trackTitle: String,
        artist: String,
        coverUrl: String?,
        positionSeconds: Double,
        durationSeconds: Double
    ) {
        let entryId = albumId.isEmpty ? "xmly-track:\(trackId)" : "xmly-album:\(albumId)"
        let entry = ListenHistoryEntry(
            id: entryId,
            kind: .audiobook,
            title: trackTitle.isEmpty ? albumTitle : trackTitle,
            subtitle: albumTitle.isEmpty ? artist : albumTitle,
            coverUrl: coverUrl,
            updatedAt: Date().timeIntervalSince1970,
            albumId: albumId.isEmpty ? nil : albumId,
            trackId: trackId,
            positionSeconds: positionSeconds,
            durationSeconds: durationSeconds,
            song: nil
        )
        upsertHistory(entry)
    }

    func recordSong(_ song: MusicItem) {
        let sub = [song.artist, song.album].filter { !$0.isEmpty }.joined(separator: " · ")
        let entry = ListenHistoryEntry(
            id: song.key,
            kind: .music,
            title: song.title,
            subtitle: sub,
            coverUrl: song.artwork,
            updatedAt: Date().timeIntervalSince1970,
            albumId: nil,
            trackId: nil,
            positionSeconds: nil,
            durationSeconds: song.durationSeconds,
            song: song
        )
        upsertHistory(entry)
    }

    func removeHistory(id: String) {
        history.removeAll { $0.id == id }
        saveToDisk()
    }

    func clearHistory() {
        history.removeAll()
        saveToDisk()
    }

    // MARK: - Liked Songs & Starred Sheets

    func isLiked(_ song: MusicItem) -> Bool {
        likedSongs.contains { $0.key == song.key }
    }

    func toggleLike(_ song: MusicItem) {
        if let idx = likedSongs.firstIndex(where: { $0.key == song.key }) {
            likedSongs.remove(at: idx)
        } else {
            likedSongs.insert(song, at: 0)
        }
        saveToDisk()
    }

    func isStarred(_ sheet: MusicSheet) -> Bool {
        starredSheets.contains { $0.key == sheet.key }
    }

    func toggleStar(_ sheet: MusicSheet) {
        if let idx = starredSheets.firstIndex(where: { $0.key == sheet.key }) {
            starredSheets.remove(at: idx)
        } else {
            starredSheets.insert(sheet, at: 0)
        }
        saveToDisk()
    }

    // MARK: - Backup & Restore

    func exportBackupJSON(
        subscriptions: [PluginSubscription],
        settings: SettingsBackupPayload,
        pluginSnapshot: PluginBackupSnapshot? = nil
    ) throws -> Data {
        let doc = AppBackupDocument(
            version: 2,
            exportedAt: Date().timeIntervalSince1970,
            settings: settings,
            likedSongs: likedSongs,
            starredSheets: starredSheets,
            history: history,
            subscriptions: subscriptions,
            pluginSnapshot: pluginSnapshot
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        return try encoder.encode(doc)
    }

    func importBackupJSON(
        _ data: Data,
        pluginManager: PluginManager,
        settings: AppSettingsStore
    ) async throws -> (liked: Int, sheets: Int, historyCount: Int, subs: Int, scripts: Int) {
        let doc = try JSONDecoder().decode(AppBackupDocument.self, from: data)
        if let s = doc.settings {
            settings.restore(from: s)
        }
        var likedMap = Set(likedSongs.map(\.key))
        for song in doc.likedSongs where likedMap.insert(song.key).inserted {
            likedSongs.append(song)
        }
        var sheetMap = Set(starredSheets.map(\.key))
        for sheet in doc.starredSheets where sheetMap.insert(sheet.key).inserted {
            starredSheets.append(sheet)
        }
        var histMap = Set(history.map(\.id))
        for entry in doc.history where histMap.insert(entry.id).inserted {
            history.append(entry)
        }
        history.sort { $0.updatedAt > $1.updatedAt }
        if history.count > Self.maxHistoryCount {
            history = Array(history.prefix(Self.maxHistoryCount))
        }
        saveToDisk()

        for sub in doc.subscriptions {
            pluginManager.addSubscription(name: sub.name, url: sub.url)
        }
        var restoredScripts = 0
        if let snapshot = doc.pluginSnapshot {
            restoredScripts = await pluginManager.restorePluginSnapshot(snapshot)
        }
        return (doc.likedSongs.count, doc.starredSheets.count, doc.history.count, doc.subscriptions.count, restoredScripts)
    }

    // MARK: - Persistence

    private func upsertHistory(_ entry: ListenHistoryEntry) {
        history.removeAll { $0.id == entry.id }
        history.insert(entry, at: 0)
        if history.count > Self.maxHistoryCount {
            history = Array(history.prefix(Self.maxHistoryCount))
        }
        saveToDisk()
    }

    private func loadFromDisk() {
        guard let data = try? Data(contentsOf: fileURL),
              let stored = try? JSONDecoder().decode(StoredLibrary.self, from: data) else {
            return
        }
        history = stored.history
        likedSongs = stored.likedSongs
        starredSheets = stored.starredSheets
    }

    private func saveToDisk() {
        let stored = StoredLibrary(history: history, likedSongs: likedSongs, starredSheets: starredSheets)
        do {
            try FileManager.default.createDirectory(at: fileURL.deletingLastPathComponent(), withIntermediateDirectories: true)
            let data = try JSONEncoder().encode(stored)
            try data.write(to: fileURL, options: [.atomic])
        } catch {
            // Non-fatal persistence failure.
        }
    }
}
